# -*- coding: utf-8 -*-
"""配置 / 账户 / 实例 持久化"""
import os
import time
import uuid as _uuid

from .util import (read_json, write_json, CONFIG_FILE, GAME_ROOT, INSTANCE_ROOT,
                   ensure_dir, auto_memory, total_memory_mb, safe_name)

# 内置的微软登录 Client ID（设备码流，公开客户端）。
# 老的 00000000402b5328 已被微软下线（AADSTS700016），这里换成目前仍可用的公共 ID。
DEFAULT_MS_CLIENT_ID = "fe72edc2-3a6f-4280-90e8-e2beb64ce7e1"
DEAD_MS_CLIENT_IDS = {"00000000402b5328", ""}
# Voxel Launcher 项目方自己的 CurseForge API Key（单独文件，不进源码包）。
# 所有用户零配置即可直连官方 API；不要用别家启动器的 key。
try:
    from ._cf_key import CF_API_KEY as DEFAULT_CF_API_KEY
except Exception:
    try:
        from _cf_key import CF_API_KEY as DEFAULT_CF_API_KEY
    except Exception:
        DEFAULT_CF_API_KEY = ""

DEFAULT_SETTINGS = {
    "downloadSource": "auto",      # auto | official | mirror
    "cfApiKey": DEFAULT_CF_API_KEY,
    "theme": "light",              # 仅浅色；深色模式已移除
    "accentColor": "#0068d6",      # 启动器主题色（默认 PCL2 式亮蓝，设置里可自选）
    "backgroundImage": True,
    "bgStyle": "minimal",          # minimal 简约渐变（默认）| scene 月夜湖畔 | custom 自定义图片 | off 关闭
    "translateEnabled": True,              # light | dark
    "autoMemory": True,
    "defaultMemoryMB": None,       # None -> 自动
    "jvmArgs": "-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:G1NewSizePercent=20 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20",
    "closeLauncherOnGame": False,
    "showSnapshot": False,
    "show3dChar": False,
    "bgImage": "",                 # 自定义背景图地址（空 = 用内置背景）
    "lastInstance": None,
    "msClientId": DEFAULT_MS_CLIENT_ID,
    "concurrentDownloads": 24,
    "firstRun": True,
    "autoGameLang": True,       # 启动前把游戏语言设为简体中文（每个游戏目录只写一次，可关）
}

DEFAULT_CONFIG = {
    "settings": DEFAULT_SETTINGS,
    "accounts": [],
    "currentAccount": None,
    "instances": [],
    "favorites": [],
}


