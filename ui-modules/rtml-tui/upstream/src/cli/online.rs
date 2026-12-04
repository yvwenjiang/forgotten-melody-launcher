// ========================================================================
//                     项目许可说明 / License Notice
// ========================================================================
//
// 本项目 RustedTuiMcLauncher (RTML) 基于 rmcl 项目开发。
// Original code derived from rmcl (https://github.com/objz/rmcl).
//
// This is a modified version of rmcl. Modifications made in 2026 by RTML Contributors.
//
// Copyright (C) 2024-2026 objz (rmcl original author)
// Copyright (C) 2026 RTML Contributors
//
// 本项目包含 rmcl 的原始代码以及 RTML 的新增功能。
// This project contains original code from rmcl and additional features by RTML.
//
// 所有代码均采用 GPL-3.0 许可证授权。
// All code is licensed under the GNU General Public License v3.0.
//
// 部分代码还参考/移植自 BonNext (https://github.com/anomalyco/BonNextMinecraftLauncher-Rust)。
// Additional code referenced/ported from BonNext (https://github.com/anomalyco/BonNextMinecraftLauncher-Rust).
//
// Copyright (C) 2024-2026 anomalyco (BonNext author)
//
// The Terracotta online multiplayer (陶瓦联机) feature is modeled after
// HMCL (Hello Minecraft! Launcher, https://github.com/HMCL-dev/HMCL),
// Copyright (C) 2025 huangyuhui and contributors.
//
// ========================================================================


// Terracotta P2P online multiplayer CLI: host a session or join one with an
// invite code. both commands keep the terracotta daemon alive until Ctrl+C
// so the room stays reachable, mirroring the TUI online popup.

use std::collections::HashSet;
use std::io;
use std::time::Duration;

use clap::ArgMatches;

use super::utils::required_arg;
use crate::auth::AccountStore;
use crate::cli::output::print_table;
use crate::online::manager::{TerracottaManager, parse_invite_code};
use crate::online::profile::TerracottaProfile;
use crate::online::state::TerracottaState;

type CliResult = Result<(), Box<dyn std::error::Error>>;
const SESSION_TIMEOUT: Duration = Duration::from_secs(60);
const POLL_INTERVAL: Duration = Duration::from_millis(500);

pub async fn handle_online(matches: &ArgMatches) -> CliResult {
    match matches.subcommand() {
        Some(("host", sub_matches)) => host_session(sub_matches).await,
        Some(("join", sub_matches)) => join_session(sub_matches).await,
        _ => Ok(()),
    }
}

// --player wins, otherwise fall back to the active account username

fn resolve_player(matches: &ArgMatches) -> Result<String, io::Error> {
    if let Some(name) = matches.get_one::<String>("player") {
        if !name.trim().is_empty() {
            return Ok(name.clone());
        }
    }
    AccountStore::load()
        .active_account()
        .map(|a| a.username.clone())
        .ok_or_else(|| {
            io::Error::other("no active account; use 'rtml account use <name>' or pass --player")
        })
}

async fn host_session(matches: &ArgMatches) -> CliResult {
    let player = resolve_player(matches)?;

    // terracotta scans the LAN port of the running game, so a world must be
    // open before the host session can start (same gate as the TUI popup).
    // the CLI runs as its own process, so the in-process running_instance_pid
    // map is always empty here; check the pid files launch() wrote instead
    let instances_dir = crate::config::SETTINGS.paths.resolve_instances_dir();
    if crate::instance::stop::any_instance_running(&instances_dir).is_none() {
        return Err(
            io::Error::other("no running game instance; start a world and open it to LAN first")
                .into(),
        );
    }

    let mut manager = TerracottaManager::new().await?;
    manager.start().await?;
    let _ = manager.set_idle().await;
    manager.start_host(&player).await?;

    println!("Starting Terracotta host as '{player}'...");

    let (code, profiles) = match wait_for_terminal(&mut manager, "host session").await? {
        TerracottaState::HostOK { code, profiles, .. } => (code, profiles),
        _ => return Err(io::Error::other("unexpected session state").into()),
    };

    println!("Invite code: {code}");
    println!("Share this code so friends can join your world. Press Ctrl+C to end the session.");
    watch_session(&mut manager, names(&profiles)).await
}

