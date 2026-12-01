# Builds everything Tomcat 11 needs into infra\tomcat\out (see build-tomcat.sh).
#   .\build-tomcat.ps1             build all
#   .\build-tomcat.ps1 -SkipTests  skip the Java tests
param([switch]$SkipTests)
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$repo = (Resolve-Path "$here\..\..").Path
$out = Join-Path $here 'out'
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Path $out | Out-Null

Write-Host '== Services'
Push-Location "$repo\Java"
$mvnArgs = @('-B', '-q', '-Ptomcat', 'package')
if ($SkipTests) { $mvnArgs += @('-DskipTests', '-DskipITs') }
& mvn @mvnArgs
if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
Pop-Location
foreach ($s in 'master-data', 'purchase', 'inventory-sales', 'finance-reporting') {
  Copy-Item "$repo\Java\services\$s-service\target\$s.war" "$out\$s.war"
}

Write-Host '== Web app'
Push-Location "$repo\Angular"
& npx ng build shell; if ($LASTEXITCODE -ne 0) { throw 'Shell build failed' }
& npx ng build pos; if ($LASTEXITCODE -ne 0) { throw 'POS build failed' }
Pop-Location
$root = Join-Path $out 'ROOT'
New-Item -ItemType Directory -Path "$root\remotes\pos" | Out-Null
Copy-Item -Recurse "$repo\Angular\dist\shell\browser\*" $root
Copy-Item -Recurse "$repo\Angular\dist\pos\browser\*" "$root\remotes\pos"
Copy-Item -Recurse "$here\root\*" $root -Force
Set-Content -Encoding utf8 "$root\federation.manifest.json" "{`n  `"pos`": `"/remotes/pos/remoteEntry.json`"`n}"
Set-Content -Encoding utf8 "$root\config.json" "{`n  `"apiBaseUrl`": `"/api`",`n  `"environmentName`": `"Production`"`n}"
Push-Location $root
& jar -cf "$out\ROOT.war" .
if ($LASTEXITCODE -ne 0) { throw 'jar failed' }
Pop-Location
Remove-Item -Recurse -Force $root

Write-Host "== Done: $out"
Get-ChildItem $out | Select-Object -ExpandProperty Name
