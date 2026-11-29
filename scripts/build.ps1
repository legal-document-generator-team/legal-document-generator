param(
    [ValidateSet('all', 'server', 'harmony')]
    [string]$Module = 'all'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'module-results.ps1')

Invoke-ModuleResult -Name 'server' -Selected ($Module -in @('all', 'server')) -Preflight {
    & (Join-Path $PSScriptRoot 'check-env.ps1') -Module server
} -Action {
    Write-Host '服务端：离线编译、测试和打包。'
    & mvn -o -B -ntp -f (Join-Path $root 'server/pom.xml') verify
}

Invoke-ModuleResult -Name 'harmony' -Selected ($Module -in @('all', 'harmony')) -Preflight {
    & (Join-Path $PSScriptRoot 'check-env.ps1') -Module harmony
} -Action {
    Write-Host '鸿蒙：编译 ArkTS 并构建 HAP；签名和设备运行须单独验证。'
    Push-Location (Join-Path $root 'client-harmony')
    try {
        & hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon
    } finally {
        Pop-Location
    }
}

exit (Complete-ModuleResults)
