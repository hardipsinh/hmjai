param([string]$Container = 'compendium', [string]$AdminRole = 'compendium')
. "$PSScriptRoot/environment.ps1"
$null = Get-HmjEnvironment
$distribution = if ($env:HMJAI_WSL_DISTRO) { $env:HMJAI_WSL_DISTRO } else { 'Ubuntu' }
$sqlPath = (& wsl.exe -d $distribution -- wslpath -a ((Join-Path $PSScriptRoot 'initialize-database.sql').Replace('\','/'))).Trim()
if ($LASTEXITCODE -ne 0) { throw 'Cannot resolve SQL bootstrap path inside WSL.' }
Invoke-WslDocker @('cp', $sqlPath, ($Container+':/tmp/hmjai-bootstrap.sql'))
Invoke-WslDocker @('exec','-e','HMJAI_DB_PASSWORD',$Container,'psql','-U',$AdminRole,'-d','postgres','-f','/tmp/hmjai-bootstrap.sql')
Write-Host 'Dedicated hmjai and hmjai_test databases/schema are initialized. Existing application databases were not modified.'
