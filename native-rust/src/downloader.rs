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

//! 多线程分段下载的核心编排。
//!
//! 策略（对应白皮书 3.3）：
//! 1. 用一个 `BlockingClient` 复用连接，而不是每个分片各建一个客户端；
//! 2. 先用 `Range: bytes=0-0` 探测总大小（解析 `Content-Range` 头）；
//! 3. 预分配目标文件（`set_len`），各分段线程直接写入不同偏移区间，省去合并步骤；
//! 4. 分段线程只做 I/O 并累加 `AtomicU64` 进度；由协调线程统一按 200ms 节流回调 JVM，
//!    从而保证只有单个线程持有 `JNIEnv`，避免 JNIEnv 跨线程使用。

use crate::callback;
use nyquest::blocking::Request;
use nyquest::{BlockingClient, ClientBuilder};
use std::fs::File;
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{mpsc, Arc};
use std::time::Duration;

/// 每次读写的块大小。
const CHUNK_SIZE: usize = 64 * 1024;
/// 进度回调节流间隔：避免高频回调拖垮 EDT。
const PROGRESS_INTERVAL: Duration = Duration::from_millis(200);

/// 一次下载的句柄：取消标志 + 保存路径。
pub struct DownloadHandle {
    pub id: i64,
    pub cancel: Arc<AtomicBool>,
    pub save_path: PathBuf,
}

/// 启动一次下载，返回注册表持有的句柄。
///
/// 实际下载在独立的协调线程中异步执行，本函数立即返回。
pub fn spawn_download(
    id: i64,
    url: String,
    save_path: String,
    segments: usize,
) -> Result<Arc<DownloadHandle>, Box<dyn std::error::Error + Send + Sync>> {
    let handle = Arc::new(DownloadHandle {
        id,
        cancel: Arc::new(AtomicBool::new(false)),
        save_path: PathBuf::from(save_path),
    });
    let worker = Arc::clone(&handle);
    std::thread::Builder::new()
        .name(format!("mc-download-{id}"))
        .spawn(move || {
            if let Err(e) = run_download(&worker, &url, segments) {
                let _ = callback::attach_thread_env()
                    .and_then(|mut env| callback::notify_error(&mut env, worker.id, &e));
            }
        })?;
    Ok(handle)
}

