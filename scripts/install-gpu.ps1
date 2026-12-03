. "$PSScriptRoot/environment.ps1"
$lock = Get-Content -LiteralPath (Join-Path $ProjectRoot 'artifacts.lock.json') -Raw | ConvertFrom-Json
$artifact = $lock.llamaVulkan
$archive = Join-Path $LocalRoot 'downloads/llama-b11960-bin-win-vulkan-x64.zip'
$target = Join-Path $LocalRoot 'tools/llama-b11960-vulkan'
New-Item -ItemType Directory -Path (Split-Path $archive) -Force | Out-Null
if (-not (Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest -UseBasicParsing -Uri $artifact.url -OutFile "$archive.partial" -TimeoutSec 600
    if ((Get-FileHash -LiteralPath "$archive.partial" -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifact.sha256) { throw 'Vulkan archive checksum mismatch.' }
    Move-Item -LiteralPath "$archive.partial" -Destination $archive
}
if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifact.sha256) { throw 'Vulkan archive checksum mismatch.' }
if (-not (Test-Path -LiteralPath (Join-Path $target 'ggml-vulkan.dll'))) { Expand-Archive -LiteralPath $archive -DestinationPath $target }
$manifest = Get-Content -LiteralPath (Join-Path $ProjectRoot 'backend/src/main/resources/native/b11960-windows-x64.sha256')
foreach ($line in $manifest) {
    $parts = $line -split '  ',2
    $file = Join-Path $target $parts[1]
    if (Test-Path -LiteralPath $file) {
        if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() -ne $parts[0]) { throw "Native DLL checksum mismatch: $($parts[1])" }
    }
}
Write-Host "Verified Vulkan runtime: $target"
Write-Host 'In Administration, select this native library directory, Vulkan and Vulkan0. Restart Java when changing native directories after the first load.'
