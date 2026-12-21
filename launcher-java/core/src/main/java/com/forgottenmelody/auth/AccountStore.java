/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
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
 * <p>文件为简单 JSON（零依赖解析器 {@link Json}），不保存任何密码；微软 OAuth
 * refresh token 与 Minecraft 会话令牌保存在当前用户私有目录，所有方法在内部同步。
 */
public final class AccountStore {

    private static final String FILE_NAME = "accounts.json";

    private final File file;
    private final List<Account> accounts = new ArrayList<Account>();
    private String selectedKey = "";   // "type/name"

    public AccountStore() {
        // 跟着 Paths.root() 走（-Dmelody.home / FM_HOME）；账号文件不能落在别的目录
        this.file = new File(com.forgottenmelody.mc.Paths.root(), FILE_NAME);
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
                    account.microsoftRefreshToken = Json.str(m.get("refreshToken"), "");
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

    /** 更新同一身份的账号而不改变当前选中账号。 */
    public synchronized void update(Account account) {
        if (account == null) return;
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).sameIdentity(account)) {
                accounts.set(i, account);
                save();
                return;
            }
        }
        accounts.add(account);
        save();
    }

    /** 更新账号并显式传播持久化失败；用于 OAuth refresh-token 轮换。 */
    public synchronized void updateOrThrow(Account account) throws IOException {
        if (account == null) return;
        int index = -1;
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).sameIdentity(account)) { index = i; break; }
        }
        Account previous = index < 0 ? null : accounts.get(index);
        if (index < 0) {
            accounts.add(account);
            index = accounts.size() - 1;
        } else {
            accounts.set(index, account);
        }
        try {
            com.forgottenmelody.util.Secrets.writePrivate(file, toJson());
        } catch (IOException e) {
            if (previous == null) accounts.remove(index);
            else accounts.set(index, previous);
            throw e;
        }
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
    public synchronized void save() {
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        try {
            // 临时文件先以私有权限创建，再原子替换，避免令牌短暂暴露给同机其他用户。
            com.forgottenmelody.util.Secrets.writePrivate(file, toJson());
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
                    .append("\",\"server\":\"").append(esc(a.server))
                    .append("\",\"refreshToken\":\"").append(esc(a.microsoftRefreshToken)).append("\"}");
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
