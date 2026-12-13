# Compile/remap just the bee-jar sidecar against the frozen R67 release. No Gradle or client.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$ValidationRoot,
    [Parameter(Mandatory)][ValidatePattern('^bee-jar-world-contexts-[a-z0-9-]+$')][string]$Label
)
$ErrorActionPreference = 'Stop'
$v = Get-Item -LiteralPath $ValidationRoot
$tmp = Get-Item -LiteralPath (Join-Path $v.FullName 'tmp')
foreach ($dir in @($v, $tmp)) {
    if (!$dir.PSIsContainer -or ($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Expected a real validation directory: $($dir.FullName)"
    }
}
$g = Join-Path $env:USERPROFILE '.gradle'
$j = 'C:\Program Files\Java\jdk1.8.0_202\bin'
$probe = Split-Path -Parent $PSScriptRoot
$port = Join-Path $v.FullName 'inputs/resourcefulbees-1.12.2-r67-0a6d83be.jar'
$ffd = Join-Path $v.FullName 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
$map = Join-Path $v.FullName 'port-build/build/createMcpToSrg/output.tsrg'
$remapper = Join-Path $g 'caches/forge_gradle/maven_downloader/net/md-5/SpecialSource/1.11.0/SpecialSource-1.11.0-shaded.jar'
$pins = @{
    $port = '0a6d83beb1a78c547393496e3b904182c28fceee8934e9317a16e2e6632bb1af'
    $ffd = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
    $map = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
    $remapper = '1551cebac79de89602ab26ee1a7036c3831cdfaeaf3d981f5192c90181c9d03a'
}
foreach ($file in $pins.Keys) {
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $file).Hash -ine $pins[$file]) { throw "Input hash mismatch: $file" }
}
# The existing frozen compile dependencies are read only. Replace exactly its R65 production entry.
$cpFile = Join-Path $tmp.FullName 'bee-jar-stock-edge-audit-r62/r65-world-contexts-verdict-classpath.txt'
$oldPort = Join-Path $v.FullName 'inputs/resourcefulbees-1.12.2-r65-ee10577e.jar'
$paths = (Get-Content -Raw -LiteralPath $cpFile).Trim().Split(';') | ForEach-Object { [IO.Path]::GetFullPath($_) }
if (@($paths -ieq $oldPort).Count -ne 1 -or @($paths -ieq $ffd).Count -ne 1) {
    throw "Expected the frozen R65 classpath with original FFD: $cpFile"
}
$paths = $paths | ForEach-Object { if ($_ -ieq $oldPort) { $port } else { $_ } }
foreach ($file in $paths) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing cached compile dependency: $file" }
}
$cp = $paths -join ';'

$out = (New-Item -ItemType Directory -Path (Join-Path $tmp.FullName $Label)).FullName  # Fresh label only.
$classes = (New-Item -ItemType Directory -Path (Join-Path $out 'classes')).FullName
$tests = (New-Item -ItemType Directory -Path (Join-Path $out 'test-classes')).FullName
$mcp = Join-Path $out 'rb-bee-jar-world-contexts-r67-mcp.jar'
$srg = Join-Path $out 'rb-bee-jar-world-contexts-r67-srg.jar'
$javaOpts = @('-XX:-UsePerfData', '-Djava.awt.headless=true', "-Duser.home=$out", "-Djava.io.tmpdir=$out", "-Dio.netty.native.workdir=$out")
$toolOpts = $javaOpts | ForEach-Object { "-J$_" }
$sources = @('BeeJarTooltipProbe', 'BeeJarCaptureZhCn', 'BeeJarIconWitness', 'BeeJarIconPixels', 'BeeJarContextsWitness') |
    ForEach-Object { Join-Path $probe "$_.java" }
$before = @{}
Push-Location -LiteralPath $out
try {
    foreach ($key in 'TEMP', 'TMP', 'TMPDIR', '_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH') {
        $before[$key] = [Environment]::GetEnvironmentVariable($key)
        $value = if ($key -in 'TEMP', 'TMP', 'TMPDIR') { $out } else { $null }
        [Environment]::SetEnvironmentVariable($key, $value)
    }
    & "$j\javac.exe" @toolOpts -encoding UTF-8 -proc:none -implicit:none -cp $cp -d $classes @sources
    if ($LASTEXITCODE -ne 0) { throw "Probe javac: $LASTEXITCODE" }
    & "$j\javac.exe" @toolOpts -encoding UTF-8 -proc:none -implicit:none -cp "$classes;$cp" -d $tests `
        (Join-Path $PSScriptRoot 'BeeJarTooltipVerdictTest.java')
    if ($LASTEXITCODE -ne 0) { throw "Test javac: $LASTEXITCODE" }
    & "$j\java.exe" @javaOpts -cp "$tests;$classes;$cp" local.rb112.jarTooltip.BeeJarTooltipVerdictTest
    if ($LASTEXITCODE -ne 0) { throw "Verdict regression: $LASTEXITCODE" }
    & "$j\jar.exe" @toolOpts cf $mcp -C $classes .
    if ($LASTEXITCODE -ne 0) { throw "Probe packaging: $LASTEXITCODE" }
    & "$j\java.exe" @javaOpts -cp "$remapper;$cp" net.md_5.specialsource.SpecialSource --live `
        --in-jar $mcp --out-jar $srg --srg-in $map
    if ($LASTEXITCODE -ne 0) { throw "MCP-to-SRG remap: $LASTEXITCODE" }
    "{0}  {1}" -f (Get-FileHash -Algorithm SHA256 -LiteralPath $srg).Hash.ToLowerInvariant(), $srg
} finally {
    foreach ($key in $before.Keys) { [Environment]::SetEnvironmentVariable($key, $before[$key]) }
    Pop-Location
}
