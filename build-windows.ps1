param(
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9._-]*\.exe$')][string]$OutputName = 'SpotMusicWindows.exe',
    [switch]$IvLyrics
)

$ErrorActionPreference = 'Stop'
$framework = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319'
$compiler = Join-Path $framework 'csc.exe'
$metadata = Join-Path $env:WINDIR 'System32/WinMetadata'
$references = @(
    (Join-Path $framework 'System.Net.Http.dll'),
    (Join-Path $framework 'System.Security.dll'),
    (Join-Path $framework 'System.Drawing.dll'),
    (Join-Path $framework 'System.Windows.Forms.dll'),
    (Join-Path $framework 'System.Web.Extensions.dll'),
    (Join-Path $framework 'System.Runtime.WindowsRuntime.dll'),
    (Join-Path $framework 'System.Runtime.InteropServices.WindowsRuntime.dll'),
    (Join-Path $framework 'System.Runtime.dll'),
    (Join-Path $metadata 'Windows.Foundation.winmd'),
    (Join-Path $metadata 'Windows.Media.winmd')
)
$build = New-Item -ItemType Directory -Path (Join-Path $PSScriptRoot 'build') -Force
$referenceOptions = $references | ForEach-Object { "/reference:$_" }
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'companion') -Filter '*.cs' -File | Sort-Object Name)
if ($IvLyrics) {
    if (-not $PSBoundParameters.ContainsKey('OutputName')) {
        $descriptor = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'src/main/resources/plugin.yml') -Raw
        if ($descriptor -notmatch "(?m)^version: '([0-9]+\.[0-9]+\.[0-9]+)'\r?$") { throw 'Missing ivLyrics add-on version.' }
        $OutputName = "SpotMusicWindows-IvLyrics-$($Matches[1]).exe"
    }
}
$output = Join-Path $build.FullName $OutputName
& $compiler /nologo /target:winexe /optimize+ /langversion:5 "/out:$output" @referenceOptions @($sources.FullName)
if ($LASTEXITCODE -ne 0) { throw 'Windows companion compilation failed.' }
Get-Item -LiteralPath $output
