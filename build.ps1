# 本机构建脚本：复用桌面 APK 文件夹里已备好的 JDK17 / Android SDK / Gradle 8.7
#
#   .\build.ps1                 # 等价于 assembleDebug
#   .\build.ps1 assembleRelease
#   .\build.ps1 testDebugUnitTest
#
$ErrorActionPreference = 'Continue'
$Root = $PSScriptRoot
$Tools = 'D:\Desktop\APK\tools'

$env:JAVA_HOME = Join-Path $Tools 'jdk17'
$env:ANDROID_HOME = Join-Path $Tools 'android-sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_USER_HOME = Join-Path $Tools 'android-home'
# 复用同一份 Gradle 缓存：只补充缺失条目，省掉几百 MB 重复下载
$env:GRADLE_USER_HOME = Join-Path $Tools 'gradle-home'
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"

$gradle = Join-Path $Tools 'gradle-8.7\bin\gradle.bat'
if (-not (Test-Path $gradle)) { Write-Host "[FAIL] gradle not found: $gradle"; exit 1 }

$tasks = if ($args.Count -gt 0) { $args } else { @('assembleDebug') }

Write-Host "JAVA_HOME        = $env:JAVA_HOME"
Write-Host "ANDROID_HOME     = $env:ANDROID_HOME"
Write-Host "GRADLE_USER_HOME = $env:GRADLE_USER_HOME"
Write-Host "=== gradle $($tasks -join ' ') ==="

& $gradle --no-daemon --no-watch-fs --console=plain -p $Root @tasks 2>&1
$code = $LASTEXITCODE
Write-Host "=== gradle exit code: $code ==="
exit $code
