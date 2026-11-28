<#
  Starts the four ERP services on this PC, each in its own window.

  Usage (PowerShell, from the Java folder):
    .\start-services.ps1            # build once, then start
    .\start-services.ps1 -NoBuild   # start the jars built last time

  Settings come from %ERP_CONFIG_DIR%\<service>.properties (default D:\erp-config). Start MySQL first.
  master-data-service starts first because the others validate sign-in tokens against it.
#>
param(
    [switch]$NoBuild,
    [string]$ConfigDir = $(if ($env:ERP_CONFIG_DIR) { $env:ERP_CONFIG_DIR } else { 'D:\erp-config' })
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if (-not (Test-Path $ConfigDir)) {
    throw "Config folder $ConfigDir not found. Copy Java\config-examples\*.properties.example there (without .example) and edit them."
}
if (-not $NoBuild) {
    mvn -B -q package -DskipTests -DskipITs
    if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
}

$services = @(
    @{ Name = 'master-data-service';       Port = 8081 },
    @{ Name = 'purchase-service';          Port = 8082 },
    @{ Name = 'inventory-sales-service';   Port = 8083 },
    @{ Name = 'finance-reporting-service'; Port = 8084 }
)
foreach ($service in $services) {
    $jar = Get-ChildItem "services\$($service.Name)\target\$($service.Name)-*.jar" | Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
    if (-not $jar) { throw "No jar for $($service.Name). Run without -NoBuild." }
    $command = "`$env:ERP_CONFIG_DIR='$ConfigDir'; `$host.UI.RawUI.WindowTitle='$($service.Name) :$($service.Port)'; java -jar '$($jar.FullName)'"
    Start-Process powershell -ArgumentList '-NoExit', '-Command', $command | Out-Null
    if ($service.Name -eq 'master-data-service') {
        Write-Host 'Waiting for master-data-service (sign-in) to be ready...'
        $deadline = (Get-Date).AddMinutes(3)
        do {
            Start-Sleep -Seconds 3
            try { $ready = (Invoke-WebRequest -UseBasicParsing "http://localhost:8081/actuator/health/readiness" -TimeoutSec 3).StatusCode -eq 200 } catch { $ready = $false }
        } until ($ready -or (Get-Date) -gt $deadline)
        if (-not $ready) { Write-Warning 'master-data-service is not ready yet; check its window.' }
    }
}
Write-Host 'All services started. Health: http://localhost:8081/actuator/health (8082, 8083, 8084 likewise).'
