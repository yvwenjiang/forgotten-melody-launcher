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

//! 加载器目录：Fabric / Quilt / Forge / NeoForge 的可用版本列表。
//!
//! 这部分原来在 Java 的 `mc/ModLoaders.java` 里（约 450 行 HTTP + JSON/XML 解析），
//! 现在挪到这里。理由是它同样**没有界面语义**，只是「取元数据 → 归一化成字符串数组」，
//! 而且和内容服务共用同一套 HTTP 客户端。
//!
//! 留在 Java 的是**安装编排**（下载安装器、起子进程、写 profile JSON）——那部分要管
//! 子进程生死和游戏目录布局，属于"状态与生命周期"，不适合跨语言搬。
//!
//! 输出只有一种形状：JSON 字符串数组，新的在前。

use crate::http::{url_encode, Http};
use crate::json::Value;

/// 官方基地址（请求里给的镜像地址失败时回退到这些）。
const OFFICIAL_FABRIC: &str = "https://meta.fabricmc.net";
const OFFICIAL_QUILT: &str = "https://meta.quiltmc.org";
const OFFICIAL_NEOFORGE_MAVEN: &str = "https://maven.neoforged.net/releases";
const OFFICIAL_FORGE_PROMOS: &str =
    "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";

/// 版本列表请求。
pub struct VersionsRequest {
    /// `fabric` / `quilt` / `forge` / `neoforge`。
    pub kind: String,
    /// `game`（该加载器支持哪些游戏版本）或 `loader`（某游戏版本可用的加载器版本）。
    pub mode: String,
    /// `mode=loader` 时必填。
    pub mc: String,
    pub fabric_meta: String,
    pub quilt_meta: String,
    pub neoforge_maven: String,
    pub forge_promotions: String,
}

impl VersionsRequest {
    pub fn from_json(v: &Value) -> VersionsRequest {
        VersionsRequest {
            kind: normalize_kind(v.get("type").and_then(|x| x.as_str()).unwrap_or("")),
            mode: v
                .get("mode")
                .and_then(|x| x.as_str())
                .unwrap_or("loader")
                .to_string(),
            mc: v.get("mc").and_then(|x| x.as_str()).unwrap_or("").to_string(),
            fabric_meta: non_empty(v, "fabricMeta", OFFICIAL_FABRIC),
            quilt_meta: non_empty(v, "quiltMeta", OFFICIAL_QUILT),
            neoforge_maven: non_empty(v, "neoforgeMaven", OFFICIAL_NEOFORGE_MAVEN),
            forge_promotions: non_empty(v, "forgePromotions", OFFICIAL_FORGE_PROMOS),
        }
    }
}

fn non_empty(v: &Value, key: &str, fallback: &str) -> String {
    match v.get(key).and_then(|x| x.as_str()) {
        Some(s) if !s.trim().is_empty() => s.trim_end_matches('/').to_string(),
        _ => fallback.to_string(),
    }
}

fn normalize_kind(raw: &str) -> String {
    match raw.trim().to_ascii_lowercase().as_str() {
        "fabric" | "fabric-loader" => "fabric".to_string(),
        "quilt" | "quilt-loader" => "quilt".to_string(),
        "forge" => "forge".to_string(),
        "neoforge" | "neo-forge" => "neoforge".to_string(),
        other => other.to_string(),
    }
}

/// 取列表。`mode=game` 返回该加载器支持的游戏版本，`mode=loader` 返回某游戏版本的加载器版本。
pub fn versions(req: &VersionsRequest) -> Result<Value, String> {
    let http = Http::new(20)?;
    let list = if req.mode == "game" {
        game_versions(&http, req)?
    } else {
        if req.mc.trim().is_empty() {
            return Err("缺少 mc 版本".to_string());
        }
        loader_versions(&http, req)?
    };
    let mut out = Value::Arr(Vec::new());
    for item in list {
        out.push(Value::Str(item));
    }
    Ok(out)
}

fn game_versions(http: &Http, req: &VersionsRequest) -> Result<Vec<String>, String> {
    match req.kind.as_str() {
        "fabric" => fabric_like_game_versions(http, &req.fabric_meta, "v2", OFFICIAL_FABRIC),
        "quilt" => fabric_like_game_versions(http, &req.quilt_meta, "v3", OFFICIAL_QUILT),
        "forge" => forge_game_versions(http, &req.forge_promotions),
        "neoforge" => neoforge_game_versions(http, req),
        other => Err(format!("未知加载器：{other}")),
    }
}

