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


// cli entry point and clap command definitions.
// no subcommand = launch TUI, otherwise dispatch to the appropriate handler.

mod account;
mod config;
mod content;
mod instance;
mod log;
mod online;
mod output;
mod profile;
mod screenshot;
mod utils;
mod version;
mod world;

use clap::{Arg, ArgAction, ArgGroup, Command};

pub async fn init() {
    let matches = build_command().get_matches();

    // no subcommand means the user just ran `RTML` bare, so fall through to TUI mode
    if matches.subcommand().is_none() {
        // force-init the theme so it's ready before the TUI renders
        let _ = &*crate::config::theme::THEME;
        if let Err(e) = crate::tui::show().await {
            tracing::error!("TUI error: {}", e);
        }
        // Kill terracotta process on launcher exit
        crate::tui::online::disconnect();
        return;
    }

    let result = match matches.subcommand() {
        Some(("instance", sub_matches)) => instance::handle_instance(sub_matches).await,
        Some(("mod", sub_matches)) => content::handle_mod(sub_matches).await,
        Some(("pack", sub_matches)) => content::handle_pack(sub_matches),
        Some(("shader", sub_matches)) => content::handle_shader(sub_matches),
        Some(("account", sub_matches)) => account::handle_account(sub_matches).await,
        Some(("profile", sub_matches)) => profile::handle_profile(sub_matches),
        Some(("log", sub_matches)) => log::handle_log(sub_matches).await,
        Some(("screenshot", sub_matches)) => screenshot::handle_screenshot(sub_matches).await,
        Some(("version", sub_matches)) => version::handle_version(sub_matches).await,
        Some(("config", sub_matches)) => config::handle_config(sub_matches),
        Some(("online", sub_matches)) => online::handle_online(sub_matches).await,
        Some(("world", sub_matches)) => world::handle_world(sub_matches),
        _ => Ok(()),
    };

    if let Err(e) = result {
        eprintln!("error: {}", e);
        std::process::exit(1);
    }
}

