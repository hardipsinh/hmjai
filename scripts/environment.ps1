$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$LocalRoot = Join-Path $ProjectRoot '.local'
$RuntimeConfigPath = Join-Path $LocalRoot 'runtime.json'
$projectEnv = Join-Path $ProjectRoot '.env'
if (Test-Path -LiteralPath $projectEnv) {
    foreach ($line in Get-Content -LiteralPath $projectEnv) {
        if ($line -match '^\s*(HMJAI_DB_PASSWORD|HMJAI_DB_USER|HMJAI_DB_URL|HMJAI_ALLOWED_HOSTS|HMJAI_MIN_SIMILARITY|HMJAI_WSL_DISTRO|HMJAI_RESPONSES_TIMEOUT_SECONDS|HMJAI_RESPONSES_API_KEY|HMJAI_ADMIN_USERNAME|HMJAI_ADMIN_PASSWORD|HMJAI_MODEL_ROOTS|HMJAI_RUNTIME_MODE|HMJAI_NATIVE_LIBRARY_DIRECTORY|HMJAI_SOCKET_DIR|HMJAI_LEARNING_ARTIFACT_ROOT|HMJAI_TRAINING_PYTHON|HMJAI_TRAINING_RUNNER|HMJAI_TRAINING_RUNNER_SHA256|HMJAI_TRAINING_ENV|HMJAI_TRAINING_ARTIFACT_ROOT|HMJAI_TRAINING_TIMEOUT_SECONDS)\s*=(.*)$') {
            $key = $Matches[1]
            if ($key -eq 'HMJAI_ADMIN_PASSWORD' -and $env:HMJAI_SKIP_ADMIN_SEED -eq '1') { continue }
            $value = $Matches[2].Trim()
            if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'")))) { $value = $value.Substring(1,$value.Length-2) }
            if (-not [Environment]::GetEnvironmentVariable($key,'Process')) { [Environment]::SetEnvironmentVariable($key,$value,'Process') }
        }
    }
}

function Get-HmjEnvironment {
    param([switch]$RequireNode)
    if (-not (Test-Path -LiteralPath $RuntimeConfigPath)) {
        throw 'Run scripts/bootstrap.ps1 first. No project runtime configuration exists.'
    }
    $config = Get-Content -LiteralPath $RuntimeConfigPath -Raw | ConvertFrom-Json
    $tools = @(,@('javaHome', 'bin/java.exe'))
    if ($RequireNode) { $tools += ,@('nodeHome', 'node.exe') }
    foreach ($tool in $tools) {
        if (-not $config.($tool[0]) -or -not (Test-Path -LiteralPath (Join-Path $config.($tool[0]) $tool[1]))) {
            throw "Configured $($tool[0]) is unavailable. Run scripts/bootstrap.ps1."
        }
    }
    $env:JAVA_HOME = $config.javaHome
    $env:PATH = "$($config.javaHome)\bin;$env:PATH"
    if ($config.nodeHome -and (Test-Path -LiteralPath (Join-Path $config.nodeHome 'node.exe'))) { $env:PATH = "$($config.nodeHome);$env:PATH" }
    if ($env:HMJAI_DB_PASSWORD) { $databasePassword = $env:HMJAI_DB_PASSWORD } else { $databasePassword = 'hmjai-local' }
    $env:HMJAI_DB_PASSWORD = $databasePassword
    if (-not $env:HMJAI_DB_USER) { $env:HMJAI_DB_USER = 'hmjai' }
    if (-not $env:HMJAI_DB_URL) { $env:HMJAI_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/hmjai' }
    $env:HMJAI_LLAMA_EXECUTABLE = $config.llamaExe
    $env:HMJAI_PROJECT_ROOT = $ProjectRoot
    $env:HMJAI_CHAT_MODEL_PATH = $config.modelPath
    $env:HMJAI_EMBEDDING_MODEL_PATH = if ($config.embeddingPath -and (Test-Path -LiteralPath $config.embeddingPath)) { $config.embeddingPath } else { '' }
    if ($config.modelSha256) {
        $env:HMJAI_MODEL_FINGERPRINT = $config.modelSha256
        $env:HMJAI_MODEL_VERSION = [IO.Path]::GetFileNameWithoutExtension($config.modelPath)
    }
    return $config
}

function Get-HmjSocketDirectory {
    $directory=if ([string]::IsNullOrWhiteSpace($env:HMJAI_SOCKET_DIR)) { Join-Path $LocalRoot 'sockets' } else { $env:HMJAI_SOCKET_DIR }
    return [IO.Path]::GetFullPath($directory)
}

function Invoke-WslDocker {
    param([Parameter(Mandatory)][string[]]$DockerArguments)
    $distribution = if ($env:HMJAI_WSL_DISTRO) { $env:HMJAI_WSL_DISTRO } else { 'Ubuntu' }
    $previousWslEnv = $env:WSLENV
    try {
        # WSL does not otherwise inherit arbitrary Windows environment variables.
        $env:WSLENV = (($previousWslEnv -split ':' | Where-Object { $_ -and $_ -notmatch '^HMJAI_DB_PASSWORD(?:/|$)' }) + @('HMJAI_DB_PASSWORD/u')) -join ':'
        & wsl.exe -d $distribution -- docker @DockerArguments
        if ($LASTEXITCODE -ne 0) { throw "WSL Docker command failed (exit $LASTEXITCODE). Docker Desktop is not required." }
    } finally { $env:WSLENV = $previousWslEnv }
}

function Wait-HmjHttp {
    param([string]$Url, [int]$Seconds = 60)
    $until = [DateTime]::UtcNow.AddSeconds($Seconds)
    do {
        try { $null = Invoke-WebRequest -UseBasicParsing -Uri $Url -TimeoutSec 2; return } catch { Start-Sleep -Milliseconds 500 }
    } while ([DateTime]::UtcNow -lt $until)
    throw "Service did not become ready: $Url. Inspect .local/logs."
}
