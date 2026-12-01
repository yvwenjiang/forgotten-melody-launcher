/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

package com.forgottenmelody.util;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * 原版素材（图标 / 皮肤 / 横幅）的封装格式。
 *
 * <h2>这不是“加密保护”，请如实理解</h2>
 *
 * <p>本类把从原版「忘却的旋律」里提取的美术资源封进一个带校验的二进制容器，
 * 目的<b>不是</b>防止别人读取——口令就写在本文件里，反编译或直接调用
 * {@code decrypt} 就能还原。真正的目的是<b>不再以「可直接双击打开的美术资源」
 * 形式再分发</b>：仓库里只存在无法被图片查看器、图床、素材网站直接抓取和
 * 二次收录的字节流。
 *
 * <p>这些素材的版权属于原版作者，<b>不在本项目的 LGPL-3.0 授权范围内</b>
 * （见 {@code NOTICE}）。本项目开源的是代码；素材只是「为了视觉一致性而
 * 复用」的第三方内容，重制版无权替原作者再授权。谁需要干净的分发物，
 * 可以把 {@code assets/encrypted/} 整个删掉——启动器有程序化生成的渐变
 * 兜底背景（见 {@code ui/Backgrounds.gradient()}），界面不会黑屏。
 *
 * <h2>格式</h2>
 *
 * <pre>
 *   magic  4 字节  "FMA1"
 *   iv    12 字节  SecureRandom，每次封装都不同
 *   密文  N 字节   AES-128-GCM，尾部含 16 字节认证标签
 * </pre>
 *
 * <p>口令经 SHA-256 取前 16 字节当密钥（没上 PBKDF2：口令本来就是公开的，
 * 拉伸迭代只会让每次启动多花几百毫秒解图）。
 *
 * <p>输入不含 {@code FMA1} 魔数时，{@link #decrypt(byte[])} <b>原样返回</b>。
 * 这条规则很重要：玩家自己放一张 {@code bgskin.jpg} 到 jar 目录下仍然能用，
 * 不需要先封装。
 */
public final class AssetCipher {

    /** 容器魔数；同时用来判断“这段字节是不是被封装过”。 */
    private static final byte[] MAGIC = {'F', 'M', 'A', '1'};

    /** IV 长度（GCM 推荐 12 字节）。 */
    private static final int IV_LENGTH = 12;

    /**
     * 口令。故意写在源码里——见类注释：这是“不再以裸美术资源再分发”的标记，
     * 不是安全边界。改这个常量会让所有 {@code .enc} 资源失效，需要重新封装。
     */
    private static final String PASSPHRASE =
            "forgotten-melody/asset-container/v1 :: 素材版权属原作者，不适用 LGPL";

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int TAG_BITS = 128;

    private AssetCipher() {
    }

    /** 这段字节是否是被本类封装过的容器。 */
    public static boolean isSealed(byte[] data) {
        if (data == null || data.length < MAGIC.length + IV_LENGTH + 16) {
            return false;
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (data[i] != MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    /** 封装。 */
    public static byte[] seal(byte[] plain) {
        if (plain == null) {
            throw new IllegalArgumentException("plain == null");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] body = cipher.doFinal(plain);
            ByteArrayOutputStream out = new ByteArrayOutputStream(MAGIC.length + IV_LENGTH + body.length);
            out.write(MAGIC);
            out.write(iv);
            out.write(body);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("封装素材失败：" + e, e);
        }
    }

    /**
     * 解封。没有 {@code FMA1} 魔数时原样返回（兼容玩家自备的普通图片）。
     *
     * @throws IllegalStateException 魔数正确但认证失败（文件被截断/篡改）
     */
    public static byte[] open(byte[] data) {
        if (!isSealed(data)) {
            return data;
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(TAG_BITS, data, MAGIC.length, IV_LENGTH));
            return cipher.doFinal(data, MAGIC.length + IV_LENGTH,
                    data.length - MAGIC.length - IV_LENGTH);
        } catch (Exception e) {
            throw new IllegalStateException("素材解封失败（文件可能被截断）：" + e, e);
        }
    }

    /** 别名，语义更贴近调用方（图片解码路径）。 */
    public static byte[] decrypt(byte[] data) {
        return open(data);
    }

    private static SecretKeySpec key() throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(PASSPHRASE.getBytes("UTF-8"));
        byte[] raw = Arrays.copyOf(digest, 16);
        Arrays.fill(digest, (byte) 0);
        return new SecretKeySpec(raw, "AES");
    }

    /**
     * 命令行：{@code AssetCipher seal|open <输入> <输出>}。
     *
     * <p>构建脚本用它把 {@code assets/encrypted/mclauncher.ico.enc} 还原成
     * Launch4j 需要的临时 ico（落在 {@code build/} 里，不入库）。
     */
    public static void main(String[] args) {
        if (args.length != 3) {
            System.out.println("用法：AssetCipher seal|open <输入> <输出>");
            System.exit(2);
        }
        try {
            byte[] in = Files.readAllBytes(new File(args[1]).toPath());
            byte[] out = "seal".equals(args[0]) ? seal(in) : open(in);
            File target = new File(args[2]);
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new java.io.IOException("无法创建目录：" + parent);
            }
            OutputStream stream = new FileOutputStream(target);
            try {
                stream.write(out);
            } finally {
                stream.close();
            }
            System.out.println((args[0].equals("seal") ? "已封装 " : "已还原 ")
                    + in.length + " → " + out.length + " 字节：" + target.getName());
        } catch (Exception e) {
            System.err.println("失败：" + e);
            System.exit(1);
        }
    }
}
