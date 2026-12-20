# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者

# Run on a native Windows JDK (9+) with an NTFS checkout. The test itself
# creates its game data under build/ and requires mklink /J to succeed.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
try {
    $null = New-Item -ItemType Directory -Force -Path 'build'
    $out = Join-Path $root ('build\windows-save-test-' + [Guid]::NewGuid().ToString('N'))
    $null = New-Item -ItemType Directory -Path $out
    $sources = @(Get-ChildItem -LiteralPath 'launcher-java/core/src/main/java' -Filter '*.java' -Recurse | ForEach-Object {
        '"' + $_.FullName.Replace('\', '/') + '"'
    })
    $sources += '"' + (Join-Path $root 'tools/ReuseSafetyTest.java').Replace('\', '/') + '"'
    $argFile = Join-Path $out 'sources.txt'
    # Use ASCII relative filenames when possible; javac reads @files with its default charset.
    $prefix = $root.Replace('\', '/') + '/'
    $sources = @($sources | ForEach-Object { $_.Replace('"' + $prefix, '"') })
    [IO.File]::WriteAllLines($argFile, [string[]]$sources, [Text.UTF8Encoding]::new($false))
    & javac --release 8 -encoding UTF-8 -d $out "@$argFile"
    if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }
    & java -cp $out com.forgottenmelody.mc.ReuseSafetyTest
    if ($LASTEXITCODE -ne 0) { throw "Save safety regression failed ($LASTEXITCODE)" }
} finally {
    Pop-Location
}
