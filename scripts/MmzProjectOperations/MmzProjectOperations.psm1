$ErrorActionPreference = 'Stop'
$projectRoot = Join-Path $env:ProgramData 'LegalDocumentGenerator'
$taskName = 'LegalDocumentGenerator-Mmz'
$backendScript = Join-Path $projectRoot 'runtime\mmz-backend.ps1'

function Get-ProjectTask {
    $task = Get-ScheduledTask -TaskPath '\' -TaskName $taskName
    if ($task.Triggers -or $task.State -notin @('Ready', 'Running', 'Queued')) {
        throw 'The Mmz project task must be enabled and have no automatic triggers.'
    }
    $task
}

function Test-ProjectHttps {
    $settings = Import-PowerShellDataFile (Join-Path $projectRoot 'operations.psd1')
    $origin = [uri]$settings.Origin
    if (-not $origin.IsAbsoluteUri -or $origin.Scheme -ne 'https' -or $origin.AbsolutePath -ne '/' -or
            $origin.UserInfo -or $origin.Query -or $origin.Fragment) {
        throw 'Set the approved project HTTPS origin in operations.psd1.'
    }
    $handler = [Net.Http.HttpClientHandler]::new()
    $handler.AllowAutoRedirect = $false
    $client = [Net.Http.HttpClient]::new($handler)
    $client.Timeout = [TimeSpan]::FromSeconds(4)
    try {
        $response = $client.GetAsync([uri]::new($origin, '/api/v1/me')).GetAwaiter().GetResult()
        try {
            if ([int]$response.StatusCode -ne 401) { return $false }
            $body = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
            return $body.error.code -eq 'UNAUTHENTICATED' -and ($body.requestId -as [guid]) -ne $null
        } finally {
            $response.Dispose()
        }
    } catch {
        return $false
    } finally {
        $client.Dispose()
    }
}

function Get-MmzProjectStatus {
    $task = Get-ProjectTask
    [pscustomobject]@{
        TaskState = [string]$task.State
        HttpsReady = Test-ProjectHttps
        LastTaskResult = (Get-ScheduledTaskInfo -InputObject $task).LastTaskResult
    }
}

function Wait-ProjectHttps {
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    do {
        $status = Get-MmzProjectStatus
        if ($status.TaskState -eq 'Running' -and $status.HttpsReady) { return $status }
        Start-Sleep -Seconds 1
    } while ([DateTime]::UtcNow -lt $deadline)
    throw 'Mmz HTTPS did not become ready. Check the project task result and protected service logs.'
}

function Invoke-ProjectStart {
    param([switch]$Restart)
    # This host-wide lock serializes operator actions across separate JEA sessions.
    $file = Join-Path $projectRoot 'control\backend.lock'
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
        throw 'The Mmz project control file has not been provisioned.'
    }
    try {
        $lock = [IO.File]::Open($file, 'Open', 'ReadWrite', 'None')
    } catch [IO.IOException] {
        throw 'Another operator is starting or restarting the Mmz backend. Check its status shortly.'
    }
    try {
        $task = Get-ProjectTask
        if ($Restart -and $task.State -in @('Running', 'Queued')) {
            & $backendScript -Action CheckDatabase | Out-Null
            Stop-ScheduledTask -InputObject $task
            $deadline = [DateTime]::UtcNow.AddSeconds(20)
            do {
                Start-Sleep -Seconds 1
                $task = Get-ProjectTask
            } while ($task.State -ne 'Ready' -and [DateTime]::UtcNow -lt $deadline)
            if ($task.State -ne 'Ready' -or (Test-ProjectHttps)) {
                throw 'The previous backend is still responding. Check the Mmz project task before retrying.'
            }
        }
        if ($task.State -eq 'Ready') {
            if (Test-ProjectHttps) {
                throw 'An existing HTTPS service is outside the project task. Check the deployment handoff.'
            }
            Start-ScheduledTask -InputObject $task
        }
        Wait-ProjectHttps
    } finally {
        $lock.Dispose()
    }
}

function Start-MmzProject { Invoke-ProjectStart }
function Restart-MmzProject { Invoke-ProjectStart -Restart }

function Get-MmzReleaseReceipt {
    param([Parameter(Mandatory)][guid]$Version)
    $file = Join-Path $projectRoot "approved-releases\$Version\registration.json"
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
        throw 'No trusted registration is available for this template version.'
    }
    [pscustomobject]@{ Version = $Version; RegistrationFileSha256 = (Get-FileHash -LiteralPath $file).Hash }
}

function Publish-MmzTemplate {
    param([Parameter(Mandatory)][guid]$Version)
    $operator = $PSSenderInfo.UserInfo.Identity.Name
    if (-not $operator -or $PSSenderInfo.ConfigurationName -ne $taskName) {
        throw 'Publication requires an authenticated Mmz project session.'
    }
    $receipt = Get-MmzReleaseReceipt -Version $Version
    $requestId = [guid]::NewGuid()
    # The configured JEA transcript records the authenticated user and joins the database audit by request ID.
    Write-Output "Mmz publication operator=$operator version=$Version requestId=$requestId registrationSha256=$($receipt.RegistrationFileSha256)"
    & $backendScript -Action Publish -Version $Version -RequestId $requestId
}

Add-Type -AssemblyName System.Net.Http
Export-ModuleMember -Function Get-MmzProjectStatus, Start-MmzProject, Restart-MmzProject,
    Get-MmzReleaseReceipt, Publish-MmzTemplate
