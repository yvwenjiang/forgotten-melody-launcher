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


// unified content management for mods, resource packs, and shaders.
// all three content types share the same list/enable/disable workflow,
// just with different scanner functions plugged in.

use std::io;
use std::path::Path;

use clap::ArgMatches;

use super::utils::{require_instance, required_arg};
use crate::cli::output::print_table;
use crate::instance::ContentEntry;
use crate::net::modrinth::ModVersion;

type CliResult = Result<(), Box<dyn std::error::Error>>;
type Scanner = fn(&Path, &str) -> Vec<ContentEntry>;

pub async fn handle_mod(matches: &ArgMatches) -> CliResult {
    match matches.subcommand() {
        Some(("search", sub_matches)) => search_mods(sub_matches).await,
        Some(("versions", sub_matches)) => list_versions(sub_matches).await,
        Some(("install", sub_matches)) => install_mod(sub_matches).await,
        Some(("delete", sub_matches)) => delete_mod(sub_matches),
        _ => handle_content(matches, "mod", crate::instance::content::mods::scan_mods),
    }
}

pub fn handle_pack(matches: &ArgMatches) -> CliResult {
    handle_content(
        matches,
        "pack",
        crate::instance::content::resource_packs::scan_resource_packs,
    )
}

pub fn handle_shader(matches: &ArgMatches) -> CliResult {
    handle_content(
        matches,
        "shader",
        crate::instance::content::shaders::scan_shaders,
    )
}

fn handle_content(matches: &ArgMatches, kind: &str, scan: Scanner) -> CliResult {
    match matches.subcommand() {
        Some(("list", sub_matches)) => list_entries(required_arg(sub_matches, "instance")?, scan),
        Some(("enable", sub_matches)) => toggle_entry(
            required_arg(sub_matches, "instance")?,
            required_arg(sub_matches, kind)?,
            true,
            kind,
            scan,
        ),
        Some(("disable", sub_matches)) => toggle_entry(
            required_arg(sub_matches, "instance")?,
            required_arg(sub_matches, kind)?,
            false,
            kind,
            scan,
        ),
        _ => Ok(()),
    }
}

// Modrinth online flow, mirroring the TUI mod download popup: search is
// unfiltered by instance, versions are listed as the API returns them, and
// install drops the first file of the picked version into the instance's
// .minecraft/mods directory before recording install metadata.

async fn search_mods(matches: &ArgMatches) -> CliResult {
    let query = required_arg(matches, "query")?;
    let limit = matches.get_one::<u64>("limit").copied().unwrap_or(20);

    let (results, total) = crate::net::modrinth::search_mods(query, None, None, limit, 0).await?;

    if results.is_empty() {
        println!("No mods found for '{}'.", query);
        return Ok(());
    }

    let rows = results
        .into_iter()
        .map(|m| {
            vec![
                m.slug,
                m.title,
                m.author,
                m.downloads.to_string(),
                m.latest_version.unwrap_or_else(|| "-".to_string()),
            ]
        })
        .collect::<Vec<_>>();

    print_table(&["Slug", "Title", "Author", "Downloads", "Latest"], &rows);
    if total > rows.len() as u64 {
        println!("Showing {} of {} results.", rows.len(), total);
    }
    Ok(())
}

async fn list_versions(matches: &ArgMatches) -> CliResult {
    let slug = required_arg(matches, "slug")?;

    let versions = crate::net::modrinth::get_mod_versions(slug, None, None).await?;

    if versions.is_empty() {
        println!("No versions found for '{}'.", slug);
        return Ok(());
    }

    let rows = versions
        .into_iter()
        .map(|v| {
            vec![
                v.id,
                v.name,
                v.game_versions.join(", "),
                v.loaders.join(", "),
            ]
        })
        .collect::<Vec<_>>();

    print_table(&["ID", "Version", "Game Versions", "Loaders"], &rows);
    Ok(())
}

