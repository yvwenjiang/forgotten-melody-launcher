/* Voxel Launcher 前端 */
'use strict';

const $ = (s, r) => (r || document).querySelector(s);
const $$ = (s, r) => Array.from((r || document).querySelectorAll(s));
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

/* ---------------- 图标：本地优先 → 远程兜底 → 首字母彩色占位 ---------------- */
const ICON_PLACEHOLDER = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(
  '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48">' +
  '<rect width="48" height="48" rx="10" fill="#e8edf4"/>' +
  '<path d="M24 9 38 17v14L24 39 10 31V17z" fill="none" stroke="#9aa7b8" stroke-width="2.4" stroke-linejoin="round"/>' +
  '<path d="M10 17l14 8 14-8M24 25v14" fill="none" stroke="#9aa7b8" stroke-width="2.4"/>' +
  '</svg>');
const ICON_PALETTE = [
  ['#dbeafe', '#1e40af'], ['#dcfce7', '#166534'], ['#fef3c7', '#92400e'],
  ['#fce7f3', '#9d174d'], ['#ede9fe', '#5b21b6'], ['#ccfbf1', '#115e59'],
  ['#ffedd5', '#9a3412'], ['#e0e7ff', '#3730a3'],
];

function iconColor(key) {
  const s = String(key || '?');
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0;
  return ICON_PALETTE[Math.abs(h) % ICON_PALETTE.length];
}

function iconLabel(o) {
  return String(o.displayName || o.name || o.modid || '?').trim();
}

function iconPlaceholderHtml(o, cls, style) {
  const label = iconLabel(o);
  const ch = (label.match(/[A-Za-z0-9\u4e00-\u9fff]/) || ['?'])[0].toUpperCase();
  const c = iconColor(o.modid || o.name || label);
  return `<div class="${cls || 'res-icon'} icon-ph" style="background:${c[0]};color:${c[1]};${style || ''}"` +
         ` title="${esc(label)}" data-ph="1">${esc(ch)}</div>`;
}

function iconFallback(img) {
  const remote = img.getAttribute('data-remote') || '';
  if (remote && img.dataset.triedRemote !== '1') {
    img.dataset.triedRemote = '1';
    img.src = remote;
    return;
  }
  img.onerror = null;
  if (!img.parentNode) { img.src = ICON_PLACEHOLDER; return; }
  const label = img.dataset.label || '?';
  const ch = (label.match(/[A-Za-z0-9\u4e00-\u9fff]/) || ['?'])[0].toUpperCase();
  const c = iconColor(img.dataset.key || label);
  const div = document.createElement('div');
  div.className = (img.className || 'res-icon') + ' icon-ph';
  div.style.background = c[0];
  div.style.color = c[1];
  if (img.getAttribute('style')) div.style.cssText += img.getAttribute('style');
  div.title = label;
  div.textContent = ch;
  img.parentNode.replaceChild(div, img);
}

function iconHtml(it, cls, style) {
  const o = it || {};
  const raw = o.icon || '';
  const isLocal = String(raw).startsWith('/api/');
  const local = o.iconLocal || (isLocal ? raw : '');
  const remote = isLocal ? '' : raw;
  const src = local || remote || '';
  const label = iconLabel(o);
  if (!src) return iconPlaceholderHtml(o, cls, style);
  return `<img class="${cls || 'res-icon'}" src="${esc(src)}" data-remote="${esc(local ? remote : '')}"` +
         ` data-label="${esc(label)}" data-key="${esc(o.modid || o.name || label)}"` +
         ` loading="lazy" decoding="async"` +
         ` onerror="iconFallback(this)" alt=""${style ? ` style="${style}"` : ''}>`;
}

const S = {
  state: null,
  view: 'home',
  tasks: {},
  versions: null,
  kind: 'mod',
  // 默认只走 Modrinth；CurseForge 慢镜像不后台补齐，等官方 API 密钥生效后再接入
  search: { q: '', source: (localStorage.getItem('ysxm-source') || 'modrinth'), mc: '', loader: '', sort: 'relevance', page: 0, cats: [] },
  catCache: {},
  catOpen: false,
  catMulti: localStorage.getItem('ysxm-cat-multi') === '1',
  dismissedTasks: {},
  cur: null,
  drop: null,
  results: null,
  detail: null,
  loading: false,
  create: { mc: null, loader: 'vanilla', loaderVersion: null, name: '' },
  ms: null,
  javaModal: null,
  vq: '',
  javaAvail: null,
  javaAvailLoading: false,
  online: null,
  homeSaves: null,   // { instId, items, loading, done }
};

const KIND_LABEL = { mod: '模组', modpack: '整合包', shader: '光影', resourcepack: '材质包', plugin: '插件', datapack: '数据包/行为包' };
const LOADER_LABEL = { vanilla: '原版', fabric: 'Fabric', forge: 'Forge', neoforge: 'NeoForge', quilt: 'Quilt' };
const KIND_ICON = { mod: '🧩', shader: '🌅', resourcepack: '🎨', datapack: '📜', plugin: '🔌', world: '🗺️' };
const KIND_NAME = { mod: '模组', shader: '光影', resourcepack: '材质包', datapack: '数据包 / 行为包', plugin: '插件', world: '存档' };
const TITLE = {
  home: ['启动游戏', '选择一个实例开始游玩'],
  versions: ['下载游戏版本', '下载并安装任意 Minecraft 版本'],
  resources: ['资源下载', '模组 · 整合包 · 光影 · 材质 · 插件 · 数据包'],
  java: ['Java 环境', '检测本机 Java，或一键下载官方运行时'],
  account: ['账号', '离线登录或微软正版登录'],
  settings: ['设置', '下载源、内存与启动参数'],
  logs: ['日志 / 任务', '查看下载与游戏运行日志'],
  more: ['更多', 'Java · 账号 · 日志 · 下载游戏版本'],
  picker: ['游戏版本', '已安装的版本 · 切换当前实例，或新建 / 导入'],
  inst: ['版本设置', '内存、Java、目录与已装内容'],
};

/* ---------------- 基础请求 ---------------- */
async function req(path, opts) {
  let r;
  try {
    r = await fetch('/api/' + path, Object.assign({ headers: { 'Content-Type': 'application/json' } }, opts || {}));
  } catch (e) {
    showOffline(true);
    throw new Error('与本地服务的连接已断开（启动器可能被关闭或正在重启），请重新打开启动器后点「重新连接」');
  }
  const j = await r.json().catch(() => ({ ok: false, error: '响应解析失败' }));
  if (!j.ok && j.error) throw new Error(j.error);
  return j;
}
const GET = (p, q) => req(p + (q ? '?' + new URLSearchParams(q) : ''));
const POST = (p, b) => req(p, { method: 'POST', body: JSON.stringify(b || {}) });

function showOffline(on) {
  let b = document.getElementById('offlineBar');
  if (on) {
    if (!b) {
      b = document.createElement('div');
      b.id = 'offlineBar';
      b.className = 'offline-bar';
      b.innerHTML = '<span>⚠️ 与本地服务的连接已断开</span>' +
        '<button class="btn sm" onclick="location.reload()">重新连接</button>';
      document.body.appendChild(b);
    }
  } else if (b) {
    b.remove();
  }
}

/* 外网状态提示：断网时明确告诉用户"本地还能玩，只是不能下载" */
function showNetBanner(online) {
  let b = document.getElementById('netBar');
  if (online === false) {
    if (!b) {
      b = document.createElement('div');
      b.id = 'netBar';
      b.className = 'net-bar';
      b.innerHTML = '<span>📡 当前没有网络连接：已装好的游戏照常可以启动游玩；' +
        '下载、搜索、正版登录暂时用不了</span>' +
        '<button class="btn sm" id="netRetry">重试</button>';
      document.body.appendChild(b);
      const r = document.getElementById('netRetry');
      if (r) r.onclick = async () => { r.disabled = true; r.textContent = '检测中…'; await checkNet(true); r.disabled = false; r.textContent = '重试'; };
    }
  } else if (b) {
    b.remove();
  }
}

async function checkNet(force) {
  try {
    const j = await GET('net_check', force ? { force: 1 } : {});
    S.online = !!(j.data && j.data.online);
    showNetBanner(S.online);
  } catch (e) { /* 本地服务都连不上，交给 showOffline 处理 */ }
  return S.online;
}

function toast(msg, type) {  const d = document.createElement('div');
  d.className = 'toast ' + (type || '');
  d.innerHTML = (type === 'err' ? '⚠️ ' : type === 'ok' ? '✅ ' : '') + esc(msg);
  $('#toastRoot').appendChild(d);
  setTimeout(() => { d.style.opacity = '0'; d.style.transition = 'opacity .3s'; setTimeout(() => d.remove(), 320); }, type === 'err' ? 5200 : 2600);
}

function num(n) {
  n = Number(n || 0);
  if (n >= 1e8) return (n / 1e8).toFixed(1) + '亿';
  if (n >= 1e4) return (n / 1e4).toFixed(1) + '万';
  return String(n);
}
function size(n) {
  n = Number(n || 0);
  if (!n) return '-';
  const u = ['B', 'KB', 'MB', 'GB'];
  let i = 0;
  while (n >= 1024 && i < u.length - 1) { n /= 1024; i++; }
  return (i === 0 ? n : n.toFixed(1)) + ' ' + u[i];
}
function dt(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  return isNaN(d) ? '' : d.toLocaleDateString('zh-CN');
}

/* ---------------- 状态 ---------------- */
async function loadState() {
  // state 和 current 一起发：首页不用等两个来回，也不会先画一次「没有实例」再重画
  const [j, c] = await Promise.all([
    GET('state'),
    GET('current').catch(() => null),
  ]);
  if (j && j.data && j.data.app && j.data.app.version) {
    const vt = document.getElementById('verTxt');
    if (vt) vt.textContent = 'v' + j.data.app.version;
  }
  S.state = j.data;
  if (c && c.data !== undefined) S.cur = c.data || null;
  renderTop();
  if (S.view === 'home') renderView();
  const cp = document.getElementById('curPick');
  if (cp && S.cur) cp.value = S.cur.id;
}

function renderTop() {
  const st = S.state;
  if (!st) return;
  const m = st.memory;
  const s = st.settings || {};
  // 内存是全局预设，改动会同步到所有实例；芯片直接显示这个值，和实例设置完全一致。
  const manual = !s.autoMemory && s.defaultMemoryMB;
  const shown = manual ? s.defaultMemoryMB : m.auto;
  const chip = $('#memChip');
  chip.innerHTML = `<svg viewBox="0 0 24 24"><rect x="4" y="7" width="16" height="10" rx="2"/><path d="M8 17v3M16 17v3"/></svg><span>内存 ${(shown / 1024).toFixed(1)}G / ${(m.total / 1024).toFixed(0)}G${manual ? '<i class="mem-manual">手动</i>' : ''}</span>`;
  // 不用 title：鼠标恰好停在芯片上时，原生 tooltip 会在启动时立刻弹出来挡住界面
  chip.setAttribute('aria-label', '内存预设，点击调整');
  syncMemPop();
  // 账号胶囊已从顶栏移除（账号信息改为左侧面板显示），这里做空值保护
  const acc = st.currentAccount;
  const nameEl = $('#acctName'), av = $('#acctAvatar');
  if (nameEl) nameEl.textContent = acc ? acc.name : '未登录';
  if (av) {
    av.textContent = acc ? (acc.name || '?').slice(0, 1) : '?';
    if (acc && acc.skin) { av.style.backgroundImage = `url(${acc.skin})`; av.textContent = ''; }
    else { av.style.backgroundImage = ''; }
  }
}

/* ---------------- 顶栏内存预设浮层 ---------------- */
// 全局内存改动同步到内存里的所有实例 + 当前实例，避免重绘前出现「顶栏新值、实例旧值」的闪现。
function applyGlobalMem(mb, auto) {
  const st = S.state;
  if (!st) return;
  const val = auto ? null : mb;
  (st.instances || []).forEach(i => { i.memoryMB = val; i.autoMemory = !!auto; });
  if (S.cur) { S.cur.memoryMB = val; S.cur.autoMemory = !!auto; }
}
let memPopSaveTimer = null;
// 把当前配置同步到浮层（打开时 / 状态刷新时调用）
function syncMemPop() {
  const pop = $('#memPop'), range = $('#memRange');
  if (!pop || !range || !S.state) return;
  const m = S.state.memory || {}, s = S.state.settings || {};
  const total = Math.max(1024, m.total || 8192);
  const manual = !s.autoMemory && s.defaultMemoryMB;
  const cur = manual ? s.defaultMemoryMB : m.auto;
  const max = Math.max(1024, Math.floor(total / 512) * 512);
  range.min = '512'; range.max = String(max); range.step = '512';
  range.value = String(Math.min(max, Math.max(512, Math.round(cur / 512) * 512)));
  const label = $('#memPopVal');
  if (label) label.textContent = (Number(range.value) / 1024).toFixed(1) + ' GB';
  const scaleMax = $('#memPopMax');
  if (scaleMax) scaleMax.textContent = (total / 1024).toFixed(0) + ' GB';
  const mode = $('#memPopMode');
  if (mode) mode.textContent = manual ? '手动预设' : '自动推荐';
}
function openMemPop() {
  const pop = $('#memPop');
  if (!pop) return;
  syncMemPop();
  pop.hidden = false;
}
function closeMemPop() {
  const pop = $('#memPop');
  if (pop) pop.hidden = true;
}
// 拖动中：实时显示当前分配的 GB
function onMemRangeInput() {
  const range = $('#memRange'), label = $('#memPopVal');
  if (range && label) label.textContent = (Number(range.value) / 1024).toFixed(1) + ' GB';
}
// 松手（change 事件在鼠标松开 / 键盘调整结束时触发）：自动保存，无保存按钮
async function onMemRangeChange() {
  const range = $('#memRange');
  if (!range) return;
  const mb = Number(range.value) || 2048;
  clearTimeout(memPopSaveTimer);
  memPopSaveTimer = setTimeout(async () => {
    try {
      await POST('settings', { autoMemory: false, defaultMemoryMB: mb });
      if (S.state.settings) { S.state.settings.autoMemory = false; S.state.settings.defaultMemoryMB = mb; }
      applyGlobalMem(mb, false);
      await loadState();
      if (S.view === 'settings' || S.view === 'inst') renderView();
      toast('内存预设已保存 · 已应用到全部实例 · ' + (mb / 1024).toFixed(1) + ' GB', 'ok');
    } catch (e) {
      toast(e.message || String(e), 'err');
    }
  }, 120);
}
async function restoreAutoMem() {
  try {
    await POST('settings', { autoMemory: true, defaultMemoryMB: null });
    if (S.state.settings) { S.state.settings.autoMemory = true; S.state.settings.defaultMemoryMB = null; }
    applyGlobalMem(S.state.memory.auto, true);
    await loadState();
    if (S.view === 'settings' || S.view === 'inst') renderView();
    closeMemPop();
    toast('已恢复自动分配 · 已应用到全部实例', 'ok');
  } catch (e) {
    toast(e.message || String(e), 'err');
  }
}
function bindMemChip() {
  const chip = $('#memChip'), range = $('#memRange'), autoBtn = $('#memPopAuto');
  if (chip) {
    chip.addEventListener('click', (e) => {
      e.stopPropagation();
      const pop = $('#memPop');
      if (pop && !pop.hidden) closeMemPop(); else openMemPop();
    });
  }
  if (range) {
    range.addEventListener('input', onMemRangeInput);
    range.addEventListener('change', onMemRangeChange);
  }
  if (autoBtn) autoBtn.addEventListener('click', restoreAutoMem);
  // 浮层内点击不冒泡到 document；点外部关闭
  const pop = $('#memPop');
  if (pop) pop.addEventListener('click', e => e.stopPropagation());
  document.addEventListener('click', () => { const p = $('#memPop'); if (p && !p.hidden) closeMemPop(); });
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape') closeMemPop(); });
}

/* ---------------- 任务 ---------------- */
function trackTask(t) {
  if (!t || !t.id) return;
  S.tasks[t.id] = Object.assign({}, t, { logs: [] });
  renderTasks();
  let miss = 0;
  const tick = async () => {
    try {
      const j = await GET('task/' + t.id);
      const d = j.data;
      S.tasks[t.id] = d;
      renderTasks();
      if (d.status === 'running') { setTimeout(tick, 700); return; }
      if (d.status === 'error') { toast('任务失败：' + (d.error || '未知原因'), 'err'); autoForget(t.id, 90); }
      else if (d.status === 'done') { toast((d.title || '任务') + ' 完成 ✓', 'ok'); autoForget(t.id, 6); }
      else if (d.status === 'cancelled') { toast('已取消（已下载的文件会保留）'); autoForget(t.id, 6); }
      await loadState();
      // 整合包 / 导入类任务做完，直接回首页让人看到新实例
      if (d.status === 'done' && d.result && d.result.instanceId && S.view !== 'home') go('home');
      else if (S.view === 'home' || S.view === 'logs') renderView();
      if (S.view === 'java') renderView();
    } catch (e) {
      // 本地服务偶发抽风别把轮询掐死，连错 5 次才放弃
      miss += 1;
      if (miss < 5) setTimeout(tick, 1200);
    }
  };
  setTimeout(tick, 400);
}

const TASK_KEEP = { done: 10, cancelled: 10, error: 95 };

function activeTasks() {
  // 跑完的任务在面板里多留一会儿让人看清结果；失败的留更久（要看报错）
  const now = Date.now() / 1000;
  return Object.values(S.tasks).filter(t => t.status === 'running'
    || (t.finished && now - t.finished < (TASK_KEEP[t.status] || 20)));
}

const TASK_UI = { open: {}, sig: '' };

/* 彻底忘掉一条任务：删掉并记住，避免日志页轮询又把它捞回来 */
function forgetTask(id) {
  S.dismissedTasks = S.dismissedTasks || {};
  S.dismissedTasks[id] = 1;
  delete S.tasks[id];
  TASK_UI.sig = '';
  renderTasks();
}

/* 任务结束后自己收起来，不用用户手动点 ✕ */
function autoForget(id, sec) {
  setTimeout(() => {
    const t = S.tasks[id];
    if (!t || t.status === 'running') return;   // 还在跑就别动
    forgetTask(id);
  }, sec * 1000);
}

function taskStatusText(t, pct) {
  if (t.status === 'running') return pct.toFixed(0) + '%';
  if (t.status === 'done') return '完成';
  if (t.status === 'error') return '失败';
  return '已取消';
}

function renderTasks() {
  const pane = $('#taskpane');
  const list = $('#taskList');
  const ts = activeTasks();
  if (!ts.length) { pane.classList.remove('show'); TASK_UI.sig = ''; return; }
  pane.classList.add('show');
  const cnt = document.getElementById('taskCount');
  if (cnt) {
    const run = ts.filter(t => t.status === 'running').length;
    cnt.textContent = run ? run + ' 个进行中' : '已全部结束';
  }


  // 结构只在"任务集合/状态"变化时重建，避免进度刷新把展开的日志收起来
  const sig = ts.map(t => t.id + '|' + t.status).join(',');
  if (sig !== TASK_UI.sig) {
    TASK_UI.sig = sig;
    list.innerHTML = ts.map(t => {
      const logs = (t.logs || []).slice(-60).join('\n');
      const closable = t.status !== 'running';
      return `<div class="task-item" data-tid="${t.id}">
      <div class="task-title"><span>${esc(t.title)}</span>
        <span class="flex center gap8">
          <span class="tag t-tag ${t.status === 'error' ? 'red' : t.status === 'done' ? 'green' : 'blue'}">${taskStatusText(t, t.percent || 0)}</span>
          ${t.status === 'running'
            ? `<button class="btn sm danger" data-act="cancelTask" data-tid="${t.id}">取消</button>`
            : `<button class="icon-btn sm" data-act="dismissTask" data-tid="${t.id}" title="关掉这条">✕</button>`}
        </span>
      </div>
      <div class="task-msg">${esc(t.message || '')}</div>
      <div class="progress ${t.status === 'error' ? 'err' : ''}"><i style="width:${Math.max(0, Math.min(100, t.percent || 0))}%"></i></div>
      ${logs ? `<details class="mt8" data-logof="${t.id}"${TASK_UI.open[t.id] ? ' open' : ''}><summary class="muted" style="font-size:11.5px;cursor:pointer">查看日志</summary><div class="task-log">${esc(logs)}</div></details>` : ''}
    </div>`;
    }).join('');
    $$('#taskList details').forEach(d => {
      d.addEventListener('toggle', () => { TASK_UI.open[d.dataset.logof] = d.open; });
    });
  }

  // 就地更新数字，不重建 DOM
  ts.forEach(t => {
    const el = list.querySelector(`[data-tid="${t.id}"]`);
    if (!el) return;
    const pct = Math.max(0, Math.min(100, t.percent || 0));
    const bar = el.querySelector('.progress > i');
    if (bar) bar.style.width = pct + '%';
    const tag = el.querySelector('.t-tag');
    if (tag) tag.textContent = taskStatusText(t, pct);
    const msg = el.querySelector('.task-msg');
    if (msg) msg.textContent = t.message || '';
    const logEl = el.querySelector('.task-log');
    if (logEl) {
      const atBottom = logEl.scrollTop + logEl.clientHeight >= logEl.scrollHeight - 24;
      const txt = (t.logs || []).slice(-60).join('\n');
      if (logEl.textContent !== txt) {
        logEl.textContent = txt;
        if (atBottom) logEl.scrollTop = logEl.scrollHeight;
      }
    }
  });
}

/* ---------------- 路由 ---------------- */
function go(view) {
  S.view = view;
  if (view === 'resources' && !S.results && !S.loading) {
    setTimeout(() => { if (S.view === 'resources' && !S.results) doSearch(true); }, 60);
  }
  if (location.hash !== '#' + view) history.replaceState(null, '', '#' + view);
  $$('#nav .nav-item').forEach(a => a.classList.toggle('active', a.dataset.view === view));
  const t = TITLE[view] || ['', ''];
  const pt = $('#pageTitle'), ps = $('#pageSub');
  if (pt) pt.textContent = t[0];
  if (ps) ps.textContent = t[1];
  renderView();
}

function renderView() {
  const v = $('#view');
  const map = {
    home: renderHome, versions: renderVersions, resources: renderResources,
    java: renderJava, account: renderAccount, settings: renderSettings, logs: renderLogs,
    more: renderMore, picker: renderPicker, inst: renderInstPage,
  };
  const fn = map[S.view] || renderHome;
  v.classList.toggle('view-home', S.view === 'home');
  v.innerHTML = fn();
  noAutofill(v);
  if (S.view === 'resources') {
    bindResourceSearch();
    translateCards();
    translateTitles();
    ensureCategories().then(() => {
      const row = document.getElementById('catRow');
      if (row && S.view === 'resources') row.innerHTML = catChips();
    });
  }
  if (S.view === 'logs') {
    setTimeout(() => { if (S.view === 'logs') loadLog(); }, 30);
  }
  if (S.view === 'home') bindHome();
  if (S.view === 'inst' || S.view === 'settings') {
    const auto = $('#iAuto');
    if (auto) auto.onchange = () => { const m = $('#iMem'); if (m) m.disabled = auto.checked; };
    const inst = (S.state.instances || []).find(i => i.id === S.instId);
    if (inst && !inst.counts) loadCounts(inst.id);
    if (S.view === 'inst' && inst) ensureInstalledInline(inst.id);
  }
  if (S.view === 'settings') bindSettingsLive();
  if (S.view === 'resources') bindDlTarget();
  syncSkin3d();     // 3D 小人跟着视图走：只有首页才显示
}

async function loadCounts(id) {
  try {
    const j = await GET('counts', { instanceId: id });
    const inst = (S.state.instances || []).find(x => x.id === id);
    if (!inst) return;
    inst.counts = j.data || {};
    if (S.view === 'inst' && S.instId === id) renderView();
  } catch (e) { /* 忽略 */ }
}

function bindBarDrag() {
  const bar = document.querySelector('.bar');
  if (!bar) return;
  let dragging = false, lastX = 0, lastY = 0, accX = 0, accY = 0, sent = false;
  const flush = () => {
    sent = false;
    if (!accX && !accY) return;
    const dx = accX, dy = accY;
    accX = 0; accY = 0;
    POST('window/move', { dx, dy }).catch(() => { });
  };
  bar.addEventListener('mousedown', (e) => {
    if (e.button !== 0) return;
    if (e.target.closest('button, a, select, input, textarea, .nav-item, .bar-chip, .bar-icon')) return;
    dragging = true;
    lastX = e.screenX; lastY = e.screenY;
    bar.classList.add('dragging');
    e.preventDefault();
  });
  window.addEventListener('mousemove', (e) => {
    if (!dragging) return;
    accX += e.screenX - lastX;
    accY += e.screenY - lastY;
    lastX = e.screenX; lastY = e.screenY;
    if (!sent) { sent = true; setTimeout(flush, 16); }
  });
  window.addEventListener('mouseup', () => {
    dragging = false;
    bar.classList.remove('dragging');
  });
}

/* ---------------- 首页 ---------------- */
async function loadCurrent() {
  try {
    const j = await GET('current');
    S.cur = j.data || null;
  } catch (e) { S.cur = null; }
}

function instCard(i, pickMode = false) {
  const st0 = S.state || {};
  const run = (st0.running || {})[i.id] && (st0.running || {})[i.id].running;
  const isCur = !!(S.cur && i.id === S.cur.id);
  const autoMem = (st0.memory || {}).auto || 0;
  const mem = i.autoMemory || !i.memoryMB ? autoMem : i.memoryMB;
  return `<div class="inst-card">
      <div class="top">
        <div class="inst-icon">${esc((i.name || 'M').slice(0, 1).toUpperCase())}</div>
        <div class="grow" style="min-width:0">
          <div class="inst-name">${esc(i.name)} ${pickMode && isCur ? '<span class="tag blue">当前</span>' : ''} ${run ? '<span class="running-dot"></span>' : ''}</div>
          <div class="inst-meta">
            <span class="tag green">${esc(i.mcVersion || '')}</span>
            <span class="tag ${i.loader === 'vanilla' ? 'grey' : 'blue'}">${esc(LOADER_LABEL[i.loader] || i.loader || '原版')}${i.loaderVersion ? ' ' + esc(i.loaderVersion) : ''}</span>
            ${i.lastPlayed ? `<span>${new Date(i.lastPlayed * 1000).toLocaleDateString('zh-CN')}</span>` : '<span>未启动过</span>'}
          </div>
        </div>
        <button class="icon-btn" data-act="instMenu" data-id="${i.id}" title="更多">
          <svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="1.4"/><circle cx="12" cy="12" r="1.4"/><circle cx="19" cy="12" r="1.4"/></svg>
        </button>
      </div>
      <div class="mem-inline" title="内存分配 · 顶栏可全局调整">${(mem / 1024).toFixed(1)} GB ${i.autoMemory || !i.memoryMB ? '自动' : '手动'}</div>
      <div class="inst-actions">
        ${pickMode
        ? `${isCur
             ? `<button class="btn primary grow" disabled>当前版本</button>`
             : `<button class="btn primary grow" data-act="switchInstance" data-id="${i.id}">选择这个版本</button>`}
           <button class="btn" data-act="installed" data-id="${i.id}" title="模组 / 材质 / 光影">内容</button>
           <button class="btn" data-act="openFolder" data-id="${i.id}" title="打开这个版本的目录（mods / 存档 / 光影）">目录</button>`
        : run
        ? `<button class="btn danger grow" data-act="stop" data-id="${i.id}">停止游戏</button>
           <button class="btn" data-act="installed" data-id="${i.id}" title="模组 / 材质 / 光影">内容</button>
           <button class="btn" data-act="openFolder" data-id="${i.id}">目录</button>`
        : `<button class="btn primary grow" data-act="launch" data-id="${i.id}">
             <svg viewBox="0 0 24 24"><path d="M8 5v14l11-7L8 5Z"/></svg>启动游戏</button>
           <button class="btn" data-act="installed" data-id="${i.id}" title="模组 / 材质 / 光影">内容</button>
           <button class="btn" data-act="openFolder" data-id="${i.id}" title="打开这个版本的目录（mods / 存档 / 光影）">目录</button>`}
      </div>
    </div>`;
}

/* ---------------- 左面板账号区（PCL2 风格：正版未登录 / 已登录 / 离线） ---------------- */
function isMsAcc(a) { return !!a && (a.type === 'microsoft' || a.type === 'msa'); }
function accShowName(a) { return (a && (a.displayName || a.name)) || '离线玩家'; }

/** 当前左面板展示哪个模式：以用户点的为准，没点过就跟当前账号一致 */
function sideMode() {
  if (S.accMode === 'ms' || S.accMode === 'offline') return S.accMode;
  return isMsAcc(S.state && S.state.currentAccount) ? 'ms' : 'offline';
}

/**
 * 头像：PCL2 那种**等距 3D 头部**（能看到头顶面 + 正面 + 右侧面，四角留白）。
 * 做法（纯 SVG，不引任何图像库）：
 *  - 立方体三个可见面分别取皮肤的「顶面 (8,0) / 正面 (8,8) / 侧面 (0,8)」，
 *    第二层（帽子 / 头发）就是同一坐标 x+32；不叠第二层的话头发画在第二层的皮肤会变光头
 *  - 每个面都是平行四边形，而平行四边形是正方形的仿射像，所以直接给 <image> 一个
 *    matrix() 就能把皮肤上那一小块 8×8 精确贴到面上；再用 clipPath 裁掉多余部分
 *  - 皮肤统一按「宽 64」的坐标系画（height 用真实比例 64/32/128→64），
 *    所以 64×64 / 64×32 / 128×128 三种皮肤都能用同一套纹理坐标
 */
let _headSeq = 0;
function skinHeadSvg(a, size) {
  if (!a || !a.skin) return null;
  const S = size * 0.46;                       // 立方体边长（外接：宽 1.73S、高 2S）
  const k = S / 8;                             // 一个纹理格在屏幕上的长度
  const C = Math.cos(Math.PI / 6) * k;         // cos30°
  const N = 0.5 * k;                           // sin30°
  // 等距投影：sx=(x+z)·cos30，sy=(z−x)·0.5−y  → 能同时看到 顶面 / 正面 / 右侧
  const OX = size / 2 - C * 8, OY = size / 2 + 0.5 * S;
  const H = Number(a.skinH) || 64;
  // tx,ty = 皮肤上的纹理左上角；U/V = 每格在屏幕上的方向；第二层 = tx+32
  const faces = [
    { tx: 8, ty: 0, px: OX, py: OY - S, ux: C, uy: -N, vx: C, vy: N, shade: 'rgba(255,255,255,.10)' },
    { tx: 8, ty: 8, px: OX + C * 8, py: OY - 0.5 * S, ux: C, uy: -N, vx: 0, vy: k, shade: 'rgba(0,0,0,0)' },
    { tx: 0, ty: 8, px: OX, py: OY - S, ux: C, uy: N, vx: 0, vy: k, shade: 'rgba(0,0,0,.18)' },
  ];
  const uid = 'hd' + (++_headSeq);
  const src = esc(a.skin);
  const poly = f => [[0, 0], [8, 0], [8, 8], [0, 8]].map(([u, v]) =>
    (f.px + f.ux * u + f.vx * v).toFixed(2) + ',' + (f.py + f.uy * u + f.vy * v).toFixed(2)).join(' ');
  const mat = (f, tx, ty) =>
    [f.ux, f.uy, f.vx, f.vy, f.px - f.ux * tx - f.vx * ty, f.py - f.uy * tx - f.vy * ty]
      .map(v => v.toFixed(4)).join(' ');
  const img = m => `<image href="${src}" width="64" height="${H}" preserveAspectRatio="none"`
    + ` transform="matrix(${m})" style="image-rendering:pixelated"/>`;
  const defs = faces.map((f, i) =>
    `<clipPath id="${uid}c${i}"><polygon points="${poly(f)}"/></clipPath>`).join('');
  const body = faces.map((f, i) =>
    `<g clip-path="url(#${uid}c${i})">${img(mat(f, f.tx, f.ty))}${img(mat(f, f.tx + 32, f.ty))}</g>`
    + `<polygon points="${poly(f)}" fill="${f.shade}"/>`).join('');
  return `<svg class="head3d" width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">`
    + `<defs>${defs}</defs>${body}</svg>`;
}

/** 头像内容：有皮肤就画 3D 头，没有就退回首字母 */
function skinAvatarHtml(a, size, fallback) {
  return skinHeadSvg(a, size) || esc(fallback || '?');
}

/** 已登录：头像 + 名字（正版额外给皮肤 / 改名 / 刷新三个小按钮） */
function sideAccLogged(a) {
  const name = accShowName(a);
  const ms = isMsAcc(a);
  return `<div class="acct">
      <div class="skin-box big-avatar" data-act="acctSkin" data-id="${esc(a.id || '')}"
           title="点击导入本地皮肤（Minecraft 皮肤 PNG，只显示在启动器里）">
        ${skinAvatarHtml(a, 72, name.slice(0, 1).toUpperCase())}
        <span class="skin-hint">点击导入皮肤</span>
      </div>
      <div class="acct-name">${esc(name)}</div>
      <button class="acct-link" data-act="go" data-view="account">管理账号 ›</button>
      ${a.skinLocal ? `<button class="skin-clear" data-act="acctSkinClear" data-id="${esc(a.id || '')}">移除本地皮肤</button>` : ''}
    </div>`;
}

/** 正版未登录：空头像 + 「添加新账号」下拉 + 登录按钮 + 购买/官网链接 */
function sideAccMsEmpty(list) {
  const opts = (list || []).map(a =>
    `<option value="${esc(a.id)}">${esc(accShowName(a))}</option>`).join('');
  return `<div class="acct">
      <div class="big-avatar avatar-empty" title="还没有登录正版账号">
        <svg class="avatar-ph" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="8.5" r="4"/><path d="M4.5 21a7.5 7.5 0 0 1 15 0"/></svg>
      </div>
      <select class="input" id="acctPick" style="width:100%">
        <option value="__add">添加新账号</option>${opts}
      </select>
      <button class="btn primary" data-act="msLogin" style="width:100%;margin-top:8px">登录</button>
      <div class="acct-links">
        <a data-act="openUrl" data-url="https://www.minecraft.net/zh-hans/store/minecraft-java-bedrock-edition-pc">购买正版</a>
        <span>·</span>
        <a data-act="openUrl" data-url="https://www.minecraft.net/">前往官网</a>
      </div>
    </div>`;
}

/** 离线但一个离线账号都没有 */
function sideAccOffEmpty() {
  return `<div class="acct">
      <div class="big-avatar avatar-empty" title="还没有离线账号">
        <svg class="avatar-ph" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="8.5" r="4"/><path d="M4.5 21a7.5 7.5 0 0 1 15 0"/></svg>
      </div>
      <div class="acct-name muted" style="font-size:12.5px;font-weight:500">还没有离线账号</div>
      <button class="btn" data-act="go" data-view="account" style="width:100%;margin-top:10px">创建离线账号</button>
    </div>`;
}

function sideAccBlock(acc, isMS) {
  const all = (S.state && S.state.accounts) || [];
  if (sideMode() === 'ms') {
    const mine = all.filter(isMsAcc);
    // 当前账号就是正版 → 用它；否则展示第一个正版账号（点「正版」会真正切过去）
    const a = (acc && acc.id && isMsAcc(acc)) ? acc : (mine[0] || null);
    return a ? sideAccLogged(a) : sideAccMsEmpty(mine);
  }
  const offs = all.filter(a => !isMsAcc(a));
  const a = (acc && acc.id && !isMsAcc(acc)) ? acc : (offs[0] || null);
  return a ? sideAccLogged(a) : sideAccOffEmpty();
}

