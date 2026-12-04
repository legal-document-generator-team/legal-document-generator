[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateSet('CheckDatabase', 'Serve', 'Publish')]
    [string]$Action,
    [guid]$Version,
    [guid]$RequestId
)

$ErrorActionPreference = 'Stop'
$projectRoot = Join-Path $env:ProgramData 'LegalDocumentGenerator'
$settings = Import-PowerShellDataFile (Join-Path $projectRoot 'operations.psd1')
$java = $settings.JavaExe
if (-not [IO.Path]::IsPathRooted($java) -or -not (Test-Path -LiteralPath $java -PathType Leaf)) {
    throw 'Set the approved Java executable in operations.psd1.'
}
$javaArguments = @('-jar', (Join-Path $projectRoot 'runtime\server.jar'))

switch ($Action) {
    'CheckDatabase' { $javaArguments += '--project-operation=check-database' }
    'Serve' { $javaArguments += '--spring.profiles.active=d01-backend' }
    'Publish' {
        if ($Version -eq [guid]::Empty -or $RequestId -eq [guid]::Empty) {
            throw 'A template version and request ID are required.'
        }
        $javaArguments += @('--project-operation=publish', $Version.ToString(), $RequestId.ToString())
    }
}

$env:PROJECT_RELEASE_ROOT = Join-Path $projectRoot 'approved-releases'
$failureMessage = 'Mmz operation failed. Check the protected deployment settings.'
try {
    & {
        # The deployment owner configures this injector on the host under its protected ACL.
        . (Join-Path $projectRoot 'private\database.ps1') *> $null
        if ($Action -eq 'Serve') {
            . (Join-Path $projectRoot 'private\runtime.ps1') *> $null
            $javaArguments += "--logging.file.name=$(Join-Path $projectRoot 'logs\backend.log')"
            if ($env:PROJECT_COURT_ASSETS) {
                $javaArguments += "--legal.d01.court-template-directory=$env:PROJECT_COURT_ASSETS"
            }
        }
        if ($Action -eq 'Publish') {
            . (Join-Path $projectRoot 'private\publisher.ps1') *> $null
        }
        if ($Action -eq 'Serve') {
            & $java -jar $javaArguments[1] '--project-operation=check-database'
            if ($LASTEXITCODE -ne 0) { throw 'Database preflight failed.' }
        }
        & $java @javaArguments
        if ($LASTEXITCODE -ne 0) { throw 'Java operation failed.' }
    }
} catch {
    throw $failureMessage
} finally {
    foreach ($key in @('LEGAL_DB_PASSWORD', 'D01_HTTPS_KEYSTORE_PASSWORD', 'LEGAL_D01_MODEL_API_KEY',
            'PROJECT_PUBLISHER_PASSWORD')) {
        [Environment]::SetEnvironmentVariable($key, $null, 'Process')
    }
}
