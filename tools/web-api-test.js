/*
 * 未尽之弦 · 网页界面 ↔ 后端接口对齐自检 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 为什么需要这个：网页界面（app.js）和 Java 侧路由（WebServer.java）是两份
 * 各自演进的代码，最容易出现的不是「报错」，而是**静默失配**——
 *   · 页面调了一个后端根本没有的接口 → 点了没反应，控制台里才有 404；
 *   · 后端加了接口但页面没接 → 功能做了玩家看不到。
 * 这里做静态双向比对，node 就能跑，不需要起服务、不需要浏览器。
 *
 *   node tools/web-api-test.js
 *
 * 退出码：0 全过；1 有失败。
 */
const fs = require('fs');
const path = require('path');

const root = path.join(__dirname, '..');
const appJs = path.join(root, 'ui-modules/voxel-web/src/main/resources/web/app.js');
const serverJava = path.join(
  root, 'ui-modules/voxel-web/src/main/java/com/forgottenmelody/ui/voxel/WebServer.java');

let failed = 0;
function check(ok, label, detail) {
  if (ok) {
    console.log('  ✓ ' + label);
  } else {
    failed++;
    console.log('  ✗ ' + label + (detail ? '  → ' + detail : ''));
  }
}

const js = fs.readFileSync(appJs, 'utf8');
const java = fs.readFileSync(serverJava, 'utf8');

// 页面用到的接口：api('/api/xxx') 或 api(`/api/xxx`)
const used = new Set();
for (const m of js.matchAll(/api\(\s*[`'"](\/api\/[a-z0-9/_-]+)/gi)) {
  used.add(m[1]);
}

// 后端注册的路由：equals("/api/xxx") 与 startsWith("/api/xxx")
const served = new Set();
for (const m of java.matchAll(/"(\/api\/[a-z0-9/_-]+)"\.equals\(path\)/g)) {
  served.add(m[1]);
}
for (const m of java.matchAll(/path\.startsWith\("(\/api\/[a-z0-9/_-]+)"\)/g)) {
  served.add(m[1]);
}

console.log('网页界面接口对齐：页面 ' + used.size + ' 个，后端 ' + served.size + ' 个\n');

// 1) 页面调用的接口，后端必须真的注册了（前缀路由也算）
const missing = [];
for (const u of used) {
  let hit = served.has(u);
  if (!hit) {
    for (const s of served) {
      if (s.endsWith('/') ? u.startsWith(s) : u === s) {
        hit = true;
        break;
      }
    }
  }
  if (!hit) missing.push(u);
}
check(missing.length === 0, '页面调用的接口后端都有',
  missing.length ? '缺少 ' + missing.join(', ') : '');

// 2) 后端注册的接口，页面应当至少用到一次（否则就是「做了没人用」）
const unused = [...served].filter((s) => {
  for (const u of used) {
    if (u === s || u.startsWith(s)) return false;
  }
  return true;
});
check(unused.length === 0, '后端接口都被界面用到',
  unused.length ? '未使用 ' + unused.join(', ') : '');

// 3) 界面里必须能看到「界面来源」与仓库地址（MIT 署名义务 + 玩家知情）
check(js.includes('Voxel Launcher'), '详情里写明界面风格来源');
check(js.includes('gitee.com/flashybow2077/voxel-launcher'), '详情里给出界面来源仓库');
check(js.includes('github.com/yvwenjiang/forgotten-melody-launcher'), '详情里给出本仓库');
check(js.includes('并非原「忘却的旋律启动器」') || js.includes('并非原'),
  '详情里写明与原项目无继承关系');

console.log('');
if (failed) {
  console.log('结果：失败 ' + failed + ' 项');
  process.exit(1);
}
console.log('结果：全部通过 ✓');
