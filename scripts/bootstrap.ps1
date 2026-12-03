param([switch]$SkipModels)
. "$PSScriptRoot/environment.ps1"
$lock = Get-Content -LiteralPath (Join-Path $ProjectRoot 'artifacts.lock.json') -Raw | ConvertFrom-Json
$downloadDirectory = Join-Path $LocalRoot 'downloads'
$toolsDirectory = Join-Path $LocalRoot 'tools'
$modelDirectory = 'D:\Development\models\hmjai'
foreach ($directory in @($LocalRoot, $downloadDirectory, $toolsDirectory, $modelDirectory)) {
    New-Item -ItemType Directory -Path $directory -Force | Out-Null
}

function Get-VerifiedArchive {
    param($Artifact, [string]$Archive, [string]$Destination, [string]$ExpectedExecutable)
    if (-not (Test-Path -LiteralPath $Archive)) {
        Write-Host "Downloading $($Artifact.url)"
        $temporary = "$Archive.partial"
        Invoke-WebRequest -UseBasicParsing -Uri $Artifact.url -OutFile $temporary -TimeoutSec 600
        if ((Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash.ToLowerInvariant() -ne $Artifact.sha256) {
            throw "Checksum mismatch for $($Artifact.url). The partial artifact was not installed."
        }
        Move-Item -LiteralPath $temporary -Destination $Archive -Force
    }
    if ((Get-FileHash -LiteralPath $Archive -Algorithm SHA256).Hash.ToLowerInvariant() -ne $Artifact.sha256) {
        throw "Existing archive checksum mismatch: $Archive"
    }
    if (-not (Test-Path -LiteralPath $ExpectedExecutable)) {
        Expand-Archive -LiteralPath $Archive -DestinationPath $Destination -Force
    }
}

$javaHome = 'D:\soft\hmjai-jdk25\jdk-25.0.5+8'
$nodeHome = Join-Path $toolsDirectory 'node-v24.22.2-win-x64'
$llamaDirectory = Join-Path $toolsDirectory 'llama-b11960'
Get-VerifiedArchive $lock.java (Join-Path $downloadDirectory 'jdk25.zip') 'D:\soft\hmjai-jdk25' (Join-Path $javaHome 'bin/java.exe')
Get-VerifiedArchive $lock.node (Join-Path $downloadDirectory 'node-v24.22.2-win-x64.zip') $toolsDirectory (Join-Path $nodeHome 'node.exe')
Get-VerifiedArchive $lock.llama (Join-Path $downloadDirectory 'llama-b11960-bin-win-cpu-x64.zip') $llamaDirectory (Join-Path $llamaDirectory 'llama-server.exe')

$config = [ordered]@{
    javaHome = $javaHome
    nodeHome = $nodeHome
    llamaExe = Join-Path $llamaDirectory 'llama-server.exe'
    modelPath = Join-Path $modelDirectory $lock.chatModel.file
    embeddingPath = Join-Path $modelDirectory $lock.embeddingModel.file
    modelSha256 = $null
    embeddingSha256 = $null
}
if (Test-Path -LiteralPath $RuntimeConfigPath) {
    $previousConfig = Get-Content -LiteralPath $RuntimeConfigPath -Raw | ConvertFrom-Json
    $config.modelSha256 = $previousConfig.modelSha256
    $config.embeddingSha256 = $previousConfig.embeddingSha256
}
$config | ConvertTo-Json | Set-Content -LiteralPath $RuntimeConfigPath -Encoding UTF8

function Get-VerifiedModel {
    param($Model, [string]$Target, [string]$HashKey)
    if ($Model.distributionUrl -and $Model.sha256) {
        if (-not (Test-Path -LiteralPath $Target)) {
            & curl.exe --fail --location --retry 2 --connect-timeout 20 --continue-at - --output "$Target.partial" $Model.distributionUrl
            if ($LASTEXITCODE -ne 0) { throw 'Model transfer failed from the pinned distribution.' }
            if ((Get-FileHash -LiteralPath "$Target.partial" -Algorithm SHA256).Hash.ToLowerInvariant() -ne $Model.sha256) { throw 'Downloaded model checksum mismatch.' }
            Move-Item -LiteralPath "$Target.partial" -Destination $Target -Force
        }
        if ((Get-FileHash -LiteralPath $Target -Algorithm SHA256).Hash.ToLowerInvariant() -ne $Model.sha256) { throw 'Existing model checksum mismatch.' }
        $config[$HashKey] = $Model.sha256
        @{source=$Model.distributionManifest;sha256=$Model.sha256;model=$Model.identity;verifiedAt=[DateTime]::UtcNow.ToString('o')} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $LocalRoot "$HashKey.manifest.json") -Encoding UTF8
        $config | ConvertTo-Json | Set-Content -LiteralPath $RuntimeConfigPath -Encoding UTF8
        return
    }
    # Files metadata includes the upstream LFS SHA-256. Pin the commit for the transfer.
    $metadataUrl = "https://huggingface.co/api/models/$($Model.repository)?blobs=true"
    $metadata = Invoke-RestMethod -Uri $metadataUrl -TimeoutSec 30
    $file = $metadata.siblings | Where-Object rfilename -EQ $Model.file | Select-Object -First 1
    if (-not $file -or -not $file.lfs.sha256 -or $file.lfs.sha256 -notmatch '^[0-9a-f]{64}$' -or -not $metadata.sha) {
        throw "No verifiable upstream metadata for $($Model.repository)/$($Model.file). No substitute model will be installed."
    }
    $expected = $file.lfs.sha256
    if (-not (Test-Path -LiteralPath $Target)) {
        $uri = "https://huggingface.co/$($Model.repository)/resolve/$($metadata.sha)/$($Model.file)"
        Write-Host "Downloading pinned model $($Model.identity) ($($metadata.sha))"
        & curl.exe --fail --location --retry 2 --connect-timeout 20 --output "$Target.partial" $uri
        if ($LASTEXITCODE -ne 0) { throw "Model transfer failed: $uri" }
        if ((Get-FileHash -LiteralPath "$Target.partial" -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {
            throw "Model checksum mismatch: $($Model.identity)"
        }
        Move-Item -LiteralPath "$Target.partial" -Destination $Target -Force
    }
    if ((Get-FileHash -LiteralPath $Target -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {
        throw "Existing model checksum mismatch: $Target"
    }
    $config[$HashKey] = $expected
    $entry = [ordered]@{ repository=$Model.repository; file=$Model.file; revision=$metadata.sha; sha256=$expected; verifiedAt=[DateTime]::UtcNow.ToString('o') }
    $entry | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $LocalRoot "$HashKey.manifest.json") -Encoding UTF8
    $config | ConvertTo-Json | Set-Content -LiteralPath $RuntimeConfigPath -Encoding UTF8
}

if (-not $SkipModels) {
    $failures = @()
    foreach ($modelTask in @(@($lock.chatModel, $config.modelPath, 'modelSha256'), @($lock.embeddingModel, $config.embeddingPath, 'embeddingSha256'))) {
        try { Get-VerifiedModel $modelTask[0] $modelTask[1] $modelTask[2] } catch { $failures += $_.Exception.Message; Write-Warning $_.Exception.Message }
    }
    if ($failures.Count) { throw 'Toolchains installed, but model acquisition is incomplete. Fix connectivity to huggingface.co, rerun bootstrap, or use import-model.ps1 with independently verified artifacts.' }
}
Write-Host 'Project toolchains verified. Global Java and Node settings were not changed.'
