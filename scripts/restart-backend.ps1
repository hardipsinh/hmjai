param(
    [Parameter(Mandatory)][int]$ExpectedPid,
    [Parameter(Mandatory)][string]$ExpectedExecutable,
    [Parameter(Mandatory)][string]$ExpectedStartedAt,
    [Parameter(Mandatory)][guid]$OperationId,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'
# This helper never kills a process. It verifies ownership, acknowledges readiness, waits for
# the owned JVM to shut itself down, then starts this project's existing built application.
$restartRoot = (Resolve-Path -LiteralPath (Split-Path -Parent $PSScriptRoot)).Path
function Resolve-OwnedTarget([string]$Relative) {
    $resolved = (Resolve-Path -LiteralPath (Join-Path $restartRoot $Relative)).Path
    $prefix = $restartRoot.TrimEnd('\') + '\'
    if (-not $resolved.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { throw 'Target escapes project workspace.' }
    # Resolve-Path does not resolve junction targets. Refuse linked directories/files throughout.
    $cursor = Get-Item -LiteralPath $resolved -Force
    while ($cursor -and $cursor.FullName -ne $restartRoot) {
        if ($cursor.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Linked restart targets are unsupported.' }
        $parentPath = Split-Path -Parent $cursor.FullName
        $cursor = if ($parentPath) { Get-Item -LiteralPath $parentPath -Force } else { $null }
    }
    return $resolved
}
$processPath = Resolve-OwnedTarget '.local/processes.json'
$runtimePath = Resolve-OwnedTarget '.local/runtime.json'
$startScript = Resolve-OwnedTarget 'scripts/start.ps1'
$null = Resolve-OwnedTarget 'scripts/environment.ps1'
$null = Resolve-OwnedTarget 'backend/target/hmjai-0.1.0.jar'
$applicationJar = Resolve-OwnedTarget '.local/app/hmjai-0.1.0.jar'
$config = Get-Content -LiteralPath $runtimePath -Raw | ConvertFrom-Json
$javaExe = (Resolve-Path -LiteralPath (Join-Path $config.javaHome 'bin/java.exe')).Path
if ($config.developerPreview) {
    $null = Resolve-OwnedTarget 'frontend/dist/index.html'
    $null = Resolve-OwnedTarget 'frontend/node_modules/vite/bin/vite.js'
    $nodeExe = (Resolve-Path -LiteralPath (Join-Path $config.nodeHome 'node.exe')).Path
    if (-not (Test-Path -LiteralPath $nodeExe -PathType Leaf)) { throw 'Missing configured Node runtime.' }
}
$records = Get-Content -LiteralPath $processPath -Raw | ConvertFrom-Json
$owned = @($records | Where-Object { $_.name -eq 'backend' -and $_.id -eq $ExpectedPid })
if ($owned.Count -ne 1) { throw 'Backend PID is not uniquely owned by this project.' }
$restartPort = if ($owned[0].port) { [int]$owned[0].port } else { 8080 }
if ($restartPort -lt 1 -or $restartPort -gt 65535) { throw 'Invalid saved backend port.' }
if ($owned[0].executable -ne $ExpectedExecutable -or $ExpectedExecutable -ne $javaExe) { throw 'Executable identity mismatch.' }
$expectedStart = ([datetime]::Parse($ExpectedStartedAt)).ToUniversalTime()
if (([datetime]$owned[0].startedAt).ToUniversalTime() -ne $expectedStart) { throw 'Saved start identity mismatch.' }
$backend = Get-Process -Id $ExpectedPid -ErrorAction Stop
if ($backend.Path -ne $ExpectedExecutable -or $backend.StartTime.ToUniversalTime() -ne $expectedStart) { throw 'Running process identity mismatch.' }
$processInfo = Get-CimInstance Win32_Process -Filter "ProcessId = $ExpectedPid"
if (-not $processInfo.CommandLine.Contains($applicationJar)) { throw 'Backend command does not reference the owned application JAR.' }
if ($DryRun) { Write-Output 'Owned backend restart targets verified; dry run made no changes.'; return }
$restartDirectory = Join-Path $restartRoot '.local/restarts'
if (-not (Test-Path -LiteralPath $restartDirectory -PathType Container)) { throw 'Restart handshake directory is missing.' }
$null = Resolve-OwnedTarget '.local/restarts'
$ready = Join-Path $restartDirectory ($OperationId.ToString() + '.ready')
$commit = Join-Path $restartDirectory ($OperationId.ToString() + '.commit')
Set-Content -LiteralPath $ready -Value 'VERIFIED' -Encoding ASCII
$commitDeadline = [datetime]::UtcNow.AddSeconds(15)
while (-not (Test-Path -LiteralPath $commit -PathType Leaf)) {
    if ([datetime]::UtcNow -gt $commitDeadline) { throw 'Restart was not committed; helper exiting without action.' }
    Start-Sleep -Milliseconds 100
}
if ((Get-Content -LiteralPath $commit -Raw).Trim() -ne $OperationId.ToString()) { throw 'Invalid restart commit.' }
if (-not $backend.WaitForExit(60000)) { throw 'Owned JVM did not exit gracefully; helper will not stop it.' }
# Never affect PostgreSQL. Existing frontend is reused by start.ps1's own identity checks.
$env:HMJAI_SKIP_ADMIN_SEED = '1'
Remove-Item Env:HMJAI_ADMIN_PASSWORD -ErrorAction SilentlyContinue
& $startScript -SkipDatabase -Port $restartPort
if ($LASTEXITCODE -and $LASTEXITCODE -ne 0) { throw 'Project launcher reported a failure.' }
Remove-Item -LiteralPath $ready,$commit -ErrorAction SilentlyContinue
