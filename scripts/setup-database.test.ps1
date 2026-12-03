$ErrorActionPreference='Stop'
$priorAdmin=$env:HMJAI_SETUP_ADMIN_PASSWORD; $priorApp=$env:HMJAI_DB_PASSWORD
try {
    $env:HMJAI_SETUP_ADMIN_PASSWORD='test-admin-secret'; $env:HMJAI_DB_PASSWORD='test-application-secret'
    $planText=& "$PSScriptRoot/setup-database.ps1" -Database hmjai_setup_test -ApplicationUser hmjai_setup_test -PlanOnly
    $plan=$planText | ConvertFrom-Json
    if ($plan.database -ne 'hmjai_setup_test' -or $planText -like '*test-admin-secret*' -or $planText -like '*test-application-secret*') { throw 'Setup plan is incorrect or exposes credentials.' }
    foreach ($invalid in @(
        @{AdminUrl='jdbc:postgresql://remote:5432/postgres';Database='hmjai_test'},
        @{AdminUrl='jdbc:postgresql://localhost/postgres';Database='hmjai_test'},
        @{Database='postgres'},
        @{Database='hmjai; DROP DATABASE postgres'},
        @{Database='hmjai_test';ApplicationUser='postgres'}
    )) {
        $rejected=$false
        try { & "$PSScriptRoot/setup-database.ps1" @invalid -PlanOnly | Out-Null } catch { $rejected=$true }
        if (-not $rejected) { throw 'Unsafe database setup inputs were accepted.' }
    }
    if ($env:HMJAI_SETUP_ADMIN_PASSWORD -ne 'test-admin-secret' -or $env:HMJAI_DB_PASSWORD -ne 'test-application-secret') { throw 'Setup planning changed credentials.' }
    Write-Output 'PASS setup planning: explicit local separate database/role required; credentials hidden and unchanged.'
} finally { $env:HMJAI_SETUP_ADMIN_PASSWORD=$priorAdmin; $env:HMJAI_DB_PASSWORD=$priorApp }
