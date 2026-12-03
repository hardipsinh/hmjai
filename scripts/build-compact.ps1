param([switch]$SkipInstall, [string]$RuntimeDirectory, [switch]$SkipRuntime)
$ErrorActionPreference='Stop'
. "$PSScriptRoot/environment.ps1"
$config=Get-HmjEnvironment -RequireNode
if (-not (Test-Path -LiteralPath (Join-Path $config.javaHome 'bin/javac.exe'))) { throw 'A full pinned JDK is required on the build machine.' }
Push-Location (Join-Path $ProjectRoot 'frontend')
try {
    if (-not $SkipInstall) { & npm.cmd ci; if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed.' } }
    & npm.cmd run build
    if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
} finally { Pop-Location }
Push-Location (Join-Path $ProjectRoot 'backend')
try {
    & .\mvnw.cmd clean package
    if ($LASTEXITCODE -ne 0) { throw 'Backend tests/package failed.' }
} finally { Pop-Location }
if (-not $SkipRuntime) {
    & "$PSScriptRoot/build-java-runtime.ps1" -JdkHome $config.javaHome -OutputDirectory $RuntimeDirectory
    if (-not $?) { throw 'Compact runtime construction failed.' }
}
Write-Host 'Application built without starting or restarting services. Use scripts/package-portable.ps1 -PlanOnly to review packaging.'
