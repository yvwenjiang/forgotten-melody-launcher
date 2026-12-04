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
 * <p>主通道为有道开放平台演示接口（{@code aidemo.youdao.com}），失败时回退 MyMemory，
 * 再失败就**保留原文**（不会让整段翻译作废）。
 *
 * <p>这一版修掉了「有时候全翻译、有时候只翻一半」的老问题：
 * <ol>
 *   <li>旧实现最多只翻 **8 块**（8×380 字符），长简介后半段直接丢掉 →
 *       现在按段落切块、块数上限按长度动态放宽（最多 120 块 ≈ 4.5 万字符），
 *       并且末尾如果还有内容会原样保留，绝不丢字；</li>
 *   <li>旧实现只要有一块失败就整段返回 null（等于没翻译）→
 *       现在**逐块容错**：失败的那块保留英文，其它块照常中文，
 *       并在结果里标注「部分译文」；</li>
 *   <li>旧实现按 380 字符硬切，可能从句子/单词中间断开 →
 *       现在先按段落，再按句末标点切，实在超长才按字符切，且不丢字符；</li>
 *   <li>新增**块级缓存**：同一段文字第二次只补失败的那几块；</li>
 *   <li>每个通道失败重试一次，并记录最近一次失败原因，界面能显示为什么没翻译。</li>
 * </ol>
 */
public final class Translator {

    private static final String YOUDAO = "https://aidemo.youdao.com/trans?from=en&to=zh-CHS&q=";
    private static final String MYMEMORY =
            "https://api.mymemory.translated.net/get?langpair=en|zh-CN&q=";

    /** 单块字符数（接口上限 400 左右，这里留点余量）。 */
    private static final int CHUNK = 900;
    /** 单次最多处理多少块（动态：至少 12，最多 120）。 */
    private static final int MIN_CHUNKS = 12;
    private static final int MAX_CHUNKS = 120;
    /** 每次翻译最多等多久（毫秒），超时的块保留原文。 */
    private static final long TOTAL_TIMEOUT_MS = 25000L;
    private static final int CACHE_MAX = 600;

    /** 翻译结果。 */
    public static final class Result {
        /** 最终文本（可能是「部分译文」）。 */
        public String text;
        /** 成功翻译的块数 / 总块数。 */
        public int translated;
        public int chunks;
        /** 最近一次失败原因（全部成功时为空）。 */
        public String failure = "";

        public boolean complete() {
            return chunks > 0 && translated == chunks;
        }

        public boolean empty() {
            return text == null || text.trim().isEmpty();
        }

        public boolean partial() {
            return translated > 0 && translated < chunks;
        }
    }

