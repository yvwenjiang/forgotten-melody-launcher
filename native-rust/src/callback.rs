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

//! JavaVM 全局保存与 JNI 进度 / 完成 / 错误回调。
//!
//! 核心约束：`JNIEnv` 不是线程安全的，绝不能在 Rust 工作线程中复用主线程
//! 传入的 `JNIEnv`。本模块在 `JNI_OnLoad` 中保存全局 `JavaVM`（`JavaVM` 本身
//! 线程安全），协调线程通过 [`attach_thread_env`] 获取本线程专属的 `JNIEnv`，
//! 并在其生命周期内复用。

use jni::objects::JObject;
use jni::sys::jlong;
use jni::{JNIEnv, JavaVM};
use std::sync::OnceLock;

/// NativeBridge 的 JVM 内部名称。Rust 按名称反射调用其静态回调方法，
/// 因此 ProGuard 必须保留该类及这些方法（见 launcher-java/proguard.pro）。
const BRIDGE_CLASS: &str = "com/forgottenmelody/download/NativeBridge";

static JAVA_VM: OnceLock<JavaVM> = OnceLock::new();

/// 在 `JNI_OnLoad` 中保存全局 JavaVM。
pub fn set_java_vm(vm: JavaVM) -> Result<(), JavaVM> {
    JAVA_VM.set(vm)
}

/// 取回全局 JavaVM 的引用。
pub fn java_vm() -> Option<&'static JavaVM> {
    JAVA_VM.get()
}

/// 将当前线程永久 attach 到 JVM，返回本线程专属的 `JNIEnv`。
///
/// 线程退出时由 JVM 自动 detach。协调线程应在启动时调用一次并复用返回值，
/// 避免「每次回调都重新 attach / detach」的高频开销。
pub fn attach_thread_env() -> Result<JNIEnv<'static>, String> {
    let vm = JAVA_VM
        .get()
        .ok_or_else(|| "JavaVM 未初始化（JNI_OnLoad 未调用）".to_string())?;
    vm.attach_current_thread_permanently()
        .map_err(|e| e.to_string())
}

pub fn notify_progress(
    env: &mut JNIEnv,
    handle: i64,
    downloaded: u64,
    total: u64,
) -> Result<(), String> {
    let class = env.find_class(BRIDGE_CLASS).map_err(|e| e.to_string())?;
    env.call_static_method(
        &class,
        "onProgress",
        "(JJJ)V",
        &[
            jni::objects::JValue::Long(handle as jlong),
            jni::objects::JValue::Long(downloaded as jlong),
            jni::objects::JValue::Long(total as jlong),
        ],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn notify_complete(env: &mut JNIEnv, handle: i64) -> Result<(), String> {
    let class = env.find_class(BRIDGE_CLASS).map_err(|e| e.to_string())?;
    env.call_static_method(
        &class,
        "onComplete",
        "(J)V",
        &[jni::objects::JValue::Long(handle as jlong)],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn notify_error(env: &mut JNIEnv, handle: i64, message: &str) -> Result<(), String> {
    let class = env.find_class(BRIDGE_CLASS).map_err(|e| e.to_string())?;
    let msg = env.new_string(message).map_err(|e| e.to_string())?;
    let msg_obj = JObject::from(msg);
    let result = env.call_static_method(
        &class,
        "onError",
        "(JLjava/lang/String;)V",
        &[
            jni::objects::JValue::Long(handle as jlong),
            jni::objects::JValue::Object(&msg_obj),
        ],
    );
    // 显式释放局部引用，避免长期 attached 线程上的局部引用累积。
    let _ = env.delete_local_ref(msg_obj);
    result.map_err(|e| e.to_string())?;
    Ok(())
}
