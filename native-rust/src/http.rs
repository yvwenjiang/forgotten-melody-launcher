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

//! 阻塞式 HTTP 客户端：GET 文本/二进制、相对重定向解析、失败重试。
//!
//! 与 Java 侧 `HttpUtil` 对应，供 Rust 核心（版本清单、版本 JSON、资源索引）使用。
//!
//! # 三条硬规则
//!
//! 1. **只走 HTTPS**。HTTP 明文意味着任何人能在 LAN/公共 Wi-Fi 上改你的版本清单——
//!    那不是"下载慢一点"，是"运行别人给的代码"。仅在回环地址上允许 HTTP，
//!    方便本地调试与自建镜像。
//! 2. **不允许从 HTTPS 降级到 HTTP**。重定向是攻击者最容易利用的一环：一个
//!    302 就能把加密通道换成明文。
//! 3. **跨主机重定向不带凭据**。`x-api-key` / `Authorization` / `Cookie` 这类头
//!    一旦跟着 302 走到别的主机，就等于把密钥交给对方。

use nyquest::blocking::Request;
use nyquest::{BlockingClient, ClientBuilder};
use std::time::Duration;

const USER_AGENT: &str = "Mozilla/5.0 (compatible; ForgottenMelodyLauncher/5.31)";
const MAX_REDIRECTS: usize = 6;
const MAX_BODY: u64 = 64 * 1024 * 1024;

/// 注册 nyquest 后端（幂等）。
///
/// JVM 场景由 `JNI_OnLoad` 调用；但动态库也可能被**非 Java** 程序直接加载
/// （见 `capi`），那时 `JNI_OnLoad` 不会执行，若不在这里兜底，
/// `ClientBuilder::build()` 会 panic（nyquest 的 "No backend registered"）。
pub fn ensure_backend() {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        let _ = std::panic::catch_unwind(|| {
            nyquest_preset::register();
        });
    });
}

/// 复用一个客户端（内部连接池），避免每次请求重新握手。
pub struct Http {
    client: BlockingClient,
}

impl Http {
    pub fn new(timeout_secs: u64) -> Result<Http, String> {
        ensure_backend();
        ClientBuilder::default()
            .request_timeout(Duration::from_secs(timeout_secs))
            .max_response_buffer_size(MAX_BODY)
            .build_blocking()
            .map(|client| Http { client })
            .map_err(|e| format!("初始化 HTTP 客户端失败：{e}"))
    }

    /// GET 并返回响应体；自动跟随相对/绝对重定向。
    pub fn get(&self, url: &str) -> Result<Vec<u8>, String> {
        self.get_with_headers(url, &[])
    }

    /// 带上额外请求头的 GET（CurseForge 要 `x-api-key`）。
    pub fn get_with_headers(&self, url: &str, headers: &[(&str, &str)]) -> Result<Vec<u8>, String> {
        if !scheme_allowed(url) {
            return Err(format!("拒绝非 HTTPS 请求：{url}"));
        }
        let mut current = url.to_string();
        // 跨主机重定向后要摘掉的凭据头
        let mut dropped: Vec<String> = Vec::new();
        for _ in 0..MAX_REDIRECTS {
            let mut request = Request::get(current.clone()).with_header("User-Agent", USER_AGENT);
            for (name, value) in headers {
                if dropped.iter().any(|d| d.eq_ignore_ascii_case(name)) {
                    continue;
                }
                if !value.is_empty() {
                    // nyquest 的 with_header 要 Cow<'static, str>，这里转成 owned。
                    request = request.with_header(name.to_string(), value.to_string());
                }
            }
            let resp = self
                .client
                .request(request)
                .map_err(|e| format!("请求失败：{current}（{e}）"))?;
            let code = resp.status().code();
            if (300..400).contains(&code) {
                let location = resp
                    .get_header("location")
                    .ok()
                    .and_then(|values| values.into_iter().next());
                // 读掉响应体，保持连接可复用。
                let _ = resp.bytes();
                match location {
                    Some(loc) => {
                        let next = resolve_url(&current, &loc);
                        let host_changed = check_redirect(&current, &next)?;
                        if host_changed {
                            // 换了主机就不要再带凭据过去（含后续跳转）
                            for (name, _) in headers {
                                if is_sensitive_header(name)
                                    && !dropped.iter().any(|d| d.eq_ignore_ascii_case(name))
                                {
                                    dropped.push(name.to_string());
                                }
                            }
                        }
                        current = next;
                        continue;
                    }
                    None => return Err(format!("HTTP {code} 未提供 Location：{current}")),
                }
            }
            if code != 200 {
                let body = resp.bytes().unwrap_or_default();
                let text = String::from_utf8_lossy(&body);
                let brief: String = text.chars().take(200).collect();
                return Err(format!("HTTP {code}：{current}（{}）", brief.trim()));
            }
            return resp
                .bytes()
                .map_err(|e| format!("读取响应失败：{current}（{e}）"));
        }
        Err(format!("重定向次数过多：{url}"))
    }

    /// GET 文本（按 UTF-8 解码，替换非法字节）。
    pub fn get_text(&self, url: &str) -> Result<String, String> {
        self.get(url).map(|b| String::from_utf8_lossy(&b).to_string())
    }

    /// 带请求头的 GET 文本（供内容服务给 CurseForge 传 API Key）。
    pub fn get_text_with_headers(&self, url: &str, headers: &[(&str, &str)]) -> Result<String, String> {
        self.get_with_headers(url, headers)
            .map(|b| String::from_utf8_lossy(&b).to_string())
    }

