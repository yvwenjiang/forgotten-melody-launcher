/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

'use strict';

const S = {
  state: null,
  view: 'home',
  selected: '',
  mods: [],
  files: {},
  counts: {},
  contentTab: 'mod',
  contentSource: 'modrinth',
  contentQuery: '',
  contentResults: [],
  contentSort: 'relevance',
  contentRequest: 0,
  contentMore: false,
  contentNote: '',
  contentProject: null,
  contentVersions: [],
  contentBusy: false,
  pluginTab: 'manage', plugins: null, pluginCatalog: [], pluginBusy: false, pluginError: '',
  remote: [],
  remoteType: 'release',
  remoteQuery: '',
  installMc: '',
  installLoader: 'vanilla',
  installLoaderVersion: '',
  installOptifine: false,
  installOptifineVersion: '',
  loaderVersions: [],
  optifine: [],
  javaList: [],
  diagnose: null,
  log: '',
  taskLog: '',
  sig: '',
  busy: false,
  modal: null,
};

const $ = (sel) => document.querySelector(sel);

function esc(value) {
  return String(value == null ? '' : value)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

async function api(path, body) {
  const options = {
    headers: { 'X-Voxel': '1' },
    cache: 'no-store',
  };
  if (body !== undefined) {
    options.method = 'POST';
    options.headers['Content-Type'] = 'application/json';
    options.body = JSON.stringify(body);
  }
  const response = await fetch(path, options);
  const text = await response.text();
  let data = {};
  try {
    data = text ? JSON.parse(text) : {};
  } catch (e) {
    data = { ok: false, message: text || ('HTTP ' + response.status) };
  }
  if (!response.ok && data.ok !== false) {
    data.ok = false;
  }
  return data;
}

function toast(message, ok) {
  const root = $('#toastRoot');
  const node = document.createElement('div');
  node.className = 'toast ' + (ok === false ? 'err' : 'ok');
  node.textContent = message;
  root.appendChild(node);
  setTimeout(() => {
    node.style.opacity = '0';
    node.style.transition = 'opacity .2s';
    setTimeout(() => node.remove(), 240);
  }, 2400);
}

/* ------------------------------------------------------------------ 状态 */

const LOADER = {
  vanilla: '原版', forge: 'Forge', neoforge: 'NeoForge', fabric: 'Fabric', quilt: 'Quilt',
};

function loaderLabel(id) {
  return LOADER[id] || id || '原版';
}

function typeLabel(type) {
  if (type === 'microsoft') return '正版';
  if (type === 'authlib') return '外置登录';
  return '离线';
}

function isolationLabel(mode) {
  if (mode === 'off') return '不隔离（共用 .minecraft）';
  if (mode === 'version') return '版本隔离';
  return '模组隔离（存档共享）';
}

function current() {
  const st = S.state;
  if (!st || !st.instances) return null;
  return st.instances.find((item) => item.id === S.selected) || st.instances[0] || null;
}

async function refresh(full) {
  try {
    const st = await api('/api/state');
    if (!st.instances) st.instances = [];
    S.state = st;
    if (!S.selected || !st.instances.some((item) => item.id === S.selected)) {
      selectContentInstance(st.selectedId || (st.instances[0] && st.instances[0].id) || '');
    }
    updateChips();
    renderTask();
    const sig = JSON.stringify({
      ids: st.instances.map((item) => item.id + ':' + item.mods + ':' + item.incomplete),
      selected: S.selected,
      running: st.running,
      account: st.account,
      microsoft: st.microsoft,
      memory: st.settings && st.settings.memoryMB,
    });
    if (full || sig !== S.sig) {
      S.sig = sig;
      render();
    }
  } catch (e) {
    toast('连接本地服务失败：' + e.message, false);
  }
}

function updateChips() {
  const st = S.state;
  if (!st) return;
  const mb = (st.settings && st.settings.memoryMB) || 0;
  const text = Math.round(mb / 1024 * 10) / 10 + ' GB';
  $('#memChipText').textContent = text;
  const account = st.account || {};
  $('#accChipText').textContent = account.name || '未登录';
  $('#accAvatar').textContent = (account.name || '?').slice(0, 1).toUpperCase();
}

function poll() {
  const active = document.activeElement;
  const editing = active && /^(INPUT|SELECT|TEXTAREA)$/.test(active.tagName);
  if (editing || S.busy) {
    // 正在输入：只更新顶部胶囊，避免把焦点刷掉
    api('/api/state').then((st) => { if (st && st.instances) { S.state = st; updateChips(); } });
    return;
  }
  refresh(false);
}

/* ------------------------------------------------------------------ 渲染 */

function render() {
  const st = S.state;
  if (!st) return;
  const view = $('#view');
  view.innerHTML = renderView();
  document.querySelectorAll('#nav .bar-tab').forEach((tab) => {
    tab.classList.toggle('active', tab.dataset.view === S.view);
  });
  if (S.view === 'content') loadContent();
  if (S.view === 'plugins' && S.plugins === null && !S.pluginBusy && !S.pluginError) loadPlugins();
  if (S.view === 'settings') loadJava(false);
  if (S.view === 'home') loadLog();
  if (S.view === 'log') loadLog(400);
  renderTask();
}

function renderView() {
  switch (S.view) {
    case 'versions': return renderVersions();
    case 'content': return renderContent();
    case 'plugins': return renderPlugins();
    case 'settings': return renderSettings();
    case 'account': return renderAccounts();
    case 'log': return renderLog();
    case 'home':
    default: return renderHome();
  }
}

function renderHome() {
  const st = S.state;
  const cur = current();
  const running = st.running || {};
  if (!cur) {
    return `<div class="section">
      <div class="card pad empty-note">
        <b>还没有找到已安装的版本</b>
        <p>把「设置 → 游戏目录」指向已有的 .minecraft，或先用主界面安装一个版本。</p>
        <div class="flex gap8 center" style="justify-content:center">
          <button class="btn primary" data-act="goto" data-view="settings">打开设置</button>
          <button class="btn" data-act="refresh">重新扫描</button>
          <button class="btn" data-act="openGame">打开游戏目录</button>
        </div>
      </div>
    </div>`;
  }
  const account = st.account || {};
  const side = `<aside class="home-side">
    <div class="acct-name-box">
      <div class="acct-avatar">${esc((account.name || '?').slice(0, 1).toUpperCase())}</div>
      <div class="acct-name"><b>${esc(account.name || '未登录')}</b></div>
      <div class="acct-type">${esc(typeLabel(account.type))}${account.uuid ? ' · ' + esc(account.uuid.slice(0, 8)) : ''}</div>
    </div>
    <div class="launch-wrap">
      <button class="launch-big ${running.active ? 'running' : ''}"
              data-act="${running.active ? 'stop' : 'launch'}" data-id="${esc(cur.id)}">
        ${running.active ? '停止游戏' : '启动游戏'}
        <small>${esc(cur.id)}</small>
      </button>
      <div class="duo launch-actions">
        <button class="btn sm" data-act="goContent" data-id="${esc(cur.id)}">内容</button>
        <button class="btn sm" data-act="openInstance" data-id="${esc(cur.id)}">目录</button>
      </div>
      <div class="duo launch-actions">
        <button class="btn sm" data-act="goto" data-view="versions">切换版本</button>
        <button class="btn sm" data-act="goto" data-view="account">账号</button>
      </div>
    </div>
  </aside>`;

  const progress = running.total > 0
    ? `<div class="card pad" style="margin-bottom:16px">
        <div class="flex between center" style="margin-bottom:8px">
          <b style="font-size:13px">${esc(running.status || '正在准备')}</b>
          <span class="muted">${Math.min(100, Math.round(running.done * 100 / running.total))}%</span>
        </div>
        <div class="progress"><i style="width:${Math.min(100, running.done * 100 / running.total)}%"></i></div>
      </div>`
    : '';

  const main = `<div class="home-main">
    <div class="section">
      <div class="section-head">
        <h2>当前版本 <span class="count">${st.instances.length} 个本地版本</span></h2>
        <div class="flex gap8">
          <button class="btn sm" data-act="refresh">重新扫描</button>
          <button class="btn sm" data-act="openLogs">打开日志目录</button>
        </div>
      </div>
      <div class="inst-card">
        <div class="top">
          <div class="inst-icon">${esc(cur.id.slice(0, 1).toUpperCase())}</div>
          <div class="grow" style="min-width:0">
            <div class="inst-name">${esc(cur.id)} ${running.active ? '<span class="running-dot"></span>' : ''}</div>
            <div class="inst-meta">
              <span class="tag green">${esc(cur.mcVersion || '?')}</span>
              <span class="tag blue">${esc(loaderLabel(cur.loader))}</span>
              <span>${cur.javaMajor ? 'Java ' + cur.javaMajor : 'Java 未探测'}</span>
              <span>${cur.mods} 个模组文件</span>
              ${cur.incomplete ? '<span class="tag red">未完成安装</span>' : ''}
            </div>
          </div>
        </div>
        <div class="inst-actions">
          <button class="btn sm" data-act="goContent" data-id="${esc(cur.id)}">模组 / 内容</button>
          <button class="btn sm" data-act="openInstance" data-id="${esc(cur.id)}">打开目录</button>
          <button class="btn sm" data-act="goto" data-view="settings">启动设置</button>
        </div>
      </div>
    </div>
    ${progress}
    <div class="section">
      <div class="section-head"><h2>最近日志</h2>
        <div class="flex gap8">
          <button class="btn sm" data-act="diagnose" data-id="${esc(cur.id)}">诊断</button>
          <button class="btn sm" data-act="reloadLog">重新读取</button>
        </div></div>
      ${diagnoseHtml()}
      <div class="log-box" id="logBox">${esc(S.log || '（还没有游戏日志）')}</div>
    </div>
    <div class="section">
      <div class="card pad">
        <b style="font-size:13.5px">这个界面是怎么工作的</b>
        <p class="muted" style="font-size:12.5px;line-height:1.7;margin:8px 0 0">
          网页由启动器在本地托管，只监听 127.0.0.1；所有操作通过带 <code>X-Voxel</code> 头的
          JSON 请求转给 launcher-core，和主界面用的是同一套业务代码。关闭页面不会退出启动器，
          点右上角 × 或按 Ctrl+C 结束。
        </p>
      </div>
    </div>
  </div>`;
  return `<div class="home">${side}${main}</div>`;
}

function renderVersions() {
  const st = S.state;
  const items = st.instances || [];
  const cur = current();
  const type = S.remoteType || 'release';
  const query = (S.remoteQuery || '').trim().toLowerCase();
  const remoteAll = S.remote || [];
  const remote = remoteAll
    .filter((v) => type === 'all' || !v.type || v.type === type || (type === 'release' && v.type === 'release'))
    .filter((v) => !query || String(v.id).toLowerCase().includes(query));
  const shown = remote.slice(0, 60);
  const lvOptions = S.loaderVersions.map((v) => {
    const ver = typeof v === 'string' ? v : (v.version || v.id || '');
    return `<option value="${esc(ver)}">${esc(ver)}</option>`;
  }).join('');
  const lvChips = S.loaderVersions.slice(0, 30).map((v) => {
    const ver = typeof v === 'string' ? v : (v.version || v.id || '');
    return `<button class="tag blue chip-pick" data-act="pickLoaderVersion" data-value="${esc(ver)}">${esc(ver)}</button>`;
  }).join('');
  const ofChips = (S.optifine || []).slice(0, 30).map((v) => {
    const ver = v.versionId || v.patch || '';
    return `<button class="tag green chip-pick" data-act="pickOptifine" data-value="${esc(ver)}">${esc(v.label || ver)}</button>`;
  }).join('');
  const selected = cur ? `
    <div class="card pad" style="margin-top:12px">
      <div class="flex between center wrap gap8">
        <div><b>${esc(cur.id)}</b>
          <div class="inst-meta"><span class="tag green">${esc(cur.mcVersion)}</span>
            <span class="tag blue">${esc(loaderLabel(cur.loader))}</span>
            <span>${cur.mods} 个模组</span>${cur.incomplete ? '<span class="tag red">安装未完成</span>' : ''}</div></div>
        <div class="flex gap8 wrap">
          <button class="btn sm" data-act="verify" data-id="${esc(cur.id)}">校验文件</button>
          <button class="btn sm" data-act="verifyDeep" data-id="${esc(cur.id)}">深度校验</button>
          <button class="btn sm" data-act="repair" data-id="${esc(cur.id)}">自动修复</button>
          <button class="btn sm" data-act="rename" data-id="${esc(cur.id)}">重命名</button>
          <button class="btn sm" data-act="instanceSettings" data-id="${esc(cur.id)}">实例设置</button>
          <button class="btn sm" data-act="script" data-id="${esc(cur.id)}">生成启动脚本</button>
          <button class="btn sm danger" data-act="deleteVersion" data-id="${esc(cur.id)}">归档版本</button>
        </div>
      </div>
    </div>` : '';
  return `<div class="settings-page">
    <div class="section">
      <div class="section-head">
        <h2>下载游戏版本</h2>
        <div class="flex gap8">
          <button class="btn sm" data-act="loadRemote">从官方源刷新</button>
          <button class="btn sm" data-act="importForeign">导入外部实例</button>
        </div>
      </div>
      <div class="card pad">
        <div class="flex between center wrap gap8" style="margin-bottom:10px">
          <b style="font-size:13px">远程版本 <span class="muted" style="font-weight:400">${remote.length} / ${remoteAll.length}</span></b>
          <div class="flex gap6 wrap">
            ${[['release', '正式版'], ['snapshot', '快照'], ['all', '全部']].map(([id, label]) =>
              `<button class="tab ${type === id ? 'active' : ''}" data-act="pickRemoteType" data-value="${id}">${label}</button>`).join('')}
            <input class="input" id="remoteQuery" style="max-width:170px" placeholder="筛选版本号…" value="${esc(S.remoteQuery || '')}">
          </div>
        </div>
        ${!remoteAll.length ? '<p class="muted" style="font-size:12px">还没有远程版本列表，点右上角「从官方源刷新」。</p>' : ''}
        ${shown.length ? `<div class="chip-row">${shown.map((v) => `<button
            class="tag ${v.id === S.installMc ? 'green' : 'grey'} chip-pick ${v.id === S.installMc ? 'sel' : ''}"
            data-act="pickMc" data-value="${esc(v.id)}">${esc(v.id)}${v.type === 'snapshot' ? ' · 快照' : ''}</button>`).join('')}</div>`
          : (remoteAll.length ? '<p class="muted" style="font-size:12px">没有匹配的版本。</p>' : '')}
        ${remote.length > shown.length ? `<p class="muted" style="font-size:11.5px;margin-top:6px">只显示前 ${shown.length} 个，用筛选框缩小范围。</p>` : ''}
      </div>
      <div class="card pad" style="margin-top:12px">
        <div class="install-box">
          <div class="field"><label>选中版本</label>
            <input class="input" id="instMc" list="mcList" placeholder="点上面的版本，或直接输入"
              value="${esc(S.installMc || '')}">
            <datalist id="mcList">${remoteAll.map((v) => `<option value="${esc(v.id)}">${esc(v.id)}</option>`).join('')}</datalist></div>
          <div class="field"><label>模组加载器</label>
            <select class="input" id="instLoader" data-change="loader">
              <option value="vanilla" ${S.installLoader === 'vanilla' ? 'selected' : ''}>原版</option>
              <option value="fabric" ${S.installLoader === 'fabric' ? 'selected' : ''}>Fabric</option>
              <option value="quilt" ${S.installLoader === 'quilt' ? 'selected' : ''}>Quilt</option>
              <option value="forge" ${S.installLoader === 'forge' ? 'selected' : ''}>Forge</option>
              <option value="neoforge" ${S.installLoader === 'neoforge' ? 'selected' : ''}>NeoForge</option>
            </select></div>
          <div class="field"><label>加载器版本</label>
            <input class="input" id="instLoaderVersion" list="lvList" placeholder="留空自动选择"
              value="${esc(S.installLoaderVersion || '')}">
            <datalist id="lvList">${lvOptions}</datalist></div>
          <div class="field"><label>OptiFine（可选）</label>
            <input class="input" id="instOptifineVersion" list="ofList" placeholder="留空不装"
              value="${esc(S.installOptifineVersion || '')}">
            <datalist id="ofList">${(S.optifine || []).map((v) => `<option value="${esc(v.versionId || v.patch)}">${esc(v.label || '')}</option>`).join('')}</datalist></div>
        </div>
        ${lvChips ? `<div style="margin-top:10px"><span class="muted" style="font-size:12px">可选加载器版本：</span>
          <div class="chip-row" style="margin-top:6px">${lvChips}</div></div>` : ''}
        ${ofChips ? `<div style="margin-top:10px"><span class="muted" style="font-size:12px">OptiFine 版本：</span>
          <div class="chip-row" style="margin-top:6px">${ofChips}</div></div>` : ''}
        <div class="flex gap8 center wrap" style="margin-top:12px">
          <label class="switch"><input type="checkbox" id="instOptifine" ${S.installOptifine ? 'checked' : ''}><i></i></label>
          <span class="muted" style="font-size:12px">同时安装 OptiFine</span>
          <span style="flex:1"></span>
          <button class="btn sm" data-act="loadLoaderVersions">查询加载器版本</button>
          <button class="btn primary" data-act="installVersion">开始安装</button>
        </div>
        <p class="muted" style="font-size:11.5px;margin:10px 0 0">
          原版加加载器会创建独立实例；OptiFine 与 Forge 的搭配会自动处理。进度显示在右下角任务面板。
        </p>
      </div>
    </div>
    <div class="section">
      <div class="section-head"><h2>本地版本 <span class="count">${items.length} 个 · ${esc(st.scanSource || '')}</span></h2>
        <button class="btn sm" data-act="refresh">重新扫描</button></div>
      ${selected}
      ${!items.length ? '<div class="card pad empty-note"><b>没有本地版本</b><p>用上面的安装面板装一个，或把游戏目录指向现有 .minecraft。</p></div>' : ''}
      <div class="vlist" style="margin-top:${selected ? '12px' : '0'}">${items.map((item) => `<div class="vitem ${item.id === S.selected ? 'sel' : ''}" data-act="select" data-id="${esc(item.id)}">
        <div style="min-width:0"><b style="display:block;font-size:13.5px">${esc(item.id)}</b>
          <div class="inst-meta" style="margin-top:3px"><span class="tag green">${esc(item.mcVersion)}</span>
            <span class="tag blue">${esc(loaderLabel(item.loader))}</span>
            <span>Java ${item.javaMajor || '?'}</span><span>${item.mods} 模组</span>
            ${item.incomplete ? '<span class="tag red">未完成</span>' : ''}</div></div>
        <div class="flex gap8">
          <button class="btn sm" data-act="launch" data-id="${esc(item.id)}" ${item.incomplete ? 'disabled' : ''}>启动</button>
          <button class="btn sm" data-act="goContent" data-id="${esc(item.id)}">内容</button>
        </div></div>`).join('')}</div>
    </div>
  </div>`;
}

function renderLog() {
  const cur = current();
  return `<div class="settings-page">
    <div class="section">
      <div class="section-head"><h2>游戏日志${cur ? ' · ' + esc(cur.id) : ''}</h2>
        <div class="flex gap8">
          ${cur ? `<button class="btn sm" data-act="diagnose" data-id="${esc(cur.id)}">诊断崩溃</button>` : ''}
          ${cur ? `<button class="btn sm" data-act="exportDiagnose" data-id="${esc(cur.id)}">导出诊断包</button>` : ''}
          <button class="btn sm" data-act="reloadLog">刷新</button>
          <button class="btn sm" data-act="openLogs">打开日志目录</button>
        </div></div>
      ${diagnoseHtml()}
      <div class="log-box" id="logBox" style="max-height:58vh">${esc(S.log || '（还没有游戏日志）')}</div>
    </div>
  </div>`;
}

function diagnoseHtml() {
  const d = S.diagnose;
  if (!d) return '';
  const items = d.findings || [];
  return `<div class="card pad" style="margin-bottom:12px">
    <b style="font-size:13px">诊断结果</b>
    <p class="muted" style="font-size:12px;margin:6px 0">${esc(d.summary || '没有发现问题')}</p>
    ${d.exportFile ? `<p class="muted" style="font-size:11.5px;margin:4px 0">诊断包：${esc(d.exportFile)}（${esc(String(d.exportFiles || 0))} 个文件，已脱敏）</p>` : ''}
    ${items.map((f) => `<div style="padding:8px 0;border-top:1px solid var(--border)">
      <b style="font-size:12.5px">${esc(f.title)}</b>
      <p class="muted" style="font-size:11.5px;margin:3px 0">${esc(f.detail || '')}</p>
      ${f.suggestion ? `<p style="font-size:11.5px;margin:0">建议：${esc(f.suggestion)}</p>` : ''}
    </div>`).join('')}
  </div>`;
}

function renderContent() {
  const cur = current();
  if (!cur) {
    return `<div class="section"><div class="card pad empty-note"><b>先选择一个版本</b>
      <button class="btn" data-act="goto" data-view="versions">去选择版本</button></div></div>`;
  }
  const tab = S.contentTab;
  const tabs = [
    ['mod', '模组'], ['resourcepack', '资源包'], ['shader', '光影'],
    ['world', '存档'], ['screenshot', '截图'], ['modpack', '整合包'],
  ];
  const installed = tab === 'mod' ? S.mods : (S.files[tab] || []);
  const searchable = tab !== 'world' && tab !== 'screenshot';
  const counts = S.counts || {};
  return `<div class="settings-page">
    <div class="section">
      <div class="section-head"><h2>内容管理 <span class="count">${esc(cur.id)}</span></h2>
        <div class="flex gap8">
          <button class="btn sm" data-act="openInstance" data-id="${esc(cur.id)}">打开实例目录</button>
          <button class="btn sm" data-act="reloadContent" data-id="${esc(cur.id)}">刷新</button>
        </div></div>
      <div class="tabs wrap" style="margin-bottom:12px;display:flex;gap:6px;flex-wrap:wrap">
        ${tabs.map(([id, label]) => `<button class="tab ${tab === id ? 'active' : ''}" data-act="contentTab"
          data-tab="${id}">${label}${counts[id] != null && id !== 'modpack' ? ' ' + counts[id] : ''}</button>`).join('')}
      </div>
      <div class="card pad">
        <div class="flex between center wrap gap8" style="margin-bottom:10px">
          <b style="font-size:13px">已安装 ${installed.length} 项</b>
          <div class="flex gap8">
            ${tab === 'mod' ? '<button class="btn sm" data-act="dependencies" data-id="' + esc(cur.id) + '">补全模组依赖</button>' : ''}
          </div>
        </div>
        ${!installed.length ? `<p class="muted" style="font-size:12.5px">还没有内容。可以在下面搜索安装，或把文件复制到实例目录后刷新。</p>` : ''}
        ${installed.map((item) => `<div class="mod-row">
          ${tab === 'mod' ? `<label class="switch" title="启用/禁用"><input type="checkbox" ${item.enabled ? 'checked' : ''}
            data-act="toggleMod" data-file="${esc(item.file)}"><i></i></label>` : ''}
          <div class="grow"><b title="${esc(item.file || item.name)}">${esc(item.name || item.file)}</b>
            <small>${esc(item.file || item.name)}${item.version ? ' · ' + esc(item.version) : ''}${item.loader ? ' · ' + esc(item.loader) : ''}
              ${item.size ? ' · ' + fmtSize(item.size) : ''}</small></div>
          ${tab === 'mod' ? `<span class="tag ${item.enabled ? 'green' : 'grey'}">${item.enabled ? '已启用' : '已禁用'}</span>` : ''}
          <button class="btn sm danger" data-act="deleteContent" data-kind="${tab}"
            data-file="${esc(item.file || item.name)}">删除</button>
        </div>`).join('')}
        ${tab === 'modpack' ? `<div class="card pad" style="margin-top:10px;background:var(--surface-2,#f6f7f9)">
          <b style="font-size:12.5px">整合包会安装成一个新实例</b>
          <p class="muted" style="font-size:12px;margin:6px 0 0">装完会自动选到这个实例，里面列出的模组会一并下载。
            也可以装本地文件（.zip / .mrpack）。</p>
          <div class="search-row" style="margin-top:10px"><input class="input" id="packPath" placeholder="本地整合包 .zip / .mrpack 路径">
            <button class="btn" data-act="installLocalPack">安装本地整合包</button></div>
          ${S.packInstallNote ? `<p class="muted" style="font-size:11.5px;margin-top:8px">${esc(S.packInstallNote)}</p>` : ''}
        </div>` : ''}
        ${searchable ? `<div class="search-row" style="margin-top:14px">
          <input class="input" id="contentQuery" value="${esc(S.contentQuery)}" placeholder="搜索${esc(tabs.find((x) => x[0] === tab)[1])}…">
          <select class="input" id="contentSource" style="max-width:150px">
            <option value="modrinth" ${S.contentSource === 'modrinth' ? 'selected' : ''}>Modrinth</option>
            <option value="curseforge" ${S.contentSource === 'curseforge' ? 'selected' : ''}>CurseForge</option>
          </select>
          <select class="input" id="contentSort" style="max-width:130px">
            ${[['relevance', '相关度'], ['downloads', '下载量'], ['follows', '收藏数'],
               ['newest', '最新发布'], ['updated', '最近更新']]
              .map(([id, label]) => `<option value="${id}" ${S.contentSort === id ? 'selected' : ''}>${label}</option>`).join('')}
          </select>
          <button class="btn primary" data-act="searchContent">搜索</button>
        </div>
        ${S.contentNote ? `<p class="muted" style="font-size:11.5px;margin:8px 0 0">${esc(S.contentNote)}</p>` : ''}
        ${S.contentBusy ? '<div class="empty"><div class="spinner"></div></div>' : ''}
        ${!S.contentBusy && S.contentResults.length ? `<div class="result-list">${S.contentResults.map((p) => `
          <div class="result"><b title="${esc(p.title)}">${esc(p.title)}</b>
            <p>${esc(p.description || '')}</p>
            <div class="meta"><span class="tag blue">${esc(p.source || S.contentSource)}</span>
              <span class="muted">${fmtNum(p.downloads)} 下载</span>
              ${p.installed ? `<span class="tag green" title="已安装为 ${esc(p.installedFile || '')}">已安装</span>` : ''}</div>
            <div class="flex gap8"><button class="btn sm ${p.installed ? '' : 'primary'}" data-act="contentFiles"
              data-project="${esc(p.id)}" data-title="${esc(p.title)}" data-source="${esc(p.source || S.contentSource)}"
              data-cf="${p.cfId || 0}">${p.installed ? '换版本 / 重装' : '选择文件'}</button></div></div>`).join('')}
          ${S.contentMore ? `<div class="flex center" style="margin-top:10px">
            <button class="btn" data-act="moreContent">加载更多（已显示 ${S.contentResults.length} 个）</button></div>` : ''}
        </div>` : ''}
        ${S.contentProject ? `<div style="margin-top:14px">
          <div class="flex between center"><b style="font-size:13px">${esc(S.contentProject.title)} 的文件</b>
            <button class="btn sm" data-act="closeProject">关闭</button></div>
          ${!S.contentVersions.length ? '<p class="muted" style="font-size:12px">没有找到文件。</p>' : ''}
          <div class="file-list">${S.contentVersions.map((v) => `<div class="file-item">
            <div class="grow" style="min-width:0"><b style="font-size:12px">${esc(v.name || v.versionNumber || v.id)}</b>
              <div class="muted" style="font-size:10.5px">${esc(v.fileName || '')} ${v.size ? '· ' + fmtSize(v.size) : ''}
                ${Array.isArray(v.gameVersions) ? v.gameVersions.slice(0, 2).join(' ') : (v.gameVersions || '')}</div></div>
            <button class="btn sm primary" data-act="installContentFile" data-version="${esc(v.id)}"
              data-cffile="${v.cfFileId || 0}" data-cfmod="${v.cfId || S.contentProject.cfId || 0}">安装</button>
          </div>`).join('')}</div>
        </div>` : ''}
        ` : ''}
        ${searchable && tab !== 'modpack' ? `<div class="search-row" style="margin-top:12px">
          <input class="input" id="localPath" placeholder="本地 .jar / .zip 文件路径">
          <button class="btn" data-act="installLocalContent">安装本地文件</button>
        </div>` : ''}
      </div>
    </div>
  </div>`;
}

function fmtSize(bytes) {
  const n = Number(bytes) || 0;
  if (n > 1024 * 1024) return (n / 1024 / 1024).toFixed(1) + ' MB';
  if (n > 1024) return Math.round(n / 1024) + ' KB';
  return n + ' B';
}

function fmtNum(n) {
  n = Number(n) || 0;
  if (n >= 1000000) return (n / 1000000).toFixed(1) + 'M';
  if (n >= 1000) return (n / 1000).toFixed(1) + 'k';
  return String(n);
}

function renderPlugins() {
  const store = S.pluginTab === 'store';
  const installed = (S.plugins && S.plugins.items) || [];
  if (S.pluginTab === 'ui') {
    return `<div class="card"><h2>插件界面</h2>
      <button class="btn" data-act="pluginTab" data-tab="manage">返回插件管理</button>
      <button class="btn" data-act="pluginReload">刷新</button>
      ${S.pluginError ? `<p>${esc(S.pluginError)}</p>` : ''}
      ${(S.pluginUi || []).map((item) => item.type === 'page'
        ? `<details class="result"><summary>${esc(item.plugin)} · ${esc(item.title)}</summary>
            <div style="white-space:pre-wrap;overflow-wrap:anywhere">${esc(item.text)}</div></details>`
        : `<div class="result"><b>${esc(item.plugin)}</b> <button class="btn" data-act="pluginUi"
            data-plugin="${esc(item.plugin)}" data-id="${esc(item.id)}">${esc(item.title)}</button></div>`).join('')
        || '<p>没有已注册的插件界面</p>'}</div>`;
  }
  const rows = store ? S.pluginCatalog : installed;
  const button = (label, action, id) => `<button class="btn sm" data-act="pluginManage"
    data-operation="${action}" data-id="${esc(id || '')}" ${S.pluginBusy ? 'disabled' : ''}>${label}</button>`;
  return `<div class="card"><h2>插件</h2><div class="flex">
    <button class="btn" data-act="pluginTab" data-tab="manage">插件管理</button>
    <button class="btn" data-act="pluginTab" data-tab="store">插件商店</button>
    <button class="btn" data-act="pluginTab" data-tab="ui">插件界面</button>
    <button class="btn" data-act="pluginReload" ${S.pluginBusy ? 'disabled' : ''}>刷新</button>
    </div><p class="muted">仅启用可信插件：Python 插件运行独立进程；Java 插件与启动器同 JVM，均不是安全沙箱。</p>
    ${!store && S.plugins && S.plugins.directory ? `<p class="muted">扫描目录：<code>${esc(S.plugins.directory)}</code></p>` : ''}
    ${!store && S.plugins ? button(S.plugins.enabled ? '停用插件系统' : '启动插件系统',
      S.plugins.enabled ? 'system-off' : 'system-on') : ''}
    ${S.pluginBusy ? '<p>处理中…</p>' : ''}
    ${S.pluginError ? `<p>${esc(S.pluginError)}</p>` : ''}
    ${!rows.length && !S.pluginBusy ? `<p>${store ? '插件库扫描失败或暂无条目；可在设置中配置插件库/镜像源后重试。' : '尚未安装插件。可在商店安装，或把插件放入本机插件目录后刷新。'}</p>` : ''}
    ${rows.map((p) => `<div class="result"><b>${esc(p.name)} · ${esc(p.version)} ${p.language === 'java' ? '<span class="muted">[Java]</span>' : '<span class="muted">[Python]</span>'}</b>
      <p>${esc(p.description || '')}</p>
      ${store ? `<p class="muted">${esc(p.repoSource || p.url || '')}</p>${installed.some((entry) => entry.id === p.id)
        ? '已安装' : button('安装（默认禁用）', 'install', p.id)}`
        : `<p>${esc(p.disabled ? '已禁用' : p.state)} ${esc(p.error || '')} · ${esc((p.capabilities || []).join(', '))}</p>
          ${button(p.disabled ? '启用' : '禁用', p.disabled ? 'enable' : 'disable', p.id)} ${button('卸载', 'delete', p.id)}`}
      </div>`).join('')}</div>`;
}

async function loadPlugins(action, id, refreshCatalog) {
  if (S.pluginBusy) return;
  S.pluginBusy = true;
  S.pluginError = '';
  if (S.view === 'plugins') $('#view').innerHTML = renderPlugins();
  try {
    if (action) {
      const result = await api('/api/plugins/manage', { action, id });
      if (result.ok === false) throw new Error(result.message || result.error || '操作失败');
    }
    const installed = await api('/api/plugins');
    if (installed.ok === false) throw new Error(installed.message || '读取插件失败');
    S.plugins = installed;
    if (S.pluginTab === 'ui') {
      const ui = await api('/api/plugins/ui');
      if (ui.ok === false) throw new Error(ui.error || '读取插件界面失败');
      S.pluginUi = ui.items || [];
    }
    if (S.pluginTab === 'store') {
      S.pluginCatalog = [];
      const catalog = await api('/api/plugins/catalog' + (refreshCatalog ? '?refresh=1' : ''));
      if (catalog.ok === false) throw new Error(catalog.message || '读取目录失败');
      S.pluginCatalog = catalog.items || [];
    }
  } catch (error) {
    S.pluginError = error.message;
  } finally {
    S.pluginBusy = false;
    if (S.view === 'plugins') $('#view').innerHTML = renderPlugins();
  }
}

function renderSettings() {
  const st = S.state;
  const cfg = st.settings || {};
  const sources = cfg.sources || [];
  const sourceId = (cfg.source && cfg.source.id) || 'official';
  const options = sources.map((item) => `<option value="${esc(item.id)}"
      ${item.id === sourceId ? 'selected' : ''}>${esc(item.name)}</option>`).join('');
  const row = (title, hint, control) => `<div class="setting-row">
    <div class="setting-label"><b>${title}</b><span>${hint}</span></div>
    <div class="setting-ctl">${control}</div></div>`;
  const check = (key, title, hint) => row(title, hint,
    `<label class="switch"><input type="checkbox" data-setting="${key}" ${cfg[key] ? 'checked' : ''}><i></i></label>`);
  return `<div class="settings-page">
    <div class="section">
      <div class="section-head"><h2>启动设置</h2><span class="muted" style="font-size:12px">修改后立即保存</span></div>
      <div class="card pad">
        ${row('用户内存', `物理内存 ${cfg.totalMemoryMB || '?'} MB；建议 2048–8192 MB`,
          `<input class="input" type="number" min="512" max="${cfg.totalMemoryMB || 65536}" step="256"
            data-setting="memoryMB" value="${cfg.memoryMB || 2048}">`)}
        ${row('Java 路径', '留空表示自动使用启动器自带的 / 系统 Java',
          `<input class="input" type="text" data-setting="javaPath" value="${esc(cfg.javaPath || '')}" placeholder="自动">`)}
        ${row('游戏目录', '已有 .minecraft 的路径；改完会自动重新扫描',
          `<input class="input" type="text" data-setting="gameDir" value="${esc(cfg.gameDir || '')}">`)}
        ${row('版本隔离', '每个版本独立的 mods / 配置 / 存档',
          `<select class="input" data-setting="isolation">
            <option value="version" ${cfg.isolation === 'version' ? 'selected' : ''}>版本隔离</option>
            <option value="full" ${cfg.isolation === 'full' ? 'selected' : ''}>模组隔离（存档共享）</option>
            <option value="off" ${cfg.isolation === 'off' ? 'selected' : ''}>不隔离</option>
          </select>`)}
        ${row('下载源', '官方源慢时换 BMCLAPI 或自动测速',
          `<select class="input" data-setting="source">${options}</select>`)}
        ${row('自定义下载源', '下载源选「自定义」时使用，多个地址用逗号分隔',
          `<input class="input" type="text" data-setting="customSource" value="${esc(cfg.customSource || '')}">`)}
        ${row('下载线程数', '1–16；网络不稳时调小',
          `<input class="input" type="number" min="1" max="16" data-setting="segments" value="${cfg.segments || 4}">`)}
        ${row('默认版本类型', '安装版本列表里优先显示的版本类型',
          `<select class="input" data-setting="versionType">
            <option value="release" ${cfg.versionType !== 'snapshot' ? 'selected' : ''}>正式版</option>
            <option value="snapshot" ${cfg.versionType === 'snapshot' ? 'selected' : ''}>快照</option>
          </select>`)}
        ${check('autoChinese', '自动设为简体中文', '启动前写入 options.txt')}
        ${check('autoTranslate', '自动翻译模组描述', '搜索内容时把英文描述翻译成中文')}
        ${check('strictVerify', '启动前严格校验', '重新计算已存在文件的 SHA-1，慢一些但更稳')}
        ${check('verifyOnLaunch', '每次启动都校验', '关闭后仅在文件缺失时补下')}
        ${check('multiProcess', '允许多开', '同一版本可以启动多个进程')}
        ${check('autoReplaceSource', '下载失败自动换源', '某个文件失败后自动尝试备用源')}
        ${check('hardlinkReuse', '硬链接复用文件', '不同实例共用相同的库文件，节省磁盘')}
        ${check('modSort', '自动整理模组', '按加载器/版本归类 mods 目录')}
        ${check('modTriage', '模组分诊', '启动失败时尝试定位问题模组')}
        ${row('CurseForge API Key', '使用 CurseForge 搜索/下载时必填',
          `<input class="input" type="text" data-setting="curseForgeKey" value="${esc(cfg.curseForgeKey || '')}">`)}
        ${row('CurseForge 地址', '留空使用官方 api.curseforge.com',
          `<input class="input" type="text" data-setting="curseForgeBase" value="${esc(cfg.curseForgeBase || '')}">`)}
      </div>
    </div>
    <div class="section">
      <div class="section-head"><h2>Java 管理</h2>
        <div class="flex gap8"><button class="btn sm" data-act="detectJava">重新探测</button>
          <button class="btn sm" data-act="downloadJava">下载 Java</button></div></div>
      <div class="card pad">
        <div class="list">${S.javaList.map((j) => `<div class="account-row">
          <div class="inst-icon">J</div><div class="grow"><b>Java ${j.major} ${j.x64 ? '64 位' : '32 位'}</b>
            <div class="inst-meta">${esc(j.vendor || '')} · ${esc(j.path)}</div></div>
          <button class="btn sm" data-act="useJava" data-path="${esc(j.path)}">使用</button>
          ${j.downloaded ? `<button class="btn sm danger" data-act="deleteJava" data-major="${j.major}">删除</button>` : ''}</div>`).join('')}
          ${!S.javaList.length ? '<p class="muted" style="font-size:12px">还没有探测到 Java，可点「重新探测」或下载一个。</p>' : ''}
        </div>
      </div>
    </div>
    <div class="section">
      <div class="section-head"><h2>工具</h2></div>
      <div class="card pad">
        <div class="flex gap8 wrap">
          <button class="btn" data-act="openGame">打开游戏目录</button>
          <button class="btn" data-act="openLogs">打开日志目录</button>
          <button class="btn" data-act="openInstances">打开实例目录</button>
          <button class="btn" data-act="importForeign">导入外部实例</button>
          <button class="btn" data-act="refresh">重新扫描版本</button>
          <button class="btn danger" data-act="quit">退出启动器</button>
        </div>
        <p class="muted" style="font-size:11.5px;margin:12px 0 0">
          配置文件：~/.forgotten-melody/mclauncher.cfg · 日志：${esc(st.logFile || '')}
        </p>
      </div>
    </div>
    <div class="section">
      <div class="section-head"><h2>详情</h2><span class="muted" style="font-size:12px">界面来源与许可</span></div>
      <div class="card pad">
        <div class="list">
          <div class="account-row">
            <div class="inst-icon">V</div>
            <div class="grow"><b>Voxel Launcher</b>（就是这个网页界面）
              <div class="inst-meta">界面名称沿用上游项目 Voxel Launcher：它的页面结构、配色与交互是
                这个网页的直接来源（MIT）。业务、下载、安装全部由 launcher-core 提供，
                没有复制它基于 Python Flask 的后端</div>
              <div class="inst-meta">
                <a href="https://gitee.com/flashybow2077/voxel-launcher" target="_blank" rel="noopener">gitee.com/flashybow2077/voxel-launcher</a>
                · <a href="https://github.com/yvwenjiang/forgotten-melody-launcher" target="_blank" rel="noopener">本项目的网页移植版</a>
              </div></div>
          </div>
          <div class="account-row">
            <div class="inst-icon">未</div>
            <div class="grow"><b>未尽之弦 · Unfinished Strings</b>（启动器本体）
              <div class="inst-meta">启动器本体 · LGPL-3.0-or-later ·
                <a href="https://github.com/yvwenjiang/forgotten-melody-launcher" target="_blank" rel="noopener">github.com/yvwenjiang/forgotten-melody-launcher</a>
              </div></div>
            <span class="muted" style="font-size:12px">${esc(st.version || '')}</span>
          </div>
          <div class="account-row">
            <div class="inst-icon">原</div>
            <div class="grow"><b>原版「忘却的旋律启动器」（MineCraft Launcher 5.31）</b>
              <div class="inst-meta">本项目的行为还原对象：正版登录、版本/Forge/OptiFine 管理、
                Java 检测、分段下载、natives 解压、启动命令构造。原作者 mcsky.net；
                图标、皮肤、角标等原版素材版权归原作者，见仓库 NOTICE</div>
              <div class="inst-meta">
                <a href="http://www.mcsky.net" target="_blank" rel="noopener">mcsky.net</a>
                · <a href="https://github.com/yvwenjiang/forgotten-melody-launcher/blob/main/docs/%E9%80%86%E5%90%91%E5%88%86%E6%9E%90%E6%8A%A5%E5%91%8A.md" target="_blank" rel="noopener">逆向分析报告</a>
              </div></div>
          </div>
          <div class="account-row">
            <div class="inst-icon">R</div>
            <div class="grow"><b>终端界面参考 RTML</b>
              <div class="inst-meta">rtml-tui 模块的布局与配色参考该项目（GPL-3.0），纯 Java 重写</div>
              <div class="inst-meta">
                <a href="https://github.com/MEKCCK/RTML" target="_blank" rel="noopener">github.com/MEKCCK/RTML</a>
              </div></div>
          </div>
        </div>
        <p class="muted" style="font-size:11.5px;margin:12px 0 0;line-height:1.6">
          未尽之弦是独立开发的新项目，并非原「忘却的旋律启动器」的官方续作，
          也不代表原作者参与或认可本项目。原版图标/皮肤/横幅版权属原作者，
          说明见仓库 NOTICE。
        </p>
      </div>
    </div>
  </div>`;
}

function renderAccounts() {
  const st = S.state;
  const accounts = st.accounts || [];
  const currentAccount = st.account || {};
  const ms = st.microsoft || {};
  const msPanel = ms.running || ms.error ? `<div class="card pad" style="margin-bottom:12px">
    <b style="font-size:13px">微软正版登录</b>
    ${ms.running ? `<p style="font-size:13px;margin:8px 0">浏览器打开：<a href="${esc(ms.uri || 'https://microsoft.com/link')}"
      target="_blank" rel="noreferrer">${esc(ms.uri || '登录页面')}</a>，输入代码
      <b style="font-size:18px;letter-spacing:2px">${esc(ms.code || '…')}</b></p>
      <p class="muted" style="font-size:12px">${esc(ms.status || '等待授权…')}</p>
      <button class="btn sm danger" data-act="cancelMicrosoft">取消登录</button>` : ''}
    ${ms.error ? `<p class="muted" style="font-size:12px">${esc(ms.error)}</p>` : ''}
  </div>` : '';
  return `<div class="section">
    <div class="section-head"><h2>账号 <span class="count">${accounts.length} 个</span></h2>
      <div class="flex gap8">
        <button class="btn sm" data-act="microsoftLogin">微软正版登录</button>
        <button class="btn sm" data-act="authlibLogin">外置登录</button>
        <button class="btn sm primary" data-act="openAddAccount">＋ 新建离线账号</button>
      </div></div>
    ${msPanel}
    <div class="card pad">
      ${!accounts.length ? '<p class="muted">还没有账号。新建离线账号即可单机游戏，也可以使用微软正版或 authlib 外置登录。</p>' : ''}
      ${accounts.map((account) => `<div class="account-row">
        <div class="inst-icon">${esc((account.name || '?').slice(0, 1).toUpperCase())}</div>
        <div class="grow">
          <b>${esc(account.name)} ${account.type === currentAccount.type && account.name === currentAccount.name ? '<span class="tag green" style="margin-left:6px">当前</span>' : ''}</b>
          <div class="inst-meta">${esc(typeLabel(account.type))}${account.uuid ? ' · ' + esc(account.uuid.slice(0, 8)) : ''}
            ${account.authlibServer ? ' · ' + esc(account.authlibServer) : ''}</div>
        </div>
        <div class="flex gap8">
          <button class="btn sm" data-act="selectAccount"
            data-type="${esc(account.type)}" data-name="${esc(account.name)}">设为当前</button>
          <button class="btn sm danger" data-act="deleteAccount"
            data-type="${esc(account.type)}" data-name="${esc(account.name)}">删除</button>
        </div>
      </div>`).join('')}
    </div>
    <p class="muted" style="font-size:12px;margin-top:12px">
      微软正版登录会在这里显示设备码，授权完成后自动保存账号；外置登录需要填写验证服务器地址。
    </p>
  </div>`;
}

function renderModal() {
  const root = $('#modalRoot');
  if (!S.modal) {
    root.classList.remove('open');
    root.innerHTML = '';
    return;
  }
  root.innerHTML = `<div class="modal-mask" data-act="closeModal"></div>
    <div class="modal" style="max-width:520px">
      <div class="modal-head"><h3>${esc(S.modal.title)}</h3>
        <button class="icon-btn" data-act="closeModal">×</button></div>
      <form id="modalForm"><div class="modal-body">
        ${S.modal.body || ''}
        ${S.modal.hint ? `<p class="muted" style="font-size:12px">${esc(S.modal.hint)}</p>` : ''}
      </div>
      <div class="modal-foot">
        <button type="button" class="btn" data-act="closeModal">取消</button>
        <button type="submit" class="btn primary">${esc(S.modal.action || '确定')}</button>
      </div></form>
    </div>`;
  root.classList.add('open');
  const form = $('#modalForm');
  if (form) {
    form.addEventListener('submit', (event) => { event.preventDefault(); submitModal(); });
    const input = form.querySelector('input,select,textarea');
    if (input) input.focus();
  }
}

function field(name, label, value, type, placeholder) {
  return `<div class="field"><label>${esc(label)}</label>
    <input class="input" data-field="${esc(name)}" type="${type || 'text'}"
      value="${esc(value || '')}" placeholder="${esc(placeholder || '')}"></div>`;
}

function fieldArea(name, label, value, placeholder) {
  return `<div class="field"><label>${esc(label)}</label>
    <textarea class="input" data-field="${esc(name)}" rows="4"
      placeholder="${esc(placeholder || '')}">${esc(value || '')}</textarea></div>`;
}

function modalValues() {
  const out = {};
  document.querySelectorAll('#modalForm [data-field]').forEach((el) => {
    out[el.dataset.field] = el.type === 'checkbox' ? !!el.checked : el.value.trim();
  });
  return out;
}

/* ------------------------------------------------------------------ 数据加载 */

/** 一页多少个：和内核的 limit 上限（50）留出余量，也照顾小窗口。 */
const PAGE_SIZE = 24;

function clearContentSearch() {
  S.contentRequest++;
  S.contentBusy = false;
  S.contentResults = [];
  S.contentMore = false;
  S.contentNote = '';
  S.contentProject = null;
  S.contentVersions = [];
}

function selectContentInstance(id) {
  if (S.selected === id) return;
  S.selected = id;
  clearContentSearch();
  S.mods = [];
  S.files = {};
  S.counts = {};
}

async function updateContentRequest(path, apply, onError) {
  const request = ++S.contentRequest;
  S.contentBusy = true;
  if (S.view === 'content') $('#view').innerHTML = renderContent();
  try {
    const result = await path();
    if (request !== S.contentRequest) return;
    if (result.ok === false) throw new Error(result.message || result.error || '请求失败');
    apply(result.items || []);
  } catch (error) {
    if (request === S.contentRequest) {
      onError(error.message);
      toast(error.message, false);
    }
  } finally {
    if (request === S.contentRequest) {
      S.contentBusy = false;
      if (S.view === 'content') $('#view').innerHTML = renderContent();
    }
  }
}

async function searchContent(offset) {
  return api('/api/content/search?type=' + encodeURIComponent(S.contentTab)
    + '&query=' + encodeURIComponent(S.contentQuery)
    + '&source=' + encodeURIComponent(S.contentSource)
    + '&sort=' + encodeURIComponent(S.contentSort)
    + '&id=' + encodeURIComponent(S.selected)
    + '&offset=' + (offset || 0)
    + '&limit=' + PAGE_SIZE);
}

function describeSearch() {
  const label = S.contentTab === 'modpack' ? '整合包'
    : S.contentTab === 'shader' ? '光影'
    : S.contentTab === 'resourcepack' ? '资源包' : '模组';
  const source = S.contentSource === 'curseforge' ? 'CurseForge' : 'Modrinth';
  const shown = S.contentResults.length;
  const installed = S.contentResults.filter((item) => item.installed).length;
  return `在 ${source} 搜索${label}「${S.contentQuery || '（热门）'}」：已显示 ${shown} 个`
    + (installed ? `，其中 ${installed} 个已安装` : '')
    + (S.contentMore ? '，可以继续加载' : '');
}

async function loadContent() {
  const cur = current();
  if (!cur) return;
  const tab = S.contentTab;
  if (tab === 'mod') {
    const result = await api('/api/mods?id=' + encodeURIComponent(cur.id));
    if (S.selected === cur.id) S.mods = result.items || [];
  } else if (tab !== 'modpack') {
    const result = await api('/api/content/files?id=' + encodeURIComponent(cur.id)
      + '&kind=' + encodeURIComponent(tab));
    if (S.selected === cur.id) S.files[tab] = result.items || [];
  }
  const counts = await api('/api/content/counts?id=' + encodeURIComponent(cur.id));
  if (S.selected !== cur.id || S.contentTab !== tab) return;
  if (counts && counts.ok !== false) S.counts = counts;
  if (S.view === 'content') {
    const view = $('#view');
    if (view) view.innerHTML = renderContent();
  }
}

async function loadLog(lines) {
  const result = await api('/api/log?lines=' + (lines || 12));
  S.log = result.text || '';
  const box = $('#logBox');
  if (box) box.textContent = S.log || '（还没有游戏日志）';
}

async function loadJava(detect) {
  const result = await api('/api/java?detect=' + (detect ? '1' : '0'));
  S.javaList = result.items || [];
  if (S.view === 'settings') {
    const view = $('#view');
    if (view) view.innerHTML = renderSettings();
  }
}

async function loadRemote() {
  const result = await api('/api/versions/remote');
  S.remote = result.items || [];
  toast('已获取 ' + S.remote.length + ' 个版本', result.ok !== false);
  if (S.view === 'versions') render();
}

async function loadLoaderVersions() {
  const mc = ($('#instMc') || {}).value || '';
  const loader = ($('#instLoader') || {}).value || 'vanilla';
  S.installMc = mc;
  if (loader === 'vanilla') {
    S.loaderVersions = [];
    toast('原版不需要加载器版本', true);
    return;
  }
  const result = await api('/api/loader/versions?type=' + encodeURIComponent(loader)
    + '&mc=' + encodeURIComponent(mc));
  S.loaderVersions = result.items || [];
  // 顺带核对「这个加载器到底支持哪些游戏版本」：不支持就别让玩家等下载完才失败。
  let supported = null;
  try {
    const info = await api('/api/loader/info?type=' + encodeURIComponent(loader));
    supported = info.items || [];
    S.loaderMcList = supported;
  } catch (e) {
    supported = null;
  }
  const notSupported = supported && supported.length && mc
    && !supported.some((v) => String(v).toLowerCase() === String(mc).toLowerCase());
  if (notSupported) {
    toast(String(mc) + ' 不被 ' + loaderLabel(loader) + ' 支持（它支持 '
      + supported[0] + ' … ' + supported[supported.length - 1] + '）', false);
  } else {
    toast('加载器版本 ' + S.loaderVersions.length + ' 个', result.ok !== false);
  }
  if (S.view === 'versions') render();
}

/** 切到某个游戏版本时刷新 OptiFine 可选列表（以前 datalist 永远是空的）。 */
async function loadOptifine(mc) {
  if (!mc) {
    S.optifine = [];
    return;
  }
  try {
    const result = await api('/api/optifine?mc=' + encodeURIComponent(mc));
    S.optifine = result.items || [];
  } catch (e) {
    S.optifine = [];
  }
  if (S.view === 'versions') render();
}

function renderTask() {
  const root = $('#taskRoot');
  if (!root) return;
  const st = S.state || {};
  const task = st.task || {};
  const running = st.running || {};
  const bits = [];
  if (task.running) {
    const percent = task.total > 0 ? Math.min(100, Math.round(task.done * 100 / task.total)) : 0;
    bits.push(`<div class="task-float"><div class="flex between center">
      <b style="font-size:12.5px">${esc(task.title || '任务进行中')}</b>
      <button class="btn sm" data-act="cancelTask">取消</button></div>
      <p class="muted" style="font-size:11.5px;margin:6px 0">${esc(task.status || '')}
        ${task.total > 0 ? ' · ' + percent + '%' : ''}</p>
      ${task.total > 0 ? `<div class="progress"><i style="width:${percent}%"></i></div>` : ''}
      <div class="task-log">${esc((task.logs || []).slice(-8).join('\n'))}</div></div>`);
  } else if (task.done && (task.result || task.error)) {
    bits.push(`<div class="task-float"><div class="flex between center">
      <b style="font-size:12.5px">${task.error ? '任务失败' : '任务完成'}</b>
      <button class="btn sm" data-act="dismissTask">关闭</button></div>
      <p style="font-size:11.5px;margin:6px 0;color:${task.error ? 'var(--danger)' : 'var(--text-2)'}">
        ${esc(task.error || task.result || '')}</p>
      ${(task.logs || []).length ? `<div class="task-log">${esc((task.logs || []).slice(-5).join('\n'))}</div>` : ''}</div>`);
  }
  if (!task.running && running.active) {
    bits.push(`<div class="task-float"><div class="flex between center">
      <b style="font-size:12.5px">游戏运行中</b>
      <button class="btn sm danger" data-act="stop">结束游戏</button></div>
      <p class="muted" style="font-size:11.5px;margin:6px 0">${esc(running.id || '')}
        ${running.pid ? ' · PID ' + running.pid : ''}</p></div>`);
  }
  root.innerHTML = bits.join('');
}

/* ------------------------------------------------------------------ 交互 */

async function doAction(name, el) {
  const id = el.dataset.id || S.selected;
  switch (name) {
    case 'pluginTab':
      if (S.pluginBusy) return;
      S.pluginTab = el.dataset.tab;
      await loadPlugins();
      return;
    case 'pluginReload':
      await loadPlugins(null, null, true);
      return;
    case 'pluginUi': {
      if (el.disabled) return;
      el.disabled = true;
      try {
        const response = await api('/api/plugins/ui', { plugin: el.dataset.plugin, id: el.dataset.id });
        toast(response.message || response.error || '已发送给插件', response.ok !== false);
      } catch (error) {
        toast(error.message, false);
      } finally {
        el.disabled = false;
      }
      return;
    }
    case 'pluginManage': {
      const action = el.dataset.operation;
      if (action === 'enable' && !window.confirm('仅启用可信插件。它将以当前用户权限运行。继续？')) return;
      if (action === 'system-on' && !window.confirm('启动插件系统会运行所有已启用插件。继续？')) return;
      if (action === 'delete' && !window.confirm('确定卸载插件 ' + id + '？')) return;
      await loadPlugins(action, el.dataset.id || '');
      return;
    }
    case 'goto':
      S.view = el.dataset.view || 'home';
      S.diagnose = null;
      render();
      return;
    case 'refresh':
      S.busy = true;
      await api('/api/refresh', {});
      S.busy = false;
      await refresh(true);
      toast('已重新扫描', true);
      return;
    case 'launch': {
      // 启动前检查：Java 版本、内存、缺文件这些问题在「点启动之后崩掉」时
      // 玩家根本看不出原因，所以先问一次，把报告原文摆出来。
      let check = null;
      try {
        check = await api('/api/launch/check?id=' + encodeURIComponent(id));
      } catch (e) {
        check = null;
      }
      if (check && check.ok === false && check.error) {
        toast(check.error, false);
        return;
      }
      if (check && (check.hasError || check.hasWarning)) {
        const text = String(check.report || check.summary || '').trim();
        const head = check.hasError ? '这个版本现在启动会失败：' : '启动前有几项需要注意：';
        if (!confirm(head + '\n\n' + text + '\n\n仍然启动吗？')) {
          return;
        }
      }
      S.busy = true;
      const result = await api('/api/launch', { id });
      S.busy = false;
      toast(result.message || result.error || '正在启动', result.ok !== false);
      await refresh(true);
      return;
    }
    case 'stop': {
      const result = await api('/api/stop', { id });
      toast(result.message || '正在结束游戏', result.ok !== false);
      await refresh(true);
      return;
    }
    case 'select':
      selectContentInstance(id);
      await api('/api/select', { id });
      render();
      return;
    case 'goContent':
      selectContentInstance(id);
      await api('/api/select', { id });
      S.view = 'content';
      render();
      return;
    case 'openInstance':
      await api('/api/open', { what: 'instance', id });
      toast('已打开实例目录', true);
      return;
    case 'openGame':
      await api('/api/open', { what: 'game', id });
      toast('已打开游戏目录', true);
      return;
    case 'openLogs':
      await api('/api/open', { what: 'logs', id });
      toast('已打开日志目录', true);
      return;
    case 'openInstances':
      await api('/api/open', { what: 'instances', id });
      toast('已打开实例根目录', true);
      return;
    case 'reloadLog':
      await loadLog(S.view === 'log' ? 400 : 12);
      return;
    case 'diagnose': {
      const result = await api('/api/diagnose?id=' + encodeURIComponent(id));
      S.diagnose = result;
      if (S.view === 'log') render();
      else {
        const box = $('#logBox');
        if (box) box.insertAdjacentHTML('beforebegin', diagnoseHtml());
      }
      toast(result.summary || '诊断完成', true);
      return;
    }
    case 'exportDiagnose': {
      const result = await api('/api/diagnose/export', { id });
      if (result.ok) {
        S.diagnose = Object.assign({}, S.diagnose || {}, {
          exportFile: result.file, exportFiles: result.files,
        });
        render();
        toast('诊断包已导出：' + result.file, true);
      } else {
        toast(result.message || '导出失败', false);
      }
      return;
    }
    case 'contentTab':
      S.contentTab = el.dataset.tab;
      clearContentSearch();
      render();
      return;
    case 'reloadContent':
      selectContentInstance(id);
      await api('/api/select', { id });
      await loadContent();
      return;
    case 'searchContent': {
      const query = ($('#contentQuery') || {}).value || '';
      const source = ($('#contentSource') || {}).value || 'modrinth';
      S.contentQuery = query.trim();
      S.contentSource = source;
      clearContentSearch();
      await updateContentRequest(() => searchContent(0), (items) => {
        S.contentResults = items;
        S.contentMore = items.length >= PAGE_SIZE;
        S.contentNote = describeSearch();
      }, (message) => { S.contentNote = '搜索失败：' + message; });
      return;
    }
    case 'moreContent': {
      if (S.contentBusy || !S.contentMore) return;
      await updateContentRequest(() => searchContent(S.contentResults.length), (items) => {
        S.contentResults = S.contentResults.concat(items);
        S.contentMore = items.length >= PAGE_SIZE;
        S.contentNote = describeSearch();
      }, (message) => { S.contentNote = '加载更多失败，可重试：' + message; });
      return;
    }
    case 'contentFiles': {
      const project = { title: el.dataset.title, id: el.dataset.project,
        cfId: el.dataset.cf, source: el.dataset.source || S.contentSource };
      S.contentProject = project;
      S.contentVersions = [];
      const cur = current();
      await updateContentRequest(() => api('/api/content/versions?source=' + encodeURIComponent(project.source)
        + '&projectId=' + encodeURIComponent(project.id)
        + '&cfId=' + encodeURIComponent(project.cfId || 0)
        + '&loader=' + encodeURIComponent(cur ? cur.loader : '')
        + '&mc=' + encodeURIComponent(cur ? cur.mcVersion : '')
        + '&instance=' + encodeURIComponent(S.selected)), (items) => {
        S.contentVersions = items;
      }, (message) => { S.contentNote = '读取文件列表失败：' + message; });
      return;
    }
    case 'closeProject':
      S.contentRequest++;
      S.contentBusy = false;
      S.contentProject = null;
      S.contentVersions = [];
      render();
      return;
    case 'installContentFile': {
      const project = S.contentProject || {};
      if (S.contentTab === 'modpack') {
        const pack = await api('/api/content/modpack', {
          id: S.selected, source: project.source || S.contentSource, projectId: project.id,
          versionId: el.dataset.version, cfModId: el.dataset.cfmod || project.cfId || 0,
          cfFileId: el.dataset.cffile || 0, title: project.title,
        });
        S.packInstallNote = pack.ok === false ? ('安装失败：' + (pack.message || ''))
          : '已开始安装整合包，完成后会自动切换到该实例。';
        toast(pack.message || '已开始安装整合包', pack.ok !== false);
        await refresh(false);
        if (S.view === 'content') render();
        return;
      }
      const result = await api('/api/content/install', {
        id: S.selected, source: project.source || S.contentSource, type: S.contentTab,
        projectId: project.id, versionId: el.dataset.version,
        cfModId: el.dataset.cfmod || project.cfId || 0, cfFileId: el.dataset.cffile || 0,
        title: project.title,
      });
      toast(result.message || '已开始安装（进度见右下角）', result.ok !== false);
      S.contentNote = '正在下载：进度和日志在右下角；装完会自动刷新已安装列表。';
      await refresh(false);
      setTimeout(loadContent, 1500);
      return;
    }
    case 'installLocalContent': {
      const path = ($('#localPath') || {}).value || '';
      if (!path.trim()) { toast('请填写文件路径', false); return; }
      const result = await api('/api/content/install-local',
        { id: S.selected, path: path.trim(), kind: S.contentTab });
      toast(result.message || '已开始安装', result.ok !== false);
      return;
    }
    case 'installLocalPack': {
      const path = ($('#packPath') || {}).value || '';
      if (!path.trim()) { toast('请填写整合包路径', false); return; }
      const result = await api('/api/content/modpack',
        { id: S.selected, path: path.trim(), title: '本地整合包' });
      toast(result.message || '已开始安装', result.ok !== false);
      return;
    }
    case 'dependencies': {
      const result = await api('/api/content/dependencies', { id });
      toast(result.message || '已开始补全', result.ok !== false);
      return;
    }
    case 'toggleMod': {
      const file = el.dataset.file;
      const result = await api('/api/content/toggle', { id, file });
      toast(result.message || '已切换', result.ok !== false);
      await loadContent();
      await refresh(false);
      return;
    }
    case 'deleteContent': {
      const file = el.dataset.file;
      const world = el.dataset.kind === 'world';
      if (!window.confirm((world ? '归档存档「' : '删除「') + file + '」？'
        + (world ? '文件会保留在实例目录的 .melody-removed-worlds 中。' : '此操作不可撤销。'))) return;
      const result = await api('/api/content/delete', { id, kind: el.dataset.kind, file });
      toast(result.message || '已删除', result.ok !== false);
      await loadContent();
      return;
    }
    case 'selectAccount': {
      const result = await api('/api/account/select',
        { type: el.dataset.type, name: el.dataset.name });
      toast(result.message || '已切换', result.ok !== false);
      await refresh(true);
      return;
    }
    case 'deleteAccount': {
      if (!window.confirm('删除账号「' + el.dataset.name + '」？')) return;
      const result = await api('/api/account/delete',
        { type: el.dataset.type, name: el.dataset.name });
      toast(result.message || '已删除', result.ok !== false);
      await refresh(true);
      return;
    }
    case 'openAddAccount':
      S.modal = {
        title: '新建离线账号', action: '创建',
        body: field('name', '玩家名', S.state.settings && S.state.settings.username, 'text', '2-16 个字符'),
        hint: '离线账号只用于单机/局域网；名字相同的离线账号会复用。',
        submit: async (v) => {
          if (!v.name) { toast('玩家名不能为空', false); return; }
          const result = await api('/api/account/add', { name: v.name });
          toast(result.message || '已创建', result.ok !== false);
          await refresh(true);
        },
      };
      renderModal();
      return;
    case 'authlibLogin':
      S.modal = {
        title: '外置登录（authlib-injector）', action: '登录',
        body: field('server', '验证服务器地址', '', 'url', 'https://example.com/api/yggdrasil')
          + field('username', '用户名', '', 'text', '')
          + field('password', '密码', '', 'password', '只发送给验证服务器'),
        hint: '登录成功后账号会保存在本地；密码不会写入配置文件。',
        submit: async (v) => {
          if (!v.server || !v.username) { toast('请填写服务器和用户名', false); return; }
          toast('正在登录…', true);
          const result = await api('/api/account/authlib', v);
          toast(result.message || '登录完成', result.ok !== false);
          await refresh(true);
        },
      };
      renderModal();
      return;
    case 'microsoftLogin': {
      const result = await api('/api/account/microsoft/start', {});
      toast(result.message || '已开始登录', result.ok !== false);
      S.view = 'account';
      await refresh(true);
      return;
    }
    case 'cancelMicrosoft':
      await api('/api/account/microsoft/cancel', {});
      toast('正在取消登录', true);
      await refresh(true);
      return;
    case 'installVersion': {
      const mc = ($('#instMc') || {}).value || '';
      const loader = ($('#instLoader') || {}).value || 'vanilla';
      const loaderVersion = ($('#instLoaderVersion') || {}).value || '';
      const optifineOn = ($('#instOptifine') || {}).checked || false;
      const optifineVersion = ($('#instOptifineVersion') || {}).value || '';
      if (!mc.trim()) { toast('请填写 Minecraft 版本', false); return; }
      S.installMc = mc.trim();
      S.installLoader = loader;
      S.installLoaderVersion = loaderVersion.trim();
      S.installOptifine = optifineOn;
      S.installOptifineVersion = optifineVersion.trim();
      const body = { mc: mc.trim(), loader: loader, loaderVersion: loaderVersion.trim() };
      if (optifineOn) { body.optifine = true; body.optifineVersion = optifineVersion.trim(); }
      const result = await api('/api/install/version', body);
      toast(result.message || '已开始安装', result.ok !== false);
      await refresh(true);
      return;
    }
    case 'pickRemoteType':
      S.remoteType = el.dataset.value || 'release';
      render();
      return;
    case 'pickMc': {
      S.installMc = el.dataset.value || '';
      // 选完版本立刻查一次加载器版本，省得再点一次
      if ((S.installLoader || 'vanilla') !== 'vanilla') await loadLoaderVersions();
      else render();
      return;
    }
    case 'pickLoaderVersion': {
      S.installLoaderVersion = el.dataset.value || '';
      const input = $('#instLoaderVersion');
      if (input) input.value = S.installLoaderVersion;
      render();
      return;
    }
    case 'pickOptifine': {
      S.installOptifineVersion = el.dataset.value || '';
      S.installOptifine = true;
      const input = $('#instOptifineVersion');
      if (input) input.value = S.installOptifineVersion;
      render();
      return;
    }
    case 'loadRemote':
      await loadRemote();
      return;
    case 'loadLoaderVersions':
      await loadLoaderVersions();
      return;
    case 'verify':
    case 'verifyDeep': {
      const result = await api('/api/install/verify', { id, deep: name === 'verifyDeep' });
      toast(result.message || '已开始校验', result.ok !== false);
      return;
    }
    case 'repair': {
      const result = await api('/api/install/repair', { id, deep: true });
      toast(result.message || '已开始修复', result.ok !== false);
      return;
    }
    case 'deleteVersion': {
      if (!window.confirm('归档版本「' + id + '」？版本会从列表移除，存档不会删除。')) return;
      const result = await api('/api/instance/delete', { id });
      toast(result.message || '已归档', result.ok !== false);
      await refresh(true);
      return;
    }
    case 'rename':
      S.modal = {
        title: '重命名实例', action: '重命名',
        body: field('name', '新名称', id, 'text', '只改显示名，不改版本号'),
        submit: async (v) => {
          if (!v.name) { toast('名称不能为空', false); return; }
          const result = await api('/api/instance/rename', { id, name: v.name });
          toast(result.message || '已开始重命名', result.ok !== false);
          await refresh(false);
        },
      };
      renderModal();
      return;
    case 'instanceSettings': {
      const cfg = await api('/api/instance?id=' + encodeURIComponent(id));
      S.modal = {
        title: '实例设置 · ' + id, action: '保存',
        body: field('javaForVersion', '该实例专用 Java', cfg.javaForVersion, 'text', '留空用全局 Java')
          + field('instancePath', '实例目录', cfg.instancePath, 'text', cfg.activeDir || '')
          + field('jvmArgs', '额外 JVM 参数', cfg.jvmArgs, 'text', '-XX:+UseG1GC')
          + field('gameArgs', '额外游戏参数', cfg.gameArgs, 'text', '--width 1280'),
        submit: async (v) => {
          const result = await api('/api/instance', Object.assign({ id }, v));
          toast(result.message || '已保存', result.ok !== false);
          await refresh(true);
        },
      };
      renderModal();
      return;
    }
    case 'script':
      S.modal = {
        title: '生成启动脚本', action: '生成',
        body: `<div class="field"><label>脚本类型</label><select class="input" data-field="kind">
          <option value="unix">Linux / macOS (.sh)</option>
          <option value="windows">Windows (.bat)</option></select></div>`,
        hint: '脚本会保存到实例目录，使用当前实例设置。',
        submit: async (v) => {
          const result = await api('/api/script', { id, kind: v.kind });
          toast(result.message || '已生成', result.ok !== false);
        },
      };
      renderModal();
      return;
    case 'importForeign':
      S.modal = {
        title: '导入外部实例', action: '导入',
        body: field('dir', '实例目录', '', 'text', '/path/to/.minecraft/versions/1.20.1'),
        hint: '会把该目录登记为实例，并复制 mods / config / resourcepacks / shaderpacks。',
        submit: async (v) => {
          if (!v.dir) { toast('请填写目录', false); return; }
          const first = await api('/api/foreign');
          const found = (first.items || []).find((x) => x.dir === v.dir || x.name === v.dir);
          const target = found ? found.id : v.dir;
          const result = await api('/api/import', { id: target, dir: v.dir });
          toast(result.message || '已开始导入', result.ok !== false);
          await refresh(true);
        },
      };
      renderModal();
      return;
    case 'detectJava':
      await loadJava(true);
      toast('已重新探测 Java', true);
      return;
    case 'useJava': {
      const result = await api('/api/settings', { javaPath: el.dataset.path });
      toast(result.message || '已切换 Java', result.ok !== false);
      await refresh(true);
      return;
    }
    case 'deleteJava': {
      const major = Number(el.dataset.major || 0);
      if (!major) {
        toast('删除 Java 需要主版本号', false);
        return;
      }
      if (!confirm('删除启动器下载的 Java ' + major + '？\n\n系统里自己装的 Java 不受影响。')) {
        return;
      }
      const result = await api('/api/java/delete', { major });
      toast(result.message || result.error || '已删除', result.ok !== false);
      await loadJava(false);
      return;
    }
    case 'downloadJava':
      S.modal = {
        title: '下载 Java 运行时', action: '下载',
        body: field('major', '主版本', '21', 'number', '8 / 17 / 21'),
        hint: '下载到启动器数据目录，完成后可在列表里选择。',
        submit: async (v) => {
          const result = await api('/api/java/download', { major: parseInt(v.major, 10) || 21 });
          toast(result.message || '已开始下载', result.ok !== false);
        },
      };
      renderModal();
      return;
    case 'cancelTask':
      await api('/api/task/cancel', {});
      toast('正在取消任务', true);
      return;
    case 'dismissTask':
      await api('/api/task/clear', {});
      await refresh(false);
      return;
    case 'closeModal':
      closeModal();
      return;
    case 'quit':
      if (!window.confirm('退出启动器？正在运行的游戏不会被结束。')) return;
      await api('/api/quit', {});
      document.body.innerHTML = '<div class="empty-note" style="padding-top:22vh">' +
        '<b>启动器已退出</b><p>可以关闭这个页面了。</p></div>';
      return;
    default:
      return;
  }
}

function closeModal() {
  S.modal = null;
  renderModal();
}

async function submitModal() {
  if (!S.modal) return;
  const modal = S.modal;
  const values = modalValues();
  S.modal = null;
  renderModal();
  if (modal.submit) await modal.submit(values);
}

async function saveSetting(el) {
  const key = el.dataset.setting;
  const body = {};
  if (el.type === 'checkbox') {
    body[key] = !!el.checked;
  } else if (el.type === 'number') {
    body[key] = parseInt(el.value, 10) || 0;
  } else {
    body[key] = el.value;
  }
  const result = await api('/api/settings', body);
  toast(result.message || '已保存', result.ok !== false);
  if (key === 'gameDir' || key === 'memoryMB') {
    await refresh(true);
  } else if (key === 'source' || key === 'customSource') {
    await refresh(true);
  }
}

function bind() {
  document.addEventListener('click', (event) => {
    const view = event.target.closest('[data-view]');
    if (view && !view.dataset.act) {
      S.view = view.dataset.view;
      S.diagnose = null;
      render();
      return;
    }
    const el = event.target.closest('[data-act]');
    if (!el) return;
    if (el.tagName === 'INPUT') return;   // 开关用 change 处理
    doAction(el.dataset.act, el);
  });

  document.addEventListener('change', (event) => {
    const el = event.target;
    if (el.dataset && el.dataset.setting) {
      saveSetting(el);
    } else if (el.dataset && el.dataset.act === 'toggleMod') {
      doAction('toggleMod', el);
    } else if (el.dataset && el.dataset.change === 'loader') {
      loadLoaderVersions();
    } else if (el.id === 'contentSort') {
      S.contentSort = el.value || 'relevance';
      doAction('searchContent', document.body);
    } else if (el.id === 'instMc') {
      S.installMc = el.value;
      loadOptifine(el.value.trim());
    }
  });

  $('#memChip').addEventListener('click', () => {
    S.view = 'settings';
    render();
  });

  document.addEventListener('input', (event) => {
    const id = event.target && event.target.id;
    if (id === 'remoteQuery' || id === 'instMc' || id === 'instLoaderVersion'
        || id === 'instOptifineVersion') {
      if (id === 'remoteQuery') S.remoteQuery = event.target.value;
      // 只重画列表区，避免把输入框本身重建掉（保持焦点和光标位置）
      const row = document.querySelector('.chip-row');
      if (id === 'remoteQuery' && row) {
        const type = S.remoteType || 'release';
        const q = (S.remoteQuery || '').trim().toLowerCase();
        const list = (S.remote || [])
          .filter((v) => type === 'all' || !v.type || v.type === type)
          .filter((v) => !q || String(v.id).toLowerCase().includes(q))
          .slice(0, 60);
        row.innerHTML = list.map((v) => `<button class="tag ${v.id === S.installMc ? 'green sel' : 'grey'} chip-pick"
          data-act="pickMc" data-value="${esc(v.id)}">${esc(v.id)}${v.type === 'snapshot' ? ' · 快照' : ''}</button>`).join('');
      }
    }
  });

  document.addEventListener('keydown', (event) => {
    if (event.key !== 'Enter') return;
    const id = event.target && event.target.id;
    if (id === 'contentQuery') { event.preventDefault(); doAction('searchContent', document.body); }
    if (id === 'localPath' || id === 'packPath') { event.preventDefault(); event.target.blur(); }
    if (id === 'instMc') { event.preventDefault(); loadLoaderVersions(); }
  });
  $('#accChip').addEventListener('click', () => {
    S.view = 'account';
    render();
  });
  $('#exitBtn').addEventListener('click', () => doAction('quit', document.body));
  $('#themeBtn').addEventListener('click', () => {
    const root = document.documentElement;
    const dark = root.dataset.theme === 'dark';
    root.dataset.theme = dark ? 'light' : 'dark';
    localStorage.setItem('voxel-web-theme', root.dataset.theme);
  });
}

/* ------------------------------------------------------------------ 启动 */

window.Voxel = { S, render, refresh, doAction, api };

(async function start() {
  const saved = localStorage.getItem('voxel-web-theme');
  document.documentElement.dataset.theme = saved === 'dark' ? 'dark' : 'light';
  bind();
  await refresh(true);
  setInterval(poll, 2000);
})();
