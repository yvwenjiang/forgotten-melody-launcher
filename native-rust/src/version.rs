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

//! 版本元数据：下载源重写、版本 JSON 解析、`inheritsFrom` 链合并、规则判定、Maven 路径。
//!
//! 对应并取代 Java 侧 `DownloadSource` / `VersionManifest` / `VersionInfo` 的职责。

use crate::json::Value;

/// 下载源配置（由 Java 侧序列化为 JSON 传入）。
#[derive(Clone, Debug)]
pub struct SourceConfig {
    pub id: String,
    pub piston_meta: String,
    pub piston_data: String,
    pub launcher_meta: String,
    pub launcher: String,
    pub libraries: String,
    pub resources: String,
    pub forge_host: String,
    pub forge_maven: String,
    pub version_json_template: Option<String>,
    pub fabric_meta: String,
    pub neoforge_maven: String,
}

impl SourceConfig {
    pub fn from_json(v: &Value) -> SourceConfig {
        let s = |key: &str, default: &str| v.str_or(key, default);
        let template = v
            .get("versionJsonTemplate")
            .and_then(|x| x.as_str())
            .filter(|t| !t.is_empty())
            .map(|t| t.to_string());
        SourceConfig {
            id: s("id", "official"),
            piston_meta: s("pistonMeta", "https://piston-meta.mojang.com"),
            piston_data: s("pistonData", "https://piston-data.mojang.com"),
            launcher_meta: s("launcherMeta", "https://launchermeta.mojang.com"),
            launcher: s("launcher", "https://launcher.mojang.com"),
            libraries: s("libraries", "https://libraries.minecraft.net/"),
            resources: s("resources", "https://resources.download.minecraft.net/"),
            forge_host: s("forgeHost", "https://files.minecraftforge.net"),
            forge_maven: s("forgeMaven", "https://maven.minecraftforge.net"),
            version_json_template: template,
            fabric_meta: s("fabricMeta", "https://meta.fabricmc.net"),
            neoforge_maven: s("neoforgeMaven", "https://maven.neoforged.net/releases"),
        }
    }

    pub fn official() -> SourceConfig {
        SourceConfig::from_json(&Value::obj())
    }

    pub fn manifest_url(&self) -> String {
        format!("{}/mc/game/version_manifest_v2.json", self.piston_meta)
    }

    pub fn version_json_url(&self, id: &str) -> Option<String> {
        self.version_json_template
            .as_ref()
            .map(|t| t.replace("{id}", id))
    }

    /// 官方绝对地址 → 当前源地址（未识别的地址原样返回）。
    pub fn rewrite(&self, url: &str) -> String {
        if url.is_empty() {
            return url.to_string();
        }
        let table: [(&str, &str); 8] = [
            ("libraries.minecraft.net", &self.libraries),
            ("resources.download.minecraft.net", &self.resources),
            ("piston-data.mojang.com", &self.piston_data),
            ("piston-meta.mojang.com", &self.piston_meta),
            ("launcher.mojang.com", &self.launcher),
            ("launchermeta.mojang.com", &self.launcher_meta),
            ("files.minecraftforge.net", &self.forge_host),
            ("maven.minecraftforge.net", &self.forge_maven),
        ];
        for (host, base) in table {
            if let Some(mapped) = map_host(url, host, base) {
                return mapped;
            }
        }
        url.to_string()
    }
}

fn map_host(url: &str, host: &str, target_base: &str) -> Option<String> {
    let scheme = url.find("://")?;
    let rest = &url[scheme + 3..];
    let host_end = rest.find('/').unwrap_or(rest.len());
    let actual = &rest[..host_end];
    if !actual.eq_ignore_ascii_case(host) {
        return None;
    }
    let path = &rest[host_end..];
    Some(format!("{target_base}{path}"))
}

/// 运行平台。
#[derive(Clone, Debug)]
pub struct Platform {
    pub os: String,
    /// 目标架构：`x86_64` / `x86` / `arm64`，用于替换老版本 natives 里的 `${arch}`。
    pub arch: String,
}

impl Platform {
    pub fn current() -> Platform {
        let os = std::env::consts::OS;
        let name = if os.contains("windows") {
            "windows"
        } else if os.contains("macos") {
            "osx"
        } else {
            "linux"
        };
        Platform {
            os: name.to_string(),
            arch: std::env::consts::ARCH.to_string(),
        }
    }
}