    /// 带重试的 GET：网络抖动时最多尝试 `attempts` 次。
    pub fn get_text_retry(&self, url: &str, attempts: usize) -> Result<String, String> {
        let mut last = String::new();
        for i in 0..attempts.max(1) {
            match self.get_text(url) {
                Ok(text) => return Ok(text),
                Err(e) => {
                    last = e;
                    if i + 1 < attempts {
                        std::thread::sleep(Duration::from_millis(300 * (i as u64 + 1)));
                    }
                }
            }
        }
        Err(last)
    }

    /// 供下载线程克隆（nyquest 客户端内部是 Arc，克隆开销极低）。
    pub fn clone_client(&self) -> BlockingClient {
        self.client.clone()
    }
}

/// 解析重定向地址：支持绝对 URL、以 `/` 开头的绝对路径和相对路径。
pub fn resolve_url(base: &str, location: &str) -> String {
    if location.starts_with("http://") || location.starts_with("https://") {
        return location.to_string();
    }
    let (scheme, rest) = match base.find("://") {
        Some(i) => (&base[..i], &base[i + 3..]),
        None => return location.to_string(),
    };
    let host_end = rest.find('/').unwrap_or(rest.len());
    let host = &rest[..host_end];
    if location.starts_with('/') {
        return format!("{scheme}://{host}{location}");
    }
    let path = &rest[host_end..];
    match path.rfind('/') {
        Some(i) => format!("{scheme}://{host}{}/{}", &path[..i], location),
        None => format!("{scheme}://{host}/{location}"),
    }
}

/// 该 URL 是否允许请求：HTTPS 一律允许；HTTP 仅允许回环地址。
pub fn scheme_allowed(url: &str) -> bool {
    let lower = url.trim().to_ascii_lowercase();
    if lower.starts_with("https://") {
        return true;
    }
    if !lower.starts_with("http://") {
        return false;
    }
    match host_of(url) {
        // 本地调试 / 自建镜像常见形式
        Some(host) => {
            let host = host.split(':').next().unwrap_or(host).to_ascii_lowercase();
            host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1"
        }
        None => false,
    }
}

/// 这些都是"跟到别的主机就等于泄露"的请求头。
pub fn is_sensitive_header(name: &str) -> bool {
    matches!(
        name.trim().to_ascii_lowercase().as_str(),
        "authorization" | "cookie" | "proxy-authorization" | "x-api-key" | "x-auth-token"
    )
}

/// 判断一次重定向是否可接受。
///
/// 返回 `Ok(host_changed)`；不可接受时返回 `Err(原因)`。
pub fn check_redirect(from: &str, to: &str) -> Result<bool, String> {
    let from_https = from.trim().to_ascii_lowercase().starts_with("https://");
    let to_https = to.trim().to_ascii_lowercase().starts_with("https://");
    // 先报"降级"这个更具体的原因：它同时说明了两边是什么协议
    if from_https && !to_https {
        return Err(format!("拒绝从 HTTPS 降级到 HTTP：{from} → {to}"));
    }
    if !scheme_allowed(to) {
        return Err(format!("拒绝重定向到非 HTTPS 地址：{to}"));
    }
    Ok(host_of(from) != host_of(to))
}

/// 从 URL 中取出 `host`（用于日志与源重写判断）。
pub fn host_of(url: &str) -> Option<&str> {
    let scheme = url.find("://")?;
    let rest = &url[scheme + 3..];
    let end = rest.find('/').unwrap_or(rest.len());
    Some(&rest[..end])
}

/// URL 编码（仅编码路径段中的非安全字符），用于 Fabric Meta 查询。
pub fn url_encode(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for b in text.bytes() {
        let c = b as char;
        if c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.' | '~') {
            out.push(c);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn https_only_policy() {
        assert!(scheme_allowed("https://api.modrinth.com/v2/search"));
        assert!(!scheme_allowed("http://api.modrinth.com/v2/search"));
        // 回环地址留给本地调试与自建镜像
        assert!(scheme_allowed("http://127.0.0.1:8080/x"));
        assert!(scheme_allowed("http://localhost/x"));
        assert!(!scheme_allowed("ftp://example.com/x"));
        assert!(!scheme_allowed(""));
    }

    #[test]
    fn downgrade_redirect_is_refused() {
        assert!(check_redirect("https://a.com/x", "https://b.com/y").is_ok());
        let err = check_redirect("https://a.com/x", "http://a.com/y").unwrap_err();
        assert!(err.contains("降级"), "{err}");
        assert!(check_redirect("https://a.com/x", "http://b.com/y").is_err());
    }

    #[test]
    fn cross_host_redirect_is_flagged() {
        assert_eq!(check_redirect("https://a.com/x", "https://a.com/y").unwrap(), false);
        assert_eq!(check_redirect("https://a.com/x", "https://cdn.a.com/y").unwrap(), true);
    }

    #[test]
    fn sensitive_headers_are_recognized() {
        assert!(is_sensitive_header("x-api-key"));
        assert!(is_sensitive_header("Authorization"));
        assert!(is_sensitive_header(" Cookie "));
        assert!(!is_sensitive_header("accept"));
        assert!(!is_sensitive_header("user-agent"));
    }

    #[test]
    fn resolve_relative_redirect() {
        assert_eq!(
            resolve_url("https://bmclapi2.bangbang93.com/version/1.8.9/json", "/v1/packages/x"),
            "https://bmclapi2.bangbang93.com/v1/packages/x"
        );
        assert_eq!(
            resolve_url("https://a.com/dir/file", "other.json"),
            "https://a.com/dir/other.json"
        );
        assert_eq!(resolve_url("https://a.com/dir/file", "https://b.com/x"), "https://b.com/x");
    }

    #[test]
    fn encode_versions() {
        assert_eq!(url_encode("1.20.1"), "1.20.1");
        assert_eq!(url_encode("1.20.1+pre"), "1.20.1%2Bpre");
    }
}
