#requires -Version 7
[CmdletBinding()]
param([switch]$SkipInstall)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
Push-Location -LiteralPath $root
try {
    $localDir = (New-Item -ItemType Directory -Force -Path '.local').FullName
    $dbSettings = Join-Path $localDir 'database.json'
    if (!$env:MALL_DB_URL -and (Test-Path -LiteralPath $dbSettings)) {
        $db = Get-Content -Raw -LiteralPath $dbSettings | ConvertFrom-Json
        $env:MALL_DB_URL = $db.url
        $env:MALL_DB_USER = $db.user
        $env:MALL_DB_PASSWORD = [IO.File]::ReadAllText((Join-Path $localDir 'db-password')).Trim()
    }
    foreach ($pair in @(@('MALL_ADMIN_PASSWORD','admin-password'), @('MALL_LOCAL_CLERK_PASSWORD','clerk-password'))) {
        if (![Environment]::GetEnvironmentVariable($pair[0])) {
            $file = Join-Path $localDir $pair[1]
            if (!(Test-Path -LiteralPath $file)) {
                [IO.File]::WriteAllText($file, [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(16)))
            }
            [Environment]::SetEnvironmentVariable($pair[0], [IO.File]::ReadAllText($file).Trim())
        }
    }
    if (!$SkipInstall) {
        npm ci --no-audit --no-fund
        if ($LASTEXITCODE) { throw '前端依赖安装失败' }
    }
    npm run build:mini
    if ($LASTEXITCODE) { throw '小程序编译失败' }
    npm run build:admin
    if ($LASTEXITCODE) { throw '后台编译失败' }
    mvn -B -f server/pom.xml package
    if ($LASTEXITCODE) { throw '服务端构建或测试失败' }
    Copy-Item -LiteralPath 'server/target/mall-server-0.1.0.jar' -Destination '.local/mall-running.jar' -ErrorAction Stop
    $env:SPRING_PROFILES_ACTIVE='local'
    Write-Host '账号 admin / clerk。自动生成的密码分别保存在 .local/admin-password 和 .local/clerk-password。'
    Write-Host '打开微信开发者工具，选择仓库根目录。管理后台默认在 http://127.0.0.1:18326/admin/ 。'
    java -jar .local/mall-running.jar
    if ($LASTEXITCODE) { throw '服务端已退出' }
} finally {
    Pop-Location
}
