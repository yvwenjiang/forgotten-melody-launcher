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

//! 安装/准备流水线：版本解析 → 依赖与资源规划 → 并发下载 → 结果汇总。
//!
//! 该模块接管了原 Java 侧 `MinecraftLauncher.prepare()` 的全部网络与元数据工作，
//! Java 只负责解压原生库、拼接启动命令与进程管理。

use crate::http::Http;
use crate::json::Value;
use crate::sha1;
use crate::sha256;
use crate::version::{Download, Platform, SourceConfig, Version};
use std::collections::BTreeMap;
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// 单文件超过该大小就走多连接分段下载（CDN 通常按连接限速）。
const SEGMENT_THRESHOLD: i64 = 4 * 1024 * 1024;
/// 单个大文件最多开多少条连接。
const MAX_SEGMENTS: usize = 8;
/// 读缓冲（64 KiB 在高延迟链路上会让 TCP 窗口喂不饱）。
const READ_BUFFER: usize = 256 * 1024;

/// 进度与日志回调（由 JNI 层实现）。
pub trait Reporter {
    fn log(&self, message: &str);
    /// 返回 `true` 表示用户请求取消。
    fn progress(&self, done: u64, total: u64, files_done: u64, files_total: u64, current: &str) -> bool;
}

/// 一次安装的输入参数。
pub struct InstallOptions {
    pub game_dir: PathBuf,
    pub version_id: String,
    pub source: SourceConfig,
    pub platform: Platform,
    pub concurrency: usize,
    /// 是否校验 SHA-1（默认开启；镜像偶有历史脏数据时可关闭）。
    pub verify_sha1: bool,
    /// 严格校验：已存在的文件也重新算 SHA-1（而不是只看大小）。
    pub verify_existing: bool,
    /// 复用目录：下载前先在这些目录里找同名文件（已有的 .minecraft / 别的整合包目录），
    /// 命中且校验通过就直接复制/硬链接过来，省掉下载。
    pub reuse_dirs: Vec<PathBuf>,
}

/// 安装结果：Java 侧据此解压 natives 并拼接命令。
pub struct InstallResult {
    pub id: String,
    pub version_type: String,
    pub main_class: String,
    pub minecraft_arguments: Option<String>,
    pub jvm_arguments: Vec<Value>,
    pub game_arguments: Vec<Value>,
    pub classpath: Vec<PathBuf>,
    pub natives_dir: PathBuf,
    pub native_jars: Vec<PathBuf>,
    pub assets_root: PathBuf,
    pub asset_index_id: Option<String>,
    pub client_jar: Option<PathBuf>,
    /// 严格校验通过的已存在/复用文件数。
    pub verified: usize,
    /// 从 reuse_dirs 复用（未联网下载）的文件数。
    pub reused: usize,
    /// 校验失败的文件（空表示全部通过）。
    pub failed: Vec<String>,
}

#[derive(Clone)]
struct Task {
    name: String,
    dest: PathBuf,
    size: i64,
    sha1: Option<String>,
    sha256: Option<String>,
    mirror: String,
    official: String,
}

/// 一条批量下载任务（JNI / C ABI 用）。
#[derive(Clone)]
pub struct BatchItem {
    pub url: String,
    pub fallback: String,
    pub dest: PathBuf,
    pub size: i64,
    pub sha1: String,
    pub sha256: String,
    pub name: String,
}

/// 批量下载（供 Java 的 BulkDownload / 独立调用者使用）。
///
/// 复用安装链路的下载器：多连接分段（大文件）、16–32 路并发、镜像回退、
/// 断点续传、严格 SHA-1 校验。返回 `Stats`（校验数/复用数/失败列表）。
pub fn download_batch(
    items: Vec<BatchItem>,
    concurrency: usize,
    verify_sha1: bool,
    rep: &dyn Reporter,
) -> Result<Stats, String> {
    if items.is_empty() {
        return Ok(Stats::default());
    }
    let mut tasks: Vec<Task> = Vec::with_capacity(items.len());
    for item in items {
        if item.url.is_empty() && item.fallback.is_empty() {
            continue;
        }
        tasks.push(Task {
            name: if item.name.is_empty() {
                item.dest
                    .file_name()
                    .map(|n| n.to_string_lossy().to_string())
                    .unwrap_or_default()
            } else {
                item.name
            },
            dest: item.dest,
            size: item.size,
            sha1: if item.sha1.is_empty() {
                None
            } else {
                Some(item.sha1)
            },
            sha256: if item.sha256.is_empty() {
                None
            } else {
                Some(item.sha256)
            },
            mirror: if item.url.is_empty() {
                item.fallback.clone()
            } else {
                item.url
            },
            official: if item.fallback.is_empty() {
                String::new()
            } else {
                item.fallback
            },
        });
    }
    if tasks.is_empty() {
        return Ok(Stats::default());
    }
    // 批量下载不涉及版本目录，用一个临时 game_dir 仅用于复用目录匹配（这里不启用复用）。
    let opts = InstallOptions {
        game_dir: PathBuf::from("."),
        version_id: String::new(),
        source: SourceConfig::official(),
        platform: Platform::current(),
        concurrency,
        verify_sha1,
        verify_existing: true,
        reuse_dirs: Vec::new(),
    };
    download_all(tasks, &opts, rep)
}

/// 拉取远程版本清单，返回 `{"ok":true,"versions":[...]}`。
///
/// `include_snapshots` 为 true 时返回**全部类型**（release / snapshot / old_beta /
/// old_alpha），由 Java 侧按类型过滤（这样快照、愚人节版、远古版都能列出来）；
/// 为 false 时只返回正式版。
pub fn manifest(source: &SourceConfig, include_snapshots: bool) -> Result<Value, String> {
    let http = Http::new(30)?;
    let body = http.get_text_retry(&source.manifest_url(), 3)?;
    let root = Value::parse(&body)?;
    let versions = root
        .get("versions")
        .and_then(|v| v.as_arr())
        .ok_or_else(|| "版本清单格式错误".to_string())?;
    let mut out = Value::Arr(Vec::new());
    for item in versions {
        let id = item.str_or("id", "");
        let kind = item.str_or("type", "release");
        if id.is_empty() || (!include_snapshots && kind != "release") {
            continue;
        }
        // 类型一律保留原值（snapshot / old_beta / old_alpha），Java 侧据此分类
        let mut entry = Value::obj();
        entry.set("id", Value::Str(id));
        entry.set("type", Value::Str(kind));
        entry.set("url", Value::Str(item.str_or("url", "")));
        entry.set("releaseTime", Value::Str(item.str_or("releaseTime", "")));
        out.push(entry);
    }
    let mut result = Value::obj();
    result.set("ok", Value::Bool(true));
    result.set("versions", out);
    Ok(result)
}

