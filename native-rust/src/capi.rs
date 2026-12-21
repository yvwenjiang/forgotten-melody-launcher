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

//! 纯 C ABI：让 `mc_download.dll` / `libmc_download.so` 可以**脱离启动器单独发布**
//! 并被其它程序（C / C++ / Rust / Python ctypes / 游戏服务端工具）直接调用。
//!
//! 约定：
//! - 所有返回 `*mut c_char` 的函数返回一个 **UTF-8 JSON 字符串**，用完必须调用
//!   [`mcx_free`] 释放；失败时返回 `{"ok":false,"error":"..."}`。
//! - 不抛异常、不 abort：内部错误一律转成 JSON。
//! - 回调在调用者线程上同步执行（`mcx_install` 是阻塞调用），因此回调里可以直接
//!   更新自己的进度条，不需要考虑线程安全。
//!
//! 头文件见 `include/mc_download.h`。

use crate::install::{self, InstallOptions, Reporter};
use crate::json::Value;
use crate::version::{Platform, SourceConfig};
use std::ffi::{c_char, c_void, CStr, CString};
use std::path::PathBuf;

/// 进度回调：返回 0 表示请求取消，非 0 表示继续。
pub type MProgressFn =
    extern "C" fn(done: u64, total: u64, files_done: u64, files_total: u64, current: *const c_char, user: *mut c_void) -> i32;
/// 日志回调。
pub type MLogFn = extern "C" fn(message: *const c_char, user: *mut c_void);

struct CReporter {
    progress: Option<MProgressFn>,
    log: Option<MLogFn>,
    user: *mut c_void,
}

// 安全前提：`install()` 只在调用线程上使用 Reporter（工作线程只下载，不回调），
// 所以这里的裸指针不会跨线程使用。
unsafe impl Send for CReporter {}
unsafe impl Sync for CReporter {}

impl Reporter for CReporter {
    fn log(&self, message: &str) {
        if let Some(callback) = self.log {
            if let Ok(text) = CString::new(message) {
                callback(text.as_ptr(), self.user);
            }
        }
    }

    fn progress(&self, done: u64, total: u64, files_done: u64, files_total: u64, current: &str) -> bool {
        match self.progress {
            Some(callback) => {
                let text = CString::new(current).unwrap_or_else(|_| CString::new("").unwrap());
                callback(done, total, files_done, files_total, text.as_ptr(), self.user) == 0
            }
            None => false,
        }
    }
}

