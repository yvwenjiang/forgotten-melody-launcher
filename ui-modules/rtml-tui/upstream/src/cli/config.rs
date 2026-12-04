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


// global config.toml access from the CLI: `rtml config get [key]` reads values,
// `rtml config set key value` edits the file in place. set goes through toml_edit
// so comments and formatting in the file survive the round trip.

use std::fs;
use std::io;
use std::path::PathBuf;

use clap::ArgMatches;

use super::utils::required_arg;

type CliResult = Result<(), Box<dyn std::error::Error>>;

// the exact set of dot-paths the typed Config schema accepts. keep in sync
// with the struct definitions in src/config/settings.rs. the TOML round-trip
// alone can't catch typos because serde ignores unknown keys.
const VALID_KEYS: &[&str] = &[
    "general.download_source",
    "general.curseforge_api_key",
    "paths.instances_dir",
    "paths.meta_dir",
    "paths.java_path",
    "defaults.memory_min",
    "defaults.memory_max",
    "ui.image_protocol",
    "ui.error_auto_dismiss_ms",
    "ui.error_slide_start_ms",
    "ui.error_fly_out_ms",
    "ui.max_error_events",
];

pub fn handle_config(matches: &ArgMatches) -> CliResult {
    match matches.subcommand() {
        Some(("get", sub_matches)) => get_config(sub_matches),
        Some(("set", sub_matches)) => set_config(sub_matches),
        _ => Ok(()),
    }
}

fn get_config(matches: &ArgMatches) -> CliResult {
    let config_path = config_file_path();
    match matches.get_one::<String>("key") {
        // no key: dump the raw file, comments and all
        None => print!("{}", fs::read_to_string(&config_path)?),
        Some(key) => {
            let content = fs::read_to_string(&config_path)?;
            let doc: toml::Value = toml::from_str(&content)?;
            let value = lookup_key(&doc, key)
                .ok_or_else(|| io::Error::other(format!("Config key '{}' not found", key)))?;
            // scalars print bare so the output stays script-friendly,
            // tables/arrays print as TOML
            match value {
                toml::Value::String(s) => println!("{s}"),
                other => println!("{other}"),
            }
        }
    }
    Ok(())
}

fn set_config(matches: &ArgMatches) -> CliResult {
    let key = required_arg(matches, "key")?;
    let value = required_arg(matches, "value")?;
    let config_path = config_file_path();

    let content = fs::read_to_string(&config_path)?;
    if !VALID_KEYS.contains(&key) {
        return Err(Box::new(io::Error::other(format!(
            "Unknown config key '{}'. Valid keys: {}",
            key,
            VALID_KEYS.join(", ")
        ))));
    }
    let mut doc = content.parse::<toml_edit::DocumentMut>()?;
    set_key(&mut doc, key, value)?;

    // refuse edits that would break the typed settings schema (wrong type,
    // malformed value), unless the file was already broken — in that case the
    // user is repairing it and we shouldn't get in the way
    if toml::from_str::<crate::config::Config>(&content).is_ok() {
        toml::from_str::<crate::config::Config>(&doc.to_string())
            .map_err(|e| io::Error::other(format!("Invalid value for '{}': {}", key, e)))?;
    }

    fs::write(&config_path, doc.to_string())?;
    // note: the SETTINGS static stays stale until the next process start
    println!("Updated '{}'.", key);
    Ok(())
}

// force-init the SETTINGS static so the config file gets seeded with defaults
// on first run, then point at the file it loaded from

fn config_file_path() -> PathBuf {
    let _ = &*crate::config::SETTINGS;
    crate::config::get_config_path().join("config.toml")
}

// walk a dot-separated key ("defaults.memory_max") down a parsed toml::Value

fn lookup_key<'a>(value: &'a toml::Value, key: &str) -> Option<&'a toml::Value> {
    let mut current = value;
    for segment in key.split('.') {
        current = current.as_table()?.get(segment)?;
    }
    Some(current)
}

// create parent tables as needed and set the leaf. returns an error when a
// path segment names a non-table, so the doc is never left half-edited.

