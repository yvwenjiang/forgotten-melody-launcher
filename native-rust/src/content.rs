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

//! 内容服务：Modrinth / CurseForge 的搜索与文件列表。
//!
//! 这一层原来整个在 Java 侧（`mc/Modrinth.java` + `mc/CurseForge.java`，约 2000 行
//! HTTP + JSON 解析）。把它挪到 Rust 的理由很简单：它**没有任何界面与 JVM 语义**，
//! 只是「拼 URL → 取 JSON → 归一化字段」，而且下载核心本来就在这里，
//! 让同一份代码同时被 JNI（Java 界面）和 C ABI（非 Java 调用者）复用最省事。
//!
//! 输出格式刻意与 Java 侧 `FacadeContent.projectJson/versionJson` **完全一致**，
//! 这样上层界面（Swing / TUI / 网页）一行都不用改，只在 core 里换实现。
//!
//! 字段约定（对界面可见，改动要同步三处）：
//!
//! ```text
//! project: id slug title description author downloads iconUrl projectType source cfId
//! version: id name versionNumber gameVersions loaders fileName size versionType source cfId cfFileId
//! ```
//!
//! `gameVersions` / `loaders` 是**空格分隔的字符串**（不是数组）——与 Java 侧
//! `join()` 的结果一致，TUI 直接把它们拼进列表行，数组会打印成 `[1.20.1]`。

use crate::http::{url_encode, Http};
use crate::json::Value;

/// 与 Java `FacadeContent.projectJson` 对齐的项目字段名。
const PROJECT_TYPE_MOD: &str = "mod";

/// 搜索请求。字段名与 Java `FacadeContent.search(Map)` 的 body 一致。
pub struct SearchRequest {
    /// `modrinth` 或 `curseforge`。
    pub source: String,
    /// `mod` / `resourcepack` / `shader` / `modpack`。
    pub kind: String,
    pub query: String,
    pub loader: String,
    pub mc: String,
    pub sort: String,
    pub offset: i64,
    pub limit: i64,
    /// CurseForge API Key（走官方 API 时必填；MCIM 镜像不校验）。
    pub curseforge_key: String,
    /// 自定义 CurseForge 基地址（留空用镜像 → 官方）。
    pub curseforge_base: String,
}

/// 文件列表请求。
pub struct VersionsRequest {
    pub source: String,
    pub project_id: String,
    pub cf_id: i64,
    pub loader: String,
    pub mc: String,
    pub curseforge_key: String,
    pub curseforge_base: String,
}

impl SearchRequest {
    /// 从 `{"source":"modrinth","kind":"mod",...}` 解析；缺字段用默认值。
    pub fn from_json(v: &Value) -> SearchRequest {
        SearchRequest {
            source: normalize_source(&v.str_or("source", "modrinth")),
            kind: normalize_kind(&v.str_or("kind", "mod")),
            query: v.str_or("query", "").trim().to_string(),
            loader: v.str_or("loader", "").trim().to_string(),
            mc: v.str_or("mc", "").trim().to_string(),
            sort: v.str_or("sort", "relevance").trim().to_string(),
            offset: v.i64_or("offset", 0).max(0),
            limit: v.i64_or("limit", 24).clamp(1, 50),
            curseforge_key: v.str_or("curseforgeKey", ""),
            curseforge_base: v.str_or("curseforgeBase", ""),
        }
    }
}

impl VersionsRequest {
    pub fn from_json(v: &Value) -> VersionsRequest {
        VersionsRequest {
            source: normalize_source(&v.str_or("source", "modrinth")),
            project_id: v.str_or("projectId", "").trim().to_string(),
            cf_id: v.i64_or("cfId", 0),
            loader: v.str_or("loader", "").trim().to_string(),
            mc: v.str_or("mc", "").trim().to_string(),
            curseforge_key: v.str_or("curseforgeKey", ""),
            curseforge_base: v.str_or("curseforgeBase", ""),
        }
    }
}

