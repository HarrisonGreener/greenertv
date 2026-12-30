# Puts the Greener TV key service on your own Cloudflare account. Run it once; run it again after changing a key.
# You sign in to Cloudflare yourself. Your keys go from assets\keys.js straight to your Cloudflare account.
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$assets = Join-Path (Split-Path -Parent $here) "assets"
Set-Location $here
$keysFile = Join-Path $assets "keys.js"
if (-not (Test-Path $keysFile)) { throw "assets\keys.js is missing: that's where your keys are read from." }
$text = [IO.File]::ReadAllText($keysFile)
function Read-Key($name) { if ($text -match "\b$name\s*:\s*['""]([^'""]+)['""]") { $Matches[1] } else { throw "No $name key in assets\keys.js" } }
$tmdb = Read-Key "tmdb"; $gemini = Read-Key "gemini"

Write-Host "`n1. Sign in to Cloudflare. Copy the address below into Chrome and approve it." -ForegroundColor Green
npx.cmd --yes wrangler@4 login --browser=false; if ($LASTEXITCODE) { throw "The sign-in didn't finish. Nothing was changed." }
Write-Host "`n2. Putting the service online. If it asks for a workers.dev name, choose anything you like." -ForegroundColor Green
npx.cmd --yes wrangler@4 deploy; if ($LASTEXITCODE) { throw "The service didn't go online (see above)." }
Write-Host "`n3. Saving your keys in your Cloudflare account." -ForegroundColor Green
$tmdb | npx.cmd --yes wrangler@4 secret put TMDB_KEY; if ($LASTEXITCODE) { throw "Couldn't save the TMDB key." }
$gemini | npx.cmd --yes wrangler@4 secret put GEMINI_KEY; if ($LASTEXITCODE) { throw "Couldn't save the Gemini key." }
$out = npx.cmd --yes wrangler@4 deploy | Out-String
if ($out -notmatch "https://[a-z0-9.-]+\.workers\.dev") { throw "It's online, but its address wasn't shown:`n$out" }
$address = $Matches[0]
$js = "/* The Greener TV key service (see service/). This address isn't secret: the keys stay on the service. */`nwindow.GREENER_SERVICE = '$address';`n"
[IO.File]::WriteAllText((Join-Path $assets "service.js"), $js)
Write-Host "`nDone. The service is at $address and Greener TV now knows about it. Tell Claude it's finished." -ForegroundColor Green