/// 规则里的 arch 取值：x86 / x86_64 / arm64。
pub fn arch_name() -> String {
    let arch = std::env::consts::ARCH;
    if arch.contains("aarch64") || arch.contains("arm64") {
        return "arm64".to_string();
    }
    if arch == "x86" || arch.starts_with("i6") {
        return "x86".to_string();
    }
    if arch.starts_with("arm") {
        return "arm32".to_string();
    }
    "x86_64".to_string()
}

/// 单个可下载文件。
#[derive(Clone, Debug)]
pub struct Download {
    pub path: String,
    pub url: String,
    pub sha1: String,
    pub sha256: String,
    pub size: i64,
}

/// 运行库。
#[derive(Clone, Debug, Default)]
pub struct Library {
    pub name: String,
    pub url_base: Option<String>,
    pub artifact: Option<Download>,
    pub classifiers: Vec<(String, Download)>,
    pub natives: Vec<(String, String)>,
    pub rules: Vec<Value>,
}

/// 替换老版本 natives 里的 `${arch}`（1.7.10 的 twitch-platform 等）。
pub fn resolve_arch(classifier: &str, platform: &Platform) -> String {
    let is64 = platform.arch.contains("64");
    classifier
        .replace("${arch}", if is64 { "64" } else { "32" })
        .replace("${arch32}", "32")
}

impl Library {
    /// 旧式 natives 分类器（`natives.windows = "natives-windows"`）。
    pub fn native_classifier(&self, platform: &Platform) -> Option<String> {
        self.natives
            .iter()
            .find(|(k, _)| *k == platform.os)
            .map(|(_, v)| resolve_arch(v, platform))
    }

    /// 新版 natives：name 第 4 段为 `natives-*`。
    pub fn name_classifier(&self) -> Option<String> {
        let parts: Vec<&str> = self.name.split(':').collect();
        if parts.len() >= 4 {
            Some(parts[3].to_string())
        } else {
            None
        }
    }

    pub fn maven_path(&self, classifier: Option<&str>) -> Option<String> {
        let parts: Vec<&str> = self.name.split(':').collect();
        if parts.len() < 3 {
            return None;
        }
        let group = parts[0].replace('.', "/");
        let artifact = parts[1];
        let version = parts[2];
        let mut path = format!("{group}/{artifact}/{version}/{artifact}-{version}");
        if let Some(c) = classifier {
            path.push('-');
            path.push_str(c);
        }
        path.push_str(".jar");
        Some(path)
    }

    pub fn maven_url(&self, classifier: Option<&str>, source: &SourceConfig) -> Option<String> {
        let base = match &self.url_base {
            Some(b) => b.clone(),
            None => "https://libraries.minecraft.net/".to_string(),
        };
        let base = if base.ends_with('/') {
            base
        } else {
            format!("{base}/")
        };
        let path = self.maven_path(classifier)?;
        Some(source.rewrite(&format!("{base}{path}")))
    }

    /// 与官方启动器一致：最后一条匹配规则决定 allow/disallow。
    pub fn applies(&self, os: &str) -> bool {
        self.applies_with_arch(os, &arch_name())
    }

    /// 同上，但显式指定架构（便于测试）。
    pub fn applies_with_arch(&self, os: &str, arch: &str) -> bool {
        if self.rules.is_empty() {
            return true;
        }
        let mut allowed = false;
        for rule in &self.rules {
            let action = rule.str_or("action", "allow");
            let os_obj = rule.get("os");
            let os_name = os_obj.and_then(|o| o.get("name")).and_then(|n| n.as_str());
            let os_arch = os_obj.and_then(|o| o.get("arch")).and_then(|n| n.as_str());
            let matches = match os_name {
                None => true,
                Some(name) => name == os,
            } && match os_arch {
                None => true,
                Some(a) => a == arch,
            };
            // 只处理 os 规则；features 规则在库判定中视为启用。
            if matches {
                allowed = action == "allow";
            }
        }
        allowed
    }
}

