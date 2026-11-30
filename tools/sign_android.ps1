param(
    [Parameter(Mandatory)][string]$UnsignedApk,
    [Parameter(Mandatory)][string]$OutputApk,
    [Parameter(Mandatory)][string]$AndroidSdk,
    [Parameter(Mandatory)][string]$KeyStore,
    [string]$KeyAlias = "androiddebugkey"
)
$ErrorActionPreference = "Stop"
$inputFile = (Resolve-Path -LiteralPath $UnsignedApk).Path
$outputFile = [System.IO.Path]::GetFullPath($OutputApk)
if ($inputFile -eq $outputFile) { throw "Use a separate signed output file." }
$keyFile = (Resolve-Path -LiteralPath $KeyStore).Path
$buildTools = Get-ChildItem -LiteralPath (Join-Path $AndroidSdk "build-tools") -Directory |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (-not $buildTools) { throw "Android build tools are missing." }
if (-not $env:QUIETSCROLL_APK_STORE_PASSWORD -or -not $env:QUIETSCROLL_APK_KEY_PASSWORD) {
    throw "Set QUIETSCROLL_APK_STORE_PASSWORD and QUIETSCROLL_APK_KEY_PASSWORD locally."
}
New-Item -ItemType Directory -Force ([System.IO.Path]::GetDirectoryName($outputFile)) | Out-Null
& (Join-Path $buildTools.FullName "zipalign.exe") -P 16 -f 4 $inputFile $outputFile
if ($LASTEXITCODE -ne 0) { throw "ZIP alignment failed." }
& (Join-Path $buildTools.FullName "apksigner.bat") sign --ks $keyFile --ks-key-alias $KeyAlias --ks-pass env:QUIETSCROLL_APK_STORE_PASSWORD --key-pass env:QUIETSCROLL_APK_KEY_PASSWORD $outputFile
if ($LASTEXITCODE -ne 0) { throw "APK signing failed." }
& (Join-Path $buildTools.FullName "apksigner.bat") verify --print-certs $outputFile
if ($LASTEXITCODE -ne 0) { throw "APK signature verification failed." }
Get-FileHash -Algorithm SHA256 -LiteralPath $outputFile