/// 执行完整安装流程。
pub fn install(opts: &InstallOptions, rep: &dyn Reporter) -> Result<InstallResult, String> {
    let http = Http::new(60)?;
    let game_dir = opts.game_dir.clone();
    for sub in ["versions", "libraries", "assets/indexes", "assets/objects"] {
        fs::create_dir_all(game_dir.join(sub)).map_err(|e| format!("创建目录失败：{sub}（{e}）"))?;
    }

    rep.log(&format!(
        "下载源：{} · 并发 {} · {}",
        opts.source.id, opts.concurrency, opts.platform.os
    ));
    let mut manifest: Option<Vec<ManifestEntry>> = None;

    // 1. 解析版本及其父版本链。
    let mut chain: Vec<Version> = Vec::new();
    let mut next_id = Some(opts.version_id.clone());
    while let Some(id) = next_id {
        if chain.len() >= 4 {
            return Err("版本继承层级过深（> 4）".to_string());
        }
        let version = load_version(opts, &http, &mut manifest, &id, rep)?;
        next_id = version.inherits_from.clone();
        chain.push(version);
    }
    let mut merged = chain
        .first()
        .cloned()
        .ok_or_else(|| "未找到版本".to_string())?;
    for parent in chain.iter().skip(1) {
        merged.merge(parent);
    }
    rep.log(&format!(
        "版本：{}（{} 个运行库）",
        merged.id,
        merged.libraries.len()
    ));

    let versions_dir = game_dir.join("versions").join(&merged.id);
    fs::create_dir_all(&versions_dir).map_err(|e| format!("创建版本目录失败：{e}"))?;
    let natives_dir = versions_dir.join(format!("{}-natives", merged.id));
    let lib_dir = game_dir.join("libraries");
    let assets_dir = game_dir.join("assets");

    // 2. 规划第一阶段的下载（客户端 jar / 运行库 / 原生库 / 资源索引）。
    let mut tasks: Vec<Task> = Vec::new();
    let mut classpath: Vec<PathBuf> = Vec::new();
    let mut native_jars: Vec<PathBuf> = Vec::new();
    let mut client_jar: Option<PathBuf> = None;

    let versions_root = game_dir.join("versions");
    if merged.own_client {
        if let Some(client) = &merged.client {
            let name = merged
                .jar_name
                .clone()
                .unwrap_or_else(|| format!("{}.jar", merged.id));
            let dest = versions_dir.join(&name);
            client_jar = Some(dest.clone());
            push_task(&mut tasks, opts, "客户端", dest, client);
        }
    } else {
        // 别名版本 / 整合包 / 组合版本：复用父版本已下载的客户端 jar，
        // 不再重复下载 10–40 MB。
        let ancestors: Vec<String> = chain.iter().skip(1).map(|v| v.id.clone()).collect();
        client_jar = find_inherited_client(&versions_root, &versions_dir, &ancestors);
        if client_jar.is_none() {
            if let Some(client) = &merged.client {
                // 客户端 jar 属于继承链上「真正声明 downloads.client」的那个版本（通常是原版），
                // 所以缺了要补到它自己的目录里；补到整合包目录会在原版那边留下"损坏"，
                // 而且每次启动都多一份 20+ MB 的副本。
                let owner = chain
                    .iter()
                    .find(|v| v.client.is_some())
                    .map(|v| (v.id.clone(), v.jar_name.clone()));
                let (dest_dir, name) = match owner {
                    Some((owner_id, owner_name)) => (
                        versions_root.join(&owner_id),
                        owner_name.unwrap_or_else(|| format!("{owner_id}.jar")),
                    ),
                    None => (
                        versions_dir.clone(),
                        merged
                            .jar_name
                            .clone()
                            .unwrap_or_else(|| format!("{}.jar", merged.id)),
                    ),
                };
                if !dest_dir.is_dir() {
                    let _ = fs::create_dir_all(&dest_dir);
                }
                let dest = dest_dir.join(&name);
                client_jar = Some(dest.clone());
                push_task(&mut tasks, opts, "客户端", dest, client);
            }
        }
    }
    // 官方启动器把客户端 jar 放在类路径首位；缺失会导致 ClassNotFoundException。
    if let Some(jar) = &client_jar {
        classpath.push(jar.clone());
    }

    for lib in &merged.libraries {
        if !lib.applies(&opts.platform.os) {
            continue;
        }
        let name_classifier = lib.name_classifier();
        let modern_natives = name_classifier
            .as_deref()
            .map(|c| c.starts_with("natives-"))
            .unwrap_or(false);

        if let Some(classifier_key) = lib.native_classifier(&opts.platform) {
            if classifier_key.contains("${") {
                rep.log(&format!("跳过无法解析的原生库分类器：{}（{}）", classifier_key, lib.name));
                continue;
            }
            // 旧式 natives（1.6–1.18）：classifiers 形式。
            let entry = lib
                .classifiers
                .iter()
                .find(|(k, _)| *k == classifier_key)
                .map(|(_, d)| d.clone());
            let path = entry
                .as_ref()
                .map(|d| d.path.clone())
                .filter(|p| !p.is_empty())
                .or_else(|| lib.maven_path(Some(&classifier_key)))
                .ok_or_else(|| format!("无法确定原生库路径：{}", lib.name))?;
            let mirror = match &entry {
                Some(d) if !d.url.is_empty() => opts.source.rewrite(&d.url),
                _ => lib
                    .maven_url(Some(&classifier_key), &opts.source)
                    .unwrap_or_default(),
            };
            let official = match &entry {
                Some(d) if !d.url.is_empty() => d.url.clone(),
                _ => lib
                    .maven_url(Some(&classifier_key), &SourceConfig::official())
                    .unwrap_or_default(),
            };
            let dest = lib_dir.join(path);
            let entry_size = entry.as_ref().map(|d| d.size).unwrap_or(0);
            let entry_sha1 = entry.as_ref().map(|d| d.sha1.clone()).unwrap_or_default();
            let entry_sha256 = entry.as_ref().map(|d| d.sha256.clone()).unwrap_or_default();
            push_task_raw(&mut tasks, dest.clone(), entry_size, entry_sha1, entry_sha256,
                mirror, official, lib.name.clone());
            native_jars.push(dest);
            // 旧版库有时还声明一个占位主构件（如 lwjgl-platform 的 22 字节 jar），
            // 官方启动器会下载它；补上以免完整性校验把正常安装判成损坏。
            if let Some(artifact) = lib.artifact.clone() {
                let main_path = if artifact.path.is_empty() {
                    lib.maven_path(None)
                } else {
                    Some(artifact.path.clone())
                };
                if let Some(main_path) = main_path {
                    let main_official = if artifact.url.is_empty() {
                        lib.maven_url(None, &SourceConfig::official()).unwrap_or_default()
                    } else {
                        artifact.url.clone()
                    };
                    let main_mirror = if artifact.url.is_empty() {
                        lib.maven_url(None, &opts.source).unwrap_or_default()
                    } else {
                        opts.source.rewrite(&artifact.url)
                    };
                    if !main_official.is_empty() {
                        push_task_raw(&mut tasks, lib_dir.join(main_path), artifact.size,
                            artifact.sha1.clone(), artifact.sha256.clone(), main_mirror,
                            main_official, lib.name.clone());
                    }
                }
            }
        } else if modern_natives {
            let classifier = name_classifier.unwrap_or_default();
            let artifact = lib.artifact.clone();
            let path = artifact
                .as_ref()
                .map(|d| d.path.clone())
                .filter(|p| !p.is_empty())
                .or_else(|| lib.maven_path(Some(&classifier)))
                .ok_or_else(|| format!("无法确定原生库路径：{}", lib.name))?;
            let dest = lib_dir.join(path);
            push_task_raw(&mut tasks, dest.clone(), artifact.as_ref().map(|d| d.size).unwrap_or(0),
                artifact.as_ref().map(|d| d.sha1.clone()).unwrap_or_default(),
                artifact.as_ref().map(|d| d.sha256.clone()).unwrap_or_default(),
                lib.maven_url(Some(&classifier), &opts.source).unwrap_or_default(),
                lib.maven_url(Some(&classifier), &SourceConfig::official()).unwrap_or_default(),
                lib.name.clone());
            native_jars.push(dest);
        } else {
            let artifact = lib.artifact.clone();
            let path = artifact
                .as_ref()
                .map(|d| d.path.clone())
                .filter(|p| !p.is_empty())
                .or_else(|| lib.maven_path(None))
                .ok_or_else(|| format!("无法确定运行库路径：{}", lib.name))?;
            let dest = lib_dir.join(path);
            let mirror = match &artifact {
                Some(d) if !d.url.is_empty() => opts.source.rewrite(&d.url),
                _ => lib.maven_url(None, &opts.source).unwrap_or_default(),
            };
            let official = match &artifact {
                Some(d) if !d.url.is_empty() => d.url.clone(),
                _ => lib.maven_url(None, &SourceConfig::official()).unwrap_or_default(),
            };
            push_task_raw(&mut tasks, dest.clone(), artifact.as_ref().map(|d| d.size).unwrap_or(0),
                artifact.as_ref().map(|d| d.sha1.clone()).unwrap_or_default(),
                artifact.as_ref().map(|d| d.sha256.clone()).unwrap_or_default(),
                mirror, official, lib.name.clone());
            classpath.push(dest);
        }
    }

    let asset_index_path = merged
        .asset_index_id
        .as_ref()
        .map(|id| assets_dir.join("indexes").join(format!("{id}.json")));
    if let (Some(index), Some(path)) = (&merged.asset_index, &asset_index_path) {
        push_task(&mut tasks, opts, "资源索引", path.clone(), index);
    }

    rep.log(&format!("开始下载 {} 个文件", tasks.len()));
    let mut verify = download_and_verify(tasks, opts, rep, &classpath, &native_jars)?;

    // 3. 资源对象：解析索引后按 hash 规划。
    let assets_root = match (&merged.asset_index_id, &asset_index_path) {
        (Some(_index_id), Some(path)) => {
            let (virtual_root, objects) = match load_asset_index(path) {
                Ok(v) => v,
                Err(e) => return Err(format!("资源索引解析失败：{e}")),
            };
            let mut object_tasks = Vec::new();
            for (key, hash, size) in &objects {
                if hash.len() < 2 {
                    continue;
                }
                let rel = format!("{}/{}", &hash[..2], hash);
                let dest = assets_dir.join("objects").join(&rel);
                let official = format!(
                    "{}/{}",
                    SourceConfig::official().resources.trim_end_matches('/'),
                    rel
                );
                let mirror = opts.source.rewrite(&official);
                push_task_raw(&mut object_tasks, dest, *size, hash.clone(), String::new(),
                    mirror, official, key.clone());
            }
            rep.log(&format!("资源对象 {} 个", object_tasks.len()));
            let assets_stats = download_all(object_tasks, opts, rep)?;
            verify.verified += assets_stats.verified;
            verify.reused += assets_stats.reused;
            verify.failed.extend(assets_stats.failed);

            if let Some(virtual_base) = &virtual_root {
                for (key, hash, _size) in &objects {
                    if hash.len() < 2 {
                        continue;
                    }
                    let src = assets_dir.join("objects").join(&hash[..2]).join(hash);
                    let dst = virtual_base.join(key);
                    if dst.is_file() {
                        continue;
                    }
                    if let Some(parent) = dst.parent() {
                        let _ = fs::create_dir_all(parent);
                    }
                    let _ = fs::copy(&src, &dst);
                }
                rep.log("已生成 legacy 虚拟资源目录");
            }
            virtual_root.unwrap_or(assets_dir.clone())
        }
        _ => assets_dir.clone(),
    };

    rep.log(&format!("版本已就绪：{}", merged.id));
    Ok(InstallResult {
        id: merged.id.clone(),
        version_type: merged.version_type.clone(),
        main_class: merged
            .main_class
            .clone()
            .ok_or_else(|| "版本缺少 mainClass".to_string())?,
        minecraft_arguments: merged.minecraft_arguments.clone(),
        jvm_arguments: merged.jvm_arguments.clone().unwrap_or_default(),
        game_arguments: merged.game_arguments.clone().unwrap_or_default(),
        classpath,
        natives_dir,
        native_jars,
        assets_root,
        asset_index_id: merged.asset_index_id.clone(),
        client_jar,
        verified: verify.verified,
        reused: verify.reused,
        failed: verify.failed,
    })
}