impl Library {
    /// group:artifact[:classifier]，跨版本去重用的键（忽略版本号）。
    pub fn dedupe_key(&self) -> String {
        let parts: Vec<&str> = self.name.split(':').collect();
        if parts.len() < 2 {
            return self.name.clone();
        }
        let mut key = format!("{}:{}", parts[0], parts[1]);
        if parts.len() >= 4 {
            key.push(':');
            key.push_str(parts[3]);
        }
        if !self.natives.is_empty() {
            key.push_str("|native");
        }
        key
    }

    pub fn artifact_version(&self) -> String {
        let parts: Vec<&str> = self.name.split(':').collect();
        if parts.len() >= 3 {
            parts[2].to_string()
        } else {
            String::new()
        }
    }
}

/// 数字段版本比较。
pub fn compare_version(a: &str, b: &str) -> i32 {
    let pa: Vec<&str> = a.split(|c| c == '.' || c == '-' || c == '_' || c == '+').collect();
    let pb: Vec<&str> = b.split(|c| c == '.' || c == '-' || c == '_' || c == '+').collect();
    let n = pa.len().max(pb.len());
    for i in 0..n {
        let av = pa.get(i).map(|s| parse_num(s)).unwrap_or(0);
        let bv = pb.get(i).map(|s| parse_num(s)).unwrap_or(0);
        if av != bv {
            return if av < bv { -1 } else { 1 };
        }
    }
    0
}

fn parse_num(s: &str) -> u64 {
    let digits: String = s.chars().take_while(|c| c.is_ascii_digit()).collect();
    digits.parse::<u64>().unwrap_or(0)
}

/// 同一 group:artifact 只保留版本最高者（Fabric 会拒绝重复的 ASM/Mixin）。
pub fn dedupe_libraries(list: &mut Vec<Library>) {
    let mut out: Vec<Library> = Vec::with_capacity(list.len());
    for lib in list.drain(..) {
        match out.iter().position(|x| x.dedupe_key() == lib.dedupe_key()) {
            Some(idx) => {
                if compare_version(&lib.artifact_version(), &out[idx].artifact_version()) > 0 {
                    out[idx] = lib;
                }
            }
            None => out.push(lib),
        }
    }
    *list = out;
}

/// 版本 JSON。
#[derive(Clone, Debug, Default)]
pub struct Version {
    pub id: String,
    pub version_type: String,
    pub main_class: Option<String>,
    pub minecraft_arguments: Option<String>,
    pub jvm_arguments: Option<Vec<Value>>,
    pub game_arguments: Option<Vec<Value>>,
    pub asset_index: Option<Download>,
    pub asset_index_id: Option<String>,
    pub client: Option<Download>,
    /// 该版本 JSON 自身是否声明了 downloads.client（继承来的不算）。
    pub own_client: bool,
    pub jar_name: Option<String>,
    pub inherits_from: Option<String>,
    pub libraries: Vec<Library>,
    pub logging_client: Option<Download>,
}

impl Version {
    pub fn parse(text: &str) -> Result<Version, String> {
        let v = Value::parse(text)?;
        Version::from_json(&v)
    }

    pub fn from_json(v: &Value) -> Result<Version, String> {
        let id = match v.get("id").and_then(|x| x.as_str()) {
            Some(id) if !id.is_empty() => id.to_string(),
            _ => return Err("版本 JSON 缺少 id".to_string()),
        };
        let mut libraries = Vec::new();
        if let Some(arr) = v.get("libraries").and_then(|x| x.as_arr()) {
            for item in arr {
                if let Some(lib) = parse_library(item) {
                    libraries.push(lib);
                }
            }
        }
        let downloads = v.get("downloads");
        let client = downloads.and_then(|d| d.get("client")).and_then(parse_download);
        // 1.6–1.12 把资源索引放在顶层 assetIndex；1.13+ 在 downloads.assetIndex。
        let asset_index = downloads
            .and_then(|d| d.get("assetIndex"))
            .and_then(parse_download)
            .or_else(|| v.get("assetIndex").and_then(parse_download));
        let asset_index_id = v
            .get("assetIndex")
            .and_then(|a| a.get("id"))
            .and_then(|x| x.as_str())
            .map(|s| s.to_string())
            .or_else(|| asset_index.as_ref().map(|d| {
                d.path
                    .rsplit('/')
                    .next()
                    .unwrap_or("")
                    .trim_end_matches(".json")
                    .to_string()
            }));

        // Forge 用 jar 字段命名客户端 jar；否则以版本 ID 命名（与官方一致）。
        let jar_name = v.str_or("jar", &format!("{}.jar", id));
        Ok(Version {
            id,
            version_type: v.str_or("type", "release"),
            main_class: v.get("mainClass").and_then(|x| x.as_str()).map(|s| s.to_string()),
            minecraft_arguments: v
                .get("minecraftArguments")
                .and_then(|x| x.as_str())
                .map(|s| s.to_string()),
            jvm_arguments: v.get("arguments").and_then(|a| a.get("jvm")).and_then(|x| x.as_arr()).cloned(),
            game_arguments: v
                .get("arguments")
                .and_then(|a| a.get("game"))
                .and_then(|x| x.as_arr())
                .cloned(),
            asset_index,
            asset_index_id,
            own_client: client.is_some(),
            client,
            jar_name: Some(jar_name),
            inherits_from: v
                .get("inheritsFrom")
                .and_then(|x| x.as_str())
                .filter(|s| !s.is_empty())
                .map(|s| s.to_string()),
            libraries,
            logging_client: v
                .get("logging")
                .and_then(|l| l.get("client"))
                .and_then(|c| c.get("file"))
                .and_then(parse_download),
        })
    }

