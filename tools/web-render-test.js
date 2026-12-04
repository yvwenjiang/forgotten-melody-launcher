/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

const fs = require('fs');
const el = { addEventListener() {}, innerHTML: '', textContent: '', classList: { toggle() {} },
             querySelector() { return null; }, value: '' };
global.document = {
  addEventListener() {}, querySelector() { return el; }, querySelectorAll() { return []; },
  documentElement: { dataset: {} }, body: el, activeElement: null,
};
global.localStorage = { getItem() { return null; }, setItem() {} };
global.setInterval = () => 0;
global.fetch = async () => ({ status: 200, text: async () => '{}' });
global.window = { confirm: () => true };
const path = require('path');
const root = path.join(__dirname, '..');
const src = fs.readFileSync(
  path.join(root, 'ui-modules/voxel-web/src/main/resources/web/app.js'), 'utf8');
const harness = src + `
;globalThis.__S = S; globalThis.__render = { renderVersions, renderContent, renderHome, renderSettings };`;
eval(harness);
const S = globalThis.__S;
S.state = {
  instances: [{ id: '1.20.1-forge', mcVersion: '1.20.1', loader: 'forge', mods: 3, javaMajor: 17 }],
  selectedId: '1.20.1-forge', scanSource: 'rust', settings: {}, account: {},
};
S.selected = '1.20.1-forge';
S.remote = [{ id: '1.21.5', type: 'release' }, { id: '21w13a', type: 'snapshot' }];
S.loaderVersions = [{ version: '47.4.10' }];
S.optifine = [{ versionId: 'HD_U_I1', label: 'OptiFine 1.20.1 HD U I1' }];
const versions = globalThis.__render.renderVersions();
const checks = [
  ['版本胶囊', versions.includes('chip-pick')],
  ['正式版/快照筛选', versions.includes('pickRemoteType')],
  ['选中版本回填', versions.includes('1.21.5')],
  ['加载器胶囊', versions.includes('47.4.10')],
  ['OptiFine 胶囊', versions.includes('HD_U_I1')],
];
S.contentTab = 'modpack';
const content = globalThis.__render.renderContent();
checks.push(['整合包搜索框', content.includes('contentQuery')]);
checks.push(['整合包本地安装', content.includes('installLocalPack')]);
checks.push(['整合包说明', content.includes('新实例')]);

// 下载功能：排序、分页、装完提示（四项资源都要能搜到并下载）
S.contentTab = 'shader';
const shaderPage = globalThis.__render.renderContent();
checks.push(['光影页有搜索框', shaderPage.includes('contentQuery')]);
checks.push(['排序下拉', shaderPage.includes('contentSort')]);
checks.push(['排序项含下载量', shaderPage.includes('下载量')]);
S.contentResults = Array.from({ length: 24 }, (_v, i) => ({ id: 'p' + i, title: 'Shader ' + i }));
S.contentMore = true;
S.contentQuery = 'shaders';
const morePage = globalThis.__render.renderContent();
checks.push(['加载更多按钮', morePage.includes('moreContent')]);
checks.push(['显示已加载条数', morePage.includes('已显示 24 个')]);
S.contentResults = [];
S.contentMore = false;
S.contentTab = 'resourcepack';
const packPage = globalThis.__render.renderContent();
checks.push(['资源包页可搜索', packPage.includes('contentQuery')]);
checks.push(['资源包支持本地安装', packPage.includes('installLocalContent')]);
S.contentTab = 'mod';
const modPage = globalThis.__render.renderContent();
checks.push(['模组页有补依赖', modPage.includes('dependencies')]);

// 「已安装」标记：搜索结果里装过的项目要有绿标，按钮改成「换版本 / 重装」
S.contentTab = 'mod';
S.contentQuery = 'sodium';
S.contentResults = [
  { id: 'AANobbMI', slug: 'sodium', title: 'Sodium', installed: true,
    installedFile: 'sodium-fabric-0.5.8.jar', downloads: 1234, source: 'modrinth' },
  { id: 'P7dR8mSH', slug: 'fabric-api', title: 'Fabric API', installed: false,
    downloads: 999, source: 'modrinth' },
];
const marked = globalThis.__render.renderContent();
checks.push(['已安装标记', marked.includes('已安装')]);
checks.push(['标记带文件名提示', marked.includes('sodium-fabric-0.5.8.jar')]);
checks.push(['已安装项按钮改成换版本', marked.includes('换版本 / 重装')]);
checks.push(['未安装项仍是选择文件', marked.includes('选择文件')]);
S.contentResults = [];

// 设置页：详情区块的署名与仓库地址（MIT 署名义务要在分发物里可见），
// 以及 Java 列表的「删除」只对启动器下载过的显示。
S.state = Object.assign({}, S.state, {
  version: '10.0.0', channel: '正式版',
  settings: { sources: [{ id: 'official', name: '官方' }] },
});
S.javaList = [
  { major: 21, path: '/opt/jdk21', vendor: 'Temurin', x64: true, downloaded: true },
  { major: 8, path: '/usr/lib/jvm/java-8', vendor: 'Oracle', x64: true },
];
const settings = globalThis.__render.renderSettings();
checks.push(['详情区块', settings.includes('<h2>详情</h2>')]);
checks.push(['Voxel Launcher 署名', settings.includes('Voxel Launcher')]);
checks.push(['原版启动器出处', settings.includes('MineCraft Launcher 5.31') && settings.includes('mcsky.net')]);
checks.push(['界面名称沿用上游', settings.includes('（就是这个网页界面）')]);
checks.push(['Voxel 仓库链接', settings.includes('gitee.com/flashybow2077/voxel-launcher')]);
checks.push(['本仓库链接', settings.includes('github.com/yvwenjiang/forgotten-melody-launcher')]);
checks.push(['RTML 署名', settings.includes('github.com/MEKCCK/RTML')]);
// 汉字在 JavaFX WebView 里会变方框：页面必须挂上启动器生成的 /fonts.css，
// 并且字体栈末尾要有 @font-face 的族名兜底（拉丁字母仍用系统原生字体）。
const webDir = path.join(__dirname, '..', 'ui-modules/voxel-web/src/main/resources/web');
const html = fs.readFileSync(path.join(webDir, 'index.html'), 'utf8');
const css = fs.readFileSync(path.join(webDir, 'style.css'), 'utf8');
checks.push(['页面挂载 /fonts.css（中文兜底字体）', html.includes('href="/fonts.css"')]);
checks.push(['fonts.css 在 style.css 之前', html.indexOf('/fonts.css') < html.indexOf('/style.css')]);
checks.push(['字体栈含 Melody CJK', css.includes('"Melody CJK"')]);
checks.push(['等宽字体栈也含 Melody CJK', css.includes('Consolas, "Melody CJK", monospace')]);
checks.push(['无继承声明', settings.includes('并非原「忘却的旋律启动器」')]);
checks.push(['Java 删除按钮仅对已下载显示',
  (settings.match(/data-act="deleteJava"/g) || []).length === 1]);

let bad = 0;
for (const [name, ok] of checks) {
  console.log((ok ? '  OK   ' : '  FAIL ') + name);
  if (!ok) bad++;
}
process.exit(bad ? 1 : 0);
