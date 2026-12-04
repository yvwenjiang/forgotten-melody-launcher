/*
 * 忘却的旋律启动器重制版 · voxel-web 前端渲染自检 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 这里不跑浏览器：给 app.js 喂一套最小 DOM/网络桩，直接调用两个渲染函数，
 * 检查「下载游戏版本」与「内容管理（整合包）」两页真的渲染出了新控件。
 * 这样纯 JS 里的模板拼错（漏变量、少括号）在 CI 里就能发现，
 * 而不是等到打开网页才白屏。
 *
 *   node tools/web-render-test.js      # 需要 node；没有就跳过
 *
 * 退出码：0 全过；1 有失败。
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