    /// 子版本合并父版本（对应 Java `VersionInfo.merge`，含 Fabric/Forge 参数补齐修复）。
    pub fn merge(&mut self, parent: &Version) {
        if self.main_class.is_none() {
            self.main_class = parent.main_class.clone();
        }
        if self.minecraft_arguments.is_none()
            && self.jvm_arguments.is_none()
            && self.game_arguments.is_none()
        {
            self.minecraft_arguments = parent.minecraft_arguments.clone();
            self.jvm_arguments = parent.jvm_arguments.clone();
            self.game_arguments = parent.game_arguments.clone();
        } else if self.jvm_arguments.is_some() || self.game_arguments.is_some() {
            let parent_legacy = parent.minecraft_arguments.clone();
            let mut parent_game = parent.game_arguments.clone();
            if parent_game.is_none() {
                if let Some(legacy) = &parent_legacy {
                    let own = split_arguments(legacy);
                    parent_game = Some(own.clone());
                    if self.minecraft_arguments.is_some() {
                        self.minecraft_arguments = None;
                        self.game_arguments = Some(merge_arguments(
                            self.game_arguments.as_deref().unwrap_or(&[]),
                            &own,
                            false,
                        ));
                    }
                }
            }
            self.jvm_arguments = Some(merge_arguments(
                self.jvm_arguments.as_deref().unwrap_or(&[]),
                parent.jvm_arguments.as_deref().unwrap_or(&[]),
                true,
            ));
            self.game_arguments = Some(merge_arguments(
                self.game_arguments.as_deref().unwrap_or(&[]),
                parent_game.as_deref().unwrap_or(&[]),
                false,
            ));
            if self.minecraft_arguments.is_some() {
                self.minecraft_arguments = parent_legacy;
            }
        }
        if self.asset_index.is_none() {
            self.asset_index = parent.asset_index.clone();
            self.asset_index_id = parent.asset_index_id.clone();
        }
        if self.client.is_none() {
            self.client = parent.client.clone();
            self.jar_name = Some(format!("{}.jar", self.id));
        }
        if self.jar_name.is_none() {
            self.jar_name = parent.jar_name.clone();
        }
        if self.version_type.is_empty() {
            self.version_type = parent.version_type.clone();
        }

        // 库：子在前（launchwrapper 必须最先），父在后；同一 group:artifact
        // 只保留版本最高的一个（重复 ASM 会让 Fabric 拒绝启动）。
        let mut merged = self.libraries.clone();
        for parent_lib in &parent.libraries {
            match merged.iter().position(|x| x.dedupe_key() == parent_lib.dedupe_key()) {
                None => merged.push(parent_lib.clone()),
                Some(i) => {
                    if compare_version(&parent_lib.artifact_version(),
                        &merged[i].artifact_version()) > 0 {
                        merged[i] = parent_lib.clone();
                    }
                }
            }
        }
        dedupe_libraries(&mut merged);
        self.libraries = merged;
    }
}