fn to_c_string(json: String) -> *mut c_char {
    match CString::new(json) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn error(message: &str) -> *mut c_char {
    let mut out = Value::obj();
    out.set("ok", Value::Bool(false));
    out.set("error", Value::Str(message.to_string()));
    to_c_string(out.to_json())
}

unsafe fn read_c_string(ptr: *const c_char) -> Option<String> {
    if ptr.is_null() {
        return None;
    }
    CStr::from_ptr(ptr).to_str().ok().map(|s| s.to_string())
}

/// 库版本号，例如 `"4.9.0"`。
#[no_mangle]
pub extern "C" fn mcx_version() -> *mut c_char {
    to_c_string(format!("{}", env!("CARGO_PKG_VERSION")))
}

/// 释放本库返回的字符串（必须用它释放，不能 free）。
#[no_mangle]
pub unsafe extern "C" fn mcx_free(ptr: *mut c_char) {
    if !ptr.is_null() {
        drop(CString::from_raw(ptr));
    }
}

/// 扫描本地版本目录，返回
/// `{"ok":true,"elapsedMs":N,"installed":[{"id","type","releaseTime","base","loader",...}],
/// "incomplete":[...]}`。
#[no_mangle]
pub unsafe extern "C" fn mcx_scan_versions(game_dir: *const c_char) -> *mut c_char {
    match read_c_string(game_dir) {
        Some(dir) if !dir.is_empty() => {
            to_c_string(crate::versions::scan_json(std::path::Path::new(&dir)))
        }
        _ => error("缺少游戏目录"),
    }
}

/// 拉取远程版本清单。`include_snapshots` 非 0 时包含快照。
#[no_mangle]
pub unsafe extern "C" fn mcx_manifest(
    source_json: *const c_char,
    include_snapshots: i32,
) -> *mut c_char {
    let text = read_c_string(source_json).unwrap_or_default();
    let cfg = Value::parse(&text).unwrap_or_else(|_| Value::obj());
    let source = SourceConfig::from_json(&cfg);
    match install::manifest(&source, include_snapshots != 0) {
        Ok(value) => to_c_string(value.to_json()),
        Err(e) => error(&e),
    }
}

/// 批量下载（与 Java 的 `BulkDownload` 等价，供独立调用者使用）。
///
/// `config_json`：`{"concurrency":16,"verify":true,"files":[{"url","fallback","dest","size","sha1","sha256","name"}]}`
#[no_mangle]
pub unsafe extern "C" fn mcx_download_batch(
    config_json: *const c_char,
    progress: Option<MProgressFn>,
    log: Option<MLogFn>,
    user: *mut c_void,
) -> *mut c_char {
    let text = read_c_string(config_json).unwrap_or_default();
    let cfg = match Value::parse(&text) {
        Ok(value) => value,
        Err(e) => return error(&format!("配置解析失败：{e}")),
    };
    let Some(files) = cfg.get("files").and_then(|v| v.as_arr()) else {
        return error("缺少 files 数组");
    };
    let mut items = Vec::with_capacity(files.len());
    for file in files {
        let dest = file.str_or("dest", "");
        if dest.is_empty() {
            continue;
        }
        items.push(install::BatchItem {
            url: file.str_or("url", ""),
            fallback: file.str_or("fallback", ""),
            dest: PathBuf::from(dest),
            size: file.i64_or("size", 0),
            sha1: file.str_or("sha1", ""),
            sha256: file.str_or("sha256", ""),
            name: file.str_or("name", ""),
        });
    }
    if items.is_empty() {
        return error("没有待下载文件");
    }
    let reporter = CReporter {
        progress,
        log,
        user,
    };
    let concurrency = cfg.i64_or("concurrency", 16).clamp(1, 64) as usize;
    let verify = cfg.bool_or("verify", true);
    match install::download_batch(items, concurrency, verify, &reporter) {
        Ok(stats) => {
            let mut out = Value::obj();
            out.set("ok", Value::Bool(true));
            out.set("verified", Value::Num(stats.verified as f64));
            out.set("reused", Value::Num(stats.reused as f64));
            to_c_string(out.to_json())
        }
        Err(e) => error(&e),
    }
}

/// 执行安装（解析版本链 → 下载运行库/资源 → 校验），阻塞直到完成。
///
/// `config_json` 字段与 JNI 版一致：`gameDir`、`versionId`、`concurrency`、
/// `verifySha1`、`platformOs`、`arch`、`source`。
#[no_mangle]
pub unsafe extern "C" fn mcx_install(
    config_json: *const c_char,
    progress: Option<MProgressFn>,
    log: Option<MLogFn>,
    user: *mut c_void,
) -> *mut c_char {
    let text = read_c_string(config_json).unwrap_or_default();
    let cfg = match Value::parse(&text) {
        Ok(value) => value,
        Err(e) => return error(&format!("配置解析失败：{e}")),
    };
    let game_dir = cfg.str_or("gameDir", "");
    let version_id = cfg.str_or("versionId", "");
    if game_dir.is_empty() {
        return error("缺少 gameDir");
    }
    if version_id.is_empty() {
        return error("缺少 versionId");
    }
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
        reuse_dirs: cfg
            .get("reuseDirs")
            .and_then(|v| v.as_arr())
            .map(|items| {
                items
                    .iter()
                    .filter_map(|item| item.as_str().map(PathBuf::from))
                    .collect()
            })
            .unwrap_or_default(),
    };
    let reporter = CReporter {
        progress,
        log,
        user,
    };
    match install::install(&options, &reporter) {
        Ok(result) => {
            let mut out = Value::obj();
            out.set("ok", Value::Bool(true));
            out.set("id", Value::Str(result.id));
            out.set("mainClass", Value::Str(result.main_class));
            out.set("classpath", Value::Arr(
                result
                    .classpath
                    .iter()
                    .map(|p| Value::Str(p.to_string_lossy().to_string()))
                    .collect(),
            ));
            to_c_string(out.to_json())
        }
        Err(e) => error(&e),
    }
}