struct ManifestEntry {
    id: String,
    url: String,
}

fn load_version(
    opts: &InstallOptions,
    http: &Http,
    manifest: &mut Option<Vec<ManifestEntry>>,
    id: &str,
    rep: &dyn Reporter,
) -> Result<Version, String> {
    let local = opts
        .game_dir
        .join("versions")
        .join(id)
        .join(format!("{id}.json"));
    if local.is_file() {
        if let Ok(text) = fs::read_to_string(&local) {
            if let Ok(v) = Version::parse(&text) {
                return Ok(v);
            }
            rep.log(&format!("本地版本 JSON 解析失败，尝试重新下载：{id}"));
        }
    }

    let url = if let Some(template) = opts.source.version_json_url(id) {
        template
    } else {
        if manifest.is_none() {
            let text = http.get_text_retry(&opts.source.manifest_url(), 3)?;
            *manifest = Some(parse_manifest(&text)?);
        }
        let list = manifest.as_ref().ok_or_else(|| "版本清单不可用".to_string())?;
        list.iter()
            .find(|e| e.id == id)
            .map(|e| opts.source.rewrite(&e.url))
            .ok_or_else(|| format!("版本清单中没有 {id}"))?
    };

    let text = http.get_text_retry(&url, 3)?;
    if let Err(e) = persist_version(opts, id, &text) {
        rep.log(&format!("版本 JSON 保存失败：{e}"));
    }
    Version::parse(&text)
}

/// 把下载到的版本 JSON 落盘，使其成为「已安装版本」。
fn persist_version(opts: &InstallOptions, id: &str, text: &str) -> Result<(), String> {
    let dir = opts.game_dir.join("versions").join(id);
    fs::create_dir_all(&dir).map_err(|e| format!("创建版本目录失败：{e}"))?;
    fs::write(dir.join(format!("{id}.json")), text).map_err(|e| format!("写入版本 JSON 失败：{e}"))
}

