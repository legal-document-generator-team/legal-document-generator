param(
    [ValidateSet('all', 'server', 'harmony')]
    [string]$Module = 'all'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot 'check-env.ps1') -Module $Module
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

if ($Module -in @('all', 'server')) {
    Write-Host '服务端：离线编译、测试和打包。'
    & mvn -o -B -ntp -f (Join-Path $root 'server/pom.xml') verify
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

if ($Module -in @('all', 'harmony')) {
    Write-Host '鸿蒙：编译 ArkTS 并构建 HAP；签名和设备运行须单独验证。'
    Push-Location (Join-Path $root 'client-harmony')
    try {
        & hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon
        $buildExitCode = $LASTEXITCODE
    } finally {
        Pop-Location
    }
    if ($buildExitCode -ne 0) { exit $buildExitCode }
}
exit 0