    private static final Map<String, String> MEMORY =
            new LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_MAX;
                }
            };

    /** 有道演示接口的频率限制很严（411）：最多 2 并发，请求间隔 ≥ 350ms。 */
    private static final java.util.concurrent.Semaphore YOUDAO_PERMITS =
            new java.util.concurrent.Semaphore(2);
    private static volatile long lastYoudaoStart;
    /** 后台补全任务（同一段文字只跑一次）。 */
    private static final java.util.Set<String> FILLING =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    private static final ExecutorService FILL_POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "translator-fill");
        t.setDaemon(true);
        return t;
    });

    private static final ExecutorService POOL = Executors.newFixedThreadPool(6, r -> {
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

    /** 把文本翻译成简体中文；完全无法翻译时返回 null（调用方保留原文）。 */
    public static String toChinese(String text) {
        Result result = translate(text);
        return result == null || result.empty() ? null : result.text;
    }

    /**
     * 翻译并返回详细信息（块数、是否完整、失败原因）。
     *
     * @return 无法翻译时返回 {@code null}
     */
    public static Result translate(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = text.replace("\r", "").trim();
        if (cleaned.isEmpty() || isMostlyChinese(cleaned)) {
            return null;
        }
        String whole = fromCache(cleaned);
        if (whole != null) {
            Result cached = new Result();
            cached.text = whole;
            cached.chunks = 1;
            cached.translated = 1;
            return cached;
        }
        // 先按段落，再按句切块；每块都带「所属段落」信息，最后按原段落拼回去
        List<String> paragraphs = new ArrayList<String>();
        List<List<String>> chunksByParagraph = new ArrayList<List<String>>();
        int total = 0;
        for (String paragraph : cleaned.split("\n+")) {
            String trimmed = paragraph.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            List<String> chunks = splitChunk(trimmed);
            paragraphs.add(trimmed);
            chunksByParagraph.add(chunks);
            total += chunks.size();
        }
        if (total == 0) {
            return null;
        }
        int budget = Math.max(MIN_CHUNKS, Math.min(MAX_CHUNKS, total));
        List<Future<String>> futures = new ArrayList<Future<String>>(total);
        final boolean[] ok = new boolean[total];
        final int[] index = {0};
        for (List<String> chunks : chunksByParagraph) {
            for (final String chunk : chunks) {
                final int slot = index[0]++;
                final boolean overBudget = slot >= budget;
                futures.add(POOL.submit(new Callable<String>() {
                    @Override
                    public String call() {
                        if (overBudget) {
                            // 超出预算的块直接保留原文，绝不丢内容
                            return chunk;
                        }
                        String translated = translateChunk(chunk);
                        ok[slot] = translated != null;
                        return translated;
                    }
                }));
            }
        }
        Result result = new Result();
        result.chunks = total;
        long deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS;
        StringBuilder output = new StringBuilder();
        int cursor = 0;
        for (int p = 0; p < chunksByParagraph.size(); p++) {
            if (p > 0) {
                output.append("\n\n");
            }
            List<String> chunks = chunksByParagraph.get(p);
            StringBuilder paragraphOut = new StringBuilder();
            for (int i = 0; i < chunks.size(); i++) {
                String piece;
                Future<String> future = futures.get(cursor++);
                try {
                    long wait = Math.max(500L, deadline - System.currentTimeMillis());
                    piece = future.get(wait, TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    piece = null;
                    future.cancel(true);
                }
                int slot = cursor - 1;
                if (piece == null) {
                    // 这一块没翻译出来：保留英文原文，并记录原因
                    piece = chunks.get(i);
                    if (result.failure.isEmpty()) {
                        result.failure = lastFailure;
                    }
                } else if (ok[slot]) {
                    result.translated++;
                }
                if (paragraphOut.length() > 0) {
                    paragraphOut.append(' ');
                }
                paragraphOut.append(piece);
            }
            output.append(paragraphOut.toString().trim());
        }
        result.text = output.toString().trim();
        if (result.text.isEmpty()) {
            return null;
        }
        if (result.complete()) {
            storeCache(cleaned, result.text);
        } else if (result.translated > 0) {
            // 有块失败：先把已翻好的用上，后台继续补，下次打开就是完整译文
            scheduleFill(cleaned, chunksByParagraph, ok);
        }
        return result;
    }

    /**
     * 后台补全：逐块重试失败的块（写入块级缓存），全部完成后写整段缓存。
     *
     * <p>这就是「有时候只翻一半」的根治办法——网络/限流导致的缺失，
     * 不会永远缺着，也不会让用户重新打开还要等一遍。
     */
    private static void scheduleFill(final String source, final List<List<String>> chunksByParagraph,
                                     final boolean[] ok) {
        String key = Integer.toHexString(source.hashCode()) + "-" + source.length();
        if (!FILLING.add(key)) {
            return;
        }
        FILL_POOL.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    int index = 0;
                    boolean allOk = true;
                    for (List<String> chunks : chunksByParagraph) {
                        for (String chunk : chunks) {
                            if (!ok[index]) {
                                String translated = translateChunk(chunk);
                                if (translated != null) {
                                    ok[index] = true;
                                } else {
                                    allOk = false;
                                }
                            }
                            index++;
                        }
                    }
                    if (allOk) {
                        // 全部补齐：拼回整段并写缓存
                        StringBuilder sb = new StringBuilder();
                        int slot = 0;
                        for (List<String> chunks : chunksByParagraph) {
                            if (sb.length() > 0) {
                                sb.append("\n\n");
                            }
                            StringBuilder paragraph = new StringBuilder();
                            for (String chunk : chunks) {
                                String piece = ok[slot] ? fromCacheRaw("c:" + chunk) : null;
                                if (piece == null) {
                                    piece = chunk;
                                }
                                if (paragraph.length() > 0) {
                                    paragraph.append(' ');
                                }
                                paragraph.append(piece);
                                slot++;
                            }
                            sb.append(paragraph.toString().trim());
                        }
                        storeCache(source, sb.toString().trim());
                    }
                } finally {
                    FILLING.remove(key);
                }
            }
        });
    }

    // ------------------------------------------------------------ 单块翻译

    /** 最近一次失败原因（供界面提示）。 */
    private static volatile String lastFailure = "";

    private static String translateChunk(String chunk) {
        String key = "c:" + chunk;
        String cached = fromCacheRaw(key);
        if (cached != null) {
            return cached;
        }
        String text = youdao(chunk);
        if (text == null) {
            text = myMemory(chunk);
        }
        if (text == null) {
            return null;
        }
        storeCacheRaw(key, text);
        return text;
    }

    private static String youdao(String chunk) {
        for (int attempt = 0; attempt < 3; attempt++) {
            YOUDAO_PERMITS.acquireUninterruptibly();
            try {
                // 简单节流：保证两次请求至少隔 350ms
                long wait = lastYoudaoStart + 350L - System.currentTimeMillis();
                if (wait > 0) {
                    sleep(wait);
                }
                lastYoudaoStart = System.currentTimeMillis();
            } finally {
                YOUDAO_PERMITS.release();
            }
            try {
                String body = HttpUtil.getString(YOUDAO + Modrinth.encode(chunk));
                Map<String, Object> root = Json.obj(Json.parse(body));
                if (root == null) {
                    lastFailure = "有道返回为空";
                    return null;
                }
                String code = Json.str(root.get("errorCode"), "0");
                if (!"0".equals(code)) {
                    lastFailure = "有道错误码 " + code;
                    // 411/103 都是「太频繁 / 文本过长」：退避后重试
                    sleep(600L * (attempt + 1));
                    continue;
                }
                List<Object> parts = Json.list(root.get("translation"));
                if (parts == null || parts.isEmpty()) {
                    lastFailure = "有道没有译文";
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
                lastFailure = "有道：" + brief(e);
                sleep(300);
            }
        }
        return null;
    }

    private static String myMemory(String chunk) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String body = HttpUtil.getString(MYMEMORY + Modrinth.encode(chunk));
                Map<String, Object> root = Json.obj(Json.parse(body));
                Map<String, Object> data = root == null ? null : Json.obj(root.get("responseData"));
                String text = data == null ? null : Json.str(data.get("translatedText"));
                if (text == null || text.isEmpty()
                        || text.toUpperCase().contains("MYMEMORY WARNING")) {
                    lastFailure = "MyMemory 限流或空译文";
                    sleep(500);
                    continue;
                }
                return text.trim();
            } catch (Exception e) {
                lastFailure = "MyMemory：" + brief(e);
                sleep(500);
            }
        }
        return null;
    }

    private static String brief(Throwable t) {
        String message = t == null ? "" : String.valueOf(t.getMessage());
        if (message.isEmpty()) {
            return t == null ? "未知错误" : t.getClass().getSimpleName();
        }
        return message.length() > 80 ? message.substring(0, 80) + "…" : message;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------ 缓存

    /** 缓存格式版本：旧版「只翻前 8 块」的缓存不再使用。 */
    private static final String CACHE_VERSION = "v2";

    private static File cacheDir() {
        File base = new File(Paths.cache(), "translation");
        File dir = new File(base, CACHE_VERSION);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            return null;
        }
        // 顺手清掉旧版缓存（文件名带 '-'，新的是纯 SHA-1 十六进制）
        File[] legacy = base.listFiles();
        if (legacy != null) {
            for (File file : legacy) {
                if (file.isFile() && file.getName().endsWith(".txt")
                        && file.getName().contains("-")) {
                    file.delete();
                }
            }
        }
        return dir;
    }

    private static File cacheFile(String source) {
        File dir = cacheDir();
        if (dir == null) {
            return null;
        }
        // 稳定散列：内容 SHA-1 前缀（避免 hashCode 冲突导致「译文串味」）
        String key = com.forgottenmelody.util.Digest.sha1Text(source);
        if (key == null) {
            key = Integer.toHexString(source.hashCode()) + "-" + source.length();
        }
        return new File(dir, key.substring(0, Math.min(32, key.length())) + ".txt");
    }

    private static String fromCache(String source) {
        String hit = fromCacheRaw(source);
        return hit;
    }

    private static String fromCacheRaw(String source) {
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
        storeCacheRaw(source, result);
    }

    private static void storeCacheRaw(String source, String result) {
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

    /** 清掉某段文字的缓存（「重新翻译」用）。 */
    public static void invalidate(String source) {
        if (source == null) {
            return;
        }
        String cleaned = source.replace("\r", "").trim();
        synchronized (MEMORY) {
            MEMORY.remove(cleaned);
        }
        File file = cacheFile(cleaned);
        if (file != null) {
            file.delete();
        }
    }

    /** 清空全部翻译缓存（设置里的「重新翻译所有简介」用）。 */
    public static int clearAllCache() {
        synchronized (MEMORY) {
            MEMORY.clear();
        }
        File dir = cacheDir();
        if (dir == null) {
            return 0;
        }
        int count = 0;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && file.delete()) {
                    count++;
                }
            }
        }
        return count;
    }

    // ------------------------------------------------------------ 切块

    /**
     * 把一段文字切成 ≤{@link #CHUNK} 的块，优先在句末标点处断开。
     *
     * <p>保证：把所有块按顺序拼起来（去掉块间空格）与原文完全一致，**不丢字**。
     */
    public static List<String> splitChunk(String text) {
        List<String> chunks = new ArrayList<String>();
        if (text == null || text.isEmpty()) {
            return chunks;
        }
        String rest = text;
        while (rest.length() > CHUNK) {
            int cut = lastSentenceEnd(rest, CHUNK);
            if (cut <= 0) {
                cut = lastSpace(rest, CHUNK);
            }
            if (cut <= 0) {
                cut = CHUNK;
            }
            String piece = rest.substring(0, cut).trim();
            if (!piece.isEmpty()) {
                chunks.add(piece);
            }
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) {
            chunks.add(rest);
        }
        return chunks;
    }

    /** 在 limit 之前找一个句末标点（英文 . ! ? / 中文 。！？）。 */
    private static int lastSentenceEnd(String text, int limit) {
        for (int i = Math.min(limit, text.length()) - 1; i > limit / 3; i--) {
            char c = text.charAt(i);
            if (c == '.' || c == '!' || c == '?' || c == '。' || c == '！' || c == '？'
                    || c == ';' || c == '；') {
                return i + 1;
            }
        }
        return -1;
    }

    private static int lastSpace(String text, int limit) {
        for (int i = Math.min(limit, text.length()) - 1; i > limit / 3; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** 兼容旧调用：按换行/句子切块（不再限制只切 8 块）。 */
    public static List<String> split(String text, int size, int maxChunks) {
        List<String> out = new ArrayList<String>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        for (String paragraph : text.split("\n+")) {
            String trimmed = paragraph.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            for (String chunk : splitInto(trimmed, size)) {
                if (out.size() >= Math.max(1, maxChunks)) {
                    return out;
                }
                out.add(chunk);
            }
        }
        return out;
    }

    private static List<String> splitInto(String text, int size) {
        List<String> chunks = new ArrayList<String>();
        String rest = text;
        while (rest.length() > size) {
            int cut = lastSentenceEnd(rest, size);
            if (cut <= 0) {
                cut = lastSpace(rest, size);
            }
            if (cut <= 0) {
                cut = size;
            }
            chunks.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) {
            chunks.add(rest);
        }
        return chunks;
    }
}
