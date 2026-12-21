param(
    [string]$SdkRoot = $env:ANDROID_HOME,
    [string]$Platform = "android-35",
    [string]$BuildTools = "35.0.0"
)
$ErrorActionPreference = "Stop"
if (-not $SdkRoot) { throw "Set ANDROID_HOME or pass -SdkRoot to your Android SDK directory." }
$tools = Join-Path $SdkRoot "build-tools\$BuildTools"
$androidJar = Join-Path $SdkRoot "platforms\$Platform\android.jar"
if (-not (Test-Path $androidJar)) { throw "Missing Android platform: $androidJar" }
if (-not (Test-Path (Join-Path $tools "aapt2.exe"))) { throw "Missing Android build tools: $tools" }
function Invoke-PaiBuildCommand {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}
$build = Join-Path $PSScriptRoot "build"
New-Item -ItemType Directory -Force -Path $build | Out-Null
# Use a fresh temporary directory for every build to avoid stale class files.
$work = Join-Path $build ([Guid]::NewGuid().ToString("N"))
$classes = Join-Path $work "classes"
$dex = Join-Path $work "dex"
New-Item -ItemType Directory -Force -Path $classes,$dex | Out-Null
$src = Join-Path $PSScriptRoot "app\src\main"
$resourceZip = Join-Path $work "resources.zip"
$base = Join-Path $work "base.apk"
Invoke-PaiBuildCommand (Join-Path $tools "aapt2.exe") @("compile","--dir",(Join-Path $src "res"),"-o",$resourceZip)
Invoke-PaiBuildCommand (Join-Path $tools "aapt2.exe") @("link","-I",$androidJar,"--manifest",(Join-Path $src "AndroidManifest.xml"),"--min-sdk-version","26","--target-sdk-version","34","--version-code","1","--version-name","0.1.0","-o",$base,$resourceZip)
$sources = @(Get-ChildItem (Join-Path $src "java") -Recurse -Filter "*.java" | ForEach-Object FullName)
Invoke-PaiBuildCommand "javac" (@("--release","8","-classpath",$androidJar,"-d",$classes) + $sources)
$classJar = Join-Path $work "classes.jar"
Invoke-PaiBuildCommand "jar" @("cf",$classJar,"-C",$classes,".")
Invoke-PaiBuildCommand (Join-Path $tools "d8.bat") @("--lib",$androidJar,"--min-api","26","--output",$dex,$classJar)
Invoke-PaiBuildCommand "jar" @("uf",$base,"-C",$dex,"classes.dex")
$aligned = Join-Path $work "aligned.apk"
Invoke-PaiBuildCommand (Join-Path $tools "zipalign.exe") @("-f","4",$base,$aligned)
$keyDir = Join-Path $env:USERPROFILE ".pai-mobile-tools"
New-Item -ItemType Directory -Force -Path $keyDir | Out-Null
$key = Join-Path $keyDir "pai-development.jks"
if (-not (Test-Path $key)) {
    Invoke-PaiBuildCommand "keytool" @("-genkeypair","-keystore",$key,"-storepass","android","-keypass","android","-alias","pai-dev","-keyalg","RSA","-keysize","2048","-validity","3650","-dname","CN=PAI Development")
}
$apk = Join-Path $build "PAI-Mobile-dev.apk"
Invoke-PaiBuildCommand (Join-Path $tools "apksigner.bat") @("sign","--v4-signing-enabled","false","--ks",$key,"--ks-key-alias","pai-dev","--ks-pass","pass:android","--key-pass","pass:android","--out",$apk,$aligned)
Invoke-PaiBuildCommand (Join-Path $tools "apksigner.bat") @("verify","--verbose",$apk)
$resolvedWork = (Resolve-Path -LiteralPath $work).Path
if ((Split-Path -Parent $resolvedWork) -eq (Resolve-Path -LiteralPath $build).Path -and (Split-Path -Leaf $resolvedWork) -match '^[0-9a-f]{32}$') {
    Remove-Item -LiteralPath $resolvedWork -Recurse -Force
}
Write-Output "Development APK: $apk"