function renderHome() {
  const st = S.state;
  if (!st) return `<div class="empty"><div class="spinner"></div></div>`;
  const insts = st.instances || [];
  if (!S.cur && insts.length) {
    loadCurrent().then(() => { if (S.view === 'home') renderView(); });
  }
  const running = st.running || {};
  const autoMem = st.memory.auto;


  const empty = `<div class="card pad" style="text-align:left">
      <div class="flex center gap8" style="margin-bottom:4px">
        <b style="font-size:15px">欢迎使用 Voxel Launcher</b>
        <span class="tag green">第一次用？三步就够了</span>
      </div>
      <div class="guide-steps" style="margin:12px 0 14px">
        <div><b>1</b> 点「新建实例」，挑一个游戏版本和加载器（不知道选什么就选 <code>Fabric</code> 或 <code>NeoForge</code> 的最新正式版）</div>
        <div><b>2</b> 等它自动下载完 —— 原版文件、依赖库、Java 没装也会帮你装好，中途可以随时取消</div>
        <div><b>3</b> 回到首页点「启动游戏」。想玩整合包/装模组，去「资源下载」，中文也能搜</div>
      </div>
      <div class="flex gap8 wrap">
        <button class="btn primary" data-act="newInstance">＋ 新建实例</button>
        <button class="btn" data-act="go" data-view="resources">下载整合包 / 模组</button>
        <button class="btn" data-act="openImport">导入已有整合包</button>
        <button class="btn" data-act="go" data-view="java">检查 Java 环境</button>
      </div>
      <p class="muted" style="font-size:12px;margin:12px 0 0">
        提示：按 <b>Ctrl+K</b> 可以直接搜索资源，<b>Esc</b> 关闭弹窗。游戏装好后断网也能正常启动。
      </p>
    </div>`;

  const cur = S.cur;
  const curCard = cur ? `<div class="section">
    <div class="cur-card">
      <div class="inst-icon">${esc((cur.name || 'M').slice(0, 1).toUpperCase())}</div>
      <div class="grow" style="min-width:0">
        <div class="inst-name">${esc(cur.name)} ${cur.running ? '<span class="running-dot"></span>' : ''}</div>
        <div class="inst-meta">
          <span class="tag green">${esc(cur.mcVersion || '')}</span>
          <span class="tag ${cur.loader === 'vanilla' ? 'grey' : 'blue'}">${esc(LOADER_LABEL[cur.loader] || cur.loader || '原版')}</span>
          ${cur.lastPlayed ? `<span>上次游玩 ${new Date(cur.lastPlayed * 1000).toLocaleDateString('zh-CN')}</span>` : '<span>还没玩过</span>'}
        </div>
      </div>
      <div class="flex gap8">
        ${cur.running
        ? `<button class="btn danger" data-act="stop" data-id="${cur.id}">停止游戏</button>`
        : `<button class="btn primary" data-act="launch" data-id="${cur.id}">
             <svg viewBox="0 0 24 24"><path d="M8 5v14l11-7L8 5Z"/></svg>启动</button>`}
        <button class="btn" data-act="installed" data-id="${cur.id}" title="模组 / 材质 / 光影">内容</button>
        <button class="btn" data-act="openFolder" data-id="${cur.id}" title="打开这个版本的目录（mods / 存档 / 光影）">目录</button>
        <button class="icon-btn" data-act="instMenu" data-id="${cur.id}" title="更多（编辑 / 删除）">
          <svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="1.4"/><circle cx="12" cy="12" r="1.4"/><circle cx="19" cy="12" r="1.4"/></svg>
        </button>
      </div>
    </div>
  </div>` : '';

  // 只有一个实例时，上面的「当前实例」大卡已经把它完整展示过一遍，
  const acc = st.currentAccount || {};
  const isMS = !!(acc.type === 'microsoft' || acc.type === 'msa');
  // 主按钮永远保留「启动游戏」；「进入世界」只要求 1.20+，世界列表点开后再选，不占侧栏
  const canEnter = !!(cur && !cur.running && supportsQuickPlay(cur.mcVersion));
  const sideHtml = `
    <div class="acc-switch">
      <button class="acc-tab ${sideMode() === 'ms' ? 'active' : ''}" data-act="accMode" data-mode="ms">
        <svg viewBox="0 0 24 24"><path d="M12 3 5 6v6c0 4 3 7.5 7 9 4-1.5 7-5 7-9V6l-7-3Z"/><path d="m9 12 2 2 4-4"/></svg>正版
      </button>
      <button class="acc-tab ${sideMode() === 'ms' ? '' : 'active'}" data-act="accMode" data-mode="offline">
        <svg viewBox="0 0 24 24"><path d="M10 13a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1.3 1.3"/><path d="M14 11a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1.3-1.3"/></svg>离线
      </button>
    </div>
    ${sideAccBlock(acc, isMS)}
    <div class="launch-wrap">
      <button class="launch-big ${cur && cur.running ? 'running' : ''}"
              ${cur ? `data-act="${cur.running ? 'stop' : 'launch'}" data-id="${cur.id}"` : 'data-act="newInstance"'}>
        ${cur ? (cur.running ? '停止游戏' : '启动游戏') : '新建第一个实例'}
        <small>${cur ? esc(cur.name) : '点这里挑版本'}</small>
      </button>
      <div class="duo launch-actions">
        <button class="btn sm" ${cur ? `data-act="openQuickPlay" data-id="${cur.id}"` : 'disabled'}
          ${cur && canEnter ? '' : 'disabled'}
          title="${canEnter ? '选一个世界，跳过主菜单直接进入' : '官方 Quick Play 需要 Minecraft 1.20 及以上'}">进入世界</button>
        <button class="btn sm" ${cur ? `data-act="goInst" data-id="${cur.id}"` : 'disabled'}>版本设置</button>
      </div>
    </div>`;

  return `<div class="home"><aside class="home-side">${sideHtml}</aside></div>`;
}

/* ---------------- 更多 ---------------- */
function renderMore() {
  const app = (S.state && S.state.app) || {};
  // 线性 SVG 图标，和顶栏 / 卡片里的图标保持同一套语言（原来是彩色 emoji）
  const items = [
    { v: 'java', t: 'Java 环境', d: '检测本机 Java，缺什么自动下载官方运行时',
      i: '<svg viewBox="0 0 24 24"><path d="M5 8h12v6a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4V8Z"/><path d="M17 9h1a3 3 0 0 1 0 6h-1M8 3v2M12 3v2"/></svg>' },
    { v: 'account', t: '账号', d: '离线登录或微软正版登录',
      i: '<svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="3.5"/><path d="M5 20a7 7 0 0 1 14 0"/></svg>' },
    { v: 'logs', t: '日志 / 任务', d: '查看下载进度、安装日志与游戏输出',
      i: '<svg viewBox="0 0 24 24"><path d="M6 3h8l4 4v14H6V3Z"/><path d="M14 3v5h4M9 12h6M9 16h6"/></svg>' },
  ];
  return `<div class="section">
    <div class="section-head"><h2>更多功能</h2></div>
    <div class="quick-grid">
      ${items.map(x => `<div class="quick-card" data-act="go" data-view="${x.v}">
        <div class="quick-ico">${x.i}</div>
        <div class="quick-main"><div class="quick-title">${x.t}</div><div class="quick-desc">${x.d}</div></div>
        <svg class="quick-arrow" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"
          stroke-linecap="round" stroke-linejoin="round"><path d="m9 6 6 6-6 6"/></svg>
      </div>`).join('')}
    </div>
  </div>
  <div class="section share-guide">
    <div class="section-head"><h2>分享与联机 <span class="tag green">保持一致</span></h2></div>
    <div class="share-grid">
      <div class="share-card">
        <div class="share-ico"><svg viewBox="0 0 24 24"><path d="M12 3v12m0-12 4 4m-4-4-4 4"/><path d="M5 14v5h14v-5"/></svg></div>
        <div class="grow"><b>导出联机包</b>
          <p>把当前实例锁成标准 <code>.mrpack</code>，朋友导入后版本、加载器、模组都一致。</p></div>
        <button class="btn primary" data-act="packExportOpen">导出 .mrpack</button>
      </div>
      <div class="share-card">
        <div class="share-ico"><svg viewBox="0 0 24 24"><path d="M4 7h16M4 12h10M4 17h7"/><path d="m17 14 3 3-3 3"/></svg></div>
        <div class="grow"><b>对比实例 / 整合包</b>
          <p>找出谁缺了模组、谁多了模组、哪些版本不一样；参照可以是另一个实例，也可以是朋友发来的包。</p></div>
        <button class="btn" data-act="packCompareOpen">开始对比</button>
      </div>
    </div>
  </div>
  <details class="section guide-details coop-guide">
    <summary class="section-head">
      <h2>怎么和朋友一起玩 <span class="tag green">新手指南</span></h2>
      <span class="guide-hint">点击展开 ▾</span>
    </summary>
    <div class="card pad">
      <div class="flex justify-end gap8 mb12">
        <button class="btn sm" data-act="copyPlayInfo" ${S.cur ? '' : 'disabled'}>复制当前版本信息</button>
      </div>
      <div class="coop-grid">
        <div class="coop-item">
          <div class="coop-ico">1</div>
          <b>同一个 WiFi / 宿舍</b>
          <p>一方进世界后按 <code>Esc</code> →「打开至局域网」，朋友在同一网络的「多人游戏」里就能看到；看不到就手动填房主显示的 <code>IP:端口</code>。</p>
          <button class="btn sm mt8" data-act="copyLanIp">复制本机局域网 IP</button>
          <span class="muted" style="display:block;margin-top:6px">最省事，不用额外软件</span>
        </div>
        <div class="coop-item">
          <div class="coop-ico">2</div>
          <b>异地联机</b>
          <p>两边都装同一个虚拟局域网工具（例如 ZeroTier / Radmin VPN），进同一个虚拟网络，再照第 1 步走。启动器不内置这些工具。</p>
          <span class="muted">需要双方都装，按工具说明建网络</span>
        </div>
        <div class="coop-item">
          <div class="coop-ico">3</div>
          <b>直接进服务器</b>
          <p>用服务器允许的方式登录，在「多人游戏 → 添加服务器」填地址。首页「进入世界」是单人世界直达，不是联机入口。</p>
          <span class="muted">部分服务器要求正版账号</span>
        </div>
      </div>
      <div class="coop-warn">
        <b>离线账号必看：</b>没买正版的话，房主需要装一个能改局域网设置的模组（例如 LAN Server Properties），
        把 <code>Online Mode</code> / 正版认证关成 <code>false</code>，否则离线玩家会被正版校验踢掉。
        <button class="btn sm mt8" data-act="searchLanMod">去下载页搜这个模组</button>
      </div>
      <div class="coop-tip">
        <b>联机前先对齐三样：</b>Minecraft 版本、加载器（Fabric / Forge / NeoForge）、模组列表。整合包联机要把整个包发给朋友，只发 <code>mods</code> 文件夹容易漏文件；Windows 防火墙弹窗记得放行 Java。
      </div>
    </div>
  </details>
  <details class="section guide-details term-guide">
    <summary class="section-head">
      <h2>术语小抄 <span class="tag green">新手指南</span></h2>
      <span class="guide-hint">点击展开 ▾</span>
    </summary>
    <div class="flex justify-end gap8 mb12">
      <button class="btn sm" data-act="go" data-view="java">检查 Java 环境</button>
    </div>
    <div class="term-grid">
      <div class="term-card">
        <div class="term-q">Java 是什么？要装哪个？</div>
        <div class="term-a">
          <p>Minecraft Java 版靠 Java 运行，它不是游戏本体。常见对应关系：</p>
          <ul>
            <li><b>1.16.5 及更早</b>：Java 8</li>
            <li><b>1.17</b>：Java 16；<b>1.18–1.20.4</b>：Java 17</li>
            <li><b>1.20.5 / 1.21 及更新</b>：Java 21</li>
          </ul>
        </div>
        <div class="term-one">一句话：不用纠结，启动器会自动判断；缺了会在启动时提示一键下载。</div>
      </div>
      <div class="term-card">
        <div class="term-q">Forge / Fabric / NeoForge 选哪个？</div>
        <div class="term-a">
          <p>它们都是「模组加载器」，游戏本体相同，能装的模组不一样：</p>
          <ul>
            <li><b>Fabric</b>：轻量、更新快，优化类模组多；自己折腾首选。</li>
            <li><b>Forge</b>：老牌、模组库最大，大型整合包常见。</li>
            <li><b>NeoForge</b>：从 Forge 分出的新分支，1.20.2+ 新包常用。</li>
            <li><b>Quilt</b>：Fabric 分支，兼容不少 Fabric 模组，生态较小。</li>
          </ul>
        </div>
        <div class="term-one">一句话：朋友给的整合包写哪个就用哪个；自己从零开始先试 Fabric。</div>
      </div>
      <div class="term-card">
        <div class="term-q">内存到底设多少？</div>
        <div class="term-a">
          <p>顶栏「内存」芯片是全局预设，拖一下就保存，对所有实例生效：</p>
          <ul>
            <li>原版 / 少量模组：<b>4–6 GB</b></li>
            <li>常见整合包：<b>6–8 GB</b></li>
            <li>大型整合包：<b>8–12 GB</b></li>
          </ul>
        </div>
        <div class="term-one">一句话：别把内存全给游戏，留 2–4 GB 给系统和浏览器；给太多反而更卡。</div>
      </div>
    </div>
  </details>
  <div class="section">
    <div class="section-head"><h2>关于</h2></div>
    <div class="card pad">
      <div class="about-line"><span>版本 <b>v${esc(app.version || '')}</b></span>
        <span>游戏目录 <span class="mono">${esc(app.gameRoot || '')}</span></span>
        <span>实例目录 <span class="mono">${esc(app.instanceRoot || '')}</span></span></div>
      <div class="flex gap8 wrap" style="margin-top:10px">
        <button class="btn sm" data-act="openGameRoot">打开游戏目录</button>
        <button class="btn sm" data-act="go" data-view="settings">打开设置</button>
        <button class="btn sm" data-act="openDataDir">数据目录</button>
      </div>
    </div>
  </div>`;
}

/* ---------------- 版本选择（整页） ---------------- */
function goInst(id) {
  if (S.view !== 'inst') S.instFrom = S.view || 'home';
  S.instId = id;
  go('inst');
}

function renderPicker() {
  const insts = (S.state && S.state.instances) || [];
  const empty = `<div class="card pad" style="text-align:left">
      <div class="flex center gap8" style="margin-bottom:4px"><b style="font-size:15px">还没有实例</b>
        <span class="tag grey">先建一个</span></div>
      <div class="guide-steps" style="margin:12px 0 14px">
        <div><b>1</b> 点「新建实例」，挑一个游戏版本和加载器</div>
        <div><b>2</b> 等它自动下载完（没装 Java 也会帮你装）</div>
        <div><b>3</b> 回「启动」页点「启动游戏」</div>
      </div>
      <div class="flex gap8 wrap">
        <button class="btn primary" data-act="newInstance">＋ 新建实例</button>
        <button class="btn" data-act="openImport">导入整合包</button>
        <button class="btn" data-act="go" data-view="versions">下载游戏版本</button>
      </div>
    </div>`;
  return `<div class="section">
    <div class="section-head">
      <h2>游戏版本 <span class="count">${insts.length}</span></h2>
      <div class="flex gap8">
        <button class="btn sm" data-act="pickerBack">← 启动</button>
        <button class="btn sm" data-act="go" data-view="versions">下载游戏版本</button>
        <button class="btn sm" data-act="openImport">导入整合包</button>
      </div>
    </div>
    ${insts.length ? `<div class="inst-grid">${insts.map(i => instCard(i, true)).join('')}</div>` : empty}
  </div>`;
}

/* ---------------- 版本设置（整页） ---------------- */
function needJava(v) {
  const p = String(v || '').split('.').map(Number);
  if (!p.length || isNaN(p[0])) return '8 / 17';
  if (p[0] > 1) return '21';
  if (p[1] > 20) return '21';
  if (p[1] === 20 && p.length > 2 && p[2] >= 5) return '21';
  if (p[1] >= 18) return '17';
  if (p[1] >= 17) return '16';
  return '8';
}

function renderInstPage() {
  const st = S.state || {};
  const inst = (st.instances || []).find(i => i.id === S.instId);
  if (!inst) {
    return `<div class="section">
      <div class="section-head"><h2>版本设置</h2>
        <button class="btn sm" data-act="instBack">← 返回</button></div>
      <div class="card pad muted">找不到这个实例，可能已经被删除了。</div>
    </div>`;
  }
  const counts = inst.counts || {};
  const run = inst.running;
  const chips = ['mod', 'shader', 'resourcepack', 'datapack', 'plugin', 'world'].map(k => `
    <button class="stat-chip" data-act="curKind" data-id="${inst.id}" data-kind="${k}"
            title="查看已安装的${KIND_NAME[k]}">
      <span class="si">${KIND_ICON[k]}</span><b>${counts[k] || 0}</b><span>${KIND_NAME[k]}</span>
    </button>`).join('');

  return `<div class="section">
    <div class="section-head">
      <h2>版本设置</h2>
      <button class="btn sm" data-act="instBack">← 返回</button>
    </div>
    <div class="card pad">
      <div class="flex center gap12 wrap">
        <div class="inst-icon" style="width:56px;height:56px;border-radius:10px;font-size:20px">${
          esc((inst.name || 'M').slice(0, 1).toUpperCase())}</div>
        <div class="grow" style="min-width:0">
          <div style="font-size:16px;font-weight:650">${esc(inst.name)} ${
            run ? '<span class="running-dot"></span>' : ''}</div>
          <div class="inst-meta" style="margin-top:5px">
            <span class="tag green">${esc(inst.mcVersion || '')}</span>
            <span class="tag ${inst.loader === 'vanilla' ? 'grey' : 'blue'}">${
              esc(LOADER_LABEL[inst.loader] || inst.loader || '原版')}${
              inst.loaderVersion ? ' ' + esc(inst.loaderVersion) : ''}</span>
            <span>${inst.lastPlayed
              ? '上次游玩 ' + new Date(inst.lastPlayed * 1000).toLocaleDateString('zh-CN')
              : '还没玩过'}</span>
          </div>
        </div>
        <div class="flex gap8">
          ${run
            ? `<button class="btn danger" data-act="stop" data-id="${inst.id}">停止游戏</button>`
            : `<button class="btn primary" data-act="launch" data-id="${inst.id}">启动游戏</button>`}
          <button class="btn" data-act="openFolder" data-id="${inst.id}">打开目录</button>
          <button class="btn danger" data-act="deleteInst" data-id="${inst.id}">删除实例</button>
        </div>
      </div>
    </div>
  </div>

  <div class="section">
    <div class="section-head"><h2>已装内容</h2></div>
    <div class="stat-row">${chips}</div>
    <p class="cur-hint">
      💡 在「下载」页点下载，会自动存进这个实例的对应文件夹（模组 → <code>mods/</code>、光影 → <code>shaderpacks/</code>、材质包 → <code>resourcepacks/</code>）。
    </p>
    <div id="instInstalledRoot" class="installed-inline mt12">
      <div class="empty"><div class="spinner"></div><p class="muted mt8">正在读取已安装内容…</p></div>
    </div>
  </div>`;
}

const SUBDIR_LABEL = {
  mod: 'mods 文件夹', shader: 'shaderpacks 文件夹', resourcepack: 'resourcepacks 文件夹',
  datapack: 'datapacks / 行为包文件夹', plugin: 'plugins 文件夹', modpack: '新实例',
};

const QICON = {
  import: '<path d="M21 8 12 3 3 8v8l9 5 9-5V8Z"/><path d="M3.3 7.6 12 12.4l8.7-4.8"/><path d="M12 22.1V12.4"/>',
  resources: '<path d="m12 3 9 5-9 5-9-5 9-5Z"/><path d="m3 13 9 5 9-5"/><path d="m3 18 9 5 9-5"/>',
  java: '<path d="M17 9h1.5a2.5 2.5 0 0 1 0 5H17"/><path d="M3 9h14v5a5 5 0 0 1-5 5H8a5 5 0 0 1-5-5V9Z"/><path d="M7 5.5c0-1 .8-1.2.8-2M11 5.5c0-1 .8-1.2.8-2"/>',
  account: '<circle cx="12" cy="8" r="4"/><path d="M4.5 21c0-4 3.4-6.3 7.5-6.3s7.5 2.3 7.5 6.3"/>',
};

function quickCard(title, desc, view, icon) {
  const act = view === 'import' ? 'data-act="openImport"' : `data-act="go" data-view="${view}"`;
  const svg = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"
      stroke-linecap="round" stroke-linejoin="round">${QICON[icon] || QICON.resources}</svg>`;
  return `<div class="quick-card" ${act}>
    <div class="quick-ico">${svg}</div>
    <div class="quick-main"><div class="quick-title">${title}</div><div class="quick-desc">${desc}</div></div>
    <svg class="quick-arrow" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"
      stroke-linecap="round" stroke-linejoin="round"><path d="m9 6 6 6-6 6"/></svg>
  </div>`;
}

async function openSaves(instId) {
  try {
    const j = await GET('instance_dir', { instanceId: instId });
    await POST('open_folder', { path: (j.data || '') + '\\saves' });
  } catch (e) { toast('打开失败：' + e.message, 'err'); }
}

/* 「进入世界」用的存档列表：异步拉一次，实例变了才重拉 */
async function ensureHomeSaves() {
  if (S.view !== 'home') return;
  const cur = S.cur;
  if (!cur) { S.homeSaves = null; return; }
  if (S.homeSaves && S.homeSaves.instId === cur.id &&
      (S.homeSaves.done || S.homeSaves.loading)) return;
  const reqId = cur.id;
  S.homeSaves = { instId: reqId, items: [], loading: true, done: false };
  let items = [];
  try {
    const j = await GET('installed', { instanceId: reqId, kind: 'save' });
    items = (j.data || []).slice(0, 20);
  } catch (e) { /* 读不到就当没有存档，绝不挡住启动 */ }
  // 期间切了实例就丢弃这次结果，防止旧响应覆盖新数据
  if (!S.cur || S.cur.id !== reqId) return;
  S.homeSaves = { instId: reqId, items, loading: false, done: true };
  if (S.view === 'home') renderView();
  if (document.querySelector('#modalRoot [data-qp-modal]')) renderQuickPlayModal();
}

function openQuickPlay() {
  const cur = S.cur;
  if (!cur) return toast('先选一个实例', 'err');
  if (!supportsQuickPlay(cur.mcVersion)) return toast('这个版本不支持直接进入世界（需要 1.20+）', 'err');
  ensureHomeSaves();
  renderQuickPlayModal();
}

function renderQuickPlayModal() {
  const cur = S.cur;
  if (!cur) return;
  const hs = S.homeSaves;
  const same = !!(hs && hs.instId === cur.id && hs.done && !hs.loading);
  const items = same ? (hs.items || []) : [];
  const fmt = ts => ts ? new Date(ts * 1000).toLocaleDateString('zh-CN') : '';
  let body;
  if (!same) {
    body = `<div class="qp-empty muted flex center gap8"><div class="spinner"></div> 读取存档…</div>`;
  } else if (!items.length) {
    body = `<div class="qp-empty">
      <div class="qp-empty-ico"><svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18"/></svg></div>
      <div class="qp-empty-title">还没有存档</div>
      <p class="muted">先启动一次游戏，创建一个世界，这里就能选它直接进入了。</p>
      <button class="btn primary" data-act="qpLaunchNormal" data-id="${cur.id}">先启动游戏</button>
    </div>`;
  } else {
    body = `<div class="qp-list">
      <button class="qp-item" data-act="quickPlayWorld" data-inst="${cur.id}" data-folder="">
        <span class="qp-ico qp-ico-recent">★</span>
        <span class="grow" style="min-width:0">
          <b>最近游玩的世界</b>
          <small class="muted">由 Minecraft 自己决定，不指定具体世界</small>
        </span>
        <span class="qp-go">进入 ›</span>
      </button>
      ${items.map(w => {
        const meta = [w.mcVersion, w.gameMode, w.sizeText, w.mtime ? '上次 ' + fmt(w.mtime) : '']
          .filter(Boolean).map(String).map(esc).join(' · ');
        return `<button class="qp-item" data-act="quickPlayWorld" data-inst="${cur.id}" data-folder="${esc(w.folder || '')}">
          <span class="qp-ico">${esc((w.name || w.folder || '?').slice(0, 1).toUpperCase())}</span>
          <span class="grow" style="min-width:0">
            <b>${esc(w.name || w.folder || '未命名世界')}${w.hardcore ? ' <span class="tag red">极限</span>' : ''}</b>
            ${meta ? `<small class="muted">${meta}</small>` : ''}
            <span class="mono qp-folder">${esc(w.folder || '')}</span>
          </span>
          <span class="qp-go">进入 ›</span>
        </button>`;
      }).join('')}
    </div>`;
  }
  openModal(`<div class="modal narrow" data-qp-modal="1">
    <div class="modal-head"><h3>进入世界 · ${esc(cur.name || '')}</h3>
      <button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <p class="muted" style="font-size:12px;margin:0 0 12px">选一个世界，跳过主菜单直接进入。只读取当前实例的存档目录。</p>
      ${body}
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn" data-act="refreshQuickSaves">刷新列表</button>
      <button class="btn" data-act="qpManageSaves" data-id="${cur.id}">管理存档</button>
    </div>
  </div>`);
}

function bindHome() {
  ensureHomeSaves();
  const ap = document.getElementById('acctPick');
  if (ap) {
    ap.onchange = async () => {
      if (ap.value === '__add') { await openMsLogin(); return; }
      await POST('account/switch', { id: ap.value });
      await loadState();
      renderView();
      refreshSkin3d();
    };
  }
  const cp = document.getElementById('curPick');
  if (cp) {
    cp.onchange = async () => {
      await POST('set_current', { instanceId: cp.value });
      await loadState();
      toast('已切换当前实例');
    };
  }
}

function bindDlTarget() {
  const dt = document.getElementById('dlTarget');
  if (dt) {
    dt.onchange = async () => {
      if (!dt.value || (S.cur && dt.value === S.cur.id)) return;
      await POST('set_current', { instanceId: dt.value });
      await loadState();
      toast('下载目标已改为「' + (S.cur ? S.cur.name : '') + '」');
      renderView();
    };
  }
}

/* ---------------- 版本库 ---------------- */
async function ensureVersions() {
  if (S.versions) return S.versions;
  const j = await GET('versions', { snapshot: S.state && S.state.settings.showSnapshot ? 1 : 0 });
  S.versions = j.data || [];
  return S.versions;
}

/* 新手三选一：版本页里内联展示，新建实例弹窗也复用它 */
function starterCardsHtml() {
  const list = S.versions || [];
  const rels = list.filter(v => v.type === 'release');
  const latest = rels.slice().sort((a, b) =>
    new Date(b.releaseTime || 0) - new Date(a.releaseTime || 0))[0];
  const hasVer = id => list.some(v => v.id === id);
  const starters = [
    latest && {
      ver: latest.id, loader: 'vanilla', title: '我就想玩原版',
      sub: `${latest.id} · 最新正式版`, note: '纯净生存，装好就能玩',
    },
    hasVer('1.20.1') && {
      ver: '1.20.1', loader: 'forge', title: '我想装模组',
      sub: '1.20.1 · Forge', note: '模组最多，攻略最好找',
    },
    hasVer('1.12.2') && {
      ver: '1.12.2', loader: 'forge', title: '我电脑比较老',
      sub: '1.12.2 · Forge', note: '轻量流畅，老整合包多',
    },
  ].filter(Boolean);
  return starters.length ? `<div class="starter-card">
      <div class="starter-head"><b>不知道选哪个？</b>
        <span>点一下直接建好实例，不用管版本号和加载器</span></div>
      <div class="starter-grid">
        ${starters.map(x => `<button class="starter-item" data-act="starterPick"
            data-ver="${esc(x.ver)}" data-loader="${esc(x.loader)}" data-note="${esc(x.note)}">
          <b>${esc(x.title)}</b>
          <span class="starter-ver">${esc(x.sub)}</span>
          <i>${esc(x.note)}</i>
        </button>`).join('')}
      </div>
    </div>` : '';
}

/* 点「新建实例」先给三个常见玩法，不直接甩一长串版本号 */
function openStarter() {
  const card = starterCardsHtml();
  openModal(`<div class="modal narrow" data-starter-modal="1">
    <div class="modal-head"><h3>新建实例</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <p class="muted" style="font-size:12px;margin:0 0 12px">先按玩法挑一个，版本和加载器都帮你选好；想自己挑再走完整选项。</p>
      ${card || '<div class="empty">版本清单还没准备好，稍后再试。</div>'}
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn" data-act="createFullFresh">自己选版本（完整选项）</button>
    </div>
  </div>`);
}

function renderVersions() {
  if (!S.versions) {
    checkNet().then(ok => {
      if (ok === false) return;   // 断网时静静跳过，横幅已经说明情况
      ensureVersions().then(() => { if (S.view === 'versions') renderView(); }).catch(e => toast(e.message, 'err'));
    });
    setInterval(() => checkNet(), 60000);
    return `<div class="empty"><div class="spinner"></div><p>正在获取版本清单…</p></div>`;
  }
  const q = (S.vq || '').toLowerCase();
  const list = S.versions.filter(v => !q || v.id.toLowerCase().includes(q));
  const showSnap = !!(S.state && S.state.settings && S.state.settings.showSnapshot);
  const installed = new Set((S.state.instances || []).map(i => i.mcVersion));
  const row = v => `<div class="vitem" data-act="pickVersion" data-id="${esc(v.id)}">
      <div class="flex center gap12">
        <b style="width:120px;display:inline-block">${esc(v.id)}</b>
        ${v.type === 'release' ? '' : `<span class="tag orange">${v.type === 'snapshot' ? '快照' : '远古'}</span>`}
        ${installed.has(v.id) ? '<span class="tag grey">已安装</span>' : ''}
      </div>
      <div class="flex center gap12">
        <span class="muted" style="font-size:12px">${dt(v.releaseTime)}</span>
        <button class="btn sm" data-act="pickVersion" data-id="${esc(v.id)}">安装</button>
      </div>
    </div>`;
  const releases = list.filter(v => v.type === 'release');
  const others = list.filter(v => v.type !== 'release');
  const group = (title, arr, cap) => arr.length
    ? `<div class="vgroup-head">${title} <span class="count">${arr.length}</span></div>`
      + arr.slice(0, cap).map(row).join('')
    : '';
  const rows = group('正式版', releases, 300)
    + (showSnap ? group('快照 / 预览版 / 远古版本', others, 300) : '');

  return `<div class="section">
    ${starterCardsHtml()}
    <div class="searchbar">
      <div class="input-wrap">
        <svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.2-3.2"/></svg>
        <input class="input" id="vq" placeholder="搜索版本，例如 1.20.1 / 1.21" value="${esc(S.vq || '')}">
      </div>
      <button class="btn" data-act="toggleSnapshot">${(S.state.settings.showSnapshot) ? '隐藏快照' : '显示快照'}</button>
      <button class="btn" data-act="reloadVersions">刷新清单</button>
    </div>
    <div class="card" style="overflow:hidden"><div class="vlist" style="max-height:none;border:none">${rows || '<div class="pad muted">没有匹配的版本</div>'}</div></div>
    <p class="muted mt12" style="font-size:12px">共 ${list.length} 个版本（正式版 ${releases.length} 个，快照 / 预览版 ${others.length} 个）${
      !showSnap && others.length ? '，快照已隐藏，点上方「显示快照」可查看' : ''}。安装时会自动补齐原版核心文件、依赖库与资源文件。</p>
  </div>`;
}

/* ---------------- 资源下载 ---------------- */
/* 旧收藏只存了当时的图标地址，项目换图后本地会一直用它。
   进收藏页时最多补 4 个，拿到新地址后同步回卡片和配置文件。 */
async function refreshFavoriteIcons(favs) {
  const todo = (favs || []).filter(f => f && f.source && f.id
    && (!f.iconLocal || f.iconLegacy)).slice(0, 4);
  if (!todo.length) return;
  let changed = false;
  for (const f of todo) {
    try {
      const j = await GET('project', { source: f.source, id: f.id });
      const p = j.data || {};
      if (!p.icon) continue;
      f.icon = p.icon;
      f.iconLocal = p.iconLocal || '';
      f.iconLegacy = false;
      if (p.name) f.name = p.name;
      if (p.summary) f.summary = p.summary;
      changed = true;
      POST('favorite/update', {
        source: f.source, id: f.id, icon: p.icon,
        iconLocal: p.iconLocal || '', name: p.name, summary: p.summary,
      }).catch(() => { });
    } catch (e) { /* 离线/项目下架就保留原样 */ }
  }
  if (changed && S.view === 'resources' && S.kind === 'favorites') renderView();
}

function hasActiveFilter(s) {
  return !!(s.source && s.source !== 'both') || !!s.mc || !!s.loader ||
    (s.sort && s.sort !== 'relevance') || (s.cats && s.cats.length);
}
function renderResources() {
  const kinds = ['mod', 'modpack', 'shader', 'resourcepack', 'plugin', 'datapack'];
  const favs = (S.state && S.state.favorites) || [];
  const isFavMode = S.kind === 'favorites';
  if (isFavMode && !S.favIconRefreshed) {
    S.favIconRefreshed = true;
    setTimeout(() => refreshFavoriteIcons(favs), 80);
  }
  const tabs = kinds.map(k => `<button class="tab ${S.kind === k ? 'active' : ''}" data-act="setKind" data-kind="${k}">${KIND_LABEL[k]}</button>`).join('')
    + `<button class="tab ${isFavMode ? 'active' : ''}" data-act="setKind" data-kind="favorites">★ 我的收藏${favs.length ? ' (' + favs.length + ')' : ''}</button>`;
  const s = S.search;
  const mcOpts = (S.versions || []).filter(v => v.type === 'release').slice(0, 120)
    .map(v => `<option value="${esc(v.id)}" ${s.mc === v.id ? 'selected' : ''}>${esc(v.id)}</option>`).join('');
  const LOADER_SETS = {
    mod: [['', '全部加载器'], ['fabric', 'Fabric'], ['forge', 'Forge'], ['neoforge', 'NeoForge'], ['quilt', 'Quilt']],
    modpack: [['', '全部加载器'], ['fabric', 'Fabric'], ['forge', 'Forge'], ['neoforge', 'NeoForge'], ['quilt', 'Quilt']],
    shader: [['', '全部加载器'], ['iris', 'Iris'], ['optifine', 'OptiFine']],
    plugin: [['', '全部平台'], ['paper', 'Paper'], ['spigot', 'Spigot'], ['bukkit', 'Bukkit'], ['purpur', 'Purpur'], ['velocity', 'Velocity'], ['bungeecord', 'BungeeCord']],
  };
  const loaders = LOADER_SETS[S.kind] || null;
  const loaderOpts = loaders ? loaders.map(([v, t]) => `<option value="${v}" ${s.loader === v ? 'selected' : ''}>${t}</option>`).join('') : '';

  let body = '';
  const favSet = new Set(favs.map(f => f.key));
  const favKeyOf = (it) => it.source + ':' + it.id;

  const triedQ = (S.results && S.results.query && S.results.query.queries || [])
    .filter(x => x && x !== (S.results.query || {}).raw);
  if (isFavMode) {
    const kw = (s.q || '').toLowerCase();
    const items = favs.filter(f => !kw || (f.name || '').toLowerCase().includes(kw) || (f.summary || '').toLowerCase().includes(kw));
    body = items.length ? `<div class="res-grid">${items.map((it, idx) => `
      <div class="res-card" data-act="favDetail" data-idx="${idx}">
        <button class="fav-btn on" data-act="favRemove" data-idx="${idx}" title="取消收藏">♥</button>
        ${iconHtml(it)}
        <div class="res-main">
          <div class="res-title">${esc(it.name)}</div>
          <div class="res-desc">${esc(it.summary || '')}</div>
          <div class="res-foot">
            <span class="tag ${it.source === 'modrinth' ? 'green' : 'orange'}">${it.source === 'modrinth' ? 'Modrinth' : 'CurseForge'}</span>
            <span class="tag grey">${esc(KIND_LABEL[it.projectType] || it.projectType || '')}</span>
            <span>⬇ ${num(it.downloads)}</span>
          </div>
        </div>
      </div>`).join('')}</div>`
      : `<div class="empty">
          <svg viewBox="0 0 24 24"><path d="M12 20s-7-4.35-7-9a4 4 0 0 1 7-2.6A4 4 0 0 1 19 11c0 4.65-7 9-7 9Z"/></svg>
          <b>还没有收藏</b><p>在资源卡片右上角点 ♥ 就能收藏，方便下次直接找到。</p>
         </div>`;
  } else if (S.loading) body = `<div class="empty"><div class="spinner"></div><p>搜索中…</p></div>`;
  else if (!S.results) body = `<div class="empty">
      <svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.2-3.2"/></svg>
      <b>搜索 ${KIND_LABEL[S.kind]}</b>
      <p>可以直接输入中文，例如「钠」「机械动力」「优化」「光影」，会自动关联英文资源。<br>不填关键词直接搜索可浏览热门内容。</p>
    </div>`;
  else if (!S.results.items.length) body = `<div class="empty"><b>没有找到结果</b><p>${
      (S.catMulti && (S.search.cats || []).length > 1)
        ? '多选要求同时符合所有分类，结果会很少。点「单选」或减少几个分类试试。'
        : '换个关键词，或放宽版本 / 加载器筛选。'}${
      triedQ.length ? `<br><span class="muted" style="font-size:11.5px">已尝试：${
        triedQ.slice(0, 3).map(x => esc(x)).join(' / ')}</span>` : ''}</p></div>`;
  else {
    const cards = S.results.items.map((it, idx) => {
      const on = favSet.has(favKeyOf(it));
      return `<div class="res-card" data-act="detail" data-idx="${idx}">
      <button class="fav-btn ${on ? 'on' : ''}" data-act="favToggle" data-idx="${idx}" title="${on ? '取消收藏' : '收藏'}">${on ? '♥' : '♡'}</button>
      ${iconHtml(it)}
      <div class="res-main">
        <div class="res-title" style="padding-right:22px">${esc(it.name)}</div>
        <div class="res-desc">${esc(it.summary || '')}</div>
        <div class="res-foot">
          <span class="tag ${it.source === 'modrinth' ? 'green' : 'orange'}">${it.source === 'modrinth' ? 'Modrinth' : 'CurseForge'}</span>
          ${it.multi ? `<span class="tag blue" title="${esc('另一个平台也有：' + (it.dupes || []).map(d => d.source === 'modrinth' ? 'Modrinth' : 'CurseForge').join('、'))}">双平台都有 · 只显示一个</span>` : ''}
          <span>⬇ ${num(it.downloads)}</span>
          ${(it.loaders || []).slice(0, 3).map(l => `<span class="tag grey">${esc(l)}</span>`).join('')}
        </div>
      </div>
    </div>`;
    }).join('');
    const total = S.results.total || 0;
    const page = S.search.page;
    const maxPage = Math.ceil(Math.min(total, 1000) / (S.results.pageSize || 20)) - 1;
    body = `<div class="res-grid">${cards}</div>
      <div class="pager">
        <button class="btn sm" ${page <= 0 ? 'disabled' : ''} data-act="page" data-page="${page - 1}">上一页</button>
        <span class="muted" style="font-size:12.5px">第 ${page + 1} / ${Math.max(1, maxPage + 1)} 页 · ${S.results.merged ? '两平台合计约 ' + num(total) + ' 个（同名已合并）' : '约 ' + num(total) + ' 个结果'}</span>
        <button class="btn sm" ${page >= maxPage ? 'disabled' : ''} data-act="page" data-page="${page + 1}">下一页</button>
      </div>`;
  }

  const hint = S.results && S.results.query && S.results.query.hits && S.results.query.hits.length && !isFavMode
    ? `<div class="hint-line">中文关键词已关联英文检索：
        ${S.results.query.hits.slice(0, 6).map(h => `<span class="pill">${esc(h.cn)} → ${esc(h.en)}</span>`).join('')}
        <span class="muted">（实际检索：${esc(S.results.query.en || S.results.query.raw)}）</span></div>` : '';

  return `<div class="section">
    <div class="tabs">${tabs}</div>
    ${isFavMode ? `<div class="searchbar">
        <div class="input-wrap">
          <svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.2-3.2"/></svg>
          <input class="input" id="rq" placeholder="在收藏里搜索…" value="${esc(s.q)}">
        </div>
        <button class="btn" data-act="search">筛选</button>
      </div>` : `<div class="searchbar">
      <div class="input-wrap">
        <svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.2-3.2"/></svg>
        <input class="input" id="rq" placeholder="输入中文或英文关键词，如：钠 / 优化 / create / 生存整合包" value="${esc(s.q)}">
      </div>
      <button class="btn primary" data-act="search">搜索</button>
    </div>
    <div class="filter-panel open">
      <div class="filters mb12">
        <select class="input" id="fsource">
          <option value="modrinth" ${s.source === 'modrinth' ? 'selected' : ''}>Modrinth（推荐）</option>
          <option value="curseforge" ${s.source === 'curseforge' ? 'selected' : ''}>CurseForge（较慢）</option>
        </select>
        <select class="input" id="fmc"><option value="">全部游戏版本</option>${mcOpts}</select>
        ${loaders ? `<select class="input" id="floader">${loaderOpts}</select>` : ''}
        <select class="input" id="fsort">
          <option value="relevance" ${s.sort === 'relevance' ? 'selected' : ''}>相关度</option>
          <option value="downloads" ${s.sort === 'downloads' ? 'selected' : ''}>下载量</option>
          <option value="follows" ${s.sort === 'follows' ? 'selected' : ''}>收藏数</option>
          <option value="updated" ${s.sort === 'updated' ? 'selected' : ''}>最近更新</option>
          <option value="newest" ${s.sort === 'newest' ? 'selected' : ''}>最新发布</option>
        </select>
      </div>
      <div id="catRow">${catChips()}</div>
    </div>`}
    ${S.online === false ? `<div class="tip-bar" style="background:var(--surface-2);color:var(--text-2)">📡 当前离线，搜索和下载用不了。已经装好的游戏、模组、存档都不受影响，可以直接启动游玩。</div>` : ''}
    ${S.kind === 'modpack' ? `<div class="tip-bar">📦 已经有整合包文件了？<b>直接拖到窗口任意位置</b>就能导入，不用先点按钮
      <button class="btn sm" data-act="openImport" style="margin-left:auto">打开导入</button></div>` : ''}
    ${isFavMode ? `<div id="catRow">${catChips()}</div>` : ''}
    ${hint}
    ${body}
  </div>`;
}

function bindResourceSearch() {
  const q = $('#rq');
  if (q) {
    q.addEventListener('keydown', e => { if (e.key === 'Enter') doSearch(); });
    const f = $('#fsource');
    if (f) f.onchange = () => { S.search.source = f.value; localStorage.setItem('ysxm-source', f.value); doSearch(true); };
    const fmc = $('#fmc');
    if (fmc) fmc.onchange = () => { S.search.mc = fmc.value; doSearch(true); };
    const fl = $('#floader');
    if (fl) fl.onchange = () => { S.search.loader = fl.value; doSearch(true); };
    const fs = $('#fsort');
    if (fs) fs.onchange = () => { S.search.sort = fs.value; doSearch(true); };
  }
}

function downloadTargetBar() {
  const cur = S.cur;
  const insts = (S.state && S.state.instances) || [];
  if (!insts.length) return '';
  if (!cur) return `<div class="tip-bar">⬇️ 还没有当前实例，先去首页新建一个实例，下载的资源会自动放进去。</div>`;
  const others = insts.filter(i => i.id !== cur.id);
  return `<div class="tip-bar">⬇️ 下载到：<b>${esc(cur.name)}</b>
      <span class="muted" style="font-size:12px">（${esc(cur.mcVersion || '')} · ${esc(LOADER_LABEL[cur.loader] || cur.loader || '原版')}，${KIND_LABEL[S.kind] || '资源'}会存进 ${esc(SUBDIR_LABEL[S.kind] || '对应文件夹')}）</span>
      ${others.length ? `<select class="input" id="dlTarget" style="width:auto;min-width:140px;margin-left:auto">
          <option value="${cur.id}" selected>换一个实例…</option>
          ${others.map(i => `<option value="${i.id}">${esc(i.name)}</option>`).join('')}
        </select>` : '<span style="margin-left:auto"></span>'}
    </div>`;
}

let _lastWarm = 0;
function warmResources() {
  // 鼠标移到「下载」或启动后预热默认列表，60 秒内只做一次。
  if (Date.now() - _lastWarm < 60000) return;
  _lastWarm = Date.now();
  const warm = { source: 'modrinth', kind: 'mod', q: '', mc: '', loader: '',
                 sort: 'relevance', page: 0, limit: 20 };
  GET('search', warm).catch(() => { });
  GET('categories', { source: 'modrinth', kind: 'mod' }).catch(() => { });
}

async function doSearch(reset) {
  if (reset) S.search.page = 0;
  S.search.q = ($('#rq') && $('#rq').value || '').trim();
  if ($('#fsource')) {
    const src = $('#fsource').value;
    if (src !== S.search.source) { S.search.cats = []; S.search.source = src; }
  }
  if ($('#fmc')) S.search.mc = $('#fmc').value;
  if ($('#floader')) S.search.loader = $('#floader').value;
  if ($('#fsort')) S.search.sort = $('#fsort').value;
  S.loading = true;
  renderView();
  try {
    const j = await GET('search', {
      source: S.search.source, kind: S.kind, q: S.search.q,
      mc: S.search.mc, loader: S.search.loader, sort: S.search.sort, page: S.search.page,
      cats: (S.search.cats || []).join(','),
      catmode: S.catMulti ? 'all' : 'any',
    });
    S.results = j;
    if (j.note) toast(j.note, '');
  } catch (e) {
    S.results = null;
    toast('搜索失败：' + e.message, 'err');
  }
  S.loading = false;
  renderView();
}

/* ---------------- 详情弹窗 ---------------- */
async function openDetail(idx) {
  const it = S.results.items[idx];
  if (!it) return;
  openDetailItem(it, S.kind, idx);
}

async function openDetailItem(it, kind, idx) {
  if (!it) return;
  S.detail = { item: it, idx: (idx === undefined ? -1 : idx), kind: kind || it.projectType || 'mod', project: null, versions: null, loading: true, rawBody: '' };
  openModal(`<div class="modal wide">
    <div class="modal-head"><h3>${esc(it.name)}</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body"><div class="empty"><div class="spinner"></div></div></div>
  </div>`);
  try {
    const p = await GET('project', { source: it.source, id: it.id });
    S.detail.project = p.data;
    // 项目接口拿到的才是最新图标地址：同步回列表项，详情页 / 下次重绘都用新图，
    // 不再被搜索结果里那份旧 iconLocal 带偏
    const pd = p.data || {};
    if (pd.icon) {
      it.icon = pd.icon;
      it.iconLocal = pd.iconLocal || '';
      const card = idx >= 0 ? document.querySelector(`#view .res-card[data-idx="${idx}"] img`) : null;
      if (card) card.src = pd.iconLocal || pd.icon;
      // 已收藏的项：同步内存 + 落盘，退出详情后收藏卡片也是新图标
      const favKey = it.source + ':' + it.id;
      const favs = (S.state && S.state.favorites) || [];
      const favIdx = favs.findIndex(f => f.key === favKey);
      if (favIdx >= 0) {
        favs[favIdx].icon = pd.icon;
        favs[favIdx].iconLocal = pd.iconLocal || '';
        if (pd.name) favs[favIdx].name = pd.name;
        if (pd.summary) favs[favIdx].summary = pd.summary;
        const fcard = document.querySelector(`#view .res-card[data-act="favDetail"][data-idx="${favIdx}"] img`);
        if (fcard) fcard.src = pd.iconLocal || pd.icon;
        POST('favorite/update', {
          source: it.source, id: it.id, icon: pd.icon,
          iconLocal: pd.iconLocal || '', name: pd.name, summary: pd.summary,
        }).catch(() => { });
      }
    }
  } catch (e) { S.detail.project = it; }
  renderDetail();
  try {
    const v = await GET('project_versions', { source: it.source, id: it.id, mc: S.search.mc || '', loader: S.search.loader || '' });
    S.detail.versions = v.data || [];
  } catch (e) { S.detail.versions = []; }
  S.detail.loading = false;
  renderDetail();
}

