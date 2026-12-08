#requires -Version 7
[CmdletBinding()]
param([string]$OutputDirectory, [string]$DumpExecutable)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$local=Join-Path $root '.local'
if (!$OutputDirectory) { $OutputDirectory=Join-Path $local 'backups' }
if (!$DumpExecutable) {
    $DumpExecutable=Join-Path $local 'mysql-engine/bin/mysqldump.exe'
    if (!(Test-Path -LiteralPath $DumpExecutable)) { $DumpExecutable=(Get-Command mysqldump -ErrorAction Stop).Source }
}
$config=Get-Content -LiteralPath (Join-Path $local 'database.json') -Raw | ConvertFrom-Json
if ($config.url -notmatch '^jdbc:mysql://(?<server>[^:/?]+)(?::(?<port>[0-9]+))?/(?<database>[A-Za-z0-9_]+)(?:\?|$)') { throw '本机 MySQL 连接配置无效' }
$dbServer=$Matches.server
$dbPort=if($Matches.port){$Matches.port}else{'3306'}
$dbName=$Matches.database
$backup=(New-Item -ItemType Directory -Force -Path (Join-Path $OutputDirectory ((Get-Date -Format 'yyyyMMdd-HHmmss')+'-'+[Guid]::NewGuid().ToString('N').Substring(0,6)))).FullName
$sql=Join-Path $backup 'database.sql'
$process=[Diagnostics.ProcessStartInfo]::new($DumpExecutable)
$process.UseShellExecute=$false
$process.CreateNoWindow=$true
$process.Environment['MYSQL_PWD']=[IO.File]::ReadAllText((Join-Path $local 'db-password')).Trim()
foreach($arg in @('--protocol=TCP',"--host=$dbServer","--port=$dbPort","--user=$($config.user)",'--single-transaction','--skip-lock-tables','--no-tablespaces','--hex-blob','--set-gtid-purged=OFF','--default-character-set=utf8mb4',"--result-file=$sql",$dbName)) { $process.ArgumentList.Add($arg) }
$child=[Diagnostics.Process]::Start($process)
$child.WaitForExit()
if($child.ExitCode -ne 0){throw '本机数据库备份失败，本目录未生成完整清单'}
$media=if($env:MALL_UPLOAD_DIR){[IO.Path]::GetFullPath($env:MALL_UPLOAD_DIR,$root)}else{Join-Path $local 'media'}
$dest=(New-Item -ItemType Directory -Path (Join-Path $backup 'media')).FullName
$assets=@()
if(Test-Path -LiteralPath $media){
    foreach($file in Get-ChildItem -File -Recurse -LiteralPath $media){
        $rel=[IO.Path]::GetRelativePath($media,$file.FullName)
        $target=Join-Path $dest $rel
        [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target)) | Out-Null
        Copy-Item -LiteralPath $file.FullName -Destination $target
        $assets += [ordered]@{path=$rel;sha256=(Get-FileHash -LiteralPath $target).Hash}
    }
}
$manifest=[ordered]@{createdAt=[DateTimeOffset]::Now.ToString('o');database=$dbName;sqlSHA256=(Get-FileHash -LiteralPath $sql).Hash;media=$assets}
[IO.File]::WriteAllText((Join-Path $backup 'manifest.json'),($manifest|ConvertTo-Json -Depth 4))
Write-Output $backup
