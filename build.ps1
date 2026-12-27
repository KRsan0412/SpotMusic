param([string]$PaperJar = (Join-Path $PSScriptRoot 'paper-26.4.1-90.jar'))

$ErrorActionPreference = 'Stop'
$jdk = $env:JAVA_HOME
if (-not $jdk) {
    $javaProperties = & java -XshowSettings:properties -version 2>&1
    $javaHomeLine = $javaProperties | Select-String '^\s*java\.home\s*=\s*(.+)$' | Select-Object -First 1
    $jdk = $javaHomeLine.Matches[0].Groups[1].Value.Trim()
}
$javac = Join-Path $jdk 'bin/javac.exe'
$jarTool = Join-Path $jdk 'bin/jar.exe'
$build = Join-Path $PSScriptRoot 'build'
$resources = Join-Path $PSScriptRoot 'src/main/resources'
$pluginDescriptor = Get-Content -LiteralPath (Join-Path $resources 'plugin.yml') -Raw
$versionMatch = [regex]::Match($pluginDescriptor, '(?m)^version:[ \t]*[''"]?([0-9][0-9A-Za-z.+-]*)[''"]?[ \t]*(?:#[^\r\n]*)?\r?$')
if (-not $versionMatch.Success) { throw 'Missing or invalid version in plugin.yml.' }
$output = Join-Path $build ("SpotMusic-{0}.jar" -f $versionMatch.Groups[1].Value)
$classes = Join-Path $build ('classes-' + [Guid]::NewGuid().ToString('N'))
$dependencies = Join-Path $build 'dependencies'
New-Item -ItemType Directory -Path $classes, $dependencies -Force | Out-Null

Add-Type -AssemblyName System.IO.Compression.FileSystem
$paper = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $PaperJar).Path)
try {
    $classPath = foreach ($entry in $paper.Entries) {
        if ($entry.FullName -like 'META-INF/libraries/*.jar') {
            $destination = Join-Path $dependencies $entry.Name
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $destination, $true)
            $destination
        }
    }
    $reader = [IO.StreamReader]::new($paper.GetEntry('META-INF/libraries.list').Open())
    try {
        $libraryList = $reader.ReadToEnd() -split '\r?\n'
    } finally {
        $reader.Dispose()
    }
} finally {
    $paper.Dispose()
}

$mavenCache = Join-Path $env:USERPROFILE '.m2/repository'
foreach ($coordinate in @('org.joml:joml:', 'com.google.guava:guava:')) {
    $record = $libraryList | Where-Object { $_.Split("`t")[1] -like "$coordinate*" } | Select-Object -First 1
    $checksum, $unused, $relative = $record -split "`t"
    $cached = Join-Path $mavenCache $relative
    $destination = Join-Path $dependencies ([IO.Path]::GetFileName($relative))
    if ((Test-Path -LiteralPath $cached) -and (Get-FileHash -LiteralPath $cached).Hash -eq $checksum) {
        $classPath += $cached
        continue
    }
    # The Paper API compiler only needs Guava's public types, and none are included in the plugin JAR.
    $cachedGuava = Join-Path $mavenCache 'com/google/guava/guava/33.6.0-jre/guava-33.6.0-jre.jar'
    if ($coordinate -eq 'com.google.guava:guava:' -and (Test-Path -LiteralPath $cachedGuava)) {
        $classPath += $cachedGuava
        continue
    }
    if (-not (Test-Path -LiteralPath $destination) -or (Get-FileHash -LiteralPath $destination).Hash -ne $checksum) {
        Invoke-WebRequest -Uri "https://libraries.minecraft.net/$relative" -OutFile $destination
    }
    if ((Get-FileHash -LiteralPath $destination).Hash -ne $checksum) { throw "Invalid library checksum for $relative" }
    $classPath += $destination
}

$annotationsPath = 'org/jetbrains/annotations/26.1.0/annotations-26.1.0.jar'
$annotations = Join-Path $mavenCache $annotationsPath
if (-not (Test-Path -LiteralPath $annotations)) {
    $annotations = Join-Path $dependencies 'annotations-26.1.0.jar'
    if (-not (Test-Path -LiteralPath $annotations)) {
        Invoke-WebRequest -Uri "https://repo.maven.apache.org/maven2/$annotationsPath" -OutFile $annotations
    }
}
$classPath += $annotations

$sources = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src/main/java') -Recurse -File -Filter '*.java'
$joinedClassPath = $classPath -join [IO.Path]::PathSeparator
& $javac --release 25 -encoding UTF-8 -classpath $joinedClassPath -d $classes @($sources.FullName)
if ($LASTEXITCODE -ne 0) { throw 'Plugin compilation failed.' }

& $jarTool --create --file $output -C $classes . -C $resources .
if ($LASTEXITCODE -ne 0) { throw 'Plugin packaging failed.' }
Get-Item -LiteralPath $output
