# 忘却的旋律启动器 · Windows 构建脚本（正式分发用）
# 串联：Rust (cargo, MSVC) → Maven (shade/ProGuard/femtojar) → Launch4j
#
# 用法（在 PowerShell 中）：
#   .\scripts\build.ps1                 # 完整流水线（proguard + femtojar）
#   .\scripts\build.ps1 -NoProguard     # 跳过 ProGuard
#   .\scripts\build.ps1 -NoFemtojar     # 跳过 femtojar
#   .\scripts\build.ps1 -SkipLaunch4j   # 不生成 EXE
#
# 前置：已安装 Rust MSVC 工具链（rustup target add x86_64-pc-windows-msvc）、
#       Maven、Launch4j（choco install launch4j）。
param(
    [switch]$NoProguard,
    [switch]$NoFemtojar,
    [switch]$SkipLaunch4j
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$Dist = Join-Path $Root "dist"
$Target = "x86_64-pc-windows-msvc"
New-Item -ItemType Directory -Force -Path $Dist | Out-Null

Write-Host "== [1/4] 构建 Rust 下载核心 (target: $Target) =="
Push-Location (Join-Path $Root "native-rust")
# build-std 用 nightly 重编 std（opt-level=z + panic=abort），DLL 可缩小约 15%。
$nightly = (rustup toolchain list 2>$null) -match "nightly"
$rustSrc = (rustup component list --toolchain nightly 2>$null) -match "rust-src \(installed\)"
if ($nightly -and $rustSrc) {
    Write-Host "     使用 nightly build-std 以缩小体积"
    rustup run nightly cargo build --release --target $Target -Z build-std=std,panic_abort
} else {
    Write-Host "     未安装 nightly + rust-src，使用稳定版构建（体积略大）"
    cargo build --release --target $Target
}
if ($LASTEXITCODE -ne 0) { throw "cargo build 失败" }
Pop-Location
Copy-Item (Join-Path $Root "native-rust/target/$Target/release/mc_download.dll") (Join-Path $Dist "mc_download.dll") -Force
Write-Host "     -> $Dist\mc_download.dll"

Write-Host "== [2/4] 构建 Java (Maven) =="
$profiles = @()
if (-not $NoProguard) { $profiles += "proguard" }
if (-not $NoFemtojar) { $profiles += "femtojar" }
if (-not $NoProguard) {
    $jv = (& java -version 2>&1 | Select-Object -First 1)
    if ($jv -match '"(9|1[0-9]|2[0-9])\.') {
        Write-Warning "ProGuard 需要 JDK 8 的 rt.jar；当前 JDK 9+ 下会失败。请改用 -NoProguard，或在 JDK 8 下执行。"
    }
}
Push-Location (Join-Path $Root "launcher-java")
if ($profiles.Count -gt 0) {
    mvn -q clean package ("-P" + ($profiles -join ","))
} else {
    mvn -q clean package
}
if ($LASTEXITCODE -ne 0) { throw "mvn package 失败" }
Pop-Location
Copy-Item (Join-Path $Root "launcher-java/target/launcher.jar") (Join-Path $Dist "launcher.jar") -Force
Write-Host "     -> $Dist\launcher.jar"

Write-Host "== [3/4] Launch4j 生成 EXE =="
if (-not $SkipLaunch4j) {
    $l4j = Get-Command launch4j -ErrorAction SilentlyContinue
    if ($l4j) {
        Push-Location $Dist
        & launch4j (Join-Path $Root "scripts/launch4j.xml")
        if ($LASTEXITCODE -ne 0) { throw "launch4j 失败" }
        Pop-Location
        Write-Host "     -> $Dist\忘却的旋律.exe"
    } else {
        Write-Warning "未找到 launch4j，跳过 EXE 生成（可 choco install launch4j 后重跑）"
    }
}

Write-Host "== [4/4] 体积校验 =="
$names = @("忘却的旋律.exe", "launcher.jar", "mc_download.dll")
$total = 0
foreach ($n in $names) {
    $f = Join-Path $Dist $n
    if (Test-Path $f) {
        $len = (Get-Item $f).Length
        $total += $len
        "{0,-24} {1,10:N0} B" -f $n, $len
    }
}
"合计                     $total B"
if ($total -gt 1MB) { Write-Warning "超过 1 MB 预算，请按白皮书 6.1 回退" } else { Write-Host "体积在 1 MB 预算内 ✓" }
