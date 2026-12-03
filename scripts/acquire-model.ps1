param(
    [string]$Model = 'chat',
    [string]$SourcePath,
    [switch]$PlanOnly
)
$ErrorActionPreference = 'Stop'
function Install-VerifiedModel($Artifact, [string]$Destination, [string]$Source) {
    if ($Artifact.sha256 -notmatch '^[a-fA-F0-9]{64}$') { throw 'Missing pinned model SHA-256.' }
    $cursor = [IO.Path]::GetFullPath($Destination)
    while ($cursor) {
        if ((Test-Path -LiteralPath $cursor) -and ([IO.File]::GetAttributes($cursor) -band [IO.FileAttributes]::ReparsePoint)) { throw 'Linked model destinations are unsupported.' }
        $cursor = [IO.Path]::GetDirectoryName($cursor)
    }
    if (Test-Path -LiteralPath $Destination) {
        if ((Get-FileHash -LiteralPath $Destination -Algorithm SHA256).Hash -ne $Artifact.sha256) { throw 'Existing model SHA-256 mismatch; choose another destination or remove it explicitly.' }
        return
    }
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Destination))
    $partial = $Destination + '.' + [guid]::NewGuid().ToString('N') + '.partial'
    try {
        if ($Source) {
            if ((Get-FileHash -LiteralPath $Source -Algorithm SHA256).Hash -ne $Artifact.sha256) { throw 'Source model SHA-256 mismatch.' }
            Copy-Item -LiteralPath $Source -Destination $partial
        } else {
            if ($Artifact.distributionUrl -notmatch '^https://') { throw 'Model download requires HTTPS.' }
            # Use the operating system certificate trust; never disable TLS verification.
            Invoke-WebRequest -UseBasicParsing -Uri $Artifact.distributionUrl -OutFile $partial -TimeoutSec 7200
        }
        if ((Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash -ne $Artifact.sha256) { throw 'Downloaded/copied model SHA-256 mismatch.' }
        Move-Item -LiteralPath $partial -Destination $Destination
    } finally { if (Test-Path -LiteralPath $partial) { Remove-Item -LiteralPath $partial -Force } }
}
$root = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$lock = Get-Content -LiteralPath (Join-Path $root 'artifacts.lock.json') -Raw | ConvertFrom-Json
$kind = 'chat'
if ($Model -eq 'chat') { $artifact=$lock.chatModel }
elseif ($Model -eq 'embedding') { $artifact=$lock.embeddingModel; $kind='embedding' }
else {
    $selected = @(@($lock.chatModel) + @($lock.optionalChatModels) | Where-Object { $_.identity -eq $Model -or $_.file -eq $Model })
    if ($selected.Count -ne 1) { throw 'Unknown model. Select chat, embedding, or a model identity pinned in artifacts.lock.json.' }
    $artifact=$selected[0]
}
if ([IO.Path]::GetFileName($artifact.file) -ne $artifact.file) { throw 'Unsafe model filename in artifact lock.' }
$destination=Join-Path $root ('models/' + $artifact.file)
if ($PlanOnly) { [ordered]@{model=$artifact.identity;destination=$destination;source=$SourcePath;url=$artifact.distributionUrl;sha256=$artifact.sha256} | ConvertTo-Json; return }
Install-VerifiedModel $artifact $destination $SourcePath
$selectionPath=Join-Path $root '.local/model-selection.json'
$selection=@{}
if (Test-Path -LiteralPath $selectionPath) {
    $prior=Get-Content -LiteralPath $selectionPath -Raw | ConvertFrom-Json
    foreach ($key in @('chat','embedding')) { if ($prior.$key) { $selection[$key]=$prior.$key } }
}
$selection[$kind]=@{file=$artifact.file;sha256=$artifact.sha256}
[void][IO.Directory]::CreateDirectory((Join-Path $root '.local'))
$selection | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $selectionPath -Encoding UTF8
Write-Host "Verified and selected $($artifact.file)."