fn normalize_source(s: &str) -> String {
    match s.trim().to_ascii_lowercase().as_str() {
        "curseforge" | "cf" => "curseforge".to_string(),
        _ => "modrinth".to_string(),
    }
}

fn normalize_kind(s: &str) -> String {
    match s.trim().to_ascii_lowercase().as_str() {
        "resourcepack" | "resourcepacks" => "resourcepack".to_string(),
        "shader" | "shaders" => "shader".to_string(),
        "modpack" | "modpacks" => "modpack".to_string(),
        _ => PROJECT_TYPE_MOD.to_string(),
    }
}

// ---------------------------------------------------------------- 搜索

/// 搜索内容，返回 `[{project}, ...]`。
pub fn search(req: &SearchRequest) -> Result<Value, String> {
    let http = Http::new(20)?;
    if req.source == "curseforge" {
        search_curseforge(&http, req)
    } else {
        search_modrinth(&http, req)
    }
}

fn search_modrinth(http: &Http, req: &SearchRequest) -> Result<Value, String> {
    // facets 形如 [["project_type:mod"],["categories:fabric"],["versions:1.20.1"]]
    let mut facets = format!("[[\"project_type:{}\"]", req.kind);
    if !req.loader.is_empty() && req.loader != "vanilla" {
        facets.push_str(",[\"categories:");
        facets.push_str(&req.loader);
        facets.push_str("\"]");
    }
    if !req.mc.is_empty() {
        facets.push_str(",[\"versions:");
        facets.push_str(&req.mc);
        facets.push_str("\"]");
    }
    facets.push(']');
    let url = format!(
        "https://api.modrinth.com/v2/search?limit={}&index={}&offset={}&query={}&facets={}",
        req.limit,
        url_encode(&req.sort),
        req.offset,
        url_encode(&req.query),
        url_encode(&facets)
    );
    let text = http.get_text(&url)?;
    let parsed = Value::parse(&text)?;
    let hits = parsed.get("hits").and_then(|v| v.as_arr()).cloned().unwrap_or_default();
    let mut out = Value::Arr(Vec::new());
    for hit in hits {
        out.push(project_from_hit(&hit, "modrinth"));
    }
    Ok(out)
}

fn project_from_hit(hit: &Value, source: &str) -> Value {
    let mut p = Value::obj();
    // Modrinth 的搜索结果是 project_id；部分接口给的是 id。两个都认。
    let id = if hit.get("project_id").and_then(|v| v.as_str()).is_some() {
        hit.str_or("project_id", "")
    } else {
        hit.str_or("id", "")
    };
    p.set("id", Value::Str(id));
    p.set("slug", Value::Str(hit.str_or("slug", "")));
    p.set("title", Value::Str(hit.str_or("title", "")));
    p.set("description", Value::Str(hit.str_or("description", "")));
    p.set("author", Value::Str(hit.str_or("author", "")));
    p.set("downloads", Value::Num(hit.i64_or("downloads", 0) as f64));
    p.set("iconUrl", Value::Str(hit.str_or("icon_url", "")));
    let kind = hit.str_or("project_type", "");
    p.set(
        "projectType",
        Value::Str(if kind.is_empty() { PROJECT_TYPE_MOD.to_string() } else { kind }),
    );
    p.set("source", Value::Str(source.to_string()));
    p.set("cfId", Value::Num(0.0));
    p
}

/// CurseForge 分类 id（与 Java `CurseForge.classIdOf` 保持一致）。
fn curseforge_class_id(kind: &str) -> i64 {
    match kind {
        "resourcepack" => 12,
        "modpack" => 4471,
        "shader" => 6552,
        _ => 6,
    }
}

/// CurseForge 镜像（MCIM）。官方 API 需要 Key 且限速严厉，镜像更适合国内直连。
const CF_MIRROR: &str = "https://mod.mcimirror.top";
const CF_OFFICIAL: &str = "https://api.curseforge.com";