/// 内容搜索（Modrinth / CurseForge）。
///
/// 入参 JSON：`{"source":"modrinth","kind":"mod","query":"sodium","limit":24,
/// "loader":"fabric","mc":"1.20.1","curseforgeKey":"","curseforgeBase":""}`。
/// 返回项目数组，字段与启动器内部一致（id/title/description/author/downloads/...）。
#[no_mangle]
pub extern "C" fn mcx_content_search(request_json: *const c_char) -> *mut c_char {
    let text = match unsafe { read_c_string(request_json) } {
        Some(value) => value,
        None => return error("缺少请求 JSON"),
    };
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let req = crate::content::SearchRequest::from_json(
            &Value::parse(&text).unwrap_or_else(|_| Value::obj()),
        );
        match crate::content::search(&req) {
            Ok(list) => to_c_string(list.to_json()),
            Err(e) => error(&e),
        }
    }))
    .unwrap_or_else(|_| error("内容搜索 panic"))
}

/// 某个项目的文件列表。入参 JSON：`{"source":"modrinth","projectId":"...","loader":"fabric","mc":"1.20.1"}`。
#[no_mangle]
pub extern "C" fn mcx_content_versions(request_json: *const c_char) -> *mut c_char {
    let text = match unsafe { read_c_string(request_json) } {
        Some(value) => value,
        None => return error("缺少请求 JSON"),
    };
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let req = crate::content::VersionsRequest::from_json(
            &Value::parse(&text).unwrap_or_else(|_| Value::obj()),
        );
        match crate::content::versions(&req) {
            Ok(list) => to_c_string(list.to_json()),
            Err(e) => error(&e),
        }
    }))
    .unwrap_or_else(|_| error("文件列表 panic"))
}

/// 加载器版本目录。请求：`{"type":"fabric","mode":"game|loader","mc":"1.20.1",…}`。
#[no_mangle]
pub extern "C" fn mcx_loader_versions(request_json: *const c_char) -> *mut c_char {
    let text = match unsafe { read_c_string(request_json) } {
        Some(value) => value,
        None => return error("缺少请求 JSON"),
    };
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let req = crate::loaders::VersionsRequest::from_json(
            &Value::parse(&text).unwrap_or_else(|_| Value::obj()),
        );
        match crate::loaders::versions(&req) {
            Ok(list) => to_c_string(list.to_json()),
            Err(e) => error(&e),
        }
    }))
    .unwrap_or_else(|_| error("加载器目录 panic"))
}

/// Modrinth 游戏版本列表（无参数）。
#[no_mangle]
pub extern "C" fn mcx_game_versions() -> *mut c_char {
    std::panic::catch_unwind(|| match crate::content::game_versions() {
        Ok(list) => to_c_string(list.to_json()),
        Err(e) => error(&e),
    })
    .unwrap_or_else(|_| error("游戏版本列表 panic"))
}

/// 按 SHA-1 反查版本。
#[no_mangle]
pub extern "C" fn mcx_version_by_hash(sha1: *const c_char) -> *mut c_char {
    let text = match unsafe { read_c_string(sha1) } {
        Some(value) => value,
        None => return error("缺少 sha1"),
    };
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        match crate::content::version_by_hash(&text) {
            Ok(item) => to_c_string(item.to_json()),
            Err(e) => error(&e),
        }
    }))
    .unwrap_or_else(|_| error("按哈希反查 panic"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_is_readable() {
        let ptr = mcx_version();
        assert!(!ptr.is_null());
        unsafe {
            let text = CStr::from_ptr(ptr).to_str().unwrap().to_string();
            mcx_free(ptr);
            assert!(!text.is_empty());
        }
    }

    #[test]
    fn missing_dir_is_error_json() {
        let ptr = unsafe { mcx_scan_versions(std::ptr::null()) };
        assert!(!ptr.is_null());
        unsafe {
            let text = CStr::from_ptr(ptr).to_str().unwrap().to_string();
            mcx_free(ptr);
            assert!(text.contains("\"ok\":false"));
        }
    }
}