async fn install_mod(matches: &ArgMatches) -> CliResult {
    let instance = required_arg(matches, "instance")?;
    let slug = required_arg(matches, "slug")?;
    let instances_dir = crate::config::SETTINGS.paths.resolve_instances_dir();
    require_instance(&instances_dir, instance)?;

    let versions = crate::net::modrinth::get_mod_versions(slug, None, None).await?;
    let version = match matches.get_one::<String>("version") {
        Some(requested) => versions.iter().find(|v| v.id == *requested).ok_or_else(|| {
            io::Error::other(format!(
                "version '{}' not found for '{}'. Run 'rtml mod versions {}' to list versions.",
                requested, slug, slug
            ))
        })?,
        None => newest_version(&versions).ok_or_else(|| {
            io::Error::other(format!("no versions available for '{}'", slug))
        })?,
    };
    let file = version.files.first().ok_or_else(|| {
        io::Error::other(format!(
            "version '{}' of '{}' has no downloadable file",
            version.id, slug
        ))
    })?;

    println!("Installing '{}' into '{}'...", file.filename, instance);
    let mc_dir = instances_dir.join(instance).join(".minecraft");
    crate::net::modrinth::download_mod_file(
        &file.url,
        &file.filename,
        &mc_dir,
        file.hashes.sha1.as_deref(),
        None,
    )
    .await?;

    crate::instance::content::install::record_install(
        &instances_dir,
        instance,
        &file.filename,
        slug,
        Some(&version.id),
        "mod",
        "modrinth",
    )?;

    println!(
        "Installed '{}' into '{}'  ({}).",
        file.filename, instance, version.name
    );
    Ok(())
}

// delete by filename stem so users don't have to type ".jar", same as
// enable/disable. also clears the install record for the file.

fn delete_mod(matches: &ArgMatches) -> CliResult {
    let instance = required_arg(matches, "instance")?;
    let target = required_arg(matches, "file")?;

    let instances_dir = crate::config::SETTINGS.paths.resolve_instances_dir();
    require_instance(&instances_dir, instance)?;

    let entries = crate::instance::content::mods::scan_mods(&instances_dir, instance);
    let entry = find_entry_by_stem(&entries, target)
        .ok_or_else(|| io::Error::other(format!("mod '{}' not found", target)))?;

    let file_name = entry
        .path
        .file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_default();
    std::fs::remove_file(&entry.path)?;

    // the install record is keyed by the original filename, so strip the
    // ".disabled" suffix a disabled mod carries
    let record_name = file_name.trim_end_matches(".disabled").to_string();
    let _ = crate::instance::content::install::remove_record(&instances_dir, instance, &record_name);

    println!("Deleted '{}' from instance '{}'.", file_name, instance);
    Ok(())
}

// the TUI highlights the first version the API returns; the CLI auto-picks
// the newest by publish date instead, so the default is well-defined even
// if a mirror source returns a different ordering.
fn newest_version(versions: &[ModVersion]) -> Option<&ModVersion> {
    versions.iter().max_by_key(|v| published_timestamp_ms(v))
}

fn published_timestamp_ms(version: &ModVersion) -> i64 {
    chrono::DateTime::parse_from_rfc3339(&version.date_published)
        .map(|dt| dt.timestamp_millis())
        .unwrap_or(0)
}

// match by display name, filename stem (no extension), or full filename so
// `mod delete demo Sodium` / `sodium.jar` / `sodium-neoforge-...jar` all
// resolve to the same entry. `mod list` shows the display name, which was
// previously impossible to type back.

pub(crate) fn find_entry_by_stem<'a>(
    entries: &'a [ContentEntry],
    target: &str,
) -> Option<&'a ContentEntry> {
    entries.iter().find(|entry| {
        if entry.name.eq_ignore_ascii_case(target) {
            return true;
        }
        if entry.file_stem.eq_ignore_ascii_case(target) {
            return true;
        }
        entry
            .path
            .file_name()
            .and_then(|n| n.to_str())
            .is_some_and(|file_name| {
                file_name.eq_ignore_ascii_case(target)
                    || file_name
                        .strip_suffix(".jar")
                        .is_some_and(|stem| stem.eq_ignore_ascii_case(target))
            })
    })
}

fn list_entries(instance: &str, scan: Scanner) -> CliResult {
    let instances_dir = crate::config::SETTINGS.paths.resolve_instances_dir();
    require_instance(&instances_dir, instance)?;
    let rows = scan(&instances_dir, instance)
        .into_iter()
        .map(|entry| {
            vec![
                entry.name,
                if entry.enabled {
                    "enabled".to_string()
                } else {
                    "disabled".to_string()
                },
            ]
        })
        .collect::<Vec<_>>();

    print_table(&["Name", "State"], &rows);
    Ok(())
}