fn search_curseforge(http: &Http, req: &SearchRequest) -> Result<Value, String> {
    let class_id = curseforge_class_id(&req.kind);
    let mut last_error = String::from("CurseForge 搜索失败");
    for base in curseforge_bases(&req.curseforge_base) {
        let mut url = String::with_capacity(320);
        url.push_str(&base);
        url.push_str(if base.contains("/v1") { "/mods/search" } else { "/v1/mods/search" });
        url.push_str("?gameId=432&classId=");
        url.push_str(&class_id.to_string());
        url.push_str("&pageSize=");
        url.push_str(&req.limit.to_string());
        url.push_str("&index=");
        url.push_str(&req.offset.to_string());
        url.push_str("&sortField=");
        url.push_str(cf_sort_field(&req.sort));
        url.push_str("&sortOrder=desc");
        if !req.query.is_empty() {
            url.push_str("&searchFilter=");
            url.push_str(&url_encode(&req.query));
        }
        if !req.mc.is_empty() {
            url.push_str("&gameVersion=");
            url.push_str(&url_encode(&req.mc));
        }
        if let Some(mod_loader) = cf_loader_type(&req.loader) {
            url.push_str("&modLoaderType=");
            url.push_str(&mod_loader.to_string());
        }
        match cf_get(http, &url, &req.curseforge_key, &req.curseforge_base) {
            Ok(text) => {
                let parsed = Value::parse(&text)?;
                let data = parsed.get("data").and_then(|v| v.as_arr()).cloned().unwrap_or_default();
                let mut out = Value::Arr(Vec::new());
                for item in data {
                    out.push(project_from_cf(&item));
                }
                return Ok(out);
            }
            Err(error) => last_error = error,
        }
    }
    Err(last_error)
}

fn project_from_cf(item: &Value) -> Value {
    let mut p = Value::obj();
    let id = item.i64_or("id", 0);
    p.set("id", Value::Str(id.to_string()));
    p.set("slug", Value::Str(item.str_or("slug", "")));
    p.set("title", Value::Str(item.str_or("name", "")));
    p.set("description", Value::Str(item.str_or("summary", "")));
    p.set("author", Value::Str(cf_author(item)));
    p.set("downloads", Value::Num(item.i64_or("downloadCount", 0) as f64));
    p.set("iconUrl", Value::Str(cf_icon(item)));
    p.set("projectType", Value::Str(PROJECT_TYPE_MOD.to_string()));
    p.set("source", Value::Str("curseforge".to_string()));
    p.set("cfId", Value::Num(id as f64));
    p
}

fn cf_author(item: &Value) -> String {
    item.get("authors")
        .and_then(|v| v.as_arr())
        .and_then(|list| list.first())
        .map(|first| first.str_or("name", ""))
        .unwrap_or_default()
}

fn cf_icon(item: &Value) -> String {
    item.get("logo")
        .map(|logo| {
            if let Some(text) = logo.as_str() {
                text.to_string()
            } else {
                logo.str_or("thumbnailUrl", "")
            }
        })
        .unwrap_or_default()
}

fn cf_sort_field(sort: &str) -> &'static str {
    match sort {
        "downloads" => "6",
        "follows" => "2",
        "newest" => "11",
        "updated" => "3",
        _ => "1", // 1 = 相关度/热度综合
    }
}

fn cf_loader_type(loader: &str) -> Option<i64> {
    match loader {
        "forge" => Some(1),
        "fabric" => Some(4),
        "quilt" => Some(5),
        "neoforge" => Some(6),
        _ => None,
    }
}

