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

//! Rust 核心的 JNI 出口。
//!
//! Java 侧只保留两类调用点：
//! * `NativeCore.install(configJson, callback)` —— 版本解析 + 并发下载（原 `prepare`）。
//! * `NativeCore.manifest(sourceJson, includeSnapshots)` —— 版本清单。
//!
//! 所有失败都折算为 `{"ok":false,"error":"..."}`，避免跨语言的异常语义差异。

use crate::install::{self, InstallOptions, InstallResult, Reporter};
use crate::json::{self, Value};
use crate::version::{Platform, SourceConfig};
use jni::objects::{JObject, JString, JValue, JValueOwned};
use jni::sys::jstring;
use jni::JNIEnv;
use std::cell::RefCell;
use std::path::PathBuf;

const VERSION_TYPE_SNAPSHOT: &str = "snapshot";

struct JniReporter<'a, 'b> {
    env: &'b RefCell<JNIEnv<'a>>,
    callback: JObject<'a>,
}

impl Reporter for JniReporter<'_, '_> {
    fn log(&self, message: &str) {
        let mut env = self.env.borrow_mut();
        let Ok(text) = env.new_string(message) else {
            return;
        };
        let arg = JObject::from(text);
        let _ = env.call_method(
            &self.callback,
            "onLog",
            "(Ljava/lang/String;)V",
            &[JValue::Object(&arg)],
        );
        let _ = env.delete_local_ref(arg);
    }

    fn progress(
        &self,
        done: u64,
        total: u64,
        files_done: u64,
        files_total: u64,
        current: &str,
    ) -> bool {
        let mut env = self.env.borrow_mut();
        let Ok(text) = env.new_string(current) else {
            return false;
        };
        let arg = JObject::from(text);
        let result = env.call_method(
            &self.callback,
            "onProgress",
            "(JJJJLjava/lang/String;)Z",
            &[
                JValue::Long(done as i64),
                JValue::Long(total as i64),
                JValue::Long(files_done as i64),
                JValue::Long(files_total as i64),
                JValue::Object(&arg),
            ],
        );
        let _ = env.delete_local_ref(arg);
        match result {
            Ok(JValueOwned::Bool(flag)) => flag != 0,
            _ => false,
        }
    }
}

fn read_string(env: &mut JNIEnv, value: &JString) -> Result<String, String> {
    env.get_string(value)
        .map(|s| s.into())
        .map_err(|e| format!("读取字符串参数失败：{e}"))
}

/// 从 JSON 数组里读路径列表（`reuseDirs`）。
fn parse_paths(cfg: &Value, key: &str) -> Vec<std::path::PathBuf> {
    cfg.get(key)
        .and_then(|v| v.as_arr())
        .map(|items| {
            items
                .iter()
                .filter_map(|item| item.as_str().map(std::path::PathBuf::from))
                .collect()
        })
        .unwrap_or_default()
}

fn error_json(message: String) -> Value {
    let mut out = Value::obj();
    out.set("ok", Value::Bool(false));
    out.set("error", Value::Str(message));
    out
}

fn result_json(result: InstallResult) -> Value {
    let mut out = Value::obj();
    out.set("ok", Value::Bool(true));
    out.set("id", Value::Str(result.id));
    out.set("versionType", Value::Str(result.version_type));
    out.set("mainClass", Value::Str(result.main_class));
    out.set(
        "minecraftArguments",
        match result.minecraft_arguments {
            Some(text) => Value::Str(text),
            None => Value::Null,
        },
    );
    let mut jvm = Value::Arr(Vec::new());
    for arg in result.jvm_arguments {
        jvm.push(arg);
    }
    out.set("jvmArguments", jvm);
    let mut game = Value::Arr(Vec::new());
    for arg in result.game_arguments {
        game.push(arg);
    }
    out.set("gameArguments", game);
    out.set("classpath", path_array(result.classpath));
    out.set("nativesDir", path_value(result.natives_dir));
    out.set("nativeJars", path_array(result.native_jars));
    out.set("verified", Value::Num(result.verified as f64));
    out.set("reused", Value::Num(result.reused as f64));
    if !result.failed.is_empty() {
        let mut failed = Value::Arr(Vec::new());
        for name in result.failed {
            failed.push(Value::Str(name));
        }
        out.set("failed", failed);
    }
    out.set("assetsRoot", path_value(result.assets_root));
    out.set(
        "assetIndexId",
        match result.asset_index_id {
            Some(id) => Value::Str(id),
            None => Value::Null,
        },
    );
    out.set(
        "clientJar",
        match result.client_jar {
            Some(path) => path_value(path),
            None => Value::Null,
        },
    );
    out
}

fn path_value(path: PathBuf) -> Value {
    Value::Str(path.to_string_lossy().to_string())
}

fn path_array(paths: Vec<PathBuf>) -> Value {
    let mut arr = Value::Arr(Vec::new());
    for path in paths {
        arr.push(path_value(path));
    }
    arr
}