/// 协调线程主体：探测 → 预分配 → 并发分段 → 节流汇报 → 收尾。
fn run_download(handle: &DownloadHandle, url: &str, segments: usize) -> Result<(), String> {
    // 协调线程通过 callback::attach_thread_env 从全局 OnceLock 获取本线程专属 env。
    let mut env = callback::attach_thread_env().map_err(|e| e.to_string())?;

    // 复用同一个客户端，连接池 / 会话由后端共享。
    // 必须设置请求超时：某些 CDN 会接受连接后不发数据，没有超时就会永久阻塞
    // （Java 侧的看门狗只能止损、无法回收这个线程）。
    crate::http::ensure_backend();
    let client = ClientBuilder::default()
        .request_timeout(Duration::from_secs(45))
        .build_blocking()
        .map_err(|e| e.to_string())?;

    // 1. 探测总大小与 Range 支持。
    let (total, supports_range) = probe(&client, url).map_err(|e| e.to_string())?;

    // 2. 预分配目标文件，各分段直接写入不同区间，无需事后合并。
    {
        let f = File::options()
            .read(true)
            .write(true)
            .create(true)
            .truncate(true)
            .open(&handle.save_path)
            .map_err(|e| format!("创建目标文件失败: {e}"))?;
        f.set_len(total).map_err(|e| format!("预分配文件失败: {e}"))?;
    }

    // 2.5 立即回报一次初始进度，确保小文件即使很快完成 UI 也能看到进度。
    let _ = callback::notify_progress(&mut env, handle.id, 0, total);

    // 3. 计算分段并启动分段线程。
    let seg_count = if supports_range { segments.max(1) } else { 1 };
    let chunk = total.div_ceil(seg_count as u64).max(1);
    let downloaded = Arc::new(AtomicU64::new(0));

    let (tx, rx) = mpsc::channel::<Result<(), String>>();
    let mut spawned = 0usize;
    for i in 0..seg_count {
        let start = i as u64 * chunk;
        if start >= total {
            break;
        }
        let end = if i == seg_count - 1 {
            total.saturating_sub(1)
        } else {
            (start + chunk).saturating_sub(1)
        };
        if end < start {
            break;
        }

        let tx = tx.clone();
        let client = client.clone();
        let url = url.to_string();
        let save_path = handle.save_path.clone();
        let cancel = Arc::clone(&handle.cancel);
        let downloaded = Arc::clone(&downloaded);

        std::thread::Builder::new()
            .name(format!("mc-download-seg-{}-{i}", handle.id))
            .spawn(move || {
                let result = download_segment(
                    &client,
                    &url,
                    &save_path,
                    start,
                    end,
                    supports_range,
                    &downloaded,
                    &cancel,
                );
                let _ = tx.send(result);
            })
            .map_err(|e| format!("创建分段线程失败: {e}"))?;
        spawned += 1;
    }
    drop(tx); // 所有发送端关闭后，recv 才会收到 Disconnected。

    // 4. 等待全部分段结束，期间每 200ms 汇报一次累计进度。
    let mut remaining = spawned;
    let mut first_err: Option<String> = None;
    while remaining > 0 {
        match rx.recv_timeout(PROGRESS_INTERVAL) {
            Ok(result) => {
                remaining -= 1;
                if let Err(e) = result {
                    if first_err.is_none() {
                        first_err = Some(e);
                    }
                }
            }
            Err(mpsc::RecvTimeoutError::Timeout) => {
                let d = downloaded.load(Ordering::Relaxed);
                let _ = callback::notify_progress(&mut env, handle.id, d, total);
            }
            Err(mpsc::RecvTimeoutError::Disconnected) => break,
        }
    }

    // 5. 收尾：取消 / 失败 / 成功。
    if handle.cancel.load(Ordering::Relaxed) {
        let _ = std::fs::remove_file(&handle.save_path);
        let _ = callback::notify_error(&mut env, handle.id, "Cancelled by user");
        return Ok(());
    }
    if let Some(e) = first_err {
        let _ = std::fs::remove_file(&handle.save_path);
        let _ = callback::notify_error(&mut env, handle.id, &e);
        return Ok(());
    }
    // 收尾回报满进度，保证 UI 进度条能到达 100%。
    let _ = callback::notify_progress(&mut env, handle.id, total, total);
    let _ = callback::notify_complete(&mut env, handle.id);
    Ok(())
}

/// 探测远端文件总大小，并判断服务器是否支持 Range 分段。
///
/// 返回 `(total_bytes, supports_range)`。
fn probe(client: &BlockingClient, url: &str) -> Result<(u64, bool), String> {
    let resp = client
        .request(Request::get(url.to_owned())
            .with_header("Range", "bytes=0-0")
            .with_header("Accept-Encoding", "identity")
            .with_header("User-Agent", "Mozilla/5.0 (compatible; ForgottenMelodyLauncher/5.31)"))
        .map_err(|e| e.to_string())?;
    let code = resp.status().code();
    match code {
        206 => {
            // 206 Partial Content：从 Content-Range 解析总大小。
            let headers = resp
                .get_header("Content-Range")
                .map_err(|e| e.to_string())?;
            for h in &headers {
                if let Some(total) = parse_content_range_total(h) {
                    if total > 0 {
                        return Ok((total, true));
                    }
                }
            }
            Err("无法从 Content-Range 头解析文件总大小".to_string())
        }
        200 => {
            // 服务器忽略 Range：退化为单线程整文件下载。
            let len = resp
                .content_length()
                .ok_or_else(|| "服务器未返回 Content-Length".to_string())?;
            if len == 0 {
                return Err("远端文件大小为 0".to_string());
            }
            // 必须把探测响应体读空：否则该连接会残留未读数据，导致后续
            // 分段请求复用连接时协议错乱（表现为 IO Error）。
            let mut stream = resp.into_read();
            std::io::copy(&mut stream, &mut std::io::sink()).map_err(|e| e.to_string())?;
            Ok((len, false))
        }
        // 部分 CDN 对 Range 探测返回 403/416：按「不支持分段」处理，顺序下载
        403 | 405 | 416 => {
            let len = resp.content_length().unwrap_or(0);
            let mut stream = resp.into_read();
            let _ = std::io::copy(&mut stream, &mut std::io::sink());
            if len > 0 {
                Ok((len, false))
            } else {
                Err(format!("探测被拒绝（HTTP {code}）"))
            }
        }
        other => Err(format!("探测失败，HTTP 状态码: {other}")),
    }
}

