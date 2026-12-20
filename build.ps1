# 本机构建脚本：复用桌面 APK 文件夹里已备好的 JDK17 / Android SDK / Gradle 8.7
#
#   .\build.ps1                    # 等价于 assembleDebug
#   .\build.ps1 assembleRelease    # 出 release 包
#   .\build.ps1 testDebugUnitTest  # 跑单元测试
#
# 产物会同时复制到 README 约定的位置：
#   release\daybook-v<版本>-release.apk   日常安装用
#   dist\daybook-v<版本>-debug.apk        开发调试用
$ErrorActionPreference = 'Continue'
$Root = $PSScriptRoot
$Tools = 'D:\Desktop\APK\tools'

$env:JAVA_HOME = Join-Path $Tools 'jdk17'
$env:ANDROID_HOME = Join-Path $Tools 'android-sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_USER_HOME = Join-Path $Tools 'android-home'
# 复用同一份 Gradle 缓存：只补充缺失条目，省掉几百 MB 重复下载
$env:GRADLE_USER_HOME = Join-Path $Tools 'gradle-home'
# Robolectric 需要可写的 user.home 放下载锁和 android-all 缓存
$env:ROBOLECTRIC_HOME = Join-Path $Tools 'fake-home'
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"

$gradle = Join-Path $Tools 'gradle-8.7\bin\gradle.bat'
if (-not (Test-Path $gradle)) { Write-Host "[FAIL] gradle not found: $gradle"; exit 1 }

$tasks = if ($args.Count -gt 0) { $args } else { @('assembleDebug') }
$isTest = ($tasks -join ' ') -match 'test'

Write-Host "JAVA_HOME        = $env:JAVA_HOME"
Write-Host "ANDROID_HOME     = $env:ANDROID_HOME"
Write-Host "GRADLE_USER_HOME = $env:GRADLE_USER_HOME"
Write-Host "=== gradle $($tasks -join ' ') ==="

# 直接用 & 调 gradle.bat 时，PowerShell 会把任务名按空格拆开再传，
# `testDebugUnitTest` 被截成 `t`（gradle 报 "Task 't' is ambiguous"）。
# Start-Process -ArgumentList 传数组能保证每个参数原样送达。
#
# 输出走 Write-Host 而不是直接 return —— 函数里任何未捕获的输出都会混进
# 返回值，把退出码顶掉（曾经表现为「脚本退出码 0 但构建其实失败了」）。
function Invoke-Gradle {
    param([string[]]$GradleTasks, [string[]]$Extra = @())
    $all = @('--no-daemon', '--no-watch-fs', '--console=plain', '-p', $Root) + $GradleTasks + $Extra

    if (-not $isTest) {
        # tempdir 固定到 tools 下：系统 Temp 在受限环境不可写，AGP 的资源合并会在收尾时
        # 报 AccessDeniedException / Failed to delete tempdir。
        #
        # 跑测试时**不能**加这个覆盖：`-Djava.io.tmpdir` 只作用于 Gradle 自身，
        # 测试 JVM 继承的是另一套临时目录设置，混用会让 Robolectric 的
        # TempDirectory 初始化失败（表现为每个测试报 ExceptionInInitializerError）。
        $tmp = Join-Path $Tools 'apk-tmp'
        New-Item -ItemType Directory -Force -Path $tmp | Out-Null
        $all = $all + "-Djava.io.tmpdir=$tmp"
    }

    $out = Join-Path $env:TEMP "daybook-gradle-$(Get-Random).log"
    $p = Start-Process -FilePath $gradle -ArgumentList $all -NoNewWindow -Wait -PassThru `
        -RedirectStandardOutput $out -RedirectStandardError "$out.err"
    if (Test-Path $out) { Get-Content $out | ForEach-Object { Write-Host $_ } }
    if (Test-Path "$out.err") { Get-Content "$out.err" | ForEach-Object { Write-Host $_ } }
    Remove-Item $out, "$out.err" -ErrorAction SilentlyContinue
    return [int]$p.ExitCode
}

$code = Invoke-Gradle -GradleTasks $tasks

if ($code -ne 0 -and -not $isTest) {
    # ------------------------------------------------------------------
    # 绕开 AGP 8.6 在 Windows 上的 mergeJavaResource 收尾缺陷。
    #
    # 现象：任务**已经成功**（base.jar 内容完整），但 close() 阶段删除自己的
    # 空临时目录时报 `Failed to delete '...\tempdir_<随机数>'`，任务被标成
    # FAILED，后面的 package 拿不到输出。
    #
    # 那个目录是空的、手动也能删 —— 不是权限问题，是构建进程删除时自己还
    # 持有着句柄。所以这里判断「产物是否已正确产出」，是的话就跳过该任务
    # 直接打包。
    # ------------------------------------------------------------------
    $variant = if (($tasks -join ' ') -match 'Release') { 'Release' } else { 'Debug' }
    $merged = Join-Path $Root "app\build\intermediates\merged_java_res\$($variant.ToLower())\merge${variant}JavaResource\base.jar"

    if (Test-Path $merged) {
        Write-Host ""
        Write-Host "[绕行] 命中 merge${variant}JavaResource 收尾缺陷，base.jar 已产出，改走 package${variant}"
        $code = Invoke-Gradle -GradleTasks @("package${variant}") -Extra @("-x", "merge${variant}JavaResource")
    }
}

Write-Host "=== gradle exit code: $code ==="
if ($code -ne 0) { exit $code }

# ------------------------------------------------------------------
# 把产物复制到 README 约定的位置
# ------------------------------------------------------------------
if (-not $isTest) {
    $version = (Select-String -Path (Join-Path $Root 'app\build.gradle.kts') -Pattern 'versionName\s*=\s*"([^"]+)"' |
        Select-Object -First 1).Matches.Groups[1].Value

    foreach ($v in @('Release', 'Debug')) {
        $src = Join-Path $Root "app\build\outputs\apk\$($v.ToLower())\app-$($v.ToLower()).apk"
        if (-not (Test-Path $src)) { continue }
        $dir = if ($v -eq 'Release') { 'release' } else { 'dist' }
        $dst = Join-Path $Root "$dir\daybook-v$version-$($v.ToLower()).apk"
        New-Item -ItemType Directory -Force -Path (Join-Path $Root $dir) | Out-Null
        Copy-Item $src $dst -Force
        $mb = [math]::Round((Get-Item $dst).Length / 1MB, 1)
        Write-Host "[产物] $dst  ($mb MB)"
    }
}

exit 0
