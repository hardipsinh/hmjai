param(
    [string]$JdkHome,
    [string]$OutputDirectory,
    [string]$ApplicationJar,
    [string]$NativeDirectory,
    [switch]$PlanOnly
)
$ErrorActionPreference='Stop'
$root=[IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$lock=Get-Content -LiteralPath (Join-Path $root 'artifacts.lock.json') -Raw | ConvertFrom-Json
if (-not $JdkHome) { $JdkHome=(Get-Content -LiteralPath (Join-Path $root '.local/runtime.json') -Raw | ConvertFrom-Json).javaHome }
if (-not $OutputDirectory) { $OutputDirectory=Join-Path $root '.local/tools/java-runtime25' }
if (-not $ApplicationJar) { $ApplicationJar=Join-Path $root 'backend/target/hmjai-0.1.0.jar' }
if (-not $NativeDirectory) { $NativeDirectory=Join-Path $root '.local/tools/llama-b11960-vulkan' }
$output=[IO.Path]::GetFullPath($OutputDirectory)
# jdeps cannot see JDBC service providers, reflective Spring beans, or optional TLS crypto providers.
$dynamicModules=@('java.base','java.compiler','java.desktop','java.instrument','java.management','java.naming','java.net.http','java.security.jgss','java.sql','jdk.charsets','jdk.crypto.ec','jdk.jfr','jdk.management','jdk.unsupported','jdk.zipfs')
$archive=Join-Path $root '.local/downloads/jdk25.zip'
if ($PlanOnly) { @{jdkHome=$JdkHome;output=$output;applicationJar=$ApplicationJar;dynamicModules=$dynamicModules;verifyPinnedJdk=$true;smokeNativeBackend=$true;tlsProbe=$lock.chatModel.distributionManifest} | ConvertTo-Json -Depth 4; return }
if (Test-Path -LiteralPath $output) { throw 'Runtime output already exists. Choose another directory; existing runtimes are never removed.' }
if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $lock.java.sha256) { throw 'Pinned JDK archive SHA-256 mismatch.' }
if (-not (Test-Path -LiteralPath (Join-Path $JdkHome 'bin/jlink.exe'))) { throw 'Runtime construction requires the pinned full JDK (build machine only).' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip=[IO.Compression.ZipFile]::OpenRead($archive)
try {
    Write-Host 'Verifying build JDK against the pinned archive...'
    foreach ($entry in $zip.Entries) {
        if (-not $entry.Name) { continue }
        $relative=($entry.FullName -split '/',2)[1]
        $file=Join-Path $JdkHome $relative
        if (-not (Test-Path -LiteralPath $file -PathType Leaf) -or [IO.FileInfo]::new($file).Length -ne $entry.Length) { throw "Build JDK differs from pinned archive: $relative" }
        $stream=$entry.Open(); $digest=[Security.Cryptography.SHA256]::Create()
        try { $expected=([BitConverter]::ToString($digest.ComputeHash($stream))).Replace('-','') }
        finally { $stream.Dispose(); $digest.Dispose() }
        if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $expected) { throw "Build JDK differs from pinned archive: $relative" }
    }
} finally { $zip.Dispose() }
$work=Join-Path $root ('.local/build/runtime-'+[guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($work)
try {
    [IO.Compression.ZipFile]::ExtractToDirectory($ApplicationJar,$work)
    $lib=Join-Path $work 'BOOT-INF/lib/*'; $classes=Join-Path $work 'BOOT-INF/classes'
    $dependencies=& (Join-Path $JdkHome 'bin/jdeps.exe') --ignore-missing-deps --recursive --multi-release 25 --print-module-deps --class-path $lib $classes
    if ($LASTEXITCODE -ne 0) { throw 'jdeps analysis failed.' }
    $moduleLine=@($dependencies | Where-Object { $_ -match '^java\.[a-z0-9.,_]+$' })
    if ($moduleLine.Count -ne 1) { throw 'Unexpected jdeps module analysis result.' }
    $modules=@($dynamicModules + ($moduleLine[0] -split ',') | Sort-Object -Unique)
    Write-Host ('Linking compact runtime modules: '+($modules -join ','))
    & (Join-Path $JdkHome 'bin/jlink.exe') --module-path (Join-Path $JdkHome 'jmods') --add-modules ($modules -join ',') --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output $output
    if ($LASTEXITCODE -ne 0) { throw 'jlink failed; inspect the incomplete output before removing it.' }
    $java=Join-Path $output 'bin/java.exe'
    $socketDirectory=Join-Path $root '.local/sockets'
    [void][IO.Directory]::CreateDirectory($socketDirectory)
    & $java --enable-native-access=ALL-UNNAMED ("-Djdk.net.unixdomain.tmpdir="+$socketDirectory) '-Dloader.main=com.hmjai.setup.RuntimeSmoke' -cp $ApplicationJar org.springframework.boot.loader.launch.PropertiesLauncher $NativeDirectory $lock.chatModel.distributionManifest
    if ($LASTEXITCODE -ne 0) { throw 'Compact Java smoke failed; runtime will not receive a verified manifest.' }
    $prefix=$output.TrimEnd('\')+'\'
    $inventory=@(Get-ChildItem -LiteralPath $output -Recurse -File | Sort-Object FullName | ForEach-Object { @{path=$_.FullName.Substring($prefix.Length).Replace('\','/');bytes=$_.Length;sha256=(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()} })
    @{format=1;javaVersion=$lock.java.version;sourceArchiveSha256=$lock.java.sha256;modules=$modules;smoke='FFM/native backend, TLS HTTPS handshake, HTTP, JDBC driver, management and beans';files=$inventory} | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $output 'runtime-manifest.json') -Encoding UTF8
    Write-Host "Verified compact runtime: $output"
} finally {
    $verifiedWork=[IO.Path]::GetFullPath($work)
    $buildRoot=[IO.Path]::GetFullPath((Join-Path $root '.local/build')).TrimEnd('\')+'\'
    if ($verifiedWork.StartsWith($buildRoot,[StringComparison]::OrdinalIgnoreCase)) { Remove-Item -LiteralPath $verifiedWork -Recurse -Force }
}