/* 第三方（CurseForge 等）返回的 HTML 介绍：只保留安全的排版标签。
   以前仅用正则删 <script>，onerror / javascript: 之类照样会被 innerHTML 执行；
   结合本地服务无鉴权，等于打开一个模组详情页就可能替用户调用本地接口。 */
function sanitizeDescHtml(html) {
  const ALLOW = new Set(['P', 'BR', 'B', 'I', 'U', 'STRONG', 'EM', 'H1', 'H2', 'H3', 'H4',
    'UL', 'OL', 'LI', 'A', 'IMG', 'CODE', 'PRE', 'BLOCKQUOTE', 'HR', 'SPAN', 'DIV',
    'TABLE', 'THEAD', 'TBODY', 'TR', 'TD', 'TH', 'SUP', 'SUB', 'CENTER', 'SMALL']);
  const DROP = new Set(['SCRIPT', 'STYLE', 'IFRAME', 'OBJECT', 'EMBED', 'FORM', 'INPUT',
    'BUTTON', 'SVG', 'MATH', 'LINK', 'META', 'BASE', 'NOSCRIPT', 'TEMPLATE']);
  const OK_URL = /^(https?:\/\/|\/\/|\/|#|data:image\/(png|jpe?g|gif|webp);base64,)/i;
  let doc;
  try {
    doc = new DOMParser().parseFromString('<div id="__root">' + String(html || '') + '</div>', 'text/html');
  } catch (e) { return ''; }
  const root = doc.getElementById('__root');
  if (!root) return '';
  const walk = (node) => {
    Array.from(node.children).forEach(el => {
      if (DROP.has(el.tagName) || !ALLOW.has(el.tagName)) { el.remove(); return; }
      Array.from(el.attributes).forEach(a => {
        const n = a.name.toLowerCase();
        if (n.startsWith('on') || n === 'style' || n === 'srcdoc' || n === 'formaction') {
          el.removeAttribute(a.name); return;
        }
        if (n === 'href' || n === 'src') {
          if (!OK_URL.test(a.value.trim())) { el.removeAttribute(a.name); return; }
        } else if (n !== 'alt' && n !== 'title' && n !== 'width' && n !== 'height') {
          el.removeAttribute(a.name); return;
        }
      });
      if (el.tagName === 'A') {
        el.setAttribute('target', '_blank');
        el.setAttribute('rel', 'noopener noreferrer');
      }
      walk(el);
    });
  };
  walk(root);
  return root.innerHTML;
}

function mdToHtml(md) {
  let s = esc(md);
  s = s.replace(/```([\s\S]*?)```/g, (m, c) => '<pre style="white-space:pre-wrap;background:var(--surface-2);padding:10px;border-radius:8px;font-size:11.5px">' + c + '</pre>');
  s = s.replace(/^#{1,4}\s*(.+)$/gm, '<h3>$1</h3>');
  s = s.replace(/\*\*([^*]+)\*\*/g, '<b>$1</b>');
  s = s.replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<i>$2</i>');
  s = s.replace(/!\[[^\]]*\]\(([^)]+)\)/g, '');
  s = s.replace(/\[([^\]]+)\]\(([^)]+)\)/g, (m, txt, href) =>
    /^(https?:\/\/|\/\/|\/|#)/i.test(href)
      ? '<a href="' + href + '" target="_blank" rel="noopener noreferrer">' + txt + '</a>'
      : txt);   // javascript: / data: 等协议直接降级为纯文本
  s = s.replace(/^\s*[-*]\s+(.+)$/gm, '<li>$1</li>');
  s = s.replace(/(<li>[\s\S]*?<\/li>)(?!\s*<li>)/g, '<ul>$1</ul>');
  s = s.replace(/\n{2,}/g, '</p><p>');
  s = s.replace(/\n/g, '<br>');
  return '<p>' + s + '</p>';
}

function renderDetail() {
  const d = S.detail;
  if (!d) return;
  const p = d.project || d.item;
  const it = d.item;
  const kind = d.kind || S.kind;
  const rawBody = p.body || '';
  if (S.detail) S.detail.rawBody = rawBody;
  const bodyHtml = (it.source === 'modrinth' ? mdToHtml(rawBody)
    : sanitizeDescHtml(rawBody));
  const favKeys = new Set(((S.state && S.state.favorites) || []).map(f => f.key));
  const isFavDetail = favKeys.has(it.source + ':' + it.id);
  const vers = d.versions;
  const verHtml = d.loading && !vers
    ? `<div class="flex center gap8 muted"><div class="spinner"></div> 加载可用版本…</div>`
    : (!vers || !vers.length)
      ? `<div class="muted" style="font-size:12.5px">当前筛选条件下没有可用文件，试试在搜索页清空「游戏版本 / 加载器」筛选。</div>`
      : vers.slice(0, 25).map((v, i) => {
        const f = v.file || {};
        const isPack = kind === 'modpack';
        const depN = (v.dependencies || []).filter(x => x && (
          x.dependency_type === 'required' || x.relationType === 3)).length;
        return `<div class="vitem" style="cursor:default">
          <div style="min-width:0">
            <div style="font-weight:600;font-size:12.5px" class="nowrap">${esc(v.name || v.number || '')}</div>
            <div class="muted" style="font-size:11.5px;margin-top:3px">
              ${(v.gameVersions || []).slice(0, 4).map(x => esc(x)).join(' · ')} ${f.size ? '· ' + size(f.size) : ''} ${v.type ? '· ' + esc(v.type) : ''}
              ${depN ? `<span class="dep-link" data-act="depView" data-idx="${i}" title="查看并单独下载这个版本声明的前置">需 ${depN} 个前置 ›</span>` : ''}
            </div>
          </div>
          <div class="flex gap8">
            <button class="btn sm ${isPack ? 'primary' : ''}" data-act="${isPack ? 'installPack' : 'downloadFile'}" data-idx="${i}">
              ${isPack ? '安装整合包' : '下载'}</button>
            <button class="btn sm" data-act="${isPack ? 'installPackTo' : 'downloadFileTo'}" data-idx="${i}"
                    title="${isPack ? '自己选安装位置' : '自己选保存位置'}">${isPack ? '安装到…' : '下载到…'}</button>
          </div>
        </div>`;
      }).join('');

  openModal(`<div class="modal wide">
    <div class="modal-head">
      <div class="flex center gap12">
        ${iconHtml(p, 'res-icon', 'width:38px;height:38px;border-radius:9px;object-fit:cover')}
        <div><h3>${esc(p.name || it.name)}</h3>
          <div class="muted" style="font-size:11.5px;margin-top:2px">
            ${it.source === 'modrinth' ? 'Modrinth' : 'CurseForge'} · ⬇ ${num(p.downloads || it.downloads)} · ❤ ${num(p.follows || it.follows)}
          </div>
        </div>
      </div>
      <div class="flex center gap8">
        <button class="btn sm ${isFavDetail ? 'danger' : ''}" data-act="favToggleDetail">${isFavDetail ? '♥ 已收藏' : '♡ 收藏'}</button>
        <button class="icon-btn sm" data-act="closeModal">✕</button>
      </div>
    </div>
    <div class="modal-body">
      ${(it.dupes || []).length ? `<div class="flex gap8 wrap mb12">
        <span class="muted" style="font-size:12px">这个资源两个平台都有，当前显示的是 ${it.source === 'modrinth' ? 'Modrinth' : 'CurseForge'} 版：</span>
        ${it.dupes.map((dp, i) => `<button class="btn sm" data-act="switchSrc" data-idx="${i}">改用 ${dp.source === 'curseforge' ? 'CurseForge' : 'Modrinth'} 版（⬇ ${num(dp.downloads)}）</button>`).join('')}
      </div>` : ''}
      <div class="flex gap8 wrap mb12">
        ${(it.loaders || []).map(l => `<span class="tag blue">${esc(l)}</span>`).join('')}
        ${(p.versions || it.versions || []).slice(0, 8).map(v => `<span class="tag grey">${esc(v)}</span>`).join('')}
      </div>
      <p id="detailSummary" style="font-size:13px;color:var(--text-2);line-height:1.7;margin:0 0 12px">${esc(p.summary || it.summary || '')}</p>
      <div id="mcmodBox" class="mb12"></div>
      <div class="flex gap8 wrap mb12">
        <a class="btn sm" href="${esc('https://search.mcmod.cn/s?key=' + encodeURIComponent(p.name || it.name || ''))}" target="_blank">📖 MC百科</a>
        ${it.url ? `<a class="btn sm" href="${esc(it.url)}" target="_blank">${it.source === 'curseforge' ? 'CurseForge 项目页' : 'Modrinth 项目页'}</a>` : ''}
        ${p.source_url ? `<a class="btn sm" href="${esc(p.source_url)}" target="_blank">源码仓库</a>` : ''}
      </div>
      <div class="section-head" style="margin-bottom:8px"><h2>可用文件 <span class="count">${vers ? vers.length : ''}</span></h2>
        <span class="muted" style="font-size:11.5px">${kind === 'modpack' ? '点击将自动创建实例并安装' : '下载到当前实例'}</span></div>
      <div class="vlist" style="max-height:280px">${verHtml}</div>
      ${bodyHtml ? `<details class="mt16" id="bodyBox"><summary style="cursor:pointer;font-size:13px;font-weight:600">项目介绍 <span class="muted" style="font-weight:400;font-size:11.5px">（英文可点下方按钮翻译）</span></summary>
        <div class="mt8"><button class="btn sm" data-act="trBody">🌐 翻译这段介绍</button></div>
        <div class="desc-html mt8" id="detailBody">${bodyHtml}</div></details>` : ''}
    </div>
  </div>`);
  translateDetailSummary(p, it);
  loadMcmod(p, it);
}

async function loadMcmod(p, it) {
  const box = document.getElementById('mcmodBox');
  if (!box) return;
  const name = p.name || it.name || '';
  if (!name) return;
  box.innerHTML = '<div class="muted flex center gap8" style="font-size:12px"><span class="spinner"></span> 正在查询 MC百科…</div>';
  try {
    const j = await GET('mcmod', { name });
    const d = j.data || {};
    if (!document.getElementById('mcmodBox')) return;
    if (d.found && d.summary) {
      box.innerHTML = `<div class="scan-card" style="margin-top:0">
        <div class="flex between center" style="margin-bottom:6px;gap:8px">
          <b style="font-size:12.5px">📖 MC百科 · 中文介绍</b>
          <a class="btn sm" href="${esc(d.url)}" target="_blank">打开完整页面 ↗</a>
        </div>
        <div style="font-size:12.5px;line-height:1.75;color:var(--text-2)">${esc(d.summary)}</div>
        <div class="muted" style="font-size:11px;margin-top:6px">来源：MC百科 · ${esc(d.title || '')}</div>
      </div>`;
    } else {
      box.innerHTML = `<a class="btn sm" href="${esc(d.url || ('https://search.mcmod.cn/s?key=' + encodeURIComponent(name)))}" target="_blank">🔍 在 MC百科搜索「${esc(name)}」</a>`;
    }
  } catch (e) {
    box.innerHTML = '';
  }
}

async function translateDetailSummary(p, it) {
  const el = document.getElementById('detailSummary');
  if (!el || !trOn()) return;
  const text = (p && p.summary) || (it && it.summary) || '';
  if (!looksEnglish(text)) return;
  if (!S.detail) return;
  S.detail.zhSummary = null;
  const zh = await trOne(text);
  const cur = document.getElementById('detailSummary');
  if (!cur) return;
  if (!zh || zh === text) { cur.textContent = text; return; }
  S.detail.zhSummary = zh;
  S.detail.originSummary = text;
  cur.innerHTML = esc(zh) + ' <span class="tag grey" id="trBadge" style="cursor:pointer;margin-left:4px">机翻 · 点看原文</span>';
  const badge = document.getElementById('trBadge');
  if (badge) badge.onclick = () => {
    const showingOrigin = cur.dataset.origin === '1';
    cur.innerHTML = esc(showingOrigin ? S.detail.zhSummary : S.detail.originSummary) +
      ' <span class="tag grey" id="trBadge" style="cursor:pointer;margin-left:4px">' +
      (showingOrigin ? '机翻 · 点看原文' : '原文 · 点看中文') + '</span>';
    cur.dataset.origin = showingOrigin ? '0' : '1';
    const b2 = document.getElementById('trBadge');
    if (b2) b2.onclick = badge.onclick;
  };
}

/* ---------------- Java ---------------- */
function renderJava() {
  const st = S.state;
  const js = (st && st.java) || [];
  const rows = js.map(j => `<div class="java-row">
      <div class="java-badge">${j.major}</div>
      <div class="grow" style="min-width:0">
        <div class="flex center gap8"><b style="font-size:13.5px">Java ${esc(j.version)}</b>
          <span class="tag grey">${esc(j.vendor)}</span><span class="tag grey">${esc(j.arch)} 位</span>${j.custom ? '<span class="tag blue">手动添加</span>' : ''}</div>
        <div class="java-path">${esc(j.path)}</div>
      </div>
      ${j.custom ? `<button class="btn sm" data-act="javaRemove" data-path="${esc(j.path)}">移除</button>` : ''}
      <button class="btn sm" data-act="openJavaDir" data-path="${esc(j.path)}">打开目录</button>
    </div>`).join('') || `<div class="pad muted">尚未检测到 Java，可以在下方一键下载，或手动添加。</div>`;

  if (!S.javaAvail && !S.javaAvailLoading) {
    S.javaAvailLoading = true;
    GET('java_available').then(j => {
      S.javaAvail = j.data || []; S.javaAvailLoading = false;
      if (S.view === 'java') renderView();
    }).catch(() => { S.javaAvailLoading = false; S.javaAvail = []; });
  }
  const DESC = {
    8: '适用于 1.16.5 及更早版本 / 老 Forge 整合包',
    16: '适用于 1.17 ~ 1.17.1',
    17: '适用于 1.18 ~ 1.20.4',
    21: '适用于 1.20.5 ~ 1.21.x',
    25: '适用于 26.x 及更新版本',
  };
  const avail = (S.javaAvail || []).filter(a => a.major >= 8);
  let cards;
  if (!S.javaAvail && S.javaAvailLoading) {
    cards = `<div class="dl-card"><div class="flex center gap8 muted"><div class="spinner"></div> 获取可下载版本…</div></div>`;
  } else if (!avail.length) {
    cards = `<div class="dl-card">无法获取官方运行时列表，请检查网络后重试。</div>`;
  } else {
    cards = avail.map(a => {
      const have = js.some(j => j.major === a.major);
      return `<div class="dl-card">
      <div class="flex between center" style="flex-wrap:wrap;gap:6px"><span class="big">Java ${a.major}</span><span class="tag green">官方 ${esc(a.version)}</span>${have ? '<span class="tag grey">已安装</span>' : ''}</div>
      <div class="muted" style="font-size:12px;line-height:1.6">${esc(DESC[a.major] || '通用运行时')}</div>
      <button class="btn sm ${have ? '' : 'primary'}" data-act="javaDownload" data-major="${a.major}">
        ${have ? '重新下载' : '一键下载'}</button>
    </div>`;
    }).join('');
  }

  return `<div class="section">
    <div class="section-head"><h2>本机 Java <span class="count">${js.length}</span></h2>
      <div class="flex gap8">
        <button class="btn sm" data-act="javaAdd" title="Zulu / GraalVM 等解压版扫不到时，直接指定 java.exe">+ 手动添加 java.exe</button>
        <button class="btn sm" data-act="javaScan">重新扫描</button>
      </div></div>
    <div class="card">${rows}</div>
    <p class="muted mt12" style="font-size:12px;line-height:1.6">自动识别常见发行版并扫描各盘；解压版扫不到时点「手动添加 java.exe」指定即可。启动前会自动选匹配版本的 Java。</p>
  </div>

  <div class="section">
    <div class="section-head"><h2>下载 Java 运行时</h2>
      <span class="muted" style="font-size:12px">来源：Mojang 官方运行时，单个约 40–90 MB</span></div>
    <div class="dl-grid">${cards}</div>
  </div>

  <div class="section">
    <div class="section-head"><h2>版本对应关系</h2></div>
    <div class="card pad" style="font-size:12.5px;color:var(--text-2);line-height:2">
      <div>· <b>Minecraft 26.x 及更新</b> → 需要 Java 25</div>
      <div>· <b>1.20.5 ~ 1.21.x</b> → 需要 Java 21</div>
      <div>· <b>1.18 ~ 1.20.4</b> → 需要 Java 17</div>
      <div>· <b>1.17 ~ 1.17.1</b> → 需要 Java 16 / 17</div>
      <div>· <b>1.16.5 及更早</b> → 需要 Java 8</div>
    </div>
  </div>`;
}

/* ---------------- 账号 ---------------- */
function renderAccount() {
  const st = S.state;
  const accs = st.accounts || [];
  const cur = st.currentAccount;
  const list = accs.map(a => `<div class="acct-item ${cur && cur.id === a.id ? 'active' : ''}">
      <span class="avatar skin-box ${a.skin ? 'has-skin' : ''}" style="width:34px;height:34px;font-size:13px">${
        skinAvatarHtml(a, 34, (a.name || '?')[0].toUpperCase())}</span>
      <div class="grow">
        <div style="font-weight:600;font-size:13.5px">${esc(accShowName(a))}</div>
        <div class="muted" style="font-size:11.5px">${a.type === 'microsoft' ? '微软正版账号' : '离线账号'} · ${esc((a.uuid || '').slice(0, 8))}…${a.skinLocal ? ' · 本地皮肤' : ''}</div>
      </div>
      <button class="btn sm" data-act="acctSkin" data-id="${esc(a.id)}" title="导入本地皮肤">皮肤</button>
      ${cur && cur.id === a.id ? '<span class="tag green">当前</span>' : `<button class="btn sm" data-act="switchAccount" data-id="${a.id}">使用</button>`}
      <button class="icon-btn sm" data-act="removeAccount" data-id="${a.id}" title="移除">✕</button>
    </div>`).join('') || `<div class="card pad muted" style="box-shadow:none">还没有任何账号</div>`;

  const ms = S.ms;
  const msBox = ms ? `<div class="device-box">
      <div class="grow">
        <div class="muted" style="font-size:12px">在浏览器中打开下面的网址，输入设备码完成登录：</div>
        <div class="mt8" style="font-size:13px"><a href="${esc(ms.verification_uri)}" target="_blank" style="color:var(--accent-text);font-weight:600">${esc(ms.verification_uri)}</a></div>
        <div class="mt8" style="font-size:12px;color:var(--text-3)">${esc(ms.message || '等待授权中…')}</div>
      </div>
      <div class="right">
        <div class="device-code">${esc(ms.user_code || '')}</div>
        <button class="btn sm mt8" data-act="copyCode" data-code="${esc(ms.user_code || '')}">复制设备码</button>
      </div>
    </div>` : '';

  return `<div class="section">
    <div class="section-head"><h2>已添加的账号 <span class="count">${accs.length}</span></h2></div>
    <div class="acct-list">${list}</div>
  </div>

  <div class="section">
    <div class="section-head"><h2>离线登录</h2></div>
    <div class="card pad">
      <p class="muted" style="font-size:12.5px;margin:0 0 12px">不需要购买游戏即可单机 / 局域网联机。名字会作为游戏内 ID。</p>
      <div class="flex gap8">
        <input class="input" id="offlineName" placeholder="输入玩家名（1-16 个字符）" style="padding-left:12px;flex:1;min-width:0">
        <button class="btn primary" data-act="offlineLogin">添加离线账号</button>
      </div>
    </div>
  </div>

  <div class="section">
    <div class="section-head"><h2>微软正版登录</h2></div>
    <div class="card pad">
      <p class="muted" style="font-size:12.5px;margin:0 0 12px;line-height:1.7">
        使用微软账号（需已购买 Minecraft Java 版）登录，可进入正版服务器。<br>
        采用设备码授权：启动器给出 8 位设备码，你在浏览器输入即可，无需在启动器里输入密码。
      </p>
      ${ms ? msBox : `<button class="btn primary" data-act="msStart">获取设备码并登录</button>`}
      ${ms && ms.status === 'error' ? `<div class="mt12" style="color:var(--danger);font-size:12.5px">${esc(ms.error)}</div>` : ''}
      <details class="ms-name-faq mt12">
        <summary>授权页显示别的启动器名字？点这里看原因</summary>
        <div>微软授权页上的应用名由 Client ID 决定，不影响登录安全。想换成 Voxel Launcher，用自己的免费 Azure 应用注册一个 Client ID 即可。
          <div class="flex gap8 mt8"><button class="btn sm" data-act="msGuide">看注册步骤</button></div>
        </div>
      </details>
      <details class="mt12">
        <summary class="muted" style="font-size:12px;cursor:pointer">已经注册好了？填自定义 Client ID</summary>
        <div class="mt8" style="font-size:12px;line-height:1.8;color:var(--text-2)">
          不需要客户端密码，只要「应用程序（客户端）ID」。填完保存，再点「获取设备码并登录」即可。
          <div class="flex gap8 mt8">
            <input class="input" id="clientIdInput" placeholder="粘贴你的 Client ID" style="padding-left:12px" value="${esc(S.state.settings.msClientId || '')}">
            <button class="btn sm" data-act="saveClientId">保存</button>
          </div>
        </div>
      </details>
    </div>
  </div>`;
}

