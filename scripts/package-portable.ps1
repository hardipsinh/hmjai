param(
    [string]$OutputDirectory,
    [switch]$PlanOnly,
    [switch]$Zip,
    [switch]$AppOnly,
    [string]$RuntimeDirectory,
    [switch]$IncludeCandidate,
    [string]$CandidatePath,
    [string]$CandidateSha256
)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $root ('.local/bundles/hmjai-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')) }
$output = [IO.Path]::GetFullPath($OutputDirectory)
if ((Test-Path -LiteralPath $output) -or (Test-Path -LiteralPath ($output + '.zip')) -or (Test-Path -LiteralPath ($output + '.zip.sha256'))) { throw 'Output already exists. Choose a new bundle directory.' }
$lock = Get-Content -LiteralPath (Join-Path $root 'artifacts.lock.json') -Raw | ConvertFrom-Json
$runtime = Get-Content -LiteralPath (Join-Path $root '.local/runtime.json') -Raw | ConvertFrom-Json
function Assert-PlainPath([string]$Path) {
    $cursor = Get-Item -LiteralPath $Path -Force
    while ($cursor) {
        if ($cursor.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Linked paths are unsupported: $Path" }
        $parent = Split-Path -Parent $cursor.FullName
        $cursor = if ($parent) { Get-Item -LiteralPath $parent -Force } else { $null }
    }
}
function Assert-Hash([string]$Path, [string]$Expected) {
    if ($Expected -notmatch '^[a-fA-F0-9]{64}$') { throw "Missing trusted SHA-256 for $Path" }
    if ((Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -ne $Expected) { throw "SHA-256 mismatch: $Path" }
}
function Assert-BundledUi([string]$ApplicationJar) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $app=[IO.Compression.ZipFile]::OpenRead($ApplicationJar)
    try {
        $index=$app.GetEntry('BOOT-INF/classes/static/index.html')
        if (-not $index) { throw 'Rebuild the app: packaged frontend is missing from the application JAR.' }
        $reader=[IO.StreamReader]::new($index.Open())
        try { $html=$reader.ReadToEnd() } finally { $reader.Dispose() }
        foreach ($asset in [regex]::Matches($html,'(?:src|href)="/(assets/[^"?]+)(?:\?[^\"]*)?"')) {
            if (-not $app.GetEntry('BOOT-INF/classes/static/'+$asset.Groups[1].Value)) { throw "UI asset is missing from the application JAR: $($asset.Groups[1].Value)" }
        }
        $jarManifest=$app.GetEntry('META-INF/MANIFEST.MF')
        if (-not $jarManifest) { throw 'Rebuild the app: executable JAR manifest is missing.' }
        $manifestReader=[IO.StreamReader]::new($jarManifest.Open())
        try { $manifestText=$manifestReader.ReadToEnd() } finally { $manifestReader.Dispose() }
        if ($manifestText -notmatch '(?m)^Enable-Native-Access: ALL-UNNAMED\r?$') { throw 'Rebuild the app: direct java -jar native-access manifest entry is missing.' }
    } finally { $app.Dispose() }
}
function Write-ArchiveChecksum([string]$Archive) {
    $digest=(Get-FileHash -LiteralPath $Archive -Algorithm SHA256).Hash.ToLowerInvariant()
    ($digest+'  '+[IO.Path]::GetFileName($Archive)) | Set-Content -LiteralPath ($Archive+'.sha256') -Encoding ASCII
}
$archives = @(
    @{ path='.local/downloads/llama-b11960-bin-win-vulkan-x64.zip'; sha256=$lock.llamaVulkan.sha256; target='.local/tools/llama-b11960-vulkan'; expected='.local/tools/llama-b11960-vulkan/ggml-vulkan.dll' }
)
if ($lock.java.version -ne '25.0.5+8' -or $lock.llamaVulkan.version -ne 'b11960') { throw 'Portable runtime pins changed. Review this packaging script before proceeding.' }
if (-not $RuntimeDirectory) { $RuntimeDirectory = Join-Path $root '.local/tools/java-runtime25' }
$RuntimeDirectory = [IO.Path]::GetFullPath($RuntimeDirectory)
$models = @()
if ($AppOnly -and $IncludeCandidate) { throw 'AppOnly cannot include candidate models.' }
if (-not $AppOnly) {
if ([IO.Path]::GetFileName($runtime.modelPath) -ne $lock.chatModel.file) { throw 'Select the pinned 4B Instruct model before packaging.' }
$models = @(
    @{ source=$runtime.modelPath; target=('models/' + $lock.chatModel.file); sha256=$lock.chatModel.sha256 },
    @{ source=$runtime.embeddingPath; target=('models/' + $lock.embeddingModel.file); sha256=$lock.embeddingModel.sha256 }
)
}
if ($IncludeCandidate) {
    if (-not $CandidatePath -or $CandidateSha256 -notmatch '^[a-fA-F0-9]{64}$' -or [IO.Path]::GetExtension($CandidatePath) -ne '.gguf') { throw 'IncludeCandidate requires an explicit GGUF CandidatePath and independently verified CandidateSha256.' }
    $candidateTarget = 'models/candidates/' + [IO.Path]::GetFileName($CandidatePath)
    $models += @{source=[IO.Path]::GetFullPath($CandidatePath);target=$candidateTarget;sha256=$CandidateSha256}
} elseif ($CandidatePath -or $CandidateSha256) { throw 'Candidate parameters require -IncludeCandidate.' }
$files = @('scripts/start-portable.ps1','scripts/start.ps1','scripts/stop.ps1','scripts/restart-backend.ps1','scripts/environment.ps1','scripts/database.ps1','scripts/setup-database.ps1','scripts/acquire-model.ps1','docs/compact-install.md','docs/database-startup.md','artifacts.lock.json','backend/target/hmjai-0.1.0.jar','backend/src/main/resources/native/b11960-windows-x64.sha256')
$files += 'docs/third-party-notices.md'
$files += @('README-INSTALLATION.md','docs/direct-jar-install.md','docs/direct-jar-release-2026-11-13.md')
$configurationFiles = @(@{source='deployment/application.properties'; target='config/application.properties'})
$files += 'docs/public-web-verification-2026-11-05.md'
$files += 'docs/public-web-release-2026-11-05.md'
$files += 'docs/cloud-gpu-recommendation.md'
$files += 'docs/upgrade-reviewed-learning.md'
$files += 'docs/reviewed-learning.md'
$files += 'docs/reviewed-learning-verification-2026-11-05.md'
$files += @('README.md','CONTRIBUTING.md','docs/README.md','docs/public-web-search.md','docs/public-web-storage.md',
    'docs/admin-console.md','docs/project-concepts.md','docs/local-provider-integration.md','docs/operations.md',
    'docs/portable-install.md','docs/text-knowledge.md')
$files += @('VERIFICATION.md','docs/integrations/testcase-decision-requirements.md','docs/knowledge-learning-design.md',
    'docs/package-report-2026-11-05.md','docs/smaller-model-evaluation-2026-11-05.md',
    'docs/stronger-model-evaluation-2026-11-05.md','docs/verification-history-2026-11-04.md',
    'docs/testcase-automation.env.example')
if (Test-Path -LiteralPath (Join-Path $root 'docs/training.md')) { $files += 'docs/training.md' }
$trees = @('docs/licenses')
foreach ($relative in $files + $trees + @($archives | ForEach-Object { $_.path })) { Assert-PlainPath (Join-Path $root $relative) }
foreach ($entry in $configurationFiles) { Assert-PlainPath (Join-Path $root $entry.source) }
foreach ($model in $models) { Assert-PlainPath $model.source }
# Check the destination's existing ancestors without creating anything in preview mode.
$ancestor = Split-Path -Parent $output
while (-not (Test-Path -LiteralPath $ancestor)) { $ancestor = Split-Path -Parent $ancestor }
Assert-PlainPath $ancestor
foreach ($inputTree in (@($trees | ForEach-Object { Join-Path $root $_ }) + @($RuntimeDirectory))) {
    $source = [IO.Path]::GetFullPath($inputTree).TrimEnd('\') + '\'
    if (($output + '\').StartsWith($source, [StringComparison]::OrdinalIgnoreCase)) { throw 'Bundle destination cannot be inside an input tree.' }
}
$plan = [ordered]@{ output=$output; zip=[bool]$Zip; appOnly=[bool]$AppOnly; runtimeDirectory=$RuntimeDirectory; runtimeArchives=$archives; files=$files; configurationFiles=$configurationFiles; trees=$trees; models=@($models); database='External PostgreSQL 17+ with pgvector; no database or credentials included'; verification='Actual packaging verifies compact runtime inventory, built UI, pinned native archive and model hashes, then records every packaged file SHA-256.' }
if ($PlanOnly) { $plan | ConvertTo-Json -Depth 6; return }

# No builds, downloads, database queries, model processes, or source .env loading occur here.
Write-Host 'Verifying pinned runtime archives and models...'
foreach ($archive in $archives) { Assert-Hash (Join-Path $root $archive.path) $archive.sha256 }
foreach ($model in $models) { Assert-Hash $model.source $model.sha256 }
Assert-PlainPath $RuntimeDirectory
$runtimeManifest = Get-Content -LiteralPath (Join-Path $RuntimeDirectory 'runtime-manifest.json') -Raw | ConvertFrom-Json
if ($runtimeManifest.javaVersion -ne $lock.java.version -or $runtimeManifest.sourceArchiveSha256 -ne $lock.java.sha256) { throw 'Compact runtime provenance does not match the artifact lock.' }
$actualRuntimeFiles=@(Get-ChildItem -LiteralPath $RuntimeDirectory -Recurse -File | Where-Object Name -NE 'runtime-manifest.json')
if ($actualRuntimeFiles.Count -ne @($runtimeManifest.files).Count) { throw 'Compact runtime contains files outside its verified inventory.' }
foreach ($entry in $runtimeManifest.files) {
    $candidate = [IO.Path]::GetFullPath((Join-Path $RuntimeDirectory $entry.path))
    if (-not $candidate.StartsWith($RuntimeDirectory.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase)) { throw 'Unsafe compact runtime inventory path.' }
    Assert-PlainPath $candidate
    if ([IO.FileInfo]::new($candidate).Length -ne $entry.bytes) { throw 'Compact runtime file size mismatch.' }
    Assert-Hash $candidate $entry.sha256
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
Assert-BundledUi (Join-Path $root 'backend/target/hmjai-0.1.0.jar')
New-Item -ItemType Directory -Path $output | Out-Null
function Copy-PlainFile([string]$Source, [string]$Relative) {
    Assert-PlainPath $Source
    $destination = Join-Path $output $Relative
    New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
    Copy-Item -LiteralPath $Source -Destination $destination
}
function Copy-PlainTree([string]$Source, [string]$Relative) {
    Assert-PlainPath $Source
    Copy-PlainDirectory $Source ([IO.Path]::Combine($output,$Relative))
}
function Copy-PlainDirectory([string]$Source, [string]$Destination) {
    # The tree root's full ancestry is checked once. Every child is then checked
    # before traversal/copy, avoiding thousands of repeated PowerShell parent walks.
    [void][IO.Directory]::CreateDirectory($Destination)
    foreach ($entry in [IO.Directory]::EnumerateFileSystemEntries($Source)) {
        $attributes = [IO.File]::GetAttributes($entry)
        if ($attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Linked bundle input: $entry" }
        $name = [IO.Path]::GetFileName($entry)
        if ($name -match '^(\.env($|\.)|\.git$|\.local$|logs?$|histories$|history$)' -or $name -match '\.(log|db|sqlite|sqlite3)$') { continue }
        $target = [IO.Path]::Combine($Destination,$name)
        if ($attributes -band [IO.FileAttributes]::Directory) { Copy-PlainDirectory $entry $target }
        else { [IO.File]::Copy($entry,$target,$false) }
    }
}
Write-Host 'Copying application and compact Java runtime...'
foreach ($relative in $files) { Copy-PlainFile (Join-Path $root $relative) $relative }
foreach ($entry in $configurationFiles) { Copy-PlainFile (Join-Path $root $entry.source) $entry.target }
foreach ($relative in $trees) { Copy-PlainTree (Join-Path $root $relative) $relative }
Copy-PlainTree $RuntimeDirectory '.local/tools/java-runtime25'
[void][IO.Directory]::CreateDirectory((Join-Path $output 'models'))
Write-Host 'Copying and verifying GGUF models...'
foreach ($model in $models) { Copy-PlainFile $model.source $model.target; Assert-Hash (Join-Path $output $model.target) $model.sha256 }

Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach ($archive in $archives) {
    Write-Host "Expanding $($archive.path)..."
    $destination = [IO.Path]::GetFullPath([IO.Path]::Combine($output,$archive.target))
    $zipFile = [IO.Compression.ZipFile]::OpenRead((Join-Path $root $archive.path))
    try {
        foreach ($entry in $zipFile.Entries) {
            $target = [IO.Path]::GetFullPath([IO.Path]::Combine($destination,$entry.FullName))
            if (-not $target.StartsWith($destination.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)) { throw 'Unsafe path in pinned runtime archive.' }
            if ((($entry.ExternalAttributes -shr 16) -band 61440) -eq 40960) { throw 'Symbolic links in runtime archives are unsupported.' }
            if (-not $entry.Name) { [void][IO.Directory]::CreateDirectory($target); continue }
            [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target))
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $false)
        }
    } finally { $zipFile.Dispose() }
    if (-not (Test-Path -LiteralPath (Join-Path $output $archive.expected))) { throw 'Pinned runtime archive layout changed.' }
}
$nativeDirectory = '.local/tools/llama-b11960-vulkan'
foreach ($line in Get-Content -LiteralPath (Join-Path $output 'backend/src/main/resources/native/b11960-windows-x64.sha256')) {
    if ($line -match '^([a-f0-9]{64})  ([^\\/]+)$') {
        $native = Join-Path (Join-Path $output $nativeDirectory) $Matches[2]
        if (-not (Test-Path -LiteralPath $native)) { throw "Missing pinned native library: $native" }
        Assert-Hash $native $Matches[1]
    }
}
$manifest = [ordered]@{ format=2; appOnly=[bool]$AppOnly; createdAt=[datetime]::UtcNow.ToString('o'); javaHome='.local/tools/java-runtime25'; nativeDirectory=$nativeDirectory; llamaExe=($nativeDirectory + '/llama-server.exe'); modelPath=('models/'+$lock.chatModel.file); embeddingPath=('models/'+$lock.embeddingModel.file); modelSha256=$lock.chatModel.sha256; embeddingSha256=$lock.embeddingModel.sha256; runtimeVersions=@{java=$lock.java.version;llama=$lock.llamaVulkan.version}; sourceArchiveSha256=@($archives | ForEach-Object { @{path=$_.path;sha256=$_.sha256} }); files=@() }
$prefix = $output.TrimEnd('\') + '\'
Write-Host 'Hashing complete bundle inventory...'
$manifest.files = @(Get-ChildItem -LiteralPath $output -Recurse -File -Force | Sort-Object FullName | ForEach-Object { [ordered]@{ path=$_.FullName.Substring($prefix.Length).Replace('\','/'); bytes=$_.Length; sha256=(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant() } })
$manifest | ConvertTo-Json -Depth 7 | Set-Content -LiteralPath (Join-Path $output 'portable-manifest.json') -Encoding UTF8
if ($Zip) {
    Write-Host 'Creating portable ZIP...'
    $tar = Get-Command tar.exe -ErrorAction Stop
    & $tar.Source -a -c -f ($output + '.zip') -C (Split-Path -Parent $output) (Split-Path -Leaf $output)
    if ($LASTEXITCODE -ne 0) { throw 'ZIP creation failed. The unpacked bundle remains available.' }
    Write-ArchiveChecksum ($output+'.zip')
}
Write-Host "Portable bundle: $output"
Write-Host 'No credentials, database contents, logs, or user histories were exported. Configure the target machine using docs/compact-install.md.'
