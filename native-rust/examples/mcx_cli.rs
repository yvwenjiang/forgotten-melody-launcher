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

//! 独立命令行工具：不依赖 Java，直接用下载核心。
//!
//! 构建：cargo build --release --example mcx_cli
//!
//! 用法：
//!   mcx_cli scan <游戏目录>
//!   mcx_cli manifest [--snapshots]
//!   mcx_cli install <游戏目录> <版本> [并发数]

use mc_download::capi::*;
use std::ffi::{c_void, CStr};

extern "C" fn on_progress(
    done: u64,
    total: u64,
    files_done: u64,
    files_total: u64,
    current: *const std::os::raw::c_char,
    _user: *mut c_void,
) -> i32 {
    let name = unsafe { CStr::from_ptr(current) }
        .to_string_lossy()
        .to_string();
    let percent = if total > 0 { done * 100 / total } else { 0 };
    print!(
        "\r{:>3}%  {:.1}/{:.1} MB  {}/{}  {}          ",
        percent,
        done as f64 / 1048576.0,
        total as f64 / 1048576.0,
        files_done,
        files_total,
        name
    );
    use std::io::Write;
    let _ = std::io::stdout().flush();
    1
}

extern "C" fn on_log(message: *const std::os::raw::c_char, _user: *mut c_void) {
    let text = unsafe { CStr::from_ptr(message) }.to_string_lossy().to_string();
    println!("\n[log] {text}");
}

fn take(ptr: *mut std::os::raw::c_char) {
    if ptr.is_null() {
        println!("(null)");
        return;
    }
    unsafe {
        println!("{}", CStr::from_ptr(ptr).to_string_lossy());
        mcx_free(ptr);
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 2 {
        eprintln!("用法：mcx_cli scan|manifest|install ...");
        std::process::exit(2);
    }
    match args[1].as_str() {
        "version" => take(mcx_version()),
        "scan" => {
            if args.len() < 3 {
                eprintln!("用法：mcx_cli scan <游戏目录>");
                std::process::exit(2);
            }
            let dir = std::ffi::CString::new(args[2].clone()).unwrap();
            take(unsafe { mcx_scan_versions(dir.as_ptr()) });
        }
        "manifest" => {
            let snapshots = args.iter().any(|a| a == "--snapshots");
            take(unsafe { mcx_manifest(std::ptr::null(), snapshots as i32) });
        }
        "install" => {
            if args.len() < 4 {
                eprintln!("用法：mcx_cli install <游戏目录> <版本> [并发数]");
                std::process::exit(2);
            }
            let concurrency = args.get(4).and_then(|v| v.parse::<i64>().ok()).unwrap_or(8);
            let config = format!(
                "{{\"gameDir\":{},\"versionId\":{},\"concurrency\":{},\"verifySha1\":true}}",
                json_string(&args[2]),
                json_string(&args[3]),
                concurrency
            );
            let cfg = std::ffi::CString::new(config).unwrap();
            let result = unsafe {
                mcx_install(cfg.as_ptr(), Some(on_progress), Some(on_log), std::ptr::null_mut())
            };
            println!();
            take(result);
        }
        other => {
            eprintln!("未知命令：{other}");
            std::process::exit(2);
        }
    }
}

fn json_string(value: &str) -> String {
    let mut out = String::from("\"");
    for ch in value.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}
