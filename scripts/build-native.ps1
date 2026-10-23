# 用 GraalVM native-image 构建「免 Java 运行时」的 Windows 原生启动器。
#
#   前置（缺一不可）：
#     1. GraalVM 21+（自带 native-image）：设置 $env:GRAALVM_HOME
#     2. Visual Studio 2022 生成工具 + "使用 C++ 的桌面开发"（提供 CL.EXE / LINK.EXE）
#     3. JDK 17+ 用于 javac（GraalVM 自带即可）
#
#   用法（在项目根目录的 PowerShell 中）：
#     .\scripts\build-native.ps1
#
#   产物：build\native-out\forgotten-melody-native.exe（目标机器无需安装 Java）
#         native-image 还会在同一目录生成若干 DLL，必须随 EXE 一起分发。
#
# 注意：native-image 不支持交叉编译，必须在 Windows 上执行本脚本。
#       JAR/EXE 的 classes.bin 打包方式不参与原生构建（原生镜像要求构建期确定所有类）。

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$Build = Join-Path $Root "build"
$Classes = Join-Path $Build "native-classes"
$Res = Join-Path $Build "native-resources"
$OutDir = Join-Path $Root "build\native-out"
$Out = Join-Path $OutDir "forgotten-melody-native.exe"

$NativeImage = $null
foreach ($candidate in @(
        (Join-Path $env:GRAALVM_HOME "bin\native-image.cmd"),
        (Join-Path $env:JAVA_HOME "bin\native-image.cmd"))) {
    if ($candidate -and (Test-Path $candidate)) { $NativeImage = $candidate; break }
}
if (-not $NativeImage) {
    $cmd = Get-Command native-image -ErrorAction SilentlyContinue
    if ($cmd) { $NativeImage = $cmd.Source }
}
if (-not $NativeImage) {
    Write-Error "找不到 native-image。请安装 GraalVM 并设置 GRAALVM_HOME。"
    exit 1
}
Write-Host "== native-image: $NativeImage"
& $NativeImage --version | Select-Object -First 2

Write-Host "== 编译 class（普通 class 目录）"
Remove-Item -Recurse -Force $Classes, $Res -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $Classes, $Res | Out-Null
$sources = Get-ChildItem -Recurse -Filter *.java (Join-Path $Root "launcher-java\src\main\java") |
    ForEach-Object { $_.FullName }
& javac --release 17 -g:none -encoding UTF-8 -d $Classes $sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Copy-Item (Join-Path $Root "launcher-java\src\main\resources\*") $Res -Force

Write-Host "== 准备内嵌原生下载库"
New-Item -ItemType Directory -Force -Path (Join-Path $Res "native") | Out-Null
$dll = Join-Path $Build "native-windows\mc_download.dll"
if (-not (Test-Path $dll)) { $dll = Join-Path $Root "dist\windows\mc_download.dll" }
if (Test-Path $dll) {
    Copy-Item $dll (Join-Path $Res "native\mc_download.dll") -Force
    Write-Host ("     mc_download.dll " + (Get-Item $dll).Length + " B")
} else {
    Write-Warning "未找到 mc_download.dll（原生下载会回退到纯 Java 链路）"
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
Write-Host "== native-image 构建（几分钟）"
& $NativeImage `
    --no-fallback -O1 `
    -H:+AddAllCharsets `
    -H:+UnlockExperimentalVMOptions `
    -H:EnableURLProtocols=http,https `
    -H:+ReportExceptionStackTraces `
    -H:ConfigurationFileDirectories="$Root\scripts\native-image" `
    -H:IncludeResources='bgskin\.jpg|mclauncher\.png|native/.*' `
    -cp "$Classes;$Res" `
    com.forgottenmelody.Main `
    -o "$Out"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$size = (Get-Item $Out).Length
Write-Host ("     -> $Out（$size B / " + [math]::Round($size / 1MB) + " MB）")
Write-Host "提示：目标机器无需安装 Java；原生下载库已内嵌，首次运行释放到 %USERPROFILE%\.forgotten-melody\cache\native。"