/* ---------------- 设置 ---------------- */
function renderSettings() {
  const s = S.state.settings;
  const bgStyle = bgStyleOf(s);
  const m = S.state.memory;
  const insts = S.state.instances || [];
  const instOpts = insts.map(i => `<option value="${i.id}" ${s.lastInstance === i.id ? 'selected' : ''}>${esc(i.name)}</option>`).join('');
  const cur = S.cur || insts.find(i => i.id === s.lastInstance) || null;

  const instForm = !cur ? `<div class="card pad muted" style="font-size:12.5px">
      还没有实例。先去「版本选择」新建一个，这里就会出现它的启动设置。
    </div>` : `<div class="card pad">
      <div class="setting-row" style="border-top:none">
        <div class="setting-label"><b>实例名称</b><span>${esc(cur.mcVersion || '')} · ${esc(LOADER_LABEL[cur.loader] || '原版')}${
          cur.loaderVersion ? ' ' + esc(cur.loaderVersion) : ''}</span></div>
        <div class="setting-ctl" style="max-width:360px;width:100%">
          <input class="input" id="iName" value="${esc(cur.name)}" style="width:100%;padding-left:12px">
        </div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>内存分配</b><span>这个实例单独的内存上限（MB）</span></div>
        <div class="setting-ctl">
          <div class="flex center gap12 wrap">
            <input class="input" id="iMem" type="number" min="512" step="512" style="width:120px"
                   value="${cur.memoryMB || m.auto}" ${cur.autoMemory ? 'disabled' : ''}>
            <label class="flex center gap8" style="font-size:12.5px;cursor:pointer">
              <input type="checkbox" id="iAuto" ${cur.autoMemory ? 'checked' : ''}> 自动（${(m.auto / 1024).toFixed(1)} GB）
            </label>
          </div>
        </div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>Java 路径</b><span>留空自动选择；当前版本建议 Java ${needJava(cur.mcVersion)}</span></div>
        <div class="setting-ctl" style="max-width:520px;width:100%">
          <div class="flex gap8">
            <input class="input" id="iJava" value="${esc(cur.javaPath || '')}" placeholder="自动" style="flex:1;padding-left:12px">
            <button class="btn sm" data-act="pickJavaFor" data-id="${cur.id}"
                    style="flex:none;white-space:nowrap">检测</button>
          </div>
        </div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>额外 JVM 参数</b><span>留空则用上面的默认值</span></div>
        <div class="setting-ctl" style="max-width:520px;width:100%">
          <textarea class="input" id="iJvm" rows="2" style="width:100%"
                    placeholder="例如 -XX:+UseZGC">${esc(cur.extraJvmArgs || '')}</textarea>
        </div>
      </div>
      <div class="flex gap8 wrap mt8">
        <button class="btn primary" data-act="saveInst" data-id="${cur.id}">保存实例设置</button>
        <button class="btn" data-act="goInst" data-id="${cur.id}">打开版本设置</button>
      </div>
    </div>`;

  return `<div class="settings-page"><div class="section">
    <div class="section-head"><h2>当前实例 <span class="count">${cur ? esc(cur.name) : '无'}</span></h2></div>
    ${instForm}
  </div>

  <div class="section">
    <div class="section-head"><h2>下载与网络</h2></div>
    <div class="card pad" style="padding-top:4px;padding-bottom:4px">
      <div class="setting-row">
        <div class="setting-label"><b>下载源</b><span>官方源较慢时可切到 BMCLAPI 国内镜像；自动模式会失败后自动回退</span></div>
        <div class="setting-ctl">
          <select class="input" id="setSource">
            <option value="auto" ${s.downloadSource === 'auto' ? 'selected' : ''}>自动（推荐）</option>
            <option value="official" ${s.downloadSource === 'official' ? 'selected' : ''}>仅官方源</option>
            <option value="mirror" ${s.downloadSource === 'mirror' ? 'selected' : ''}>仅国内镜像</option>
          </select>
        </div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>并发下载数</b><span>默认 24。网络好可调到 48~96，追求极限速度可到 128；老电脑或边玩边下就调低到 8~12</span></div>
        <div class="setting-ctl"><input class="input" id="setConcurrent" type="number" min="4" max="128" value="${s.concurrentDownloads || 24}" style="width:90px"></div>
      </div>
    </div>
  </div>


  <div class="section">
    <div class="section-head"><h2>游戏与内存</h2></div>
    <div class="card pad" style="padding-top:4px;padding-bottom:4px">
      <div class="setting-row">
        <div class="setting-label"><b>启动游戏时自动设为简体中文</b><span>只写一次 lang 行，其它设置原样保留；按版本自动选语言码，避免老版本崩溃</span></div>
        <div class="setting-ctl"><label class="switch"><input type="checkbox" id="setAutoLang" ${s.autoGameLang !== false ? 'checked' : ''}><i></i></label></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>自动分配内存</b><span>全局设置，改动会应用到全部实例。按物理内存智能分配（推荐 ${(m.auto / 1024).toFixed(1)} GB / 共 ${(m.total / 1024).toFixed(0)} GB）</span></div>
        <div class="setting-ctl"><label class="switch"><input type="checkbox" id="setAutoMem" ${s.autoMemory ? 'checked' : ''}><i></i></label></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>默认手动内存</b><span>关闭自动分配时全部实例使用这个值（MB），也会同步覆盖每个实例单独设的内存</span></div>
        <div class="setting-ctl"><input class="input" id="setDefMem" type="number" min="512" step="512" value="${s.defaultMemoryMB || m.auto}" style="width:120px"></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>默认 JVM 参数</b><span>每个实例可单独覆盖；留空则不带额外参数</span></div>
        <div class="setting-ctl" style="max-width:520px;width:100%"><textarea class="input" id="setJvm" rows="3" style="width:100%">${esc(s.jvmArgs || '')}</textarea></div>
      </div>
    </div>
  </div>

  <div class="section">
    <div class="section-head"><h2>界面</h2></div>
    <div class="card pad" style="padding-top:4px;padding-bottom:4px">
      <div class="setting-row">
        <div class="setting-label"><b>主题色</b><span>点色块或自己选颜色，立即生效；界面固定为浅色</span></div>
        <div class="setting-ctl color-ctl">
          <input type="color" id="setAccentColor" value="${esc(s.accentColor || '#0068d6')}" title="自定义主题色">
          <div class="color-presets">
            ${['#0068d6', '#2f7d5b', '#b4453e', '#7a4fb3', '#b5741f', '#3f6f8f'].map(c =>
              `<button class="color-swatch ${((s.accentColor || '#0068d6').toLowerCase() === c) ? 'active' : ''}"
                style="background:${c}" title="${c}" data-act="setAccent" data-color="${c}"></button>`).join('')}
          </div>
        </div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>自动汉化资源简介</b><span>把模组 / 整合包的英文简介翻成中文（机器翻译，需联网）</span></div>
        <div class="setting-ctl"><label class="switch"><input type="checkbox" id="setTr" ${s.translateEnabled !== false ? 'checked' : ''}><i></i></label></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>背景样式</b><span>简约渐变（默认）/ 月夜湖畔 / 自定义图片 · 可关闭提升流畅度</span></div>
        <div class="setting-ctl">
          <select class="input" id="setBgStyle">
            <option value="minimal" ${bgStyle === 'minimal' ? 'selected' : ''}>简约渐变</option>
            <option value="scene" ${bgStyle === 'scene' ? 'selected' : ''}>月夜湖畔</option>
            <option value="custom" ${bgStyle === 'custom' ? 'selected' : ''}>自定义图片</option>
            <option value="off" ${bgStyle === 'off' ? 'selected' : ''}>关闭背景</option>
          </select>
        </div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>显示快照版本</b><span>版本库中列出快照 / 远古版本</span></div>
        <div class="setting-ctl"><label class="switch"><input type="checkbox" id="setSnap" ${s.showSnapshot ? 'checked' : ''}><i></i></label></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>显示 3D 角色</b><span>在首页背景空白处显示当前账号的 3D 皮肤小人（默认关闭）</span></div>
        <div class="setting-ctl"><label class="switch"><input type="checkbox" id="set3dChar" ${s.show3dChar ? 'checked' : ''}><i></i></label></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>自定义背景图</b><span>选一张本地图片当启动器背景；不设就是简约渐变或月夜湖畔</span>
          <span class="mono" style="font-size:11.5px">${s.bgImage ? '当前：自定义图片' : '当前：内置背景'}</span></div>
        <div class="setting-ctl">
          <div class="flex gap8">
            <button class="btn sm" data-act="pickBg">选择图片…</button>
            ${s.bgImage ? '<button class="btn sm" data-act="clearBg">恢复默认</button>' : ''}
          </div>
        </div>
      </div>
    </div>
    <div class="flex" style="margin-top:8px"><span class="muted" style="font-size:12px">改动会立即生效并自动保存，不需要再点保存</span></div>
  </div>

  <div class="section">
    <div class="section-head"><h2>目录</h2></div>
    <div class="card pad" style="padding-top:4px;padding-bottom:4px">
      <div class="setting-row">
        <div class="setting-label"><b>数据目录（安装位置）</b><span>游戏本体、模组、实例、Java、配置都放在这里，可以随时改到别的盘</span>
          <span class="mono" style="font-size:11.5px">${esc(S.state.app.baseDir)}</span></div>
        <div class="setting-ctl"><button class="btn sm" data-act="openDataDir">更改…</button></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>本机已有游戏</b><span>扫描所有磁盘（C/D/E/F…），找出以前用别的启动器装过的 Minecraft，可一键导入</span></div>
        <div class="setting-ctl"><button class="btn sm" data-act="openScan">扫描本机…</button></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>游戏根目录</b><span class="mono" style="font-size:11.5px">${esc(S.state.app.gameRoot)}</span></div>
        <div class="setting-ctl"><button class="btn sm" data-act="openGameRoot">打开</button></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>实例目录</b><span class="mono" style="font-size:11.5px">${esc(S.state.app.instanceRoot)}</span></div>
        <div class="setting-ctl"><button class="btn sm" data-act="openPath" data-path="${esc(S.state.app.instanceRoot)}">打开</button></div>
      </div>
      <div class="setting-row">
        <div class="setting-label"><b>日志目录</b><span class="mono" style="font-size:11.5px">${esc(S.state.app.baseDir)}\\日志</span></div>
        <div class="setting-ctl"><button class="btn sm" data-act="openPath" data-path="${esc(S.state.app.baseDir)}\\日志">打开</button></div>
      </div>
    </div>
    <div class="flex between center mt16">
      <span class="muted" style="font-size:12px">${esc(S.state.app.name)} v${esc(S.state.app.version)} · 本地运行，数据只保存在这台电脑上</span>
    </div>
  </div></div>`;
}

/* ---------------- 设置：改动即生效 ---------------- */
const LIVE_SETTINGS = {
  setSource: { key: 'downloadSource', get: el => el.value },
  setConcurrent: { key: 'concurrentDownloads', get: el => Math.min(128, Math.max(4, Number(el.value) || 24)) },
  setAutoMem: { key: 'autoMemory', get: el => el.checked },
  setDefMem: { key: 'defaultMemoryMB', get: el => Number(el.value) || null },
  setJvm: { key: 'jvmArgs', get: el => el.value },
  setCfKey: { key: 'cfApiKey', get: el => el.value.trim() },
  setAccentColor: { key: 'accentColor', get: el => el.value },
  setTr: { key: 'translateEnabled', get: el => el.checked },
  setBgStyle: { key: 'bgStyle', get: el => el.value },
  setSnap: { key: 'showSnapshot', get: el => el.checked },
  set3dChar: { key: 'show3dChar', get: el => el.checked },
  setAutoLang: { key: 'autoGameLang', get: el => el.checked },
};

function bindSettingsLive() {
  Object.keys(LIVE_SETTINGS).forEach(id => {
    const el = document.getElementById(id);
    if (!el) return;
    el.addEventListener('change', async () => {
      const cfg = LIVE_SETTINGS[id];
      const val = cfg.get(el);
      try {
        await POST('settings', { [cfg.key]: val });
        if (S.state.settings) S.state.settings[cfg.key] = val;
        applySettingLive(cfg.key, val);
        toast('已生效', 'ok');
      } catch (e) {
        toast(e.message || String(e), 'err');
      }
    });
  });
  syncMemInputs();
}

function syncMemInputs() {
  const auto = document.getElementById('setAutoMem');
  const mem = document.getElementById('setDefMem');
  if (auto && mem) mem.disabled = auto.checked;
}

function applySettingLive(key, val) {
  if (key === 'cfApiKey') {
    if (S.view === 'resources') { S.results = null; doSearch(true); }
  }
  else if (key === 'accentColor') applyAccent(val);
  else if (key === 'bgStyle') applyBg(val);
  else if (key === 'show3dChar') syncSkin3d();
  else if (key === 'autoMemory') syncMemInputs();
  else if (key === 'showSnapshot') {
    S.versions = null;
    ensureVersions().then(() => { if (S.view === 'versions') renderView(); }).catch(() => { });
  }
}

/* ---------------- 日志 ---------------- */
function renderLogs() {
  const ts = Object.values(S.tasks);
  const rows = taskRowsHtml(ts.slice().reverse());

  const insts = S.state.instances || [];
  const instOpts = insts.map(i => `<option value="${i.id}">${esc(i.name)}</option>`).join('');

  return `<div class="section">
    <div class="section-head"><h2>游戏日志</h2>
      <div class="head-controls">
        ${insts.length ? `<select class="input" id="logInst" style="width:auto">${instOpts}</select>` : ''}
        <select class="input" id="logFile" style="width:auto;min-width:200px"><option value="">自动选择最新日志</option></select>
        <span class="head-sep"></span>
        <button class="btn sm" data-act="loadLog">刷新</button>
        <button class="btn sm" data-act="openLogDir">打开日志文件夹</button>
        <button class="btn sm danger" data-act="crash">崩溃分析</button>
      </div>
    </div>
    <div class="muted" id="logPath" style="font-size:11.5px;margin:2px 2px 8px;word-break:break-all"></div>
    <div class="log-box" id="logBox">正在加载…</div>
  </div>
  <div class="section">
    <div class="section-head"><h2>任务记录</h2>
      <span class="muted" style="font-size:12px">正在进行的任务会实时刷新进度</span></div>
    <div class="card" id="taskRows">${rows}</div>
  </div>`;
}

function taskRowsHtml(list) {
  return (list || []).map(t => {
    const stTxt = t.status === 'running' ? Math.round(t.percent || 0) + '%' :
      t.status === 'done' ? '完成' : t.status === 'error' ? '失败' : '已取消';
    const running = t.status === 'running';
    return `<div class="java-row">
      <div class="java-badge" style="font-size:12px">${t.status === 'done' ? '✓' : t.status === 'error' ? '!' : t.status === 'cancelled' ? '×' : '…'}</div>
      <div class="grow" style="min-width:0">
        <div class="flex center gap8"><b style="font-size:13px">${esc(t.title)}</b>
          <span class="tag ${t.status === 'error' ? 'red' : t.status === 'done' ? 'green' : 'blue'}">${stTxt}</span></div>
        <div class="muted" style="font-size:11.5px;margin-top:3px">${esc(t.message || '')}</div>
        ${running ? `<div class="progress" style="margin-top:6px"><i style="width:${Math.max(0, Math.min(100, t.percent || 0))}%"></i></div>` : ''}
      </div>
    </div>`;
  }).join('') || '<div class="pad muted">暂无任务记录</div>';
}

/* 日志页的任务记录：轮询后端全量任务，进度/状态实时变 */
async function refreshTaskRows() {
  if (S.view !== 'logs') return;
  let list = [];
  try {
    const j = await GET('tasks');
    list = j.data || [];
  } catch (e) { return; }
  // 合并进 S.tasks：既补齐历史任务，也让右下角面板能看到没轮到的那几个
  list.forEach(t => {
    if (S.dismissedTasks[t.id]) return;
    const old = S.tasks[t.id];
    S.tasks[t.id] = Object.assign({}, old || {}, t);
    if (old && old.logs) S.tasks[t.id].logs = old.logs;
  });
  const el = document.getElementById('taskRows');
  if (el) {
    const sig = list.map(t => t.id + '|' + t.status + '|' + Math.round(t.percent || 0)).join(',');
    if (el.dataset.sig !== sig) {
      el.dataset.sig = sig;
      el.innerHTML = taskRowsHtml(list);
    }
  }
  renderTasks();
}

/* ---------------- 弹窗 ---------------- */
/* 关掉浏览器的表单自动填充（搜索框会弹"保存的信息"挡住结果） */
function noAutofill(root) {
  (root || document).querySelectorAll('input, textarea').forEach(el => {
    el.setAttribute('autocomplete', 'off');
    el.setAttribute('autocorrect', 'off');
    el.setAttribute('autocapitalize', 'off');
    el.setAttribute('spellcheck', 'false');
    if (!el.getAttribute('name')) {
      el.setAttribute('name', 'f' + Math.random().toString(36).slice(2, 9));
    }
  });
}

function openModal(html) {
  const root = $('#modalRoot');
  root.innerHTML = `<div class="modal-mask" data-act="closeModal"></div>` + html;
  root.classList.add('open');
  noAutofill(root);
}
function closeModal() {
  if (typeof _upXhr !== 'undefined' && _upXhr) abortUpload();
  $('#modalRoot').classList.remove('open');
  $('#modalRoot').innerHTML = '';
}

/* ---------------- 模组前置依赖：下载前确认 ----------------
   平台只给「依赖哪个项目 / 哪个文件」，不给版本区间，所以这里只做
   「装没装 / 装的是不是同一个版本」的核对，并在弹窗里如实说明。 */
const DEP_GROUPS = [
  ['required', '必需前置'],
  ['optional', '可选前置'],
  ['incompatible', '冲突 / 不兼容'],
  ['embedded', '已内嵌（无需下载）'],
  ['unknown', '未分类依赖'],
];

function depSelfItem(ctx) {
  const f = ctx.version.file || {};
  return { url: f.url, fileName: f.name || 'download.bin' };
}
function depOneItem(x) {
  return { url: x.url, fileName: x.fileName || ((x.name || 'dependency') + '.jar') };
}
function depBadge(x) {
  if (x.type === 'incompatible') return '<span class="tag red">与之冲突</span>';
  if (x.status === 'match') return '<span class="tag blue">✓ 已装且版本一致</span>';
  if (x.status === 'mismatch') return '<span class="tag orange">! 版本不同</span>';
  if (x.status === 'installed') return '<span class="tag blue">已装 · 版本未知</span>';
  if (x.installed && !x.enabled) return '<span class="tag grey">已装但已禁用</span>';
  return '<span class="tag grey">未安装</span>';
}
function depTypeTag(t) {
  return { required: '<span class="tag red">必需</span>',
           optional: '<span class="tag grey">可选</span>',
           incompatible: '<span class="tag red">冲突</span>',
           embedded: '<span class="tag grey">内嵌</span>' }[t] || '<span class="tag grey">依赖</span>';
}
function depRowHtml(x, gi) {
  const need = x.version ? x.version : '作者未指定';
  const cur = x.current || '—';
  const note = x.note ? `<div class="dep-note">${esc(x.note)}</div>` : '';
  const page = (!x.downloadable && x.pageUrl)
    ? `<div class="dep-note"><a href="${esc(x.pageUrl)}" target="_blank" rel="noopener">打开项目页 ↗</a></div>` : '';
  const icon = iconHtml(x, 'dep-icon');
  const can = !!x.downloadable;
  return `<div class="dep-row">
    <label class="dep-check"><input type="checkbox" data-act="depPick" data-gi="${gi}" ${x.picked ? 'checked' : ''} ${can ? '' : 'disabled'} title="勾选后随本体一起下载"></label>
    ${icon}
    <div class="dep-main">
      <div class="dep-title">${esc(x.name || '未知前置')} ${depTypeTag(x.type)} ${depBadge(x)}</div>
      <div class="dep-meta">所需版本：<b>${esc(need)}</b> · 当前版本：<b>${esc(cur)}</b>${x.installedFile ? ' · ' + esc(x.installedFile) : ''}</div>
      ${note}${page}
    </div>
    <button class="btn sm" data-act="depOne" data-gi="${gi}" ${can ? '' : 'disabled'} title="只下载这一个前置">单独下载</button>
  </div>`;
}
function buildDepFlat() {
  const d = S.deps;
  const flat = [];
  for (const [k] of DEP_GROUPS) {
    for (const x of (d.data[k] || [])) {
      x.group = k;
      x.picked = (k === 'required' && x.status !== 'match' && !!x.downloadable);
      flat.push(x);
    }
  }
  d.flat = flat;
}
function depPicked() {
  return (S.deps.flat || []).filter(x => x.picked && x.downloadable);
}
function renderDepModal() {
  const d = S.deps;
  if (!d) return;
  let gi = 0;
  const sections = DEP_GROUPS.map(([k, label]) => {
    const arr = d.data[k] || [];
    if (!arr.length) return '';
    return `<div class="dep-group"><div class="dep-group-title">${label} · ${arr.length}</div>`
      + arr.map(x => depRowHtml(x, gi++)).join('') + '</div>';
  }).join('');
  const nReq = (d.data.required || []).length;
  const selfName = (d.version.file && d.version.file.name) || d.item.name || '';
  const where = d.dir || (d.inst ? d.inst.name : '当前实例');
  openModal(`<div class="modal wide">
    <div class="modal-head">
      <div><h3>前置检查 · ${esc(d.item.name || '这个模组')}</h3>
        <div class="muted" style="font-size:11.5px;margin-top:3px">${esc(d.version.name || d.version.number || '')} · 声明了 ${nReq} 个必需前置</div></div>
      <button class="btn sm" data-act="depCancel">✕</button>
    </div>
    <div class="modal-body">
      <div class="dep-self"><b>本体</b><span>${esc(selfName)}</span>
        <span class="muted">装进 ${esc(where)}</span></div>
      ${sections}
      <div class="dep-note" style="margin-top:10px">
        说明：Modrinth / CurseForge 都不提供版本区间，这里只能判断「装没装、装的是不是同一个版本」。
        CurseForge 没有独立版本号字段，「所需版本」显示的是它提供的文件名。
        已装判定来自 jar 内的模组元数据，可能同名误判，仅供参考；作者没填结构化依赖的模组不会出现在这里。
        取消后仍可回到详情页点「需 N 个前置」逐个补下。
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="depCancel">取消</button>
      <button class="btn" data-act="depSelf" title="不装前置，只下本体">仅下载本体</button>
      <button class="btn primary" data-act="depDownloadAll" id="depAllBtn">一键下载全部 (${1 + depPicked().length})</button>
    </div>
  </div>`);
}
function updateDepCount() {
  const b = document.getElementById('depAllBtn');
  if (b) b.textContent = `一键下载全部 (${1 + depPicked().length})`;
}
function closeDepModal() {
  S.deps = null;
  closeModal();
  // 详情页本身也是弹窗，被前置确认框覆盖了；还原回去才能继续单独补下前置
  if (S.detail) renderDetail();
}
async function startDepDownloads(ctx, items) {
  const payload = { source: ctx.item.source, kind: ctx.kind };
  if (ctx.dir) payload.dir = ctx.dir;
  else if (ctx.inst) payload.instanceId = ctx.inst.id;
  else return toast('请先创建实例，或选择保存文件夹', 'err');
  let j;
  if (items.length === 1) {
    j = await POST('download', Object.assign({}, payload, { url: items[0].url, fileName: items[0].fileName }));
  } else {
    j = await POST('download_many', Object.assign({}, payload, { items }));
  }
  closeDepModal();
  trackTask(j.data);
  toast(items.length === 1 ? '开始下载' : `开始下载 ${items.length} 个文件`, 'ok');
}
async function tryDownloadWithDeps(ctx) {
  const deps = (ctx.version && ctx.version.dependencies) || [];
  if (ctx.kind !== 'mod' || !deps.length) {
    await startDepDownloads(ctx, [depSelfItem(ctx)]);
    return;
  }
  S.deps = Object.assign({}, ctx, { data: null, flat: [] });
  openModal(`<div class="modal narrow"><div class="modal-body flex center gap8 muted" style="padding:26px">
    <div class="spinner"></div> 正在查询这个模组声明的前置…</div></div>`);
  let data;
  try {
    const j = await POST('dependencies', {
      source: ctx.item.source, deps,
      mc: (S.search && S.search.mc) || '', loader: (S.search && S.search.loader) || '',
      instanceId: ctx.inst ? ctx.inst.id : '', dir: ctx.dir || ''
    });
    data = j.data || {};
  } catch (e) {
    S.deps = null; closeModal();
    toast('前置信息没查到，已改为只下载本体', 'err');
    await startDepDownloads(ctx, [depSelfItem(ctx)]);
    return;
  }
  const total = (data.required || []).length + (data.optional || []).length;
  if (!total) {
    S.deps = null; closeModal();
    await startDepDownloads(ctx, [depSelfItem(ctx)]);
    return;
  }
  S.deps = Object.assign({}, ctx, { data, flat: [] });
  buildDepFlat();
  renderDepModal();
}

/* ---------------- 目录选择 ---------------- */
const SUB_DIR = { mod: 'mods', shader: 'shaderpacks', resourcepack: 'resourcepacks',
                  datapack: 'datapacks', plugin: 'plugins', modpack: '' };

