# Shared orchestration for build.ps1 and test.ps1. Each selected module has
# its own preflight and action, so neither failure suppresses the other.
$script:moduleResults = [ordered]@{}

function Invoke-ModuleResult {
    param(
        [string]$Name,
        [bool]$Selected,
        [scriptblock]$Preflight,
        [scriptblock]$Action
    )

    if (-not $Selected) {
        $script:moduleResults[$Name] = @{ Status = 'NOT_RUN'; Code = $null }
        return
    }

    try {
        $global:LASTEXITCODE = 0
        & $Preflight | Out-Host
        $code = $LASTEXITCODE
    } catch {
        Write-Host ("{0} preflight error: {1}" -f $Name, $_.Exception.Message)
        $code = 1
    }
    if ($code -ne 0) {
        $script:moduleResults[$Name] = @{ Status = 'BLOCKED'; Code = $code }
        return
    }

    try {
        $global:LASTEXITCODE = 0
        & $Action | Out-Host
        $code = $LASTEXITCODE
    } catch {
        Write-Host ("{0} execution error: {1}" -f $Name, $_.Exception.Message)
        $code = 1
    }
    $status = if ($code -eq 0) { 'PASS' } else { 'FAIL' }
    $script:moduleResults[$Name] = @{ Status = $status; Code = $code }
}

function Complete-ModuleResults {
    Write-Host 'Module results:'
    foreach ($name in $script:moduleResults.Keys) {
        $result = $script:moduleResults[$name]
        if ($null -eq $result.Code) {
            Write-Host ("{0}: {1}" -f $name, $result.Status)
        } else {
            Write-Host ("{0}: {1} (exit code {2})" -f $name, $result.Status, $result.Code)
        }
    }

    # Prefer an actual action failure over a blocked preflight; if both
    # actions failed, retain the first failure and print both codes above.
    foreach ($status in @('FAIL', 'BLOCKED')) {
        foreach ($result in $script:moduleResults.Values) {
            if ($result.Status -eq $status) { return $result.Code }
        }
    }
    return 0
}
