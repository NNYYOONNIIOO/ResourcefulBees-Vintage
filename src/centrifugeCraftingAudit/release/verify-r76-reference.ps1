[CmdletBinding()]
param(
    [string] $ValidationRoot = 'D:/codex/2026-12-01/qi-wa/work/forge-validation',
    [string] $JavaHome = 'D:/java25',
    [string] $GradleHome = "$env:USERPROFILE/.gradle"
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $ValidationRoot).ProviderPath
$job = (Resolve-Path -LiteralPath "$root/centrifuge-crafting-audit/components-r76-srg").ProviderPath
$manifest = "$root/tmp/r74-block-predicate/fixed-26.3-nbt-classpath.txt"
$expectedServer = (Resolve-Path -LiteralPath "$root/tmp/r74-location-26.3-server.jar").ProviderPath
$parts = @((Get-Content -LiteralPath $manifest -Raw).Trim().Split(';') | Where-Object { -not $_.EndsWith('*') } |
    ForEach-Object { (Resolve-Path -LiteralPath $_).ProviderPath })
$dfu = @($parts | Where-Object { (Split-Path -Leaf $_) -eq 'datafixerupper-10.0.21.jar' })
if ($parts[0] -ne $expectedServer -or $dfu.Count -ne 1 -or
    (Get-FileHash -LiteralPath $expectedServer).Hash -ne 'a362163eec5d1612d520772bc16e5b39c09e3b234fdc045f56bf544284ee8ae6' -or
    (Get-FileHash -LiteralPath $dfu[0]).Hash -ne '3547cb1da8993fb7ebd42494d0e78997d2cfbe90c421f5efd022863e6909941e') {
    throw 'Expected the existing official inner 26.3 server JAR and DFU 10.0.21'
}
foreach ($name in 'log4j-core', 'log4j-slf4j2-impl') {
    $jars = @(Get-ChildItem -LiteralPath "$GradleHome/caches/modules-2/files-2.1/org.apache.logging.log4j/$name/2.26.0" `
        -Filter "$name-2.26.0.jar" -Recurse -File)
    if ($jars.Count -ne 1) { throw "Missing pinned classpath dependency $name" }
    $parts += $jars[0].FullName
}
$cp = $parts -join ';'
$classes = "$job/reference"
[void][IO.Directory]::CreateDirectory($classes)
$restore = @{}
$local = @{}
foreach ($name in 'TMP', 'TEMP', 'TMPDIR') { $local[$name] = "$job/tmp" }
foreach ($name in 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA') { $local[$name] = "$job/home" }
foreach ($name in 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH') { $local[$name] = $null }
foreach ($name in $local.Keys) {
    $restore[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
    if ($null -eq $local[$name]) { Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue }
    else { [Environment]::SetEnvironmentVariable($name, $local[$name], 'Process') }
}
$jvm = @('-XX:-UsePerfData', "-Djava.io.tmpdir=$job/tmp", "-Duser.home=$job/home", '-Dfile.encoding=UTF-8')
Push-Location -LiteralPath $job
try {
    & "$JavaHome/bin/javac.exe" @($jvm | ForEach-Object { '-J' + $_ }) -proc:none -encoding UTF-8 `
        -cp $cp -d $classes "$PSScriptRoot/R76CodecReference.java"
    if ($LASTEXITCODE) { throw 'Reference compile failed' }
    & "$JavaHome/bin/java.exe" @jvm --enable-native-access=ALL-UNNAMED -cp "$classes;$cp" `
        R76CodecReference "$PSScriptRoot/r76-components-recipe.json"
    if ($LASTEXITCODE) { throw 'Reference codec check failed' }
} finally {
    Pop-Location
    foreach ($name in $restore.Keys) {
        if ($null -eq $restore[$name]) { Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue }
        else { [Environment]::SetEnvironmentVariable($name, $restore[$name], 'Process') }
    }
}