/// 取 CurseForge JSON：有 Key 时带 `x-api-key`（官方 API 必需），镜像会忽略它。
/// 该 URL 是否可以把 CurseForge API Key 带上。
///
/// **镜像永远不带 Key**。`mod.mcimirror.top` 是第三方服务，把玩家的 Key 发给它
/// 等于把配额（以及 Key 本身）交出去；而且镜像根本不校验 Key，带了也只是白送。
/// 只有两种情况允许：
///
/// - 目标是 `curseforge.com`（官方 API）；
/// - 目标是玩家**自己显式配置**的基地址（自建代理，玩家知道自己在干什么）。
///
/// 与 Java 侧 `CurseForge.keyAllowed` 规则一致。
pub fn key_allowed(url: &str, custom_base: &str) -> bool {
    let Some(host) = crate::http::host_of(url) else {
        return false;
    };
    let host = host.split(':').next().unwrap_or(host).to_ascii_lowercase();
    if host == "curseforge.com" || host.ends_with(".curseforge.com") {
        return true;
    }
    let custom = custom_base.trim().trim_end_matches('/');
    if !custom.is_empty() {
        // 只看主机，避免 "https://evil.com/?x=https://api.curseforge.com" 这种把戏
        if let Some(custom_host) = crate::http::host_of(custom) {
            let custom_host = custom_host
                .split(':')
                .next()
                .unwrap_or(custom_host)
                .to_ascii_lowercase();
            return custom_host == host;
        }
    }
    false
}

fn cf_get(http: &Http, url: &str, api_key: &str, custom_base: &str) -> Result<String, String> {
    let mut last = String::new();
    let send_key = !api_key.trim().is_empty() && key_allowed(url, custom_base);
    for attempt in 0..2 {
        let result = if send_key {
            http.get_text_with_headers(
                url,
                &[("x-api-key", api_key.trim()), ("Accept", "application/json")],
            )
        } else {
            http.get_text_with_headers(url, &[("Accept", "application/json")])
        };
        match result {
            Ok(text) => return Ok(text),
            Err(error) => {
                last = error;
                if attempt == 0 {
                    std::thread::sleep(std::time::Duration::from_millis(300));
                }
            }
        }
    }
    Err(last)
}

fn curseforge_bases(custom: &str) -> Vec<String> {
    if !custom.trim().is_empty() {
        return vec![custom.trim().trim_end_matches('/').to_string()];
    }
    vec![CF_MIRROR.to_string(), CF_OFFICIAL.to_string()]
}

// ---------------------------------------------------------------- 文件列表

/// 某个项目下的文件列表，返回 `[{version}, ...]`。
pub fn versions(req: &VersionsRequest) -> Result<Value, String> {
    let http = Http::new(20)?;
    if req.source == "curseforge" {
        versions_curseforge(&http, req)
    } else {
        versions_modrinth(&http, req)
    }
}

fn versions_modrinth(http: &Http, req: &VersionsRequest) -> Result<Value, String> {
    if req.project_id.is_empty() {
        return Err("缺少项目 id".to_string());
    }
    let url = format!(
        "https://api.modrinth.com/v2/project/{}/version",
        url_encode(&req.project_id)
    );
    let text = http.get_text_retry(&url, 2)?;
    let list = Value::parse(&text)?;
    let arr = list.as_arr().cloned().unwrap_or_default();
    let mut out = Value::Arr(Vec::new());
    for item in arr {
        let games = join_strings(item.get("game_versions"));
        let loaders = join_strings(item.get("loaders"));
        if !req.mc.is_empty() && !token_contains(&games, &req.mc) {
            continue;
        }
        if !req.loader.is_empty() && req.loader != "vanilla" && !loaders.is_empty()
            && !token_contains(&loaders, &req.loader)
        {
            continue;
        }
        out.push(version_from_modrinth(&item, &games, &loaders));
    }
    Ok(out)
}