fn fabric_like_game_versions(
    http: &Http,
    base: &str,
    api: &str,
    official: &str,
) -> Result<Vec<String>, String> {
    let text = get_with_fallback(
        http,
        &format!("{base}/{api}/versions/game"),
        &format!("{official}/{api}/versions/game"),
    )?;
    let root = Value::parse(&text)?;
    let mut out = Vec::new();
    if let Some(items) = root.as_arr() {
        for item in items {
            // 官方响应是对象；个别镜像/旧版本会直接给字符串，两种都吃下。
            let version = item
                .get("version")
                .and_then(|v| v.as_str())
                .or_else(|| item.as_str())
                .unwrap_or("");
            if !version.is_empty() {
                out.push(version.to_string());
            }
        }
    }
    Ok(out)
}

fn forge_promos(http: &Http, base: &str) -> Result<Value, String> {
    let text = get_with_fallback(http, base, OFFICIAL_FORGE_PROMOS)?;
    let root = Value::parse(&text)?;
    Ok(root.get("promos").cloned().unwrap_or_else(Value::obj))
}

fn forge_game_versions(http: &Http, base: &str) -> Result<Vec<String>, String> {
    let promos = forge_promos(http, base)?;
    let mut seen: Vec<String> = Vec::new();
    if let Some(map) = promos.as_obj() {
        for key in map.keys() {
            // "1.20.1-recommended" → "1.20.1"
            if let Some(dash) = key.find('-') {
                if dash > 0 {
                    let mc = &key[..dash];
                    if !seen.iter().any(|v| v == mc) {
                        seen.push(mc.to_string());
                    }
                }
            }
        }
    }
    seen.reverse(); // 新的在前（promos 是按 JSON 字典序给的，反转后习惯上够用）
    Ok(seen)
}

fn neoforge_versions(http: &Http, req: &VersionsRequest) -> Result<Vec<String>, String> {
    let text = get_with_fallback(
        http,
        &format!(
            "{}/net/neoforged/neoforge/maven-metadata.xml",
            req.neoforge_maven
        ),
        &format!(
            "{}/net/neoforged/neoforge/maven-metadata.xml",
            OFFICIAL_NEOFORGE_MAVEN
        ),
    )?;
    let mut out = parse_version_tags(&text);
    out.reverse(); // maven 里旧的在前
    Ok(out)
}

fn neoforge_game_versions(http: &Http, req: &VersionsRequest) -> Result<Vec<String>, String> {
    let mut seen: Vec<String> = Vec::new();
    for version in neoforge_versions(http, req)? {
        if let Some(mc) = neoforge_mc_version(&version) {
            if !seen.iter().any(|v| v == &mc) {
                seen.push(mc);
            }
        }
    }
    Ok(seen)
}

fn loader_versions(http: &Http, req: &VersionsRequest) -> Result<Vec<String>, String> {
    match req.kind.as_str() {
        "fabric" => fabric_like_loader_versions(http, &req.fabric_meta, "v2", OFFICIAL_FABRIC, &req.mc),
        "quilt" => fabric_like_loader_versions(http, &req.quilt_meta, "v3", OFFICIAL_QUILT, &req.mc),
        "forge" => forge_loader_versions(http, &req.forge_promotions, &req.mc),
        "neoforge" => neoforge_loader_versions(http, req),
        other => Err(format!("未知加载器：{other}")),
    }
}

fn fabric_like_loader_versions(
    http: &Http,
    base: &str,
    api: &str,
    official: &str,
    mc: &str,
) -> Result<Vec<String>, String> {
    let path = format!("{api}/versions/loader/{}", url_encode(mc));
    let text = get_with_fallback(http, &format!("{base}/{path}"), &format!("{official}/{path}"))?;
    let root = Value::parse(&text)?;
    let mut out = Vec::new();
    if let Some(items) = root.as_arr() {
        for item in items {
            // 新格式：{"loader": {"version": "0.15.0"}, ...}；旧格式：{"version": "0.15.0"}
            let version = item
                .get("loader")
                .and_then(|l| l.get("version"))
                .and_then(|v| v.as_str())
                .or_else(|| item.get("version").and_then(|v| v.as_str()))
                .unwrap_or("");
            if !version.is_empty() {
                out.push(version.to_string());
            }
        }
    }
    Ok(out)
}

fn forge_loader_versions(http: &Http, base: &str, mc: &str) -> Result<Vec<String>, String> {
    let promos = forge_promos(http, base)?;
    let mut out: Vec<String> = Vec::new();
    for suffix in ["recommended", "latest"] {
        if let Some(version) = promos
            .get(&format!("{mc}-{suffix}"))
            .and_then(|v| v.as_str())
        {
            if !version.is_empty() && !out.iter().any(|v| v == version) {
                out.push(version.to_string());
            }
        }
    }
    Ok(out)
}