fn parse_download(v: &Value) -> Option<Download> {
    let url = v.get("url").and_then(|x| x.as_str())?;
    Some(Download {
        path: v.str_or("path", ""),
        url: url.to_string(),
        sha1: v.str_or("sha1", ""),
        sha256: v.str_or("sha256", ""),
        size: v.i64_or("size", 0),
    })
}

fn parse_library(v: &Value) -> Option<Library> {
    let name = v.get("name").and_then(|x| x.as_str())?.to_string();
    let mut lib = Library {
        name,
        url_base: v.get("url").and_then(|x| x.as_str()).map(|s| s.to_string()),
        artifact: v
            .get("downloads")
            .and_then(|d| d.get("artifact"))
            .and_then(parse_download),
        ..Library::default()
    };
    if let Some(classifiers) = v
        .get("downloads")
        .and_then(|d| d.get("classifiers"))
        .and_then(|c| c.as_obj())
    {
        for (key, item) in classifiers {
            if let Some(d) = parse_download(item) {
                lib.classifiers.push((key.clone(), d));
            }
        }
    }
    if let Some(natives) = v.get("natives").and_then(|n| n.as_obj()) {
        for (os, item) in natives {
            if let Some(value) = item.as_str() {
                lib.natives.push((os.clone(), value.to_string()));
            }
        }
    }
    if let Some(rules) = v.get("rules").and_then(|r| r.as_arr()) {
        lib.rules = rules.clone();
    }
    Some(lib)
}

/// 合并参数：子在前、父补齐；jvm 参数中重复的 `-cp` / `-Djava.library.path` 跳过。
pub fn merge_arguments(child: &[Value], parent: &[Value], jvm: bool) -> Vec<Value> {
    let mut out: Vec<Value> = child.to_vec();
    let has_classpath = child.iter().any(|v| match v.as_str() {
        Some(s) => s == "-cp" || s == "${classpath}",
        None => false,
    });
    let has_library_path = child.iter().any(|v| match v.as_str() {
        Some(s) => s.starts_with("-Djava.library.path"),
        None => false,
    });
    for item in parent {
        if jvm {
            if let Some(a) = item.as_str() {
                if (a == "-cp" || a == "${classpath}") && has_classpath {
                    continue;
                }
                if a.starts_with("-Djava.library.path") && has_library_path {
                    continue;
                }
            }
        }
        out.push(item.clone());
    }
    out
}