function safeDirName(n) {
  return String(n || '').replace(/[\\/:*?"<>|\r\n\t]/g, '').trim().replace(/\.$/, '') || '新实例';
}
function autoInstDir(c) {
  return (S.state.app.instanceRoot || '') + '\\' + safeDirName(c.name || c.mc || '新实例');
}
function instSubDir(instId, kind) {
  const inst = (S.state.instances || []).find(i => i.id === instId);
  if (!inst) return '';
  const sub = SUB_DIR[kind] || 'mods';
  return sub ? (inst.gameDir + '\\' + sub) : inst.gameDir;
}

/* 通用「保存到哪」选择框：可装到某个实例，也可指定任意文件夹 */
function openSavePicker(o) {
  const insts = S.state.instances || [];
  const cur = S.cur || insts[0];
  S.dl = { kind: o.kind || 'mod', mode: o.mode || 'instance', instanceId: cur ? cur.id : '', dir: '',
           title: o.title || '选择保存位置', cb: o.onOk };
  renderSavePicker();
}
function renderSavePicker() {
  const d = S.dl;
  const insts = S.state.instances || [];
  const opts = insts.map(i => `<option value="${esc(i.id)}" ${i.id === d.instanceId ? 'selected' : ''}>${esc(i.name)}</option>`).join('');
  const preview = d.mode === 'instance' ? instSubDir(d.instanceId, d.kind) : (d.dir || '（还没选）');
  openModal(`<div class="modal">
    <div class="modal-head"><h3>${esc(d.title)}</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <div class="field">
        <label>装到哪个实例</label>
        <div class="flex gap8 center">
          <input type="radio" name="spmode" id="spInstMode" ${d.mode === 'instance' ? 'checked' : ''}>
          <select class="input" id="spInst" ${d.mode === 'instance' ? '' : 'disabled'}>${opts || '<option>（还没有实例）</option>'}</select>
        </div>
        <div class="muted mt8" style="font-size:11.5px">会存进这个实例的 <b>${esc(SUB_DIR[d.kind] || '对应文件夹')}</b></div>
      </div>
      <div class="field">
        <label>或者：我自己指定文件夹</label>
        <div class="flex gap8 center">
          <input type="radio" name="spmode" id="spDirMode" ${d.mode === 'custom' ? 'checked' : ''}>
          <input class="input" id="spDir" placeholder="点右边浏览，或粘贴文件夹路径" value="${esc(d.dir || '')}" ${d.mode === 'custom' ? '' : 'disabled'}>
          <button class="btn" data-act="spPickDir">浏览…</button>
        </div>
        <div class="muted mt8" style="font-size:11.5px">只是把文件下载到这个文件夹，不改动任何实例</div>
      </div>
      <div class="card pad mt16" style="background:var(--bg-soft)">
        <div class="muted" style="font-size:12px">保存位置</div>
        <div class="mono" style="font-size:12.5px;word-break:break-all">${esc(preview || '未选择')}</div>
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="spOk">确定</button>
    </div>
  </div>`);
  const bind = () => {
    const im = $('#spInstMode'), dm = $('#spDirMode'), sel = $('#spInst'), inp = $('#spDir');
    if (im) im.onchange = () => { S.dl.mode = 'instance'; renderSavePicker(); };
    if (dm) dm.onchange = () => { S.dl.mode = 'custom'; renderSavePicker(); };
    if (sel) sel.onchange = () => { S.dl.instanceId = sel.value; renderSavePicker(); };
    if (inp) inp.oninput = () => { S.dl.dir = inp.value; };
  };
  bind();
}

/* 整合包：装成新实例，位置可选 */
function openPackInstall(payload) {
  S.packPick = { dir: '', payload };
  openModal(`<div class="modal">
    <div class="modal-head"><h3>整合包装到哪里</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <p class="muted" style="font-size:13px;margin:0 0 12px">
        整合包会装成一个新实例。留空就用默认位置：
        <span class="mono">${esc(S.state.app.instanceRoot || '')}</span>
      </p>
      <div class="flex gap8">
        <input class="input" id="pkDir" placeholder="留空 = 默认位置" style="padding-left:12px">
        <button class="btn" data-act="pkPickDir">浏览…</button>
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="pkOk">开始安装</button>
    </div>
  </div>`);
}

/* ---------------- 扫描本机已有游戏 ---------------- */
function openScanModal() {
  S.scan = { taskId: null, status: 'running', percent: 0, items: null, stats: null, msg: '准备扫描…' };
  openModal(`<div class="modal wide">
    <div class="modal-head"><h3>扫描本机已有的游戏</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body" id="scanBody">${scanBodyHtml()}</div>
    <div class="modal-foot">
      <span class="muted" id="scanFoot" style="font-size:12px;margin-right:auto"></span>
      <button class="btn" data-act="closeModal">关闭</button>
      <button class="btn" data-act="scanAgain" id="scanAgainBtn" style="display:none">重新扫描</button>
      <button class="btn primary" data-act="scanImportAll" id="scanAllBtn" style="display:none">全部导入</button>
    </div>
  </div>`);
  startScan();
}

async function startScan() {
  S.scan = { taskId: null, status: 'running', percent: 0, items: null, stats: null, msg: '准备扫描…' };
  updateScanBody();
  try {
    const j = await POST('scan_games', { depth: 5, size: true });
    S.scan.taskId = j.data.id;
    pollScan();
  } catch (e) {
    S.scan.status = 'error'; S.scan.msg = e.message;
    updateScanBody();
  }
}

async function pollScan() {
  const s = S.scan;
  if (!s || !s.taskId) return;
  try {
    const r = await GET('task/' + s.taskId);
    const t = r.data;
    if (!S.scan || S.scan.taskId !== s.taskId) return;
    s.msg = t.message || s.msg;
    s.percent = t.percent || 0;
    if (t.status === 'running') { updateScanBody(); setTimeout(pollScan, 700); return; }
    s.status = t.status;
    if (t.status === 'done' && t.result) {
      s.items = t.result.items || [];
      s.stats = t.result.stats || {};
    } else if (t.status !== 'done') {
      s.msg = t.error || '扫描失败';
    }
  } catch (e) {
    s.status = 'error'; s.msg = e.message;
  }
  updateScanBody();
}

function updateScanBody() {
  const box = $('#scanBody');
  if (box) box.innerHTML = scanBodyHtml();
  const btn = $('#scanAgainBtn');
  if (btn) btn.style.display = (S.scan && S.scan.status === 'running') ? 'none' : '';
  const foot = $('#scanFoot');
  if (foot && S.scan) {
    const st = S.scan.stats;
    foot.textContent = st && st.dirs ? ('扫了 ' + st.dirs + ' 个文件夹，用时 ' + st.elapsed + ' 秒') : '';
  }
  const allBtn = $('#scanAllBtn');
  if (allBtn && S.scan && S.scan.status !== 'running' && S.scan.items) {
    let n = 0;
    (S.scan.items || []).forEach(it => {
      const vs = it.versions || [];
      if (vs.length) n += vs.filter(v => !v.imported).length;
      else if (it.type === 'instance' && !it.imported) n += 1;
    });
    allBtn.style.display = n ? '' : 'none';
    allBtn.textContent = '全部导入 (' + n + ')';
  }
}

function scanBodyHtml() {
  const s = S.scan || {};
  if (s.status === 'running') {
    return `<div class="card pad" style="background:var(--bg-soft)">
      <div class="flex center gap8"><div class="spinner"></div><span>${esc(s.msg || '正在扫描…')}</span></div>
      <div class="muted mt8" style="font-size:11.5px">全盘扫描通常几秒到一两分钟，扫到的版本可以直接导入。</div>
    </div>`;
  }
  if (s.status === 'error') {
    return `<div class="card pad" style="background:var(--bg-soft)">
      <b>扫描失败</b><div class="muted mt8" style="font-size:12px">${esc(s.msg || '')}</div>
    </div>`;
  }
  const items = s.items || [];
  if (!items.length) return `<div class="muted">没有在本机找到可导入的 Minecraft 目录。</div>`;

  let totalVer = 0;
  items.forEach(it => { totalVer += (it.versions || []).length || (it.type === 'instance' ? 1 : 0); });
  let head = `<div class="muted mb8" style="font-size:12px">找到 ${items.length} 个游戏目录、共 ${totalVer} 个版本。点某个版本后面的「导入」即可（原文件夹原地保留，不会复制一份）。</div>`;

  return head + items.map((it, i) => {
    const vs = it.versions || [];
    const verRows = vs.length ? vs.map(v => `<div class="vitem" style="cursor:default;margin-left:14px;padding:7px 10px">
        <div style="min-width:0;flex:1">
          <b style="font-size:12.5px">${esc(v.id)}</b>
          <span class="muted" style="font-size:11.5px;margin-left:8px">
            ${esc(v.mcVersion || '')} · ${esc(LOADER_LABEL[v.loader] || v.loader || '原版')}
            ${v.loaderVersion ? (' ' + esc(String(v.loaderVersion).replace(/^.*?-(?=\d)/, ''))) : ''}
          </span>
        </div>
        ${v.imported
          ? '<span class="tag green">已导入</span>'
          : `<button class="btn sm primary" data-act="scanImportVer" data-idx="${i}" data-vid="${esc(v.id)}">导入</button>`}
      </div>`).join('') : '';

    return `<div class="card pad mb8" style="background:var(--bg-soft);padding-top:10px;padding-bottom:10px">
      <div class="flex between center">
        <div style="min-width:0">
          <div style="font-weight:600;font-size:13px">${esc(it.name)}
            ${it.type === 'pack' ? '<span class="tag orange" style="margin-left:6px">整合包</span>' : ''}
          </div>
          <div class="mono muted" style="font-size:11px;word-break:break-all">${esc(it.path)}</div>
          <div class="muted" style="font-size:11.5px;margin-top:2px">
            ${vs.length ? (vs.length + ' 个版本') : '实例目录'}
            · ${it.mods} 个模组
            ${it.shaderpacks ? (' · ' + it.shaderpacks + ' 光影') : ''}
            ${it.resourcepacks ? (' · ' + it.resourcepacks + ' 材质包') : ''}
            ${it.sizeText ? (' · ' + it.sizeText) : ''}
          </div>
        </div>
        <button class="btn sm" data-act="openPath" data-path="${esc(it.path)}">打开</button>
      </div>
      ${verRows}
      ${(!vs.length && it.type === 'instance') ? `<div class="vitem" style="cursor:default;margin-left:14px;padding:7px 10px">
        <div style="min-width:0;flex:1"><b style="font-size:12.5px">${esc(it.name)}</b>
          <span class="muted" style="font-size:11.5px;margin-left:8px">识别不出游戏版本，导入时需要手动选</span></div>
        ${it.imported ? '<span class="tag green">已导入</span>'
          : `<button class="btn sm primary" data-act="scanImportVer" data-idx="${i}" data-vid="">导入</button>`}
      </div>` : ''}
    </div>`;
  }).join('');
}

/* 数据目录（安装位置）修改 */
function openDataDirModal() {
  const a = S.state.app || {};
  S.dd = { dir: '', migrate: true };
  openModal(`<div class="modal">
    <div class="modal-head"><h3>更改数据目录（安装位置）</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <div class="card pad mb16" style="background:var(--bg-soft)">
        <div class="muted" style="font-size:12px">当前位置</div>
        <div class="mono" style="font-size:12.5px;word-break:break-all">${esc(a.baseDir || '')}</div>
      </div>
      <div class="field">
        <label>新位置</label>
        <div class="flex gap8">
          <input class="input" id="ddDir" placeholder="选择或粘贴文件夹路径" style="padding-left:12px">
          <button class="btn" data-act="ddPickDir">浏览…</button>
        </div>
        <div class="muted mt8" style="font-size:11.5px">
          建议放到空间大的盘，例如 <span class="mono">${esc(a.defaultDataDir || '')}</span>。
          游戏本体、模组、实例、Java、配置都会跟着走。
        </div>
      </div>
      <label class="flex gap8 center mt16" style="font-size:13px">
        <input type="checkbox" id="ddMigrate" checked>
        <span>把已有数据一起搬过去<span class="muted">（不勾选则只改新内容的存放位置，旧数据留在原处）</span></span>
      </label>
      <div class="muted mt8" style="font-size:11.5px">搬家过程中别关启动器；文件多时会花几分钟。</div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="ddOk">应用并切换</button>
    </div>
  </div>`);
}

function openCreate(prefillMc, prefillLoader, quick, label) {
  S.create = {
    mc: prefillMc || null,
    loader: prefillLoader || 'vanilla',
    loaderVersion: null, name: '', dir: '',
    quick: !!quick, label: label || '',
  };
  renderCreate();
  // 新手推荐会连加载器一起预选，这里顺手把该加载器的版本列表拉出来
  if (prefillMc && prefillLoader && prefillLoader !== 'vanilla') {
    setTimeout(() => loadLoaderVersions(prefillLoader, prefillMc), 0);
  }
}

function renderCreate() {
  if (S.create.quick) { renderCreateQuick(); return; }
  renderCreateFull();
}

/* 新手推荐进来时的精简确认页：版本和加载器都已经选好，只差一个名字 */
function renderCreateQuick() {
  const c = S.create;
  const names = { vanilla: '原版', fabric: 'Fabric', forge: 'Forge',
                  neoforge: 'NeoForge', quilt: 'Quilt' };
  const descs = { vanilla: '纯净无模组', fabric: '轻量，性能模组多',
                  forge: '模组最多，攻略好找', neoforge: '新版 Forge', quilt: 'Fabric 分支' };
  openModal(`<div class="modal narrow">
    <div class="modal-head"><h3>建一个能直接玩的实例</h3>
      <button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <div class="create-sum">
        <div class="create-sum-row">
          <span>游戏版本</span><b>${esc(c.mc || '')}</b>
          ${c.label ? `<em>${esc(c.label)}</em>` : ''}
        </div>
        <div class="create-sum-row">
          <span>加载器</span>
          <div class="loader-tabs">
            ${['vanilla', 'fabric', 'forge', 'neoforge', 'quilt'].map(id => `
              <button class="loader-tab ${c.loader === id ? 'sel' : ''}" title="${esc(descs[id] || '')}"
                      data-act="quickLoader" data-id="${id}">${esc(names[id])}</button>`).join('')}
          </div>
        </div>
        ${c.loader !== 'vanilla' ? `<div class="create-sum-row">
          <span>版本</span><b id="lvText" style="font-size:13px">${esc(c.loaderVersion || '获取中…')}</b>
        </div>` : ''}
      </div>
      <div class="field">
        <label>给这个实例起个名字</label>
        <input class="input" id="cName" placeholder="例如：我的生存"
               value="${esc(c.name || c.mc || '')}">
      </div>
      <details class="create-adv">
        <summary>高级选项（换版本 / 换加载器 / 装到别的盘）</summary>
        <div class="mt12"><button class="btn sm" data-act="createFull">换版本或加载器</button></div>
        <div class="field mt12">
          <label>安装位置 <span class="muted" style="font-weight:400">（留空用默认）</span></label>
          <div class="flex gap8">
            <input class="input" id="cDir" placeholder="${esc(autoInstDir(c))}" value="${esc(c.dir || '')}">
            <button class="btn" data-act="createPickDir">浏览…</button>
          </div>
        </div>
      </details>
      <div class="muted mt12" style="font-size:11.5px;line-height:1.7">
        内存跟随顶栏的全局预设，装好后可在版本设置里单独调。
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="doCreate" ${c.mc ? '' : 'disabled'}>开始下载并创建</button>
    </div>
  </div>`);
  if (c.loader !== 'vanilla' && !c.loaderVersion) loadLoaderVersions(c.loader, c.mc);
}

function renderCreateFull() {
  const c = S.create;
  const vers = (S.versions || []).filter(v => S.state.settings.showSnapshot || v.type === 'release');
  const vrow = v => `<div class="vitem ${c.mc === v.id ? 'sel' : ''}" data-act="createPickMc" data-id="${esc(v.id)}">
      <span><b>${esc(v.id)}</b> <span class="tag ${v.type === 'release' ? 'green' : 'orange'}">${v.type === 'release' ? '正式版' : '快照'}</span></span>
      <span class="muted" style="font-size:11.5px">${dt(v.releaseTime)}</span>
    </div>`;
  const vRel = vers.filter(v => v.type === 'release');
  const vSnap = vers.filter(v => v.type !== 'release');
  const list = (vRel.length ? `<div class="vgroup-head">正式版 <span class="count">${vRel.length}</span></div>` + vRel.slice(0, 200).map(vrow).join('') : '')
    + (vSnap.length ? `<div class="vgroup-head">快照 / 预览版 / 远古版本 <span class="count">${vSnap.length}</span></div>` + vSnap.slice(0, 120).map(vrow).join('') : '');
  const loaders = [
    ['vanilla', '原版', '纯净无模组'],
    ['fabric', 'Fabric', '轻量 / 性能模组'],
    ['forge', 'Forge', '模组最多'],
    ['neoforge', 'NeoForge', '新版 Forge'],
    ['quilt', 'Quilt', 'Fabric 分支'],
  ].map(([id, name, desc]) => `<div class="loader-card ${c.loader === id ? 'sel' : ''}" data-act="createPickLoader" data-id="${id}">
      <b>${name}</b><span>${desc}</span></div>`).join('');

  openModal(`<div class="modal">
    <div class="modal-head"><h3>新建实例</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <div class="field">
        <label>选择游戏版本 ${c.mc ? `<span class="tag green" style="margin-left:6px">${esc(c.mc)}</span>` : ''}</label>
        <input class="input mb8" id="cvq" placeholder="搜索版本号…" style="padding-left:12px" value="">
        <div class="vlist" id="cvlist">${list}</div>
      </div>
      <div class="field">
        <label>选择模组加载器</label>
        <div class="loader-grid">${loaders}</div>
      </div>
      <div class="field" id="lvField" style="${c.loader === 'vanilla' ? 'display:none' : ''}">
        <label>加载器版本</label>
        <select class="input" id="cLoaderVer"><option>加载中…</option></select>
        <div class="lv-hint muted" style="font-size:11.5px;margin-top:6px"></div>
      </div>
      <div class="field">
        <label>实例名称</label>
        <input class="input" id="cName" placeholder="例如：生存专用 / 机械动力整合" style="padding-left:12px"
               value="${esc(c.name || '')}">
        <div class="muted mt8" style="font-size:11.5px">
          内存跟随顶栏的全局预设，装好后可在版本设置里单独调
        </div>
      </div>
      <details class="create-adv">
        <summary>高级选项：装到别的文件夹</summary>
        <div class="field mt12">
          <label>安装位置 <span class="muted" style="font-weight:400">（留空用默认）</span></label>
          <div class="flex gap8">
            <input class="input" id="cDir" placeholder="${esc(autoInstDir(c))}" value="${esc(c.dir || '')}" style="padding-left:12px">
            <button class="btn" data-act="createPickDir">浏览…</button>
            <button class="btn sm" data-act="createDirReset" title="用默认位置">默认</button>
          </div>
          <div class="muted mt8" style="font-size:11.5px">
            默认装到 <span class="mono">${esc(S.state.app.instanceRoot)}\\</span> 下，也可以指定任意盘符。
            模组、存档、配置都会跟着放在这个文件夹里。
          </div>
        </div>
      </details>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="doCreate" ${c.mc ? '' : 'disabled'}>开始下载并创建</button>
    </div>
  </div>`);

  const q = $('#cvq');
  if (q) q.oninput = () => {
    const kw = q.value.toLowerCase();
    // 顺手把「空了的分组标题」也藏起来，不然搜索结果里会留一个孤零零的标题
    let head = null;
    let headCount = 0;
    const flush = () => { if (head) head.style.display = headCount ? '' : 'none'; };
    Array.from($('#cvlist').children).forEach(el => {
      if (el.classList.contains('vgroup-head')) { flush(); head = el; headCount = 0; return; }
      if (!el.classList.contains('vitem')) return;
      const ok = !kw || el.dataset.id.toLowerCase().includes(kw);
      el.style.display = ok ? '' : 'none';
      if (ok) headCount += 1;
    });
    flush();
  };
  if (c.loader !== 'vanilla') loadLoaderVersions(c.loader, c.mc);
}

async function loadLoaderVersions(loader, mc) {
  const sel = $('#cLoaderVer');   // 精简确认页没有这个下拉，这里只负责把最新版写进 S.create
  if (!mc) { if (sel) sel.innerHTML = '<option value="">请先选择游戏版本</option>'; return; }
  if (loader === 'vanilla') return;
  if (sel) sel.innerHTML = '<option>加载中…</option>';
  try {
    let j = await GET('loader_versions', { loader, mc });
    let arr = j.data || [];
    // 第一次拉 Forge / NeoForge 清单要几秒，偶尔会被网络抖动坑成空列表 —— 再问一次
    if (!arr.length) {
      await new Promise(r => setTimeout(r, 1200));
      try {
        j = await GET('loader_versions', { loader, mc });
        arr = j.data || [];
      } catch (e2) { /* 还是不行就走下面的提示 */ }
    }
    if (!arr.length) {
      const cur = S.create.mc || '';
      const low = (function (v) {
        const m = v.match(/^(\d+)\.(\d+)(?:\.(\d+))?/);
        return m ? [Number(m[1]), Number(m[2]), Number(m[3] || 0)] : null;
      })(cur);
      const below1202 = low && (low[0] < 1 || (low[0] === 1 && (low[1] < 20 || (low[1] === 20 && low[2] < 2))));
      const tips = {
        neoforge: below1202
          ? 'NeoForge 从 Minecraft 1.20.2 才开始有，这个版本请选 Forge'
          : '这个版本确实没有 NeoForge 构建，可以试试 Forge',
        forge: '这个版本确实没有 Forge 构建（Forge 没支持它），可以试试 Fabric / NeoForge',
        fabric: below1202 && low && low[0] === 1 && low[1] < 14 ? 'Fabric 从 Minecraft 1.14 才开始支持' : '这个版本没有 Fabric 构建',
        quilt: '这个版本没有 Quilt 构建',
      };
      if (sel) {
        sel.innerHTML = `<option value="">${esc(tips[loader] || ('该版本暂无 ' + loader + ' 支持'))}</option>`;
        const hint = sel.parentElement && sel.parentElement.querySelector('.lv-hint');
        if (hint) hint.textContent = tips[loader] || '';
      }
      return;
    }
    S.create.loaderVersion = arr[0].version;
    const lvText = $('#lvText');   // 精简确认页上那行「版本」
    if (lvText) lvText.textContent = S.create.loaderVersion;
    if (sel) {
      sel.innerHTML = arr.map((v, i) => `<option value="${esc(v.version)}" ${i === 0 ? 'selected' : ''}>${esc(v.version)}${v.stable === false ? '（测试）' : ''}</option>`).join('');
      sel.onchange = () => { S.create.loaderVersion = sel.value; };
    }
  } catch (e) {
    if (sel) sel.innerHTML = `<option value="">获取失败：${esc(e.message)}</option>`;
  }
}

/* ---------------- 实例菜单 ---------------- */
function openInstMenu(id) {
  const inst = (S.state.instances || []).find(i => i.id === id);
  if (!inst) return;
  openModal(`<div class="modal" style="width:min(520px,calc(100vw - 48px))">
    <div class="modal-head"><h3>${esc(inst.name)}</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <div class="field">
        <label>实例名称</label>
        <input class="input" id="iName" value="${esc(inst.name)}" style="padding-left:12px">
      </div>
      <div class="field">
        <label>内存分配（MB）</label>
        <div class="flex center gap12">
          <input class="input" id="iMem" type="number" min="512" step="512" style="width:140px;padding-left:12px"
                 value="${inst.memoryMB || S.state.memory.auto}" ${inst.autoMemory ? 'disabled' : ''}>
          <label class="flex center gap8" style="font-size:12.5px;cursor:pointer">
            <input type="checkbox" id="iAuto" ${inst.autoMemory ? 'checked' : ''}> 自动分配（${(S.state.memory.auto / 1024).toFixed(1)} GB）
          </label>
        </div>
      </div>
      <div class="field">
        <label>Java 路径（留空自动选择）</label>
        <div class="flex gap8">
          <input class="input" id="iJava" value="${esc(inst.javaPath || '')}" placeholder="自动" style="padding-left:12px">
          <button class="btn sm" data-act="pickJavaFor" data-id="${inst.id}">检测</button>
        </div>
        <div class="muted mt8" style="font-size:11.5px">当前版本需要 Java ${needJava(inst.mcVersion)}</div>
      </div>
      <div class="field">
        <label>额外 JVM 参数（留空用默认）</label>
        <textarea class="input" id="iJvm" rows="2" placeholder="例如 -XX:+UseZGC">${esc(inst.extraJvmArgs || '')}</textarea>
      </div>
      <div class="flex gap8 wrap mt16">
        <button class="btn sm" data-act="openFolder" data-id="${inst.id}">打开目录</button>
        <button class="btn sm" data-act="installed" data-id="${inst.id}">已安装内容</button>
        <button class="btn sm" data-act="crash" data-id="${inst.id}">崩溃分析</button>
        <button class="btn sm" data-act="repair" data-id="${inst.id}">校验补全文件</button>
        <button class="btn sm danger" data-act="deleteInst" data-id="${inst.id}">删除实例</button>
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="saveInst" data-id="${inst.id}">保存</button>
    </div>
  </div>`);
  const auto = $('#iAuto');
  auto.onchange = () => { $('#iMem').disabled = auto.checked; };
}

/* ---------------- 删除实例（可选：只删记录 / 连目录一起删） ---------------- */
async function openDeleteConfirm(instId) {
  const root = $('#modalRoot');
  const prev = root.innerHTML;                 // 记住「实例设置」弹窗，取消时原样还回去
  const inst = (S.state.instances || []).find(x => x.id === instId) || {};
  let pv = null;
  try {
    pv = (await GET('delete_preview?instanceId=' + encodeURIComponent(instId))).data;
  } catch (e) { pv = null; }
  S._delPrev = prev;
  S._delPv = pv;

  const nm = (pv && pv.name) || inst.name || '实例';
  const gd = (pv && pv.gameDir) || inst.gameDir || '';
  const mode = (pv && pv.mode) || '';
  const delPath = (pv && pv.deletePath) || '';
  const isInst = mode === 'instance';
  const canDel = !!mode;

  const filesLabel = isInst ? '删除记录和实例目录' : '删除记录和游戏版本目录';
  const filesNote = isInst
    ? '实例目录里的存档、模组、配置会一起删掉，无法恢复。'
    : '只删这个版本自己的文件夹，同一个游戏目录下的其它版本不受影响。';

  root.innerHTML = `<div class="modal-mask"></div>
    <div class="modal narrow">
      <div class="modal-head"><h3>删除「${esc(nm)}」</h3></div>
      <div class="modal-body">
        <div class="muted" style="font-size:12.5px">游戏目录</div>
        <div class="mono" style="font-size:11.5px;word-break:break-all;margin:3px 0 14px">${esc(gd)}</div>
        ${canDel ? `
          <div class="muted" style="font-size:12.5px">可以一起删掉的文件夹</div>
          <div class="mono" style="font-size:11.5px;word-break:break-all;margin:3px 0 8px">${esc(delPath)}</div>
          <div class="muted" style="font-size:11.5px;line-height:1.7">${filesNote}</div>
        ` : `<div class="muted" style="font-size:12px;line-height:1.7">
          这个实例指向的是共享的游戏目录，启动器不会删这里的任何文件，只能移除记录。
        </div>`}
        <div class="muted mt16" style="font-size:11.5px">选择「只删除记录」的话，文件夹和里面的存档、模组都会原样保留。</div>
      </div>
      <div class="modal-foot">
        <button class="btn" data-act="delInstCancel">取消</button>
        <button class="btn" data-act="delInstConfirm" data-mode="record" data-id="${esc(instId)}">只删除记录</button>
        ${canDel ? `<button class="btn danger-solid" data-act="delInstConfirm" data-mode="files"
          data-id="${esc(instId)}">${filesLabel}</button>` : ''}
      </div>
    </div>`;
  root.classList.add('open');
}

/* ---------------- 已安装内容 ---------------- */
async function openInstalled(instId, kind, forceModal) {
  kind = kind || 'mod';
  const inst = (S.state.instances || []).find(i => i.id === instId);
  if (!inst) return;
  S.installed = { instId, kind, items: null, view: 'list', updates: null, picked: {},
                  checking: false, modal: !!forceModal };
  if (forceModal) {
    openModal(`<div class="modal">
      <div class="modal-head"><h3>${esc(inst.name)} · 已安装内容</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
      <div class="modal-body"><div class="empty"><div class="spinner"></div></div></div>
    </div>`);
  }
  await refreshInstalled();
}

async function ensureInstalledInline(instId) {
  if (!instId) return;
  if (!S.installed || S.installed.instId !== instId || S.installed.modal) {
    S.installed = { instId, kind: 'mod', items: null, view: 'list', updates: null,
                    picked: {}, checking: false, modal: false };
  }
  await refreshInstalled();
}

async function refreshInstalled() {
  const st = S.installed;
  if (!st) return;
  const j = await GET('installed', {
    instanceId: st.instId, kind: st.kind,
    sizes: st.kind === 'save' ? 1 : 0,   // 只有存档列表要显示体积
  });
  st.items = j.data || [];
  const kinds = [['mod', '模组'], ['resourcepack', '材质包'], ['shader', '光影'],
                 ['datapack', '数据包'], ['plugin', '插件'], ['save', '存档']];
  const isSave = st.kind === 'save';
  const inst = instById(st.instId);
  const qpOK = isSave && supportsQuickPlay(inst && inst.mcVersion);
  const isPack = ['shader', 'resourcepack', 'datapack'].includes(st.kind);
  const tabs = kinds.map(([k, t]) => `<button class="tab ${st.kind === k ? 'active' : ''}" data-act="instKind" data-kind="${k}">${t}</button>`).join('');
  // 存档没有「检查更新」，也不该走启用/禁用
  const updTab = isSave ? '' : `<button class="tab ${st.view === 'updates' ? 'active' : ''}" data-act="instUpdates">检查更新</button>`;
  const body = (!isSave && st.view === 'updates') ? updatePaneHtml(st) : null;

  const rows = st.items.length ? st.items.map((it, i) => isSave ? `
    <div class="java-row" style="padding:10px 4px">
      <div class="grow" style="min-width:0">
        <div style="font-size:12.5px;font-weight:550;word-break:break-all">${esc(it.name)}${
          it.hardcore ? '<span class="tag red" style="margin-left:6px">极限</span>' : ''}</div>
        <div class="muted" style="font-size:11.5px;margin-top:2px">
          ${it.mcVersion ? esc(it.mcVersion) + ' · ' : ''}${it.gameMode ? esc(it.gameMode) + ' · ' : ''}${esc(it.sizeText || '')}${
          it.mtime ? ' · 上次 ' + new Date(it.mtime * 1000).toLocaleDateString('zh-CN') : ''}
        </div>
        <div class="mono muted" style="font-size:11px;margin-top:2px;word-break:break-all">${esc(it.folder || '')}</div>
      </div>
      ${qpOK
        ? `<button class="btn sm primary" data-act="quickPlayWorld" data-folder="${esc(it.folder || '')}"
             title="跳过主菜单，直接进这个世界（Quick Play）">▶ 直接进</button>`
        : `<button class="btn sm" disabled title="官方 Quick Play 需要 Minecraft 1.20 及以上">▶ 需 1.20+</button>`}
      <button class="btn sm" data-act="openPath" data-path="${esc(it.path)}">打开</button>
      <button class="btn sm danger" data-act="deleteSave" data-idx="${i}">删除</button>
    </div>` : `
    <div class="java-row inst-row" style="padding:10px 4px">
      ${iconHtml(it, 'inst-icon')}
      <div class="grow" style="min-width:0">
        <div class="inst-name">${esc(it.zhName || it.displayName || it.name)}${
          it.zhName ? `<span class="inst-orig">${esc(it.displayName || it.name)}</span>` : ''}${
          it.enabled ? '' : '<span class="tag grey">已禁用</span>'}</div>
        <div class="muted inst-sub">${it.modVersion ? esc(it.modVersion) + ' · ' : ''}${esc(it.sizeText)}${
          it.description ? ' · ' + esc(it.description) : ''}</div>
        <div class="mono muted inst-file">${esc(it.name)}</div>
      </div>
      <button class="btn sm" data-act="revealMod" data-idx="${i}" title="打开所在目录并选中这个文件">目录</button>
      <button class="btn sm" data-act="toggleMod" data-idx="${i}">${it.enabled ? '禁用' : '启用'}</button>
      <button class="btn sm danger" data-act="deleteMod" data-idx="${i}">删除</button>
    </div>`).join('')
    : `<div class="pad muted">${isSave
        ? '这个版本还没有存档。进游戏新建一个世界，或者把别的存档文件夹拷进 saves 目录。'
        : '这个分类下还没有内容。去「资源下载」找点东西吧。'}</div>`;

  const hint = isSave
    ? '按最后游玩时间排序；「▶ 直接进」用官方 Quick Play 跳过主菜单直接进入这个存档，需要 Minecraft 1.20 及以上（1.19 及更早官方不支持直达单人世界）；「删除」会把整个世界文件夹（区块、玩家数据、成就）一起删掉，不能恢复。'
    : '禁用的文件会改名为 *.disabled，游戏不会加载；可以随时重新启用。图标来自模组文件包内自带的图片，中文名来自本地对照表，断网也能显示；灰色小字是磁盘上的实际文件名。';

  const updBtn = st.view === 'updates' && (st.updates || []).some(x => x.status === 'update')
    ? (() => { const n = (st.updates || []).filter(x => x.status === 'update' && st.picked[x.file]).length;
        return `<button class="btn primary" data-act="applyUpdates" ${n ? '' : 'disabled'}>更新选中 (${n})</button>`; })()
    : '';
  const content = `
      <div class="tabs mb12">
        ${tabs}
        ${updTab}
      </div>
      ${body !== null ? body : `
      ${!isSave ? `<div class="flex gap8 mb12">
        <button class="btn sm" data-act="bulkToggleMod" data-action="disable" ${st.items.some(x => x.enabled) ? '' : 'disabled'}>一键禁用全部</button>
        <button class="btn sm" data-act="bulkToggleMod" data-action="enable" ${st.items.some(x => !x.enabled) ? '' : 'disabled'}>一键启用全部</button>
      </div>` : ''}
      <div class="card" style="overflow:hidden">${rows}</div>
      <p class="muted mt12" style="font-size:11.5px">${hint}</p>`}
      ${updBtn ? `<div class="flex gap8 mt12">${updBtn}
        <button class="btn" data-act="openFolder" data-id="${st.instId}">打开目录</button></div>` : ''}`;

  const root = document.getElementById('instInstalledRoot');
  if (!st.modal && S.view === 'inst' && root) {
    root.innerHTML = content;
    return;
  }
  openModal(`<div class="modal">
    <div class="modal-head"><h3>已安装内容</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">${content}</div>
    <div class="modal-foot">
      ${updBtn}
      <button class="btn" data-act="openFolder" data-id="${st.instId}">打开目录</button>
      <button class="btn primary" data-act="closeModal">关闭</button>
    </div>
  </div>`);
}

/* ---------------- 模组更新检测 ---------------- */
function updatePaneHtml(st) {
  if (st.checking) {
    return `<div class="pad center" style="padding:36px 20px">
      <div class="spinner"></div>
      <p class="muted mt12" style="font-size:12.5px">正在比对 ${st.items.length} 个文件的指纹，稍等…</p>
    </div>`;
  }
  const list = st.updates;
  if (!list) {
    return `<div class="pad" style="padding:28px 20px;text-align:center">
      <p class="muted" style="font-size:12.5px;line-height:1.8">
        用模组的 sha1 去 Modrinth 反查、用 murmur2 指纹去 CurseForge 反查，找出可以升级的版本。<br>
        两个平台都查不到的模组会标成「未收录」，不会给你假结果。
      </p>
      <button class="btn primary mt12" data-act="doCheckUpdates">开始检查</button>
    </div>`;
  }
  const nUp = list.filter(x => x.status === 'update').length;
  const nUnk = list.filter(x => x.status === 'unknown').length;
  if (!list.length) return `<div class="pad muted">这个分类下没有内容。</div>`;

  const rowOf = (x, i) => {
    const can = x.status === 'update';
    const checked = st.picked[x.file] !== false;
    const tag = can ? '<span class="tag green">可更新</span>'
      : x.status === 'unknown' ? '<span class="tag grey">未收录</span>'
        : '<span class="tag blue">最新</span>';
    return `<div class="upd-row">
      <div class="grow" style="min-width:0">
        <div class="upd-name">${esc(x.name)} ${tag}</div>
        <div class="muted" style="font-size:11.5px;margin-top:3px">${esc(x.file)}</div>
        <div class="muted" style="font-size:11.5px;margin-top:2px">
          ${can ? `${esc(x.current || '?')} → <b style="color:var(--accent-text)">${esc(x.latest || '?')}</b>` +
      (x.sizeNew ? ` · ${size(x.sizeNew)}` : '') : esc(x.note || '')}
        </div>
      </div>
      ${can ? `<label class="upd-pick"><input type="checkbox" data-act="pickUpdate" data-idx="${i}" ${checked ? 'checked' : ''}></label>` : ''}
    </div>`;
  };

  return `
    <div class="news-meta" style="margin:0 0 10px">
      <span class="news-pill">共 ${list.length} 个</span>
      ${nUp ? `<span class="news-pill"><b>${nUp}</b> 个可更新</span>` : '<span class="news-pill">全部已是最新</span>'}
      ${nUnk ? `<span class="news-pill">${nUnk} 个查不到（CurseForge 专属等）</span>` : ''}
    </div>
    <div class="card" style="overflow:hidden;max-height:320px;overflow-y:auto">
      ${list.map((x, i) => [x, i]).filter(([x]) => x.status === 'update').map(([x, i]) => rowOf(x, i)).join('')}
      ${list.map((x, i) => [x, i]).filter(([x]) => x.status !== 'update').map(([x, i]) => rowOf(x, i)).join('')}
    </div>
    <p class="muted mt12" style="font-size:11.5px;line-height:1.7">
      更新时新版会下载到同一目录，旧版自动改名加 <code>.disabled</code> 停用——不会直接删你的文件，想回退随时改回来。
    </p>`;
}

async function doCheckUpdates() {
  const st = S.installed;
  if (!st) return;
  st.view = 'updates';
  st.checking = true;
  st.updates = null;
  st.picked = {};
  refreshInstalled();
  try {
    const j = await GET('updates', { instanceId: st.instId, kind: st.kind });
    st.updates = j.data || [];
    (st.updates || []).forEach(x => { st.picked[x.file] = true; });
  } catch (e) {
    st.updates = [];
    toast('检查失败：' + e.message, 'err');
  }
  st.checking = false;
  refreshInstalled();
}

/* ---------------- 导入（本地整合包 / 游戏目录） ---------------- */
function openImport() {
  S.imp = { tab: 'file', file: null, path: '', scan: null, name: '', mc: '', loader: 'vanilla', loaderVersion: '', busy: false, up: null, peek: null, scanning: false };
  renderImport();
}

function renderImport() {
  const im = S.imp;
  const tabs = `<div class="tabs mb12">
    <button class="tab ${im.tab === 'file' ? 'active' : ''}" data-act="impTab" data-tab="file">整合包文件</button>
    <button class="tab ${im.tab === 'folder' ? 'active' : ''}" data-act="impTab" data-tab="folder">游戏文件夹</button>
  </div>`;

  let body = '';
  if (im.tab === 'file') {
    if (im.up && im.up.active) {
      body = `
      <div class="dropzone busy">
        <b>正在上传 ${esc(im.up.name)}</b>
        <span>${size(im.up.loaded)} / ${size(im.up.total)} · ${im.up.pct}%</span>
        <span class="muted dz-txt" style="font-size:12px;margin-top:8px">${size(im.up.loaded)} / ${size(im.up.total)} · ${im.up.pct}%</span>
        <div class="progress" style="margin-top:10px;width:100%"><i style="width:${im.up.pct}%"></i></div>
        <span class="muted" style="font-size:11.5px;margin-top:8px">传完会自动解析包里的内容，先看清楚再决定要不要装</span>
        <button class="btn sm danger" style="margin-top:12px" data-act="impAbort">取消上传</button>
      </div>`;
    } else if (im.peek) {
      body = peekHtml(im.peek);
    } else {
      body = `
      <div class="guide-steps">
        <div><b>1</b> 先从网站把整合包下载到电脑：<b>CurseForge</b> 是 <code>.zip</code>，<b>Modrinth</b> 是 <code>.mrpack</code></div>
        <div><b>2</b> 把文件拖到下面的虚线框里，或者点它选择文件（也可以直接粘路径）</div>
        <div><b>3</b> 会先解析出这个包的内容给你确认，确认无误再点「开始导入」</div>
      </div>
      <div class="dropzone" id="dropzone">
        <svg viewBox="0 0 24 24"><path d="M12 16V4m0 0 4 4m-4-4L8 8"/><path d="M4 16v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2"/></svg>
        <b>把整合包拖到这里</b>
        <span>支持 CurseForge 整合包 (.zip) 与 Modrinth 整合包 (.mrpack)<br>也可以点这里选择文件</span>
      </div>
      <div class="field mt16">
        <label>或者直接粘贴文件路径</label>
        <div class="flex gap8">
          <input class="input" id="impPath" placeholder="例如 E:\\下载\\RLCraft-1.12.2.zip" value="${esc(im.path)}" style="padding-left:12px">
          <button class="btn sm" data-act="impPickFile">浏览…</button>
          <button class="btn sm primary" data-act="impPeek">解析</button>
        </div>
      </div>
      <p class="muted" style="font-size:11.5px;line-height:1.7">
        点「浏览…」选电脑里的文件时不需要上传，直接本地读取，大文件也很快。
      </p>`;
    }
  } else {
    const sc = im.scan;
    let scanHtml = '';
    if (sc) {
      const verOpts = (sc.versions || []).map(v => {
        const label = `${v.id}${v.loader !== 'vanilla' ? ' · ' + v.loader : ''}`;
        return `<option value="${esc(v.id)}" ${(im.mc === v.mcVersion && (im.loader || 'vanilla') === v.loader) ? 'selected' : ''}>${esc(label)}</option>`;
      }).join('');
      scanHtml = `<div class="scan-card">
        <div class="scan-row"><span>识别结果</span><b>${{
        game: '游戏目录（含 versions）', curseforge_pack: 'CurseForge 整合包目录',
        modrinth_pack: 'Modrinth 整合包目录', instance: '普通实例目录', unknown: '未识别'
      }[sc.type] || sc.type}</b></div>
        ${sc.mcVersion ? `<div class="scan-row"><span>游戏版本</span><b>${esc(sc.mcVersion)}</b></div>` : ''}
        ${sc.loader && sc.loader !== 'vanilla' ? `<div class="scan-row"><span>加载器</span><b>${esc(LOADER_LABEL[sc.loader] || sc.loader)} ${esc(sc.loaderVersion || '')}</b></div>` : ''}
        <div class="scan-row"><span>模组 / 材质 / 光影 / 存档</span><b>${sc.mods} / ${sc.resourcepacks} / ${sc.shaderpacks} / ${sc.saves}</b></div>
        ${(sc.notes || []).map(n => `<div class="muted" style="font-size:11.5px;margin-top:6px">· ${esc(n)}</div>`).join('')}
        ${(sc.versions || []).length > 1 ? `<div class="field mt12"><label>选择要使用的版本</label>
          <select class="input" id="impVerSel">${verOpts}</select></div>` : ''}
        ${(sc.type === 'instance' || sc.type === 'unknown') ? `
          <div class="field mt12"><label>这个目录没有版本信息，请手动指定</label>
            <div class="flex gap8 wrap">
              <select class="input" id="impMc" style="width:auto;min-width:130px">
                <option value="">选择游戏版本</option>
                ${(S.versions || []).filter(v => v.type === 'release').slice(0, 120).map(v => `<option value="${esc(v.id)}" ${im.mc === v.id ? 'selected' : ''}>${esc(v.id)}</option>`).join('')}
              </select>
              <select class="input" id="impLoader" style="width:auto;min-width:130px">
                ${['vanilla', 'fabric', 'forge', 'neoforge', 'quilt'].map(l => `<option value="${l}" ${im.loader === l ? 'selected' : ''}>${LOADER_LABEL[l]}</option>`).join('')}
              </select>
              <input class="input" id="impLv" placeholder="加载器版本" value="${esc(im.loaderVersion)}" style="width:130px;padding-left:12px">
            </div>
          </div>` : ''}
      </div>`;
    }
    body = `
      <div class="field">
        <label>选择或粘贴游戏目录</label>
        <div class="flex gap8">
          <input class="input" id="impPath" placeholder="例如 E:\\Games\\.minecraft 或 E:\\整合包\\RLCraft" value="${esc(im.path)}" style="padding-left:12px">
          <button class="btn sm" data-act="impPickFolder">浏览…</button>
          <button class="btn sm primary" data-act="impScan">扫描</button>
        </div>
      </div>
      ${scanHtml || `<div class="muted" style="font-size:12px;line-height:1.8;padding:6px 2px">
        支持导入：<br>
        · 已有的 <b>.minecraft</b> 目录（自动找出版本与加载器）<br>
        · 直接解压出来的 <b>CurseForge 整合包文件夹</b>（按 manifest 补齐缺失模组）<br>
        · 任意带着 mods / saves 的实例目录（需手动指定版本）
      </div>`}
      <div class="field mt12">
        <label>实例名称（可选）</label>
        <input class="input" id="impName" placeholder="不填则用文件夹名" value="${esc(im.name)}" style="padding-left:12px">
      </div>`;
  }

  openModal(`<div class="modal">
    <div class="modal-head"><h3>导入</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      ${tabs}
      ${body}
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      ${im.tab === 'file'
      ? (im.peek
        ? `<button class="btn" data-act="impReset">重新选择</button>
           <button class="btn primary" data-act="impDoFile" ${im.busy ? 'disabled' : ''}>${im.busy ? '正在启动…' : '开始导入'}</button>`
        : `<button class="btn primary" data-act="impPickFile">选择整合包文件…</button>`)
      : `<button class="btn primary" data-act="impDoFolder" ${(!im.scan || im.busy) ? 'disabled' : ''}>导入并补齐</button>`}
    </div>
  </div>`);

  const dz = $('#dropzone');
  if (dz) {
    dz.addEventListener('dragover', e => { e.preventDefault(); dz.classList.add('over'); });
    dz.addEventListener('dragleave', () => dz.classList.remove('over'));
    dz.addEventListener('drop', async e => {
      e.preventDefault();
      e.stopPropagation();
      dz.classList.remove('over');
      // 走统一拖拽流程：整合包继续解析，模组/材质/光影等转成「装进当前实例」
      await importDroppedFiles(e.dataTransfer.files);
    });
    dz.addEventListener('click', async () => {
      // 走系统文件对话框：拿得到本地路径，几 MB 都不用上传
      const j = await POST('pick', { kind: 'file' }).catch(() => null);
      if (j && j.data && j.data.path) await doPeek(j.data.path);
    });
  }
  const vs = $('#impVerSel');
  if (vs && S.imp.scan) {
    const found = (S.imp.scan.versions || []).find(v => v.id === vs.value);
    S.imp.mc = found ? found.mcVersion : S.imp.scan.mcVersion;
    S.imp.loader = found ? found.loader : S.imp.scan.loader;
    S.imp.loaderVersion = found ? found.loaderVersion : S.imp.scan.loaderVersion;
    vs.onchange = () => {
      const f2 = (S.imp.scan.versions || []).find(v => v.id === vs.value);
      if (f2) { S.imp.mc = f2.mcVersion; S.imp.loader = f2.loader; S.imp.loaderVersion = f2.loaderVersion; }
      renderImport();
    };
  }
}

/* 整合包内容预览卡片 */
function peekHtml(p) {
  const lv = LOADER_LABEL[p.loader] || p.loader || '原版';
  const loaderTxt = (!p.loader || p.loader === 'vanilla')
    ? '原版（无模组加载器）' : `${lv}${p.loaderVersion ? ' ' + p.loaderVersion : ''}`;
  const bad = p.type === 'unknown';
  const rows = [
    ['识别为', p.typeLabel],
    ['整合包名', p.name || '—'],
    ['游戏版本', p.mcVersion || '包里没写，导入时要手动选'],
    ['加载器', loaderTxt],
    p.requiresJava ? ['建议 Java', 'Java ' + p.requiresJava] : null,
    ['需要下载', (p.modCount || 0) + ' 个文件'],
    p.overrides ? ['覆盖文件', p.overrides + ' 个（配置 / 存档 / 资源）'] : null,
    ['文件大小', size(p.size)],
  ].filter(Boolean).map(([k, v]) => `<div class="scan-row"><span>${k}</span><b>${esc(String(v))}</b></div>`).join('');

  const mods = (p.mods || []);
  const shown = mods.slice(0, 60);
  const modHtml = shown.length ? `
    <div class="peek-sub">包里的内容 <span class="muted">（${mods.length} 项${mods.length > 60 ? '，只列前 60 个' : ''}）</span></div>
    <div class="peek-mods">${shown.map(m => `<div class="peek-mod">
        <span class="pm-name">${esc(m.name || '未命名')}</span>
        ${m.size ? `<span class="muted pm-size">${size(m.size)}</span>` : ''}
      </div>`).join('')}</div>` : '';

  const warn = (p.warnings || []).length
    ? `<div class="peek-warn">${p.warnings.map(w => `· ${esc(w)}`).join('<br>')}</div>` : '';

  return `<div class="scan-card">
    <div class="scan-row" style="border:none;padding-top:0">
      <span>📦 ${esc(p.file)}</span>
      <b class="${bad ? 'peek-bad' : 'peek-ok'}">${bad ? '认不出来' : '识别成功'}</b>
    </div>
    ${rows}
    ${warn}
  </div>
  ${modHtml}
  <div class="field mt12">
    <label>实例名称（可选）</label>
    <input class="input" id="impName" placeholder="不填则用整合包名" value="${esc(S.imp.name || p.name || '')}" style="padding-left:12px">
  </div>
  <p class="muted" style="font-size:11.5px;line-height:1.7">
    点「开始导入」后会：创建实例 → 装对应版本与加载器 → 按清单下载全部内容 → 释放配置。整个过程有进度条，随时能取消。
  </p>`;
}

async function doPeek(path) {
  const p = String(path || '').trim().replace(/^"|"$/g, '');
  if (!p) return;
  S.imp.path = p;
  S.imp.peek = null;
  S.imp.scanning = true;
  renderImport();
  try {
    const j = await GET('pack_peek', { path: p });
    S.imp.peek = j.data || null;
    S.imp.name = S.imp.name || (j.data && j.data.name) || '';
  } catch (e) {
    S.imp.peek = null;
    toast('解析失败：' + e.message, 'err');
  }
  S.imp.scanning = false;
  renderImport();
}

function uploadPack(file) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    _upXhr = xhr;
    xhr.open('POST', '/api/import_pack_upload');
    xhr.setRequestHeader('X-File-Name', encodeURIComponent(file.name));
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.onload = () => {
      try { resolve(JSON.parse(xhr.responseText)); } catch (e) { reject(new Error('响应异常')); }
    };
    xhr.onerror = () => reject(new Error('上传失败'));
    xhr.onabort = () => resolve({ ok: false, error: '已取消上传' });
    xhr.upload.onprogress = (e) => {
      if (!e.lengthComputable) return;
      const pct = Math.min(99, Math.round(e.loaded / e.total * 100));
      // 拖入的资源文件不一定会打开导入窗口，S.imp 可能为空
      if (S.imp) {
        S.imp.up = { active: true, name: file.name, loaded: e.loaded, total: e.total, pct: pct };
        updateUploadUI();          // 只动进度条，绝不重开弹窗
      }
      const mask = document.getElementById('dropMask');
      const t = mask && mask.querySelector('.drop-mask-inner span');
      if (t) t.textContent = file.name + ' · ' + pct + '%';
    };
    xhr.send(file);
  });
}