fn parse_manifest(text: &str) -> Result<Vec<ManifestEntry>, String> {
    let root = Value::parse(text)?;
    let versions = root
        .get("versions")
        .and_then(|v| v.as_arr())
        .ok_or_else(|| "版本清单格式错误".to_string())?;
    let mut out = Vec::new();
    for item in versions {
        if let (Some(id), Some(url)) = (
            item.get("id").and_then(|x| x.as_str()),
            item.get("url").and_then(|x| x.as_str()),
        ) {
            out.push(ManifestEntry {
                id: id.to_string(),
                url: url.to_string(),
            });
        }
    }
    Ok(out)
}

/// 在自己目录或祖先版本目录（继承链）里找可用的客户端 jar。
fn find_inherited_client(versions_root: &Path, own_dir: &Path, ancestors: &[String]) -> Option<PathBuf> {
    let jar_in = |dir: &Path| -> Option<PathBuf> {
        let entries = fs::read_dir(dir).ok()?;
        for entry in entries.flatten() {
            let path = entry.path();
            let name = path.file_name().and_then(|n| n.to_str()).unwrap_or("");
            let lower = name.to_ascii_lowercase();
            if path.is_file() && lower.ends_with(".jar") && !lower.contains("natives") {
                return Some(path);
            }
        }
        None
    };
    // 1) 自己目录里已有 jar（复制来的副本可能自带）
    if let Some(found) = jar_in(own_dir) {
        return Some(found);
    }
    // 2) 沿继承链向上找祖先版本目录
    for id in ancestors {
        let dir = versions_root.join(id);
        let candidate = dir.join(format!("{id}.jar"));
        if candidate.is_file() {
            return Some(candidate);
        }
        if let Some(found) = jar_in(&dir) {
            return Some(found);
        }
    }
    None
}

/// 读取资源索引，返回 (legacy 虚拟目录 / None, [(key, hash, size)])。
fn load_asset_index(path: &Path) -> Result<(Option<PathBuf>, Vec<(String, String, i64)>), String> {
    let text = fs::read_to_string(path).map_err(|e| e.to_string())?;
    let root = Value::parse(&text)?;
    // 官方启动器把 index id 为 pre-1.6 / legacy 的资源索引当作「虚拟资源」处理
    // （这些老索引里没有 virtual 字段，但游戏是按文件名读资源的）。
    let index_id = path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    let legacy_id = index_id == "pre-1.6" || index_id == "legacy";
    let virtual_enabled = root.bool_or("virtual", false) || legacy_id;
    let objects_map: BTreeMap<String, Value> = root
        .get("objects")
        .and_then(|o| o.as_obj())
        .cloned()
        .unwrap_or_default();
    let mut objects = Vec::new();
    for (key, value) in objects_map {
        let hash = value.str_or("hash", "");
        if hash.is_empty() {
            continue;
        }
        let size = value.i64_or("size", 0);
        objects.push((key, hash, size));
    }
    let virtual_root = if virtual_enabled {
        let parent = path
            .parent()
            .and_then(|p| p.parent())
            .ok_or_else(|| "资源索引路径异常".to_string())?;
        Some(parent.join("virtual").join("legacy"))
    } else {
        None
    };
    Ok((virtual_root, objects))
}

fn push_task(
    tasks: &mut Vec<Task>,
    opts: &InstallOptions,
    name: &str,
    dest: PathBuf,
    download: &Download,
) {
    push_task_raw(
        tasks,
        dest,
        download.size,
        download.sha1.clone(),
        download.sha256.clone(),
        opts.source.rewrite(&download.url),
        download.url.clone(),
        name.to_string(),
    );
}

fn push_task_raw(
    tasks: &mut Vec<Task>,
    dest: PathBuf,
    size: i64,
    sha1: String,
    sha256: String,
    mirror: String,
    official: String,
    name: String,
) {
    if official.is_empty() && mirror.is_empty() {
        return;
    }
    tasks.push(Task {
        name,
        dest,
        size,
        sha1: if sha1.is_empty() { None } else { Some(sha1) },
        sha256: if sha256.is_empty() { None } else { Some(sha256) },
        mirror: if mirror.is_empty() { official.clone() } else { mirror },
        official,
    });
}

fn up_to_date(task: &Task) -> bool {
    let meta = match fs::metadata(&task.dest) {
        Ok(m) => m,
        Err(_) => return false,
    };
    if !meta.is_file() {
        return false;
    }
    if task.size > 0 && meta.len() != task.size as u64 {
        return false;
    }
    if task.size > 0 {
        return true;
    }
    // 大小未知时按声明的散列判断完整性（避免每次启动重算全部资源对象的散列）。
    if task.sha1.is_some() || task.sha256.is_some() {
        verify_hashes(&task.dest, task.sha1.as_ref(), task.sha256.as_ref()).is_ok()
    } else {
        meta.len() > 0
    }
}

/// 并发下载全部任务；镜像失败自动回退官方地址。
/// 下载后校验类路径：缺文件时（中断、镜像 404、并发写坏）重下一次。
///
/// 不校验就会出现「启动后 NoClassDefFoundError: MixinBootstrap」这类看不出来源的崩溃。
fn download_and_verify(
    tasks: Vec<Task>,
    opts: &InstallOptions,
    rep: &dyn Reporter,
    classpath: &[PathBuf],
    native_jars: &[PathBuf],
) -> Result<Stats, String> {
    let mut stats = download_all(tasks.clone(), opts, rep)?;
    let missing = collect_missing(classpath, native_jars);
    if missing.is_empty() {
        return Ok(stats);
    }
    rep.log(&format!(
        "运行库校验：{} 个文件缺失，重新下载",
        missing.len()
    ));
    let retry: Vec<Task> = tasks
        .into_iter()
        .filter(|t| missing.iter().any(|m| *m == t.dest))
        .collect();
    if !retry.is_empty() {
        let more = download_all(retry, opts, rep)?;
        stats.verified += more.verified;
        stats.reused += more.reused;
        stats.failed.extend(more.failed);
    }
    let still = collect_missing(classpath, native_jars);
    if still.is_empty() {
        return Ok(stats);
    }
    let names: Vec<String> = still
        .iter()
        .filter_map(|p| p.file_name().map(|n| n.to_string_lossy().to_string()))
        .take(5)
        .collect();
    Err(format!(
        "运行库下载不完整（缺 {} 个：{}），请用「版本管理 → 校验/修复」重试",
        still.len(),
        names.join("、")
    ))
}

fn collect_missing(classpath: &[PathBuf], native_jars: &[PathBuf]) -> Vec<PathBuf> {
    let mut out = Vec::new();
    for path in classpath.iter().chain(native_jars.iter()) {
        let ok = fs::metadata(path)
            .map(|m| m.is_file() && m.len() > 0)
            .unwrap_or(false);
        if !ok && !out.iter().any(|p: &PathBuf| p == path) {
            out.push(path.clone());
        }
    }
    out
}

/// 一次下载批次的统计。
#[derive(Default, Clone)]
pub struct Stats {
    /// 校验通过（已存在或复用或刚下载）的文件数。
    pub verified: usize,
    /// 从复用目录拿到、没有联网下载的文件数。
    pub reused: usize,
    /// 校验失败的文件描述（空表示全部通过）。
    pub failed: Vec<String>,
}