fn build_command() -> Command {
    Command::new("RTML")
        .about("Minecraft CLI Launcher")
        .version(env!("CARGO_PKG_VERSION"))
        .subcommand_required(false)
        .arg_required_else_help(false)
        .subcommand(
            Command::new("instance")
                .about("Manage launcher instances")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(Command::new("list").about("List instances"))
                .subcommand(
                    Command::new("create")
                        .about("Create an instance")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set))
                        .arg(
                            Arg::new("version")
                                .long("version")
                                .required(true)
                                .action(ArgAction::Set),
                        )
                        .arg(
                            Arg::new("loader")
                                .long("loader")
                                .required(true)
                                .action(ArgAction::Set),
                        )
                        .arg(
                            Arg::new("loader-version")
                                .long("loader-version")
                                .action(ArgAction::Set),
                        ),
                )
                .subcommand(
                    Command::new("delete")
                        .about("Delete an instance")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set))
                        .arg(Arg::new("yes").long("yes").action(ArgAction::SetTrue)),
                )
                .subcommand(
                    Command::new("rename")
                        .about("Rename an instance")
                        .arg_required_else_help(true)
                        .arg(Arg::new("old").required(true).action(ArgAction::Set))
                        .arg(Arg::new("new").required(true).action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("launch")
                        .about("Launch an instance")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("stop")
                        .about("Stop a running instance")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("config")
                        .about("Show or update instance config")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set))
                        .arg(Arg::new("set").long("set").action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("profile")
                        .about("Show or set an instance config-sync profile")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set))
                        .arg(Arg::new("profile").action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("desktop")
                        .about("Toggle desktop shortcut for an instance")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set)),
                ),
        )
        .subcommand(
            Command::new("screenshot")
                .about("Manage instance screenshots")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(
                    Command::new("list")
                        .about("List screenshots")
                        .arg_required_else_help(true)
                        .arg(
                            Arg::new("instance")
                                .long("instance")
                                .required(true)
                                .action(ArgAction::Set),
                        ),
                )
                .subcommand(
                    Command::new("delete")
                        .about("Delete a screenshot")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set))
                        .arg(
                            Arg::new("instance")
                                .long("instance")
                                .required(true)
                                .action(ArgAction::Set),
                        )
                        .arg(Arg::new("yes").long("yes").action(ArgAction::SetTrue)),
                ),
        )
        .subcommand(build_mod_command())
        .subcommand(build_content_command("pack", "resource packs"))
        .subcommand(build_content_command("shader", "shaders"))
        .subcommand(
            Command::new("world")
                .about("Manage world saves")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(
                    Command::new("list")
                        .about("List world saves")
                        .arg_required_else_help(true)
                        .arg(
                            Arg::new("instance")
                                .long("instance")
                                .required(true)
                                .action(ArgAction::Set),
                        ),
                )
                .subcommand(
                    Command::new("delete")
                        .about("Delete a world save")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set))
                        .arg(
                            Arg::new("instance")
                                .long("instance")
                                .required(true)
                                .action(ArgAction::Set),
                        )
                        .arg(Arg::new("yes").long("yes").action(ArgAction::SetTrue)),
                ),
        )
        .subcommand(
            Command::new("account")
                .about("Manage accounts")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(Command::new("list").about("List accounts"))
                .subcommand(
                    Command::new("add")
                        .about("Add an account")
                        .arg(
                            Arg::new("microsoft")
                                .long("microsoft")
                                .action(ArgAction::SetTrue),
                        )
                        .arg(Arg::new("offline").long("offline").action(ArgAction::Set))
                        .group(
                            ArgGroup::new("account_source")
                                .args(["microsoft", "offline"])
                                .required(true),
                        ),
                )
                .subcommand(
                    Command::new("delete")
                        .about("Delete an account")
                        .arg_required_else_help(true)
                        .arg(Arg::new("username").required(true).action(ArgAction::Set))
                        .arg(Arg::new("yes").long("yes").action(ArgAction::SetTrue)),
                )
                .subcommand(
                    Command::new("use")
                        .about("Set active account")
                        .arg_required_else_help(true)
                        .arg(Arg::new("username").required(true).action(ArgAction::Set)),
                ),
        )
        .subcommand(
            Command::new("profile")
                .about("Manage config-sync profiles")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(
                    Command::new("create")
                        .about("Create a config-sync profile")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("delete")
                        .about("Delete a config-sync profile")
                        .arg_required_else_help(true)
                        .arg(Arg::new("name").required(true).action(ArgAction::Set))
                        .arg(Arg::new("yes").long("yes").action(ArgAction::SetTrue)),
                ),
        )
        .subcommand(
            Command::new("log")
                .about("View instance logs")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(
                    Command::new("list")
                        .about("List log files")
                        .arg_required_else_help(true)
                        .arg(Arg::new("instance").required(true).action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("show")
                        .about("Show a log file")
                        .arg_required_else_help(true)
                        .arg(Arg::new("instance").required(true).action(ArgAction::Set))
                        .arg(Arg::new("file").long("file").action(ArgAction::Set))
                        .arg(Arg::new("follow").long("follow").action(ArgAction::SetTrue)),
                ),
        )
        .subcommand(
            Command::new("version")
                .about("List available game versions")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(
                    Command::new("list")
                        .about("List available versions")
                        .arg(Arg::new("loader").long("loader").action(ArgAction::Set))
                        .arg(
                            Arg::new("snapshots")
                                .long("snapshots")
                                .action(ArgAction::SetTrue),
                        ),
                ),
        )
        .subcommand(
            Command::new("config")
                .about("Read or update the global config.toml")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(
                    Command::new("get")
                        .about("Print a config value, or the whole file without a key")
                        .arg(Arg::new("key").action(ArgAction::Set)),
                )
                .subcommand(
                    Command::new("set")
                        .about("Update a config value")
                        .arg_required_else_help(true)
                        .arg(Arg::new("key").required(true).action(ArgAction::Set))
                        .arg(Arg::new("value").required(true).action(ArgAction::Set)),
                ),
        )
        .subcommand(
            Command::new("online")
                .about("Terracotta P2P online multiplayer (陶瓦联机)")
                .subcommand_required(true)
                .arg_required_else_help(true)
                .subcommand(
                    Command::new("host")
                        .about("Host a Terracotta P2P session")
                        .arg(
                            Arg::new("player")
                                .long("player")
                                .action(ArgAction::Set)
                                .help("Player name (defaults to the active account)"),
                        ),
                )
                .subcommand(
                    Command::new("join")
                        .about("Join a session with an invite code")
                        .arg_required_else_help(true)
                        .arg(Arg::new("address").required(true).action(ArgAction::Set))
                        .arg(
                            Arg::new("player")
                                .long("player")
                                .action(ArgAction::Set)
                                .help("Player name (defaults to the active account)"),
                        ),
                ),
        )
}

// mods, resource packs, and shaders all share the same list/enable/disable shape