let _upXhr = null;
function abortUpload() {
  if (_upXhr) { try { _upXhr.abort(); } catch (e) { } }
  _upXhr = null;
  if (S.imp) S.imp.up = null;
}

function updateUploadUI() {
  const u = S.imp && S.imp.up;
  if (!u) return;
  const dz = document.querySelector('.dropzone.busy');
  if (!dz) return;
  const bar = dz.querySelector('.progress > i');
  if (bar) bar.style.width = u.pct + '%';
  const txt = dz.querySelector('.dz-txt');
  if (txt) txt.textContent = size(u.loaded) + ' / ' + size(u.total) + ' · ' + u.pct + '%';
}

/* ---------------- Java 体检弹窗 ---------------- */
async function doLaunch(id, payload) {
  const j = await POST('launch', Object.assign({ instanceId: id }, payload || {}));
  trackTask(j.data);
  toast('正在启动…');
  setTimeout(() => { loadState(); }, 2500);
}

function instById(id) {
  return ((S.state && S.state.instances) || []).find(i => i.id === id) || null;
}
/* Mojang 从 1.20 起才支持 --quickPlay*；1.19 及更早只能普通启动 */
function supportsQuickPlay(mc) {
  const n = String(mc || '').match(/\d+/g) || [];
  const a = Number(n[0] || 0), b = Number(n[1] || 0);
  return a > 1 || (a === 1 && b >= 20);
}
/* 普通启动和「直接进世界」共用同一套 preflight / Java 体检流程 */
async function startInstance(id, payload, btn) {
  if (!(S.state.currentAccount || {}).name) {
    toast('还没设置游戏 ID，先去「账号」页面设置一下', 'err');
    go('account');
    return;
  }
  const old = btn ? btn.innerHTML : '';
  if (btn) { btn.disabled = true; btn.innerHTML = '检查环境…'; }
  try {
    const pf = await GET('preflight', { instanceId: id });
    const info = pf.data;
    if (info.status === 'ok') {
      if (btn) btn.innerHTML = '启动中…';
      await doLaunch(id, payload || {});
    } else {
      if (btn) { btn.disabled = false; btn.innerHTML = old; }
      openJavaModal(id, info, payload || {});
    }
  } catch (e) {
    if (btn) { btn.disabled = false; btn.innerHTML = old; }
    toast(e.message, 'err');
  }
}

function openJavaModal(id, info, extra) {
  S.javaModal = {
    id, info,
    extra: extra || {},
    mode: 'auto',
    path: (info.best && info.best.path) || (info.javas[0] && info.javas[0].path) || null,
  };
  renderJavaModal();
}

function renderJavaModal() {
  const m = S.javaModal;
  const info = m.info;
  const cur = info.current;
  const need = info.need;
  const warn = info.status === 'missing';

  const optAuto = `<div class="loader-card ${m.mode === 'auto' ? 'sel' : ''}" data-act="jmPick" data-mode="auto" style="display:flex;gap:11px;align-items:flex-start">
      <div style="font-size:17px;line-height:1.2">${info.hasCompatible ? '✅' : '⬇️'}</div>
      <div>
        <b>自动选择${info.hasCompatible ? '（推荐）' : '并下载'}</b>
        <span>${info.hasCompatible
      ? `使用本机已安装的 Java ${esc(String(info.best.major))}（${esc(info.best.version)}）`
      : `本机没有兼容的 Java，启动前自动下载官方 Java ${need}（约 40–70 MB）`}</span>
      </div>
    </div>`;

  const javaOpts = (info.javas || []).map(j =>
    `<option value="${esc(j.path)}" ${m.path === j.path ? 'selected' : ''}>Java ${esc(j.version)} (${j.compatible ? '兼容' : '不兼容'}) · ${esc(j.vendor)}</option>`
  ).join('') || `<option value="">本机未检测到 Java</option>`;

  const dlBtns = [8, 17, 21].map(v => `<button class="btn sm" data-act="jmDownload" data-major="${v}" data-id="${m.id}">下载 Java ${v}</button>`).join('');

  const optManual = `<div class="loader-card ${m.mode === 'manual' ? 'sel' : ''}" style="cursor:default">
      <div class="flex center gap8" data-act="jmPick" data-mode="manual" style="cursor:pointer">
        <b>2 · 手动选择 Java</b>
      </div>
      <div class="flex gap8 mt8 wrap">
        <select class="input" id="jmJavaSel" data-act="jmSelectJava" style="width:auto;min-width:260px;padding-left:10px">${javaOpts}</select>
        ${dlBtns}
      </div>
      <span style="margin-top:6px">选一个本机已有的 Java，或先下载指定版本再回到这里选择</span>
    </div>`;

  const optForce = cur ? `<div class="loader-card ${m.mode === 'force' ? 'sel' : ''}" data-act="jmPick" data-mode="force" style="display:flex;gap:11px;align-items:flex-start">
      <div style="font-size:17px;line-height:1.2">⚠️</div>
      <div><b>强制使用当前 Java（不推荐）</b>
        <span>直接用 Java ${esc(String(cur.major))} 启动，可能闪退、报错或模组不加载</span></div>
    </div>` : '';

  openModal(`<div class="modal" style="width:min(680px,calc(100vw - 48px))">
    <div class="modal-head">
      <h3>${warn ? '未检测到 Java' : 'Java 版本不匹配'}</h3>
      <button class="icon-btn sm" data-act="closeModal">✕</button>
    </div>
    <div class="modal-body">
      <div class="card pad" style="box-shadow:none;background:var(--surface-2);border:none;margin-bottom:16px">
        <div class="flex between center wrap gap8">
          <div>
            <div style="font-size:13.5px;font-weight:650">${esc(info.instanceName || '当前实例')}</div>
            <div class="muted" style="font-size:12px;margin-top:4px">Minecraft ${esc(info.mcVersion || '')}</div>
          </div>
          <div class="right">
            <div style="font-size:12.5px"><span class="muted">需要</span> <b style="color:var(--accent-text)">Java ${need}</b></div>
            <div style="font-size:12.5px;margin-top:4px"><span class="muted">当前</span>
              <b style="color:${info.status === 'ok' ? 'var(--accent-text)' : 'var(--danger)'}">${cur ? 'Java ' + esc(String(cur.major)) + '（' + esc(cur.version) + '）' : '无'}</b></div>
          </div>
        </div>
      </div>
      <div style="font-size:12.5px;color:var(--text-2);margin-bottom:10px">选择一个处理方式：</div>
      <div class="flex" style="flex-direction:column;gap:9px">${optAuto}${optManual}${optForce}</div>
      <p class="muted" style="font-size:11.5px;margin:14px 0 0;line-height:1.7">
        提示：1.20.5+ 需要 Java 21，1.18~1.20.4 需要 Java 17，1.16.5 及更早需要 Java 8。
        选好的 Java 会记住到该实例的设置里。
      </p>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="jmStart">开始启动</button>
    </div>
  </div>`);
}

/* ---------------- 模组名汉化 ---------------- */
const NAME_ZH = {};

function applyName(t, zh, en) {
  if (!zh || t.dataset.zh === '1') return;
  t.dataset.zh = '1';
  t.textContent = zh;
  t.title = '原名：' + en;
  const b = document.createElement('span');
  b.className = 'tag grey';
  b.style.cssText = 'margin-left:6px;font-weight:400;opacity:.75';
  b.textContent = en;
  t.appendChild(b);
}

function applyHint(t, zh) {
  if (!zh || t.dataset.hint === '1') return;
  t.dataset.hint = '1';
  const b = document.createElement('span');
  b.className = 'tag grey';
  b.style.cssText = 'margin-left:6px;font-weight:400;opacity:.7';
  b.textContent = zh;
  b.title = '标题包含已收录模组：' + zh + '（这不是该模组的正式译名）';
  t.appendChild(b);
}

async function translateTitles(retry) {
  if (!trOn()) return;
  const cards = $$('#view .res-card');
  if (!cards.length) return;
  const todo = [];
  cards.forEach(el => {
    const t = el.querySelector('.res-title');
    if (!t) return;
    if (!t.dataset.en) t.dataset.en = (t.textContent || '').trim();
    const en = t.dataset.en;
    if (!en) return;
    if (NAME_ZH[en]) { applyName(t, NAME_ZH[en], en); return; }
    todo.push(t);
  });
  if (!todo.length) return;
  const names = [...new Set(todo.map(t => t.dataset.en))];
  try {
    const j = await GET('names_zh', { names: names.join('|'), offline: S.online === false ? 1 : 0 });
    const map = j.data || {}, hints = j.hints || {};
    // 只缓存命中的；没命中的留着下次再查，才能捡到后台刚学到的中文名
    names.forEach(n => { if (map[n]) NAME_ZH[n] = map[n]; });
    todo.forEach(t => {
      const zh = map[t.dataset.en] || '';
      if (zh) applyName(t, zh, t.dataset.en);
      else applyHint(t, hints[t.dataset.en]);   // 衍生模组只给关联提示，不编造译名
    });
    // 服务端在后台慢慢补词库，8 秒后只做一次本地拾取，不反复轮询
    if (!retry && j.learning > 0) setTimeout(() => translateTitles(true), 8000);
  } catch (e) { /* 失败就保留英文名 */ }
}

/* ---------------- 分类筛选 ---------------- */
function catKey() { return S.search.source + ':' + S.kind; }

async function ensureCategories(force) {
  const k = catKey();
  if (!force && S.catCache[k]) return S.catCache[k];
  try {
    const j = await GET('categories', { source: S.search.source, kind: S.kind });
    S.catCache[k] = j.data || [];
  } catch (e) { S.catCache[k] = []; }
  translateCats(S.catCache[k]);
  return S.catCache[k];
}

/* 词典里没有的分类，用机翻补成中文，翻好直接重画 */
async function translateCats(list) {
  const need = (list || []).filter(c => c.tr === 1 && c.label === c.name);
  if (!need.length) return;
  if (!trOn()) { need.forEach(c => { c.tr = 0; }); return; }
  try {
    const zhs = await trBatch(need.map(c => c.name));
    need.forEach((c, i) => { if (zhs[i] && zhs[i] !== c.name) { c.label = zhs[i]; c.tr = 0; } });
  } catch (e) { /* 翻不出来就留英文 */ }
  const row = document.getElementById('catRow');
  if (row) row.innerHTML = catChips();
}

function catChips() {
  const list = S.catCache[catKey()] || [];
  if (!list.length) return '';
  const sel = (S.search.cats || []).map(String);
  const LIMIT = 16;
  const shown = S.catOpen ? list : list.slice(0, LIMIT);
  const chips = shown.map(c => {
    const id = String(c.id);
    return `<button class="chip${sel.includes(id) ? ' on' : ''}" data-act="pickCat" data-cat="${esc(id)}" title="${esc(c.name)}">${esc(c.label)}</button>`;
  }).join('');
  const more = list.length > LIMIT
    ? `<button class="chip ghost" data-act="catMore">${S.catOpen ? '收起 ▴' : '更多 ' + (list.length - LIMIT) + ' 项 ▾'}</button>` : '';
  const clear = sel.length ? `<button class="chip clear" data-act="catClear">✕ 清除</button>` : '';
  const cfOnly = S.search.source === 'curseforge';
  const both = S.search.source === 'both';
  const modeBtn = `<button class="chip mode${S.catMulti ? ' on' : ''}" data-act="catMode"
      title="多选时要求同时满足所有分类，结果更少但更精准">${S.catMulti ? '多选 · 同时满足' : '单选'}</button>`;
  const mrOnly = both && sel.some(id => {
    const c = list.find(x => String(x.id) === id);
    return c && c.cf === null;
  });
  let tip = '';
  if (cfOnly) tip = sel.length ? '<span class="cat-tip">CurseForge 只支持单分类</span>' : '';
  else if (mrOnly) tip = '<span class="cat-tip">这个分类 CurseForge 没有对应项，本次只筛 Modrinth</span>';
  else if (S.catMulti && sel.length > 1) tip = `<span class="cat-tip">已选 ${sel.length} 个 · 必须同时符合，结果会很少</span>`;
  else if (sel.length === 1) tip = '<span class="cat-tip">已按该分类筛选（两个平台同时生效）</span>';
  else tip = '<span class="cat-tip">点一个分类即可，排前面的两个平台都能筛</span>';
  return `<div class="cat-bar"><span class="cat-label">分类</span>${chips}${more}${clear}${modeBtn}${tip}</div>`;
}

/* ---------------- 自动汉化 ---------------- */
const TR = { cache: {} };

function trOn() {
  return !(S.state && S.state.settings && S.state.settings.translateEnabled === false);
}

function looksEnglish(t) {
  if (!t) return false;
  const cn = (t.match(/[\u4e00-\u9fff]/g) || []).length;
  return /[A-Za-z]/.test(t) && cn * 4 < t.length;
}

async function trBatch(texts) {
  const uniq = [...new Set(texts.filter(looksEnglish))];
  const need = uniq.filter(t => !(t in TR.cache));
  if (need.length) {
    try {
      const j = await POST('translate_batch', { texts: need });
      (j.data || []).forEach((zh, i) => { TR.cache[need[i]] = zh || need[i]; });
    } catch (e) { /* 失败保留原文 */ }
    need.forEach(t => { if (!(t in TR.cache)) TR.cache[t] = t; });
  }
  return texts.map(t => TR.cache[t] || t);
}

async function trOne(text) {
  if (!looksEnglish(text)) return text;
  if (text in TR.cache) return TR.cache[text];
  try {
    const j = await GET('translate', { text });
    const zh = (j.data && j.data.zh) || text;
    TR.cache[text] = zh;
    return zh;
  } catch (e) { return text; }
}

async function translateCards() {
  if (!trOn() || !S.results || !S.results.items) return;
  const cards = $$('#view .res-card');
  if (!cards.length) return;
  const sums = cards.map(el => {
    const d = el.querySelector('.res-desc');
    return d ? d.textContent : '';
  });
  const zh = await trBatch(sums);
  cards.forEach((el, i) => {
    const desc = el.querySelector('.res-desc');
    if (!desc || !zh[i] || zh[i] === sums[i]) return;
    desc.textContent = zh[i];
    desc.dataset.origin = sums[i];
    const foot = el.querySelector('.res-foot');
    if (foot && !foot.querySelector('.tr-badge')) {
      const b = document.createElement('span');
      b.className = 'tag grey tr-badge';
      b.textContent = '机翻';
      b.title = '点击查看英文原文';
      b.style.cursor = 'pointer';
      b.onclick = (ev) => {
        ev.stopPropagation();
        const showing = desc.dataset.showOrigin === '1';
        desc.textContent = showing ? zh[i] : sums[i];
        desc.dataset.showOrigin = showing ? '0' : '1';
        b.textContent = showing ? '机翻' : '原文';
      };
      foot.appendChild(b);
    }
  });
}

/* ---------------- 收藏 ---------------- */
async function toggleFav(it, isDetail) {
  const key = it.source + ':' + it.id;
  const exists = ((S.state.favorites || []).some(f => f.key === key));
  if (exists) {
    await POST('favorite/remove', { key });
  } else {
    await POST('favorite/add', {
      source: it.source, id: it.id, name: it.name, summary: it.summary,
      icon: it.icon, iconLocal: it.iconLocal || '',
      projectType: it.projectType || (S.detail && S.detail.kind) || 'mod',
      downloads: it.downloads, loaders: it.loaders, versions: it.versions,
    });
  }
  await loadState();
  toast(exists ? '已取消收藏' : '已加入收藏 ★', 'ok');
  if (isDetail) renderDetail(); else renderView();
}

/* ---------------- 崩溃分析 ---------------- */
/* ---------------- 崩溃 / 错误分析 ---------------- */
function crashTipHtml(t, iid) {
  const o = (typeof t === 'string') ? { text: t } : (t || {});
  if (!o.text) return '';
  if (o.act) return `<li><button class="btn-link" data-act="crashAct" data-kind="${esc(o.act)}"` +
    ` data-id="${esc(iid)}" data-q="${esc(o.q || '')}">${esc(o.text)} ›</button></li>`;
  return `<li>${esc(o.text)}</li>`;
}

function crashCardHtml(m, iid, primary) {
  const isInfo = m.level === 'info';
  const tag = primary ? '<span class="tag red">主要原因</span>'
    : (isInfo ? '<span class="tag grey">线索</span>' : '<span class="tag orange">其它可能</span>');
  const meta = [m.confidence ? `置信度 ${m.confidence}` : '', m.stage || '']
    .filter(Boolean).map(x => `<span class="tag grey">${esc(x)}</span>`).join('');
  const mods = (m.mods || []).filter(Boolean)
    .map(x => `<span class="tag grey mono">${esc(x)}</span>`).join('');
  return `<div class="crash-item${primary ? ' crash-primary' : ''}">
    <div class="crash-title">${tag}${esc(m.title || '')}</div>
    <div class="flex gap6 wrap mt6">${meta}${mods}</div>
    <div class="crash-why">${esc(m.why || '')}</div>
    ${(m.tips || []).length ? `<ul class="crash-tips">${m.tips.map(t => crashTipHtml(t, iid)).join('')}</ul>` : ''}
    ${m.snippet ? `<div class="crash-snippet">${esc(m.snippet)}</div>` : ''}
  </div>`;
}

async function crashAction(kind, iid, q) {
  const d = (S.crash && S.crash.data) || {};
  if (kind === 'copy') {
    // 后端已生成并脱敏好的诊断卡；没有就退回一段最小信息，绝不让按钮点了没反应
    const txt = d.card || [
      `Voxel Launcher 崩溃分析 · ${d.instance || ''} (MC ${d.mcVersion || ''})`,
      `结论：${(d.primary || {}).title || '未识别'}`,
      '', '--- 日志末尾 ---', ...(d.tail || []),
    ].filter(Boolean).join('\n');
    try {
      await navigator.clipboard.writeText(txt);
      toast('诊断卡已复制 · 可直接粘贴给群友或 AI', 'ok');
    } catch (err) {
      toast('复制失败：可展开下方日志手动选择文本', 'err');
    }
    return;
  }
  if (kind === 'mods') { closeModal(); await openInstalled(iid, 'mod'); return; }
  if (kind === 'search') {
    closeModal(); S.search.q = q || ''; go('resources');
    setTimeout(() => { const el = $('#rq'); if (el) el.value = S.search.q; doSearch(true); }, 80);
    return;
  }
  if (kind === 'java') { closeModal(); go('java'); return; }
  if (kind === 'inst') { closeModal(); S.instId = iid; go('inst'); return; }
  if (kind === 'log') { closeModal(); go('logs'); return; }
  if (kind === 'report') {
    const fp = d.crashReport || (d.info && d.info.crashReport) || '';
    if (!fp) return toast('本次没有找到崩溃报告', 'err');
    const r = await POST('open_folder', { path: fp });
    if (!r.ok) toast('打开失败：报告文件可能已被清理', 'err');
    return;
  }
  if (kind === 'repair') {
    const j = await POST('repair', { instanceId: iid });
    trackTask(j.data); closeModal(); return;
  }
}

async function openCrash(iid, code, path) {
  const all = S.state.instances || [];
  const inst = all.find(i => i.id === iid) || all[0];
  if (!inst) return toast('还没有实例', 'err');
  openModal(`<div class="modal">
    <div class="modal-head"><h3>正在分析…</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body"><div class="empty"><div class="spinner"></div><p>正在读取游戏日志与崩溃报告</p></div></div>
  </div>`);
  let d;
  try {
    const j = await GET('crash', {
      instanceId: inst.id, exitCode: code == null ? '' : code, path: path || '',
    });
    d = j.data;
  } catch (e) {
    closeModal(); return toast('分析失败：' + e.message, 'err');
  }
  S.crash = { instId: inst.id, data: d };
  const list = d.matched || [];
  const primary = d.primary || list[0];
  const others = list.filter(m => m !== primary);
  const info = d.info || {}, facts = d.facts || {};
  const chips = [
    info.stage ? `阶段：${esc(info.stage)}` : '',
    info.loader ? `加载器：${esc(info.loader)}` : '',
    info.java ? `Java ${esc(info.java)}` : '',
    info.memory ? `内存 ${info.memory} MB` : '',
    info.mods != null ? `已加载 ${info.mods} 个模组` : (d.modCount ? `mods ${d.modCount} 个文件` : ''),
    d.exitCode != null ? `退出码 ${d.exitCode}` : '',
    d.crashReport ? '有崩溃报告' : '',
  ].filter(Boolean).map(t => `<span class="tag grey">${t}</span>`).join('');

  const missRows = (facts.missing || []).map(x => `<tr>
    <td class="mono"><b>${esc(x.mod || '—')}</b></td><td class="mono">${esc(x.requiredBy || '—')}</td>
    <td>${esc(x.version || '—')}</td><td class="mono muted">${esc(x.file || '')}</td></tr>`).join('');
  const factsHtml = [
    info.description ? `<div><b>报告描述：</b>${esc(info.description)}</div>` : '',
    info.exception ? `<div><b>首个异常：</b><span class="mono">${esc(info.exception)}</span></div>` : '',
    facts.rootCause ? `<div><b>根因（Caused by）：</b><span class="mono">${esc(facts.rootCause)}</span></div>` : '',
    missRows ? `<div class="mt8"><b>缺失的前置：</b><table class="crash-table">
      <thead><tr><th>需要安装</th><th>由谁要求</th><th>版本要求</th><th>相关文件</th></tr></thead>
      <tbody>${missRows}</tbody></table></div>` : '',
    (facts.suspect || []).length ? `<div><b>报告点名的模组：</b>${facts.suspect.map(x => `<span class="tag grey mono">${esc(x)}</span>`).join(' ')}</div>` : '',
    (facts.warnings || []).length ? `<div><b>兼容性警示：</b>${facts.warnings.map(x => `<div class="muted">${esc(x)}</div>`).join('')}</div>` : '',
  ].filter(Boolean).join('');

  openModal(`<div class="modal wide">
    <div class="modal-head">
      <div class="flex center gap12">
        <div class="inst-icon" style="width:38px;height:38px;font-size:15px;background:var(--danger-weak);color:var(--danger)">!</div>
        <div><h3>崩溃 / 错误分析</h3>
          <div class="muted" style="font-size:11.5px;margin-top:2px">${esc(d.instance || inst.name)} · Minecraft ${esc(d.mcVersion || inst.mcVersion)}</div>
        </div>
      </div>
      <button class="icon-btn sm" data-act="closeModal">✕</button>
    </div>
    <div class="modal-body">
      <div class="flex gap8 wrap mb12">${chips}</div>
      ${primary ? crashCardHtml(primary, inst.id, true) : '<div class="pad muted">没有可用的分析结果。</div>'}
      ${factsHtml ? `<div class="crash-facts mt12">${factsHtml}</div>` : ''}
      ${others.length ? `<details class="mt12"><summary style="cursor:pointer;font-size:12.5px;font-weight:600">其它 ${others.length} 条线索 / 可能原因</summary><div class="mt8">${others.map(m => crashCardHtml(m, inst.id, false)).join('')}</div></details>` : ''}
      <details class="mt16">
        <summary style="cursor:pointer;font-size:12.5px;font-weight:600">查看日志末尾（最后 40 行）</summary>
        <div class="log-box mt8" style="max-height:240px;font-size:11px">${esc((d.tail || []).join('\n'))}</div>
      </details>
      <div class="crash-card-tip mt12">
        <b>要找人帮忙？</b>点下面的「复制诊断卡」，把文字粘到群里或 AI 对话框就行——
        不用发文件，也不用截图。卡片已自动隐藏你的用户名、路径和 IP。
      </div>
      <p class="muted mt8" style="font-size:11.5px;line-height:1.7">
        结论按置信度排序，「线索」不一定就是崩溃原因。若显示「未能匹配到具体原因」，
        可以复制诊断卡发给整合包作者，或把崩溃报告原文发我补充规则。
      </p>
    </div>
    <div class="modal-foot">
      <button class="btn primary" data-act="crashAct" data-kind="copy" data-id="${esc(inst.id)}">复制诊断卡（发给别人）</button>
      <button class="btn" data-act="crashAct" data-kind="report" data-id="${esc(inst.id)}" ${d.crashReport ? '' : 'disabled'}>打开崩溃报告</button>
      <button class="btn" data-act="openPath" data-path="${esc(d.logPath || '')}" ${d.logPath ? '' : 'disabled'}>打开日志文件</button>
      <button class="btn" data-act="crashAct" data-kind="repair" data-id="${esc(inst.id)}">校验补全文件</button>
      <button class="btn" data-act="closeModal">关闭</button>
    </div>
  </div>`);
}

function checkCrashes() {
  const r = (S.state && S.state.running) || {};
  S.crashShown = S.crashShown || {};
  Object.keys(r).forEach(iid => {
    const info = r[iid];
    if (info.userStopped) return;   // 主动「停止游戏」不算崩溃
    if (info.exitCode === null || info.exitCode === undefined || info.exitCode === 0) return;
    // 带上结束时间，同退出码连续崩溃第二次也能弹
    const k = iid + ':' + info.exitCode + ':' + (info.ended || info.started || '');
    if (S.crashShown[k]) return;
    S.crashShown[k] = true;
    setTimeout(() => openCrash(iid, info.exitCode), 400);
  });
}

/* ---------------- 全窗口拖拽：整合包 / 模组 / 资源 ---------------- */
let _dragDepth = 0;
const DROP_EXTS = /\.(jar|zip|mrpack|litemod)$/i;
const DROP_KINDS = [
  ['mod', '模组'], ['resourcepack', '材质包'], ['shader', '光影'],
  ['datapack', '数据包'], ['plugin', '插件'], ['save', '存档'],
];

function hasFile(e) {
  return e.dataTransfer && Array.from(e.dataTransfer.types || []).includes('Files');
}

function showDropMask(on, title, sub) {
  let m = document.getElementById('dropMask');
  if (on) {
    if (!m) {
      m = document.createElement('div');
      m.id = 'dropMask';
      m.className = 'drop-mask';
      document.body.appendChild(m);
    }
    m.innerHTML = `<div class="drop-mask-inner">
      <svg viewBox="0 0 24 24"><path d="M12 16V4m0 0 4 4m-4-4L8 8"/><path d="M4 16v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2"/></svg>
      <b>${esc(title || '松手，装进当前实例')}</b>
      <span>${esc(sub || '模组 .jar · 整合包 .zip/.mrpack · 材质包 / 光影 / 数据包 / 存档 .zip')}</span>
    </div>`;
  } else if (m) {
    m.remove();
  }
}

/* 当前实例：优先界面上选中的，其次上次玩的 */
function currentInst() {
  const insts = S.state.instances || [];
  const last = S.state.settings && S.state.settings.lastInstance;
  return S.cur || insts.find(i => i.id === last) || insts[0] || null;
}

let _dropBusy = false;

async function importDroppedFiles(files) {
  if (_dropBusy) return toast('正在处理上一批文件，请稍等', 'err');
  const all = Array.from(files || []);
  const list = all.filter(f => f && DROP_EXTS.test(f.name));
  if (!list.length) {
    return toast('支持 .jar 模组、.zip 资源包 / 整合包、.mrpack 整合包', 'err');
  }
  const inst = currentInst();
  if (!inst) return toast('请先在首页创建一个实例，再拖入资源', 'err');

  _dropBusy = true;
  try {
    const uploaded = [];
    try {
      for (let i = 0; i < list.length; i++) {
        const f = list[i];
        showDropMask(true, `正在读取 ${i + 1} / ${list.length}`, f.name + ' · 0%');
        const r = await uploadPack(f).catch(e => ({ ok: false, error: e.message }));
        if (!r || !r.ok) throw new Error((r && r.error) || (f.name + ' 上传失败'));
        const d = r.data || {};
        uploaded.push({ path: d.path, name: d.name || f.name, size: d.size || f.size || 0,
                        detect: d.detect || { kind: 'mod', isPack: false, label: '模组', hint: '' } });
      }
    } catch (e) {
      showDropMask(false);
      return toast(e.message || String(e), 'err');
    }
    showDropMask(false);

    const packs = uploaded.filter(x => x.detect.isPack);
    const resources = uploaded.filter(x => !x.detect.isPack);
    if (packs.length === 1 && uploaded.length === 1) {
      return openImportedPack(packs[0]);          // 单整合包：走原来的导入窗口
    }
    if (packs.length) {
      toast('整合包请单独拖入；这次只安装 ' + resources.length + ' 个资源', 'err');
      if (!resources.length) return;
    }
    if (resources.length) openDropInstallModal(resources, inst.id);
  } finally {
    _dropBusy = false;
  }
}

/* 文件已经上传好了，直接打开原来的整合包导入窗口解析 */
function openImportedPack(r) {
  S.imp = { tab: 'file', file: null, path: r.path, scan: null,
            name: (r.name || '').replace(/\.(zip|mrpack)$/i, ''),
            mc: '', loader: 'vanilla', loaderVersion: '', busy: false,
            up: null, peek: null, scanning: false };
  renderImport();
  return doPeek(r.path);
}

function openDropInstallModal(items, instId) {
  S.drop = { items: items, instanceId: instId };
  renderDropInstallModal();
}

function renderDropInstallModal() {
  const d = S.drop;
  const insts = S.state.instances || [];
  const instOpts = insts.map(i =>
    `<option value="${esc(i.id)}" ${i.id === d.instanceId ? 'selected' : ''}>${esc(i.name)}</option>`).join('');
  const rows = d.items.map((it, idx) => {
    const k = it.kind || it.detect.kind;
    return `<div class="flex center gap8" style="padding:8px 0;border-bottom:1px solid rgba(128,128,128,.18)">
      <div style="flex:1;min-width:0">
        <div style="font-size:13px;word-break:break-all">${esc(it.name)}</div>
        <div class="muted" style="font-size:11.5px">${esc(it.detect.label)}${it.detect.hint ? ' · ' + esc(it.detect.hint) : ''} · ${esc(size(it.size))}</div>
      </div>
      <select class="input" data-drop-kind="${idx}" style="width:112px;flex:none">
        ${DROP_KINDS.map(([v, l]) => `<option value="${v}" ${v === k ? 'selected' : ''}>${l}</option>`).join('')}
      </select>
    </div>`;
  }).join('');
  openModal(`<div class="modal">
    <div class="modal-head"><h3>装进当前实例</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <div class="field"><label>目标实例</label>
        <select class="input" id="dropInst">${instOpts}</select>
        <div class="muted mt8" style="font-size:11.5px">会自动放进对应文件夹；版本隔离的实例会放到版本目录下，游戏才读得到</div>
      </div>
      <div class="field"><label>识别为（可以改）</label>${rows}</div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">取消</button>
      <button class="btn primary" data-act="dropInstallOk">安装 ${d.items.length} 个</button>
    </div>
  </div>`);
  $$('[data-drop-kind]').forEach(sel => {
    sel.onchange = () => { d.items[Number(sel.dataset.dropKind)].kind = sel.value; };
  });
  const si = $('#dropInst');
  if (si) si.onchange = () => { d.instanceId = si.value; };
}

async function doDropInstall() {
  const d = S.drop;
  if (!d || !d.items || !d.items.length) return;
  let done = 0, fail = 0, lastDir = '', lastErr = '';
  for (const it of d.items) {
    try {
      const j = await POST('import_resource', {
        path: it.path, name: it.name, kind: it.kind || it.detect.kind,
        instanceId: d.instanceId,
      });
      done++;
      lastDir = (j.data && j.data.dir) || lastDir;
    } catch (e) {
      fail++;
      lastErr = e.message || String(e);
    }
  }
  closeModal();
  S.drop = null;
  if (done) toast(`已装 ${done} 个${lastDir ? '到 ' + lastDir : ''}`, 'ok');
  if (fail) toast(`${fail} 个失败：${lastErr}`, 'err');
  await loadState();
  renderView();
}

