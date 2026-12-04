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


// cli handlers for config-sync profile management (create, delete).
// the profile store lives in instance::config_sync; this layer only wires
// the commands to it and formats the output.

use std::io;

use clap::ArgMatches;

use super::utils::{confirm, required_arg};

type CliResult = Result<(), Box<dyn std::error::Error>>;

pub fn handle_profile(matches: &ArgMatches) -> CliResult {
    match matches.subcommand() {
        Some(("create", sub_matches)) => create_config_profile(sub_matches),
        Some(("delete", sub_matches)) => delete_config_profile(sub_matches),
        _ => Ok(()),
    }
}

fn meta_dir() -> std::path::PathBuf {
    crate::config::SETTINGS.paths.resolve_meta_dir()
}

fn create_config_profile(matches: &ArgMatches) -> CliResult {
    let name = required_arg(matches, "name")?;
    let meta_dir = meta_dir();
    let profiles = crate::instance::config_sync::list_profiles(&meta_dir)?;
    if profiles.iter().any(|candidate| candidate == name.trim()) {
        return Err(io::Error::other(format!(
            "config-sync profile '{}' already exists",
            name.trim()
        ))
        .into());
    }

    let created = crate::instance::config_sync::create_profile(&meta_dir, name)?;
    println!("Created config-sync profile '{}'.", created);
    Ok(())
}

fn delete_config_profile(matches: &ArgMatches) -> CliResult {
    let name = required_arg(matches, "name")?;
    crate::instance::config_sync::validate_profile(name)?;
    let profiles = crate::instance::config_sync::list_profiles(&meta_dir())?;
    if !profiles.iter().any(|candidate| candidate == name.trim()) {
        return Err(io::Error::other(format!(
            "config-sync profile '{}' not found",
            name.trim()
        ))
        .into());
    }

    if !matches.get_flag("yes") && !confirm(&format!("Delete config-sync profile '{}'", name))? {
        println!("Cancelled.");
        return Ok(());
    }

    crate::instance::config_sync::delete_profile(&meta_dir(), name)?;
    println!("Deleted config-sync profile '{}'.", name);
    Ok(())
}
