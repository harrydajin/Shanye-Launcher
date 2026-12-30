# 编译百度 AIDL 桥接辅助 dex，输出到 app/src/main/assets/baidu_bridge.dex
# 用法：在 PowerShell 中执行 .\extras\baidu_bridge\build.ps1
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$here = $PSScriptRoot
$jdk = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { throw '请先设置 JAVA_HOME 指向 JDK 17 安装目录' }
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$buildTools = Join-Path $sdk 'build-tools\36.0.0'
$androidJar = Join-Path $sdk 'platforms\android-34\android.jar'
$javac = Join-Path $jdk 'bin\javac.exe'
$d8 = Join-Path $buildTools 'd8.bat'

$classes = Join-Path $here 'build\classes'
$dexOut = Join-Path $here 'build\dex'
$asset = Join-Path $root 'app\src\main\assets\baidu_bridge.dex'
if (Test-Path (Join-Path $here 'build')) { Remove-Item -Recurse -Force (Join-Path $here 'build') }
New-Item -ItemType Directory -Force -Path $classes, $dexOut | Out-Null

$sources = Get-ChildItem (Join-Path $here 'src') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& $javac -encoding UTF-8 -source 8 -target 8 -classpath $androidJar -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw "javac 失败" }

$env:JAVA_HOME = $jdk
$classFiles = Get-ChildItem $classes -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& $d8 --min-api 26 --lib $androidJar --output $dexOut $classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 失败" }

Copy-Item (Join-Path $dexOut 'classes.dex') $asset -Force
Write-Output ("已生成 " + $asset + " (" + (Get-Item $asset).Length + " bytes)")