/// 旧式 `minecraftArguments` 按空白拆分（支持双引号包裹）。
pub fn split_arguments(args: &str) -> Vec<Value> {
    let mut out = Vec::new();
    let mut cur = String::new();
    let mut quoted = false;
    for c in args.chars() {
        match c {
            '"' => quoted = !quoted,
            ' ' if !quoted => {
                if !cur.is_empty() {
                    out.push(Value::Str(std::mem::take(&mut cur)));
                }
            }
            c => cur.push(c),
        }
    }
    if !cur.is_empty() {
        out.push(Value::Str(cur));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rewrite_by_host() {
        let src = SourceConfig::from_json(&Value::parse(
            r#"{"libraries":"https://bmclapi2.bangbang93.com/maven","resources":"https://bmclapi2.bangbang93.com/assets","pistonMeta":"https://bmclapi2.bangbang93.com"}"#,
        ).expect("cfg"));
        assert_eq!(
            src.rewrite("https://libraries.minecraft.net/com/x/a.jar"),
            "https://bmclapi2.bangbang93.com/maven/com/x/a.jar"
        );
        assert_eq!(
            src.rewrite("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"),
            "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json"
        );
        assert_eq!(src.rewrite("https://example.com/a"), "https://example.com/a");
    }

    #[test]
    fn merge_child_args_keeps_classpath() {
        let child = vec![Value::Str("-cp".into()), Value::Str("${classpath}".into())];
        let parent = vec![
            Value::Str("-cp".into()),
            Value::Str("${classpath}".into()),
            Value::Str("-Djava.library.path=${natives_directory}".into()),
            Value::Str("-Dfoo=bar".into()),
        ];
        let merged = merge_arguments(&child, &parent, true);
        let texts: Vec<&str> = merged.iter().filter_map(|v| v.as_str()).collect();
        assert_eq!(
            texts,
            vec!["-cp", "${classpath}", "-Djava.library.path=${natives_directory}", "-Dfoo=bar"]
        );
    }

    #[test]
    fn parse_and_merge_libraries() {
        let parent = Version::parse(
            r#"{"id":"1.20.1","type":"release","mainClass":"net.minecraft.client.main.Main",
                "arguments":{"jvm":["-cp","${classpath}"],"game":["--username","${auth_player_name}"]},
                "assetIndex":{"id":"5","url":"https://piston-meta.mojang.com/v1/x.json","size":10,"sha1":"aa"},
                "downloads":{"client":{"url":"https://piston-data.mojang.com/client.jar","size":5,"sha1":"bb"}},
                "libraries":[{"name":"com.x:a:1.0"},{"name":"com.y:n:2.0","natives":{"windows":"natives-windows"}}]}"#,
        )
        .expect("parent");
        let mut child = Version::parse(
            r#"{"id":"fabric-loader-0.15-1.20.1","inheritsFrom":"1.20.1","mainClass":"net.fabricmc.Knot",
                "arguments":{"jvm":["-DFabricMcEmu=net.minecraft.client.main.Main"]},
                "libraries":[{"name":"net.fabricmc:fabric-loader:0.15"}]}"#,
        )
        .expect("child");
        child.merge(&parent);
        assert_eq!(child.main_class.as_deref(), Some("net.fabricmc.Knot"));
        assert_eq!(child.libraries.len(), 3);
        assert_eq!(child.asset_index_id.as_deref(), Some("5"));
        let jvm: Vec<&str> = child
            .jvm_arguments
            .as_deref()
            .unwrap_or(&[])
            .iter()
            .filter_map(|v| v.as_str())
            .collect();
        assert_eq!(jvm, vec!["-DFabricMcEmu=net.minecraft.client.main.Main", "-cp", "${classpath}"]);
        let game: Vec<&str> = child
            .game_arguments
            .as_deref()
            .unwrap_or(&[])
            .iter()
            .filter_map(|v| v.as_str())
            .collect();
        assert_eq!(game, vec!["--username", "${auth_player_name}"]);
    }

    #[test]
    fn old_natives_arch_placeholder() {
        let platform = Platform {
            os: "windows".into(),
            arch: "x86_64".into(),
        };
        assert_eq!(
            resolve_arch("natives-windows-${arch}", &platform),
            "natives-windows-64"
        );
        let platform32 = Platform {
            os: "windows".into(),
            arch: "x86".into(),
        };
        assert_eq!(
            resolve_arch("natives-windows-${arch}", &platform32),
            "natives-windows-32"
        );
        assert_eq!(resolve_arch("natives-linux", &platform), "natives-linux");
    }

    #[test]
    fn duplicate_asm_keeps_highest_version() {
        let mut list = vec![
            Library { name: "org.ow2.asm:asm:9.6".into(), ..Library::default() },
            Library { name: "org.ow2.asm:asm:9.10.1".into(), ..Library::default() },
            Library { name: "org.ow2.asm:asm-analysis:9.6".into(), ..Library::default() },
        ];
        dedupe_libraries(&mut list);
        assert_eq!(list.len(), 2);
        assert_eq!(list[0].name, "org.ow2.asm:asm:9.10.1");
        assert_eq!(list[1].name, "org.ow2.asm:asm-analysis:9.6");
        assert!(compare_version("9.10.1", "9.6") > 0);
        assert!(compare_version("1.20.1", "1.20") > 0);
        assert_eq!(compare_version("9.6", "9.6"), 0);
    }

    #[test]
    fn arch_rules_are_honoured() {
        let lib = Library {
            name: "org.lwjgl:lwjgl:3.4.1".into(),
            rules: vec![Value::parse(r#"{"action":"allow","os":{"arch":"x86"}}"#).expect("rule")],
            ..Library::default()
        };
        assert!(lib.applies_with_arch("linux", "x86"));
        assert!(!lib.applies_with_arch("linux", "x86_64"));
        assert!(!lib.applies_with_arch("linux", "arm64"));
    }

    #[test]
    fn rules_last_match_wins() {
        let lib = Library {
            name: "a:b:1".into(),
            rules: vec![
                Value::parse(r#"{"action":"allow"}"#).expect("r"),
                Value::parse(r#"{"action":"disallow","os":{"name":"osx"}}"#).expect("r"),
            ],
            ..Library::default()
        };
        assert!(lib.applies("windows"));
        assert!(!lib.applies("osx"));
    }
}