fn build_content_command(name: &'static str, about: &'static str) -> Command {
    Command::new(name)
        .about(format!("Manage {}", about))
        .subcommand_required(true)
        .arg_required_else_help(true)
        .subcommand(
            Command::new("list")
                .about(format!("List {}", about))
                .arg_required_else_help(true)
                .arg(Arg::new("instance").required(true).action(ArgAction::Set)),
        )
        .subcommand(
            Command::new("enable")
                .about(format!("Enable a {} entry", name))
                .arg_required_else_help(true)
                .arg(Arg::new("instance").required(true).action(ArgAction::Set))
                .arg(Arg::new(name).required(true).action(ArgAction::Set)),
        )
        .subcommand(
            Command::new("disable")
                .about(format!("Disable a {} entry", name))
                .arg_required_else_help(true)
                .arg(Arg::new("instance").required(true).action(ArgAction::Set))
                .arg(Arg::new(name).required(true).action(ArgAction::Set)),
        )
}

// the mod command extends the shared content shape with Modrinth search,
// version listing, install, and delete - mirroring the TUI mod download
// popup flow. search and versions are instance-agnostic like the TUI;
// install targets an instance's .minecraft/mods directory and records
// install metadata.

fn build_mod_command() -> Command {
    build_content_command("mod", "mods")
        .subcommand(
            Command::new("search")
                .about("Search Modrinth for mods")
                .arg_required_else_help(true)
                .arg(Arg::new("query").required(true).action(ArgAction::Set))
                .arg(
                    Arg::new("limit")
                        .long("limit")
                        .value_parser(clap::value_parser!(u64)),
                ),
        )
        .subcommand(
            Command::new("versions")
                .about("List versions of a Modrinth mod")
                .arg_required_else_help(true)
                .arg(Arg::new("slug").required(true).action(ArgAction::Set)),
        )
        .subcommand(
            Command::new("install")
                .about("Install a Modrinth mod into an instance")
                .arg_required_else_help(true)
                .arg(Arg::new("instance").required(true).action(ArgAction::Set))
                .arg(Arg::new("slug").required(true).action(ArgAction::Set))
                .arg(
                    Arg::new("version")
                        .long("version")
                        .action(ArgAction::Set),
                ),
        )
        .subcommand(
            Command::new("delete")
                .about("Delete a mod file from an instance")
                .arg_required_else_help(true)
                .arg(Arg::new("file").required(true).action(ArgAction::Set))
                .arg(
                    Arg::new("instance")
                        .long("instance")
                        .required(true)
                        .action(ArgAction::Set),
                ),
        )
}

#[cfg(test)]
mod tests {
    use super::build_command;

