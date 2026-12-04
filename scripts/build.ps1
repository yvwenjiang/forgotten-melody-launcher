# 忘却的旋律启动器 · Windows 构建脚本（正式分发）
#
# 用法（PowerShell）：
#   .\scripts\build.ps1                 # Rust → Maven → 单文件 EXE
#   .\scripts\build.ps1 -NoExe          # 只出 JAR（不出 EXE）
#   .\scripts\build.ps1 -NoProguard     # 跳过 ProGuard
#   .\scripts\build.ps1 -NoFemtojar     # 跳过 femtojar
#
# 前置：Rust + x86_64-pc-windows-msvc；Maven；
#       Launch4j 资源放到 build/launch4j/（可在 Git Bash 里跑 scripts/get-launch4j.sh）
param(
    [switch]$NoProguard,
    [switch]$NoFemtojar,
    [switch]$NoExe
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$Dist = Join-Path $Root "dist"
$Build = Join-Path $Root "build"
$Target = "x86_64-pc-windows-msvc"
New-Item -ItemType Directory -Force -Path $Dist, "$Dist/windows", "$Dist/linux", $Build | Out-Null

Write-Host "== [1/5] 构建 Rust 下载核心 (target: $Target) =="
Push-Location (Join-Path $Root "native-rust")
$nightly = (rustup toolchain list 2>$null) -match "nightly"
$rustSrc = (rustup component list --toolchain nightly 2>$null) -match "rust-src.*(installed)"
if ($nightly -and $rustSrc) {
    Write-Host "     使用 nightly build-std 以缩小体积"
    rustup run nightly cargo build --release --target $Target -Z build-std=std,panic_abort
} else {
    Write-Host "     未安装 nightly + rust-src，使用稳定版构建（体积略大）"
    cargo build --release --target $Target
}
if ($LASTEXITCODE -ne 0) { throw "cargo build 失败" }
Pop-Location
$winNative = Join-Path $Build "native-windows"
New-Item -ItemType Directory -Force -Path $winNative | Out-Null
Copy-Item (Join-Path $Root "native-rust/target/$Target/release/mc_download.dll") (Join-Path $winNative "mc_download.dll") -Force
Write-Host "     -> build\\native-windows\\mc_download.dll"

Write-Host "== [2/5] 构建 Java (Maven) =="
$profiles = @()
if (-not $NoProguard) { $profiles += "proguard" }
if (-not $NoFemtojar) { $profiles += "femtojar" }
Push-Location (Join-Path $Root "launcher-java")
if ($profiles.Count -gt 0) {
    mvn -q clean package ("-P" + ($profiles -join ","))
} else {
    mvn -q clean package
}
if ($LASTEXITCODE -ne 0) { throw "mvn package 失败" }
Pop-Location
# 两个模块各出一个 JAR：业务（core）+ 界面（ui）。ui 是 shade 后的合并包。
Copy-Item (Join-Path $Root "launcher-java/core/target/launcher-core.jar") (Join-Path $Dist "linux/launcher-core.jar") -Force
Copy-Item (Join-Path $Root "launcher-java/ui/target/launcher-ui.jar") (Join-Path $Dist "linux/launcher-ui.jar") -Force
Copy-Item (Join-Path $Root "launcher-java/ui/target/launcher-ui.jar") (Join-Path $Dist "linux/launcher.jar") -Force
Write-Host "     -> dist\\linux\\launcher-core.jar"
Write-Host "     -> dist\\linux\\launcher-ui.jar"

Write-Host "== [3/5] 打包单文件 EXE（JAR + DLL 内嵌） =="
if (-not $NoExe) {
    python3 (Join-Path $Root "scripts/packjar.py") (Join-Path $Root "launcher-java/ui/target/classes") `
        (Join-Path $Root "launcher-java/ui/src/main/resources") (Join-Path $Build "launcher.exe.jar") `
        "--blob=both" "--native=$(Join-Path $winNative 'mc_download.dll')"
    # EXE 图标直接取仓库里的原版素材（不再有加密容器这一层）
    $exeIcon = Join-Path $Root "assets/unfinished-strings.ico"
    $l4j = Join-Path $Build "launch4j"
    if (-not (Test-Path (Join-Path $l4j "launch4j.jar"))) {
        Write-Warning "未找到 Launch4j：先在 Git Bash / WSL 运行 scripts/get-launch4j.sh，"
        Write-Warning "或下载 Launch4j 3.50 解压到 build/launch4j/（保留 head/ bin/ w32api/）"
    } else {
        $template = Get-Content (Join-Path $Root "scripts/launch4j-single.xml") -Raw
        $config = $template.
            Replace("<jar>launcher.exe.jar</jar>", "<jar>$(Join-Path $Build 'launcher.exe.jar')</jar>").
            Replace("<outfile>忘却的旋律.exe</outfile>", "<outfile>$(Join-Path $Dist 'windows/忘却的旋律.exe')</outfile>").
            Replace("<icon>build/mclauncher.ico</icon>", "<icon>$exeIcon</icon>")
        # Windows 高 DPI：EXE 里必须有 dpiAware 清单，否则 125%/150% 下界面被位图拉伸（糊）
        $exeXml = (Get-Content $l4jXml -Raw).
            Replace("<manifest>build/launcher.manifest</manifest>",
                    "<manifest>" + (Join-Path $Root "scripts/launcher.manifest") + "</manifest>")
        $cfgPath = Join-Path $Build "launch4j-single.xml"
        Set-Content -Path $cfgPath -Value $config -Encoding UTF8
        $cp = "$l4j/launch4j.jar;$l4j/launch4j-core.jar;$l4j/lib/xstream.jar;$l4j/lib/xmlpull.jar;$l4j/lib/kxml2.jar"
        java -cp $cp net.sf.launch4j.Main $cfgPath
        if ($LASTEXITCODE -ne 0) { throw "Launch4j 失败" }
        Write-Host "     -> dist\\windows\\忘却的旋律.exe"
    }
}

Write-Host "== [4/5] 体积校验 =="
$names = @("windows/忘却的旋律.exe")
$total = 0
foreach ($n in $names) {
    $f = Join-Path $Dist $n
    if (Test-Path $f) {
        $len = (Get-Item $f).Length
        $total += $len
        "{0,-32} {1,10:N0} B" -f $n, $len
    }
}
"单文件 EXE 合计              $total B"
if ($total -gt 1MB) { Write-Warning "超过 1 MB 预算" } else { Write-Host "体积在 1 MB 预算内 ✓" }

Write-Host "== [5/5] 完成 =="
Write-Host "分发：dist\\windows\\忘却的旋律.exe（单文件）"
