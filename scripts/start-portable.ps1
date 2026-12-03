param([switch]$VerifyIntegrity, [switch]$PlanOnly, [ValidateRange(1,65535)][int]$Port = 8080)
$ErrorActionPreference = 'Stop'
$bundleRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$manifest = Get-Content -LiteralPath (Join-Path $bundleRoot 'portable-manifest.json') -Raw | ConvertFrom-Json
if ($manifest.format -notin @(1,2)) { throw 'Unsupported portable manifest format.' }
function Resolve-BundlePath([string]$Relative) {
    if (-not $Relative -or [IO.Path]::IsPathRooted($Relative)) { throw 'Expected a relative bundle path.' }
    $full = [IO.Path]::GetFullPath((Join-Path $bundleRoot $Relative))
    if (-not $full.StartsWith($bundleRoot.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)) { throw 'Manifest path escapes bundle root.' }
    $cursor = $full
    while ($cursor) {
        if ((Test-Path -LiteralPath $cursor) -and ([IO.File]::GetAttributes($cursor) -band [IO.FileAttributes]::ReparsePoint)) { throw 'Linked portable runtime paths are unsupported.' }
        $cursor = [IO.Path]::GetDirectoryName($cursor)
    }
    return $full
}
$config = [ordered]@{}
foreach ($key in @('javaHome','llamaExe','modelPath','embeddingPath')) { $config[$key] = Resolve-BundlePath $manifest.$key }
if ($manifest.format -eq 1) { $config.nodeHome = Resolve-BundlePath $manifest.nodeHome; $config.developerPreview = $true }
$native = Resolve-BundlePath $manifest.nativeDirectory
$config.modelSha256 = $manifest.modelSha256
$config.embeddingSha256 = $manifest.embeddingSha256
$selectionPath = Join-Path $bundleRoot '.local/model-selection.json'
if (Test-Path -LiteralPath $selectionPath) {
    $selection = Get-Content -LiteralPath $selectionPath -Raw | ConvertFrom-Json
    $lock = Get-Content -LiteralPath (Join-Path $bundleRoot 'artifacts.lock.json') -Raw | ConvertFrom-Json
    foreach ($kind in @('chat','embedding')) {
        if (-not $selection.$kind) { continue }
        $known = if ($kind -eq 'embedding') { @($lock.embeddingModel) } else { @($lock.chatModel) + @($lock.optionalChatModels) }
        $artifact = @($known | Where-Object { $_.file -eq $selection.$kind.file -and $_.sha256 -eq $selection.$kind.sha256 })
        if ($artifact.Count -ne 1) { throw 'Model selection is not a pinned artifact.' }
        $path = Resolve-BundlePath ('models/' + $artifact[0].file)
        if (-not (Test-Path -LiteralPath $path -PathType Leaf) -or (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $artifact[0].sha256) { throw 'Selected model is missing or modified.' }
        if ($kind -eq 'chat') { $config.modelPath = $path; $config.modelSha256 = $artifact[0].sha256 }
        else { $config.embeddingPath = $path; $config.embeddingSha256 = $artifact[0].sha256 }
    }
}
foreach ($entry in $manifest.files) {
    $file = Resolve-BundlePath $entry.path
    if ([IO.FileInfo]::new($file).Length -ne $entry.bytes) { throw "Bundle file size mismatch: $($entry.path)" }
    if ($VerifyIntegrity -and (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $entry.sha256) { throw "Bundle checksum mismatch: $($entry.path)" }
}
if ($PlanOnly) { [ordered]@{root=$bundleRoot;runtime=$config;nativeDirectory=$native;mode='EMBEDDED';database='External; launcher always uses -SkipDatabase';integrityVerified=[bool]$VerifyIntegrity} | ConvertTo-Json -Depth 4; return }
foreach ($key in @('modelPath','embeddingPath')) {
    if (-not (Test-Path -LiteralPath $config[$key] -PathType Leaf)) { throw "Missing $key. Run scripts/acquire-model.ps1 (see docs/compact-install.md)." }
}
# The target .env is deliberately loaded only here, after packaging, and never included in a bundle.
. "$PSScriptRoot/environment.ps1"
foreach ($key in @('HMJAI_DB_URL','HMJAI_DB_USER','HMJAI_DB_PASSWORD')) {
    if (-not [Environment]::GetEnvironmentVariable($key,'Process')) { throw "Set $key in the target .env or process environment before starting." }
}
if ($env:HMJAI_DB_URL -notmatch '^jdbc:postgresql://(localhost|127\.0\.0\.1|\[::1\]):[0-9]+/[^?\s]+(?:\?.*)?$') { throw 'Portable installation requires an explicit localhost PostgreSQL JDBC URL and port.' }
if ($env:HMJAI_SKIP_ADMIN_SEED -ne '1' -and (-not $env:HMJAI_ADMIN_USERNAME -or -not $env:HMJAI_ADMIN_PASSWORD)) { throw 'Set administrator seed credentials, or HMJAI_SKIP_ADMIN_SEED=1 for an already provisioned database.' }
$config | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $bundleRoot '.local/runtime.json') -Encoding UTF8
$env:HMJAI_RUNTIME_MODE = 'EMBEDDED'
$env:HMJAI_NATIVE_LIBRARY_DIRECTORY = $native
$env:HMJAI_MODEL_ROOTS = Resolve-BundlePath 'models'
& "$PSScriptRoot/start.ps1" -SkipDatabase -Port $Port
if (-not $?) { throw 'Portable launcher failed. Inspect .local/logs.' }