    #[test]
    fn parses_instance_list_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "instance", "list"])
            .expect("command should parse");
        let instance = matches
            .subcommand_matches("instance")
            .expect("instance subcommand should be present");
        assert_eq!(
            instance.subcommand_name(),
            Some("list"),
            "instance list should resolve to the list subcommand"
        );
    }

    #[test]
    fn parses_profile_create_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "profile", "create", "main"])
            .expect("command should parse");
        let profile = matches
            .subcommand_matches("profile")
            .expect("profile subcommand should be present");
        assert_eq!(
            profile.subcommand_name(),
            Some("create"),
            "profile create should resolve to the create subcommand"
        );
    }

    #[test]
    fn parses_screenshot_list_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "screenshot", "list", "--instance", "demo"])
            .expect("command should parse");
        let screenshot = matches
            .subcommand_matches("screenshot")
            .expect("screenshot subcommand should be present");
        assert_eq!(
            screenshot.subcommand_name(),
            Some("list"),
            "screenshot list should resolve to the list subcommand"
        );
    }

    #[test]
    fn parses_world_list_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "world", "list", "--instance", "demo"])
            .expect("command should parse");
        let world = matches
            .subcommand_matches("world")
            .expect("world subcommand should be present");
        assert_eq!(
            world.subcommand_name(),
            Some("list"),
            "world list should resolve to the list subcommand"
        );
        let list = world.subcommand_matches("list").expect("list matches");
        assert_eq!(
            list.get_one::<String>("instance").map(String::as_str),
            Some("demo"),
            "world list should carry the --instance value"
        );
    }

    #[test]
    fn parses_world_delete_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "world", "delete", "MyWorld", "--instance", "demo"])
            .expect("command should parse");
        let world = matches
            .subcommand_matches("world")
            .expect("world subcommand should be present");
        let delete = world
            .subcommand_matches("delete")
            .expect("delete matches");
        assert_eq!(
            delete.get_one::<String>("name").map(String::as_str),
            Some("MyWorld"),
            "world delete should carry the world name"
        );
        assert_eq!(
            delete.get_one::<String>("instance").map(String::as_str),
            Some("demo"),
            "world delete should carry the --instance value"
        );
    }

    #[test]
    fn rejects_removed_hm_flag() {
        assert!(
            build_command()
                .try_get_matches_from(["RTML", "--hm"])
                .is_err(),
            "the removed --hm compatibility flag should not be accepted"
        );
    }

    #[test]
    fn parses_config_get_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "config", "get", "defaults.memory_max"])
            .expect("command should parse");
        let config = matches
            .subcommand_matches("config")
            .expect("config subcommand should be present");
        assert_eq!(config.subcommand_name(), Some("get"));
        let get = config.subcommand_matches("get").expect("get subcommand");
        assert_eq!(
            get.get_one::<String>("key").map(String::as_str),
            Some("defaults.memory_max")
        );
    }

    #[test]
    fn parses_mod_search_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "mod", "search", "sodium"])
            .expect("command should parse");
        let content = matches
            .subcommand_matches("mod")
            .expect("mod subcommand should be present");
        assert_eq!(
            content.subcommand_name(),
            Some("search"),
            "mod search should resolve to the search subcommand"
        );
        let search = content
            .subcommand_matches("search")
            .expect("search subcommand should be present");
        assert_eq!(
            search.get_one::<String>("query").map(String::as_str),
            Some("sodium"),
            "the query positional should be preserved verbatim"
        );
    }

    #[test]
    fn parses_mod_search_with_limit() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "mod", "search", "sodium", "--limit", "5"])
            .expect("command should parse");
        let search = matches
            .subcommand_matches("mod")
            .and_then(|m| m.subcommand_matches("search"))
            .expect("search subcommand should be present");
        assert_eq!(search.get_one::<u64>("limit").copied(), Some(5));
    }

    #[test]
    fn parses_mod_versions_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "mod", "versions", "sodium"])
            .expect("command should parse");
        let versions = matches
            .subcommand_matches("mod")
            .and_then(|m| m.subcommand_matches("versions"))
            .expect("versions subcommand should be present");
        assert_eq!(
            versions.get_one::<String>("slug").map(String::as_str),
            Some("sodium")
        );
    }

    #[test]
    fn parses_mod_install_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "mod", "install", "my-instance", "sodium"])
            .expect("command should parse");
        let install = matches
            .subcommand_matches("mod")
            .and_then(|m| m.subcommand_matches("install"))
            .expect("install subcommand should be present");
        assert_eq!(
            install.get_one::<String>("instance").map(String::as_str),
            Some("my-instance")
        );
        assert_eq!(
            install.get_one::<String>("slug").map(String::as_str),
            Some("sodium")
        );
    }

    #[test]
    fn parses_mod_install_with_version_flag() {
        let matches = build_command()
            .try_get_matches_from([
                "RTML",
                "mod",
                "install",
                "my-instance",
                "sodium",
                "--version",
                "abc123",
            ])
            .expect("command should parse");
        let install = matches
            .subcommand_matches("mod")
            .and_then(|m| m.subcommand_matches("install"))
            .expect("install subcommand should be present");
        assert_eq!(
            install.get_one::<String>("version").map(String::as_str),
            Some("abc123")
        );
    }

    #[test]
    fn rejects_mod_install_without_slug() {
        assert!(
            build_command()
                .try_get_matches_from(["RTML", "mod", "install", "my-instance"])
                .is_err(),
            "mod install requires both instance and slug positionals"
        );
    }

    #[test]
    fn parses_config_get_without_key() {
        build_command()
            .try_get_matches_from(["RTML", "config", "get"])
            .expect("bare config get should parse");
    }

    #[test]
    fn parses_config_set_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "config", "set", "defaults.memory_max", "4G"])
            .expect("command should parse");
        let config = matches
            .subcommand_matches("config")
            .expect("config subcommand should be present");
        let set = config.subcommand_matches("set").expect("set subcommand");
        assert_eq!(
            set.get_one::<String>("key").map(String::as_str),
            Some("defaults.memory_max")
        );
        assert_eq!(
            set.get_one::<String>("value").map(String::as_str),
            Some("4G")
        );
    }

    #[test]
    fn parses_mod_delete_subcommand() {
        let matches = build_command()
            .try_get_matches_from(["RTML", "mod", "delete", "sodium.jar", "--instance", "test"])
            .expect("command should parse");
        let mod_matches = matches
            .subcommand_matches("mod")
            .expect("mod subcommand should be present");
        let delete = mod_matches
            .subcommand_matches("delete")
            .expect("delete subcommand should be present");
        assert_eq!(
            delete.get_one::<String>("file").map(String::as_str),
            Some("sodium.jar")
        );
        assert_eq!(
            delete.get_one::<String>("instance").map(String::as_str),
            Some("test")
        );
    }
}
