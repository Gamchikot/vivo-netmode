# Build ru.axel.netmode without Gradle.
#
# Requires JDK 21 and Android SDK build-tools 36.0.0 + platform android-36.
# Shizuku API AARs are downloaded from Maven Central into libs\ on first run.
#
# Usage:
#   $env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
#   $env:ANDROID_SDK_ROOT = 'C:\Android\Sdk'
#   .\build.ps1
#   .\build.ps1 -Keystore C:\keys\release.jks -Alias key0 -StorePass secret -KeyPass secret

param(
    [string]$Sdk = $env:ANDROID_SDK_ROOT,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$BuildTools = "36.0.0",
    [string]$Platform = "android-36",
    [string]$Keystore = "",
    [string]$Alias = "key0",
    [string]$StorePass = "",
    [string]$KeyPass = "",
    [string]$OutDir = "build\out"
)

$ErrorActionPreference = "Stop"

$root = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
Set-Location -LiteralPath $root

if (-not $Sdk) { throw "Set ANDROID_SDK_ROOT or pass -Sdk <path to Android SDK>." }
if (-not $Jdk) { throw "Set JAVA_HOME or pass -Jdk <path to JDK 21>." }

$bt = Join-Path $Sdk "build-tools\$BuildTools"
$androidJar = Join-Path $Sdk "platforms\$Platform\android.jar"
$aidl = Join-Path $bt "aidl.exe"
$d8 = Join-Path $bt "d8.bat"
$aapt2 = Join-Path $bt "aapt2.exe"
$zipalign = Join-Path $bt "zipalign.exe"
$apksigner = Join-Path $bt "apksigner.bat"
$javac = Join-Path $Jdk "bin\javac.exe"

foreach ($tool in @($aidl, $d8, $aapt2, $zipalign, $apksigner, $javac, $androidJar)) {
    if (-not (Test-Path $tool)) { throw "Not found: $tool" }
}

$libs = Join-Path $root "libs"
$gen = Join-Path $root "gen"
$classesDir = Join-Path $root "build\classes"
$dexDir = Join-Path $root "build\dex"
if (-not [IO.Path]::IsPathRooted($OutDir)) { $OutDir = Join-Path $root $OutDir }
New-Item -ItemType Directory -Force $libs, $gen, $classesDir, $dexDir, $OutDir | Out-Null

function Get-ShizukuJar([string]$name) {
    $jar = Join-Path $libs "$name-classes.jar"
    if (Test-Path $jar) { return $jar }
    $aar = Join-Path $libs "$name.aar"
    if (-not (Test-Path $aar)) {
        $url = "https://repo1.maven.org/maven2/dev/rikka/shizuku/$name/13.1.5/$name-13.1.5.aar"
        Write-Host "Downloading $url"
        Invoke-WebRequest -Uri $url -OutFile $aar -UseBasicParsing
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($aar)
    try {
        $entry = $zip.Entries | Where-Object { $_.FullName -eq "classes.jar" } | Select-Object -First 1
        if (-not $entry) { throw "classes.jar not found in $aar" }
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $jar, $true)
    } finally {
        $zip.Dispose()
    }
    return $jar
}

$apiJar = Get-ShizukuJar "api"
$providerJar = Get-ShizukuJar "provider"
$aidlJar = Get-ShizukuJar "aidl"

Write-Host "Compiling AIDL..."
& $aidl -I aidl -o $gen aidl\ru\axel\netmode\INetMode.aidl
if ($LASTEXITCODE -ne 0) { throw "aidl failed" }

$sources = @()
$sources += (Get-ChildItem src -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$sources += (Get-ChildItem $gen -Recurse -Filter *.java | ForEach-Object { $_.FullName })

Write-Host "Compiling Java..."
Remove-Item $classesDir -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $classesDir | Out-Null
& $javac --release 8 -nowarn -cp "$androidJar;$apiJar;$providerJar;$aidlJar" -d $classesDir $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "Dexing..."
Remove-Item $dexDir -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $dexDir | Out-Null
$classFiles = Get-ChildItem $classesDir -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& $d8 --min-api 26 --lib $androidJar --output $dexDir $classFiles $apiJar $providerJar $aidlJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "Linking resources..."
$resZip = Join-Path $root "build\res.zip"
Remove-Item $resZip -Force -ErrorAction SilentlyContinue
& $aapt2 compile --dir res -o $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

$baseApk = Join-Path $root "build\netmode-base.apk"
Remove-Item $baseApk -Force -ErrorAction SilentlyContinue
& $aapt2 link -o $baseApk -I $androidJar --manifest AndroidManifest.xml -R $resZip `
    --min-sdk-version 26 --target-sdk-version 36 --version-code 9 --version-name 2.0.1
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open($baseApk, 'Update')
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $dexDir "classes.dex"), "classes.dex") | Out-Null
} finally {
    $zip.Dispose()
}

$aligned = Join-Path $root "build\netmode-aligned.apk"
& $zipalign -f -p 4 $baseApk $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

if ($Keystore) {
    if (-not $StorePass) { throw "-StorePass is required with -Keystore" }
    if (-not $KeyPass) { $KeyPass = $StorePass }
    $apk = Join-Path $OutDir "netmode-2.0.1.apk"
    & $apksigner sign --ks $Keystore --ks-pass "pass:$StorePass" --key-pass "pass:$KeyPass" `
        --ks-key-alias $Alias --out $apk $aligned
    if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
} else {
    $apk = Join-Path $OutDir "netmode-unsigned.apk"
    Copy-Item $aligned $apk -Force
    Write-Host "No keystore given - output is unsigned. Sign it with apksigner before installing."
}

Write-Host "APK: $((Resolve-Path $apk).Path)"
