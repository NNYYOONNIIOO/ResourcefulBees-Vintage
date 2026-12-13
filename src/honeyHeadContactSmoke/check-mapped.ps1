param(
    [ValidateSet('control','fixed','both')][string]$Mode = 'both',
    [Parameter(Mandatory = $true)][string]$Scratch,
    [string]$JavaBin = 'C:/Program Files/Java/jdk1.8.0_202/bin',
    [string]$GradleHome = "$env:USERPROFILE/.gradle"
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path -LiteralPath "$PSScriptRoot/../..").Path
$validation = (Resolve-Path -LiteralPath "$repo/../../work/forge-validation").Path
$root = (Resolve-Path -LiteralPath "$validation/tmp").Path
$scratchPath = [IO.Path]::GetFullPath($Scratch)
$parent = (Resolve-Path -LiteralPath (Split-Path -Parent $scratchPath)).Path
if ($parent -ne $root -or (Test-Path -LiteralPath $scratchPath)) {
    throw 'Use a fresh direct child of the validation tmp directory'
}
$cover = 'src/main/java/com/teamresourceful/resourcefulbees/honey/BlockHoneyLiquid.java'
$test = 'src/test/java/com/teamresourceful/resourcefulbees/honey/HoneyHeadContactTest.java'
$control = 'de48997a0690dcbbd4e4c863a557a3a8a3d5dc1c'
$mapped = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
$cache = "$GradleHome/caches"
$release = "$validation/inputs/resourcefulbees-1.12.2-r63-537094b9.jar"
if ((Get-FileHash -LiteralPath $release -Algorithm SHA256).Hash -ne '537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed') {
    throw 'The offline unit ABI input is not the archived R63 production JAR'
}
function CachedJar($Group, $Name, $Version) {
    $found = @(Get-ChildItem -LiteralPath "$cache/modules-2/files-2.1/$Group/$Name/$Version" -Recurse -File -Filter "$Name-$Version.jar")
    if ($found.Count -ne 1) { throw "Expected one cache entry for $Group/$Name/$Version" }
    $found[0].FullName
}
$entries = @(
    "$cache/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/$mapped/forge-$mapped.jar"
    $release
    (CachedJar 'org.ow2.asm' 'asm-debug-all' '5.2')
    (CachedJar 'net.minecraft' 'launchwrapper' '1.12')
    (CachedJar 'org.apache.logging.log4j' 'log4j-api' '2.15.0')
    (CachedJar 'org.apache.logging.log4j' 'log4j-core' '2.15.0')
    "$cache/forge_gradle/mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar"
    "$cache/forge_gradle/minecraft_repo/versions/1.12.2/client-extra.jar"
    (CachedJar 'junit' 'junit' '4.13.2')
    (CachedJar 'org.hamcrest' 'hamcrest-core' '1.3')
    (CachedJar 'com.google.code.findbugs' 'jsr305' '3.0.1')
)
$entries | ForEach-Object { if (-not (Test-Path -LiteralPath $_ -PathType Leaf)) { throw "Cache missing: $_" } }
foreach ($dir in ('control-src','home','tmp','control-classes','fixed-classes')) {
    [void][IO.Directory]::CreateDirectory((Join-Path $scratchPath $dir))
}
$oldSource = "$scratchPath/control-src/BlockHoneyLiquid.java"
python -B -c 'from pathlib import Path; import subprocess,sys; Path(sys.argv[3]).write_bytes(subprocess.check_output(["git","-C",sys.argv[1],"cat-file","blob",sys.argv[2]]))' $repo $control $oldSource
if ($LASTEXITCODE -ne 0 -or (git -C $repo hash-object --no-filters -- $oldSource) -ne $control) { throw 'Wrong compiled control source' }
$cp = $entries -join ';'
$vm = @('-XX:-UsePerfData', "-Djava.io.tmpdir=$scratchPath/tmp", "-Duser.home=$scratchPath/home")
$compiler = @($vm | ForEach-Object { "-J$_" }) + @('-encoding', 'UTF-8', '-proc:none', '-implicit:none')
$localVars = @{'TEMP'="$scratchPath/tmp"; 'TMP'="$scratchPath/tmp"; 'TMPDIR'="$scratchPath/tmp";
    'HOME'="$scratchPath/home"; 'APPDATA'="$scratchPath/home"; 'LOCALAPPDATA'="$scratchPath/home";
    'JAVA_TOOL_OPTIONS'=$null; '_JAVA_OPTIONS'=$null; 'JDK_JAVA_OPTIONS'=$null}
$prior = @{}
Push-Location -LiteralPath $scratchPath
try {
    foreach ($key in $localVars.Keys) {
        $prior[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, $localVars[$key], 'Process')
    }
    $variants = if ($Mode -eq 'both') { 'control', 'fixed' } else { $Mode }
    foreach ($variant in $variants) {
        $source = if ($variant -eq 'control') { $oldSource } else { "$repo/$cover" }
        $out = "$scratchPath/$variant-classes"
        & "$JavaBin/javac.exe" @compiler -cp $cp -d $out $source "$repo/$test"
        if ($LASTEXITCODE -ne 0) { throw "$variant mapped compile failed" }
        $run = & "$JavaBin/java.exe" @vm -cp "$out;$cp" org.junit.runner.JUnitCore `
            com.teamresourceful.resourcefulbees.honey.HoneyHeadContactTest
        $code = $LASTEXITCODE
        $run | Set-Content -LiteralPath "$scratchPath/$variant.log" -Encoding UTF8
        "=== $variant JVM exit=$code ==="
        $run | Select-String -Pattern '^OK \(|^Tests run: |^\d+\) |AssertionError' | ForEach-Object Line
        if ($variant -eq 'control') {
            if ($code -ne 1 -or $run -notcontains 'Tests run: 6,  Failures: 4') { throw 'Expected exactly four parity failures in the control' }
            foreach ($message in ('eyes +0.95 above an exposed source', 'just above the source surface', 'different honey above', 'eyes above level 4 honey under a roof')) {
                if ($run -notcontains "java.lang.AssertionError: $message") { throw "Missing control failure: $message" }
            }
        } elseif ($code -ne 0 -or $run -notcontains 'OK (6 tests)') {
            throw 'Fixed mapped tests did not pass'
        }
    }
} finally {
    foreach ($key in $prior.Keys) { [Environment]::SetEnvironmentVariable($key, $prior[$key], 'Process') }
    Pop-Location
}
