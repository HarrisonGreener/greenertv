# Makes a Greener TV update: builds the app without keys.js (it uses the shared keys in sharedkeys.js) and writes the "update" folder
# (aurora.apk + version.json). Commit and push that folder to GitHub; every Fire TV running Greener TV
# offers the new version within a day, or straight away from Settings > Greener TV Updates.
#
#   .\publish-update.ps1 -VersionCode 61 -VersionName 4.7 -Notes "What's new, in a sentence or two."
#
# VersionCode must be higher than the last one published. Keep %USERPROFILE%\Android\aurora-debug.keystore
# safe (back it up): updates only install if they're signed with that same key.
param([Parameter(Mandatory)][int]$VersionCode, [Parameter(Mandatory)][string]$VersionName, [string]$Notes = "Improvements and fixes.")
$ErrorActionPreference = "Stop"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$keys = Join-Path $here "assets\keys.js"
$aside = Join-Path $env:TEMP "greener-tv-keys.js"
# The update is public, so keys.js stays out of it: the Fire TV keeps the keys from its first (private) install.
if (Test-Path $keys) { Move-Item $keys $aside -Force }
try {
    & "$here\build.ps1" -VersionCode $VersionCode -VersionName $VersionName
} finally {
    if (Test-Path $aside) { Move-Item $aside $keys -Force }
}
$out = Join-Path $here "update"
New-Item -ItemType Directory -Force $out | Out-Null
Copy-Item "$here\aurora.apk" "$out\aurora.apk" -Force
$sha = (Get-FileHash "$out\aurora.apk" -Algorithm SHA256).Hash.ToLower()
$json = [ordered]@{ versionCode = $VersionCode; versionName = $VersionName; apk = "aurora.apk"; notes = $Notes; sha256 = $sha } | ConvertTo-Json
[IO.File]::WriteAllText("$out\version.json", $json, (New-Object Text.UTF8Encoding $false))
Write-Host "Update $VersionName ($VersionCode) is in $out (without keys.js). Commit and push it to GitHub."
