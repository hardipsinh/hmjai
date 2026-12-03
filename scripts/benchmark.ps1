param([string]$BaseUrl='http://127.0.0.1:8080', [PSCredential]$Credential)
. "$PSScriptRoot/environment.ps1"
$null = Get-HmjEnvironment
. "$PSScriptRoot/api-session.ps1"
$session=New-HmjApiSession -BaseUrl $BaseUrl -Credential $Credential
$results = @()
function Measure-Ask {
    param([string]$Name, [hashtable]$Request)
    $watch = [Diagnostics.Stopwatch]::StartNew()
    $response = Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/ask' -Method POST -Body $Request
    $watch.Stop()
    $script:results += [ordered]@{name=$Name;elapsedMs=$watch.ElapsedMilliseconds;request=$Request;response=$response}
    Write-Host "$Name`: $($watch.ElapsedMilliseconds) ms; cache=$($response.metadata.cacheHit); internet=$($response.metadata.internetUsed)"
    return $response
}
$prompt='Explain this sentence in one sentence, then rewrite it clearly: Delivery is contingent upon receipt of payment.'
$first = Measure-Ask 'explain-and-rewrite' @{text=$prompt;mode='OFFLINE'}
if ($first.outputFormat -ne 'TEXT' -or [string]::IsNullOrWhiteSpace($first.output)) { throw 'Expected a completed text answer.' }
$schema=@{type='object';properties=@{relationship=@{type='string';enum=@('EQUIVALENT','CONTRADICTORY','UNCERTAIN')};explanation=@{type='string'}};required=@('relationship','explanation');additionalProperties=$false}
$comparison=Measure-Ask 'negation-json' @{text='Do these sentences contradict each other? A: The meeting is on Monday. B: The meeting is not on Monday. Return the relationship and a brief explanation.';mode='OFFLINE';responseSchema=$schema}
if($comparison.outputFormat -ne 'JSON' -or $comparison.output.relationship -ne 'CONTRADICTORY'){throw 'Negation comparison did not produce the expected structured result.'}
$repeat=Measure-Ask 'exact-repeat-new-conversation' @{text=$prompt;mode='OFFLINE'}
if(-not $repeat.metadata.cacheHit){throw 'Expected an exact persisted cache hit.'}
$followup=Measure-Ask 'conversation-follow-up' @{text='What must happen before delivery? Answer in one short sentence.';conversationId=$first.conversationId;mode='OFFLINE'}
$history=Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path "/api/v1/conversations/$($first.conversationId)/messages"
if(@($history).Count -ne 4){throw 'Expected both successful turns to be persisted.'}
foreach($result in $results){if($result.response.metadata.internetUsed){throw 'Offline benchmark unexpectedly reported internet use.'}}
$artifact=[ordered]@{measuredAt=[DateTime]::UtcNow.ToString('o');runtimeStatus=(Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/status');cases=$results}
$artifact | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath (Join-Path $LocalRoot 'benchmark.json') -Encoding UTF8
Write-Host 'Real model benchmark and persistent-history checks passed. Measurements: .local/benchmark.json'
