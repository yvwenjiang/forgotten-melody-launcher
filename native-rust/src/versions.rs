/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

// 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
//
// 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
// 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

//! 本地版本列表扫描（`versions/` 目录）。
//!
//! 目标：启动器打开时「秒出」版本列表。做法：
//! 1. 只读 `<id>/<id>.json` 一次，取排序/展示需要的少数字段；
//! 2. 多线程并行扫描（磁盘 IO 与 JSON 解析都能重叠）；
//! 3. 进程内缓存：以 `(路径, 大小, mtime)` 为键，重复刷新（切页签/校验后）几乎零成本；
//! 4. 一次调用同时返回「已安装」与「未完成安装」两个列表，避免 Java 侧扫两遍目录。

use crate::json::Value;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

/// 未完成安装的版本目录里允许存在的条目（只有这些不算「装过东西」）。
const INTERMEDIATE_MARKER: &str = ".mclauncher-intermediate";

/// 一个本地版本目录的摘要。
#[derive(Clone, Debug)]
pub struct Entry {
    pub id: String,
    /// release / snapshot / old_beta / old_alpha（来自 JSON 的 type）。
    pub kind: String,
    /// 官方 JSON 里的 releaseTime（没有则用 time，再没有用空串）。
    pub release_time: String,
    pub inherits_from: String,
    /// 基础 Minecraft 版本（从 id / inheritsFrom 推断）。
    pub base: String,
    /// 加载器：vanilla / fabric / quilt / forge / neoforge / optifine / modpack。
    pub loader: String,
    /// 版本 JSON 声明的 Java 主版本（0=未声明）。
    pub java_major: i64,
    /// JSON 字节数（用于界面显示/诊断）。
    pub size: u64,
    /// 是否是中间版本（加载器/基版，不在列表里显示）。
    pub intermediate: bool,
    /// 是否缺少 JSON（未完成安装）。
    pub broken: bool,
}

impl Entry {
    fn to_json(&self) -> String {
        format!(
            "{{\"id\":{},\"type\":{},\"releaseTime\":{},\"inheritsFrom\":{},\"base\":{},\
             \"loader\":{},\"javaMajor\":{},\"size\":{},\"intermediate\":{},\"broken\":{}}}",
            json_str(&self.id),
            json_str(&self.kind),
            json_str(&self.release_time),
            json_str(&self.inherits_from),
            json_str(&self.base),
            json_str(&self.loader),
            self.java_major,
            self.size,
            self.intermediate,
            self.broken
        )
    }
}

