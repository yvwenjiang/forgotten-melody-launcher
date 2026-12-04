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


// world save management: list and delete worlds from an instance's saves dir.
// worlds are directories, so deleting one removes the whole folder.

use std::io;
use std::path::Path;

use chrono::{DateTime, Utc};
use clap::ArgMatches;

use super::content::find_entry_by_stem;
use super::utils::{confirm, require_instance, required_arg};
use crate::cli::output::{format_datetime, print_table};

type CliResult = Result<(), Box<dyn std::error::Error>>;

pub fn handle_world(matches: &ArgMatches) -> CliResult {
    match matches.subcommand() {
        Some(("list", sub_matches)) => list_worlds(required_arg(sub_matches, "instance")?),
        Some(("delete", sub_matches)) => delete_world(sub_matches),
        _ => Ok(()),
    }
}

fn list_worlds(instance: &str) -> CliResult {
    let instances_dir = crate::config::SETTINGS.paths.resolve_instances_dir();
    require_instance(&instances_dir, instance)?;
    let rows = crate::instance::content::worlds::scan_worlds(&instances_dir, instance)
        .into_iter()
        .map(|entry| {
            vec![
                entry.name,
                if entry.enabled {
                    "enabled".to_string()
                } else {
                    "disabled".to_string()
                },
                crate::instance::content::worlds::format_size(
                    crate::instance::content::worlds::dir_size_approx(&entry.path),
                ),
                world_last_played(&entry.path)
                    .map(|time| format_datetime(&time))
                    .unwrap_or_else(|| "-".to_string()),
            ]
        })
        .collect::<Vec<_>>();

    print_table(&["Name", "State", "Size", "Last Played"], &rows);
    Ok(())
}

fn delete_world(matches: &ArgMatches) -> CliResult {
    let instance = required_arg(matches, "instance")?;
    let name = required_arg(matches, "name")?;
    let instances_dir = crate::config::SETTINGS.paths.resolve_instances_dir();
    require_instance(&instances_dir, instance)?;

    let entries = crate::instance::content::worlds::scan_worlds(&instances_dir, instance);
    let entry = find_entry_by_stem(&entries, name).ok_or_else(|| {
        io::Error::other(format!("world '{}' not found in '{}'", name, instance))
    })?;

    if !matches.get_flag("yes")
        && !confirm(&format!(
            "Delete world '{}' from '{}'",
            entry.name, instance
        ))?
    {
        println!("Cancelled.");
        return Ok(());
    }

    // the target comes from scanning the saves dir, so it can't escape it
    std::fs::remove_dir_all(&entry.path)?;
    println!("Deleted world '{}' from '{}'.", entry.name, instance);
    Ok(())
}

// the save's last save time is the mtime of its level.dat, falling back to
// the world directory itself when level.dat is missing

fn world_last_played(world_dir: &Path) -> Option<DateTime<Utc>> {
    let probe = world_dir.join("level.dat");
    let probe = if probe.exists() { probe } else { world_dir.to_path_buf() };
    probe
        .metadata()
        .ok()
        .and_then(|meta| meta.modified().ok())
        .and_then(|time| time.duration_since(std::time::UNIX_EPOCH).ok())
        .and_then(|duration| DateTime::from_timestamp(duration.as_secs() as i64, 0))
}

#[cfg(test)]
mod tests {
    use super::world_last_played;

    #[test]
    fn world_last_played_reads_level_dat_mtime() {
        let tmp = tempfile::tempdir().unwrap();
        let world = tmp.path().join("MyWorld");
        std::fs::create_dir_all(&world).unwrap();
        let level_dat = world.join("level.dat");
        std::fs::write(&level_dat, "data").unwrap();
        let fixed =
            std::time::SystemTime::UNIX_EPOCH + std::time::Duration::from_secs(1_700_000_000);
        std::fs::File::open(&level_dat)
            .expect("open level.dat")
            .set_modified(fixed)
            .expect("set mtime");

        let played = world_last_played(&world).expect("should resolve from level.dat");
        assert_eq!(played.timestamp(), 1_700_000_000);
    }

    #[test]
    fn world_last_played_falls_back_to_dir_mtime() {
        let tmp = tempfile::tempdir().unwrap();
        let world = tmp.path().join("MyWorld");
        std::fs::create_dir_all(&world).unwrap();
        assert!(
            world_last_played(&world).is_some(),
            "should fall back to the world directory mtime"
        );
    }
}