fn version_from_modrinth(item: &Value, games: &str, loaders: &str) -> Value {
    let mut v = Value::obj();
    v.set("id", Value::Str(item.str_or("id", "")));
    v.set("projectId", Value::Str(item.str_or("project_id", "")));
    v.set("name", Value::Str(item.str_or("name", "")));
    v.set("versionNumber", Value::Str(item.str_or("version_number", "")));
    v.set("gameVersions", Value::Str(games.to_string()));
    v.set("loaders", Value::Str(loaders.to_string()));
    v.set("versionType", Value::Str(item.str_or("version_type", "")));
    v.set("source", Value::Str("modrinth".to_string()));
    v.set("cfId", Value::Num(0.0));
    v.set("cfFileId", Value::Num(0.0));
    let file = primary_file(item);
    let mut sha1 = String::new();
    match file {
        Some(f) => {
            v.set("fileName", Value::Str(f.str_or("filename", "")));
            v.set("size", Value::Num(f.i64_or("size", 0) as f64));
            v.set("fileUrl", Value::Str(f.str_or("url", "")));
            sha1 = f
                .get("hashes")
                .and_then(|h| h.get("sha1"))
                .and_then(|h| h.as_str())
                .unwrap_or("")
                .to_string();
        }
        None => {
            v.set("fileName", Value::Str(String::new()));
            v.set("size", Value::Num(0.0));
            v.set("fileUrl", Value::Str(String::new()));
        }
    }
    v.set("sha1", Value::Str(sha1));
    // 依赖：{projectId, versionId, type}。Java 侧据此递归安装前置模组。
    let mut deps = Value::Arr(Vec::new());
    if let Some(list) = item.get("dependencies").and_then(|v| v.as_arr()) {
        for dep in list {
            let mut d = Value::obj();
            d.set("projectId", Value::Str(dep.str_or("project_id", "")));
            d.set("versionId", Value::Str(dep.str_or("version_id", "")));
            d.set("type", Value::Str(dep.str_or("dependency_type", "")));
            deps.push(d);
        }
    }
    v.set("dependencies", deps);
    v
}

/// 取「主文件」：优先 primary=true，否则第一个。
fn primary_file(item: &Value) -> Option<Value> {
    let files = item.get("files").and_then(|v| v.as_arr())?;
    let mut fallback: Option<Value> = None;
    for file in files {
        if file.bool_or("primary", false) {
            return Some(file.clone());
        }
        if fallback.is_none() {
            fallback = Some(file.clone());
        }
    }
    fallback
}

fn versions_curseforge(http: &Http, req: &VersionsRequest) -> Result<Value, String> {
    if req.cf_id <= 0 {
        return Err("缺少 CurseForge 项目 id".to_string());
    }
    let mut last_error = String::from("CurseForge 文件列表失败");
    for base in curseforge_bases(&req.curseforge_base) {
        let mut url = String::with_capacity(320);
        url.push_str(&base);
        url.push_str(if base.contains("/v1") { "/mods/" } else { "/v1/mods/" });
        url.push_str(&req.cf_id.to_string());
        url.push_str("/files?pageSize=50");
        if !req.mc.is_empty() {
            url.push_str("&gameVersion=");
            url.push_str(&url_encode(&req.mc));
        }
        if let Some(mod_loader) = cf_loader_type(&req.loader) {
            url.push_str("&modLoaderType=");
            url.push_str(&mod_loader.to_string());
        }
        match cf_get(http, &url, &req.curseforge_key, &req.curseforge_base) {
            Ok(text) => {
                let parsed = Value::parse(&text)?;
                let data = parsed.get("data").and_then(|v| v.as_arr()).cloned().unwrap_or_default();
                let mut out = Value::Arr(Vec::new());
                for item in data {
                    out.push(version_from_cf(&item, req.cf_id));
                }
                return Ok(out);
            }
            Err(error) => last_error = error,
        }
    }
    Err(last_error)
}

