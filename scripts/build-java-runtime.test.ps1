$ErrorActionPreference='Stop'
$output=Join-Path $PSScriptRoot ('../.local/tests/runtime-plan-'+[guid]::NewGuid().ToString('N'))
$plan=(& "$PSScriptRoot/build-java-runtime.ps1" -OutputDirectory $output -PlanOnly) | ConvertFrom-Json
foreach ($module in @('java.sql','java.naming','java.management','java.net.http','jdk.crypto.ec','jdk.management','jdk.unsupported','jdk.zipfs')) {
    if ($plan.dynamicModules -notcontains $module) { throw "Runtime omits dynamic dependency: $module" }
}
if (Test-Path -LiteralPath $output) { throw 'Runtime planning wrote build output.' }
if (-not $plan.verifyPinnedJdk -or -not $plan.smokeNativeBackend) { throw 'Build plan does not verify provenance/native backend.' }
Write-Output 'PASS compact runtime plan: dynamic JDBC/TLS/management dependencies included; plan made no output.'
