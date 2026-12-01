param([Parameter(Mandatory)][string]$File)
$ErrorActionPreference = "Stop"
$path = (Resolve-Path -LiteralPath $File).Path
$installer = New-Object -ComObject WindowsInstaller.Installer
$database = $installer.OpenDatabase($path, 0)
$view = $database.OpenView("SELECT FileName, FileSize FROM File")
$view.Execute()
$files = @()
while ($record = $view.Fetch()) {
    $files += [pscustomobject]@{ name = $record.StringData(1).Split('|')[-1]; bytes = $record.IntegerData(2) }
}
$view.Close()
foreach ($name in @("Voryve.exe", "QuietScrollVideo.exe", "java.dll", "player-core.js", "site-adapters.js")) {
    if (-not ($files | Where-Object { $_.name -eq $name })) { throw "Missing installer file: $name" }
}
$report = [ordered]@{
    file = (Split-Path $path -Leaf)
    platform = "windows-installer"
    bytes = (Get-Item -LiteralPath $path).Length
    sha256 = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    packageVerified = $true
    installedFiles = $files.Count
    authentiCode = (Get-AuthenticodeSignature -LiteralPath $path).Status.ToString()
    physicalDeviceVerified = $false
}
$report | ConvertTo-Json | Set-Content -LiteralPath ($path + ".verification.json") -Encoding utf8
$report | ConvertTo-Json -Compress
