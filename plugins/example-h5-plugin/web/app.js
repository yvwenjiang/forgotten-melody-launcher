/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

// 忘却的旋律 · H5 面板（示例插件的页面逻辑）
//
// 页面不直连启动器：所有请求都发给插件自己的 /api/*，
// 插件再用 JSON-RPC（stdio）把请求转给启动器核心。

const $ = (id) => document.getElementById(id);
let state = {
  versionId: "",
  versions: [],
  info: {},
  busy: false,
};

function setStatus(text, kind) {
  $("status").textContent = text;
  const dot = $("dot");
  dot.className = "dot" + (kind === "busy" ? " busy" : kind === "error" ? " error" : "");
}

async function api(path, options) {
  const response = await fetch(path, options);
  if (!response.ok) {
    let message = response.statusText;
    try {
      const payload = await response.json();
      message = payload.error || message;
    } catch (ignored) { /* 非 JSON 错误体 */ }
    throw new Error(message);
  }
  return response.json();
}

// ---------------------------------------------------------------- 渲染

function renderInfo(info) {
  state.info = info;
  $("version-line").textContent =
    `启动器 ${info.version || "?"} · ${info.channel || ""} · 账号 ${info.accounts ?? "?"} 个`;
  const pill = $("service-pill");
  pill.textContent = "核心：已连接";
  pill.className = "pill ok";
}

function renderVersions(payload) {
  const list = $("versions");
  state.versions = payload.items || [];
  $("version-count").textContent = `${state.versions.length} 个已安装`;
  list.innerHTML = "";
  if (state.versions.length === 0) {
    list.innerHTML = '<li class="empty">还没有安装任何版本，先到启动器里下载一个。</li>';
    return;
  }
  for (const item of state.versions) {
    const li = document.createElement("li");
    li.className = item.id === state.versionId ? "active" : "";
    const meta = [item.mcVersion, item.kind].filter(Boolean).join(" · ");
    li.innerHTML = `
      <div>
        <div class="item-title">${escapeHtml(item.id)}</div>
        <div class="item-sub">${escapeHtml(meta || "版本")}</div>
      </div>
      <span class="item-sub">${item.hasJar ? "完整" : "缺 jar"}</span>`;
    li.addEventListener("click", () => selectVersion(item.id));
    list.appendChild(li);
  }
}

function renderInstance(instance) {
  const title = $("instance-title");
  const sub = $("instance-sub");
  const chips = $("instance-chips");
  chips.innerHTML = "";
  if (!instance || !instance.instanceDir) {
    title.textContent = "选择一个版本";
    sub.textContent = "实例目录与模组数量会显示在这里";
    return;
  }
  title.textContent = instance.versionId || state.versionId;
  sub.textContent = instance.instanceDir;
  chips.appendChild(chip(`模组 ${instance.mods ?? 0}`));
  if (instance.damaged > 0) {
    chips.appendChild(chip(`缺失文件 ${instance.damaged}（建议检查）`, true));
  } else if (instance.damaged === 0) {
    chips.appendChild(chip("文件完整"));
  }
  if (instance.recorded) {
    chips.appendChild(chip("有安装记录"));
  }
}

function renderMods(payload) {
  const list = $("mods");
  const items = (payload && payload.items) || [];
  list.innerHTML = "";
  if (items.length === 0) {
    list.innerHTML = '<li class="empty">没有结果</li>';
    return;
  }
  for (const mod of items) {
    const li = document.createElement("li");
    li.innerHTML = `
      <div>
        <div class="item-title">${escapeHtml(mod.title || "")}</div>
        <div class="item-sub">${escapeHtml((mod.description || "").slice(0, 90))}</div>
      </div>
      <div class="item-right">
        <span class="item-sub">${formatCount(mod.downloads)}</span>
        <span class="chip">${mod.source === "curseforge" ? "CF" : "MR"}</span>
      </div>`;
    list.appendChild(li);
  }
}

function renderEvents(events) {
  if (!events.length) {
    return;
  }
  const list = $("events");
  for (const event of events) {
    const li = document.createElement("li");
    const data = event.data || {};
    const detail = data.log || data.status || data.file
      || (data.done != null ? `${data.done}/${data.total ?? "?"}` : "")
      || data.versionId || "";
    li.innerHTML = `<b>${escapeHtml(event.type || "")}</b><span>${escapeHtml(String(detail).slice(0, 120))}</span>`;
    list.prepend(li);
  }
  while (list.children.length > 40) {
    list.removeChild(list.lastChild);
  }
}

