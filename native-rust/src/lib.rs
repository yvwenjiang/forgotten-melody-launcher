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

//! mc_download —— Rust JNI 多线程分段下载核心。
//!
//! 导出符号严格遵循 `Java_<包名>_<类名>_<方法名>` 命名规范，对应
//! `com.forgottenmelody.download.NativeBridge` 的 native 方法。
//!
//! 白皮书 3.5 要求导出函数用 `catch_unwind` 包裹并将失败转换为错误码。这里
//! 需要澄清一处白皮书的内部矛盾：`panic = "abort"`（3.1）下 `catch_unwind`
//! 实际不生效（abort 直接终止进程）。因此真正的防护是「库代码内零 panic」——
//! 不使用 `unwrap` / `expect`，全部走显式 `match` / `?`；`catch_unwind` 仅作为
//! dev 构建（默认 unwind）下的额外兜底保留。

pub mod callback;
pub mod capi;
pub mod content;
mod downloader;
mod http;
pub mod install;
pub mod json;
pub mod loaders;
mod jni_core;
mod sha1;
mod sha256;
pub mod version;
pub mod versions;

use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong, JNI_VERSION_1_8};
use jni::{JNIEnv, JavaVM};
use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

/// 活跃下载句柄注册表。Java 侧 `freeHandle` 时从这里移除。
static HANDLES: OnceLock<Mutex<HashMap<i64, Arc<downloader::DownloadHandle>>>> = OnceLock::new();

/// 单调递增的句柄 id 生成器（从 1 开始，负值保留给错误码）。
static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);

fn handles() -> &'static Mutex<HashMap<i64, Arc<downloader::DownloadHandle>>> {
    HANDLES.get_or_init(|| Mutex::new(HashMap::new()))
}

fn next_handle() -> i64 {
    NEXT_HANDLE.fetch_add(1, Ordering::Relaxed)
}

/// JVM 加载动态库时调用一次：注册 nyquest 后端并保存全局 JavaVM。
#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn JNI_OnLoad(
    vm: *mut jni::sys::JavaVM,
    _reserved: *mut std::ffi::c_void,
) -> jint {
    // nyquest 后端只能注册一次，重复注册会 panic；用 http::ensure_backend 保证幂等
    // （非 Java 程序直接加载本库时，也会在首次 HTTP 调用前自动注册）。
    crate::http::ensure_backend();

    match unsafe { JavaVM::from_raw(vm) } {
        Ok(jvm) => {
            let _ = callback::set_java_vm(jvm);
            JNI_VERSION_1_8
        }
        Err(_) => 0,
    }
}

#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeBridge_startDownload(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    save_path: JString,
    segment_count: jint,
) -> jlong {
    // 失败统一返回 -1，Java 侧据此视为失败。
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        start_download_impl(&mut env, &url, &save_path, segment_count).unwrap_or(-1)
    }))
    .unwrap_or(-1)
}

fn start_download_impl(
    env: &mut JNIEnv,
    url: &JString,
    save_path: &JString,
    segment_count: jint,
) -> Result<i64, String> {
    let url: String = env
        .get_string(url)
        .map_err(|e| format!("读取 url 参数失败: {e}"))
        .map(String::from)?;
    let save_path: String = env
        .get_string(save_path)
        .map_err(|e| format!("读取 savePath 参数失败: {e}"))
        .map(String::from)?;
    let segments = segment_count.clamp(1, 32) as usize;

    if callback::java_vm().is_none() {
        return Err("JavaVM 未初始化".to_string());
    }
    let id = next_handle();
    let handle = downloader::spawn_download(id, url, save_path, segments)
        .map_err(|e| format!("启动下载失败: {e}"))?;

    let mut registry = handles().lock().map_err(|_| "句柄注册表锁中毒".to_string())?;
    registry.insert(id, Arc::clone(&handle));
    Ok(id)
}

#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeBridge_cancelDownload(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = std::panic::catch_unwind(|| {
        if let Ok(registry) = handles().lock() {
            if let Some(h) = registry.get(&handle) {
                h.cancel.store(true, Ordering::Relaxed);
            }
        }
    });
}

#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_com_forgottenmelody_download_NativeBridge_freeHandle(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = std::panic::catch_unwind(|| {
        if let Ok(mut registry) = handles().lock() {
            registry.remove(&handle);
        }
    });
}
