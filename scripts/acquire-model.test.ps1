$ErrorActionPreference = 'Stop'
$testRoot = Join-Path $PSScriptRoot ('../.local/tests/model-' + [guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($testRoot)
$source = Join-Path $testRoot 'source.gguf'
[IO.File]::WriteAllText($source, 'GGUF-fixture')
$tokens=$null; $errors=$null
$ast=[Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'acquire-model.ps1'),[ref]$tokens,[ref]$errors)
foreach ($name in @('Install-VerifiedModel')) {
    $definition=$ast.Find({param($node) $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq $name},$true)
    if (-not $definition) { throw "Missing model helper: $name" }
    . ([scriptblock]::Create($definition.Extent.Text))
}
$artifact=@{file='model.gguf';sha256=(Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash;distributionUrl='https://invalid.example/model'}
$destination=Join-Path $testRoot 'installed.gguf'
Install-VerifiedModel $artifact $destination $source
if ((Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -ne $artifact.sha256) { throw 'Copied model was not verified.' }
$rejected=$false
try { Install-VerifiedModel (@{sha256=('0'*64);distributionUrl='https://invalid.example/model'}) (Join-Path $testRoot 'bad.gguf') $source } catch { $rejected=$_.Exception.Message -like '*SHA-256 mismatch*' }
if (-not $rejected -or (Test-Path (Join-Path $testRoot 'bad.gguf'))) { throw 'Corrupt model was installed.' }
Write-Output 'PASS model acquisition: valid local copy verified; wrong hash rejected before installation.'