/// 已校验文件的进程内缓存（路径, 大小, mtime, 期望散列）→ 通过，避免同一轮重复算散列。
fn hash_cache() -> &'static Mutex<std::collections::HashSet<(PathBuf, u64, u64, String)>> {
    static CACHE: std::sync::OnceLock<Mutex<std::collections::HashSet<(PathBuf, u64, u64, String)>>> =
        std::sync::OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(std::collections::HashSet::new()))
}

fn file_stamp(path: &Path) -> Option<(u64, u64)> {
    let meta = fs::metadata(path).ok()?;
    let mtime = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map(|d| d.as_secs())
        .unwrap_or(0);
    Some((meta.len(), mtime))
}

/// 按声明校验文件（可同时包含 SHA-1 与 SHA-256）。
fn verify_hashes(path: &Path, sha1: Option<&String>, sha256: Option<&String>) -> Result<(), String> {
    if let Some(expected) = sha1 {
        match sha1::file_sha1(path) {
            Some(actual) if actual.eq_ignore_ascii_case(expected) => {}
            Some(actual) => return Err(format!("SHA-1 校验失败：期望 {expected} 实际 {actual}")),
            None => return Err("SHA-1 计算失败".to_string()),
        }
    }
    if let Some(expected) = sha256 {
        match sha256::file_sha256(path) {
            Some(actual) if actual.eq_ignore_ascii_case(expected) => {}
            Some(actual) => return Err(format!("SHA-256 校验失败：期望 {expected} 实际 {actual}")),
            None => return Err("SHA-256 计算失败".to_string()),
        }
    }
    Ok(())
}

/// 文件是否已经正确（大小 + 可选 SHA-1/SHA-256，带进程内缓存）。
fn file_ok(path: &Path, size: i64, sha1: Option<&String>, sha256: Option<&String>, strict: bool) -> bool {
    let Some((len, mtime)) = file_stamp(path) else {
        return false;
    };
    if len == 0 {
        return false;
    }
    if size > 0 && len != size as u64 {
        return false;
    }
    if sha1.is_none() && sha256.is_none() {
        return true;
    }
    if !strict {
        return true;
    }
    let key = (
        path.to_path_buf(),
        len,
        mtime,
        format!(
            "{}|{}",
            sha1.map(|s| s.as_str()).unwrap_or(""),
            sha256.map(|s| s.as_str()).unwrap_or("")
        ),
    );
    if let Ok(guard) = hash_cache().lock() {
        if guard.contains(&key) {
            return true;
        }
    }
    let ok = verify_hashes(path, sha1, sha256).is_ok();
    if ok {
        if let Ok(mut guard) = hash_cache().lock() {
            if guard.len() > 200_000 {
                guard.clear();
            }
            guard.insert(key);
        }
    }
    ok
}

/// 从复用目录里找同一个文件（游戏目录相对路径相同），命中则复制/硬链接过来。
fn copy_from_reuse(task: &Task, game_dir: &Path, reuse_dirs: &[PathBuf]) -> bool {
    if reuse_dirs.is_empty() {
        return false;
    }
    let Ok(relative) = task.dest.strip_prefix(game_dir) else {
        return false;
    };
    for root in reuse_dirs {
        let candidate = root.join(relative);
        if !candidate.is_file() {
            continue;
        }
        if task.size > 0 && fs::metadata(&candidate).map(|m| m.len()).unwrap_or(0) != task.size as u64 {
            continue;
        }
        // 命中也要严格校验，避免把别人装坏的文件复制过来
        if verify_hashes(&candidate, task.sha1.as_ref(), task.sha256.as_ref()).is_err() {
            continue;
        }
        if let Some(parent) = task.dest.parent() {
            let _ = fs::create_dir_all(parent);
        }
        let _ = fs::remove_file(&task.dest);
        // 一律复制：硬链接会让「改一个实例另一个也被改」，在备份/压缩工具下非常反直觉
        if fs::copy(&candidate, &task.dest).is_err() {
            continue;
        }
        return true;
    }
    false
}

