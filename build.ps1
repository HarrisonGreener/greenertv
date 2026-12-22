# Builds Aurora for Fire TV (aurora.apk) without Android Studio.
# Needs: Java 17 and the Android SDK (build-tools 34, platform android-30) under %USERPROFILE%\Android.
param([string]$Sdk = "$env:USERPROFILE\Android\sdk", [string]$Jdk = "$env:USERPROFILE\Android\jdk17", [int]$VersionCode = 1, [string]$VersionName = "1.0")
$ErrorActionPreference = 'Continue'   # the tools print notes on stderr; failures are caught by exit code
$here = $PSScriptRoot
$bt = "$Sdk\build-tools\34.0.0"; $jar = "$Sdk\platforms\android-30\android.jar"
$env:JAVA_HOME = $Jdk; $env:Path = "$Jdk\bin;$env:Path"
$out = "$here\build"; if (Test-Path -LiteralPath $out) { cmd /c rmdir /s /q "$out" }
New-Item -ItemType Directory -Force "$out\gen", "$out\classes", "$out\dex" | Out-Null

function Invoke-Step($what, [scriptblock]$cmd) { Write-Host "== $what"; & $cmd; if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" } }

Invoke-Step "Compile resources" { & "$bt\aapt2.exe" compile --dir "$here\res" -o "$out\res.zip" }
Invoke-Step "Link resources and assets" { & "$bt\aapt2.exe" link -o "$out\base.apk" -I $jar --manifest "$here\AndroidManifest.xml" -A "$here\assets" --java "$out\gen" --min-sdk-version 22 --target-sdk-version 30 --version-code $VersionCode --version-name $VersionName --replace-version "$out\res.zip" }
$src = @(Get-ChildItem "$here\src" -Recurse -Filter *.java | ForEach-Object FullName) + @(Get-ChildItem "$out\gen" -Recurse -Filter *.java | ForEach-Object FullName)
# Libraries in libs\ (androidx.webkit: runs Aurora's remote navigation inside players from other sites).
$libs = @(Get-ChildItem "$here\libs" -Filter *.jar -ErrorAction SilentlyContinue | ForEach-Object FullName)
Invoke-Step "Compile Java" { & javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -classpath (@($jar) + $libs -join ';') -d "$out\classes" @src }
# One jar instead of a long list of .class files: d8.bat runs through cmd, which caps a command line at 8191 characters.
Invoke-Step "Pack classes" { & jar cf "$out\classes.jar" -C "$out\classes" . }
Invoke-Step "Convert to Android bytecode" { & "$bt\d8.bat" --release --min-api 22 --lib $jar --output "$out\dex" "$out\classes.jar" @libs }

Write-Host "== Package"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$out\base.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", "classes.dex") | Out-Null
# aapt2 on Windows names assets in subfolders with a backslash (assets/fonts\x.ttf), which Android can't find: use /.
foreach ($e in @($zip.Entries | Where-Object { $_.FullName -match '\\' })) {
  $name = $e.FullName -replace '\\', '/'; $ms = New-Object System.IO.MemoryStream
  $in = $e.Open(); $in.CopyTo($ms); $in.Dispose(); $e.Delete()
  $n = $zip.CreateEntry($name); $o = $n.Open(); $ms.Position = 0; $ms.CopyTo($o); $o.Dispose()
}
$zip.Dispose()
Invoke-Step "Align" { & "$bt\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk" }

# Same signing key every build, so the stick accepts updates over the installed app.
$ks = "$env:USERPROFILE\Android\aurora-debug.keystore"
if (-not (Test-Path $ks)) {
  Invoke-Step "Create signing key" { & keytool -genkeypair -keystore $ks -storepass android -keypass android -alias aurora -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Aurora" }
}
Invoke-Step "Sign" { & "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --ks-key-alias aurora --out "$here\aurora.apk" "$out\aligned.apk" }
Invoke-Step "Verify" { & "$bt\apksigner.bat" verify "$here\aurora.apk" }
Write-Host ("Built {0} ({1:N1} MB)" -f "$here\aurora.apk", ((Get-Item "$here\aurora.apk").Length / 1MB))