#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeInstall(
    env: JNIEnv,
    _class: JObject,
    config: JString,
    callback: JObject,
) -> jstring {
    let env_cell = RefCell::new(env);
    let parsed = {
        let mut borrowed = env_cell.borrow_mut();
        read_string(&mut borrowed, &config)
    };

    let payload: Result<InstallResult, Value> = match parsed {
        Err(message) => Err(error_json(message)),
        Ok(text) => match Value::parse(&text) {
            Err(e) => Err(error_json(format!("配置解析失败：{e}"))),
            Ok(cfg) => {
                let game_dir = cfg.str_or("gameDir", "");
                let version_id = cfg.str_or("versionId", "");
                if game_dir.is_empty() {
                    Err(error_json("缺少 gameDir".to_string()))
                } else if version_id.is_empty() {
                    Err(error_json("缺少 versionId".to_string()))
                } else {
                    let source_json = cfg.get("source").cloned().unwrap_or_else(Value::obj);
                    let options = InstallOptions {
                        game_dir: PathBuf::from(game_dir),
                        version_id,
                        source: SourceConfig::from_json(&source_json),
                        platform: Platform {
                            os: cfg.str_or("platformOs", &Platform::current().os),
                            arch: cfg.str_or("arch", &Platform::current().arch),
                        },
                        concurrency: cfg.i64_or("concurrency", 8).clamp(1, 64) as usize,
                        verify_sha1: cfg.bool_or("verifySha1", true),
                        verify_existing: cfg.bool_or("verifyExisting", true),
                        reuse_dirs: parse_paths(&cfg, "reuseDirs"),
                    };
                    let reporter = JniReporter {
                        env: &env_cell,
                        callback,
                    };
                    install::install(&options, &reporter).map_err(error_json)
                }
            }
        },
    };

    let json_text = match payload {
        Ok(result) => result_json(result).to_json(),
        Err(value) => value.to_json(),
    };

    let mut env = env_cell.into_inner();
    match env.new_string(json_text) {
        Ok(text) => text.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 批量下载：`{"concurrency":16,"verify":true,"files":[{"url","fallback","dest","size","sha1","sha256","name"}]}`
///
/// 供 Java 侧 `BulkDownload`（模组 / 加载器运行库 / 整合包）使用：走的是与版本安装
/// 同一套下载器（多连接分段 + 镜像回退 + 断点续传 + 严格校验），比纯 Java 快很多。
#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeDownloadBatch(
    env: JNIEnv,
    _class: JObject,
    config_json: JString,
    callback: JObject,
) -> jstring {
    let env_cell = RefCell::new(env);
    let payload = (|| -> Result<Value, Value> {
        let text = {
            let mut env = env_cell.borrow_mut();
            read_string(&mut env, &config_json).map_err(|e| error_json(e))?
        };
        let cfg = Value::parse(&text).map_err(|e| error_json(format!("配置解析失败：{e}")))?;
        let items = parse_batch(&cfg).map_err(error_json)?;
        if items.is_empty() {
            return Err(error_json("没有待下载文件".to_string()));
        }
        let concurrency = cfg.i64_or("concurrency", 16).clamp(1, 64) as usize;
        let verify = cfg.bool_or("verify", true);
        let reporter = JniReporter {
            env: &env_cell,
            callback,
        };
        match crate::install::download_batch(items, concurrency, verify, &reporter) {
            Ok(stats) => {
                let mut out = Value::obj();
                out.set("ok", Value::Bool(true));
                out.set("verified", Value::Num(stats.verified as f64));
                out.set("reused", Value::Num(stats.reused as f64));
                if !stats.failed.is_empty() {
                    let mut failed = Value::Arr(Vec::new());
                    for name in &stats.failed {
                        failed.push(Value::Str(name.clone()));
                    }
                    out.set("failed", failed);
                }
                Ok(out)
            }
            Err(e) => Err(error_json(e)),
        }
    })();
    let json_text = match payload {
        Ok(value) => value.to_json(),
        Err(value) => value.to_json(),
    };
    let mut env = env_cell.into_inner();
    match env.new_string(json_text) {
        Ok(text) => text.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn parse_batch(cfg: &Value) -> Result<Vec<crate::install::BatchItem>, String> {
    let files = cfg
        .get("files")
        .and_then(|v| v.as_arr())
        .ok_or_else(|| "缺少 files 数组".to_string())?;
    let mut items = Vec::with_capacity(files.len());
    for file in files {
        let dest = file.str_or("dest", "");
        if dest.is_empty() {
            continue;
        }
        items.push(crate::install::BatchItem {
            url: file.str_or("url", ""),
            fallback: file.str_or("fallback", ""),
            dest: std::path::PathBuf::from(dest),
            size: file.i64_or("size", 0),
            sha1: file.str_or("sha1", ""),
            sha256: file.str_or("sha256", ""),
            name: file.str_or("name", ""),
        });
    }
    Ok(items)
}

/// 扫描本地 `versions/` 目录，返回
/// `{"ok":true,"elapsedMs":N,"installed":[...],"incomplete":[...]}`。
///
/// 一次调用返回两个列表（Java 侧原本要扫两遍目录、逐个解析 JSON）。
#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeScanVersions(
    mut env: JNIEnv,
    _class: JObject,
    game_dir: JString,
) -> jstring {
    let text = read_string(&mut env, &game_dir).unwrap_or_default();
    let json = if text.is_empty() {
        "{\"ok\":false,\"error\":\"缺少游戏目录\"}".to_string()
    } else {
        crate::versions::scan_json(std::path::Path::new(&text))
    };
    match env.new_string(json) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeManifest(
    mut env: JNIEnv,
    _class: JObject,
    source_json: JString,
    include_snapshots: jni::sys::jboolean,
) -> jstring {
    let text = read_string(&mut env, &source_json).unwrap_or_default();
    let result = (|| -> Result<Value, String> {
        let cfg = Value::parse(&text).unwrap_or_else(|_| Value::obj());
        let source = SourceConfig::from_json(&cfg);
        crate::install::manifest(&source, include_snapshots != 0)
    })()
    .unwrap_or_else(|e| error_json(e));

    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 内容搜索（Modrinth / CurseForge），入参与返回都是 JSON 字符串。
///
/// 入参形如 `{"source":"modrinth","kind":"mod","query":"sodium","limit":24}`，
/// 返回 `[{"id":"...","title":"...", ...}]` 或 `{"ok":false,"error":"..."}`。
#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeContentSearch(
    mut env: JNIEnv,
    _class: JObject,
    request_json: JString,
) -> jstring {
    let text = read_string(&mut env, &request_json).unwrap_or_default();
    let result = (|| -> Result<Value, String> {
        let req = crate::content::SearchRequest::from_json(
            &Value::parse(&text).unwrap_or_else(|_| Value::obj()),
        );
        crate::content::search(&req)
    })()
    .unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 某个项目的文件列表，入参与返回都是 JSON 字符串。
#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeContentVersions(
    mut env: JNIEnv,
    _class: JObject,
    request_json: JString,
) -> jstring {
    let text = read_string(&mut env, &request_json).unwrap_or_default();
    let result = (|| -> Result<Value, String> {
        let req = crate::content::VersionsRequest::from_json(
            &Value::parse(&text).unwrap_or_else(|_| Value::obj()),
        );
        crate::content::versions(&req)
    })()
    .unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

// 保留给单元测试：确保 JSON 序列化不丢失字段。
#[allow(dead_code)]
fn _assert_json_roundtrip(value: &Value) -> String {
    json::Value::parse(&value.to_json())
        .map(|v| v.to_json())
        .unwrap_or_default()
}

// ---------------------------------------------------------------- 加载器目录 / 版本标签

/// 加载器版本目录（Fabric/Quilt/Forge/NeoForge）。
#[no_mangle]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeLoaderVersions(
    mut env: JNIEnv,
    _class: JObject,
    request_json: JString,
) -> jstring {
    let text = read_string(&mut env, &request_json).unwrap_or_default();
    let result = (|| -> Result<Value, String> {
        let req = crate::loaders::VersionsRequest::from_json(
            &Value::parse(&text).unwrap_or_else(|_| Value::obj()),
        );
        crate::loaders::versions(&req)
    })()
    .unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// Modrinth 支持的游戏版本列表（仅正式版，新的在前）。
#[no_mangle]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeGameVersions(
    mut env: JNIEnv,
    _class: JObject,
) -> jstring {
    let result = crate::content::game_versions().unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 按 SHA-1 反查版本。
#[no_mangle]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeVersionByHash(
    mut env: JNIEnv,
    _class: JObject,
    sha1: JString,
) -> jstring {
    let text = read_string(&mut env, &sha1).unwrap_or_default();
    let result = crate::content::version_by_hash(&text).unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 按 id / slug 取单个项目。
#[no_mangle]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeContentProject(
    mut env: JNIEnv,
    _class: JObject,
    id_or_slug: JString,
) -> jstring {
    let text = read_string(&mut env, &id_or_slug).unwrap_or_default();
    let result = crate::content::project(&text).unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 按版本 ID 取单个版本。
#[no_mangle]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeContentVersion(
    mut env: JNIEnv,
    _class: JObject,
    version_id: JString,
) -> jstring {
    let text = read_string(&mut env, &version_id).unwrap_or_default();
    let result = crate::content::version(&text).unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 批量取项目（ids 为 JSON 数组字符串）。
#[no_mangle]
pub extern "system" fn Java_com_forgottenmelody_download_NativeCore_nativeContentProjects(
    mut env: JNIEnv,
    _class: JObject,
    ids_json: JString,
) -> jstring {
    let text = read_string(&mut env, &ids_json).unwrap_or_default();
    let result = crate::content::projects(&text).unwrap_or_else(|e| error_json(e));
    match env.new_string(result.to_json()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
