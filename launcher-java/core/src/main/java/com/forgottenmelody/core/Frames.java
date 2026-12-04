/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.core;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 长度前缀帧（4 字节小端 + UTF-8 JSON）。
 *
 * <p>本地服务（{@link CoreService}）和插件 IPC（{@code plugin.PluginHost}）共用同一套帧，
 * 所以 Python / Node / Rust 客户端只需要实现这 8 行协议：
 * <pre>
 * 读 4 字节小端整数 n，再读 n 字节 UTF-8，就是一个 JSON-RPC 2.0 报文
 * </pre>
 *
 * <p>单帧上限 {@link #MAX_FRAME}（16 MB）：既够传整合包列表，又能挡住畸形报文把内存吃光。
 */
public final class Frames {

    /** 单帧最大字节数。 */
    public static final int MAX_FRAME = 16 * 1024 * 1024;

    private Frames() {
    }

    /** 写一帧（自动 flush）。 */
    public static void write(OutputStream out, String json) throws IOException {
        byte[] data = json.getBytes("UTF-8");
        if (data.length > MAX_FRAME) {
            throw new IOException("报文过大：" + data.length + " 字节（上限 " + MAX_FRAME + "）");
        }
        byte[] header = new byte[4];
        header[0] = (byte) (data.length & 0xFF);
        header[1] = (byte) ((data.length >>> 8) & 0xFF);
        header[2] = (byte) ((data.length >>> 16) & 0xFF);
        header[3] = (byte) ((data.length >>> 24) & 0xFF);
        synchronized (out) {
            out.write(header);
            out.write(data);
            out.flush();
        }
    }

    /**
     * 读一帧。
     *
     * @return JSON 文本；流正常结束时返回 {@code null}
     */
    public static String read(InputStream in) throws IOException {
        byte[] header = new byte[4];
        int first = in.read();
        if (first < 0) {
            return null;
        }
        header[0] = (byte) first;
        readFully(in, header, 1, 3);
        int length = (header[0] & 0xFF) | ((header[1] & 0xFF) << 8)
                | ((header[2] & 0xFF) << 16) | ((header[3] & 0xFF) << 24);
        if (length < 0 || length > MAX_FRAME) {
            throw new IOException("非法帧长度：" + length);
        }
        byte[] data = new byte[length];
        readFully(in, data, 0, length);
        return new String(data, "UTF-8");
    }

    private static void readFully(InputStream in, byte[] buffer, int offset, int length)
            throws IOException {
        int read = 0;
        while (read < length) {
            int n = in.read(buffer, offset + read, length - read);
            if (n < 0) {
                throw new EOFException("帧数据不完整：期望 " + length + "，实际 " + read);
            }
            read += n;
        }
    }
}
