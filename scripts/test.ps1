param(
    [ValidateSet('all', 'server', 'harmony')]
    [string]$Module = 'all'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if ($Module -in @('all', 'server')) {
    & (Join-Path $PSScriptRoot 'check-env.ps1') -Module server
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & mvn -o -B -ntp -f (Join-Path $root 'server/pom.xml') test
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
if ($Module -in @('all', 'harmony')) {
    if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
        Write-Error '未找到 Node.js；请配置支持 stripTypeScriptTypes 的 Node.js 后重试。' -ErrorAction Continue
        exit 1
    }
    & node -e "if (typeof require('node:module').stripTypeScriptTypes !== 'function') process.exit(1)"
    if ($LASTEXITCODE -ne 0) {
        Write-Error '当前 Node.js 不支持 stripTypeScriptTypes；请使用支持该功能的版本（本机已验证 Node 24）。' -ErrorAction Continue
        exit 1
    }
    Write-Host '运行客户端纯逻辑测试；这不是鸿蒙设备测试。'
    & node --disable-warning=ExperimentalWarning --test (Join-Path $root 'client-harmony/tests/request-policy.test.mjs')
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
exit 0
