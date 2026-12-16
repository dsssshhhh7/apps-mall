#requires -Version 7
[CmdletBinding()]
param([string]$ApiBase,[switch]$SkipWebBuild)
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Push-Location $root
try {
  if($ApiBase){$env:MALL_API_BASE=$ApiBase}
  if(!$SkipWebBuild){npm run build:app -w mini; if($LASTEXITCODE){throw '会员页面构建失败'}}
  Push-Location mini
  try { npx --no-install cap sync android; if($LASTEXITCODE){throw '安卓资源同步失败'} } finally {Pop-Location}
  Push-Location mini/android
  try { .\gradlew.bat assembleRelease --console=plain; if($LASTEXITCODE){throw '安卓构建失败'} } finally {Pop-Location}
  $sdk=if($env:ANDROID_HOME){$env:ANDROID_HOME}else{$env:ANDROID_SDK_ROOT}
  $buildTools=Get-ChildItem (Join-Path $sdk 'build-tools') -Directory | Where-Object Name -Match '^\d+\.\d+\.\d+$' | Sort-Object {[version]$_.Name} -Descending | Select-Object -First 1
  $out=(New-Item -ItemType Directory -Force -Path 'artifacts/android').FullName
  $keys=(New-Item -ItemType Directory -Force -Path '.local/signing').FullName
  $key=Join-Path $keys 'qiao-release.p12'
  $pass=Join-Path $keys 'store-pass'
  if(!(Test-Path -LiteralPath $key)){
    if(!(Test-Path -LiteralPath $pass)){[IO.File]::WriteAllText($pass,[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24)))}
    & (Join-Path $env:JAVA_HOME 'bin/keytool.exe') -genkeypair -storetype PKCS12 -keystore $key -alias qiao -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Qiao Mall Android' -storepass:file $pass
    if($LASTEXITCODE){throw '未能创建本地签名'}
  }
  $aligned=Join-Path $keys 'aligned.apk'
  $apk=Join-Path $out '旭恒鸿域商城-Android.apk'
  & (Join-Path $buildTools.FullName 'zipalign.exe') -f -p 4 'mini/android/app/build/outputs/apk/release/app-release-unsigned.apk' $aligned
  if($LASTEXITCODE){throw 'APK 对齐失败'}
  $sign=Join-Path $buildTools.FullName 'apksigner.bat'
  & $sign sign --ks $key --ks-key-alias qiao --ks-pass "file:$pass" --out $apk $aligned
  if($LASTEXITCODE){throw 'APK 签名失败'}
  & $sign verify --verbose $apk
  if($LASTEXITCODE){throw 'APK 签名校验失败'}
  Get-FileHash -Algorithm SHA256 -LiteralPath $apk | Select-Object Path,Hash
} finally {Pop-Location}