fn neoforge_loader_versions(http: &Http, req: &VersionsRequest) -> Result<Vec<String>, String> {
    let mut out = Vec::new();
    for version in neoforge_versions(http, req)? {
        if neoforge_mc_version(&version).as_deref() == Some(req.mc.as_str()) {
            out.push(version);
        }
    }
    Ok(out)
}

/// NeoForge 版本号 → Minecraft 版本号：`20.4.237` → `1.20.4`，`21.1.77` → `1.21.1`，
/// `21.0.x` → `1.21`。
///
/// 只接受 20.2–20.6 与 21.0–21.20（NeoForge 从 1.20.2 开始支持）；带 `-alpha`/`-beta`
/// 或 `+snapshot` 的构建一律忽略。规则与 Java 侧 `ModLoaders.neoforgeMcVersion` 一致。
pub fn neoforge_mc_version(version: &str) -> Option<String> {
    if version.is_empty() || version.contains('-') || version.contains('+') {
        return None;
    }
    let parts: Vec<&str> = version.split('.').collect();
    if parts.len() < 3 {
        return None;
    }
    let major: i32 = parts[0].parse().ok()?;
    let minor: i32 = parts[1].parse().ok()?;
    match (major, minor) {
        (20, 2..=6) => Some(format!("1.20.{minor}")),
        (21, 0..=20) => Some(if minor == 0 {
            "1.21".to_string()
        } else {
            format!("1.21.{minor}")
        }),
        _ => None,
    }
}

/// 从 maven-metadata.xml 里抠 `<version>…</version>`。
fn parse_version_tags(xml: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut rest = xml;
    while let Some(start) = rest.find("<version>") {
        let after = &rest[start + "<version>".len()..];
        match after.find("</version>") {
            Some(end) => {
                let value = after[..end].trim();
                if !value.is_empty() {
                    out.push(value.to_string());
                }
                rest = &after[end + "</version>".len()..];
            }
            None => break,
        }
    }
    out
}

fn get_with_fallback(http: &Http, primary: &str, official: &str) -> Result<String, String> {
    match http.get_text_retry(primary, 2) {
        Ok(text) => Ok(text),
        Err(first) => {
            if primary == official {
                return Err(first);
            }
            http.get_text_retry(official, 2)
                .map_err(|second| format!("{primary} → {first}；{official} → {second}"))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn kind_normalization() {
        assert_eq!(normalize_kind("Fabric"), "fabric");
        assert_eq!(normalize_kind("NeoForge"), "neoforge");
        assert_eq!(normalize_kind(" quilt-loader "), "quilt");
    }

    #[test]
    fn neoforge_mapping_matches_java_rules() {
        assert_eq!(neoforge_mc_version("20.2.88").as_deref(), Some("1.20.2"));
        assert_eq!(neoforge_mc_version("20.6.119").as_deref(), Some("1.20.6"));
        assert_eq!(neoforge_mc_version("21.0.167").as_deref(), Some("1.21"));
        assert_eq!(neoforge_mc_version("21.1.77").as_deref(), Some("1.21.1"));
        assert_eq!(neoforge_mc_version("21.20.1").as_deref(), Some("1.21.20"));
        // 以下都不该出现
        assert_eq!(neoforge_mc_version("20.1.100"), None);
        assert_eq!(neoforge_mc_version("22.1.0"), None);
        assert_eq!(neoforge_mc_version("21.1.77-beta"), None);
        assert_eq!(neoforge_mc_version("21.1"), None);
    }

    #[test]
    fn version_tags_are_extracted_in_order() {
        let xml = "<metadata><versioning><versions>\
                   <version>21.1.80</version><version>21.1.77</version>\
                   </versions></versioning></metadata>";
        assert_eq!(parse_version_tags(xml), vec!["21.1.80", "21.1.77"]);
    }

    #[test]
    fn request_defaults_to_official_bases() {
        let req = VersionsRequest::from_json(&Value::parse("{\"type\":\"fabric\",\"mode\":\"game\"}").unwrap());
        assert_eq!(req.fabric_meta, OFFICIAL_FABRIC);
        assert_eq!(req.neoforge_maven, OFFICIAL_NEOFORGE_MAVEN);
        // 尾斜杠会被吃掉，避免拼出 //v2
        let req = VersionsRequest::from_json(
            &Value::parse("{\"type\":\"quilt\",\"fabricMeta\":\"https://m.example/\"}").unwrap(),
        );
        assert_eq!(req.fabric_meta, "https://m.example");
        assert_eq!(req.quilt_meta, OFFICIAL_QUILT);
    }

    #[test]
    fn loader_mode_requires_mc_version() {
        let req = VersionsRequest::from_json(&Value::parse("{\"type\":\"forge\",\"mode\":\"loader\"}").unwrap());
        assert!(versions(&req).is_err());
    }
}
