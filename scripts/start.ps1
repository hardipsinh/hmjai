param([switch]$Build, [switch]$SkipDatabase, [switch]$DeveloperPreview, [ValidateRange(1,65535)][int]$Port = 8080)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/environment.ps1"
$config = Get-HmjEnvironment -RequireNode:($Build -or $DeveloperPreview)
if ($DeveloperPreview) { $config | Add-Member -NotePropertyName developerPreview -NotePropertyValue $true -Force; $config | ConvertTo-Json | Set-Content -LiteralPath $RuntimeConfigPath -Encoding UTF8 }
$logDirectory = Join-Path $LocalRoot 'logs'
New-Item -ItemType Directory -Path $logDirectory -Force | Out-Null
$processFile = Join-Path $LocalRoot 'processes.json'
$processes = @()
if (Test-Path -LiteralPath $processFile) {
    $processes = Get-Content -LiteralPath $processFile -Raw | ConvertFrom-Json
}
function Start-HmjProcess {
    param([string]$Name, [string]$Executable, [string[]]$Arguments, [string]$Directory)
    foreach ($saved in $processes | Where-Object name -EQ $Name) {
        $running = Get-Process -Id $saved.id -ErrorAction SilentlyContinue
        if ($running -and $running.Path -eq $saved.executable -and $running.StartTime.ToUniversalTime() -eq ([datetime]$saved.startedAt).ToUniversalTime()) {
            $savedPort = if ($saved.port) { [int]$saved.port } else { 8080 }
            if ($savedPort -ne $Port) { throw "$Name already running on port $savedPort. Stop this project's owned processes with scripts/stop.ps1 before selecting port $Port." }
            Write-Host "$Name already running (PID $($saved.id))."
            return
        }
    }
    if ($Name -eq 'backend') {
        if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) { throw "Port $Port is already in use. Choose another -Port; the existing application has not been stopped." }
        New-Item -ItemType Directory -Path (Join-Path $LocalRoot 'app') -Force | Out-Null
        Copy-Item -LiteralPath (Join-Path $ProjectRoot 'backend/target/hmjai-0.1.0.jar') -Destination (Join-Path $LocalRoot 'app/hmjai-0.1.0.jar') -Force
    }
    $process = Start-Process -FilePath $Executable -ArgumentList $Arguments -WorkingDirectory $Directory -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logDirectory "$Name.out.log") -RedirectStandardError (Join-Path $logDirectory "$Name.err.log")
    $script:processes = @($script:processes | Where-Object name -NE $Name) + @([ordered]@{name=$Name;id=$process.Id;executable=$Executable;startedAt=$process.StartTime.ToUniversalTime().ToString('o');port=$Port})
    ConvertTo-Json -InputObject @($script:processes) | Set-Content -LiteralPath $processFile -Encoding UTF8
    Write-Host "Started $Name (PID $($process.Id))."
}
if ($Build) {
    Push-Location (Join-Path $ProjectRoot 'frontend')
    try {
        & npm.cmd ci; if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed.' }
        & npm.cmd run build; if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
    } finally { Pop-Location }
    Push-Location (Join-Path $ProjectRoot 'backend')
    try { & .\mvnw.cmd package; if ($LASTEXITCODE -ne 0) { throw 'Backend build failed.' } } finally { Pop-Location }
}
if (-not (Test-Path -LiteralPath (Join-Path $ProjectRoot 'backend/target/hmjai-0.1.0.jar'))) { throw 'Build the application with scripts/start.ps1 -Build, or install a prebuilt package.' }
if (-not $SkipDatabase) { & "$PSScriptRoot/database.ps1" start }
# The backend owns native model lifecycle, including activation from Administration.
# Keep Unix-domain socket names short without depending on a source-machine drive.
$javaSocketDirectory = Get-HmjSocketDirectory
New-Item -ItemType Directory -Path $javaSocketDirectory -Force | Out-Null
Start-HmjProcess 'backend' (Join-Path $config.javaHome 'bin/java.exe') @('--enable-native-access=ALL-UNNAMED', ('"-Djdk.net.unixdomain.tmpdir='+$javaSocketDirectory+'"'), "-Dserver.port=$Port", '-jar', ('"'+(Join-Path $LocalRoot 'app/hmjai-0.1.0.jar')+'"')) $ProjectRoot
Wait-HmjHttp "http://127.0.0.1:$Port/api/v1/auth/csrf" 90
if ($DeveloperPreview -or $config.developerPreview) {
    $config = Get-HmjEnvironment -RequireNode
    $env:HMJAI_BACKEND_PORT = "$Port"
    Start-HmjProcess 'frontend' (Join-Path $config.nodeHome 'node.exe') @(('"'+(Join-Path $ProjectRoot 'frontend/node_modules/vite/bin/vite.js')+'"'),'preview','--host','127.0.0.1','--port','5173','--strictPort') (Join-Path $ProjectRoot 'frontend')
    Wait-HmjHttp 'http://127.0.0.1:5173' 30
    Write-Host 'Developer preview: http://127.0.0.1:5173'
}
Write-Host "HMJ AI: http://127.0.0.1:$Port"
Write-Host "API: POST http://127.0.0.1:$Port/api/v1/ask"