async fn join_session(matches: &ArgMatches) -> CliResult {
    let address = required_arg(matches, "address")?;
    let player = resolve_player(matches)?;

    let code = parse_invite_code(&address)
        .ok_or_else(|| io::Error::other("invite code cannot be empty"))?;

    let mut manager = TerracottaManager::new().await?;
    manager.start().await?;
    manager.start_guest(&code, &player).await?;

    println!("Joining session '{code}' as '{player}'...");

    let profiles = match wait_for_terminal(&mut manager, "join").await? {
        TerracottaState::GuestOK { profiles, .. } => profiles,
        _ => return Err(io::Error::other("unexpected session state").into()),
    };

    println!("Connected to session as '{player}'.");
    print_players(&profiles);
    println!("Press Ctrl+C to disconnect.");
    watch_session(&mut manager, names(&profiles)).await
}

// poll until the daemon reaches a terminal ok state, failing fast on
// exceptions and timeouts (same 60s budget as the TUI)

async fn wait_for_terminal(
    manager: &mut TerracottaManager,
    what: &str,
) -> Result<TerracottaState, Box<dyn std::error::Error>> {
    let start = std::time::Instant::now();
    loop {
        if start.elapsed() > SESSION_TIMEOUT {
            return Err(io::Error::other(format!("timed out waiting for the {what}")).into());
        }
        tokio::time::sleep(POLL_INTERVAL).await;
        match manager.poll_state().await {
            Ok(s @ (TerracottaState::HostOK { .. } | TerracottaState::GuestOK { .. })) => {
                return Ok(s);
            }
            Ok(TerracottaState::Exception(ex)) => {
                return Err(format!("{what} error: {ex:?}").into());
            }
            Ok(TerracottaState::Fatal(f)) => {
                return Err(format!("{what} fatal error: {f:?}").into());
            }
            Err(e) => return Err(format!("failed to poll {what} state: {e}").into()),
            _ => {}
        }
    }
}

// keep the daemon alive until Ctrl+C, reporting players that join and
// exiting with an error if the session collapses

async fn watch_session(manager: &mut TerracottaManager, mut seen: HashSet<String>) -> CliResult {
    loop {
        tokio::select! {
            _ = tokio::signal::ctrl_c() => {
                println!("Session ended.");
                return Ok(());
            }
            _ = tokio::time::sleep(Duration::from_secs(1)) => {
                match manager.poll_state().await {
                    Ok(TerracottaState::HostOK { profiles, .. })
                    | Ok(TerracottaState::GuestOK { profiles, .. }) => {
                        for profile in profiles {
                            if seen.insert(profile.name.clone()) {
                                println!("'{}' is now in the session.", profile.name);
                            }
                        }
                    }
                    Ok(TerracottaState::Exception(ex)) => {
                        return Err(format!("session error: {ex:?}").into());
                    }
                    Ok(TerracottaState::Fatal(f)) => {
                        return Err(format!("session fatal error: {f:?}").into());
                    }
                    Err(e) => {
                        return Err(format!("failed to poll session state: {e}").into());
                    }
                    _ => {}
                }
            }
        }
    }
}

fn names(profiles: &[TerracottaProfile]) -> HashSet<String> {
    profiles.iter().map(|p| p.name.clone()).collect()
}

fn print_players(profiles: &[TerracottaProfile]) {
    if profiles.is_empty() {
        println!("No players in the session yet.");
        return;
    }
    let rows: Vec<Vec<String>> = profiles
        .iter()
        .map(|p| vec![p.name.clone(), format!("{:?}", p.kind)])
        .collect();
    print_table(&["Player", "Role"], &rows);
}
