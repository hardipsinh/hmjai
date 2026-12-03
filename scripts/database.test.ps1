$ErrorActionPreference='Stop'
$savedUrl=$env:HMJAI_DB_URL
$listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
try {
    $listener.Start()
    $port=([Net.IPEndPoint]$listener.LocalEndpoint).Port
    $env:HMJAI_DB_URL="jdbc:postgresql://127.0.0.1:$port/test_only?password=hidden-test-secret"
    $text=(& "$PSScriptRoot/database.ps1" status 6>&1 | Out-String)
    if ($text -notlike '*Configured PostgreSQL address is reachable*' -or $text -like '*hidden-test-secret*') { throw 'Configured-port check failed or disclosed JDBC properties.' }
    $listener.Stop()
    $rejected=$false
    try { & "$PSScriptRoot/database.ps1" start 6>&1 | Out-Null } catch {
        $rejected=$_.Exception.Message -like '*Configured PostgreSQL address is unreachable*'
    }
    if (-not $rejected) { throw 'Unavailable configured port was not rejected.' }
    $env:HMJAI_DB_URL='jdbc:postgresql:test_only'
    $text=(& "$PSScriptRoot/database.ps1" status 6>&1 | Out-String)
    if ($text -notlike '*deferred to Spring Boot*') { throw 'Driver-specific URL was not deferred.' }
    $text=(& "$PSScriptRoot/database.ps1" stop 6>&1 | Out-String)
    if ($text -notlike '*left running*') { throw 'Stop must leave shared PostgreSQL running.' }
    Write-Output 'PASS database precheck: configured non-default port, unavailable port, safe diagnostics, driver URL fallback and shared-service ownership.'
} finally { $listener.Stop(); $env:HMJAI_DB_URL=$savedUrl }
