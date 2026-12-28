param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$SigningKey = '',
    [string]$OutputName = ''
)

$ErrorActionPreference = 'Stop'
if (-not $Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$manifest = Join-Path $PSScriptRoot 'android/AndroidManifest.xml'
if (-not $OutputName) {
    [xml]$descriptor = Get-Content -LiteralPath $manifest -Raw
    $version = $descriptor.DocumentElement.GetAttribute('versionName', 'http://schemas.android.com/apk/res/android')
    $OutputName = "SpotMusicAndroid-$version.apk"
}
if ($OutputName -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]*\.apk$') { throw 'Invalid APK file name.' }
$sdkTools = Join-Path $Sdk 'build-tools/36.0.0'
$platform = Get-ChildItem -LiteralPath (Join-Path $Sdk 'platforms') -Directory |
    Where-Object { $_.Name -match '^android-(36|37)(?:\.\d+)?$' -and (Test-Path (Join-Path $_.FullName 'android.jar')) } |
    Sort-Object Name -Descending | Select-Object -First 1
if (-not $platform) { throw 'Install Android platform 36 or 37 in Android SDK Manager.' }
$androidJar = Join-Path $platform.FullName 'android.jar'
$buildRoot = Join-Path $PSScriptRoot 'build'
$work = Join-Path $buildRoot ('android-' + [Guid]::NewGuid().ToString('N'))
$classes = Join-Path $work 'classes'
$bytecode = Join-Path $work 'classes.jar'
$raw = Join-Path $work 'unsigned.apk'
$aligned = Join-Path $work 'aligned.apk'
$output = Join-Path $buildRoot $OutputName
New-Item -ItemType Directory -Path $classes -Force | Out-Null
$sources = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'android/src') -Recurse -Filter '*.java' -File

& javac --release 11 -encoding UTF-8 -classpath $androidJar -d $classes @($sources.FullName)
if ($LASTEXITCODE -ne 0) { throw 'Android compilation failed.' }
$javaHome = (& java -XshowSettings:properties -version 2>&1 | Select-String '^\s*java\.home\s*=\s*(.+)$' | Select-Object -First 1).Matches[0].Groups[1].Value.Trim()
$javaBin = Join-Path $javaHome 'bin'
$env:JAVA_HOME = $javaHome
& (Join-Path $javaBin 'jar.exe') --create --file $bytecode -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'Android class packaging failed.' }
& (Join-Path $sdkTools 'd8.bat') --release --min-api 26 --lib $androidJar --output $work $bytecode
if ($LASTEXITCODE -ne 0) { throw 'DEX compilation failed.' }
& (Join-Path $sdkTools 'aapt2.exe') link -I $androidJar --manifest $manifest --min-sdk-version 26 --target-sdk-version 36 -o $raw
if ($LASTEXITCODE -ne 0) { throw 'Android resource packaging failed.' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open($raw, [IO.Compression.ZipArchiveMode]::Update)
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $work 'classes.dex'), 'classes.dex', [IO.Compression.CompressionLevel]::NoCompression) | Out-Null
} finally { $zip.Dispose() }
& (Join-Path $sdkTools 'zipalign.exe') -f 4 $raw $aligned
if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed.' }
if (-not $SigningKey) {
    $SigningKey = Join-Path $buildRoot 'spotmusic-android-local.p12'
    $env:SPOTMUSIC_ANDROID_STORE_PASSWORD = 'android'
    if (-not (Test-Path -LiteralPath $SigningKey)) {
        & (Join-Path $javaBin 'keytool.exe') -genkeypair -keystore $SigningKey -storetype PKCS12 -storepass:env SPOTMUSIC_ANDROID_STORE_PASSWORD `
            -alias spotmusic -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=SpotMusic Local Build'
        if ($LASTEXITCODE -ne 0) { throw 'Could not generate a local APK signing key.' }
    }
}
if (-not $env:SPOTMUSIC_ANDROID_STORE_PASSWORD) { throw 'Set SPOTMUSIC_ANDROID_STORE_PASSWORD for the signing key.' }
& (Join-Path $sdkTools 'apksigner.bat') sign --ks $SigningKey --ks-key-alias spotmusic --ks-pass 'env:SPOTMUSIC_ANDROID_STORE_PASSWORD' `
    --v4-signing-enabled false --out $output $aligned
if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
& (Join-Path $sdkTools 'apksigner.bat') verify $output
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
Get-Item -LiteralPath $output