/* ---------------- 事件分发 ---------------- */
document.addEventListener('click', async (e) => {
  const el = e.target.closest('[data-act]');
  if (!el) return;
  const act = el.dataset.act;
  const id = el.dataset.id;
  try {
      switch (act) {
      case 'setAccent': {
        const input = $('#setAccentColor');
        if (input) {
          input.value = el.dataset.color;
          $$('.color-swatch').forEach(x => x.classList.toggle('active', x === el));
          input.dispatchEvent(new Event('change', { bubbles: true }));
        }
        break;
      }
      case 'go': go(el.dataset.view); break;
      case 'closeModal': closeModal(); break;
      case 'newInstance':
        if (!S.versions) { await ensureVersions(); }
        openStarter(); break;
      case 'pickVersion':
        if (!S.versions) { await ensureVersions(); }
        // 用户已经在这个版本上点了「安装」，版本就算定死了，别再让他选第二遍
        openCreate(id, null, true);
        break;
      case 'starterPick': {
        const ver = el.dataset.ver || '';
        const loader = el.dataset.loader || 'vanilla';
        // 已经装过同版本 + 同加载器就直接切过去，别让新人建出一堆重复实例
        const exist = (S.state.instances || []).find(i =>
          i.mcVersion === ver && (i.loader || 'vanilla') === loader);
        if (exist) {
          await POST('set_current', { instanceId: exist.id });
          closeModal();
          await loadCurrent();
          await loadState();
          toast(`你已经有 ${ver} 了，已切换到「${exist.name}」`, 'ok');
          return;
        }
        if (!S.versions) { await ensureVersions(); }
        openCreate(ver || null, loader, true, el.dataset.note || '');
        break;
      }
      case 'createFull':
        // 展开完整选项前把已输入的名字带上，别让用户白打一遍
        S.create.name = (($('#cName') && $('#cName').value) || S.create.name || '').trim();
        S.create.quick = false;
        renderCreate();
        break;
      case 'createFullFresh':
        // 从「新手三选一」弹窗直接进完整表单
        openCreate(null);
        break;
      case 'quickLoader': {
        const keptQ = (($('#cName') && $('#cName').value) || '').trim();
        if (keptQ) S.create.name = keptQ;
        S.create.label = '';        // 换了加载器，"最新正式版，纯净生存…" 这类推荐语就不准了
        S.create.loader = el.dataset.id;
        S.create.loaderVersion = null;
        renderCreate();
        if (S.create.loader !== 'vanilla') loadLoaderVersions(S.create.loader, S.create.mc);
        break;
      }
      case 'createPickMc': {
        const keptMc = (($('#cName') && $('#cName').value) || '').trim();
        if (keptMc) S.create.name = keptMc;
        S.create.mc = id;
        S.create.name = S.create.name || `${id}`;
        renderCreate();
        if (S.create.loader !== 'vanilla') loadLoaderVersions(S.create.loader, id);
        break;
      }
      case 'createPickLoader': {
        const keptLd = (($('#cName') && $('#cName').value) || '').trim();
        if (keptLd) S.create.name = keptLd;
        S.create.loader = id;
        S.create.loaderVersion = null;
        renderCreate();
        break;
      }
      case 'createPickDir': {
        const j = await POST('pick', { kind: 'folder', title: '选择这个实例装到哪个文件夹', initial: S.state.app.instanceRoot });
        if (j.data && j.data.path) {
          S.create.dir = j.data.path;
          const inp = $('#cDir');
          if (inp) inp.value = j.data.path;
        }
        break;
      }
      case 'createDirReset': {
        S.create.dir = '';
        const inp2 = $('#cDir');
        if (inp2) inp2.value = '';
        break;
      }
      case 'doCreate': {
        const c = S.create;
        if (!c.mc) return toast('请选择游戏版本', 'err');
        const name = ($('#cName') && $('#cName').value || '').trim() || c.mc;
        const lv = c.loader === 'vanilla' ? null : (($('#cLoaderVer') && $('#cLoaderVer').value) || c.loaderVersion);
        if (c.loader !== 'vanilla' && !lv) {
          return toast(c.quick ? '正在获取加载器版本，稍等一下再点' : '请选择加载器版本', 'err');
        }
        const dir = ($('#cDir') && $('#cDir').value || '').trim().replace(/^"|"$/g, '');
        closeModal();
        el.disabled = true;
        const j = await POST('install', { mcVersion: c.mc, loader: c.loader, loaderVersion: lv, name,
                                          gameDir: dir || undefined });
        trackTask(j.data);
        break;
      }
      case 'launch': {
        await startInstance(id, {}, el);
        break;
      }
      case 'openQuickPlay': {
        openQuickPlay();
        break;
      }
      case 'refreshQuickSaves': {
        S.homeSaves = null;
        await ensureHomeSaves();
        renderQuickPlayModal();
        break;
      }
      case 'qpLaunchNormal': {
        closeModal();
        await startInstance(id, {}, null);
        break;
      }
      case 'qpManageSaves': {
        closeModal();
        await openInstalled(id, 'save');
        break;
      }
      case 'quickPlayWorld': {
        // 首页弹窗带 data-inst；已安装内容弹窗沿用 S.installed.instId
        const inst = el.dataset.inst || (S.installed && S.installed.instId) || (S.cur && S.cur.id);
        if (!inst) break;
        closeModal();
        await startInstance(inst, {
          quickPlay: { mode: 'singleplayer', target: el.dataset.folder || '' }
        }, null);
        break;
      }
      case 'jmPick': {
        S.javaModal.mode = el.dataset.mode;
        if (el.dataset.mode === 'manual' && el.dataset.path) S.javaModal.path = el.dataset.path;
        renderJavaModal();
        break;
      }
      case 'jmSelectJava': {
        S.javaModal.mode = 'manual';
        S.javaModal.path = $('#jmJavaSel').value;
        renderJavaModal();
        break;
      }
      case 'jmDownload': {
        const major = Number(el.dataset.major);
        closeModal();
        const j = await POST('java_download', { major });
        toast(`开始下载 Java ${major}`);
        const t = j.data;
        S.tasks[t.id] = Object.assign({}, t, { logs: [] });
        renderTasks();
        const wait = async () => {
          const r = await GET('task/' + t.id);
          S.tasks[t.id] = r.data; renderTasks();
          if (r.data.status === 'running') { setTimeout(wait, 800); return; }
          if (r.data.status === 'error') return toast(r.data.error || '下载失败', 'err');
          await POST('java_scan', {});
          await loadState();
          toast(`Java ${major} 下载完成，可以启动了`, 'ok');
          const pf = await GET('preflight', { instanceId: id });
          openJavaModal(id, pf.data);
        };
        setTimeout(wait, 600);
        break;
      }
      case 'jmStart': {
        const m = S.javaModal;
        const payload = Object.assign({ instanceId: m.id }, m.extra || {});
        if (m.mode === 'auto') payload.javaMode = m.info.hasCompatible ? 'auto' : 'download';
        else if (m.mode === 'manual') { payload.javaMode = 'manual'; payload.javaPath = m.path; }
        else payload.javaMode = 'force';
        closeModal();
        await doLaunch(m.id, payload);
        break;
      }
      case 'stop': {
        const j = await POST('stop', { instanceId: id });
        if (j.data) toast('已停止游戏', 'ok');
        else toast('游戏已经不在运行了，状态已刷新', 'err');
        await loadState();
        renderView();
        break;
      }
      case 'pickCat': {
        const c = el.dataset.cat;
        const cur = (S.search.cats || []).map(String);
        S.search.q = ($('#rq') ? $('#rq').value : S.search.q) || '';
        const single = S.search.source === 'curseforge' || !S.catMulti;
        if (single) {
          // 单选：再点同一个就取消，点别的就替换
          S.search.cats = cur.length === 1 && cur[0] === c ? [] : [c];
        } else {
          S.search.cats = cur.includes(c) ? cur.filter(x => x !== c) : cur.concat([c]);
        }
        S.search.page = 0;
        renderView();
        doSearch(false);
        break;
      }
      case 'catMode': {
        S.catMulti = !S.catMulti;
        localStorage.setItem('ysxm-cat-multi', S.catMulti ? '1' : '0');
        if (!S.catMulti && (S.search.cats || []).length > 1) {
          S.search.cats = S.search.cats.slice(0, 1);   // 切回单选时只留第一个
        }
        const row = document.getElementById('catRow');
        if (row) row.innerHTML = catChips();
        if ((S.search.cats || []).length) { S.search.page = 0; doSearch(false); }
        break;
      }
      case 'catClear': {
        S.search.cats = [];
        S.search.page = 0;
        renderView();
        doSearch(false);
        break;
      }
      case 'switchSrc': {
        const dups = (S.detail && S.detail.item && S.detail.item.dupes) || [];
        const dp = dups[+el.dataset.idx];
        if (!dp) break;
        const cur = S.detail.item;
        openDetailItem({
          source: dp.source, id: dp.id, slug: dp.slug, name: dp.name || cur.name,
          icon: cur.icon, summary: cur.summary, downloads: dp.downloads,
          url: dp.url, projectType: S.detail.kind, loaders: cur.loaders,
          versions: cur.versions, follows: cur.follows,
        }, S.detail.kind);
        break;
      }
      case 'catMore': {
        S.catOpen = !S.catOpen;
        const row = document.getElementById('catRow');
        if (row) row.innerHTML = catChips();
        break;
      }
      case 'instMenu': goInst(id); break;
      case 'goInst': {
        goInst(id);
        break;
      }
      case 'accMode': {
        // 跟 PCL2 一样：切到正版但还没登录 → 就地显示「添加新账号 / 登录」，
        // 不再把人甩到账号页；有对应账号就切过去
        const mode = el.dataset.mode;
        S.accMode = mode;
        const accs = (S.state.accounts || []);
        const want = accs.find(a => (mode === 'ms') === isMsAcc(a));
        if (want) {
          await POST('account/switch', { id: want.id });
          await loadState();
        }
        renderView();
        refreshSkin3d();
        break;
      }
      case 'msLogin': await openMsLogin(); break;
      case 'msGuide': openMsGuide(); break;
      case 'packExportOpen': openPackExport(); break;
      case 'packExportStart': await startPackExport(); break;
      case 'openPackDir': {
        const p = (S.packExport && S.packExport.result && S.packExport.result.path) || '';
        if (!p) break;
        try {
          const j = await POST('open_folder', { path: p });
          toast(j.ok ? '已打开所在文件夹' : '打开失败', j.ok ? 'ok' : 'err');
        } catch (e) { toast(e.message, 'err'); }
        break;
      }
      case 'packCompareOpen': openPackCompare(); break;
      case 'pickComparePack': {
        S.packCompare.a = ($('#pcA') && $('#pcA').value) || S.packCompare.a;
        S.packCompare.b = ($('#pcB') && $('#pcB').value) || S.packCompare.b;
        try {
          const j = await POST('pick', { kind: 'file', title: '选择整合包（.mrpack / .zip）' });
          const p = ((j.data && j.data.path) || '').trim().replace(/^"|"$/g, '');
          if (p) S.packCompare.pack = p;
        } catch (e) { toast(e.message, 'err'); }
        if (document.querySelector('[data-pack-compare]')) renderPackCompare();
        break;
      }
      case 'packCompareStart': await startPackCompare(); break;
      case 'packSync': await syncPackPicks(); break;
      case 'acctRename': {
        const accs = (S.state.accounts || []);
        const a = accs.find(x => x.id === id) || S.state.currentAccount;
        if (!a) { toast('还没有账号', 'err'); break; }
        const v = prompt('新的显示名（只改启动器里显示的名字，不影响游戏内 ID）', accShowName(a));
        if (v === null) break;
        const name = v.trim();
        if (!name) { toast('名字不能为空', 'err'); break; }
        await POST('account/rename', { id: a.id, name });
        await loadState();
        renderView();
        toast('已改名为「' + name + '」', 'ok');
        break;
      }
      case 'acctRefresh': {
        const aid = id || ((S.state.currentAccount || {}).id || '');
        const a = ((S.state.accounts) || []).find(x => x.id === aid);
        if (!a || !isMsAcc(a)) { toast('只有正版账号需要刷新登录', 'err'); break; }
        toast('正在刷新登录状态…');
        try {
          await POST('account/refresh', { id: aid });
          await loadState();
          renderView();
          toast('登录状态已刷新 ✓', 'ok');
        } catch (e) { toast(e.message, 'err'); }
        break;
      }
      case 'openUrl': {
        await POST('open_url', { url: el.dataset.url });
        break;
      }
      case 'acctSkin': {
        // 点头像直接弹系统选择框：选一张 Minecraft 皮肤 PNG（64×64），存到数据目录并作为头像
        const aid = el.dataset.id || ((S.state.currentAccount || {}).id || '');
        if (!aid) { toast('还没有账号，先添加一个', 'err'); break; }
        toast('请选择一张皮肤图片（PNG）…');
        try {
          const j = await POST('account/skin', { accountId: aid });
          if (j.data && j.data.cancelled) { toast('已取消'); break; }
          await loadState();
          renderView();
          toast('皮肤已导入 ✓', 'ok');
          refreshSkin3d();
        } catch (e) { toast(e.message, 'err'); }
        break;
      }
      case 'acctSkinClear': {
        const aid = el.dataset.id || ((S.state.currentAccount || {}).id || '');
        try {
          await POST('account/skin', { accountId: aid, clear: true });
          await loadState();
          renderView();
          toast('已恢复默认头像');
          refreshSkin3d();
        } catch (e) { toast(e.message, 'err'); }
        break;
      }
      case 'pickerBack': {
        go('home');
        break;
      }
      case 'instBack': {
        go(S.instFrom || 'home');
        break;
      }
      case 'curKind': {
        // 圆片上叫 world，内容分类里叫 save
        const k = el.dataset.kind === 'world' ? 'save' : el.dataset.kind;
        const target = el.dataset.id || (S.cur && S.cur.id);
        if (!target) break;
        if (S.view === 'inst' && target === S.instId && document.getElementById('instInstalledRoot')) {
          if (!S.installed || S.installed.instId !== target) {
            S.installed = { instId: target, kind: k, items: null, view: 'list',
                            updates: null, picked: {}, checking: false, modal: false };
          } else {
            S.installed.kind = k;
            S.installed.view = 'list'; S.installed.updates = null; S.installed.checking = false;
          }
          await refreshInstalled();
        } else {
          closeModal();
          await openInstalled(target, k, true);
        }
        break;
      }
      case 'openImport': openImport(); break;
      case 'dropInstallOk': el.disabled = true; await doDropInstall(); break;
      case 'impTab': S.imp.tab = el.dataset.tab; S.imp.scan = null; S.imp.peek = null; renderImport(); break;
      case 'impClearFile': S.imp.file = null; S.imp.peek = null; renderImport(); break;
      case 'impPeek': {
        const p = ($('#impPath') && $('#impPath').value || '').trim();
        if (!p) return toast('先填文件路径，或点「浏览…」选一个', 'err');
        await doPeek(p);
        break;
      }
      case 'impAbort': {
        abortUpload();
        S.imp.file = null;
        S.imp.path = '';
        renderImport();
        toast('已取消上传');
        break;
      }
      case 'impReset': {
        S.imp.peek = null; S.imp.path = ''; S.imp.file = null; S.imp.up = null;
        S.imp.scan = null; S.imp.name = '';
        renderImport();
        break;
      }
      case 'impPickFile': {
        const j = await POST('pick', { kind: 'file' });
        if (j.data && j.data.path) await doPeek(j.data.path);
        else toast('已取消');
        break;
      }
      case 'impPickFolder': {
        const j = await POST('pick', { kind: 'folder' });
        if (j.data && j.data.path) {
          S.imp.path = j.data.path;
          const r = await GET('scan_folder', { path: j.data.path });
          S.imp.scan = r.data; S.imp.name = S.imp.name || r.data.name;
          S.imp.mc = r.data.mcVersion; S.imp.loader = r.data.loader || 'vanilla';
          S.imp.loaderVersion = r.data.loaderVersion;
          renderImport();
        } else toast('已取消');
        break;
      }
      case 'impScan': {
        const path = ($('#impPath') && $('#impPath').value || '').trim().replace(/^"|"$/g, '');
        if (!path) return toast('请先选择或粘贴目录路径', 'err');
        S.imp.path = path;
        el.disabled = true;
        try {
          const j = await GET('scan_folder', { path });
          S.imp.scan = j.data;
          S.imp.name = S.imp.name || j.data.name;
          S.imp.mc = j.data.mcVersion;
          S.imp.loader = j.data.loader || 'vanilla';
          S.imp.loaderVersion = j.data.loaderVersion;
          renderImport();
        } catch (e) { toast(e.message, 'err'); el.disabled = false; }
        break;
      }
      case 'impDoFile': {
        const im = S.imp;
        const name = ($('#impName') && $('#impName').value || '').trim() || im.name;
        const path = im.path;
        if (!path) return toast('请先选择整合包文件', 'err');
        if (im.peek && im.peek.type === 'unknown') {
          return toast('这个文件认不出是什么，换个文件试试', 'err');
        }
        closeModal();
        const j = await POST('import_pack_path', { path, name });
        if (!j.ok) return toast(j.error || '导入启动失败', 'err');
        trackTask(j.data);
        break;
      }
      case 'impDoFolder': {
        const im = S.imp;
        if (!im.scan) return toast('请先扫描目录', 'err');
        const name = ($('#impName') && $('#impName').value || '').trim() || im.name;
        let mc = im.mc, loader = im.loader, lv = im.loaderVersion;
        if ($('#impMc') && $('#impMc').value) {
          mc = $('#impMc').value;
          loader = $('#impLoader') ? $('#impLoader').value : 'vanilla';
          lv = $('#impLv') ? ($('#impLv').value.trim() || null) : null;
        }
        closeModal();
        const j = await POST('import_folder', {
          path: im.scan.path, name, mcVersion: mc, loader, loaderVersion: lv,
        });
        trackTask(j.data);
        break;
      }
      case 'favToggle': {
        const it = S.results.items[Number(el.dataset.idx)];
        if (it) await toggleFav(it);
        break;
      }
      case 'favRemove': {
        const it = (S.state.favorites || [])[Number(el.dataset.idx)];
        if (!it) break;
        await POST('favorite/remove', { key: it.key });
        await loadState(); renderView(); toast('已取消收藏');
        break;
      }
      case 'favDetail': {
        const it = (S.state.favorites || [])[Number(el.dataset.idx)];
        if (it) openDetailItem(it, it.projectType || 'mod');
        break;
      }
      case 'favToggleDetail': {
        if (S.detail) await toggleFav(S.detail.item, true);
        break;
      }
      case 'crash': {
        // 日志页按钮没带 data-id：必须读下拉框，否则会分析到第一个实例
        const pick = ($('#logInst') && $('#logInst').value) || '';
        const pth = ($('#logFile') && $('#logFile').value) || '';
        await openCrash(id || pick, null, pth); break;
      }
      case 'crashAct': await crashAction(el.dataset.kind, el.dataset.id, el.dataset.q || ''); break;
      case 'dismissTask': {
        forgetTask(el.dataset.tid);
        break;
      }
      case 'cancelTask': {
        const tid = el.dataset.tid;
        el.disabled = true;
        el.textContent = '取消中…';
        try {
          const j = await POST('task/' + tid + '/cancel', {});
          if (j.ok) toast('已发送取消请求，正在停止…');
          else toast('这个任务已经结束了', 'err');
        } catch (err) { toast(err.message, 'err'); el.disabled = false; el.textContent = '取消'; }
        break;
      }
      case 'trBody': {
        const box = document.getElementById('detailBody');
        if (!box) break;
        const raw = (S.detail && S.detail.rawBody) || box.innerText || '';
        if (!looksEnglish(raw)) { toast('这段内容已经是中文了'); break; }
        el.disabled = true; el.textContent = '🌐 翻译中，请稍候…';
        const zh = await trOne(raw.slice(0, 2500));
        if (zh && zh !== raw) {
          box.innerHTML = zh.split(/\n{1,}/).filter(x => x.trim()).map(x => `<p>${esc(x.trim())}</p>`).join('');
          el.textContent = '🌐 已翻译为中文（机器翻译）';
        } else {
          el.textContent = '🌐 翻译服务暂不可用，请稍后重试';
          el.disabled = false;
        }
        break;
      }
      case 'installed': closeModal(); await openInstalled(id, 'mod', true); break;
      case 'instUpdates': {
        S.installed.view = 'updates';
        await refreshInstalled();
        if (!S.installed.updates && !S.installed.checking) await doCheckUpdates();
        break;
      }
      case 'doCheckUpdates': await doCheckUpdates(); break;
      case 'pickUpdate': {
        const x = (S.installed.updates || [])[Number(el.dataset.idx)];
        if (x) S.installed.picked[x.file] = el.checked;
        refreshInstalled();
        break;
      }
      case 'applyUpdates': {
        const st = S.installed;
        const picks = (st.updates || []).filter(x => x.status === 'update' && st.picked[x.file]);
        if (!picks.length) return toast('没有选中任何可更新的内容', 'err');
        closeModal();
        const j = await POST('update_mods', {
          instanceId: st.instId,
          picks: picks.map(x => ({ path: x.path, url: x.url, newFile: x.newFile, name: x.name })),
        });
        if (!j.ok) return toast(j.error || '启动更新失败', 'err');
        trackTask(j.data);
        toast('正在更新 ' + picks.length + ' 个内容');
        break;
      }
      case 'instKind':
        S.installed.kind = el.dataset.kind;
        S.installed.view = 'list'; S.installed.updates = null; S.installed.checking = false;
        await refreshInstalled();
        break;
      case 'revealMod': {
        const it0 = S.installed.items[Number(el.dataset.idx)];
        if (!it0 || !it0.path) break;
        const r0 = await POST('reveal_file', { path: it0.path, instanceId: S.installed.instId });
        if (!r0.ok) toast(r0.error || '打开目录失败', 'err');
        break;
      }
      case 'bulkToggleMod': {
        const act = el.dataset.action;
        const st0 = S.installed;
        const paths = (st0.items || []).filter(x => act === 'disable' ? x.enabled : !x.enabled).map(x => x.path);
        if (!paths.length) { toast(act === 'disable' ? '没有可禁用的内容' : '没有可启用的内容'); break; }
        el.disabled = true;
        const rb = await POST('mod/bulk_toggle', { action: act, paths, instanceId: st0.instId });
        el.disabled = false;
        if (!rb.ok) return toast(rb.error || '批量操作失败', 'err');
        toast((act === 'disable' ? '已禁用 ' : '已启用 ') + (rb.data?.done || 0) + ' 个', 'ok');
        await refreshInstalled();
        break;
      }
      case 'toggleMod': {
        const it = S.installed.items[Number(el.dataset.idx)];
        await POST('mod/toggle', { path: it.path, instanceId: S.installed.instId });
        await refreshInstalled();
        break;
      }
      case 'deleteMod': {
        const it = S.installed.items[Number(el.dataset.idx)];
        if (!confirm('删除 ' + it.name + ' ？')) return;
        await POST('mod/delete', { path: it.path });
        await refreshInstalled();
        toast('已删除', 'ok');
        break;
      }
      case 'deleteSave': {
        const it = S.installed.items[Number(el.dataset.idx)];
        if (!it) return;
        if (!confirm('删除存档「' + it.name + '」？\n\n' + it.path +
                     '\n\n整个存档文件夹（区块、玩家数据、成就）都会删掉，不能恢复。')) return;
        const r = await POST('save/delete', { path: it.path });
        if (!r.ok) return toast(r.error || '删除失败', 'err');
        await refreshInstalled();
        toast('存档已删除', 'ok');
        break;
      }
      case 'openFolder': {
        const r = await POST('open_folder', { instanceId: id });
        if (!r.ok) toast('打开失败', 'err');
        break;
      }
      case 'openGameRoot': await POST('open_folder', { path: S.state.app.gameRoot }); break;
      case 'openPath': {
        const r = await POST('open_folder', { path: el.dataset.path });
        if (!r.ok) toast(el.dataset.path ? '打开失败：文件可能已被清理或路径不允许' : '没有可打开的文件', 'err');
        break;
      }
      case 'openJavaDir': {
        const p = el.dataset.path.replace(/[\\/]bin[\\/]javaw?\.exe$/i, '');
        await POST('open_folder', { path: p });
        break;
      }
      case 'saveInst': {
        const auto = $('#iAuto').checked;
        await POST('instance/update', {
          id, patch: {
            name: $('#iName').value.trim() || '实例',
            memoryMB: auto ? null : Number($('#iMem').value),
            autoMemory: auto,
            javaPath: $('#iJava').value.trim() || null,
            extraJvmArgs: $('#iJvm').value.trim(),
          },
        });
        await loadState();
        if (S.view === 'inst' || S.view === 'settings') renderView(); else closeModal();
        toast('已保存', 'ok');
        break;
      }
      case 'deleteInst': {
        await openDeleteConfirm(id);
        break;
      }
      case 'delInstCancel': {
        const root = $('#modalRoot');
        if (S._delPrev) {
          root.innerHTML = S._delPrev;
          root.classList.add('open');
          S._delPrev = null; S._delPv = null;
        } else {
          closeModal();
        }
        break;
      }
      case 'delInstConfirm': {
        const instId = el.dataset.id;
        const withFiles = el.dataset.mode === 'files';
        const pv = S._delPv || {};
        el.disabled = true;
        try {
          const payload = { id: instId };
          if (withFiles) {
            payload.deleteGameDir = true;
            if (pv.mode === 'instance') payload.deleteFiles = true;
          } else {
            payload.deleteFiles = false;
          }
          await POST('instance/delete', payload);
          S._delPrev = null; S._delPv = null;
          closeModal(); await loadState();
          if (S.view === 'inst') go('picker');
          toast(withFiles ? '实例和游戏目录已删除' : '实例已删除（文件都保留）', 'ok');
        } catch (e) {
          el.disabled = false;
          toast(e.message, 'err');
        }
        break;
      }
      case 'repair': {
        const j = await POST('repair', { instanceId: id });
        trackTask(j.data); break;
      }
      case 'pickJavaFor': {
        const j = await GET('java');
        const js = j.data || [];
        const inst = (S.state.instances || []).find(i => i.id === id);
        const need = Number((inst.mcVersion || '').split('.')[1] || 8) >= 20 ? 21 : 17;
        const best = js.find(x => x.major === need) || js[0];
        if (best) { $('#iJava').value = best.path; toast(`已填入 Java ${best.major}`, 'ok'); }
        else toast('本机没有可用 Java，请到 Java 页面下载', 'err');
        break;
      }
      case 'setKind':
        S.kind = el.dataset.kind; S.results = null; S.search.page = 0;
        S.search.cats = []; S.catOpen = false;
        renderView();
        if (S.kind === 'favorites') break;
        doSearch(true);
        if (!S.versions) ensureVersions().then(() => { if (S.view === 'resources') renderView(); });
        break;
      case 'search': doSearch(true); break;
      case 'page': S.search.page = Number(el.dataset.page); doSearch(false); break;
      case 'detail': openDetail(Number(el.dataset.idx)); break;
      case 'depPick': {
        const x = S.deps && S.deps.flat[Number(el.dataset.gi)];
        if (x) { x.picked = !!el.checked; updateDepCount(); }
        break;
      }
      case 'depView': {
        const dv = S.detail; const vv = dv && dv.versions[Number(el.dataset.idx)];
        if (!vv || !vv.file || !vv.file.url) return toast('该文件没有可用下载地址', 'err');
        const vi = S.cur || (S.state.instances || [])[0];
        await tryDownloadWithDeps({ item: dv.item, version: vv, kind: dv.kind || S.kind,
                                    inst: vi || null, dir: '' });
        break;
      }
      case 'depCancel': closeDepModal(); break;
      case 'depOne': {
        const d1 = S.deps; const x = d1 && d1.flat[Number(el.dataset.gi)];
        if (!x || !x.downloadable) return toast('这个前置没有可用下载地址', 'err');
        el.disabled = true;
        await startDepDownloads(d1, [depOneItem(x)]);
        break;
      }
      case 'depSelf': {
        const d2 = S.deps;
        if (!d2) break;
        await startDepDownloads(d2, [depSelfItem(d2)]);
        toast('只下载了本体；以后可回到详情页点「需 N 个前置」单独补下');
        break;
      }
      case 'depDownloadAll': {
        const d3 = S.deps;
        if (!d3) break;
        await startDepDownloads(d3, [depSelfItem(d3), ...depPicked().map(depOneItem)]);
        break;
      }
      case 'downloadFile': {
        const d = S.detail; const v = d.versions[Number(el.dataset.idx)];
        if (!v || !v.file || !v.file.url) return toast('该文件没有可用下载地址', 'err');
        const inst = S.cur || (S.state.instances || [])[0];
        const kind = d.kind || S.kind;
        const ctx = { item: d.item, version: v, kind, inst: inst || null, dir: '' };
        if (!inst) {
          // 没有实例：先问存到哪个文件夹，再走前置检查
          openSavePicker({
            kind, title: '下载到哪个文件夹', mode: 'custom',
            onOk: async (r) => {
              if (!r.dir) return toast('请选择或填写一个文件夹', 'err');
              ctx.dir = r.dir;
              await tryDownloadWithDeps(ctx);
            },
          });
          break;
        }
        el.disabled = true;
        await tryDownloadWithDeps(ctx);
        break;
      }
      case 'downloadFileTo': {
        const d = S.detail; const v = d.versions[Number(el.dataset.idx)];
        if (!v || !v.file || !v.file.url) return toast('该文件没有可用下载地址', 'err');
        openSavePicker({
          kind: d.kind || S.kind, title: '下载到哪个文件夹', mode: 'custom',
          onOk: async (r) => {
            const targetInst = r.instanceId
              ? (S.state.instances || []).find(i => i.id === r.instanceId) : null;
            if (!r.dir && !targetInst) return toast('请选择保存位置', 'err');
            await tryDownloadWithDeps({
              item: d.item, version: v, kind: d.kind || S.kind,
              inst: targetInst || null, dir: r.dir || ''
            });
          },
        });
        break;
      }
      case 'installPack': {
        const d = S.detail; const v = d.versions[Number(el.dataset.idx)];
        if (!v) return;
        el.disabled = true;
        toast('开始安装整合包，会自动创建新实例');
        const payload = d.item.source === 'curseforge'
          ? { source: 'curseforge', projectId: d.item.id, fileId: v.id, name: d.item.name }
          : { source: 'modrinth', projectId: d.item.id, versionId: v.id, name: d.item.name };
        const j = await POST('install_pack', payload);
        trackTask(j.data);
        closeModal();
        break;
      }
      case 'installPackTo': {
        const d = S.detail; const v = d.versions[Number(el.dataset.idx)];
        if (!v) return;
        openPackInstall(d.item.source === 'curseforge'
          ? { source: 'curseforge', projectId: d.item.id, fileId: v.id, name: d.item.name }
          : { source: 'modrinth', projectId: d.item.id, versionId: v.id, name: d.item.name });
        break;
      }
      case 'pkPickDir': {
        const j = await POST('pick', { kind: 'folder', title: '整合包装到哪个文件夹', initial: S.state.app.instanceRoot });
        if (j.data && j.data.path) {
          S.packPick.dir = j.data.path;
          const inp = $('#pkDir');
          if (inp) inp.value = j.data.path;
        }
        break;
      }
      case 'pkOk': {
        const dir = ($('#pkDir') && $('#pkDir').value || '').trim().replace(/^"|"$/g, '');
        const payload = Object.assign({}, S.packPick.payload);
        if (dir) payload.gameDir = dir;
        closeModal();
        const j = await POST('install_pack', payload);
        trackTask(j.data);
        toast(dir ? ('开始安装到 ' + dir) : '开始安装整合包');
        break;
      }
      case 'spPickDir': {
        const j = await POST('pick', { kind: 'folder', title: '选择保存到的文件夹' });
        if (j.data && j.data.path) {
          S.dl.dir = j.data.path;
          S.dl.mode = 'custom';
          renderSavePicker();
        }
        break;
      }
      case 'spOk': {
        const d = S.dl;
        if (d.mode === 'custom') {
          const p = ($('#spDir') && $('#spDir').value || '').trim().replace(/^"|"$/g, '');
          if (!p) return toast('请选择或填写一个文件夹', 'err');
          d.dir = p;
        }
        const cb = d.cb;
        const res = { mode: d.mode, instanceId: d.mode === 'instance' ? d.instanceId : null,
                      dir: d.mode === 'custom' ? d.dir : '' };
        closeModal();
        if (cb) await cb(res);
        break;
      }
      case 'switchInstance': {
        await POST('set_current', { instanceId: id });
        closeModal();
        await loadCurrent();
        await loadState();
        if (S.view === 'picker') go('home');
        toast('已切换到 ' + ((S.state.instances || []).find(x => x.id === id) || {}).name, 'ok');
        break;
      }
      case 'openScan':
        openScanModal();
        break;
      case 'scanAgain':
        startScan();
        break;
      case 'scanImportAll': {
        const items = (S.scan && S.scan.items) || [];
        const picks = [];
        items.forEach(it => {
          const vs = it.versions || [];
          // 只批量导入「有明确版本」的项；纯实例目录（识别不出版本）得单独处理
          if (vs.length) {
            vs.forEach(v => { if (!v.imported) picks.push({ path: it.path, versionId: v.id, name: v.id }); });
          }
        });
        if (!picks.length) return toast('没有需要导入的版本', 'err');
        if (!confirm('确定导入全部 ' + picks.length + ' 个版本？\n\n会逐个创建实例，可能花几分钟；' +
                     '已经在列表里的会自动跳过。')) return;
        closeModal();
        try {
          const j = await POST('import_versions', { items: picks });
          trackTask(j.data);
          toast('开始批量导入 ' + picks.length + ' 个版本');
        } catch (e) {
          toast(e.message, 'err');
        }
        break;
      }
      case 'scanImportVer': {
        const it = (S.scan && S.scan.items || [])[Number(el.dataset.idx)];
        const vid = el.dataset.vid || '';
        if (!it) return;
        el.disabled = true;
        el.textContent = '导入中…';
        try {
          const payload = { path: it.path };
          if (vid) { payload.versionId = vid; payload.name = vid; }
          else {
            payload.name = it.name;
            if (it.mcVersion) payload.mcVersion = it.mcVersion;
            if (it.loader) payload.loader = it.loader;
            if (it.loaderVersion) payload.loaderVersion = it.loaderVersion;
          }
          const j = await POST('import_folder', payload);
          trackTask(j.data);
          const v = (it.versions || []).find(x => x.id === vid);
          if (v) v.imported = true; else it.imported = true;
          updateScanBody();
          toast('开始导入：' + (vid || it.name));
        } catch (e) {
          el.disabled = false;
          el.textContent = '导入';
          toast(e.message, 'err');
        }
        break;
      }
      case 'openDataDir':
        openDataDirModal();
        break;
      case 'ddPickDir': {
        const j = await POST('pick', { kind: 'folder', title: '选择新的数据目录（安装位置）',
                                       initial: (S.state.app || {}).defaultDataDir });
        if (j.data && j.data.path) {
          S.dd.dir = j.data.path;
          const inp = $('#ddDir');
          if (inp) inp.value = j.data.path;
        }
        break;
      }
      case 'ddOk': {
        const p = ($('#ddDir') && $('#ddDir').value || '').trim().replace(/^"|"$/g, '');
        if (!p) return toast('请先选择一个目录', 'err');
        const migrate = $('#ddMigrate') ? $('#ddMigrate').checked : false;
        el.disabled = true;
        el.textContent = '处理中…';
        try {
          const r = await POST('data_dir', { path: p, migrate });
          closeModal();
          await loadState();
          renderView();
          const logs = r.logs || [];
          toast(migrate ? '数据目录已搬家并切换' : '数据目录已切换', 'ok');
          if (logs.length) console.log('[data_dir]', logs.join(' / '));
          const f = (r.data && r.data.failed) || [];
          if (f.length) toast('有 ' + f.length + ' 项没搬成功，可能正被占用，可稍后手动搬', 'err');
        } catch (e) {
          el.disabled = false;
          el.textContent = '应用并切换';
          toast(e.message, 'err');
        }
        break;
      }
      case 'javaDownload': {
        const j = await POST('java_download', { major: Number(el.dataset.major) });
        trackTask(j.data); break;
      }
      case 'javaScan': {
        const j = await POST('java_scan', {});
        S.state.java = j.data; renderView(); toast('扫描完成', 'ok'); break;
      }
      case 'javaAdd': {
        const p = await POST('pick', { kind: 'java' });
        if (!p.data || !p.data.path) break;
        const j = await POST('java_add', { path: p.data.path });
        S.state.java = j.data || [];
        renderView(); toast('已添加 Java：' + p.data.path, 'ok');
        break;
      }
      case 'javaRemove': {
        const j = await POST('java_remove', { path: el.dataset.path || '' });
        S.state.java = j.data || [];
        renderView(); toast('已移除手动添加的 Java');
        break;
      }
      case 'offlineLogin': {
        const name = ($('#offlineName') && $('#offlineName').value || '').trim();
        if (!name) return toast('请输入玩家名', 'err');
        await POST('account/offline', { name });
        await loadState(); renderView(); toast('离线账号已添加', 'ok');
        break;
      }
      case 'switchAccount':
        await POST('account/switch', { id }); await loadState(); renderView(); refreshSkin3d(); break;
      case 'removeAccount':
        if (!confirm('移除这个账号？')) return;
        await POST('account/remove', { id }); await loadState(); renderView(); refreshSkin3d(); break;
      case 'msStart': {
        el.disabled = true;
        const j = await POST('account/ms/start', {});
        S.ms = j.data; S.ms.status = 'pending';
        renderView();
        pollMs(j.data.device_code);
        break;
      }
      case 'copyCode':
        navigator.clipboard.writeText(el.dataset.code).then(() => toast('已复制', 'ok'));
        break;
      case 'copyPlayInfo': {
        const c = S.cur;
        if (!c) return toast('先选一个实例', 'err');
        const loader = LOADER_LABEL[c.loader] || c.loader || '原版';
        const txt = `Voxel Launcher 联机信息\n实例：${c.name}\nMinecraft：${c.mcVersion || ''}\n加载器：${loader}${c.loaderVersion ? ' ' + c.loaderVersion : ''}`;
        navigator.clipboard.writeText(txt).then(() => toast('版本信息已复制，发给朋友吧', 'ok'))
          .catch(() => toast('复制失败', 'err'));
        break;
      }
      case 'searchLanMod': {
        // 离线联机要关正版认证：直接把下载页搜好，省得新人自己找关键词
        S.kind = 'mod';
        S.search.q = 'LAN Server Properties';
        S.search.page = 0;
        go('resources');
        break;
      }
      case 'copyLanIp': {
        try {
          const j = await GET('lan_ip');
          const ip = ((j.data && j.data.ip) || '').trim();
          if (!ip) return toast('没检测到局域网 IP', 'err');
          await navigator.clipboard.writeText(ip);
          toast('已复制 ' + ip + '，让朋友填 IP:端口', 'ok');
        } catch (e) { toast(e.message, 'err'); }
        break;
      }
      case 'saveClientId': {
        await POST('settings', { msClientId: $('#clientIdInput').value.trim() });
        await loadState(); toast('已保存', 'ok'); break;
      }
      case 'saveSettings': {
        const patch = {
          downloadSource: $('#setSource').value,
          concurrentDownloads: Math.min(128, Math.max(4, Number($('#setConcurrent').value) || 24)),
          autoMemory: $('#setAutoMem').checked,
          defaultMemoryMB: Number($('#setDefMem').value) || null,
          jvmArgs: $('#setJvm').value,
          accentColor: $('#setAccentColor') ? $('#setAccentColor').value : '#0068d6',
          showSnapshot: $('#setSnap').checked,
          bgStyle: $('#setBgStyle') ? $('#setBgStyle').value : 'minimal',
          translateEnabled: $('#setTr') ? $('#setTr').checked : true,
          show3dChar: $('#set3dChar') ? $('#set3dChar').checked : false,
          autoGameLang: $('#setAutoLang') ? $('#setAutoLang').checked : true,
        };
        await POST('settings', patch);
        applyAccent(patch.accentColor);
        applyBg(patch.bgStyle);
        updateSkin3d(patch.show3dChar);
        S.versions = null;
        await loadState(); toast('设置已保存', 'ok');
        break;
      }
      case 'pickBg': await pickBgImage(); break;
      case 'clearBg': {
        await POST('settings', { bgImage: '', bgStyle: 'minimal' });
        if (S.state.settings) { S.state.settings.bgImage = ''; S.state.settings.bgStyle = 'minimal'; }
        applyBg('minimal', '');
        renderView(); toast('已恢复简约渐变', 'ok'); break;
      }
      case 'toggleSnapshot': {
        await POST('settings', { showSnapshot: !S.state.settings.showSnapshot });
        S.versions = null; await loadState(); await ensureVersions(); renderView();
        break;
      }
      case 'acctChip': go('account'); break;
      case 'closeMsLogin': S.msModal = false; S.ms = null; closeModal(); break;
      case 'reloadVersions': S.versions = null; ensureVersions().then(renderView); break;
    }
  } catch (err) {
    toast(err.message || String(err), 'err');
  }
});

