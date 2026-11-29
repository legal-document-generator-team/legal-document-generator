param(
    [ValidateSet('all', 'server', 'harmony')]
    [string]$Module = 'all'
)

$ErrorActionPreference = 'Stop'
$missing = @()

# An all-module preflight must report each module even when one is blocked.
if ($Module -eq 'all') {
    $results = [ordered]@{}
    foreach ($name in @('server', 'harmony')) {
        try {
            & $PSCommandPath -Module $name
            $code = $LASTEXITCODE
        } catch {
            Write-Host ("{0} preflight error: {1}" -f $name, $_.Exception.Message)
            $code = 1
        }
        $results[$name] = if ($code -eq 0) { 'PASS' } else { 'BLOCKED' }
    }
    Write-Host 'Module preflight results:'
    foreach ($name in $results.Keys) {
        Write-Host ("{0}: {1}" -f $name, $results[$name])
    }
    if ($results.Values -contains 'BLOCKED') { exit 1 }
    exit 0
}

function Require-Command([string]$Name, [string]$Hint) {
    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
        $script:missing += "$Name：$Hint"
    } else {
        Write-Host "已找到 $Name"
    }
}

if ($Module -in @('all', 'server')) {
    Require-Command 'javac' '安装或选择 JDK 21，并在当前终端配置 PATH。'
    Require-Command 'mvn' '安装 Maven 并在当前终端配置 PATH。'
    if (Get-Command javac -ErrorAction SilentlyContinue) {
        $versionText = (& javac -version 2>&1 | Out-String).Trim()
        if ($LASTEXITCODE -ne 0 -or $versionText -notmatch 'javac\s+(\d+)') {
            $missing += '无法读取 JDK 版本。'
        } elseif ([int]$Matches[1] -lt 21) {
            $missing += "需要 JDK 21 或更高版本；当前为 $versionText。"
        } else {
            Write-Host $versionText
        }
    }
    if (Get-Command mvn -ErrorAction SilentlyContinue) {
        try {
            $mavenVersionText = (& mvn --version 2>&1 | Out-String)
            $mavenExitCode = $LASTEXITCODE
        } catch {
            $mavenVersionText = ''
            $mavenExitCode = 1
        }
        if ($mavenExitCode -ne 0 -or $mavenVersionText -notmatch 'Java version:\s+(\d+)') {
            $missing += 'Maven 无法启动或无法识别其 Java 版本；请检查当前终端的 JAVA_HOME 和 Maven 配置。'
        } elseif ([int]$Matches[1] -lt 21) {
            $missing += 'Maven 正在使用低于 21 的 Java；请在当前终端选择 JDK 21 或更高版本。'
        } else {
            Write-Host ("Maven 使用的 Java 主版本：{0}" -f $Matches[1])
        }
    }
}

if ($Module -in @('all', 'harmony')) {
    Require-Command 'hvigorw' '使用配套 DevEco Studio / Command Line Tools，并在当前终端配置 PATH 与 SDK。'
}

if ($missing.Count -gt 0) {
    $missing | ForEach-Object { Write-Error $_ -ErrorAction Continue }
    exit 1
}
Write-Host '命令存在；SDK、签名、设备和数据库可用性仍须分别验证。'
exit 0