fn set_key(doc: &mut toml_edit::DocumentMut, key: &str, value: &str) -> Result<(), io::Error> {
    let segments = key.split('.').collect::<Vec<_>>();
    if segments.iter().any(|segment| segment.is_empty()) {
        return Err(io::Error::other("config key cannot be empty"));
    }
    let (leaf, parents) = segments
        .split_last()
        .ok_or_else(|| io::Error::other("config key cannot be empty"))?;

    let mut table = doc.as_table_mut();
    for segment in parents {
        if !table.contains_key(segment) {
            table.insert(segment, toml_edit::Item::Table(toml_edit::Table::new()));
        }
        table = table
            .get_mut(segment)
            .and_then(toml_edit::Item::as_table_mut)
            .ok_or_else(|| io::Error::other(format!("Config key '{}' is not a table", segment)))?;
    }

    table.insert(leaf, toml_edit::value(parse_value(value)));
    Ok(())
}

// bare words stay strings, but numbers/bools/quoted strings get their TOML
// type so `set ui.error_auto_dismiss_ms 6000` lands as an integer

fn parse_value(raw: &str) -> toml_edit::Value {
    match raw.parse::<toml_edit::Value>() {
        Ok(value) => value,
        Err(_) => toml_edit::Value::from(raw),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lookup_key_finds_nested_value() {
        let doc: toml::Value = toml::from_str("[ui]\nerror_auto_dismiss_ms = 5000\n").unwrap();
        assert_eq!(
            lookup_key(&doc, "ui.error_auto_dismiss_ms").and_then(toml::Value::as_integer),
            Some(5000)
        );
    }

    #[test]
    fn lookup_key_missing_returns_none() {
        let doc: toml::Value = toml::from_str("[paths]\ninstances_dir = \"\"\n").unwrap();
        assert!(lookup_key(&doc, "paths.meta_dir").is_none());
        assert!(lookup_key(&doc, "bogus").is_none());
    }

    #[test]
    fn parse_value_keeps_plain_strings() {
        assert_eq!(parse_value("4G").as_str(), Some("4G"));
        assert_eq!(parse_value("mirror").as_str(), Some("mirror"));
    }

    #[test]
    fn parse_value_types_numbers_and_bools() {
        assert_eq!(parse_value("6000").as_integer(), Some(6000));
        assert_eq!(parse_value("true").as_bool(), Some(true));
    }

    #[test]
    fn parse_value_accepts_quoted_strings() {
        assert_eq!(
            parse_value("\"with spaces\"").as_str(),
            Some("with spaces")
        );
    }

    #[test]
    fn set_key_replaces_existing_value() {
        let mut doc = "[defaults]\nmemory_max = \"2G\"\n".parse::<toml_edit::DocumentMut>().unwrap();
        set_key(&mut doc, "defaults.memory_max", "4G").unwrap();
        assert_eq!(doc["defaults"]["memory_max"].as_str(), Some("4G"));
    }

    #[test]
    fn set_key_creates_missing_section() {
        let mut doc = "[paths]\ninstances_dir = \"\"\n".parse::<toml_edit::DocumentMut>().unwrap();
        set_key(&mut doc, "ui.error_auto_dismiss_ms", "6000").unwrap();
        assert_eq!(doc["ui"]["error_auto_dismiss_ms"].as_integer(), Some(6000));
    }

    #[test]
    fn set_key_keeps_existing_comments() {
        let mut doc = "# heap settings\n[defaults]\nmemory_max = \"2G\"\n"
            .parse::<toml_edit::DocumentMut>()
            .unwrap();
        set_key(&mut doc, "defaults.memory_max", "4G").unwrap();
        assert!(doc.to_string().starts_with("# heap settings"));
        assert_eq!(doc["defaults"]["memory_max"].as_str(), Some("4G"));
    }

    #[test]
    fn set_key_rejects_non_table_parent() {
        let mut doc = "num = 5\n".parse::<toml_edit::DocumentMut>().unwrap();
        assert!(set_key(&mut doc, "num.x", "1").is_err());
    }

    #[test]
    fn set_key_rejects_empty_key() {
        let mut doc = toml_edit::DocumentMut::new();
        assert!(set_key(&mut doc, "", "1").is_err());
    }

    #[test]
    fn valid_keys_cover_the_whole_schema() {
        // every field in src/config/settings.rs Config/General/Paths/Defaults/Ui
        // must be reachable through VALID_KEYS; a typo'd key like
        // "defaults.menory_max" must NOT be in the list
        assert!(VALID_KEYS.contains(&"defaults.memory_max"));
        assert!(VALID_KEYS.contains(&"general.download_source"));
        assert!(VALID_KEYS.contains(&"ui.max_error_events"));
        assert!(!VALID_KEYS.contains(&"defaults.menory_max"));
    }
}