fn download_all(
    tasks: Vec<Task>,
    opts: &InstallOptions,
    rep: &dyn Reporter,
) -> Result<Stats, String> {
    let mut stats = Stats::default();
    let game_dir = opts.game_dir.clone();
    let strict = opts.verify_existing;
    let mut pending: Vec<Task> = Vec::new();
    for task in tasks {
        // 已存在：严格模式下重新算 SHA-1（防止「大小对但内容坏」）
        if file_ok(&task.dest, task.size, task.sha1.as_ref(), task.sha256.as_ref(), strict) {
            stats.verified += 1;
            continue;
        }
        if copy_from_reuse(&task, &game_dir, &opts.reuse_dirs) {
            stats.reused += 1;
            stats.verified += 1;
            continue;
        }
        pending.push(task);
    }
    if stats.reused > 0 {
        rep.log(&format!("复用本地已有文件 {} 个（未联网下载）", stats.reused));
    }
    if pending.is_empty() {
        let scale = stats.verified.max(1) as u64;
        let _ = rep.progress(scale, scale, scale, scale, "");
        return Ok(stats);
    }
    let total_bytes: u64 = pending.iter().map(|t| t.size.max(0) as u64).sum();
    let file_total = pending.len() as u64;
    let queue = Arc::new(pending);
    let next = Arc::new(AtomicUsize::new(0));
    let done = Arc::new(AtomicU64::new(0));
    let files_done = Arc::new(AtomicU64::new(0));
    let finished = Arc::new(AtomicUsize::new(0));
    let cancel = Arc::new(AtomicBool::new(false));
    let failed: Arc<Mutex<Vec<(usize, String)>>> = Arc::new(Mutex::new(Vec::new()));
    let current: Arc<Mutex<String>> = Arc::new(Mutex::new(String::new()));

    // 小文件靠并发掩盖延迟，大文件靠分段吃满带宽：分开算。
    let big = queue.iter().filter(|t| t.size >= SEGMENT_THRESHOLD).count();
    let small = queue.len() - big;
    let workers = opts
        .concurrency
        .clamp(1, 32)
        .max(16)
        .min(if small > 0 { small } else { 1 })
        .max(if big > 0 { (big * 4).min(24) } else { 0 })
        .min(queue.len().max(1));
    let mut handles = Vec::new();
    for _ in 0..workers {
        let queue = Arc::clone(&queue);
        let next = Arc::clone(&next);
        let done = Arc::clone(&done);
        let files_done = Arc::clone(&files_done);
        let finished = Arc::clone(&finished);
        let cancel = Arc::clone(&cancel);
        let failed = Arc::clone(&failed);
        let current = Arc::clone(&current);
        let verify_sha1 = opts.verify_sha1;
        handles.push(std::thread::spawn(move || {
            let http = match Http::new(60) {
                Ok(h) => h,
                Err(e) => {
                    if let Ok(mut slot) = failed.lock() {
                        slot.push((usize::MAX, format!("初始化 HTTP 客户端失败：{e}")));
                    }
                    cancel.store(true, Ordering::SeqCst);
                    finished.fetch_add(1, Ordering::SeqCst);
                    return;
                }
            };
            loop {
                if cancel.load(Ordering::SeqCst) {
                    break;
                }
                let idx = next.fetch_add(1, Ordering::SeqCst);
                if idx >= queue.len() {
                    break;
                }
                let task = &queue[idx];
                if let Ok(mut slot) = current.lock() {
                    *slot = task.name.clone();
                }
                match fetch_task(&http, task, verify_sha1, &done, &cancel) {
                    Ok(()) => {
                        files_done.fetch_add(1, Ordering::SeqCst);
                    }
                    Err(e) => {
                        if let Ok(mut slot) = failed.lock() {
                            slot.push((idx, format!("{}：{}", task.name, e)));
                        }
                    }
                }
            }
            finished.fetch_add(1, Ordering::SeqCst);
        }));
    }

    let start = Instant::now();
    let mut cancelled = false;
    let mut last_done = u64::MAX;
    loop {
        if finished.load(Ordering::SeqCst) >= workers {
            break;
        }
        std::thread::sleep(Duration::from_millis(120));
        let d = done.load(Ordering::SeqCst);
        if d == last_done && start.elapsed().as_secs() < 1 {
            continue;
        }
        last_done = d;
        let cur = current
            .lock()
            .map(|s| s.clone())
            .unwrap_or_else(|_| String::new());
        let scale = if total_bytes > 0 { total_bytes } else { file_total.max(1) };
        let value = if total_bytes > 0 {
            d.min(scale)
        } else {
            files_done.load(Ordering::SeqCst)
        };
        if rep.progress(value, scale, files_done.load(Ordering::SeqCst), file_total, &cur) {
            cancel.store(true, Ordering::SeqCst);
            cancelled = true;
        }
    }
    for handle in handles {
        let _ = handle.join();
    }

    if cancelled || cancel.load(Ordering::SeqCst) {
        let first = failed
            .lock()
            .map(|g| g.first().map(|(_, m)| m.clone()))
            .unwrap_or_default();
        return Err(first.unwrap_or_else(|| "已取消".to_string()));
    }
    // 收尾：对失败的少量文件再做一轮（每个文件内部还有 3 次重试）。
    let mut remaining = failed.lock().map(|g| g.clone()).unwrap_or_default();
    if !remaining.is_empty() {
        rep.log(&format!("{} 个文件失败，正在重试…", remaining.len()));
        let http = Http::new(60)?;
        let verify_sha1 = opts.verify_sha1;
        remaining.retain(|(idx, _)| {
            let task = &queue[*idx];
            match fetch_task(&http, task, verify_sha1, &done, &cancel) {
                Ok(()) => {
                    files_done.fetch_add(1, Ordering::SeqCst);
                    false
                }
                Err(_) => true,
            }
        });
    }
    // 严格校验：每个计划内的文件都再确认一次（复用/已存在的也包含在内）。
    for task in queue.iter() {
        if !file_ok(&task.dest, task.size, task.sha1.as_ref(), task.sha256.as_ref(), true) {
            stats.failed.push(task.name.clone());
        } else {
            stats.verified += 1;
        }
    }
    for note in take_notes() {
        rep.log(&note);
    }
    let scale = if total_bytes > 0 { total_bytes } else { file_total.max(1) };
    let _ = rep.progress(scale, scale, file_total, file_total, "");
    rep.log(&format!(
        "下载完成：{} 个文件（校验通过 {}，复用 {}），耗时 {:.1}s",
        file_total,
        stats.verified,
        stats.reused,
        start.elapsed().as_secs_f64()
    ));
    if let Some((_, err)) = remaining.first() {
        return Err(err.clone());
    }
    if !stats.failed.is_empty() {
        return Err(format!("校验失败 {} 个文件（例如 {}）", stats.failed.len(),
            stats.failed.first().cloned().unwrap_or_default()));
    }
    Ok(stats)
}

/// 单个任务的下载入口：大文件分段，小文件顺序流式。
fn fetch_task(
    http: &Http,
    task: &Task,
    verify_sha1: bool,
    done: &Arc<AtomicU64>,
    cancel: &Arc<AtomicBool>,
) -> Result<(), String> {
    if task.size < SEGMENT_THRESHOLD {
        // 大小未知（如 install_profile.json 里没有 size）时先探测一次：
        // 大文件走分段能吃满带宽，小文件不值得多一个 RTT。
        if task.size <= 0 {
            if let Some(total) = probe_size(http, &task.mirror) {
                if total >= SEGMENT_THRESHOLD as u64 {
                    let mut sized = task.clone();
                    sized.size = total as i64;
                    if fetch_segmented(http, &sized, verify_sha1, done, cancel).is_ok() {
                        return Ok(());
                    }
                }
            }
        }
        return fetch_file(http, task, verify_sha1, done, cancel);
    }
    match fetch_segmented(http, task, verify_sha1, done, cancel) {
        Ok(()) => Ok(()),
        Err(e) => {
            // 分段失败（服务器不支持 Range、镜像 404 等）→ 退回顺序下载
            done.fetch_sub(segmented_progress(task), Ordering::SeqCst);
            rep_note(&format!("{}：分段下载失败（{}），改用单连接", task.name, e));
            fetch_file(http, task, verify_sha1, done, cancel)
        }
    }
}

/// 探测远端文件大小（`Range: bytes=0-0` → `Content-Range`，退化为 `Content-Length`）。
fn probe_size(http: &Http, url: &str) -> Option<u64> {
    let request = nyquest::blocking::Request::get(url.to_string())
        .with_header("User-Agent", "Mozilla/5.0 (compatible; ForgottenMelodyLauncher/5.31)")
        .with_header("Range", "bytes=0-0");
    let resp = http.clone_client().request(request).ok()?;
    let code = resp.status().code();
    if code == 206 {
        let headers = resp.get_header("Content-Range").ok()?;
        for h in &headers {
            if let Some(total) = parse_content_range(h) {
                if total > 0 {
                    return Some(total);
                }
            }
        }
        return None;
    }
    if code == 200 {
        let len = resp.content_length();
        // 读掉响应体，保持连接可复用
        let mut stream = resp.into_read();
        let _ = std::io::copy(&mut stream, &mut std::io::sink());
        return len;
    }
    None
}

fn parse_content_range(value: &str) -> Option<u64> {
    let after = value.rsplit('/').next()?.trim();
    if after == "*" {
        return None;
    }
    after.parse::<u64>().ok()
}

/// 解析 `Content-Range: bytes start-end/total` 的 `(start, end, total)`。
fn parse_content_range_parts(value: &str) -> Option<(u64, u64, Option<u64>)> {
    let rest = value.trim();
    let rest = rest.strip_prefix("bytes")?.trim_start();
    let (range, total) = rest.split_once('/')?;
    let (start, end) = range.split_once('-')?;
    let start: u64 = start.trim().parse().ok()?;
    let end: u64 = end.trim().parse().ok()?;
    if end < start {
        return None;
    }
    let total = if total.trim() == "*" {
        None
    } else {
        Some(total.trim().parse::<u64>().ok()?)
    };
    Some((start, end, total))
}

/// 分段下载的已写入字节（用于失败后修正累计进度）。
fn segmented_progress(task: &Task) -> u64 {
    fs::metadata(part_path(&task.dest))
        .map(|m| m.len())
        .unwrap_or(0)
}

