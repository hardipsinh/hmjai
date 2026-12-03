param(
    [string]$AdminUrl = 'jdbc:postgresql://127.0.0.1:5432/postgres',
    [string]$AdminUser = 'postgres',
    [Parameter(Mandatory)][string]$Database,
    [string]$ApplicationUser = 'hmjai',
    [switch]$PlanOnly
)
$ErrorActionPreference='Stop'
$root=[IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
if ($AdminUrl -cnotmatch '^jdbc:postgresql://(localhost|127\.0\.0\.1|\[::1\]):[0-9]+/postgres$') { throw 'AdminUrl must explicitly select localhost, a port and /postgres.' }
foreach ($identifier in @($Database,$ApplicationUser)) {
    if ($identifier -cnotmatch '^[a-z][a-z0-9_]{0,62}$' -or $identifier -in @('postgres','template0','template1')) { throw 'Select a separate application role and database using lowercase letters, digits and underscores.' }
}
if ($ApplicationUser -eq $AdminUser) { throw 'Application role must differ from the administrator.' }
if ($PlanOnly) { @{adminUrl=$AdminUrl;adminUser=$AdminUser;database=$Database;applicationUser=$ApplicationUser;credentials='Prompted securely or supplied by process environment; never written'} | ConvertTo-Json; return }
$manifestPath=Join-Path $root 'portable-manifest.json'
if (Test-Path -LiteralPath $manifestPath) {
    $manifest=Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
    $javaHome=[IO.Path]::GetFullPath((Join-Path $root $manifest.javaHome))
    if (-not $javaHome.StartsWith($root.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase)) { throw 'Runtime path escapes installation.' }
} else { $javaHome=(Get-Content -LiteralPath (Join-Path $root '.local/runtime.json') -Raw | ConvertFrom-Json).javaHome }
$java=Join-Path $javaHome 'bin/java.exe'
$jar=Join-Path $root 'backend/target/hmjai-0.1.0.jar'
function Read-SetupSecret([string]$Prompt) {
    $secure=Read-Host $Prompt -AsSecureString
    $pointer=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer); $secure.Dispose() }
}
$savedAdmin=$env:HMJAI_SETUP_ADMIN_PASSWORD; $savedApp=$env:HMJAI_DB_PASSWORD
try {
    if (-not $env:HMJAI_SETUP_ADMIN_PASSWORD) { $env:HMJAI_SETUP_ADMIN_PASSWORD=Read-SetupSecret 'PostgreSQL administrator password (this setup only)' }
    if (-not $env:HMJAI_DB_PASSWORD) { $env:HMJAI_DB_PASSWORD=Read-SetupSecret 'Application role password (store separately in target .env)' }
    & $java '-Dloader.main=com.hmjai.setup.DatabaseSetup' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher $AdminUrl $AdminUser $Database $ApplicationUser
    if ($LASTEXITCODE -ne 0) { throw 'Database setup failed; inspect the message above. No credentials were saved.' }
} finally { $env:HMJAI_SETUP_ADMIN_PASSWORD=$savedAdmin; $env:HMJAI_DB_PASSWORD=$savedApp }
