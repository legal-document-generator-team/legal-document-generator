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
    & mvn -o -B -ntp -f (Join-Path $root 'server/pom.xml') test
}

Invoke-ModuleResult -Name 'harmony' -Selected ($Module -in @('all', 'harmony')) -Preflight {
    if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
        Write-Host '未找到 Node.js；请配置支持 stripTypeScriptTypes 的 Node.js 后重试。'
        $global:LASTEXITCODE = 1
    } else {
        & node -e "if (typeof require('node:module').stripTypeScriptTypes !== 'function') process.exit(1)"
        if ($LASTEXITCODE -ne 0) {
            Write-Host '当前 Node.js 不支持 stripTypeScriptTypes；请使用支持该功能的版本（本机已验证 Node 24）。'
        }
    }
} -Action {
    Write-Host '运行客户端纯逻辑测试；这不是鸿蒙设备测试。'
    & node --disable-warning=ExperimentalWarning --test (Join-Path $root 'client-harmony/tests/request-policy.test.mjs')
}

exit (Complete-ModuleResults)
