function New-HmjApiSession {
    param([string]$BaseUrl='http://127.0.0.1:8080', [PSCredential]$Credential, [switch]$RequireAdmin)
    $uri=[uri]$BaseUrl
    if ($uri.Scheme -ne 'http' -or $uri.Host -notin @('127.0.0.1','localhost','[::1]') -or $uri.AbsolutePath -ne '/' -or $uri.UserInfo) { throw 'Demo API tools require a loopback HTTP base URL.' }
    if ($RequireAdmin -and -not $Credential) { throw 'This operation requires -Credential (Get-Credential) for an administrator.' }
    $session=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    if ($Credential) {
        $body=@{username=$Credential.UserName;password=$Credential.GetNetworkCredential().Password}
        $actor=Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/auth/login' -Method POST -Body $body
    } else {
        $actor=Invoke-HmjApi -BaseUrl $BaseUrl -Session $session -Path '/api/v1/auth/guest' -Method POST
    }
    if ($RequireAdmin -and $actor.role -ne 'ADMIN') { throw 'An administrator account is required.' }
    return $session
}
function Invoke-HmjApi {
    param([string]$BaseUrl='http://127.0.0.1:8080', [Parameter(Mandatory)]$Session,
          [Parameter(Mandatory)][string]$Path, [string]$Method='GET', $Body, [int]$TimeoutSec=360)
    if (-not $Path.StartsWith('/') -or $Path.StartsWith('//')) { throw 'Expected an API-relative path.' }
    $parameters=@{Uri=($BaseUrl.TrimEnd('/')+$Path);WebSession=$Session;Method=$Method;TimeoutSec=$TimeoutSec;MaximumRedirection=0}
    if ($Method -notin @('GET','HEAD','OPTIONS')) {
        $csrf=Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/')+'/api/v1/auth/csrf') -WebSession $Session -TimeoutSec 10 -MaximumRedirection 0
        $parameters.Headers=@{$csrf.headerName=$csrf.token}
    }
    if ($null -ne $Body) { $parameters.ContentType='application/json'; $parameters.Body=$Body|ConvertTo-Json -Depth 30 }
    Invoke-RestMethod @parameters
}
