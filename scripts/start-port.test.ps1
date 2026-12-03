$ErrorActionPreference = 'Stop'
$testRoot = Join-Path $env:TEMP ('hmjai-port-' + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path "$testRoot/scripts","$testRoot/backend/target","$testRoot/.local" -Force
Copy-Item -LiteralPath "$PSScriptRoot/start.ps1" -Destination "$testRoot/scripts/start.ps1"
Set-Content -LiteralPath "$testRoot/backend/target/hmjai-0.1.0.jar" -Value 'fixture'
@'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$LocalRoot = Join-Path $ProjectRoot '.local'
function Get-HmjEnvironment { param([switch]$RequireNode) return @{javaHome='C:\fixture-java';developerPreview=$false} }
function Get-HmjSocketDirectory { return (Join-Path $LocalRoot 'sockets') }
function Wait-HmjHttp { param($Url,$Seconds) $global:portTestHealth=$Url }
'@ | Set-Content -LiteralPath "$testRoot/scripts/environment.ps1"
function Start-Process {
    param($FilePath,$ArgumentList,$WorkingDirectory,$WindowStyle,[switch]$PassThru,$RedirectStandardOutput,$RedirectStandardError)
    $global:portTestArguments=$ArgumentList
    return [pscustomobject]@{Id=987654;StartTime=[datetime]'2026-11-12T12:00:00Z'}
}
function Get-Process { param($Id,$ErrorAction) return $global:portTestRunning }
function Get-NetTCPConnection { param($State,$LocalPort,$ErrorAction) if ($global:portTestOccupied) { return [pscustomobject]@{LocalPort=$LocalPort;OwningProcess=123} } }
foreach ($selectedPort in @(8080,8091)) {
    & "$testRoot/scripts/start.ps1" -SkipDatabase -Port $selectedPort
    if ($global:portTestHealth -ne "http://127.0.0.1:$selectedPort/api/v1/auth/csrf") { throw 'Readiness used the wrong port.' }
    $argsUsed=@($global:portTestArguments)
    if ($argsUsed.IndexOf("-Dserver.port=$selectedPort") -lt 0 -or $argsUsed.IndexOf("-Dserver.port=$selectedPort") -gt $argsUsed.IndexOf('-jar')) { throw 'Port must be a JVM property before -jar to preserve restart ownership.' }
    $saved=Get-Content "$testRoot/.local/processes.json" -Raw | ConvertFrom-Json
    if ($saved.port -ne $selectedPort) { throw 'Backend port not persisted.' }
}
& "$testRoot/scripts/start.ps1" -SkipDatabase
if ($global:portTestHealth -ne 'http://127.0.0.1:8080/api/v1/auth/csrf') { throw 'Default port changed.' }
foreach ($invalid in @(0,65536)) {
    $rejected=$false
    try { & "$testRoot/scripts/start.ps1" -SkipDatabase -Port $invalid } catch { $rejected=$true }
    if (-not $rejected) { throw 'Invalid port accepted.' }
}
$global:portTestOccupied=$true
$rejected=$false
try { & "$testRoot/scripts/start.ps1" -SkipDatabase -Port 8091 } catch { $rejected=$_.Exception.Message -like '*already in use*' }
if (-not $rejected) { throw 'Occupied port was not rejected.' }
$global:portTestOccupied=$false
$global:portTestRunning=[pscustomobject]@{Path='C:\fixture-java\bin\java.exe';StartTime=[datetime]'2026-11-12T12:00:00Z'}
$rejected=$false
try { & "$testRoot/scripts/start.ps1" -SkipDatabase -Port 8091 } catch { $rejected=$_.Exception.Message -like '*already running on port 8080*' }
if (-not $rejected) { throw 'Running backend on different port was not rejected.' }
Write-Output 'PASS: default/custom port, launch identity, readiness, persistence, range, conflict and running-instance checks.'