fn json_str(value: &str) -> String {
    let mut out = String::with_capacity(value.len() + 2);
    out.push('"');
    for ch in value.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

/// 扫描结果（已排序：新的在前，同时间按名字倒序）。
pub struct Scan {
    pub installed: Vec<Entry>,
    pub incomplete: Vec<Entry>,
    pub elapsed_ms: u128,
}

fn cache() -> &'static Mutex<HashMap<PathBuf, (u64, u64, Entry)>> {
    static CACHE: std::sync::OnceLock<Mutex<HashMap<PathBuf, (u64, u64, Entry)>>> =
        std::sync::OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

/// 扫描 `<game_dir>/versions`。
pub fn scan(game_dir: &Path) -> Scan {
    let start = std::time::Instant::now();
    let versions = game_dir.join("versions");
    let mut installed = Vec::new();
    let mut incomplete = Vec::new();
    let dirs: Vec<PathBuf> = match fs::read_dir(&versions) {
        Ok(entries) => entries
            .flatten()
            .map(|e| e.path())
            .filter(|p| p.is_dir())
            .collect(),
        Err(_) => {
            return Scan {
                installed,
                incomplete,
                elapsed_ms: start.elapsed().as_millis(),
            }
        }
    };

    // 小目录没必要起线程；数量多时按 CPU 并行。
    let workers = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(4)
        .clamp(2, 8)
        .min(dirs.len().max(1));
    let next = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let dirs = Arc::new(dirs);
    let found = Arc::new(Mutex::new(Vec::<Entry>::new()));
    let mut handles = Vec::new();
    for _ in 0..workers {
        let dirs = Arc::clone(&dirs);
        let next = Arc::clone(&next);
        let found = Arc::clone(&found);
        handles.push(std::thread::spawn(move || {
            loop {
                let index = next.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                if index >= dirs.len() {
                    break;
                }
                if let Some(entry) = read_entry(&dirs[index]) {
                    if let Ok(mut list) = found.lock() {
                        list.push(entry);
                    }
                }
            }
        }));
    }
    for handle in handles {
        let _ = handle.join();
    }

    let mut entries = found.lock().map(|mut l| std::mem::take(&mut *l)).unwrap_or_default();
    entries.sort_by(|a, b| {
        b.release_time
            .cmp(&a.release_time)
            .then_with(|| b.id.to_lowercase().cmp(&a.id.to_lowercase()))
    });
    for entry in entries {
        if entry.broken {
            incomplete.push(entry);
        } else {
            installed.push(entry);
        }
    }
    Scan {
        installed,
        incomplete,
        elapsed_ms: start.elapsed().as_millis(),
    }
}

/// 读取单个版本目录；目录里什么也没有时返回 None。
fn read_entry(dir: &Path) -> Option<Entry> {
    let id = dir.file_name()?.to_string_lossy().to_string();
    if id.starts_with('.') {
        return None;
    }
    let json = dir.join(format!("{id}.json"));
    let intermediate = dir.join(INTERMEDIATE_MARKER).exists();
    let meta = fs::metadata(&json).ok();
    if meta.is_none() {
        // 没有 JSON：只有存在实际文件才算「未完成安装」，空目录直接忽略。
        let has_files = fs::read_dir(dir)
            .map(|mut it| it.any(|e| e.is_ok()))
            .unwrap_or(false);
        if !has_files || intermediate {
            return None;
        }
        let mut entry = entry_from_id(&id);
        entry.broken = true;
        entry.intermediate = false;
        return Some(entry);
    }
    let meta = meta?;
    let len = meta.len();
    let mtime = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map(|d| d.as_secs())
        .unwrap_or(0);
    if let Ok(guard) = cache().lock() {
        if let Some((cached_len, cached_mtime, entry)) = guard.get(dir) {
            if *cached_len == len && *cached_mtime == mtime {
                let mut copy = entry.clone();
                copy.intermediate = intermediate;
                return Some(copy);
            }
        }
    }
    let mut entry = entry_from_id(&id);
    entry.size = len;
    entry.intermediate = intermediate;
    if let Ok(bytes) = fs::read(&json) {
        // 只取 4 个顶层字段：逐字节扫描比解析整个（可能上百 KB 的）JSON 快一个数量级。
        if let Some(kind) = fast_string(&bytes, b"\"type\"") {
            if !kind.is_empty() {
                entry.kind = kind;
            }
        }
        entry.release_time = fast_string(&bytes, b"\"releaseTime\"")
            .filter(|s| !s.is_empty())
            .or_else(|| fast_string(&bytes, b"\"time\""))
            .unwrap_or_default();
        entry.inherits_from =
            fast_string(&bytes, b"\"inheritsFrom\"").unwrap_or_default();
        entry.java_major = fast_number(&bytes, b"\"majorVersion\"").unwrap_or(0);
        if !entry.inherits_from.is_empty() {
            entry.base = base_of(&entry.inherits_from);
        }
    }
    if let Ok(mut guard) = cache().lock() {
        if guard.len() > 4096 {
            guard.clear();
        }
        guard.insert(dir.to_path_buf(), (len, mtime, entry.clone()));
    }
    Some(entry)
}

/// 在 JSON 字节流里找 `"key"`，返回其后字符串字段的值（处理 `\"` 与 `\\` 转义）。
fn fast_string(bytes: &[u8], key: &[u8]) -> Option<String> {
    let start = find(bytes, key)? + key.len();
    let mut i = start;
    while i < bytes.len() && bytes[i] != b':' {
        i += 1;
    }
    i += 1;
    while i < bytes.len() && matches!(bytes[i], b' ' | b'\t' | b'\r' | b'\n') {
        i += 1;
    }
    if i >= bytes.len() || bytes[i] != b'"' {
        return None;
    }
    i += 1;
    let mut out = Vec::new();
    while i < bytes.len() && bytes[i] != b'"' {
        if bytes[i] == b'\\' && i + 1 < bytes.len() {
            i += 1;
            // \uXXXX：直接按 UTF-8 写入解码后的字符（字段值基本是 ASCII，简单处理足够）
            if bytes[i] == b'u' && i + 4 < bytes.len() {
                if let Ok(hex) = std::str::from_utf8(&bytes[i + 1..i + 5]) {
                    if let Ok(code) = u32::from_str_radix(hex, 16) {
                        if let Some(ch) = char::from_u32(code) {
                            let mut buf = [0u8; 4];
                            out.extend_from_slice(ch.encode_utf8(&mut buf).as_bytes());
                            i += 5;
                            continue;
                        }
                    }
                }
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8(out).ok()
}

/// 找 `"key"` 后的整数字段。
fn fast_number(bytes: &[u8], key: &[u8]) -> Option<i64> {
    let start = find(bytes, key)? + key.len();
    let mut i = start;
    while i < bytes.len() && bytes[i] != b':' {
        i += 1;
    }
    i += 1;
    while i < bytes.len() && matches!(bytes[i], b' ' | b'\t') {
        i += 1;
    }
    let begin = i;
    if i < bytes.len() && bytes[i] == b'-' {
        i += 1;
    }
    while i < bytes.len() && bytes[i].is_ascii_digit() {
        i += 1;
    }
    if i == begin {
        return None;
    }
    std::str::from_utf8(&bytes[begin..i]).ok()?.parse().ok()
}

/// 朴素子串查找（needle 都很短，逐字节比较足够快）。
fn find(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || haystack.len() < needle.len() {
        return None;
    }
    let first = needle[0];
    let last = haystack.len() - needle.len();
    let mut i = 0;
    while i <= last {
        if haystack[i] == first && &haystack[i..i + needle.len()] == needle {
            return Some(i);
        }
        i += 1;
    }
    None
}

fn entry_from_id(id: &str) -> Entry {
    Entry {
        id: id.to_string(),
        kind: "release".to_string(),
        release_time: String::new(),
        inherits_from: String::new(),
        base: base_of(id),
        loader: loader_of(id),
        java_major: 0,
        size: 0,
        intermediate: false,
        broken: false,
    }
}

/// 从版本 ID 推断基础 Minecraft 版本（与 Java 侧 `Compatibility.baseVersion` 一致）。
pub fn base_of(id: &str) -> String {
    let lower = id.to_ascii_lowercase();
    if let Some(pos) = lower.find("-forge-") {
        return id[..pos].to_string();
    }
    if let Some(pos) = lower.find("-neoforge-") {
        return id[..pos].to_string();
    }
    if lower.starts_with("fabric-loader-") || lower.starts_with("quilt-loader-") {
        let rest = &id["fabric-loader-".len().min(id.len())..];
        // rest 形如 <loader>-<mc>[-2]
        let mut parts: Vec<&str> = rest.split('-').collect();
        if parts.len() >= 3
            && parts
                .last()
                .map(|p| p.chars().all(|c| c.is_ascii_digit()) && !p.is_empty())
                .unwrap_or(false)
        {
            parts.pop();
        }
        if parts.len() >= 2 {
            return parts.last().unwrap_or(&"").to_string();
        }
        return String::new();
    }
    if let Some(pos) = id.find("-OptiFine_") {
        return id[..pos].to_string();
    }
    let digits: String = id
        .split('-')
        .next()
        .unwrap_or("")
        .chars()
        .take_while(|c| c.is_ascii_digit() || *c == '.')
        .collect();
    if digits.matches('.').count() >= 1 {
        digits
    } else {
        String::new()
    }
}

/// 从版本 ID 判断加载器类型。
pub fn loader_of(id: &str) -> String {
    let lower = id.to_ascii_lowercase();
    if lower.contains("neoforge") {
        "neoforge"
    } else if lower.contains("forge") {
        "forge"
    } else if lower.contains("quilt") {
        "quilt"
    } else if lower.contains("fabric") {
        "fabric"
    } else if lower.contains("optifine") {
        "optifine"
    } else {
        "vanilla"
    }
    .to_string()
}

/// 序列化为 JSON（供 JNI 返回）。
pub fn scan_json(game_dir: &Path) -> String {
    let result = scan(game_dir);
    let mut out = String::with_capacity(256 + result.installed.len() * 160);
    out.push_str("{\"ok\":true,\"elapsedMs\":");
    out.push_str(&result.elapsed_ms.to_string());
    out.push_str(",\"installed\":[");
    for (i, entry) in result.installed.iter().enumerate() {
        if i > 0 {
            out.push(',');
        }
        out.push_str(&entry.to_json());
    }
    out.push_str("],\"incomplete\":[");
    for (i, entry) in result.incomplete.iter().enumerate() {
        if i > 0 {
            out.push(',');
        }
        out.push_str(&entry.to_json());
    }
    out.push_str("]}");
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn base_version_from_ids() {
        assert_eq!(base_of("1.7.10-Forge10.13.4.1614-1.7.10"), "1.7.10");
        assert_eq!(base_of("1.20.1-forge-47.2.0"), "1.20.1");
        assert_eq!(base_of("1.21-neoforge-21.0.1"), "1.21");
        assert_eq!(base_of("fabric-loader-0.15.0-1.20.1"), "1.20.1");
        assert_eq!(base_of("fabric-loader-0.15.0-1.20.1-2"), "1.20.1");
        assert_eq!(base_of("1.12.2-OptiFine_HD_U_G5"), "1.12.2");
        assert_eq!(base_of("1.20.1"), "1.20.1");
    }

    #[test]
    fn loader_detection() {
        assert_eq!(loader_of("1.20.1"), "vanilla");
        assert_eq!(loader_of("fabric-loader-0.15-1.20.1"), "fabric");
        assert_eq!(loader_of("1.19.2-forge-43.2.0"), "forge");
        assert_eq!(loader_of("1.21-neoforge-21.0.1"), "neoforge");
    }

    #[test]
    fn scan_finds_installed_and_broken() {
        let dir = std::env::temp_dir().join(format!("mcscan-{}", std::process::id()));
        let versions = dir.join("versions");
        fs::create_dir_all(versions.join("1.20.1")).unwrap();
        fs::write(
            versions.join("1.20.1/1.20.1.json"),
            r#"{"id":"1.20.1","type":"release","releaseTime":"2023-06-12T13:00:00+00:00",
                "javaVersion":{"majorVersion":17}}"#,
        )
        .unwrap();
        fs::create_dir_all(versions.join("broken-one")).unwrap();
        fs::write(versions.join("broken-one/some.jar"), b"x").unwrap();
        fs::create_dir_all(versions.join("fabric-loader-0.15.0-1.20.1")).unwrap();
        fs::write(
            versions.join("fabric-loader-0.15.0-1.20.1/fabric-loader-0.15.0-1.20.1.json"),
            r#"{"id":"fabric-loader-0.15.0-1.20.1","inheritsFrom":"1.20.1",
                "releaseTime":"2024-01-01T00:00:00+00:00"}"#,
        )
        .unwrap();
        let first = scan(&dir);
        assert_eq!(first.installed.len(), 2);
        assert_eq!(first.incomplete.len(), 1);
        assert_eq!(first.incomplete[0].id, "broken-one");
        assert_eq!(first.installed[0].id, "fabric-loader-0.15.0-1.20.1");
        assert_eq!(first.installed[0].base, "1.20.1");
        assert_eq!(first.installed[0].loader, "fabric");
        let vanilla = first.installed.iter().find(|e| e.id == "1.20.1").unwrap();
        assert_eq!(vanilla.java_major, 17);
        // 第二次扫描命中缓存，结果一致
        let again = scan(&dir);
        assert_eq!(again.installed.len(), 2);
        let _ = fs::remove_dir_all(&dir);
    }
}
