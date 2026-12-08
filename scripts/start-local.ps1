#requires -Version 7
[CmdletBinding()]
param([switch]$SkipInstall,[switch]$SkipBuild)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
Push-Location -LiteralPath $root
try {
    $localDir=(New-Item -ItemType Directory -Force -Path '.local').FullName
    $runtimeFile=Join-Path $localDir 'runtime.json'
    if(!$env:JAVA_HOME -and (Test-Path -LiteralPath $runtimeFile)){
        $runtime=Get-Content -Raw -LiteralPath $runtimeFile | ConvertFrom-Json
        if($runtime.javaHome -and (Test-Path -LiteralPath (Join-Path $runtime.javaHome 'bin/java.exe'))){$env:JAVA_HOME=$runtime.javaHome}
    }
    if($env:JAVA_HOME){$env:Path=(Join-Path $env:JAVA_HOME 'bin')+';'+$env:Path}
    $port=if($env:MALL_PORT){[int]$env:MALL_PORT}else{18326}
    $listening=[Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    if($listening -contains $port){
        $current=Invoke-RestMethod -Uri "http://127.0.0.1:$port/api/info" -TimeoutSec 3
        if(!$current.local -or $current.application -ne 'qiao-mall'){throw "端口 $port 已由其他服务使用"}
        if($SkipBuild){Write-Host "商城已运行 http://127.0.0.1:$port/admin/";return}
        throw '商城正在运行。如需重新编译并替换版本，请先关闭当前商城服务。直接使用当前版本可加 -SkipBuild。'
    }
    $dbSettings=Join-Path $localDir 'database.json'
    if(!$env:MALL_DB_URL -and (Test-Path -LiteralPath $dbSettings)){
        $db=Get-Content -Raw -LiteralPath $dbSettings | ConvertFrom-Json
        $env:MALL_DB_URL=$db.url
        $env:MALL_DB_USER=$db.user
        $env:MALL_DB_PASSWORD=[IO.File]::ReadAllText((Join-Path $localDir 'db-password')).Trim()
        $dbEngine=Join-Path $localDir 'mysql-engine'
        $dbData=Join-Path $localDir 'mysql-data'
        if($db.url -match '^jdbc:mysql://127\.0\.0\.1:18328/' -and $listening -notcontains 18328 -and (Test-Path -LiteralPath (Join-Path $dbData 'mysql'))){
            $settings=[Diagnostics.ProcessStartInfo]::new((Join-Path $dbEngine 'bin/mysqld.exe'))
            $settings.UseShellExecute=$false
            $settings.CreateNoWindow=$true
            foreach($a in @("--basedir=$dbEngine","--datadir=$dbData",'--port=18328','--bind-address=127.0.0.1','--mysqlx=OFF')){$settings.ArgumentList.Add($a)}
            $dbProcess=[Diagnostics.Process]::Start($settings)
            $ready=$false
            for($i=0;$i -lt 80;$i++){
                if($dbProcess.HasExited){throw '本机商城数据库启动失败，请查看 MySQL 数据目录日志'}
                if([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 18328){$ready=$true;break}
                Start-Sleep -Milliseconds 250
            }
            if(!$ready){throw '本机商城数据库尚未就绪'}
        }
    }
    foreach($pair in @(@('MALL_ADMIN_PASSWORD','admin-password'),@('MALL_LOCAL_CLERK_PASSWORD','clerk-password'),@('MALL_LOCAL_MERCHANT_PASSWORD','merchant-password'))){
        if(![Environment]::GetEnvironmentVariable($pair[0])){
            $file=Join-Path $localDir $pair[1]
            if(!(Test-Path -LiteralPath $file)){[IO.File]::WriteAllText($file,[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(16)))}
            [Environment]::SetEnvironmentVariable($pair[0],[IO.File]::ReadAllText($file).Trim())
        }
    }
    $jar=Join-Path $localDir 'mall-running.jar'
    if(!$SkipBuild){
        if(!$SkipInstall){npm ci --no-audit --no-fund;if($LASTEXITCODE){throw '前端依赖安装失败'}}
        npm run build:mini
        if($LASTEXITCODE){throw '小程序编译失败'}
        npm run build:admin
        if($LASTEXITCODE){throw '后台编译失败'}
        mvn -B -f server/pom.xml package
        if($LASTEXITCODE){throw '服务端构建或测试失败'}
        Copy-Item -LiteralPath 'server/target/mall-server-0.1.0.jar' -Destination $jar
    }
    if(!(Test-Path -LiteralPath $jar)){throw '尚未生成商城服务包，请首次运行时省略 -SkipBuild'}
    $env:SPRING_PROFILES_ACTIVE='local'
    Write-Host "打开微信开发者工具，选择仓库根目录。后台地址 http://127.0.0.1:$port/admin/ 。"
    java -jar $jar
    if($LASTEXITCODE){throw '服务端已退出'}
} finally {Pop-Location}
