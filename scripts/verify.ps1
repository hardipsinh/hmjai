param([switch]$Database, [switch]$Native, [switch]$Gpu)
. "$PSScriptRoot/environment.ps1"
$null = Get-HmjEnvironment
& "$PSScriptRoot/package-portable.test.ps1"
& node.exe --test (Join-Path $ProjectRoot 'scripts/api-session.test.mjs')
if ($LASTEXITCODE -ne 0) { throw 'API session tooling tests failed.' }
if ($Native) { $env:HMJAI_NATIVE_TESTS = 'true' }
if ($Gpu) { $env:HMJAI_NATIVE_TESTS = 'true'; $env:HMJAI_GPU_TESTS = 'true' }
if ($Database) {
    & "$PSScriptRoot/database.ps1" start
    $env:HMJAI_TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/hmjai_test'
    $env:HMJAI_TEST_DB_USER = 'hmjai'
    $env:HMJAI_TEST_DB_PASSWORD = $env:HMJAI_DB_PASSWORD
    # initialize-database.ps1 creates this separate DB. Tests reset its tables.
}
Push-Location (Join-Path $ProjectRoot 'backend')
try { & .\mvnw.cmd verify; if ($LASTEXITCODE -ne 0) { throw 'Backend verification failed.' } } finally { Pop-Location }
Push-Location (Join-Path $ProjectRoot 'frontend')
try {
    & npm.cmd test; if ($LASTEXITCODE -ne 0) { throw 'Frontend tests failed.' }
    & npm.cmd run build; if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
} finally { Pop-Location }
