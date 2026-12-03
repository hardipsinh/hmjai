param([ValidateSet('start','stop','status')][string]$Action = 'start')
. "$PSScriptRoot/environment.ps1"
$config = Get-HmjEnvironment
if ($Action -eq 'stop') {
    Write-Host 'Your existing PostgreSQL server is shared and has been left running.'
    return
}
# JDBC also supports multi-host/service-file forms. Let the actual JDBC driver validate
# those instead of probing an unrelated default address or changing driver semantics.
$databaseUri = $null
if (-not $env:HMJAI_DB_URL.StartsWith('jdbc:postgresql://') -or
    -not [Uri]::TryCreate($env:HMJAI_DB_URL.Substring(5), [UriKind]::Absolute, [ref]$databaseUri) -or
    $databaseUri.Host.Contains(',')) {
    Write-Host 'Database address precheck deferred to Spring Boot JDBC/Flyway for this URL format.'
    return
}
$databasePort = if ($databaseUri.Port -gt 0) { $databaseUri.Port } else { 5432 }
$client = New-Object System.Net.Sockets.TcpClient
try {
    $connect = $client.ConnectAsync($databaseUri.DnsSafeHost, $databasePort)
    if (-not $connect.Wait(5000)) { throw 'Connection timed out.' }
    $null = $connect.GetAwaiter().GetResult()
} catch {
    throw 'Configured PostgreSQL address is unreachable. Check HMJAI_DB_URL and start your PostgreSQL service. This project does not require Docker or start/stop the shared database.'
} finally { $client.Dispose() }
Write-Host 'Configured PostgreSQL address is reachable. Spring Boot checks credentials, PostgreSQL/pgvector prerequisites and Flyway migrations before serving requests.'
