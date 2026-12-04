/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.IOException;
import java.util.Map;

/**
 * 下载 / 复用 authlib-injector（外置登录所需的 Java agent）。
 *
 * <p>优先官方元数据，失败时用 BMCLAPI 镜像。文件缓存在
 * {@code ~/.forgotten-melody/authlib-injector/}，按版本号命名。
 */
public final class AuthlibInjector {

    private static final String OFFICIAL = "https://authlib-injector.yushi.moe/artifact/latest.json";
    private static final String MIRROR =
            "https://bmclapi2.bangbang93.com/mirrors/authlib-injector/artifact/latest.json";

    private AuthlibInjector() {
    }

    /** 确保本地存在 authlib-injector.jar，返回其路径。 */
    public static File ensure() throws IOException {
        File dir = new File(Paths.root(), "authlib-injector");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建目录：" + dir);
        }
        String meta = null;
        IOException first = null;
        for (String url : new String[]{OFFICIAL, MIRROR}) {
            try {
                meta = HttpUtil.getString(url);
                break;
            } catch (IOException e) {
                first = e;
            }
        }
        if (meta == null) {
            throw new IOException("无法获取 authlib-injector 版本信息"
                    + (first == null ? "" : "：" + first.getMessage()));
        }
        Map<String, Object> root = Json.obj(Json.parse(meta));
        if (root == null) {
            throw new IOException("authlib-injector 元数据格式异常");
        }
        String version = Json.str(root.get("version"), "0");
        String download = Json.str(root.get("download_url"), "");
        if (download.isEmpty()) {
            throw new IOException("authlib-injector 元数据缺少下载地址");
        }
        File jar = new File(dir, "authlib-injector-" + version + ".jar");
        if (jar.isFile() && jar.length() > 4096) {
            return jar;
        }
        // 官方源慢/不可达时换 BMCLAPI 镜像
        String mirror = download.replace("https://authlib-injector.yushi.moe",
                "https://bmclapi2.bangbang93.com/mirrors/authlib-injector");
        IOException error = null;
        for (String url : new String[]{mirror, download}) {
            try {
                HttpUtil.downloadToFile(url, jar, null, null);
                if (jar.length() > 4096) {
                    return jar;
                }
            } catch (IOException e) {
                error = e;
            }
        }
        jar.delete();
        throw new IOException("下载 authlib-injector 失败"
                + (error == null ? "" : "：" + error.getMessage()));
    }
}
