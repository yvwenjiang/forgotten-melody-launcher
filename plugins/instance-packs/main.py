# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""整合包与实例快照：把核心快照/导出/升级能力做成可安装的跨界面插件。"""

from plugin_ipc import PluginIPC, PluginError
from melody.plugin_ui import PluginUI

HOSTS = ("desktop", "retro", "web", "tui")


class InstancePacks:
    def __init__(self):
        self.ipc = PluginIPC()
        self.ui = PluginUI(self.ipc)
        self.notice = "整合包与实例快照已就绪。"
        self.version_id = ""
        self.snapshots = []
        self.counts = {}
        self.last_export = ""
        self.last_preview = ""
        self.ipc.on_initialize = self.initialize

    def initialize(self, _params):
        self.ui.button("snapshot-create", "创建实例快照", self.create_snapshot, targets=HOSTS)
        self.ui.button("snapshot-restore", "恢复最新快照", self.restore_latest, targets=HOSTS)
        self.ui.button("pack-export", "导出当前整合包", self.export_pack, targets=HOSTS)
        self.ui.button("pack-preview", "预览已登记升级包", self.preview_upgrade, targets=HOSTS)
        self.ui.button("pack-upgrade", "应用已登记升级包", self.upgrade_pack, targets=HOSTS)
        self.ui.page("guide", "使用说明", self.help_text(), targets=HOSTS)
        self.refresh()
        self.ipc.log("整合包与实例快照插件已载入")

    @staticmethod
    def help_text():
        return (
            "整合包与实例快照\n\n"
            "本插件调用启动器核心的实例快照、整合包导出与原地升级能力。\n"
            "快照默认只保存模组、配置与核心选项，不包含存档/日志；"
            "恢复前会自动创建回滚前快照。\n"
            "升级预览和原地升级会读取插件数据中的 upgrade_path（整合包文件路径）；"
            "原地升级自动创建升级前快照，失败时自动回滚。\n"
            "存档由启动器保护，整合包升级不会写入或覆盖 saves/。"
        )

    def current_instance(self):
        info = self.ipc.call("core.info", {}) or {}
        version_id = str(info.get("versionId") or "")
        if not version_id:
            raise RuntimeError("启动器当前没有选中版本")
        return version_id

    def refresh(self):
        try:
            self.version_id = self.current_instance()
            listed = self.ipc.call("snapshot.list", {"versionId": self.version_id}) or {}
            self.snapshots = listed.get("items") or []
            self.counts = self.ipc.call("content.counts", {"versionId": self.version_id}) or {}
        except Exception as exc:
            self.notice = "刷新失败：%s" % str(exc)[:160]
        self.publish()

    def publish(self):
        self.ui.page("overview", "整合包与实例快照", self.render(), targets=HOSTS)

    def render(self):
        lines = ["整合包与实例快照", "", self.notice, ""]
        lines.append("当前实例：%s" % (self.version_id or "（未选择）"))
        lines.append("内容统计：模组 %s · 资源包 %s · 光影 %s · 存档 %s" % (
            self.counts.get("mod", 0), self.counts.get("resourcepack", 0),
            self.counts.get("shader", 0), self.counts.get("world", 0)))
        if self.last_export:
            lines.append("最近导出：" + self.last_export)
        if self.last_preview:
            lines.append("升级预览：" + self.last_preview)
        lines.extend(["", "实例快照（最新在前，最多显示 6 个）："])
        if not self.snapshots:
            lines.append("尚无快照。点击「创建实例快照」保存当前模组与配置。")
        for row in self.snapshots[:6]:
            lines.append("- %s · %s · %s 个文件 · %s" % (
                row.get("id", ""), row.get("label", ""), row.get("files", 0),
                row.get("createdAt", "")[:19]))
        lines.extend([
            "",
            "按钮：创建实例快照 · 恢复最新快照 · 导出当前整合包 · 预览/应用已登记升级包",
            "升级包路径登记键：upgrade_path（插件私有数据）；快照不含存档。"
        ])
        return "\n".join(lines)[:1900]

    def run_action(self, fn):
        try:
            fn()
        except (PluginError, Exception) as exc:
            self.notice = "操作失败：%s" % str(exc)[:180]
            self.ipc.log(self.notice)
        self.refresh()

    def create_snapshot(self, _event):
        def action():
            result = self.ipc.call("snapshot.create", {
                "versionId": self.version_id, "label": "插件快照"
            }) or {}
            self.notice = "已创建快照：%s" % result.get("id", "")
        self.run_action(action)

    def restore_latest(self, _event):
        def action():
            if not self.snapshots:
                raise RuntimeError("还没有可恢复的快照")
            target = self.snapshots[0].get("id", "")
            result = self.ipc.call("snapshot.restore", {
                "versionId": self.version_id, "snapshotId": target
            }) or {}
            pre = (result.get("preRollback") or {}).get("id", "")
            self.notice = "已恢复快照 %s；回滚前快照：%s" % (target, pre)
        self.run_action(action)

    def export_pack(self, _event):
        def action():
            result = self.ipc.call("modpack.export", {
                "versionId": self.version_id
            }) or {}
            self.last_export = str(result.get("file") or "")
            self.notice = "已导出整合包：%s" % self.last_export
        self.run_action(action)

    def registered_pack(self):
        path = str(self.ipc.read_data("upgrade_path", "") or "").strip()
        if not path:
            raise RuntimeError("请先在插件数据 upgrade_path 中登记整合包文件路径")
        return path

    def preview_upgrade(self, _event):
        def action():
            path = self.registered_pack()
            result = self.ipc.call("modpack.previewUpgrade", {
                "versionId": self.version_id, "path": path
            }) or {}
            if result.get("canApply"):
                self.last_preview = "可原地升级：新增 %s · 修改 %s · 删除 %s" % (
                    len(result.get("added") or []), len(result.get("changed") or []),
                    len(result.get("removed") or []))
            else:
                self.last_preview = "版本/加载器不一致，不能原地升级"
            self.notice = self.last_preview
        self.run_action(action)

    def upgrade_pack(self, _event):
        def action():
            path = self.registered_pack()
            preview = self.ipc.call("modpack.previewUpgrade", {
                "versionId": self.version_id, "path": path
            }) or {}
            if not preview.get("canApply", False):
                raise RuntimeError("预览显示版本或加载器不一致，拒绝原地升级")
            result = self.ipc.call("modpack.upgrade", {
                "versionId": self.version_id, "path": path
            }) or {}
            self.notice = "升级完成，升级前快照：%s" % result.get("snapshotId", "")
        self.run_action(action)


def main():
    app = InstancePacks()
    app.ipc.start()
    app.ipc.wait_initialized()
    app.ipc.loop()


if __name__ == "__main__":
    main()
