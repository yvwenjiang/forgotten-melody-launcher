/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

package com.forgottenmelody.auth;

import com.forgottenmelody.util.Json;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 账号仓库：把正版 / 离线账号持久化到 {@code ~/.forgotten-melody/accounts.json}。
 *
 * <p>文件为简单 JSON（零依赖解析器 {@link Json}），不保存任何密码；正版账号
 * 仅保存 Minecraft 服务令牌。所有方法在内部同步，可从任意线程调用。
 */
public final class AccountStore {

    private static final String DIR_NAME = ".forgotten-melody";
    private static final String FILE_NAME = "accounts.json";

    private final File file;
    private final List<Account> accounts = new ArrayList<Account>();
    private String selectedKey = "";   // "type/name"

    public AccountStore() {
        File dir = new File(System.getProperty("user.home"), DIR_NAME);
        this.file = new File(dir, FILE_NAME);
        load();
    }

    private synchronized void load() {
        accounts.clear();
        selectedKey = "";
        if (!file.isFile()) {
            return;
        }
        try {
            String text = readFile(file);
            Map<String, Object> root = Json.obj(Json.parse(text));
            if (root == null) {
                return;
            }
            selectedKey = Json.str(root.get("selected"), "");
            List<Object> list = Json.list(root.get("accounts"));
            if (list != null) {
                for (Object o : list) {
                    Map<String, Object> m = Json.obj(o);
                    if (m == null) {
                        continue;
                    }
                    String type = Json.str(m.get("type"), "offline");
                    String name = Json.str(m.get("name"), "");
                    if (name.isEmpty()) {
                        continue;
                    }
                    String uuid = Json.str(m.get("uuid"), "");
                    String token = Json.str(m.get("token"), "");
                    Account account = new Account(Account.Type.from(type), name, uuid, token);
                    account.xuid = Json.str(m.get("xuid"), "");
                    account.clientId = Json.str(m.get("clientId"), "");
                    account.server = Json.str(m.get("server"), "");
                    accounts.add(account);
                }
            }
        } catch (Exception ignored) {
            // 账号文件损坏时回退为空账号列表，不影响启动。
        }
    }

    public synchronized List<Account> all() {
        return new ArrayList<Account>(accounts);
    }

    /** 当前选中的账号；无账号或选中项已删除时返回 null。 */
    public synchronized Account selected() {
        Account a = findByKey(selectedKey);
        if (a != null) {
            return a;
        }
        return accounts.isEmpty() ? null : accounts.get(0);
    }

    /** 选中账号并持久化。 */
    public synchronized void select(Account account) {
        if (account == null) {
            return;
        }
        selectedKey = keyOf(account);
        save();
    }

    /** 添加或更新账号（同类型同名视为更新），并自动选中。 */
    public synchronized void add(Account account) {
        if (account == null) {
            return;
        }
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).sameIdentity(account)) {
                accounts.set(i, account);
                selectedKey = keyOf(account);
                save();
                return;
            }
        }
        accounts.add(account);
        selectedKey = keyOf(account);
        save();
    }

    /** 删除账号；若删除的是当前选中项，则回退到第一个剩余账号。 */
    public synchronized void remove(Account account) {
        if (account == null) {
            return;
        }
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).sameIdentity(account)) {
                accounts.remove(i);
                break;
            }
        }
        if (findByKey(selectedKey) == null) {
            selectedKey = accounts.isEmpty() ? "" : keyOf(accounts.get(0));
        }
        save();
    }

    private Account findByKey(String key) {
        for (Account a : accounts) {
            if (keyOf(a).equals(key)) {
                return a;
            }
        }
        return null;
    }

    private static String keyOf(Account a) {
        return a.type.id() + "/" + a.name;
    }

    /** 立即写盘（切换当前账号等操作后调用）。 */
    /**
     * 把账号文件收紧到「只有自己能读」。
     *
     * <p>这个文件里存的是正版 accessToken / refreshToken，默认 umask（常见 022）
     * 会写成 0644——同机器上的其他用户能直接读走。令牌能换皮肤也能进服务器，
     * 所以必须 0600；目录 0700 同理。
     *
     * <p>Windows 不支持 POSIX 权限，这里静默跳过（ACL 由用户目录继承决定）。
     */
    private static void restrictPermissions(File file) {
        try {
            java.nio.file.Path path = file.toPath();
            if (!file.toPath().getFileSystem().supportedFileAttributeViews().contains("posix")) {
                return;
            }
            java.util.Set<java.nio.file.attribute.PosixFilePermission> ownerOnly =
                    java.util.EnumSet.of(
                            java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                            java.nio.file.attribute.PosixFilePermission.OWNER_WRITE);
            java.nio.file.Files.setPosixFilePermissions(path, ownerOnly);
            java.nio.file.Path dir = path.getParent();
            if (dir != null) {
                java.nio.file.Files.setPosixFilePermissions(dir, java.util.EnumSet.of(
                        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
            }
        } catch (Exception ignored) {
            // 权限设置失败不该影响登录本身。
        }
    }

    public synchronized void save() {
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        try {
            // 原子写：账号/令牌写一半崩溃也不会把账号文件弄坏
            com.forgottenmelody.util.Text.write(file, toJson());
            restrictPermissions(file);
        } catch (IOException ignored) {
            // 写账号文件失败不影响主流程。
        }
    }

    private String toJson() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"selected\":\"").append(esc(selectedKey)).append("\",\"accounts\":[");
        for (int i = 0; i < accounts.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            Account a = accounts.get(i);
            sb.append("{\"type\":\"").append(a.type.id())
                    .append("\",\"name\":\"").append(esc(a.name))
                    .append("\",\"uuid\":\"").append(esc(a.uuid))
                    .append("\",\"token\":\"").append(esc(a.accessToken))
                    .append("\",\"xuid\":\"").append(esc(a.xuid))
                    .append("\",\"clientId\":\"").append(esc(a.clientId))
                    .append("\",\"server\":\"").append(esc(a.server)).append("\"}");
        }
        return sb.append("]}").toString();
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String readFile(File f) throws IOException {
        String text = com.forgottenmelody.util.Text.readOrNull(f);
        if (text != null) {
            return text;
        }
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
        try {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } finally {
            reader.close();
        }
    }
}
