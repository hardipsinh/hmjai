param([string]$BaseUrl='http://127.0.0.1:8080', [PSCredential]$Credential)
$ErrorActionPreference='Stop'
$projectDirectory=Split-Path -Parent $PSScriptRoot
. "$PSScriptRoot/api-session.ps1"
$session=New-HmjApiSession -BaseUrl $BaseUrl -Credential $Credential -RequireAdmin
$original=(Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/admin/config').settings
$selected=$original | ConvertTo-Json | ConvertFrom-Json
if(-not $selected.nativeLibraryDirectory) {
    $selected.nativeLibraryDirectory=Split-Path -Parent $selected.llamaExecutable
}
$reference='R'+[DateTime]::UtcNow.ToString('yyyyMMddHHmmss')
$schema=@{type='object';properties=@{relationship=@{type='string';enum=@('EQUIVALENT','CONTRADICTORY','UNCERTAIN')};explanation=@{type='string'}};required=@('relationship','explanation');additionalProperties=$false}
$cases=@(
    @{name='rewrite';request=@{text="Rewrite professionally in one sentence, preserving the order number, date and quantity: Order $reference needs 12 monitors delivered by 18 November 2026.";mode='OFFLINE'}},
    @{name='structured-negation';request=@{text="For order $reference, do these statements contradict? A: Delivery is approved. B: Delivery is not approved. Give the relationship and a short explanation.";mode='OFFLINE';responseSchema=$schema}}
)
$results=@()
try {
    foreach($mode in @('SERVER','EMBEDDED')) {
        $selected.runtimeMode=$mode
        $null=Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/admin/config' -Method PUT -Body $selected
        $null=Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/admin/models/activate' -Method POST
        $deadline=[DateTime]::UtcNow.AddSeconds(150)
        do {
            Start-Sleep -Milliseconds 300
            $runtime=(Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/admin/config').runtime
        } while($runtime.state -eq 'LOADING' -and [DateTime]::UtcNow -lt $deadline)
        if($runtime.state -ne 'READY' -or $runtime.runtimeMode -ne $mode -or $runtime.error) { throw "Activation failed: $($runtime|ConvertTo-Json -Compress)" }
        $listeners=@(Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue | Where-Object LocalPort -In 8081,8082 | Select-Object LocalAddress,LocalPort,OwningProcess)
        if($mode -eq 'EMBEDDED' -and $listeners.Count) { throw 'Embedded mode unexpectedly has inference listeners' }
        foreach($case in $cases) {
            $watch=[Diagnostics.Stopwatch]::StartNew()
            $response=Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/ask' -Method POST -Body $case.request
            $watch.Stop()
            if($response.metadata.runtimeMode -ne $mode -or $response.metadata.internetUsed -or $response.metadata.cacheHit) { throw 'Expected uncached offline generation in selected mode' }
            if($case.name -eq 'structured-negation' -and $response.output.relationship -ne 'CONTRADICTORY') { throw 'Incorrect structured comparison' }
            if($case.name -eq 'rewrite' -and ($response.output -notmatch '12' -or $response.output -notmatch '2026' -or $response.output -notmatch $reference)) { throw 'Rewrite did not preserve required information' }
            $results+=@{mode=$mode;name=$case.name;elapsedMs=$watch.ElapsedMilliseconds;request=$case.request;response=$response;inferenceListeners=$listeners}
            Write-Host "$mode / $($case.name): $($watch.ElapsedMilliseconds) ms"
        }
    }
} finally {
    # Keep the most recently activated mode. Restore only when explicitly requested by the operator.
    @{measuredAt=[DateTime]::UtcNow.ToString('o');reference=$reference;cases=$results} | ConvertTo-Json -Depth 20 |
        Set-Content (Join-Path $projectDirectory '.local/runtime-comparison.json') -Encoding utf8
}
Write-Host 'Runtime comparison passed; EMBEDDED remains active. Raw measurements: .local/runtime-comparison.json'
