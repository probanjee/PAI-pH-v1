param(
    [string]$SdkRoot = $env:ANDROID_HOME,
    [string]$Platform = "android-35",
    [string]$BuildTools = "35.0.0",
    [int]$VersionCode = 7,
    [string]$VersionName = "2.3.1"
)
$ErrorActionPreference = "Stop"

if (-not $SdkRoot) {
    $fallbackSdk = Join-Path $env:USERPROFILE ".pai-mobile-tools\android-sdk"
    if (Test-Path $fallbackSdk) { $SdkRoot = $fallbackSdk }
}
if (-not $SdkRoot) { throw "Set ANDROID_HOME or pass -SdkRoot to your Android SDK directory." }

$tools = Join-Path $SdkRoot "build-tools\$BuildTools"
$androidJar = Join-Path $SdkRoot "platforms\$Platform\android.jar"
if (-not (Test-Path $androidJar)) { throw "Missing Android platform: $androidJar" }
if (-not (Test-Path (Join-Path $tools "aapt2.exe"))) { throw "Missing Android build tools: $tools" }

function Resolve-JdkTool {
    param([string]$ToolName)
    $cmd = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    if ($env:JAVA_HOME) {
        $cand = Join-Path $env:JAVA_HOME "bin\$ToolName"
        if (Test-Path $cand) { return $cand }
    }
    $jdkDirs = Get-ChildItem "C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium", "C:\Program Files\Microsoft" -ErrorAction SilentlyContinue |
        Where-Object { $_.PSIsContainer -and (Test-Path (Join-Path $_.FullName "bin\$ToolName")) } |
        Sort-Object Name -Descending
    foreach ($d in $jdkDirs) {
        return (Join-Path $d.FullName "bin\$ToolName")
    }
    throw "Could not find JDK tool: $ToolName"
}

$javac = Resolve-JdkTool "javac.exe"
$jar = Resolve-JdkTool "jar.exe"
$keytool = Resolve-JdkTool "keytool.exe"

function Invoke-BuildCmd {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}

$outDir = Join-Path (Split-Path -Parent $PSScriptRoot) "build"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$work = Join-Path $outDir ("holo-" + [Guid]::NewGuid().ToString("N"))
$classes = Join-Path $work "classes"
$dex = Join-Path $work "dex"
New-Item -ItemType Directory -Force -Path $classes, $dex | Out-Null

try {
    $src = Join-Path $PSScriptRoot "app\src\main"
    $resourceZip = Join-Path $work "resources.zip"
    $base = Join-Path $work "base.apk"

    Invoke-BuildCmd (Join-Path $tools "aapt2.exe") @("compile", "--dir", (Join-Path $src "res"), "-o", $resourceZip)
    Invoke-BuildCmd (Join-Path $tools "aapt2.exe") @(
        "link", "-I", $androidJar,
        "--manifest", (Join-Path $src "AndroidManifest.xml"),
        "--min-sdk-version", "26",
        "--target-sdk-version", "34",
        "--version-code", "$VersionCode",
        "--version-name", "$VersionName",
        "-o", $base, $resourceZip
    )

    $sources = @(Get-ChildItem (Join-Path $src "java") -Recurse -Filter "*.java" | ForEach-Object FullName)
    Invoke-BuildCmd $javac (@("--release", "8", "-classpath", $androidJar, "-d", $classes) + $sources)

    $classJar = Join-Path $work "classes.jar"
    Invoke-BuildCmd $jar @("cf", $classJar, "-C", $classes, ".")
    Invoke-BuildCmd (Join-Path $tools "d8.bat") @("--lib", $androidJar, "--min-api", "26", "--output", $dex, $classJar)
    Invoke-BuildCmd $jar @("uf", $base, "-C", $dex, "classes.dex")

    $aligned = Join-Path $work "aligned.apk"
    Invoke-BuildCmd (Join-Path $tools "zipalign.exe") @("-f", "4", $base, $aligned)

    $keyDir = Join-Path $env:USERPROFILE ".pai-mobile-tools"
    New-Item -ItemType Directory -Force -Path $keyDir | Out-Null
    $key = Join-Path $keyDir "pai-development.jks"
    if (-not (Test-Path $key)) {
        Invoke-BuildCmd $keytool @(
            "-genkeypair", "-keystore", $key,
            "-storepass", "android", "-keypass", "android",
            "-alias", "pai-dev", "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "3650", "-dname", "CN=PAI Development"
        )
    }

    $apk = Join-Path $outDir "PAI-HoloOS-dev.apk"
    Invoke-BuildCmd (Join-Path $tools "apksigner.bat") @(
        "sign", "--v4-signing-enabled", "false",
        "--ks", $key, "--ks-key-alias", "pai-dev",
        "--ks-pass", "pass:android", "--key-pass", "pass:android",
        "--out", $apk, $aligned
    )
    Invoke-BuildCmd (Join-Path $tools "apksigner.bat") @("verify", "--verbose", $apk)
    $sha = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
    $apkInfo = Get-Item -LiteralPath $apk
    $meta = [ordered]@{
        version_code = $VersionCode
        version_name = $VersionName
        filename     = $apkInfo.Name
        size         = $apkInfo.Length
        sha256       = $sha
        built_at     = (Get-Date).ToString("yyyy-MM-dd HH:mm")
    } | ConvertTo-Json -Depth 2
    $metaPath = Join-Path $outDir "holo-os-meta.json"
    [System.IO.File]::WriteAllText($metaPath, $meta, (New-Object System.Text.UTF8Encoding($false)))
    Write-Output "Built Holo OS APK v$VersionName (code $VersionCode): $apk"
    Write-Output "Update metadata: $metaPath (sha256=$sha)"
} finally {
    if (Test-Path -LiteralPath $work) {
        Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
    }
}
