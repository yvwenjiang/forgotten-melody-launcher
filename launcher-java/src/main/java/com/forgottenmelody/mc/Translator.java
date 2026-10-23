package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 免费机器翻译（无需 API Key）。
 *
 * <p>使用 MyMemory 公开接口：{@code https://api.mymemory.translated.net/get?q=...&langpair=en|zh-CN}。
 * 它单次请求有长度限制，因此这里按句子切块（≤450 字符）分别翻译再拼接；
 * 网络不可用或返回异常时静默返回原文，不影响界面。
 *
 * <p>只用于把模组/整合包的英文简介自动翻成中文。
 */
public final class Translator {

    private static final String ENDPOINT = "https://api.mymemory.translated.net/get";
    private static final int CHUNK = 420;
    private static final int MAX_CHUNKS = 6;

    private Translator() {
    }

    /** 文本里已有较多中文字符时不再翻译。 */
    public static boolean isMostlyChinese(String text) {
        if (text == null || text.trim().isEmpty()) {
            return true;
        }
        int cjk = 0;
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                cjk++;
            } else if (Character.isLetter(c)) {
                letters++;
            }
        }
        return cjk > 8 && cjk * 3 >= letters;
    }

    /**
     * 把文本翻译成简体中文；失败时返回 null（调用方保留原文）。
     */
    public static String toChinese(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = text.replace("\r", "").trim();
        if (cleaned.isEmpty() || isMostlyChinese(cleaned)) {
            return null;
        }
        List<String> chunks = split(cleaned, CHUNK, MAX_CHUNKS);
        StringBuilder out = new StringBuilder();
        for (String chunk : chunks) {
            String translated = translateChunk(chunk);
            if (translated == null) {
                return null;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(translated);
        }
        return out.length() == 0 ? null : out.toString();
    }

    private static String translateChunk(String chunk) {
        try {
            String url = ENDPOINT + "?q=" + Modrinth.encode(chunk) + "&langpair=en|zh-CN";
            String body = HttpUtil.getString(url);
            Map<String, Object> root = Json.obj(Json.parse(body));
            Map<String, Object> data = root == null ? null : Json.obj(root.get("responseData"));
            String text = data == null ? null : Json.str(data.get("translatedText"));
            if (text == null || text.isEmpty()) {
                return null;
            }
            // MyMemory 偶尔返回 “MYMEMORY WARNING: …”
            if (text.toUpperCase().contains("MYMEMORY WARNING")) {
                return null;
            }
            return text.trim();
        } catch (IOException e) {
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 按换行/句号切块，尽量不打断句子。 */
    static List<String> split(String text, int size, int maxChunks) {
        List<String> chunks = new ArrayList<String>();
        String[] paragraphs = text.split("\\n+");
        StringBuilder current = new StringBuilder();
        for (String paragraph : paragraphs) {
            String[] sentences = paragraph.split("(?<=[.!?。！？])\\s+");
            for (String sentence : sentences) {
                if (current.length() + sentence.length() + 1 > size) {
                    if (current.length() > 0) {
                        chunks.add(current.toString().trim());
                        current.setLength(0);
                        if (chunks.size() >= maxChunks) {
                            return chunks;
                        }
                    }
                    if (sentence.length() > size) {
                        chunks.add(sentence.substring(0, size));
                        current.append(sentence.substring(size));
                    } else {
                        current.append(sentence);
                    }
                } else {
                    if (current.length() > 0) {
                        current.append(' ');
                    }
                    current.append(sentence);
                }
            }
            if (current.length() > 0) {
                current.append('\n');
            }
        }
        if (current.length() > 0 && chunks.size() < maxChunks) {
            chunks.add(current.toString().trim());
        }
        return chunks;
    }
}