class Config:
    def __init__(self):
        self.data = read_json(CONFIG_FILE, None) or {}
        self._normalize()

    def reload(self):
        """数据目录切换后，重新读新位置的配置（旧配置未迁移时保留当前内存里的实例列表）"""
        try:
            new = read_json(CONFIG_FILE, None)
        except Exception:
            new = None
        if new:
            self.data = new
        elif not (self.data.get("instances") or self.data.get("accounts")):
            self.data = {}
        self._normalize()
        return self.data

    def _normalize(self):
        d = self.data
        s = d.get("settings") or {}
        merged = dict(DEFAULT_SETTINGS)
        merged.update({k: v for k, v in s.items() if v is not None or k in ("defaultMemoryMB", "lastInstance")})
        # 已失效的内置 Client ID → 自动换成可用的（用户自己填的不动）
        if str(merged.get("msClientId") or "").strip().lower() in DEAD_MS_CLIENT_IDS:
            merged["msClientId"] = DEFAULT_MS_CLIENT_ID
        # 背景样式迁移：老配置没有 bgStyle 时，按旧的 backgroundImage / bgImage 推断，
        # 避免把老用户关掉的背景又打开（DEFAULT 补的 minimal 会掩盖旧的 false）
        if "bgStyle" not in s and ("backgroundImage" in s or "bgImage" in s):
            if s.get("backgroundImage") is False:
                merged["bgStyle"] = "off"
            elif s.get("bgImage"):
                merged["bgStyle"] = "custom"
            else:
                merged["bgStyle"] = "minimal"   # 本次升级默认简约渐变（夜景仍可在设置里切回）
        # 主题默认深色：老配置若仍是 light（多半是旧默认值），迁移到 dark。
        # 只迁移一次并打标记，之后用户手动切回浅色不会被反复覆盖。
        if not s.get("_themeDarkMigrated"):
            if s.get("theme") == "light":
                merged["theme"] = "dark"
            merged["_themeDarkMigrated"] = True
        d["settings"] = merged
        d.setdefault("accounts", [])
        d.setdefault("instances", [])
        d.setdefault("favorites", [])
        d.setdefault("currentAccount", None)
        self.data = d

    def save(self):
        # 写前备份一份，万一配置被覆盖还能找回实例列表
        try:
            if os.path.isfile(CONFIG_FILE):
                import shutil as _sh
                _sh.copyfile(CONFIG_FILE, CONFIG_FILE + ".bak")
        except Exception:
            pass
        write_json(CONFIG_FILE, self.data)

    # ---------- settings ----------
    @property
    def settings(self):
        return self.data["settings"]

    def set_settings(self, patch: dict):
        self.settings.update(patch or {})
        # 内存是全局预设：一改就同步到所有已有实例，而不是只影响新建的实例。
        # 启动游戏读的是实例自己的 memoryMB/autoMemory（launch.build_context），
        # 不同步的话顶栏改了值、老实例启动仍用旧值，界面就会出现
        # 「顶栏 16G、实例 9G」这种自相矛盾的分裂。
        if "autoMemory" in (patch or {}) or "defaultMemoryMB" in (patch or {}):
            if self.settings.get("autoMemory", True):
                mem_mb, inst_auto = None, True
            else:
                total, _ = total_memory_mb()
                mem_mb = self.settings.get("defaultMemoryMB") or auto_memory(total)
                inst_auto = False
            for inst in self.data.get("instances", []):
                inst["memoryMB"] = mem_mb
                inst["autoMemory"] = inst_auto
        self.save()
        return self.settings

    # ---------- accounts ----------
    @property
    def accounts(self):
        return self.data["accounts"]

    def add_account(self, acc):
        self.data["accounts"] = [a for a in self.accounts if a.get("id") != acc.get("id")]
        self.data["accounts"].append(acc)
        if not self.data.get("currentAccount"):
            self.data["currentAccount"] = acc["id"]
        self.save()
        return acc

    def get_account(self, aid=None):
        aid = aid or self.data.get("currentAccount")
        for a in self.accounts:
            if a.get("id") == aid:
                return a
        return None

    def set_current_account(self, aid):
        self.data["currentAccount"] = aid
        self.save()

    def remove_account(self, aid):
        self.data["accounts"] = [a for a in self.accounts if a.get("id") != aid]
        if self.data.get("currentAccount") == aid:
            self.data["currentAccount"] = self.accounts[0]["id"] if self.accounts else None
        self.save()

    def update_account(self, acc):
        for i, a in enumerate(self.accounts):
            if a.get("id") == acc.get("id"):
                self.data["accounts"][i] = acc
                break
        self.save()

    # ---------- instances ----------
    @property
    def instances(self):
        return self.data["instances"]

    def get_instance(self, iid):
        for it in self.instances:
            if it.get("id") == iid:
                return it
        return None

    def create_instance(self, name, mc_version, loader="vanilla", loader_version=None, game_dir=None):
        iid = _uuid.uuid4().hex[:12]
        base_name = safe_name(name, "实例")
        inst_dir = game_dir or os.path.join(INSTANCE_ROOT, base_name)
        # 同名目录去重
        if not game_dir:
            i = 2
            while os.path.isdir(inst_dir) and any(x.get("gameDir") == inst_dir for x in self.instances):
                inst_dir = os.path.join(INSTANCE_ROOT, "%s-%d" % (base_name, i))
                i += 1
        ensure_dir(inst_dir)
        for sub in ("mods", "resourcepacks", "shaderpacks", "saves", "config", "screenshots", "logs"):
            ensure_dir(os.path.join(inst_dir, sub))
        total, _ = total_memory_mb()
        inst = {
            "id": iid,
            "name": base_name,
            "mcVersion": mc_version,
            "loader": loader or "vanilla",
            "loaderVersion": loader_version,
            "gameDir": inst_dir,
            "javaPath": None,
            # 手动模式优先用全局预设内存（defaultMemoryMB），没设过再退回自动推荐值
            "memoryMB": None if self.settings.get("autoMemory") else (
                self.settings.get("defaultMemoryMB") or auto_memory(total)),
            "autoMemory": self.settings.get("autoMemory", True),
            "extraJvmArgs": "",
            "icon": None,
            "createdAt": int(time.time()),
            "lastPlayed": None,
            "playTime": 0,
            "versionId": mc_version,   # 实际启动用的 versions/<id>
        }
        self.data["instances"].append(inst)
        self.save()
        return inst

    def update_instance(self, iid, patch):
        inst = self.get_instance(iid)
        if not inst:
            return None
        inst.update(patch or {})
        self.save()
        return inst

    @staticmethod
    def _under(parent, child):
        """child 是否真的在 parent 里面（按目录边界比较，不用裸字符串前缀）"""
        try:
            p = os.path.abspath(parent).rstrip("\\/") + os.sep
            c = os.path.abspath(child).rstrip("\\/") + os.sep
            return c.startswith(p) and c != p
        except Exception:
            return False

    def delete_targets(self, inst):
        """删除实例时「删文件」到底删哪个目录。返回 (mode, path)

        mode = "instance"：启动器自己建的实例目录（整个删）
               "version" ：外部目录里这个版本自己的那部分（只删它）
               ""        ：文件不能删（只移除记录）
        """
        inst = inst or {}
        gd = inst.get("gameDir") or ""
        vid = (inst.get("versionId") or "").strip()
        if not gd or not os.path.isdir(gd):
            return "", ""
        gda = os.path.abspath(gd)
        gda_c = gda.rstrip("\\/")

        # 0) 兜底：盘符根目录 / 启动器根目录 / 共享游戏根目录 / 实例根目录，禁止整个删
        try:
            base = os.path.dirname(os.path.abspath(INSTANCE_ROOT).rstrip("\\/"))
            blocked = {os.path.abspath(x).rstrip("\\/") for x in
                       (INSTANCE_ROOT, GAME_ROOT, base) if x}
            _drive, rest = os.path.splitdrive(gda_c)
            whole_ok = rest not in ("", "\\", "/") and gda_c not in blocked
        except Exception:
            whole_ok = False

        # 1) 启动器自己的实例目录：整个删
        if whole_ok and self._under(INSTANCE_ROOT, gda):
            return "instance", gda

        # 2) 外部目录：优先只删这个版本自己的子目录 versions/<版本名>
        vroot = os.path.join(gda, "versions")
        if vid and os.path.isdir(vroot):
            vdir = os.path.join(vroot, vid)
            if os.path.isdir(vdir) and self._under(vroot, vdir):
                return "version", vdir
            return "", ""          # 共享 .minecraft 但不认识这个版本 → 不动文件

        # 3) 没有 versions 结构：这个目录本身就是某个版本的独立文件夹
        if whole_ok:
            return "version", gda
        return "", ""

    def delete_preview(self, iid):
        """给前端看的：删除这个实例时，哪些文件可以删"""
        inst = self.get_instance(iid)
        if not inst:
            return None
        mode, path = self.delete_targets(inst)
        return {
            "instanceId": iid,
            "name": inst.get("name"),
            "gameDir": inst.get("gameDir") or "",
            "versionId": inst.get("versionId") or "",
            "mode": mode,
            "deletePath": path,
        }

    def delete_instance(self, iid, delete_files=False, delete_game_dir=False):
        inst = self.get_instance(iid)
        if not inst:
            return False
        self.data["instances"] = [x for x in self.instances if x.get("id") != iid]
        if self.data.get("settings", {}).get("lastInstance") == iid:
            self.data["settings"]["lastInstance"] = None
        self.save()
        if delete_files or delete_game_dir:
            import shutil
            mode, path = self.delete_targets(inst)
            try:
                if mode == "instance" and (delete_files or delete_game_dir):
                    # 启动器自己的实例目录：整个删
                    shutil.rmtree(path, ignore_errors=True)
                elif mode == "version" and delete_game_dir:
                    # 外部目录：只删这个版本自己的文件夹，绝不碰同目录的其它版本
                    shutil.rmtree(path, ignore_errors=True)
            except Exception:
                pass
        return True

    # ---------- 收藏 ----------
    @property
    def favorites(self):
        return self.data.setdefault("favorites", [])

    @staticmethod
    def fav_key(source, pid):
        return "%s:%s" % (source, pid)

    def is_favorite(self, source, pid):
        k = self.fav_key(source, pid)
        return any(f.get("key") == k for f in self.favorites)

    def add_favorite(self, item):
        k = self.fav_key(item.get("source"), item.get("id"))
        if self.is_favorite(item.get("source"), item.get("id")):
            return False
        self.favorites.insert(0, {
            "key": k,
            "source": item.get("source"),
            "id": str(item.get("id")),
            "name": item.get("name"),
            "summary": item.get("summary"),
            "icon": item.get("icon"),
            "iconLocal": item.get("iconLocal") or "",
            "projectType": item.get("projectType") or "mod",
            "downloads": item.get("downloads") or 0,
            "loaders": item.get("loaders") or [],
            "versions": (item.get("versions") or [])[:12],
            "addedAt": int(time.time()),
        })
        if len(self.favorites) > 500:
            del self.favorites[500:]
        self.save()
        return True

    def update_favorite(self, item):
        """项目更新后刷新收藏里的名称 / 简介 / 图标（只更新已存在的项）"""
        k = self.fav_key(item.get("source"), item.get("id"))
        for f in self.favorites:
            if f.get("key") != k:
                continue
            changed = False
            for key in ("name", "summary", "icon", "iconLocal", "projectType"):
                v = item.get(key)
                if v and f.get(key) != v:
                    f[key] = v
                    changed = True
            if changed:
                self.save()
            return True
        return False

    def remove_favorite(self, source=None, pid=None, key=None):
        k = key or self.fav_key(source, pid)
        before = len(self.favorites)
        self.data["favorites"] = [f for f in self.favorites if f.get("key") != k]
        self.save()
        return len(self.data["favorites"]) != before