fn toggle_entry(
    instance: &str,
    target: &str,
    should_enable: bool,
    kind: &str,
    scan: Scanner,
) -> CliResult {
    let instances_dir = crate::config::SETTINGS.paths.resolve_instances_dir();
    require_instance(&instances_dir, instance)?;
    let entries = scan(&instances_dir, instance);
    let entry = find_entry_by_stem(&entries, target)
        .ok_or_else(|| io::Error::other(format!("{} '{}' not found", kind, target)))?;

    if entry.enabled == should_enable {
        println!(
            "Already {}d.",
            if should_enable { "enable" } else { "disable" }
        );
        return Ok(());
    }

    crate::instance::content::mods::toggle_entry(entry)?;
    println!(
        "{}d '{}'.",
        if should_enable { "Enable" } else { "Disable" },
        entry.name
    );
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::{find_entry_by_stem, newest_version};
    use crate::instance::ContentEntry;
    use crate::net::modrinth::{ModDependency, ModFile, ModHashes, ModVersion};
    use std::path::PathBuf;

    fn entry(file_stem: &str) -> ContentEntry {
        ContentEntry {
            file_stem: file_stem.to_string(),
            name: file_stem.to_string(),
            description: String::new(),
            enabled: true,
            icon_bytes: None,
            path: PathBuf::from(file_stem),
            icon_lines: None,
        }
    }

    fn version(id: &str, date_published: &str) -> ModVersion {
        ModVersion {
            id: id.to_string(),
            name: id.to_string(),
            version_number: id.to_string(),
            game_versions: vec!["1.20.1".to_string()],
            loaders: vec!["fabric".to_string()],
            files: vec![ModFile {
                url: "https://example.com/mod.jar".to_string(),
                filename: format!("{id}.jar"),
                size: 1024,
                hashes: ModHashes {
                    sha1: Some("abc".to_string()),
                    sha512: None,
                },
            }],
            dependencies: vec![ModDependency {
                project_id: None,
                dependency_type: "required".to_string(),
                version_id: None,
            }],
            date_published: date_published.to_string(),
        }
    }

    #[test]
    fn matches_by_stem_case_insensitively() {
        let entries = vec![entry("Sodium"), entry("Lithium")];
        let found = find_entry_by_stem(&entries, "sOdIuM").expect("entry should match");
        assert_eq!(found.file_stem, "Sodium");
    }

    #[test]
    fn returns_none_for_missing_stem() {
        let entries = vec![entry("Sodium")];
        assert!(find_entry_by_stem(&entries, "iris").is_none());
    }

    #[test]
    fn matches_display_name_when_it_differs_from_stem() {
        // `mod list` shows the fabric.mod.json display name, not the file
        // name; typing the displayed name back must resolve to the entry
        let entries = vec![ContentEntry {
            file_stem: "sodium".to_string(),
            name: "Sodium".to_string(),
            description: String::new(),
            enabled: true,
            icon_bytes: None,
            path: PathBuf::from("sodium.jar"),
            icon_lines: None,
        }];
        let found = find_entry_by_stem(&entries, "Sodium").expect("display name should match");
        assert_eq!(found.file_stem, "sodium");
        let with_ext = find_entry_by_stem(&entries, "sodium.jar").expect("filename should match");
        assert_eq!(with_ext.file_stem, "sodium");
        let case_insensitive =
            find_entry_by_stem(&entries, "SODIUM.JAR").expect("filename should match case-insensitively");
        assert_eq!(case_insensitive.file_stem, "sodium");
        // a name that matches nothing still resolves to None
        assert!(find_entry_by_stem(&entries, "sodium-neoforge").is_none());
    }

    #[test]
    fn picks_newest_by_publish_date() {
        let versions = vec![
            version("old", "2023-01-01T00:00:00Z"),
            version("new", "2024-06-15T12:30:00Z"),
            version("middle", "2023-06-01T00:00:00Z"),
        ];
        let picked = newest_version(&versions).expect("a newest version should exist");
        assert_eq!(picked.id, "new");
    }

    #[test]
    fn newest_version_handles_empty_list() {
        assert!(newest_version(&[]).is_none());
    }
}
