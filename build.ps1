# Builds the ASPM WebStorm plugin using WebStorm's bundled JBR javac and platform JARs.
# Output (one compile, two packages; see notes/compatibility.md in main-aspm):
#   dist\aspm-webstorm-plugin-<private>.zip              local install (plugin.xml version)
#   dist\aspm-webstorm-plugin-<public>-marketplace.zip   JetBrains Marketplace upload (PUBLIC_VERSION)
# Install in WebStorm: Settings -> Plugins -> Gear icon -> Install Plugin from Disk...
param(
    [string]$WebStormDir = ""
)

$ErrorActionPreference = "Stop"
$Root = $PSScriptRoot
$Version = ([xml](Get-Content (Join-Path $Root "src\main\resources\META-INF\plugin.xml") -Raw))."idea-plugin".version
if (-not $Version) { $Version = "1.0.0" }
$PublicVersion = (Get-Content (Join-Path $Root "PUBLIC_VERSION") -Raw).Trim()
if ($PublicVersion -notmatch '^\d+\.\d+\.\d+$') { throw "PUBLIC_VERSION must hold x.y.z, got '$PublicVersion'" }
Write-Host "Version: $Version (private), $PublicVersion (public)"

# --- Locate WebStorm installation ---
if (-not $WebStormDir) {
    $roots = @(
        (Join-Path $env:ProgramFiles "JetBrains"),
        (Join-Path $env:LOCALAPPDATA "Programs")
    )
    $candidates = foreach ($r in $roots) {
        if (Test-Path $r) {
            Get-ChildItem $r -Directory -Filter "WebStorm*" -ErrorAction SilentlyContinue
        }
    }
    $picked = $candidates | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $picked) {
        throw "WebStorm installation not found. Pass -WebStormDir 'C:\Program Files\JetBrains\WebStorm ...'"
    }
    $WebStormDir = $picked.FullName
}
Write-Host "Using WebStorm: $WebStormDir"

# --- Locate javac ---
$Javac = Join-Path $WebStormDir "jbr\bin\javac.exe"
if (-not (Test-Path $Javac)) {
    $cmd = Get-Command javac -ErrorAction SilentlyContinue
    if (-not $cmd) { throw "javac.exe not found in $WebStormDir\jbr\bin or PATH." }
    $Javac = $cmd.Source
}
Write-Host "Using javac:    $Javac"

# --- Build classpath from WebStorm lib/*.jar ---
$LibDir = Join-Path $WebStormDir "lib"
$Jars = Get-ChildItem $LibDir -Filter "*.jar" | ForEach-Object { $_.FullName }
if (-not $Jars) { throw "No platform JARs found in $LibDir" }
$JsLibDir = Join-Path $WebStormDir "plugins\javascript-plugin\lib"
if (-not (Test-Path $JsLibDir)) { throw "JavaScript plugin JARs not found in $JsLibDir" }
$Jars = @($Jars) + (Get-ChildItem $JsLibDir -Filter "*.jar" -Recurse | ForEach-Object { $_.FullName })
$Classpath = $Jars -join ";"

# --- Clean & compile ---
$BuildDir = Join-Path $Root "build"
$ClassesDir = Join-Path $BuildDir "classes"
$StageDir = Join-Path $BuildDir "stage"
$PluginRoot = Join-Path $StageDir "aspm-webstorm-plugin"
$PluginLib = Join-Path $PluginRoot "lib"
$DistDir = Join-Path $Root "dist"

if (Test-Path $BuildDir) { Remove-Item $BuildDir -Recurse -Force }
New-Item -ItemType Directory -Force $ClassesDir, $PluginLib, $DistDir | Out-Null

$Sources = Get-ChildItem (Join-Path $Root "src\main\java") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$ArgFile = Join-Path $BuildDir "javac.args"
$Esc = { param($p) "`"" + ($p -replace '\\', '/') + "`"" }
$ArgLines = @(
    "--release", "21",
    "-encoding", "UTF-8",
    "-Xlint:unchecked",
    "-Xlint:deprecation",
    "-cp", (& $Esc $Classpath),
    "-d", (& $Esc $ClassesDir)
) + ($Sources | ForEach-Object { & $Esc $_ })
[IO.File]::WriteAllLines($ArgFile, $ArgLines, (New-Object Text.UTF8Encoding $false))

Write-Host "Compiling $($Sources.Count) Java files..."
& $Javac "@$ArgFile"
if ($LASTEXITCODE -ne 0) { throw "javac compilation failed" }

# --- Copy resources into classes dir ---
Copy-Item (Join-Path $Root "src\main\resources\*") $ClassesDir -Recurse -Force

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

# ZipFile.CreateFromDirectory writes '\' separators on Windows PowerShell 5.1 (.NET Framework),
# and the IDE then can't find META-INF/plugin.xml. Write entries with '/' ourselves.
function New-ZipFromDirectory([string]$Dir, [string]$Out) {
    if (Test-Path $Out) { Remove-Item $Out -Force }
    $base = (Resolve-Path $Dir).Path.TrimEnd('\') + '\'
    $zip = [IO.Compression.ZipFile]::Open($Out, [IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($file in Get-ChildItem $Dir -Recurse -File) {
            $name = $file.FullName.Substring($base.Length).Replace('\', '/')
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $file.FullName, $name, [IO.Compression.CompressionLevel]::Optimal) | Out-Null
        }
    } finally {
        $zip.Dispose()
    }
}

# --- One package: plugin.xml carries $ShownVersion; build.properties both versions ---
$Utf8 = New-Object Text.UTF8Encoding $false
$PluginXmlPath = Join-Path $ClassesDir "META-INF\plugin.xml"
$PluginXml = [IO.File]::ReadAllText($PluginXmlPath)
function New-PluginZip([string]$ShownVersion, [string]$Public, [string]$ZipName) {
    $xml = [regex]::Replace($PluginXml, '<version>[^<]*</version>', "<version>$ShownVersion</version>", 1)
    [IO.File]::WriteAllText($PluginXmlPath, $xml, $Utf8)
    # Read by AspmCompat: the private version for the handshake, the public one for warnings
    $props = Join-Path $ClassesDir "com\jundfauz\aspm\build.properties"
    [IO.File]::WriteAllText($props, "version=$Version`npublicVersion=$Public`n", $Utf8)
    $ManifestPath = Join-Path $ClassesDir "META-INF\MANIFEST.MF"
    [IO.File]::WriteAllText($ManifestPath, "Manifest-Version: 1.0`r`nImplementation-Title: ASPM WebStorm Plugin`r`nImplementation-Version: $ShownVersion`r`n", $Utf8)

    if (Test-Path $StageDir) { Remove-Item $StageDir -Recurse -Force }
    New-Item -ItemType Directory -Force $PluginLib | Out-Null
    New-ZipFromDirectory $ClassesDir (Join-Path $PluginLib "aspm-webstorm-plugin-$ShownVersion.jar")

    $ZipPath = Join-Path $DistDir $ZipName
    New-ZipFromDirectory $StageDir $ZipPath
    $sizeKb = "{0:N1} KB" -f ((Get-Item $ZipPath).Length / 1KB)
    Write-Host "OK: $ZipPath ($sizeKb)"
}

New-PluginZip $Version "" "aspm-webstorm-plugin-$Version.zip"
New-PluginZip $PublicVersion $PublicVersion "aspm-webstorm-plugin-$PublicVersion-marketplace.zip"
