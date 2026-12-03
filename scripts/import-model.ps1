param(
    [Parameter(Mandatory)][ValidateSet('chat','embedding')][string]$Kind,
    [Parameter(Mandatory)][string]$Path,
    [Parameter(Mandatory)][ValidatePattern('^[a-fA-F0-9]{64}$')][string]$Sha256
)
. "$PSScriptRoot/environment.ps1"
$config = Get-HmjEnvironment
$source = (Resolve-Path -LiteralPath $Path).Path
$actual = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actual -ne $Sha256.ToLowerInvariant()) { throw 'Model SHA-256 does not match the independently supplied checksum.' }
$stream = [IO.File]::OpenRead($source)
try { $magic = New-Object byte[] 4; if ($stream.Read($magic,0,4) -ne 4 -or [Text.Encoding]::ASCII.GetString($magic) -ne 'GGUF') { throw 'File is not a GGUF artifact.' } } finally { $stream.Dispose() }
$target = if ($Kind -eq 'chat') { $config.modelPath } else { $config.embeddingPath }
if ($source -ne $target) {
    if (Test-Path -LiteralPath $target) { throw "Destination already exists: $target. Resolve the existing artifact explicitly first." }
    Copy-Item -LiteralPath $source -Destination $target
}
if ($Kind -eq 'chat') { $config.modelSha256 = $actual } else { $config.embeddingSha256 = $actual }
$config | ConvertTo-Json | Set-Content -LiteralPath $RuntimeConfigPath -Encoding UTF8
@{kind=$Kind;sha256=$actual;verification='User-supplied checksum; verify model identity against upstream model card';importedAt=[DateTime]::UtcNow.ToString('o')} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $LocalRoot "$Kind-import.manifest.json") -Encoding UTF8
Write-Host 'Checksum verified and artifact imported. Use only the model identity specified by artifacts.lock.json.'