/// 下载单个分段并写入目标文件的对应偏移区间。
#[allow(clippy::too_many_arguments)]
fn download_segment(
    client: &BlockingClient,
    url: &str,
    save_path: &Path,
    start: u64,
    end: u64,
    send_range: bool,
    downloaded: &AtomicU64,
    cancel: &AtomicBool,
) -> Result<(), String> {
    let mut req = Request::get(url.to_owned())
        .with_header("Accept-Encoding", "identity")
        .with_header("User-Agent", "Mozilla/5.0 (compatible; ForgottenMelodyLauncher/5.31)");
    if send_range {
        req = req.with_header("Range", format!("bytes={start}-{end}"));
    }
    let resp = client.request(req).map_err(|e| e.to_string())?;
    let expected = if send_range { 206 } else { 200 };
    let code = resp.status().code();
    if code != expected {
        return Err(format!("分段 HTTP 状态码异常: {code}（期望 {expected}）"));
    }

    let mut file = File::options()
        .write(true)
        .open(save_path)
        .map_err(|e| e.to_string())?;
    file.seek(SeekFrom::Start(start)).map_err(|e| e.to_string())?;

    let mut stream = resp.into_read();
    let mut buf = vec![0u8; CHUNK_SIZE];
    let mut written: u64 = 0;
    let expected_len = end.saturating_sub(start).saturating_add(1);

    loop {
        if cancel.load(Ordering::Relaxed) {
            return Ok(()); // 取消：提前结束本分段，由协调线程统一清理
        }
        let n = stream.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        file.write_all(&buf[..n]).map_err(|e| e.to_string())?;
        written += n as u64;
        downloaded.fetch_add(n as u64, Ordering::Relaxed);

        // 防御：个别服务器忽略 Range 返回整个文件，避免越界写入。
        if written > expected_len {
            return Err("服务器返回的数据超出请求的分段范围".to_string());
        }
    }
    Ok(())
}

/// 从 `Content-Range` 头解析文件总大小，例如 `bytes 0-0/12345` 或 `bytes */12345`。
fn parse_content_range_total(value: &str) -> Option<u64> {
    let after_slash = value.rsplit('/').next()?.trim();
    if after_slash == "*" {
        return None;
    }
    after_slash.parse::<u64>().ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_content_range_total_works() {
        assert_eq!(parse_content_range_total("bytes 0-0/12345"), Some(12345));
        assert_eq!(parse_content_range_total("bytes 0-99/100"), Some(100));
        assert_eq!(parse_content_range_total("bytes */12345"), Some(12345));
        assert_eq!(parse_content_range_total("bytes */1"), Some(1));
        assert_eq!(parse_content_range_total("bytes */0"), Some(0));
        assert_eq!(parse_content_range_total("bytes */ *"), None);
        assert_eq!(parse_content_range_total("invalid"), None);
        assert_eq!(parse_content_range_total("bytes 0-0/*"), None);
    }

    #[test]
    fn chunk_boundaries_do_not_overflow() {
        // 单字节文件 + 多分段：只应产生一个分段且不越界。
        let total: u64 = 1;
        let seg_count = 4usize;
        let chunk = total.div_ceil(seg_count as u64).max(1);
        assert_eq!(chunk, 1);
        let mut pairs = Vec::new();
        for i in 0..seg_count {
            let start = i as u64 * chunk;
            if start >= total {
                break;
            }
            let end = if i == seg_count - 1 {
                total.saturating_sub(1)
            } else {
                (start + chunk).saturating_sub(1)
            };
            pairs.push((start, end));
        }
        assert_eq!(pairs, vec![(0, 0)]);
    }
}
