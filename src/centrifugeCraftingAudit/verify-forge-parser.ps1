[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)] [string] $CandidateJson,
    [string] $ValidationRoot = 'D:/codex/2026-12-01/qi-wa/work/forge-validation',
    [string] $JavaHome = 'C:/Program Files/Java/jdk1.8.0_202',
    [string] $ClasspathManifest
)
$ErrorActionPreference = 'Stop'
$CandidateJson = (Resolve-Path -LiteralPath $CandidateJson).ProviderPath
$r56 = "$ValidationRoot/inputs/resourcefulbees-1.12.2-r56-673a1d6c.jar"
if ((Get-FileHash -LiteralPath $r56).Hash -ne '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b') {
    throw 'R56 JAR SHA-256 mismatch'
}
if (-not $ClasspathManifest) { $ClasspathManifest = "$ValidationRoot/tmp/solidification-custom-data-red-green/classpath.txt" }
$cache = "$env:USERPROFILE/.gradle/caches"
# Read only cached dependencies. Exclude previous build outputs and any loaded FFD/JEI mod code.
$files = (Get-Content -LiteralPath $ClasspathManifest -Raw).Trim().Split(';') |
    Where-Object { $_ -match '\.jar$' -and $_ -notmatch 'log4j-|[/\\]deobf_dependencies[/\\]' }
$logging = @('log4j-api','log4j-core') | ForEach-Object {
    (Get-ChildItem -LiteralPath "$cache/modules-2/files-2.1/org.apache.logging.log4j/$_/2.17.1" -Recurse -Filter "$_-2.17.1.jar" -File).FullName
}
$files = (@($files) + @($logging) + @("$cache/forge_gradle/mcp_repo/net/minecraft/client/1.12.2/client-1.12.2-extra.jar")) | Select-Object -Unique
foreach ($file in $files) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing cache input: $file" }
}
$cp = $files -join ';'
$job = "$ValidationRoot/centrifuge-crafting-audit"
$classes = "$job/classes"
[void] [IO.Directory]::CreateDirectory($classes)
$restore = @{}
foreach ($name in @('TEMP','TMP','TMPDIR','JAVA_TOOL_OPTIONS','_JAVA_OPTIONS')) {
    $restore[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
    $value = if ($name.EndsWith('OPTIONS')) { $null } else { $job }
    [Environment]::SetEnvironmentVariable($name, $value, 'Process')
}
Push-Location -LiteralPath $job
try {
    & "$JavaHome/bin/javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$job" "-J-Duser.home=$job" `
        -proc:none -encoding UTF-8 -cp $cp -d $classes "$PSScriptRoot/BasicCentrifugeForgeCheck.java"
    if ($LASTEXITCODE -ne 0) { throw "javac exited $LASTEXITCODE" }
    & "$JavaHome/bin/java.exe" '-XX:-UsePerfData' "-Djava.io.tmpdir=$job" "-Duser.home=$job" `
        -cp "$classes;$cp" BasicCentrifugeForgeCheck $r56 $CandidateJson
    if ($LASTEXITCODE -ne 0) { throw "Forge parser check exited $LASTEXITCODE" }
} finally {
    Pop-Location
    foreach ($name in $restore.Keys) { [Environment]::SetEnvironmentVariable($name, $restore[$name], 'Process') }
}