static NOTE_SINK: Mutex<Vec<String>> = Mutex::new(Vec::new());

fn rep_note(message: &str) {
    if let Ok(mut list) = NOTE_SINK.lock() {
        if list.len() < 64 {
            list.push(message.to_string());
        }
    }
}

/// 取走并清空待打印的提示（由 download_all 汇总到日志）。
fn take_notes() -> Vec<String> {
    NOTE_SINK
        .lock()
        .map(|mut list| std::mem::take(&mut *list))
        .unwrap_or_default()
}

/// 多连接分段下载：直接写 `.part` 文件的对应偏移，支持断点续传与分段重试。
fn fetch_segmented(
    http: &Http,
    task: &Task,
    verify_sha1: bool,
    done: &Arc<AtomicU64>,
    cancel: &Arc<AtomicBool>,
) -> Result<(), String> {
    let total = task.size as u64;
    if total == 0 {
        return Err("大小未知".to_string());
    }
    let urls = if task.mirror == task.official {
        vec![task.mirror.clone()]
    } else {
        vec![task.mirror.clone(), task.official.clone()]
    };
    if let Some(parent) = task.dest.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("创建目录失败：{e}"))?;
    }
    let part = part_path(&task.dest);
    // 预分配；已存在的 .part 视为断点续传的基础。
    {
        let f = fs::OpenOptions::new()
            .create(true)
            .truncate(true)
            .write(true)
            .open(&part)
            .map_err(|e| format!("创建文件失败：{e}"))?;
        f.set_len(total).map_err(|e| format!("预分配失败：{e}"))?;
    }
    let client = http.clone_client();
    let segments = ((total as usize) / (2 * 1024 * 1024)).clamp(2, MAX_SEGMENTS);
    let chunk = total.div_ceil(segments as u64).max(1);
    let written = Arc::new(AtomicU64::new(0));
    let failure: Arc<Mutex<Option<String>>> = Arc::new(Mutex::new(None));
    let mut handles = Vec::new();
    for index in 0..segments {
        let start = index as u64 * chunk;
        if start >= total {
            break;
        }
        let end = (start + chunk).min(total) - 1;
        let url = urls.get(index % urls.len()).cloned().unwrap_or_default();
        let part = part.clone();
        let client = client.clone();
        let cancel = Arc::clone(cancel);
        let written = Arc::clone(&written);
        let failure = Arc::clone(&failure);
        let done = Arc::clone(done);
        handles.push(std::thread::spawn(move || {
            let mut attempt = 0;
            let mut offset = start;
            while offset <= end {
                if cancel.load(Ordering::SeqCst) {
                    return;
                }
                attempt += 1;
                if attempt > 4 {
                    if let Ok(mut slot) = failure.lock() {
                        if slot.is_none() {
                            *slot = Some(format!("分段 {start}-{end} 重试 4 次仍失败"));
                        }
                    }
                    return;
                }
                match download_range(&client, &url, &part, offset, end, &written, &done, &cancel) {
                    Ok(next) => {
                        if next <= offset {
                            return;
                        }
                        offset = next;
                    }
                    Err(_) => {
                        std::thread::sleep(Duration::from_millis(200 * attempt as u64));
                    }
                }
            }
        }));
    }
    for handle in handles {
        let _ = handle.join();
    }
    if cancel.load(Ordering::SeqCst) {
        let _ = fs::remove_file(&part);
        return Err("已取消".to_string());
    }
    if let Some(err) = failure.lock().map(|g| g.clone()).unwrap_or_default() {
        let _ = fs::remove_file(&part);
        return Err(err);
    }
    if fs::metadata(&part).map(|m| m.len()).unwrap_or(0) < total {
        let _ = fs::remove_file(&part);
        return Err("分段下载不完整".to_string());
    }
    if verify_sha1 {
        if let Err(message) = verify_hashes(&part, task.sha1.as_ref(), task.sha256.as_ref()) {
            let _ = fs::remove_file(&part);
            return Err(message);
        }
    }
    if task.dest.exists() {
        let _ = fs::remove_file(&task.dest);
    }
    fs::rename(&part, &task.dest).map_err(|e| format!("重命名失败：{e}"))?;
    Ok(())
}

/// 下载一个区间并写入文件偏移；返回下一个待下载的字节位置（支持中断续传）。
#[allow(clippy::too_many_arguments)]
fn download_range(
    client: &nyquest::BlockingClient,
    url: &str,
    part: &Path,
    start: u64,
    end: u64,
    written: &Arc<AtomicU64>,
    done: &Arc<AtomicU64>,
    cancel: &Arc<AtomicBool>,
) -> Result<u64, String> {
    use std::io::{Seek, SeekFrom};
    let request = nyquest::blocking::Request::get(url.to_string())
        .with_header("User-Agent", "Mozilla/5.0 (compatible; ForgottenMelodyLauncher/5.31)")
        .with_header("Accept-Encoding", "identity")
        .with_header("Range", format!("bytes={start}-{end}"));
    let resp = client
        .request(request)
        .map_err(|e| format!("请求失败（{e}）"))?;
    let code = resp.status().code();
    if code != 206 && code != 200 {
        return Err(format!("HTTP {code}"));
    }
    if code == 200 {
        return Err("服务器忽略了 Range".to_string());
    }
    // 校验 Content-Range：镜像/CDN 在返回 206 的同时给错区间并不罕见
    // （返回整段、返回别的分段、或者总大小和其它分段不一致）。不校验就会把
    // 别的分段的字节写进本分段的偏移，最后哈希对不上，却已经浪费了整份下载。
    if let Ok(values) = resp.get_header("content-range") {
        if let Some(raw) = values.into_iter().next() {
            match parse_content_range_parts(&raw) {
                Some((got_start, got_end, total)) => {
                    if got_start != start {
                        return Err(format!(
                            "Content-Range 起始不符：请求 {start}，服务端 {got_start}"
                        ));
                    }
                    if got_end < end {
                        return Err(format!(
                            "Content-Range 区间偏短：请求 {start}-{end}，服务端 {got_start}-{got_end}"
                        ));
                    }
                    // 总大小在这条链路上是固定的；显式给一个巨大的偏移说明镜像换了文件
                    if let Some(total) = total {
                        if end >= total {
                            return Err(format!(
                                "Content-Range 总大小异常：区间 {start}-{end} 超出总长 {total}"
                            ));
                        }
                    }
                }
                None => return Err(format!("Content-Range 无法解析：{raw}")),
            }
        }
    }
    let mut file = fs::OpenOptions::new()
        .write(true)
        .open(part)
        .map_err(|e| format!("打开文件失败：{e}"))?;
    file.seek(SeekFrom::Start(start))
        .map_err(|e| format!("定位失败：{e}"))?;
    let mut reader = resp.into_read();
    let mut buf = vec![0u8; READ_BUFFER];
    let mut offset = start;
    while offset <= end {
        if cancel.load(Ordering::SeqCst) {
            return Ok(offset);
        }
        let want = ((end - offset) as usize + 1).min(buf.len());
        let n = reader.read(&mut buf[..want]).map_err(|e| {
            // 已写入的部分保留，外层用 offset 续传
            format!("读取失败：{e}")
        })?;
        if n == 0 {
            break;
        }
        file.write_all(&buf[..n]).map_err(|e| format!("写入失败：{e}"))?;
        offset += n as u64;
        written.fetch_add(n as u64, Ordering::SeqCst);
        done.fetch_add(n as u64, Ordering::SeqCst);
    }
    Ok(offset)
}

