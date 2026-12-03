param([switch]$Database)
. "$PSScriptRoot/environment.ps1"
$processFile = Join-Path $LocalRoot 'processes.json'
if (Test-Path -LiteralPath $processFile) {
    $savedProcesses = Get-Content -LiteralPath $processFile -Raw | ConvertFrom-Json
    foreach ($saved in $savedProcesses) {
        $process = Get-Process -Id $saved.id -ErrorAction SilentlyContinue
        if ($process -and $process.Path -eq $saved.executable -and $process.StartTime.ToUniversalTime() -eq ([datetime]$saved.startedAt).ToUniversalTime()) {
            $ownedChildren = @()
            $parentStart = $process.StartTime.ToUniversalTime()
            if ($saved.name -eq 'backend') {
                # Windows Stop-Process does not run Java shutdown hooks, so capture only this verified
                # backend's native children as a bounded fallback.
                $ownedChildren = @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$($process.Id)" | Where-Object { $_.Name -eq 'llama-server.exe' -and $_.CreationDate.ToUniversalTime() -ge $parentStart })
            }
            Stop-Process -Id $process.Id
            if ($saved.name -eq 'backend') {
                $stoppedAt = [DateTime]::UtcNow
                $ownedChildren += @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$($process.Id)" | Where-Object { $_.Name -eq 'llama-server.exe' -and $_.CreationDate.ToUniversalTime() -ge $parentStart -and $_.CreationDate.ToUniversalTime() -le $stoppedAt })
                foreach ($child in $ownedChildren | Sort-Object ProcessId -Unique) {
                    $stillRunning = Get-Process -Id $child.ProcessId -ErrorAction SilentlyContinue
                    if ($stillRunning -and $stillRunning.ProcessName -eq 'llama-server' -and [math]::Abs(($stillRunning.StartTime.ToUniversalTime()-$child.CreationDate.ToUniversalTime()).TotalSeconds) -lt 1) { Stop-Process -Id $stillRunning.Id }
                }
            }
            Write-Host "Stopped $($saved.name)."
        }
    }
    '[]' | Set-Content -LiteralPath $processFile
}
if ($Database) { & "$PSScriptRoot/database.ps1" stop }