fn version_from_cf(item: &Value, mod_id: i64) -> Value {
    let mut v = Value::obj();
    let file_id = item.i64_or("id", 0);
    v.set("id", Value::Str(cf_file_id_string(item)));
    v.set("name", Value::Str(item.str_or("displayName", "")));
    v.set("versionNumber", Value::Str(item.str_or("displayName", "")));
    v.set("gameVersions", Value::Str(join_strings(item.get("gameVersions"))));
    v.set("loaders", Value::Str(String::new()));
    v.set("fileName", Value::Str(item.str_or("fileName", "")));
    v.set("size", Value::Num(item.i64_or("fileLength", 0) as f64));
    v.set("versionType", Value::Str(String::new()));
    v.set("source", Value::Str("curseforge".to_string()));
    v.set("cfId", Value::Num(mod_id as f64));
    v.set("cfFileId", Value::Num(file_id as f64));
    v.set("projectId", Value::Str(String::new()));
    v.set("sha1", Value::Str(String::new()));
    v.set("dependencies", Value::Arr(Vec::new()));
    v
}

fn cf_file_id_string(item: &Value) -> String {
    let id = item.i64_or("id", 0);
    if id > 0 {
        id.to_string()
    } else {
        item.str_or("id", "")
    }
}

// ---------------------------------------------------------------- 小工具

/// 把 JSON 字符串数组拼成空格分隔的字符串（与 Java `join()` 一致）。
fn join_strings(value: Option<&Value>) -> String {
    match value.and_then(|v| v.as_arr()) {
        Some(list) => list
            .iter()
            .filter_map(|item| item.as_str())
            .collect::<Vec<_>>()
            .join(" "),
        None => String::new(),
    }
}

/// 空格分隔的 token 里是否含有某一个（大小写不敏感）。
fn token_contains(haystack: &str, needle: &str) -> bool {
    let needle = needle.trim().to_ascii_lowercase();
    if needle.is_empty() {
        return true;
    }
    haystack
        .split_whitespace()
        .any(|token| token.to_ascii_lowercase() == needle)
}


/// Modrinth 支持的 Minecraft 版本列表（新的在前）。
///
/// Java 侧原来在 `Modrinth.gameVersions()` 里做，界面用它填筛选下拉框。
pub fn game_versions() -> Result<Value, String> {
    let http = Http::new(20)?;
    let text = http.get_text_retry("https://api.modrinth.com/v2/tag/game_version", 2)?;
    let root = Value::parse(&text)?;
    let mut items: Vec<(String, String)> = Vec::new();
    for item in root.as_arr().map(|v| v.as_slice()).unwrap_or(&[]) {
        let version = item.get("version").and_then(|v| v.as_str()).unwrap_or("");
        if version.is_empty() {
            continue;
        }
        // 界面下拉只要正式版；快照/预发布交给「筛选全部」以外的入口
        if item.str_or("version_type", "release") != "release" {
            continue;
        }
        let date = item.get("date").and_then(|v| v.as_str()).unwrap_or("");
        items.push((version.to_string(), date.to_string()));
    }
    // 稳定排序：日期新的在前（没有日期时保持接口原有顺序）
    items.sort_by(|a, b| b.1.cmp(&a.1));
    let mut out = Value::Arr(Vec::new());
    for (version, _) in items {
        out.push(Value::Str(version));
    }
    Ok(out)
}

/// 按 SHA-1 反查文件所属的版本（用于「这个 jar 是哪个模组的」）。
pub fn version_by_hash(sha1: &str) -> Result<Value, String> {
    let hash = sha1.trim().to_ascii_lowercase();
    if hash.len() != 40 || !hash.chars().all(|c| c.is_ascii_hexdigit()) {
        return Err("sha1 不合法".to_string());
    }
    let http = Http::new(20)?;
    let url = format!("https://api.modrinth.com/v2/version_file/{hash}?algorithm=sha1");
    let text = http.get_text_retry(&url, 2)?;
    let item = Value::parse(&text)?;
    let games = join_strings(item.get("game_versions"));
    let loaders = join_strings(item.get("loaders"));
    Ok(version_from_modrinth(&item, &games, &loaders))
}

