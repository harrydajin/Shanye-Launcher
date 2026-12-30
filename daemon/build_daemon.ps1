# 重新构建常驻 root 守护进程的 dex，并放到 app 的 assets 里。
#
# 为什么要有这个脚本：守护进程不能跟着 Gradle 一起构建 —— 它要跑在
# app_process 里（uid=0），只能是独立 dex，宿主用 su 起它。
# 以前是手敲命令，改一行都要回忆一遍参数（尤其是 -encoding，
# 漏了中文注释会按 GBK 解码，直接编不过）。
#
# 用法：pwsh -File daemon\build_daemon.ps1

$ErrorActionPreference = 'Stop'

$root    = $PSScriptRoot
$repoRoot = Split-Path -Parent $root
$jdk     = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { throw '请先设置 JAVA_HOME 指向 JDK 17 安装目录' }
$androidSdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$android = Join-Path $androidSdk 'platforms\android-34\android.jar'
$d8      = Join-Path $androidSdk 'build-tools\34.0.0\d8.bat'
$asset   = Join-Path $repoRoot 'app\src\main\assets\inputdaemon.dex'

$javac = Join-Path $jdk 'bin\javac.exe'
# d8.bat 自己找 JAVA_HOME，不设会直接报 "no java"
$env:JAVA_HOME = $jdk

# 清空产物：源码里删掉的类不该还留在 dex 里
foreach ($d in @("$root\classes", "$root\dexout")) {
    if (Test-Path $d) { Remove-Item $d -Recurse -Force }
    New-Item -ItemType Directory -Path $d | Out-Null
}

& $javac -encoding UTF-8 -source 8 -target 8 -nowarn -bootclasspath $android `
    -d "$root\classes" "$root\src\com\carlauncher\daemon\InputDaemon.java"

& $d8 --min-api 29 --lib $android --output "$root\dexout" (Get-ChildItem "$root\classes" -Recurse -Filter *.class | ForEach-Object FullName)

Copy-Item "$root\dexout\classes.dex" $asset -Force
Write-Output ("dex {0} bytes -> {1}" -f (Get-Item $asset).Length, $asset)
