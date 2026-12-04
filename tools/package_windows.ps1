param([string]$Version = "1.0.0-rc.5")
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
$app = Join-Path $root "desktopApp/build/compose/binaries/main/app/Voryve"
if (-not (Test-Path -LiteralPath (Join-Path $app "Voryve.exe"))) { throw "Build the complete app image first." }
python (Join-Path $PSScriptRoot "trim_windows_bundle.py") $app --report (Join-Path $root "build/windows-size-report.json")
if ($LASTEXITCODE -ne 0) { throw "Windows trimming failed." }
$instructions = @"
Voryve $Version

Extract this entire ZIP first. Run Voryve/Voryve.exe.
Keep app and runtime alongside Voryve.exe. Running the EXE directly inside an archive manager can omit video support.
Music, YouTube, Shorts and Reels use the same application. Video downloads are MP4 with sound, up to 720p.
Saved videos: Videos/Voryve. Downloaded lyrics: alongside music as .lrc.
The source and upstream credits are available at https://github.com/lowshot31/quietscroll-music.
"@
$stage = Join-Path $root "build/windows-package"
New-Item -ItemType Directory -Force $stage | Out-Null
$readme = Join-Path $stage "READ-ME-FIRST.txt"
Set-Content -LiteralPath $readme -Value $instructions -Encoding utf8
New-Item -ItemType Directory -Force (Join-Path $root "dist") | Out-Null
$output = Join-Path $root "dist/Voryve-$Version-Windows.zip"
Compress-Archive -LiteralPath $app,$readme -DestinationPath $output -Force
python (Join-Path $PSScriptRoot "verify_distribution.py") windows $output
if ($LASTEXITCODE -ne 0) { throw "Distribution verification failed." }