/// 按 id 或 slug 取单个项目。
pub fn project(id_or_slug: &str) -> Result<Value, String> {
    let key = id_or_slug.trim();
    if key.is_empty() {
        return Err("缺少项目 id".to_string());
    }
    let http = Http::new(20)?;
    let url = format!("https://api.modrinth.com/v2/project/{}", url_encode(key));
    let text = http.get_text_retry(&url, 2)?;
    let item = Value::parse(&text)?;
    let mut out = project_from_hit(&item, "modrinth");
    // 详情接口没有 downloads/author 的扁平字段，尽量补齐
    if out.get("description").and_then(|v| v.as_str()).unwrap_or("").is_empty() {
        out.set(
            "description",
            Value::Str(item.str_or("description", "")),
        );
    }
    Ok(out)
}


/// 按版本 ID 取单个版本（依赖里可能指定确切版本）。
pub fn version(version_id: &str) -> Result<Value, String> {
    let key = version_id.trim();
    if key.is_empty() {
        return Err("缺少版本 id".to_string());
    }
    let http = Http::new(20)?;
    let url = format!("https://api.modrinth.com/v2/version/{}", url_encode(key));
    let text = http.get_text_retry(&url, 2)?;
    let item = Value::parse(&text)?;
    let games = join_strings(item.get("game_versions"));
    let loaders = join_strings(item.get("loaders"));
    Ok(version_from_modrinth(&item, &games, &loaders))
}

