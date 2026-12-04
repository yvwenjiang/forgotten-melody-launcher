/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 极简 WebP 解码器（只支持无损 VP8L），用于显示 Modrinth 的图标。
 *
 * <p>Java 8 的 ImageIO 不支持 WebP，而 Modrinth 的缩略图大多是无损 WebP。这里按
 * <a href="https://developers.google.com/speed/webp/docs/webp_lossless_bitstream_specification">
 * 无损比特流规范</a> 实现解码，产出一张 {@link BufferedImage}。
 *
 * <p>仅支持静态、非动画的 VP8L 帧；有损 VP8 或动画返回 {@code null}（调用方回退占位图）。
 * 解码失败一律返回 {@code null}，不抛异常。
 */
final class WebP {

    private WebP() {
    }

    /** 尝试把 WebP 字节解码成图片；不支持/失败返回 null。 */
    static BufferedImage decode(byte[] data) {
        byte[] frame = extractLossless(data);
        if (frame == null) {
            return null;
        }
        try {
            return new Decoder(frame).decode();
        } catch (Exception e) {
            return null;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    /** 从 RIFF 容器里取出 VP8L 帧（跳过 VP8X/ALPH 等扩展块）。 */
    private static byte[] extractLossless(byte[] data) {
        if (data == null || data.length < 20) {
            return null;
        }
        if (data[0] != 'R' || data[1] != 'I' || data[2] != 'F' || data[3] != 'F'
                || data[8] != 'W' || data[9] != 'E' || data[10] != 'B' || data[11] != 'P') {
            return null;
        }
        int pos = 12;
        while (pos + 8 <= data.length) {
            int size = (data[pos + 4] & 0xff) | ((data[pos + 5] & 0xff) << 8)
                    | ((data[pos + 6] & 0xff) << 16) | ((data[pos + 7] & 0xff) << 24);
            boolean vp8l = data[pos] == 'V' && data[pos + 1] == 'P'
                    && data[pos + 2] == '8' && data[pos + 3] == 'L';
            int start = pos + 8;
            if (vp8l) {
                if (size <= 0 || start + size > data.length) {
                    return null;
                }
                byte[] out = new byte[size];
                System.arraycopy(data, start, out, 0, size);
                return out;
            }
            pos = start + size + (size & 1);
        }
        return null;
    }

    // ------------------------------------------------------------------ 解码器

    private static final class Decoder {
        private static final int[] CODE_LENGTH_ORDER = {
                17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
        };
        private static final int[] DISTANCE_X = {
                   0,    1,    1,   -1,    0,    2,    1,   -1,    2,   -2,    2,   -2,    0,    3,    1,   -1,
                   3,   -3,    2,   -2,    3,   -3,    0,    4,    1,   -1,    4,   -4,    3,   -3,    2,   -2,
                   4,   -4,    0,    3,   -3,    4,   -4,    5,    1,   -1,    5,   -5,    2,   -2,    5,   -5,
                   4,   -4,    3,   -3,    5,   -5,    0,    6,    1,   -1,    6,   -6,    2,   -2,    6,   -6,
                   4,   -4,    5,   -5,    3,   -3,    6,   -6,    0,    7,    1,   -1,    5,   -5,    7,   -7,
                   4,   -4,    6,   -6,    2,   -2,    7,   -7,    3,   -3,    7,   -7,    5,   -5,    6,   -6,
                   8,    4,   -4,    7,   -7,    8,    8,    6,   -6,    8,    5,   -5,    7,   -7,    8,    6,
                  -6,    7,   -7,    8,    7,   -7,    8,    8
        };
        private static final int[] DISTANCE_Y = {
                   1,    0,    1,    1,    2,    0,    2,    2,    1,    1,    2,    2,    3,    0,    3,    3,
                   1,    1,    3,    3,    2,    2,    4,    0,    4,    4,    1,    1,    3,    3,    4,    4,
                   2,    2,    5,    4,    4,    3,    3,    0,    5,    5,    1,    1,    5,    5,    2,    2,
                   4,    4,    5,    5,    3,    3,    6,    0,    6,    6,    1,    1,    6,    6,    2,    2,
                   5,    5,    4,    4,    6,    6,    3,    3,    7,    0,    7,    7,    5,    5,    1,    1,
                   6,    6,    4,    4,    7,    7,    2,    2,    7,    7,    3,    3,    6,    6,    5,    5,
                   0,    7,    7,    4,    4,    1,    2,    6,    6,    3,    7,    7,    5,    5,    4,    7,
                   7,    6,    6,    5,    7,    7,    6,    7
        };

        private final byte[] data;
        private int pos;
        private long buffer;
        private int nbits;

        private int width;
        private int height;

        private final List<Transform> transforms = new ArrayList<Transform>(4);

        Decoder(byte[] data) {
            this.data = data;
        }

        // ------------------------------------------------------------ 比特读取

        private void fill(int need) throws IOException {
            while (nbits < need) {
                if (pos >= data.length) {
                    throw new IOException("bitstream eof");
                }
                buffer |= ((long) (data[pos++] & 0xff)) << nbits;
                nbits += 8;
            }
        }

        int readBits(int n) throws IOException {
            if (n == 0) {
                return 0;
            }
            fill(n);
            int value = (int) (buffer & ((1L << n) - 1));
            buffer >>>= n;
            nbits -= n;
            return value;
        }

        // ------------------------------------------------------------ 入口

        BufferedImage decode() throws IOException {
            int signature = readBits(8);
            if (signature != 0x2f) {
                throw new IOException("bad vp8l signature");
            }
            width = readBits(14) + 1;
            height = readBits(14) + 1;
            readBits(1); // alpha_is_used
            if (readBits(3) != 0) {
                throw new IOException("bad vp8l version");
            }
            if (width <= 0 || height <= 0 || width > 8192 || height > 8192) {
                return null;
            }
            int transformedWidth = readTransforms();
            byte[] pixels = new byte[transformedWidth * height * 4];
            decodeImageStream(transformedWidth, height, true, pixels);

            int outWidth = transformedWidth;
            for (int i = transforms.size() - 1; i >= 0; i--) {
                Transform t = transforms.get(i);
                if (t.type == 0) {
                    applyPredictor(pixels, outWidth, t.sizeBits, t.data);
                } else if (t.type == 1) {
                    applyColor(pixels, outWidth, t.sizeBits, t.data);
                } else if (t.type == 2) {
                    applySubtractGreen(pixels);
                } else {
                    outWidth = width;
                    pixels = applyColorIndexing(pixels, outWidth, height, t.tableSize, t.data);
                }
            }
            return toImage(pixels, outWidth, height);
        }

        private BufferedImage toImage(byte[] pixels, int w, int h) {
            if (w <= 0 || h <= 0) {
                return null;
            }
            int[] argb = new int[w * h];
            int i = 0;
            for (int p = 0; p < argb.length; p++) {
                int a = pixels[i + 3] & 0xff;
                int r = pixels[i] & 0xff;
                int g = pixels[i + 1] & 0xff;
                int b = pixels[i + 2] & 0xff;
                argb[p] = (a << 24) | (r << 16) | (g << 8) | b;
                i += 4;
            }
            BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, w, h, argb, 0, w);
            return image;
        }

        // ------------------------------------------------------------ 变换

        private int readTransforms() throws IOException {
            int xsize = width;
            boolean[] seen = new boolean[4];
            while (readBits(1) == 1) {
                int type = readBits(2);
                if (seen[type]) {
                    throw new IOException("duplicate transform");
                }
                seen[type] = true;
                Transform transform = new Transform();
                transform.type = type;
                if (type == 0 || type == 1) {
                    int sizeBits = readBits(3) + 2;
                    int bx = subsample(xsize, sizeBits);
                    int by = subsample(height, sizeBits);
                    byte[] table = new byte[bx * by * 4];
                    decodeImageStream(bx, by, false, table);
                    transform.sizeBits = sizeBits;
                    transform.data = table;
                } else if (type == 3) {
                    int tableSize = readBits(8) + 1;
                    byte[] table = new byte[tableSize * 4];
                    decodeImageStream(tableSize, 1, false, table);
                    for (int i = 4; i < table.length; i++) {
                        table[i] = (byte) (table[i] + table[i - 4]);
                    }
                    transform.tableSize = tableSize;
                    transform.data = table;
                    int bits = tableSize <= 2 ? 3 : tableSize <= 4 ? 2 : tableSize <= 16 ? 1 : 0;
                    xsize = subsample(xsize, bits);
                }
                transforms.add(transform);
            }
            return xsize;
        }

        // ------------------------------------------------------------ 熵编码图像

        private void decodeImageStream(int xsize, int ysize, boolean argbImage, byte[] out)
                throws IOException {
            int cacheBits = 0;
            if (readBits(1) == 1) {
                cacheBits = readBits(4);
                if (cacheBits < 1 || cacheBits > 11) {
                    throw new IOException("bad color cache bits");
                }
            }
            ColorCache cache = cacheBits > 0 ? new ColorCache(cacheBits) : null;
            HuffmanInfo info = readHuffmanCodes(argbImage, xsize, ysize, cacheBits);
            info.cache = cache;
            decodeImageData(xsize, ysize, info, out);
        }

        private HuffmanInfo readHuffmanCodes(boolean readMeta, int xsize, int ysize,
                                             int cacheBits) throws IOException {
            HuffmanInfo info = new HuffmanInfo();
            info.bits = 0;
            info.mask = 0xffff;
            info.xsize = 1;
            info.groups = 1;
            int numGroups = 1;
            int[] entropy = null;
            if (readMeta && readBits(1) == 1) {
                info.bits = readBits(3) + 2;
                info.xsize = subsample(xsize, info.bits);
                int hysize = subsample(ysize, info.bits);
                byte[] meta = new byte[info.xsize * hysize * 4];
                decodeImageStream(info.xsize, hysize, false, meta);
                entropy = new int[info.xsize * hysize];
                for (int i = 0; i < entropy.length; i++) {
                    entropy[i] = ((meta[i * 4] & 0xff) << 8) | (meta[i * 4 + 1] & 0xff);
                    if (entropy[i] + 1 > numGroups) {
                        numGroups = entropy[i] + 1;
                    }
                }
                info.mask = (1 << info.bits) - 1;
            }
            info.entropy = entropy;
            info.groups = numGroups;
            Huffman[][] groups = new Huffman[numGroups][5];
            for (int g = 0; g < numGroups; g++) {
                int greenAlphabet = 256 + 24 + (cacheBits > 0 ? 1 << cacheBits : 0);
                groups[g][0] = readHuffmanCode(greenAlphabet);
                groups[g][1] = readHuffmanCode(256);
                groups[g][2] = readHuffmanCode(256);
                groups[g][3] = readHuffmanCode(256);
                groups[g][4] = readHuffmanCode(40);
            }
            info.trees = groups;
            return info;
        }

        private Huffman readHuffmanCode(int alphabetSize) throws IOException {
            if (readBits(1) == 1) {
                int numSymbols = readBits(1) + 1;
                int first8 = readBits(1);
                int sym0 = readBits(1 + 7 * first8);
                if (sym0 >= alphabetSize) {
                    throw new IOException("bad simple code");
                }
                if (numSymbols == 1) {
                    return Huffman.single(sym0);
                }
                int sym1 = readBits(8);
                if (sym1 >= alphabetSize) {
                    throw new IOException("bad simple code");
                }
                return Huffman.pair(sym0, sym1);
            }
            int[] codeLengthCodeLengths = new int[19];
            int numCodeLengths = 4 + readBits(4);
            for (int i = 0; i < numCodeLengths; i++) {
                codeLengthCodeLengths[CODE_LENGTH_ORDER[i]] = readBits(3);
            }
            Huffman lengthTree = Huffman.build(codeLengthCodeLengths);
            int maxSymbol = alphabetSize;
            if (readBits(1) == 1) {
                int lengthNbits = 2 + 2 * readBits(3);
                int maxMinusTwo = readBits(lengthNbits);
                if (maxMinusTwo > alphabetSize - 2) {
                    throw new IOException("bad max symbol");
                }
                maxSymbol = 2 + maxMinusTwo;
            }
            int[] lengths = new int[alphabetSize];
            int prevLength = 8;
            int symbol = 0;
            while (symbol < alphabetSize) {
                if (maxSymbol == 0) {
                    break;
                }
                maxSymbol--;
                int codeLength = lengthTree.read(this);
                if (codeLength < 16) {
                    lengths[symbol++] = codeLength;
                    if (codeLength != 0) {
                        prevLength = codeLength;
                    }
                } else {
                    int slot = codeLength - 16;
                    if (slot > 2) {
                        throw new IOException("bad repeat code");
                    }
                    int extraBits = slot == 0 ? 2 : slot == 1 ? 3 : 7;
                    int repeatOffset = slot == 2 ? 11 : 3;
                    int repeat = readBits(extraBits) + repeatOffset;
                    if (symbol + repeat > alphabetSize) {
                        throw new IOException("bad repeat length");
                    }
                    int length = codeLength == 16 ? prevLength : 0;
                    while (repeat-- > 0) {
                        lengths[symbol++] = length;
                    }
                }
            }
            return Huffman.build(lengths);
        }

        private void decodeImageData(int w, int h, HuffmanInfo info, byte[] out)
                throws IOException {
            int numValues = w * h;
            Huffman[] trees = info.trees[0];
            int index = 0;
            int nextBlockStart = 0;
            while (index < numValues) {
                if (index >= nextBlockStart) {
                    int x = index % w;
                    int y = index / w;
                    nextBlockStart = Math.min(x | info.mask, w - 1) + y * w + 1;
                    int group = info.group(x, y);
                    trees = info.trees[group];
                }
                int code = trees[0].read(this);
                if (code < 256) {
                    int green = code;
                    int red = trees[1].read(this);
                    int blue = trees[2].read(this);
                    int alpha = trees[3].read(this);
                    int o = index * 4;
                    out[o] = (byte) red;
                    out[o + 1] = (byte) green;
                    out[o + 2] = (byte) blue;
                    out[o + 3] = (byte) alpha;
                    if (info.cache != null) {
                        info.cache.insert(red, green, blue, alpha);
                    }
                    index++;
                } else if (code < 280) {
                    int length = copyValue(code - 256);
                    int distCode = copyValue(trees[4].read(this));
                    int dist = planeCodeToDistance(w, distCode);
                    if (index < dist || numValues - index < length) {
                        throw new IOException("bad backward reference w=" + w + " h=" + h + " index=" + index + " dist=" + dist + " len=" + length);
                    }
                    for (int i = 0; i < length; i++) {
                        int src = (index - dist) * 4;
                        int dst = index * 4;
                        out[dst] = out[src];
                        out[dst + 1] = out[src + 1];
                        out[dst + 2] = out[src + 2];
                        out[dst + 3] = out[src + 3];
                        if (info.cache != null) {
                            info.cache.insert(out[dst] & 0xff, out[dst + 1] & 0xff,
                                    out[dst + 2] & 0xff, out[dst + 3] & 0xff);
                        }
                        index++;
                    }
                } else {
                    if (info.cache == null) {
                        throw new IOException("color cache missing");
                    }
                    int entry = info.cache.lookup(code - 280);
                    int o = index * 4;
                    out[o] = (byte) (entry >>> 16);
                    out[o + 1] = (byte) (entry >>> 8);
                    out[o + 2] = (byte) entry;
                    out[o + 3] = (byte) (entry >>> 24);
                    index++;
                }
            }
        }

        /** 前缀码 + 额外位 → 数值（长度或距离）。 */
        private int copyValue(int prefixCode) throws IOException {
            if (prefixCode < 4) {
                return prefixCode + 1;
            }
            int extraBits = (prefixCode - 2) >> 1;
            int offset = (2 + (prefixCode & 1)) << extraBits;
            return offset + readBits(extraBits) + 1;
        }

        private static int planeCodeToDistance(int xsize, int planeCode) {
            if (planeCode > 120) {
                return planeCode - 120;
            }
            int dx = DISTANCE_X[planeCode - 1];
            int dy = DISTANCE_Y[planeCode - 1];
            int dist = dx + dy * xsize;
            return dist < 1 ? 1 : dist;
        }

        // ------------------------------------------------------------ 逆变换

        private static void applySubtractGreen(byte[] px) {
            for (int i = 0; i < px.length; i += 4) {
                px[i] = (byte) (px[i] + px[i + 1]);
                px[i + 2] = (byte) (px[i + 2] + px[i + 1]);
            }
        }

        private static void applyPredictor(byte[] px, int w, int sizeBits, byte[] pred) {
            if (w <= 0 || px.length < w * 4) {
                return;
            }
            int blockXsize = subsample(w, sizeBits);
            // 左上角像素：固定预测值 0xFF000000（alpha 通道 +255）
            px[3] = (byte) (px[3] + 255);
            // 第一行：左邻
            for (int i = 4; i < w * 4; i++) {
                px[i] = (byte) (px[i] + px[i - 4]);
            }
            // 第一列：上邻
            int stride = w * 4;
            for (int y = 1; y < px.length / stride; y++) {
                for (int c = 0; c < 4; c++) {
                    int i = y * stride + c;
                    px[i] = (byte) (px[i] + px[i - stride]);
                }
            }
            int h = px.length / stride;
            for (int y = 1; y < h; y++) {
                for (int bx = 0; bx < blockXsize; bx++) {
                    int blockIndex = (y >> sizeBits) * blockXsize + bx;
                    if (blockIndex * 4 + 1 >= pred.length) {
                        return;
                    }
                    int predictor = pred[blockIndex * 4 + 1] & 0xff;
                    int start = (y * w + Math.max(bx << sizeBits, 1)) * 4;
                    int end = (y * w + Math.min((bx + 1) << sizeBits, w)) * 4;
                    applyPredictorBlock(px, start, end, predictor, stride);
                }
            }
        }

        private static void applyPredictorBlock(byte[] px, int start, int end, int predictor,
                                                int stride) {
            if (predictor == 11) {
                // 预测器 11：四个通道共用一次判断（与 libwebp 一致）
                for (int p = start; p + 3 < end; p += 4) {
                    int sumLeft = 0;
                    int sumTop = 0;
                    for (int c = 0; c < 4; c++) {
                        int l = px[p + c - 4] & 0xff;
                        int t = px[p + c - stride] & 0xff;
                        int tl = px[p + c - stride - 4] & 0xff;
                        int predict = l + t - tl;
                        sumLeft += Math.abs(predict - l);
                        sumTop += Math.abs(predict - t);
                    }
                    boolean useLeft = sumLeft < sumTop;
                    for (int c = 0; c < 4; c++) {
                        int value = useLeft ? px[p + c - 4] : px[p + c - stride];
                        px[p + c] = (byte) (px[p + c] + value);
                    }
                }
                return;
            }
            for (int i = start; i < end; i++) {
                int left = px[i - 4] & 0xff;
                int top = i - stride >= 0 ? px[i - stride] & 0xff : 0;
                int topLeft = i - stride - 4 >= 0 ? px[i - stride - 4] & 0xff : 0;
                int topRight = i - stride + 4 < px.length ? px[i - stride + 4] & 0xff : 0;
                int value;
                switch (predictor) {
                    case 0:
                        value = (i % 4 == 3) ? 0xff : 0;
                        break;
                    case 1:
                        value = left;
                        break;
                    case 2:
                        value = top;
                        break;
                    case 3:
                        value = topRight;
                        break;
                    case 4:
                        value = topLeft;
                        break;
                    case 5:
                        value = average2(average2(left, topRight), top);
                        break;
                    case 6:
                        value = average2(left, topLeft);
                        break;
                    case 7:
                        value = average2(left, top);
                        break;
                    case 8:
                        value = average2(topLeft, top);
                        break;
                    case 9:
                        value = average2(top, topRight);
                        break;
                    case 10:
                        value = average2(average2(left, topLeft), average2(top, topRight));
                        break;
                    case 12:
                        value = clampAddSubtractFull(left, top, topLeft);
                        break;
                    case 13:
                        value = clampAddSubtractHalf((left + top) / 2, topLeft);
                        break;
                    default:
                        value = 0;
                        break;
                }
                px[i] = (byte) (px[i] + value);
            }
        }

        private static int clampAddSubtractFull(int a, int b, int c) {
            return clamp(a + b - c);
        }

        private static int clampAddSubtractHalf(int a, int b) {
            return clamp(a + (a - b) / 2);
        }

        private static int clamp(int v) {
            return v < 0 ? 0 : (v > 255 ? 255 : v);
        }

        private static int average2(int a, int b) {
            return (a + b) / 2;
        }

        private static void applyColor(byte[] px, int w, int sizeBits, byte[] tf) {
            int stride = w * 4;
            if (stride <= 0) {
                return;
            }
            int blockXsize = subsample(w, sizeBits);
            int blocks = 1 << sizeBits;
            for (int y = 0; y * stride < px.length; y++) {
                int rowStart = y * stride;
                int tfStart = (y >> sizeBits) * blockXsize * 4;
                for (int bx = 0; bx < blockXsize; bx++) {
                    int t = tfStart + bx * 4;
                    if (t + 3 >= tf.length) {
                        return;
                    }
                    // 变换系数与分量都按有符号 8 位参与运算（与 libwebp 一致）
                    int redToBlue = tf[t];
                    int greenToBlue = tf[t + 1];
                    int greenToRed = tf[t + 2];
                    int from = rowStart + bx * blocks * 4;
                    int to = Math.min(from + blocks * 4, rowStart + stride);
                    for (int i = from; i + 3 < to; i += 4) {
                        int green = (byte) px[i + 1];
                        int red = px[i] & 0xff;
                        int blue = px[i + 2] & 0xff;
                        red += (greenToRed * green) >> 5;
                        blue += (greenToBlue * green) >> 5;
                        blue += (redToBlue * (byte) red) >> 5;
                        px[i] = (byte) red;
                        px[i + 2] = (byte) blue;
                    }
                }
            }
        }

        private static byte[] applyColorIndexing(byte[] src, int w, int h, int tableSize,
                                                 byte[] table) {
            byte[] out = new byte[w * h * 4];
            int bits = tableSize <= 2 ? 3 : tableSize <= 4 ? 2 : tableSize <= 16 ? 1 : 0;
            int perByte = 1 << bits;
            int bitsPerIndex = 8 >> bits;
            int mask = (1 << bitsPerIndex) - 1;
            int subWidth = (w + perByte - 1) / perByte;
            for (int y = 0; y < h; y++) {
                for (int rx = 0; rx < subWidth; rx++) {
                    int srcIndex = (y * subWidth + rx) * 4;
                    if (srcIndex + 1 >= src.length) {
                        return out;
                    }
                    int packed = src[srcIndex + 1] & 0xff;
                    for (int k = 0; k < perByte; k++) {
                        int x = rx * perByte + k;
                        if (x >= w) {
                            break;
                        }
                        int index = (packed >> (k * bitsPerIndex)) & mask;
                        int dst = (y * w + x) * 4;
                        if (index < tableSize && index * 4 + 3 < table.length) {
                            out[dst] = table[index * 4];
                            out[dst + 1] = table[index * 4 + 1];
                            out[dst + 2] = table[index * 4 + 2];
                            out[dst + 3] = table[index * 4 + 3];
                        }
                    }
                }
            }
            return out;
        }

        private static int subsample(int size, int bits) {
            return (size + (1 << bits) - 1) >> bits;
        }
    }

    // ------------------------------------------------------------------ 结构体

    private static final class Transform {
        int type;
        int sizeBits;
        int tableSize;
        byte[] data;
    }

    private static final class HuffmanInfo {
        int bits;
        int mask;
        int xsize;
        int groups;
        int[] entropy;
        Huffman[][] trees;
        ColorCache cache;

        int group(int x, int y) {
            if (bits == 0 || entropy == null) {
                return 0;
            }
            int index = (y >> bits) * xsize + (x >> bits);
            if (index < 0 || index >= entropy.length) {
                return 0;
            }
            int value = entropy[index];
            return value < groups ? value : 0;
        }
    }

    private static final class ColorCache {
        private final int bits;
        private final int[] entries;

        ColorCache(int bits) {
            this.bits = bits;
            this.entries = new int[1 << bits];
        }

        void insert(int r, int g, int b, int a) {
            int packed = ((a & 0xff) << 24) | ((r & 0xff) << 16) | ((g & 0xff) << 8) | (b & 0xff);
            int index = (int) (((0x1e35a7bdl * (packed & 0xffffffffL)) & 0xffffffffL)
                    >>> (32 - bits));
            entries[index] = packed;
        }

        int lookup(int index) {
            return index >= 0 && index < entries.length ? entries[index] : 0;
        }
    }

    /** 规范 Huffman 解码表。 */
    private static final class Huffman {
        private final int single;
        private final int[] firstCode;
        private final int[] count;
        private final int[] offset;
        private final int[] symbols;
        private final int maxLength;

        private Huffman(int single, int[] firstCode, int[] count, int[] offset, int[] symbols,
                        int maxLength) {
            this.single = single;
            this.firstCode = firstCode;
            this.count = count;
            this.offset = offset;
            this.symbols = symbols;
            this.maxLength = maxLength;
        }

        static Huffman single(int symbol) {
            return new Huffman(symbol, null, null, null, null, 0);
        }

        static Huffman pair(int zero, int one) {
            int maxBits = 8;
            int[] firstCode = new int[maxBits + 1];
            int[] count = new int[maxBits + 1];
            int[] offset = new int[maxBits + 1];
            count[1] = 2;
            return new Huffman(-1, firstCode, count, offset, new int[]{zero, one}, 1);
        }

        static Huffman build(int[] lengths) throws IOException {
            int[] hist = new int[16];
            int numSymbols = 0;
            for (int length : lengths) {
                if (length > 0) {
                    if (length > 15) {
                        throw new IOException("code too long");
                    }
                    hist[length]++;
                    numSymbols++;
                }
            }
            if (numSymbols == 0) {
                throw new IOException("empty huffman code");
            }
            if (numSymbols == 1) {
                for (int i = 0; i < lengths.length; i++) {
                    if (lengths[i] > 0) {
                        return single(i);
                    }
                }
            }
            int maxLength = 15;
            while (maxLength > 0 && hist[maxLength] == 0) {
                maxLength--;
            }
            int[] firstCode = new int[maxLength + 1];
            int[] count = new int[maxLength + 1];
            int[] offset = new int[maxLength + 1];
            int code = 0;
            int total = 0;
            for (int len = 1; len <= maxLength; len++) {
                count[len] = hist[len];
                offset[len] = total;
                firstCode[len] = code;
                code = (code + hist[len]) << 1;
                total += hist[len];
            }
            if (code != (2 << maxLength)) {
                throw new IOException("incomplete huffman code");
            }
            int[] symbols = new int[total];
            int index = 0;
            for (int len = 1; len <= maxLength; len++) {
                for (int sym = 0; sym < lengths.length; sym++) {
                    if (lengths[sym] == len) {
                        symbols[index++] = sym;
                    }
                }
            }
            return new Huffman(-1, firstCode, count, offset, symbols, maxLength);
        }

        int read(Decoder decoder) throws IOException {
            if (single >= 0) {
                return single;
            }
            int code = 0;
            for (int len = 1; len <= maxLength; len++) {
                code = (code << 1) | decoder.readBits(1);
                int delta = code - firstCode[len];
                if (delta >= 0 && delta < count[len]) {
                    return symbols[offset[len] + delta];
                }
            }
            throw new IOException("bad huffman symbol");
        }
    }
}
