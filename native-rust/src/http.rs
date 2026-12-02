// 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
//
// 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
// 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

//! 阻塞式 HTTP 客户端：GET 文本/二进制、相对重定向解析、失败重试。
//!
//! 与 Java 侧 `HttpUtil` 对应，供 Rust 核心（版本清单、版本 JSON、资源索引）使用。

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
        let mut current = url.to_string();
        for _ in 0..MAX_REDIRECTS {
            let mut request = Request::get(current.clone()).with_header("User-Agent", USER_AGENT);
            for (name, value) in headers {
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
                        current = resolve_url(&current, &loc);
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