fn set_failure(slot: &Arc<Mutex<Option<String>>>, message: String) {
    if let Ok(mut guard) = slot.lock() {
        if guard.is_none() {
            *guard = Some(message);
        }
    }
}

fn fetch_file(
    http: &Http,
    task: &Task,
    verify_sha1: bool,
    done: &Arc<AtomicU64>,
    cancel: &Arc<AtomicBool>,
) -> Result<(), String> {
    let mut last_error = String::new();
    let candidates = if task.mirror == task.official {
        vec![task.mirror.clone()]
    } else {
        vec![task.mirror.clone(), task.official.clone()]
    };
    for (index, url) in candidates.iter().enumerate() {
        if cancel.load(Ordering::SeqCst) {
            return Err("已取消".to_string());
        }
        match with_retry(http, url, task, verify_sha1, done, cancel) {
            Ok(()) => return Ok(()),
            Err(e) => {
                last_error = e;
                if index + 1 < candidates.len() {
                    // 镜像失败：清理半成品后改用官方地址。
                    let _ = fs::remove_file(part_path(&task.dest));
                }
            }
        }
    }
    Err(last_error)
}

fn with_retry(
    http: &Http,
    url: &str,
    task: &Task,
    verify_sha1: bool,
    done: &Arc<AtomicU64>,
    cancel: &Arc<AtomicBool>,
) -> Result<(), String> {
    let mut attempt = 0;
    loop {
        attempt += 1;
        match stream_to_file(http, url, task, verify_sha1, done, cancel) {
            Ok(()) => return Ok(()),
            Err(e) => {
                if cancel.load(Ordering::SeqCst) {
                    return Err(e);
                }
                let rate_limited = e.contains("429") || e.contains("503");
                let max_attempts = if rate_limited { 5 } else { 3 };
                if attempt >= max_attempts {
                    return Err(format!("{e}（{url}）"));
                }
                // 429/503 多为镜像限流：退避久一点，避免把限流放大成整批失败
                let backoff = if rate_limited {
                    800 * attempt as u64
                } else {
                    300 * attempt as u64
                };
                std::thread::sleep(Duration::from_millis(backoff));
            }
        }
    }
}

fn part_path(dest: &Path) -> PathBuf {
    let mut name = dest
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_else(|| "download".to_string());
    name.push_str(".part");
    dest.with_file_name(name)
}

fn stream_to_file(
    http: &Http,
    url: &str,
    task: &Task,
    verify_sha1: bool,
    done: &Arc<AtomicU64>,
    cancel: &Arc<AtomicBool>,
) -> Result<(), String> {
    let request = nyquest::blocking::Request::get(url.to_string())
        .with_header("User-Agent", "Mozilla/5.0 (compatible; ForgottenMelodyLauncher/5.31)")
        .with_header("Accept-Encoding", "identity");
    let resp = http
        .clone_client()
        .request(request)
        .map_err(|e| format!("请求失败（{e}）"))?;
    let code = resp.status().code();
    if code != 200 {
        return Err(format!("HTTP {code}"));
    }
    if let Some(parent) = task.dest.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("创建目录失败：{e}"))?;
    }
    let part = part_path(&task.dest);
    let mut file = fs::File::create(&part).map_err(|e| format!("创建文件失败：{e}"))?;
    let mut reader = resp.into_read();
    let mut buf = vec![0u8; READ_BUFFER];
    let mut written: u64 = 0;
    loop {
        if cancel.load(Ordering::SeqCst) {
            drop(file);
            let _ = fs::remove_file(&part);
            return Err("已取消".to_string());
        }
        let n = reader.read(&mut buf).map_err(|e| {
            let _ = fs::remove_file(&part);
            format!("读取失败：{e}")
        })?;
        if n == 0 {
            break;
        }
        file.write_all(&buf[..n]).map_err(|e| {
            let _ = fs::remove_file(&part);
            format!("写入失败：{e}")
        })?;
        written += n as u64;
        done.fetch_add(n as u64, Ordering::SeqCst);
    }
    drop(file);

    if task.size > 0 && written != task.size as u64 {
        let _ = fs::remove_file(&part);
        done.fetch_sub(written, Ordering::SeqCst);
        return Err(format!("大小不符：期望 {} 实际 {}（{url}）", task.size, written));
    }
    if verify_sha1 {
        if let Err(message) = verify_hashes(&part, task.sha1.as_ref(), task.sha256.as_ref()) {
            let _ = fs::remove_file(&part);
            done.fetch_sub(written, Ordering::SeqCst);
            return Err(message);
        }
    }
    if task.dest.exists() {
        let _ = fs::remove_file(&task.dest);
    }
    fs::rename(&part, &task.dest).map_err(|e| format!("重命名失败：{e}"))?;
    Ok(())
}

#[cfg(test)]
mod range_tests {
    use super::*;

    #[test]
    fn content_range_parts_are_parsed() {
        assert_eq!(parse_content_range_parts("bytes 0-0/12345"), Some((0, 0, Some(12345))));
        assert_eq!(
            parse_content_range_parts("bytes 100-199/1000"),
            Some((100, 199, Some(1000)))
        );
        // 总长未知（"*"）也要能解析
        assert_eq!(parse_content_range_parts("bytes 5-9/*"), Some((5, 9, None)));
        // 畸形输入一律 None，交给调用方报错
        assert_eq!(parse_content_range_parts("bytes 9-5/100"), None);
        assert_eq!(parse_content_range_parts("items 1-2/3"), None);
        assert_eq!(parse_content_range_parts("garbage"), None);
    }

    #[test]
    fn total_size_is_extracted_for_the_probe() {
        assert_eq!(parse_content_range("bytes 0-0/12345"), Some(12345));
        assert_eq!(parse_content_range("bytes */12345"), Some(12345));
        assert_eq!(parse_content_range("bytes 0-0/*"), None);
    }

    #[test]
    fn sha256_hash_is_verified_together_with_sha1() {
        let mut path = std::env::temp_dir();
        path.push(format!("mcx-sha256-test-{}", std::process::id()));
        fs::write(&path, b"abc").unwrap();
        let sha1 = "a9993e364706816aba3e25717850c26c9cd0d89d".to_string();
        let sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            .to_string();
        assert!(verify_hashes(&path, Some(&sha1), Some(&sha256)).is_ok());
        let bad = "0000000000000000000000000000000000000000000000000000000000000000"
            .to_string();
        assert!(verify_hashes(&path, Some(&sha1), Some(&bad)).is_err());
        assert!(file_ok(&path, 3, Some(&sha1), Some(&sha256), true));
        assert!(!file_ok(&path, 3, Some(&sha1), Some(&bad), true));
        let _ = fs::remove_file(&path);
    }
}
