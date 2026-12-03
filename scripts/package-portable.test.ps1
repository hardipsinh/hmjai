$ErrorActionPreference = 'Stop'
$originalEnvironment=[Environment]::GetEnvironmentVariables('Process')
try {
$testRoot = Join-Path (Split-Path -Parent $PSScriptRoot) ('.local/tests/portable-copy-' + [guid]::NewGuid().ToString('N'))
$source = Join-Path $testRoot 'source'
$output = Join-Path $testRoot 'bundle'
[void][IO.Directory]::CreateDirectory((Join-Path $source 'nested/data'))
[void][IO.Directory]::CreateDirectory((Join-Path $source 'history'))
[IO.File]::WriteAllText((Join-Path $source 'nested/data/example.json'), '{"keep":true}')
[IO.File]::WriteAllText((Join-Path $source '.env'), 'SECRET=excluded')
[IO.File]::WriteAllText((Join-Path $source 'trace.log'), 'excluded')
[IO.File]::WriteAllText((Join-Path $source 'history/private.txt'), 'excluded')
$tokens=$null; $errors=$null
$ast=[Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'package-portable.ps1'),[ref]$tokens,[ref]$errors)
if ($errors) { throw 'Package script does not parse.' }
foreach ($name in @('Assert-PlainPath','Copy-PlainDirectory','Copy-PlainTree','Assert-BundledUi','Write-ArchiveChecksum')) {
    $definition=$ast.Find({param($node) $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq $name},$true)
    if (-not $definition) { throw "Missing packaging helper: $name" }
    . ([scriptblock]::Create($definition.Extent.Text))
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$uiTree=Join-Path $testRoot 'ui-jar'
[void][IO.Directory]::CreateDirectory((Join-Path $uiTree 'BOOT-INF/classes/static'))
[IO.File]::WriteAllText((Join-Path $uiTree 'BOOT-INF/classes/static/index.html'), '<script src="/assets/app.js"></script>')
$badJar=Join-Path $testRoot 'missing-assets.jar'
[IO.Compression.ZipFile]::CreateFromDirectory($uiTree,$badJar)
$missingAssetRejected=$false
try { Assert-BundledUi $badJar } catch { $missingAssetRejected=$_.Exception.Message -like '*UI asset is missing*' }
if (-not $missingAssetRejected) { throw 'Application JAR with missing UI assets was accepted.' }
[void][IO.Directory]::CreateDirectory((Join-Path $uiTree 'BOOT-INF/classes/static/assets'))
[IO.File]::WriteAllText((Join-Path $uiTree 'BOOT-INF/classes/static/assets/app.js'),'console.log("ui")')
[void][IO.Directory]::CreateDirectory((Join-Path $uiTree 'META-INF'))
[IO.File]::WriteAllText((Join-Path $uiTree 'META-INF/MANIFEST.MF'), "Manifest-Version: 1.0`r`nEnable-Native-Access: ALL-UNNAMED`r`n`r`n")
$goodJar=Join-Path $testRoot 'with-assets.jar'
[IO.Compression.ZipFile]::CreateFromDirectory($uiTree,$goodJar)
Assert-BundledUi $goodJar
Write-ArchiveChecksum $goodJar
$expectedChecksum=(Get-FileHash -LiteralPath $goodJar -Algorithm SHA256).Hash.ToLowerInvariant()+'  '+[IO.Path]::GetFileName($goodJar)
if ((Get-Content -LiteralPath ($goodJar+'.sha256') -Raw).Trim() -ne $expectedChecksum) { throw 'Transport archive checksum is incorrect.' }
Copy-PlainTree $source 'dependencies'
if ([IO.File]::ReadAllText((Join-Path $output 'dependencies/nested/data/example.json')) -ne '{"keep":true}') { throw 'Nested dependency data did not survive copying.' }
foreach ($relative in @('dependencies/.env','dependencies/trace.log','dependencies/history')) {
    if (Test-Path -LiteralPath (Join-Path $output $relative)) { throw "Excluded state was copied: $relative" }
}
if ($env:OS -eq 'Windows_NT') {
    $linkedRoot=Join-Path $testRoot 'linked-source'
    [void][IO.Directory]::CreateDirectory($linkedRoot)
    $null=New-Item -ItemType Junction -Path (Join-Path $linkedRoot 'escape') -Target $source
    $rejected=$false
    try { Copy-PlainTree $linkedRoot 'rejected'; } catch { $rejected=$_.Exception.Message -like 'Linked bundle input:*' }
    if (-not $rejected) { throw 'A junction inside a copied tree was not rejected.' }
}
$bundleRoot=[IO.Path]::GetFullPath($output)
$launcherAst=[Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'start-portable.ps1'),[ref]$tokens,[ref]$errors)
if ($errors) { throw 'Portable launcher does not parse.' }
$resolver=$launcherAst.Find({param($node) $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Resolve-BundlePath'},$true)
. ([scriptblock]::Create($resolver.Extent.Text))
$resolved=Resolve-BundlePath 'dependencies/nested/data/example.json'
if ($resolved -ne [IO.Path]::GetFullPath((Join-Path $output 'dependencies/nested/data/example.json'))) { throw 'Relocated path resolution failed.' }
foreach ($invalid in @('../source/.env',$source)) {
    $rejected=$false
    try { $null=Resolve-BundlePath $invalid } catch { $rejected=$true }
    if (-not $rejected) { throw 'Launcher accepted an escaped or absolute path.' }
}
if ($env:OS -eq 'Windows_NT') {
    $null=New-Item -ItemType Junction -Path (Join-Path $output 'escape') -Target $source
    $rejected=$false
    try { $null=Resolve-BundlePath 'escape/nested/data/example.json' } catch { $rejected=$_.Exception.Message -eq 'Linked portable runtime paths are unsupported.' }
    if (-not $rejected) { throw 'Launcher accepted a junction escape.' }
}
$plan = (& "$PSScriptRoot/package-portable.ps1" -AppOnly -PlanOnly -OutputDirectory (Join-Path $testRoot 'compact')) | ConvertFrom-Json
if ($plan.models.Count -ne 0) { throw 'App-only package unexpectedly includes models.' }
if ($plan.files -notcontains 'README-INSTALLATION.md') { throw 'End-user installation README is missing from the package root.' }
if (@($plan.configurationFiles | Where-Object { $_.source -eq 'deployment/application.properties' -and $_.target -eq 'config/application.properties' }).Count -ne 1) { throw 'Direct-JAR Spring configuration is missing from the package.' }
if (($plan.files + $plan.trees) -match 'node_modules|frontend/package|frontend/dist') { throw 'Installed package includes frontend build tools.' }
if ($plan.runtimeDirectory -notlike '*java-runtime25') { throw 'Compact runtime was not selected.' }
# A normal launcher must work with Java and model paths alone; Node is an optional developer tool.
. "$PSScriptRoot/environment.ps1"
$ProjectRoot = $testRoot; $LocalRoot = Join-Path $testRoot '.local'; $RuntimeConfigPath = Join-Path $LocalRoot 'runtime.json'
$savedSocket=$env:HMJAI_SOCKET_DIR; $env:HMJAI_SOCKET_DIR=$null
if ((Get-HmjSocketDirectory) -ne (Join-Path $LocalRoot 'sockets')) { throw 'Default socket directory must follow the relocated installation, avoiding the failing Windows user temp path.' }
$env:HMJAI_SOCKET_DIR=Join-Path $testRoot 'explicit-sockets'
if ((Get-HmjSocketDirectory) -ne $env:HMJAI_SOCKET_DIR) { throw 'Explicit socket directory override was lost.' }
$env:HMJAI_SOCKET_DIR=$savedSocket
[void][IO.Directory]::CreateDirectory((Join-Path $testRoot 'java/bin'))
[void][IO.Directory]::CreateDirectory($LocalRoot)
[IO.File]::WriteAllText((Join-Path $testRoot 'java/bin/java.exe'), '')
@{javaHome=(Join-Path $testRoot 'java');modelPath='';embeddingPath='';llamaExe=''} | ConvertTo-Json | Set-Content -LiteralPath $RuntimeConfigPath
$null=Get-HmjEnvironment
$missingNodeRejected=$false
try { $null=Get-HmjEnvironment -RequireNode } catch { $missingNodeRejected=$true }
if (-not $missingNodeRejected) { throw 'Developer mode accepted a missing Node runtime.' }
[void][IO.Directory]::CreateDirectory((Join-Path $testRoot 'node'))
[IO.File]::WriteAllText((Join-Path $testRoot 'node/node.exe'), '')
@{javaHome=(Join-Path $testRoot 'java');nodeHome=(Join-Path $testRoot 'node');modelPath='';embeddingPath='';llamaExe=''} | ConvertTo-Json | Set-Content -LiteralPath $RuntimeConfigPath
$null=Get-HmjEnvironment -RequireNode
$fixture=Join-Path $testRoot 'relocated app'
[void][IO.Directory]::CreateDirectory((Join-Path $fixture 'scripts'))
[void][IO.Directory]::CreateDirectory((Join-Path $fixture '.local/tools/java-runtime25/bin'))
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'start-portable.ps1') -Destination (Join-Path $fixture 'scripts/start-portable.ps1')
$fakeJava=Join-Path $fixture '.local/tools/java-runtime25/bin/java.exe'
[IO.File]::WriteAllText($fakeJava,'java-fixture')
$fixtureManifest=@{format=2;javaHome='.local/tools/java-runtime25';nativeDirectory='.local/native';llamaExe='.local/native/llama-server.exe';modelPath='models/chat.gguf';embeddingPath='models/embedding.gguf';modelSha256=('1'*64);embeddingSha256=('2'*64);files=@(@{path='.local/tools/java-runtime25/bin/java.exe';bytes=[IO.FileInfo]::new($fakeJava).Length;sha256=(Get-FileHash -LiteralPath $fakeJava -Algorithm SHA256).Hash})}
$fixtureManifest | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $fixture 'portable-manifest.json')
$launchPlan=(& (Join-Path $fixture 'scripts/start-portable.ps1') -VerifyIntegrity -PlanOnly) | ConvertFrom-Json
if ($launchPlan.runtime.javaHome -ne (Join-Path $fixture '.local/tools/java-runtime25')) { throw 'Relocated compact runtime was not resolved.' }
if ($launchPlan.runtime.nodeHome -or -not $launchPlan.integrityVerified) { throw 'Compact launcher required Node or skipped integrity verification.' }
$fixtureManifest.format=1; $fixtureManifest.nodeHome='legacy-node'
$fixtureManifest | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $fixture 'portable-manifest.json')
$legacyPlan=(& (Join-Path $fixture 'scripts/start-portable.ps1') -PlanOnly) | ConvertFrom-Json
if (-not $legacyPlan.runtime.developerPreview -or -not $legacyPlan.runtime.nodeHome) { throw 'Legacy manifest compatibility regressed.' }
[IO.File]::WriteAllText($fakeJava,'evil-fixture')
$tamperingRejected=$false
try { & (Join-Path $fixture 'scripts/start-portable.ps1') -VerifyIntegrity -PlanOnly | Out-Null } catch { $tamperingRejected=$_.Exception.Message -like '*checksum mismatch*' }
if (-not $tamperingRejected) { throw 'Same-size bundle tampering was not rejected.' }
$trainingKeys=@('HMJAI_LEARNING_ARTIFACT_ROOT','HMJAI_TRAINING_PYTHON','HMJAI_TRAINING_RUNNER','HMJAI_TRAINING_RUNNER_SHA256','HMJAI_TRAINING_ENV','HMJAI_TRAINING_ARTIFACT_ROOT','HMJAI_TRAINING_TIMEOUT_SECONDS')
foreach ($key in $trainingKeys) { [Environment]::SetEnvironmentVariable($key,$null,'Process') }
$trainingKeys | ForEach-Object { $_+'=fixture-'+$_ } | Set-Content -LiteralPath (Join-Path $fixture '.env')
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'environment.ps1') -Destination (Join-Path $fixture 'scripts/environment.ps1')
. (Join-Path $fixture 'scripts/environment.ps1')
foreach ($key in $trainingKeys) {
    if ([Environment]::GetEnvironmentVariable($key,'Process') -ne ('fixture-'+$key)) { throw "Documented optional configuration was not imported: $key" }
}
Write-Output 'PASS compact packaging: no-model plan excludes Node/frontend trees; Java-only environment, relocatable paths and safe recursive copying verified.'
} finally {
    foreach ($key in @([Environment]::GetEnvironmentVariables('Process').Keys)) {
        if (-not $originalEnvironment.Contains($key)) { [Environment]::SetEnvironmentVariable($key,$null,'Process') }
    }
    foreach ($key in $originalEnvironment.Keys) { [Environment]::SetEnvironmentVariable($key,$originalEnvironment[$key],'Process') }
}