function chip(text, warn) {
  const span = document.createElement("span");
  span.className = "chip" + (warn ? " warn" : "");
  span.textContent = text;
  return span;
}

function escapeHtml(text) {
  return String(text).replace(/[&<>"']/g, (c) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  })[c]);
}

function formatCount(value) {
  const n = Number(value || 0);
  if (n >= 1e8) return (n / 1e8).toFixed(1) + " 亿";
  if (n >= 1e4) return (n / 1e4).toFixed(1) + " 万";
  return String(n);
}

// ---------------------------------------------------------------- 动作

async function loadAll() {
  setStatus("正在读取核心信息…", "busy");
  try {
    renderInfo(await api("/api/info"));
    renderVersions(await api("/api/versions"));
    const preferred = state.versionId || (state.versions[0] && state.versions[0].id) || "";
    if (preferred) {
      await selectVersion(preferred);
    }
    setStatus("就绪");
  } catch (error) {
    setStatus("连接启动器失败：" + error.message, "error");
    const pill = $("service-pill");
    pill.textContent = "核心：未连接";
    pill.className = "pill bad";
  }
}

async function selectVersion(versionId) {
  state.versionId = versionId;
  renderVersions({ items: state.versions });
  try {
    renderInstance(await api("/api/mods?versionId=" + encodeURIComponent(versionId)));
    setStatus("已选择 " + versionId);
  } catch (error) {
    setStatus("读取实例失败：" + error.message, "error");
  }
}

async function search() {
  const query = $("query").value.trim();
  if (!query) {
    return;
  }
  setStatus(`正在搜索「${query}」…`, "busy");
  try {
    const params = new URLSearchParams({ q: query, limit: "12" });
    const [mcVersion, loader] = parseVersion(state.versionId);
    if (mcVersion) params.set("mcVersion", mcVersion);
    if (loader) params.set("loader", loader);
    renderMods(await api("/api/search?" + params.toString()));
    setStatus("搜索完成");
  } catch (error) {
    setStatus("搜索失败：" + error.message, "error");
  }
}

/** 从版本 id 里猜 MC 版本与加载器：1.20.1-forge-47.4.10 → (1.20.1, forge) */
function parseVersion(id) {
  const match = /^(\d+\.\d+(?:\.\d+)?)(?:-(fabric|forge|neoforge|quilt))?/i.exec(id || "");
  if (!match) {
    return ["", ""];
  }
  return [match[1], (match[2] || "").toLowerCase()];
}

// ---------------------------------------------------------------- 轮询

async function pollEvents() {
  try {
    const payload = await api("/api/events");
    renderEvents(payload.events || []);
  } catch (ignored) { /* 面板关闭中 */ }
}

// ---------------------------------------------------------------- 绑定

$("refresh").addEventListener("click", loadAll);
$("search").addEventListener("click", search);
$("query").addEventListener("keydown", (e) => { if (e.key === "Enter") search(); });
$("play").addEventListener("click", async () => {
  if (!state.versionId) {
    setStatus("先选一个版本", "error");
    return;
  }
  setStatus("正在生成启动计划…", "busy");
  try {
    const plan = await api("/api/launch", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ versionId: state.versionId }),
    });
    setStatus(`启动计划就绪：Java ${plan.javaPath || "自动"} · 内存 ${plan.memoryMB} MB`);
    renderEvents([{ type: "launch.plan", data: plan }]);
  } catch (error) {
    setStatus("生成计划失败：" + error.message, "error");
  }
});
$("verify").addEventListener("click", () => {
  if (!state.versionId) return;
  selectVersion(state.versionId);
});
$("close-page").addEventListener("click", async () => {
  try { await api("/api/shutdown"); } catch (ignored) { /* 服务已关闭 */ }
  document.body.innerHTML =
    '<div style="display:grid;place-items:center;height:100%;color:#98a1b3;font:14px system-ui">面板已关闭，可以关掉这个标签页了。</div>';
});

loadAll();
setInterval(pollEvents, 1500);
