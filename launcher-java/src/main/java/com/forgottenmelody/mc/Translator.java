package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Text;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 英文 → 简体中文机器翻译（无需 API Key）。
 *
 * <p>主通道为有道开放平台演示接口（{@code aidemo.youdao.com}，单次约 300 ms），
 * 失败时回退 MyMemory。长文本按句子切成 ≤380 字符的块并<b>并行</b>翻译，
 * 结果同时写入内存与磁盘缓存（{@code ~/.forgotten-melody/cache/translation}），
 * 同一段简介只会真正请求一次。
 */
public final class Translator {

    private static final String YOUDAO = "https://aidemo.youdao.com/trans?from=en&to=zh-CHS&q=";
    private static final String MYMEMORY =
            "https://api.mymemory.translated.net/get?langpair=en|zh-CN&q=";

    private static final int CHUNK = 380;
    private static final int MAX_CHUNKS = 8;
    private static final int CACHE_MAX = 400;

    private static final Map<String, String> MEMORY =
            new LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_MAX;
                }
            };

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "translator");
        t.setDaemon(true);
        return t;
    });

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
     * 把文本翻译成简体中文；无法翻译时返回 null（调用方保留原文）。
     */
    public static String toChinese(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = text.replace("\r", "").trim();
        if (cleaned.isEmpty() || isMostlyChinese(cleaned)) {
            return null;
        }
        String cached = fromCache(cleaned);
        if (cached != null) {
            return cached;
        }
        List<String> chunks = split(cleaned, CHUNK, MAX_CHUNKS);
        if (chunks.isEmpty()) {
            return null;
        }
        List<Future<String>> futures = new ArrayList<Future<String>>(chunks.size());
        for (final String chunk : chunks) {
            futures.add(POOL.submit(new Callable<String>() {
                @Override
                public String call() {
                    return translateChunk(chunk);
                }
            }));
        }
        StringBuilder out = new StringBuilder();
        for (Future<String> future : futures) {
            String piece;
            try {
                piece = future.get(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                piece = null;
            }
            if (piece == null) {
                return null;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(piece);
        }
        String result = out.toString().trim();
        if (result.isEmpty()) {
            return null;
        }
        storeCache(cleaned, result);
        return result;
    }

    // ------------------------------------------------------------ 单块翻译

    private static String translateChunk(String chunk) {
        String text = youdao(chunk);
        if (text == null) {
            text = myMemory(chunk);
        }
        return text;
    }

    private static String youdao(String chunk) {
        try {
            String body = HttpUtil.getString(YOUDAO + Modrinth.encode(chunk));
            Map<String, Object> root = Json.obj(Json.parse(body));
            if (root == null) {
                return null;
            }
            if (!"0".equals(Json.str(root.get("errorCode"), "0"))) {
                return null;
            }
            List<Object> parts = Json.list(root.get("translation"));
            if (parts == null || parts.isEmpty()) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            for (Object part : parts) {
                if (part != null) {
                    sb.append(part);
                }
            }
            String out = sb.toString().trim();
            return out.isEmpty() ? null : out;
        } catch (Exception e) {
            return null;
        }
    }

    private static String myMemory(String chunk) {
        try {
            String body = HttpUtil.getString(MYMEMORY + Modrinth.encode(chunk));
            Map<String, Object> root = Json.obj(Json.parse(body));
            Map<String, Object> data = root == null ? null : Json.obj(root.get("responseData"));
            String text = data == null ? null : Json.str(data.get("translatedText"));
            if (text == null || text.isEmpty()
                    || text.toUpperCase().contains("MYMEMORY WARNING")) {
                return null;
            }
            return text.trim();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------ 缓存

    private static File cacheDir() {
        File dir = new File(Paths.cache(), "translation");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            return null;
        }
        return dir;
    }

    private static File cacheFile(String source) {
        File dir = cacheDir();
        if (dir == null) {
            return null;
        }
        // 简单稳定散列：长度 + 前 32 字符的 hashCode
        String key = Integer.toHexString(source.hashCode())
                + "-" + Integer.toHexString(source.length());
        return new File(dir, key + ".txt");
    }

    private static String fromCache(String source) {
        synchronized (MEMORY) {
            String hit = MEMORY.get(source);
            if (hit != null) {
                return hit;
            }
        }
        File file = cacheFile(source);
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            String text = Text.read(file).trim();
            if (text.isEmpty()) {
                return null;
            }
            synchronized (MEMORY) {
                MEMORY.put(source, text);
            }
            return text;
        } catch (IOException e) {
            return null;
        }
    }

    private static void storeCache(String source, String result) {
        synchronized (MEMORY) {
            MEMORY.put(source, result);
        }
        File file = cacheFile(source);
        if (file == null) {
            return;
        }
        try {
            Text.write(file, result);
        } catch (IOException ignored) {
            // 缓存失败不影响功能
        }
    }

    // ------------------------------------------------------------ 切块

    /** 按换行/句子切块，尽量不打断句子。 */
    static List<String> split(String text, int size, int maxChunks) {
        List<String> chunks = new ArrayList<String>();
        StringBuilder current = new StringBuilder();
        String[] paragraphs = text.split("\n+");
        for (String paragraph : paragraphs) {
            String[] sentences = paragraph.split("(?<=[.!?。！？])\\s+");
            for (String sentence : sentences) {
                if (sentence.isEmpty()) {
                    continue;
                }
                if (current.length() + sentence.length() + 1 > size) {
                    if (current.length() > 0) {
                        chunks.add(current.toString().trim());
                        current.setLength(0);
                        if (chunks.size() >= maxChunks) {
                            return chunks;
                        }
                    }
                    if (sentence.length() > size) {
                        chunks.add(sentence.substring(0, size).trim());
                        if (chunks.size() >= maxChunks) {
                            return chunks;
                        }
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
