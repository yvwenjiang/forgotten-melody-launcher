package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CurseForge 整合包支持（可选，需要用户自备 API Key）。
 *
 * <p>CurseForge 的 {@code manifest.json} 只给出 {@code projectID}/{@code fileID}，
 * 真实下载地址必须通过其官方 API 换取；API 需要免费申请的个人 Key
 * （{@code https://console.curseforge.com/} → API Keys）。没有 Key 时启动器不会
 * 尝试“猜”下载地址，而是明确提示，避免装出一堆损坏文件。
 *
 * <p>只使用两个端点：文件详情 {@code /v1/mods/{modId}/files/{fileId}}（拿 downloadUrl）
 * 和 Key 校验 {@code /v1/games/432}（Minecraft）。Key 以 {@code x-api-key} 头发送。
 */
public final class CurseForge {

    public static final String API = "https://api.curseforge.com/v1";
    /** CurseForge 的 Minecraft 游戏 ID。 */
    public static final int MINECRAFT_GAME_ID = 432;

    /** 一个可下载文件。 */
    public static final class FileRef {
        public String url;
        public String fileName;
        public long size;

        public boolean usable() {
            return url != null && !url.isEmpty();
        }
    }

    private CurseForge() {
    }

    /** 校验 Key 是否可用（失败抛异常，消息可直接展示）。 */
    public static void verifyKey(String apiKey) throws IOException {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IOException("未填写 CurseForge API Key");
        }
        String body = HttpUtil.getString(API + "/games/" + MINECRAFT_GAME_ID, headers(apiKey));
        Map<String, Object> root = Json.obj(Json.parse(body));
        if (root == null || Json.obj(root.get("data")) == null) {
            throw new IOException("CurseForge API Key 无效");
        }
    }

    /**
     * 把 manifest 里的 projectID/fileID 换成真实下载地址。
     *
     * @return 无 downloadUrl（作者禁用了第三方下载）时返回 null
     */
    public static FileRef resolve(String apiKey, long projectId, long fileId) throws IOException {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IOException("未填写 CurseForge API Key");
        }
        String url = API + "/mods/" + projectId + "/files/" + fileId;
        String body = HttpUtil.getString(url, headers(apiKey));
        Map<String, Object> root = Json.obj(Json.parse(body));
        Map<String, Object> data = root == null ? null : Json.obj(root.get("data"));
        if (data == null) {
            return null;
        }
        FileRef ref = new FileRef();
        ref.url = Json.str(data.get("downloadUrl"));
        ref.fileName = Json.str(data.get("fileName"), String.valueOf(fileId));
        ref.size = Json.lng(data.get("fileLength"), 0);
        return ref.usable() ? ref : null;
    }

    private static Map<String, String> headers(String apiKey) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("x-api-key", apiKey.trim());
        headers.put("Accept", "application/json");
        return headers;
    }
}