/// 批量取项目（推荐列表一次拉完）。`ids` 是 JSON 数组字符串。
pub fn projects(ids_json: &str) -> Result<Value, String> {
    let parsed = Value::parse(ids_json)?;
    let ids: Vec<String> = parsed
        .as_arr()
        .map(|list| {
            list.iter()
                .filter_map(|item| item.as_str())
                .map(|s| s.to_string())
                .collect()
        })
        .unwrap_or_default();
    if ids.is_empty() {
        return Ok(Value::Arr(Vec::new()));
    }
    let http = Http::new(20)?;
    let mut out = Value::Arr(Vec::new());
    for chunk in ids.chunks(50) {
        let mut quoted = String::from("[");
        for (i, id) in chunk.iter().enumerate() {
            if i > 0 {
                quoted.push(',');
            }
            quoted.push('"');
            quoted.push_str(&id.replace('"', ""));
            quoted.push('"');
        }
        quoted.push(']');
        let url = format!(
            "https://api.modrinth.com/v2/projects?ids={}",
            url_encode(&quoted)
        );
        match http.get_text_retry(&url, 2) {
            Ok(text) => {
                if let Ok(root) = Value::parse(&text) {
                    if let Some(list) = root.as_arr() {
                        for item in list {
                            out.push(project_from_hit(item, "modrinth"));
                        }
                    }
                }
            }
            // 单个分片失败不该让整页推荐消失
            Err(_) => continue,
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_kind_and_source() {
        assert_eq!(normalize_kind("resourcepacks"), "resourcepack");
        assert_eq!(normalize_kind("Shaders"), "shader");
        assert_eq!(normalize_kind("modpacks"), "modpack");
        assert_eq!(normalize_kind("whatever"), "mod");
        assert_eq!(normalize_source("CurseForge"), "curseforge");
        assert_eq!(normalize_source("modrinth"), "modrinth");
    }

    #[test]
    fn curseforge_class_ids_match_java() {
        assert_eq!(curseforge_class_id("mod"), 6);
        assert_eq!(curseforge_class_id("resourcepack"), 12);
        assert_eq!(curseforge_class_id("modpack"), 4471);
        assert_eq!(curseforge_class_id("shader"), 6552);
    }

    #[test]
    fn search_request_defaults_and_clamp() {
        let req = SearchRequest::from_json(&Value::parse(r#"{"query":" sodium "}"#).unwrap());
        assert_eq!(req.query, "sodium");
        assert_eq!(req.kind, "mod");
        assert_eq!(req.limit, 24);
        assert_eq!(req.offset, 0);

        let big = SearchRequest::from_json(&Value::parse(r#"{"limit":999,"offset":-3}"#).unwrap());
        assert_eq!(big.limit, 50);
        assert_eq!(big.offset, 0);
    }

    #[test]
    fn project_from_hit_matches_java_field_names() {
        let hit = Value::parse(
            r#"{"project_id":"AABB","slug":"sodium","title":"Sodium",
                "description":"渲染优化","author":"jellysquid3","downloads":21000000,
                "icon_url":"https://x/icon.png","project_type":"mod"}"#,
        )
        .unwrap();
        let p = project_from_hit(&hit, "modrinth");
        assert_eq!(p.str_or("id", ""), "AABB");
        assert_eq!(p.str_or("slug", ""), "sodium");
        assert_eq!(p.str_or("title", ""), "Sodium");
        assert_eq!(p.i64_or("downloads", 0), 21_000_000);
        assert_eq!(p.str_or("iconUrl", ""), "https://x/icon.png");
        assert_eq!(p.str_or("source", ""), "modrinth");
        assert_eq!(p.i64_or("cfId", -1), 0);
    }

    #[test]
    fn version_picks_primary_file_and_joins_lists() {
        let item = Value::parse(
            r#"{"id":"ver1","name":"Sodium 0.5","version_number":"mc1.20.1-0.5",
                "game_versions":["1.20.1","1.20.2"],"loaders":["fabric","quilt"],
                "version_type":"release",
                "files":[
                  {"filename":"secondary.jar","size":11,"url":"u1","primary":false},
                  {"filename":"sodium.jar","size":22,"url":"u2","primary":true}]}"#,
        )
        .unwrap();
        let games = join_strings(item.get("game_versions"));
        let loaders = join_strings(item.get("loaders"));
        assert_eq!(games, "1.20.1 1.20.2");
        assert_eq!(loaders, "fabric quilt");
        let v = version_from_modrinth(&item, &games, &loaders);
        assert_eq!(v.str_or("fileName", ""), "sodium.jar");
        assert_eq!(v.i64_or("size", 0), 22);
        assert_eq!(v.str_or("gameVersions", ""), "1.20.1 1.20.2");
        assert_eq!(v.str_or("loaders", ""), "fabric quilt");
    }

    #[test]
    fn token_matching_is_case_insensitive_and_exact() {
        assert!(token_contains("fabric quilt", "Fabric"));
        assert!(!token_contains("fabric quilt", "fab"));
        assert!(token_contains("", ""));
    }

    #[test]
    fn api_key_never_goes_to_mirror() {
        // 镜像：不带 Key
        assert!(!key_allowed("https://mod.mcimirror.top/curseforge/v1/mods/search", ""));
        assert!(!key_allowed("https://mod.mcimirror.top/v1/mods/1/files", ""));
        // 官方：带
        assert!(key_allowed("https://api.curseforge.com/v1/mods/search", ""));
        assert!(key_allowed("https://api.curseforge.com/v1/mods/1/files", ""));
        // 用户显式配置的自建代理：带（且只对它自己的主机）
        assert!(key_allowed("https://cf.example.com/v1/mods/1", "https://cf.example.com"));
        assert!(!key_allowed("https://cf.example.com.evil.net/v1/mods/1", "https://cf.example.com"));
        // 把官方地址塞进 query 也不能骗过主机判断
        assert!(!key_allowed("https://evil.net/?u=https://api.curseforge.com", ""));
    }

    #[test]
    fn curseforge_loader_types() {
        assert_eq!(cf_loader_type("forge"), Some(1));
        assert_eq!(cf_loader_type("fabric"), Some(4));
        assert_eq!(cf_loader_type("neoforge"), Some(6));
        assert_eq!(cf_loader_type("vanilla"), None);
    }
}