window.addEventListener('dragenter', (e) => {
  if (!hasFile(e)) return;
  e.preventDefault();
  _dragDepth++;
  showDropMask(true);
});
window.addEventListener('dragover', (e) => { if (hasFile(e)) e.preventDefault(); });
window.addEventListener('dragleave', (e) => {
  if (!hasFile(e)) return;
  _dragDepth = Math.max(0, _dragDepth - 1);
  if (_dragDepth === 0) showDropMask(false);
});
window.addEventListener('drop', async (e) => {
  if (!hasFile(e)) return;
  e.preventDefault();
  _dragDepth = 0;
  showDropMask(false);
  const files = e.dataTransfer.files;
  if (files && files.length) await importDroppedFiles(files);
});

/* 快捷键：Esc 关弹窗，Ctrl+K / Ctrl+F 聚焦搜索 */
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    if ($('#modalRoot').classList.contains('open')) { closeModal(); return; }
    const mask = document.getElementById('dropMask');
    if (mask) { mask.remove(); return; }
  }
  if ((e.ctrlKey || e.metaKey) && (e.key === 'k' || e.key === 'f')) {
    const q = document.getElementById('rq');
    if (q) { e.preventDefault(); q.focus(); q.select(); return; }
    if (S.view !== 'resources') {
      e.preventDefault();
      go('resources');
      setTimeout(() => { const q2 = document.getElementById('rq'); if (q2) q2.focus(); }, 80);
    }
  }
});

/* 点右上角 × 直接退出：不弹确认框，游戏（独立进程）不受影响 */
window.addEventListener('beforeunload', (e) => {
  // 已经由 exitBtn 主动退出时（S.tasks 已清空），直接放行
});

document.addEventListener('input', (e) => {
  if (e.target.id === 'vq') { S.vq = e.target.value; renderView(); setTimeout(() => { const q = $('#vq'); if (q) { q.focus(); q.setSelectionRange(q.value.length, q.value.length); } }, 0); }
});

/* ---------------- 分享 / 联机：导出 .mrpack + 差异对比 ---------------- */
function openPackExport() {
  const insts = S.state.instances || [];
  const cur = S.cur || insts[0];
  S.packExport = { status: 'form', id: cur && cur.id };
  renderPackExport();
}

function renderPackExport() {
  const st = S.packExport;
  if (!st) return;
  const head = `<div class="modal-head"><h3>导出联机整合包</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>`;
  if (st.status === 'form') {
    const insts = S.state.instances || [];
    const opts = insts.map(i => `<option value="${i.id}" ${st.id === i.id ? 'selected' : ''}>${esc(i.name)}</option>`).join('');
    const cur = insts.find(i => i.id === st.id);
    openModal(`<div class="modal narrow" data-pack-export="1">${head}
      <div class="modal-body">
        <p class="muted" style="font-size:12px;margin:0 0 12px;line-height:1.8">
          把当前实例的版本、加载器和已启用模组锁成标准 <code>.mrpack</code>。朋友用启动器导入后，版本天然一致。
        </p>
        <div class="field"><label>从哪个实例导出</label><select class="input" id="peInst">${opts}</select></div>
        <div class="field mt12"><label>整合包名字 <span class="muted" style="font-weight:400">（可留空）</span></label>
          <input class="input" id="peName" style="padding-left:12px" placeholder="${esc((cur && cur.name || '我的整合包') + ' · 联机包')}"></div>
        <div class="ms-own-tip mt12">
          只导出已启用的模组；<code>config / scripts / kubejs / defaultconfigs</code> 会一起带上。
          存档、<code>options.txt</code>、服务器列表等私人数据**不会**导出。
          平台查不到直链的模组会原样随包附带，包会稍大。
        </div>
      </div>
      <div class="modal-foot">
        <button class="btn" data-act="closeModal">取消</button>
        <button class="btn primary" data-act="packExportStart">开始导出</button>
      </div>
    </div>`);
    return;
  }
  if (st.status === 'running') {
    const t = st.task || {};
    openModal(`<div class="modal narrow" data-pack-export="1">${head}
      <div class="modal-body"><div class="empty">
        <div class="spinner"></div>
        <p style="font-size:13px;margin:12px 0 8px">${esc(t.message || '正在准备…')}</p>
        <div class="progress"><i style="width:${Math.round(t.percent || 0)}%"></i></div>
        <p class="muted" style="font-size:11.5px;margin-top:10px">模组较多时要联网反查精确版本，请稍等。</p>
      </div></div>
      <div class="modal-foot"><button class="btn" data-act="closeModal">后台运行</button></div>
    </div>`);
    return;
  }
  if (st.status === 'error') {
    openModal(`<div class="modal narrow" data-pack-export="1">${head}
      <div class="modal-body"><div style="color:var(--danger);font-size:13px;line-height:1.8">${esc(st.error || '导出失败')}</div></div>
      <div class="modal-foot"><button class="btn" data-act="closeModal">关闭</button>
        <button class="btn primary" data-act="packExportOpen">重试</button></div>
    </div>`);
    return;
  }
  const r = st.result || {};
  openModal(`<div class="modal narrow" data-pack-export="1">${head}
    <div class="modal-body">
      <div class="pack-done">
        <b>导出完成</b>
        <p class="mono">${esc(r.path || '')}</p>
        <p class="muted" style="font-size:12px;line-height:1.8">
          ${r.files || 0} 个模组已锁定精确版本 · ${r.overrides || 0} 个配置/兜底文件 · ${r.skipped || 0} 个无直链模组随包附带
        </p>
        ${(r.warnings || []).length ? `<details class="mt8"><summary class="muted" style="font-size:11.5px;cursor:pointer">查看 ${r.warnings.length} 条提示</summary>
          <ul class="muted" style="font-size:11.5px;line-height:1.8">${r.warnings.map(w => `<li>${esc(w)}</li>`).join('')}</ul></details>` : ''}
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">关闭</button>
      <button class="btn primary" data-act="openPackDir">打开所在文件夹</button>
    </div>
  </div>`);
}

async function startPackExport() {
  const id = ($('#peInst') && $('#peInst').value) || (S.cur && S.cur.id);
  if (!id) return toast('先建一个实例', 'err');
  const name = ($('#peName') && $('#peName').value || '').trim();
  try {
    const j = await POST('pack/export', { instanceId: id, name });
    S.packExport = { status: 'running', taskId: j.data.id, task: j.data };
    renderPackExport();
    const poll = async () => {
      if (!S.packExport || S.packExport.status !== 'running') return;
      try {
        const r = await GET('task/' + S.packExport.taskId);
        const t = r.data;
        if (t.status === 'running') {
          S.packExport.task = t;
          if (document.querySelector('[data-pack-export]')) renderPackExport();
          setTimeout(poll, 800);
          return;
        }
        if (t.status === 'error') {
          S.packExport = { status: 'error', error: t.error || '导出失败' };
        } else {
          S.packExport = { status: 'done', result: t.result || {} };
          toast('整合包已导出', 'ok');
        }
        if (document.querySelector('[data-pack-export]')) renderPackExport();
      } catch (e) {
        S.packExport = { status: 'error', error: e.message };
        if (document.querySelector('[data-pack-export]')) renderPackExport();
      }
    };
    setTimeout(poll, 500);
  } catch (e) {
    S.packExport = { status: 'error', error: e.message };
    renderPackExport();
  }
}

function openPackCompare() {
  const insts = S.state.instances || [];
  const a = (S.cur && S.cur.id) || (insts[0] && insts[0].id);
  const b = (insts.find(i => i.id !== a) || insts[0] || {}).id;
  S.packCompare = { status: 'form', a, b };
  renderPackCompare();
}

function renderPackCompare() {
  const st = S.packCompare;
  if (!st) return;
  const head = `<div class="modal-head"><h3>对比实例 / 整合包</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>`;
  const insts = S.state.instances || [];
  const opts = sel => insts.map(i => `<option value="${i.id}" ${sel === i.id ? 'selected' : ''}>${esc(i.name)}</option>`).join('');
  if (st.status === 'form' || st.status === 'loading') {
    openModal(`<div class="modal wide" data-pack-compare="1">${head}
      <div class="modal-body">
        <p class="muted" style="font-size:12px;margin:0 0 12px;line-height:1.8">
          找出差异：缺了什么、多了什么、哪些模组版本不一样。参照可以是另一个实例，也可以直接是朋友发来的整合包文件。
        </p>
        <div class="flex gap12 wrap">
          <div class="field grow"><label>实例 A（目标）</label><select class="input" id="pcA">${opts(st.a)}</select></div>
          <div class="field grow"><label>参照</label><select class="input" id="pcB">${opts(st.b)}<option value="__pack__" ${st.b === '__pack__' ? 'selected' : ''}>📦 选整合包文件…</option></select></div>
        </div>
        <div id="pcPackRow" class="mt12 flex gap8 wrap" ${st.b === '__pack__' ? '' : 'hidden'}>
          <button class="btn sm" data-act="pickComparePack">选择 .mrpack / .zip</button>
          <span class="muted mono" style="font-size:11.5px;word-break:break-all">${st.pack ? esc(st.pack) : '还没选文件'}</span>
        </div>
        ${st.status === 'loading' ? '<div class="empty mt12"><div class="spinner"></div><p>正在计算模组指纹…</p></div>' : ''}
        ${st.error ? `<div class="mt12" style="color:var(--danger);font-size:12px">${esc(st.error)}</div>` : ''}
      </div>
      <div class="modal-foot">
        <button class="btn" data-act="closeModal">取消</button>
        <button class="btn primary" data-act="packCompareStart">开始对比</button>
      </div>
    </div>`);
    return;
  }
  const d = st.data || {};
  const bad = k => `<span class="tag ${d.metaMatch && d.metaMatch[k] ? 'green' : 'red'}">${d.metaMatch && d.metaMatch[k] ? '一致' : '不同'}</span>`;
  const list = (arr, check) => (arr || []).map(x => `<div class="java-row" style="padding:8px 2px">
      ${check ? `<input type="checkbox" class="pc-pick" data-path="${esc(x.path)}" checked>` : ''}
      <div class="grow" style="min-width:0"><b style="font-size:12.5px">${esc(x.name || x.file)}</b>
        <div class="muted" style="font-size:11.5px">${esc(x.file || '')}${x.version ? ' · ' + esc(x.version) : ''}</div></div>
      ${x.a && x.b ? `<span class="muted" style="font-size:11.5px">${esc(x.a.version || x.a.file)} → ${esc(x.b.version || x.b.file)}</span>` : ''}
    </div>`).join('') || '<div class="muted" style="font-size:12px;padding:8px 2px">无</div>';
  openModal(`<div class="modal wide" data-pack-compare="1">${head}
    <div class="modal-body">
      <div class="pack-meta">
        <div><span class="muted">Minecraft</span> ${bad('minecraft')} <b>${esc((d.a || {}).mcVersion || '')}</b> / <b>${esc((d.b || {}).mcVersion || '')}</b></div>
        <div><span class="muted">加载器</span> ${bad('loader')} <b>${esc((d.a || {}).loader || '原版')}</b> / <b>${esc((d.b || {}).loader || '原版')}</b></div>
        <div><span class="muted">加载器版本</span> ${bad('loaderVersion')} <b>${esc((d.a || {}).loaderVersion || '-')}</b> / <b>${esc((d.b || {}).loaderVersion || '-')}</b></div>
      </div>
      <div class="pack-counts">
        <span>相同 <b>${(d.counts || {}).same || 0}</b></span>
        <span>仅 A <b>${(d.counts || {}).onlyA || 0}</b></span>
        <span>仅 B <b>${(d.counts || {}).onlyB || 0}</b></span>
        <span>版本不同 <b>${(d.counts || {}).diff || 0}</b></span>
      </div>
      <details class="pack-group" open><summary>${d.pack ? '包里有、A 没有' : '仅 B 有（A 缺这些）'}<span>${(d.counts || {}).onlyB || 0}</span></summary>${list(d.onlyB, !d.pack)}</details>
      <details class="pack-group" open><summary>版本不同<span>${(d.counts || {}).diff || 0}</span></summary>${list(d.diff, !d.pack)}</details>
      <details class="pack-group"><summary>仅 A 有（参照里没有）<span>${(d.counts || {}).onlyA || 0}</span></summary>${list(d.onlyA, false)}</details>
      <p class="muted" style="font-size:11.5px;line-height:1.8;margin-top:12px">
        ${d.pack
          ? '参照是整合包文件，不能直接复制文件。要补齐的话先把这个包导入成实例，再用「对比两个实例」一键补齐。'
          : '补齐只会复制模组文件到 A 的 <code>mods</code> 目录；同名旧版会改成 <code>.disabled</code> 保留，不删文件、不动存档和配置。'}
      </p>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">关闭</button>
      <button class="btn" data-act="packCompareOpen">重新选择</button>
      ${d.pack ? '' : '<button class="btn primary" data-act="packSync">补齐勾选到 A</button>'}
    </div>
  </div>`);
}

async function startPackCompare() {
  const a = ($('#pcA') && $('#pcA').value) || S.packCompare.a;
  const b = ($('#pcB') && $('#pcB').value) || S.packCompare.b;
  if (!a || !b) return toast('需要至少两个实例', 'err');
  const pack = (S.packCompare && S.packCompare.pack) || '';
  S.packCompare = { status: 'loading', a, b, pack };
  renderPackCompare();
  try {
    let j;
    if (b === '__pack__') {
      if (!pack) throw new Error('先选一个整合包文件');
      j = await POST('pack/compare_file', { instanceId: a, path: pack });
    } else {
      j = await POST('pack/compare', { a, b });
    }
    S.packCompare = { status: 'done', a, b, pack, data: j.data };
  } catch (e) {
    S.packCompare = { status: 'form', a, b, pack, error: e.message };
  }
  if (document.querySelector('[data-pack-compare]')) renderPackCompare();
}

async function syncPackPicks() {
  const picks = Array.from(document.querySelectorAll('.pc-pick:checked')).map(x => x.dataset.path);
  if (!picks.length) return toast('没有勾选要补齐的模组', 'err');
  try {
    const j = await POST('pack/sync', { a: S.packCompare.a, b: S.packCompare.b, picks });
    toast(`已复制 ${j.data.copied} 个模组到 A`, 'ok');
    await startPackCompare();
  } catch (e) {
    toast(e.message, 'err');
  }
}

/* 自有登录应用注册指引：微软授权页的应用名由 Client ID 决定，
   只有换成我们自己的 Azure 应用，那一页才会显示 Voxel Launcher。 */
function openMsGuide() {
  openModal(`<div class="modal narrow" data-ms-guide="1">
    <div class="modal-head"><h3>换成我们自己的登录应用</h3><button class="icon-btn sm" data-act="closeModal">✕</button></div>
    <div class="modal-body">
      <div class="ms-brand mb12">
        <span class="ms-brand-ico"><svg viewBox="0 0 24 24"><path d="m12 3 9 4.5-9 4.5-9-4.5L12 3Z"/><path d="m3 12 9 4.5 9-4.5M3 16.5 12 21l9-4.5"/></svg></span>
        <span><b>Voxel Launcher</b><small>让微软授权页显示我们的名字</small></span>
      </div>
      <p class="muted" style="font-size:12px;margin:0 0 10px;line-height:1.8">
        这一步是微软的账号体系限制：授权页上的应用名来自 Client ID，启动器改不了别人的公共 ID。
        免费注册一个自己的应用即可，不需要客户端密码、不收费。
      </p>
      <div class="ms-guide">
        <ol>
          <li>打开 <a href="https://portal.azure.com/#blade/Microsoft_AAD_RegisteredApps/ApplicationsListBlade" target="_blank" style="color:var(--accent-text)">Azure 门户 → 应用注册</a>，点「新注册」。</li>
          <li>名称填 <b>Voxel Launcher</b>；账户类型选「任何组织目录中的账户和个人 Microsoft 账户」。</li>
          <li>重定向 URI 选「公共客户端/本机应用程序」，填 <code>http://localhost</code>，点注册。</li>
          <li>复制「应用程序（客户端）ID」那一串 UUID。</li>
          <li>回到启动器「更多 → 账号 → 微软正版登录」，展开「已经注册好了？」粘贴保存，再登录。</li>
        </ol>
      </div>
      <div class="ms-own-tip mt12">
        如果你把自己的 Client ID 发给我，我可以直接写进内置默认值，之后朋友装了也显示 Voxel Launcher。
        这个 ID 是公开标识、不是密钥，公开没有安全风险。
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn" data-act="closeModal">关闭</button>
      <button class="btn primary" data-act="go" data-view="account">去填写 Client ID</button>
    </div>
  </div>`);
}

/* 首页「登录」按钮：就地弹窗走设备码流程，不再跳去账号页 */
function msModalHtml() {
  const ms = S.ms || { status: 'loading' };
  const head = `<div class="modal-head ms-modal-head">
    <div class="ms-brand">
      <span class="ms-brand-ico"><svg viewBox="0 0 24 24"><path d="m12 3 9 4.5-9 4.5-9-4.5L12 3Z"/><path d="m3 12 9 4.5 9-4.5M3 16.5 12 21l9-4.5"/></svg></span>
      <span><b>Voxel Launcher</b><small>微软正版登录</small></span>
    </div>
    <button class="icon-btn sm" data-act="closeMsLogin">✕</button>
  </div>`;
  if (ms.status === 'loading') {
    return `<div class="modal narrow">${head}
      <div class="modal-body"><div class="empty">
        <div class="spinner"></div>
        <div class="muted" style="font-size:12.5px;margin-top:10px">正在获取设备码…</div>
      </div></div></div>`;
  }
  if (ms.status === 'error') {
    return `<div class="modal narrow">${head}
      <div class="modal-body">
        <div style="color:var(--danger);font-size:13px;line-height:1.7">获取设备码失败：${esc(ms.error || '未知错误')}</div>
        <p class="muted" style="font-size:12px;margin:10px 0 0;line-height:1.7">
          可以稍后再试；一直失败的话换成自己的 Client ID 再登录。
        </p>
        <button class="btn sm mt8" data-act="msGuide">看怎么换成自己的登录应用</button>
      </div>
      <div class="modal-foot">
        <button class="btn" data-act="closeMsLogin">关闭</button>
        <button class="btn primary" data-act="msLogin">重试</button>
      </div></div>`;
  }
  const uri = ms.verification_uri || '';
  const code = ms.user_code || '';
  return `<div class="modal narrow">${head}
    <div class="modal-body">
      <div class="device-box">
        <div class="grow">
          <div class="muted" style="font-size:12px">在浏览器里打开下面的网址，输入设备码完成登录：</div>
          <div class="mt8" style="font-size:13px;font-weight:600;color:var(--accent-text)">${esc(uri)}</div>
          <div class="mt8" style="font-size:12px;color:var(--text-3)">${esc(ms.message || '等待授权中…')}</div>
        </div>
        <div class="right">
          <div class="device-code">${esc(code)}</div>
          <button class="btn sm mt8" data-act="copyCode" data-code="${esc(code)}">复制设备码</button>
        </div>
      </div>
      <div class="flex gap8 mt12">
        <button class="btn" data-act="openUrl" data-url="${esc(uri)}">在浏览器中打开</button>
      </div>
      <p class="muted" style="font-size:12px;margin:10px 0 0;line-height:1.7">
        登录成功后这个窗口会自动关闭。设备码有效期约 15 分钟，期间不用一直盯着。
      </p>
      <p class="muted" style="font-size:11.5px;margin:10px 0 0;line-height:1.6">
        授权页显示的应用名由微软账号决定，不影响登录安全。
      </p>
    </div>
    <div class="modal-foot"><button class="btn" data-act="closeMsLogin">取消</button></div></div>`;
}

function renderMsModal() {
  if (!S.msModal) return;
  const root = document.getElementById('modalRoot');
  if (root && root.classList.contains('open')) openModal(msModalHtml());
}

async function openMsLogin() {
  S.msModal = true;
  S.ms = { status: 'loading' };
  openModal(msModalHtml());
  try {
    const j = await POST('account/ms/start', {});
    S.ms = Object.assign({}, j.data, { status: 'pending' });
    renderMsModal();
    pollMs(j.data.device_code);
  } catch (e) {
    S.ms = { status: 'error', error: e.message };
    renderMsModal();
  }
}

async function pollMs(code) {
  try {
    const j = await POST('account/ms/poll', { deviceCode: code });
    const d = j.data;
    if (d.status === 'ok') {
      S.ms = null;
      S.msModal = false;
      S.accMode = 'ms';
      closeModal();
      await loadState();
      renderView();
      toast('正版登录成功：' + d.account.name, 'ok');
      return;
    }
    if (d.status === 'error') {
      S.ms = Object.assign(S.ms || {}, { status: 'error', error: d.error });
      if (S.msModal) renderMsModal(); else renderView();
      return;
    }
    S.ms = Object.assign(S.ms || {}, { status: 'pending', message: d.message || '等待授权…' });
    if (S.msModal) renderMsModal(); else renderView();
    if (!S.msModal) return;   // 用户已取消，不再轮询
    setTimeout(() => pollMs(code), 4000);
  } catch (e) {
    S.ms = Object.assign(S.ms || {}, { status: 'error', error: e.message });
    if (S.msModal) renderMsModal(); else renderView();
  }
}

/* ---------------- 主题 ---------------- */
function applyTheme() {
  // 深色模式已移除：无论旧配置里存了什么，都固定浅色
  document.documentElement.dataset.theme = 'light';
  localStorage.setItem('lx-theme', 'light');
}

function _hexRgb(hex) {
  const h = /^#[0-9a-f]{6}$/i.test(hex || '') ? hex : '#0068d6';
  return [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
}

function _mixHex(a, b, ratio) {
  const x = _hexRgb(a), y = _hexRgb(b);
  return '#' + x.map((v, i) => Math.round(v * (1 - ratio) + y[i] * ratio)
    .toString(16).padStart(2, '0')).join('');
}

function applyAccent(color) {
  const raw = /^#[0-9a-f]{6}$/i.test(color || '') ? color : '#0068d6';
  // 太亮的颜色压暗一点，保证按钮上的白字仍可读
  const [r, g, b] = _hexRgb(raw);
  const lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
  const base = lum > 0.62 ? _mixHex(raw, '#000000', 0.32) : raw;
  const root = document.documentElement.style;
  root.setProperty('--accent', base);
  root.setProperty('--accent-text', _mixHex(base, '#000000', 0.22));
  root.setProperty('--accent-weak', _mixHex(base, '#ffffff', 0.89));
  root.setProperty('--bar-accent-top', base);
  root.setProperty('--bar-accent-bottom', _mixHex(base, '#000000', 0.18));
  localStorage.setItem('lx-accent', raw);
}

function uploadBg(file) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', '/api/bg_upload');
    xhr.setRequestHeader('X-File-Name', encodeURIComponent(file.name));
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.onload = () => {
      try { resolve(JSON.parse(xhr.responseText)); } catch (e) { reject(new Error('响应异常')); }
    };
    xhr.onerror = () => reject(new Error('上传失败'));
    xhr.send(file);
  });
}

function pickBgImage() {
  return new Promise(resolve => {
    const inp = document.createElement('input');
    inp.type = 'file';
    inp.accept = 'image/*';
    inp.style.display = 'none';
    document.body.appendChild(inp);
    let done = false;
    const finish = () => { if (!done) { done = true; resolve(); } };
    inp.addEventListener('change', async () => {
      const f = inp.files && inp.files[0];
      setTimeout(() => inp.remove(), 0);
      if (!f) return finish();
      if (f.type && !/^image\//.test(f.type)) { toast('请选择图片文件', 'err'); return finish(); }
      try {
        const j = await uploadBg(f);
        if (!j.ok) { toast(j.error || '设置失败', 'err'); return finish(); }
        const url = j.data.url;
        await POST('settings', { bgImage: url, bgStyle: 'custom' });
        if (S.state.settings) { S.state.settings.bgImage = url; S.state.settings.bgStyle = 'custom'; }
        applyBg('custom', url);
        renderView();
        toast('背景已更换', 'ok');
      } catch (e) {
        toast(e.message || String(e), 'err');
      }
      finish();
    });
    inp.click();
  });
}

function bgStyleOf(s) {
  const v = s && s.bgStyle;
  if (v === 'minimal' || v === 'scene' || v === 'custom' || v === 'off') return v;
  if (!s) return 'minimal';
  if (s.backgroundImage === false) return 'off';
  if (s.bgImage) return 'custom';
  return 'minimal';
}

function applyBg(style, url) {
  const mode = (style === 'minimal' || style === 'scene' || style === 'custom' || style === 'off')
    ? style : bgStyleOf(S.state && S.state.settings);
  document.documentElement.dataset.bg = mode;
  localStorage.setItem('lx-bg', mode);
  const u = url !== undefined ? url : ((S.state && S.state.settings && S.state.settings.bgImage) || '');
  if (mode === 'custom' && u) document.documentElement.style.setProperty('--bg-image', 'url("' + u + '")');
  else document.documentElement.style.removeProperty('--bg-image');
}

/* ---------------- 3D 皮肤小人 ---------------- */
let _skin3dViewer = null;
let _skinLibsPromise = null;

/* three + skinview3d 一共 1.1 MB：默认不加载，只有真的打开 3D 小人时才拉，
   把启动时最贵的一段 JS 解析省掉。 */
function ensureSkinLibs() {
  if (typeof THREE !== 'undefined' && typeof skinview3d !== 'undefined') {
    return Promise.resolve(true);
  }
  if (_skinLibsPromise) return _skinLibsPromise;
  const load = (src) => new Promise((resolve, reject) => {
    const s = document.createElement('script');
    s.src = src;
    s.async = true;
    s.onload = () => resolve(true);
    s.onerror = () => reject(new Error('加载失败：' + src));
    document.head.appendChild(s);
  });
  _skinLibsPromise = load('/lib/three.min.js')
    .then(() => load('/lib/skinview3d.bundle.js'))
    .then(() => typeof THREE !== 'undefined' && typeof skinview3d !== 'undefined')
    .catch(() => false);
  return _skinLibsPromise;
}

function currentSkinUrl() {
  const acc = S.state && S.state.currentAccount;
  return acc && acc.skin ? acc.skin : null;
}

function updateSkin3d(on) {
  const box = document.getElementById('skin3d');
  if (!box) return;
  if (!on) {
    destroySkin3d();
    box.hidden = true;
    return;
  }
  box.hidden = false;
  ensureSkinLibs().then(ok => {
    if (!ok) return;
    const b = document.getElementById('skin3d');
    if (b && !b.hidden && S.view === 'home') initSkin3d();
  });
}

function initSkin3d() {
  if (typeof skinview3d === 'undefined' || typeof THREE === 'undefined') return;
  const canvas = document.getElementById('skin3dCanvas');
  if (!canvas) return;
  if (_skin3dViewer) {
    const skin = currentSkinUrl();
    if (skin) { try { _skin3dViewer.loadSkin(skin); } catch (e) { } }
    return;
  }
  try {
    _skin3dViewer = new skinview3d.SkinViewer({ canvas: canvas, width: 170, height: 300 });
    const skin = currentSkinUrl();
    if (skin) _skin3dViewer.loadSkin(skin);
    _skin3dViewer.animation = new skinview3d.IdleAnimation();   // 站立 + 轻微呼吸
  } catch (e) {
    _skin3dViewer = null;
  }
}

function destroySkin3d() {
  if (_skin3dViewer) {
    try { _skin3dViewer.dispose(); } catch (e) { }
    _skin3dViewer = null;
  }
}

function refreshSkin3d() {
  // 账号切换 / 换皮肤后，重新加载当前账号皮肤
  const box = document.getElementById('skin3d');
  if (S.state && S.state.settings && S.state.settings.show3dChar && box && !box.hidden) {
    initSkin3d();
  }
}

/* 3D 小人只在「首页」显示：设置打开 + 当前在首页，两者都满足才画 */
function syncSkin3d() {
  const on = !!(S.state && S.state.settings && S.state.settings.show3dChar) && S.view === 'home';
  updateSkin3d(on);
}

/* ---------------- 启动 ---------------- */
(async function boot() {
  applyTheme();
  applyAccent(localStorage.getItem('lx-accent') || '#0068d6');
  $$('#nav .nav-item').forEach(a => {
    a.addEventListener('click', (e) => { e.preventDefault(); go(a.dataset.view); });
  });
  bindBarDrag();
  bindMemChip();
  const acctChip = $('#acctChip');
  if (acctChip) acctChip.dataset.act = 'acctChip';
  const exitBtn = $('#exitBtn');
  if (exitBtn) exitBtn.onclick = () => {
    S.tasks = {};          // 已经主动退出了，别再拦截窗口关闭
    // 优先走 pywebview 桥接销毁窗口（绕开 fetch 在 WebView2 里的坑），兜底用 HTTP
    const api = window.pywebview && window.pywebview.api;
    if (api && api.shutdown) {
      api.shutdown();
    } else {
      try { POST('shutdown', {}); } catch (e) { }
    }
  };
  try {
    await loadState();
    // 主题色由后端配置决定；深色模式已移除，不再读 theme
    applyAccent(S.state.settings.accentColor || '#0068d6');
    S.build = S.state.app.build;
    applyBg(bgStyleOf(S.state.settings));
    const urlInst = new URLSearchParams(location.search).get('inst');
    if (urlInst && (S.state.instances || []).some(i => i.id === urlInst)) S.instId = urlInst;
    const hash = (location.hash || '').replace('#', '');
    go(Object.keys(TITLE).includes(hash) ? hash : 'home');
    // 双 rAF：等首屏真的画到屏幕上，再让后端撤启动画面，避免「启动画面一关就是白板」
    requestAnimationFrame(() => requestAnimationFrame(() => {
      POST('ui_ready', {}).catch(() => { });
    }));
    // 版本清单不是首屏必需：等界面画完再拉，别和启动阶段的资源抢网络
    setTimeout(() => {
      ensureVersions().then(() => { if (S.view === 'resources' || S.view === 'versions') renderView(); }).catch(() => { });
    }, 1200);
    // 下载页预热：后台把默认列表 / 分类拉进 5 分钟缓存，用户点「下载」时基本秒开。
    setTimeout(warmResources, 2600);
    const dlNav = document.querySelector('#nav .nav-item[data-view="resources"]');
    if (dlNav) dlNav.addEventListener('mouseenter', warmResources);
  } catch (e) {
    $('#view').innerHTML = `<div class="empty"><b>无法连接本地服务</b><p>${esc(e.message)}</p></div>`;
  }
  setInterval(async () => {
    try {
      const j = await GET('state');
      showOffline(false);
      if (S.build && j.data.app && j.data.app.build && j.data.app.build !== S.build) {
        location.reload(); return;
      }
      // running 状态签名：任何视图下都检测，游戏退出/启动时立即重画
      const sig = Object.keys(j.data.running || {})
        .map(k => k + (j.data.running[k].running ? '1' : '0')).sort().join(',');
      const changed = sig !== S._runSig;
      S._runSig = sig;
      S.state.running = j.data.running;
      S.state.favorites = j.data.favorites;
      renderTop();
      checkCrashes();
      // 运行态变了就必须重画当前视图，否则「停止游戏」会一直挂在那（不限 home/logs）
      if (changed && S.view !== 'logs') renderView();
      // 任务面板的「自动消失」靠这里：没有这一下，跑完的任务会永远挂在那
      if ($('#taskpane').classList.contains('show')) renderTasks();
      if (S.view === 'logs') refreshTaskRows();
    } catch (e) {
      showOffline(true);
      try {
        const r = await fetch('/api/ping', { cache: 'no-store' });
        if (r.ok) { location.reload(); return; }   // 服务回来了就自动恢复
      } catch (_) { }
    }
  }, 4000);
})();

const LOGS = { iid: null, path: '' };

async function loadLog(iid, path) {
  const sel = $('#logInst');
  const id = iid || (sel ? sel.value : '');
  if (path === undefined) path = (LOGS.iid === id ? LOGS.path : '');
  const box = $('#logBox');
  if (box) box.textContent = '加载中…';
  try {
    const params = { n: 600 };
    if (id) params.instanceId = id;
    if (path) params.path = path;
    const j = await GET('game_log', params);
    const d = j.data || {};
    LOGS.iid = id;
    LOGS.path = d.path || '';
    const lines = d.lines || [];
    if (box) {
      box.textContent = lines.length ? lines.join('\n')
        : '还没有日志。先用启动器启动一次游戏，这里就会有内容。\n\n（如果游戏已经启动过还是没有，说明它没通过启动器启动；可以直接点「打开日志文件夹」看 .minecraft/logs 或实例目录下的 logs。）';
      box.scrollTop = box.scrollHeight;
    }
    const lp = $('#logPath');
    if (lp) lp.textContent = d.path ? '当前文件：' + d.path + (d.running ? '　· 游戏正在运行' : '') : '';
    const fsel = $('#logFile');
    if (fsel) {
      const files = d.files || [];
      fsel.innerHTML = files.length
        ? files.map(f => `<option value="${esc(f.path)}" ${f.path === d.path ? 'selected' : ''}>${esc(f.dir + '/' + f.name)} · ${Math.round((f.size || 0) / 1024)} KB</option>`).join('')
        : '<option value="">暂无日志文件</option>';
    }
  } catch (err) {
    if (box) box.textContent = '读取失败：' + err.message;
  }
}

document.addEventListener('click', async (e) => {
  const el = e.target.closest('[data-act="loadLog"]');
  if (!el) return;
  await loadLog(null, '');
});

document.addEventListener('change', async (e) => {
  if (e.target.id === 'logInst') await loadLog(null, '');
  if (e.target.id === 'logFile') await loadLog(null, e.target.value);
  if (e.target.id === 'pcB') {
    const row = document.getElementById('pcPackRow');
    if (row) row.hidden = e.target.value !== '__pack__';
  }
});

document.addEventListener('click', async (e) => {
  const el = e.target.closest('[data-act="openLogDir"]');
  if (!el) return;
  const sel = $('#logInst');
  const id = sel ? sel.value : '';
  try {
    const j = await GET('game_log', { instanceId: id, n: 1 });
    const p = (j.data && j.data.path) || '';
    if (!p) return toast('还没有日志文件', 'err');
    await POST('open_folder', { path: p.replace(/[\\/][^\\/]+$/, '') });
  } catch (err) { toast(err.message, 'err'); }
});
