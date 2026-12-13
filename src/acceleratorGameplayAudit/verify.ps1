[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$')]
    [string]$RunId,
    [string]$ValidationRoot,
    [string]$JavaHome = 'C:/Program Files/Java/jdk1.8.0_202',
    [string]$GradleCache = "$env:USERPROFILE/.gradle/caches"
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path -LiteralPath "$PSScriptRoot/../..").Path
if (!$ValidationRoot) { $ValidationRoot = "$repo/../../work/forge-validation" }
$root = (Resolve-Path -LiteralPath $ValidationRoot).Path
$job = Join-Path $root "tmp/accelerator-gameplay-r64/$RunId"
$forge = "$GradleCache/forge_gradle"
$tag = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
$jars = @(
    "$forge/minecraft_user_repo/net/minecraftforge/forge/$tag/forge-$tag.jar",
    "$forge/minecraft_repo/versions/1.12.2/client-extra.jar"
)
foreach ($jar in @(
    'com/google/guava/guava/21.0/guava-21.0.jar',
    'com/google/code/gson/gson/2.8.0/gson-2.8.0.jar',
    'it/unimi/dsi/fastutil/7.1.0/fastutil-7.1.0.jar',
    'org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar',
    'commons-io/commons-io/2.5/commons-io-2.5.jar',
    'com/mojang/authlib/1.5.25/authlib-1.5.25.jar',
    'io/netty/netty-all/4.1.9.Final/netty-all-4.1.9.Final.jar',
    'org/apache/logging/log4j/log4j-api/2.19.0/log4j-api-2.19.0.jar',
    'org/apache/logging/log4j/log4j-core/2.19.0/log4j-core-2.19.0.jar'
)) { $jars += "$forge/maven_downloader/$jar" }
$modules = "$GradleCache/modules-2/files-2.1"
foreach ($jar in @(
    'junit/junit/4.13.2/junit-4.13.2.jar',
    'org.hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar',
    'net.minecraft/launchwrapper/1.12/launchwrapper-1.12.jar',
    'org.ow2.asm/asm-debug-all/5.2/asm-debug-all-5.2.jar'
)) {
    $matches = @(Get-ChildItem -LiteralPath "$modules/$([IO.Path]::GetDirectoryName($jar))" -Directory |
        ForEach-Object { Join-Path $_.FullName ([IO.Path]::GetFileName($jar)) } |
        Where-Object { Test-Path -LiteralPath $_ -PathType Leaf })
    if ($matches.Count -ne 1) { throw "Expected one cached module: $jar" }
    $jars += $matches[0]
}
$bin = "$JavaHome/bin"
foreach ($inputFile in ($jars + @("$bin/javac.exe", "$bin/java.exe"))) {
    if (!(Test-Path -LiteralPath $inputFile -PathType Leaf)) { throw "Missing local input: $inputFile" }
}
$cp = $jars -join ';'
$part = 'com/teamresourceful/resourcefulbees/creative/TileAccelerator'
$production = "src/main/java/$part.java"
$test = "$repo/src/test/java/${part}ParityTest.java"
$baseline = '029161fc532b91484eb52db2d31fdad18e1a7a9d'
$old = & git -C $repo show "${baseline}:$production"
if ($LASTEXITCODE -ne 0) { throw 'Missing pinned baseline source' }
if (Test-Path -LiteralPath $job) { throw "Evidence already exists: $job; choose a fresh RunId" }
$null = New-Item -ItemType Directory -Path $job
Write-Host "Evidence: $job"
$utf8 = [Text.UTF8Encoding]::new($false)
$oldFile = "$job/TileAccelerator.java"
[IO.File]::WriteAllLines($oldFile, [string[]]$old, $utf8)

function Invoke-Logged($Exe, $NativeArgs, $Log) {
    $ErrorActionPreference = 'Continue'
    $lines = @(& $Exe @NativeArgs 2>&1 | ForEach-Object { $_.ToString() })
    $status = $LASTEXITCODE
    [IO.File]::WriteAllLines($Log, [string[]]$lines, $utf8)
    foreach ($line in $lines) { Write-Host $line }
    return @{ Exit = $status; Lines = $lines }
}

function Test-Source($Label, $Source) {
    $out = "$job/$Label"
    foreach ($dir in @("$out/classes", "$out/tmp", "$out/home")) { $null = [IO.Directory]::CreateDirectory($dir) }
    $envBefore = @{}
    foreach ($key in @('TEMP', 'TMP', 'TMPDIR')) {
        $envBefore[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, "$out/tmp", 'Process')
    }
    $flags = @('-XX:-UsePerfData', "-Djava.io.tmpdir=$out/tmp", "-Duser.home=$out/home", '-Duser.language=en', '-Duser.country=US')
    $compilerFlags = @($flags | ForEach-Object { '-J' + $_ })
    Push-Location -LiteralPath $out
    try {
        Write-Host "=== $Label ==="
        $result = Invoke-Logged "$bin/javac.exe" ($compilerFlags + @('-proc:none', '-encoding', 'UTF-8', '-classpath', $cp, '-d', "$out/classes", $Source, $test)) "$out/compile.log"
        if ($result.Exit -ne 0) { throw "$Label compile exit $($result.Exit)" }
        return Invoke-Logged "$bin/java.exe" ($flags + @('-cp', "$out/classes;$cp", 'org.junit.runner.JUnitCore', 'com.teamresourceful.resourcefulbees.creative.TileAcceleratorParityTest')) "$out/junit.log"
    } finally {
        Pop-Location
        foreach ($key in $envBefore.Keys) { [Environment]::SetEnvironmentVariable($key, $envBefore[$key], 'Process') }
    }
}

$red = Test-Source 'baseline' $oldFile
foreach ($expected in @('extra tick propagated water before its scheduled update',
                           'extra tick propagated lava before its scheduled update',
                           'extra chest event attempts / sounds')) {
    if (!($red.Lines | Select-String -SimpleMatch $expected)) { throw "Baseline did not reproduce: $expected" }
}
if ($red.Exit -ne 1 -or $red.Lines -notcontains 'Tests run: 5,  Failures: 3') { throw 'Unexpected baseline result' }
$green = Test-Source 'candidate' "$repo/$production"
if ($green.Exit -ne 0 -or $green.Lines -notcontains 'OK (5 tests)') { throw 'Candidate checks failed' }
Write-Host 'PASS: baseline failed exactly the three witness cases; candidate passed all five.'
