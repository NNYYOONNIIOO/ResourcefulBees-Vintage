[CmdletBinding()]
param(
    [string]$ValidationRoot = 'D:/codex/2026-12-01/qi-wa/work/forge-validation',
    [string]$JavaHome = 'C:/Program Files/Java/jdk1.8.0_202')
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false  # the immutable baseline intentionally exits 1

$validation = (Resolve-Path -LiteralPath $ValidationRoot).ProviderPath
$repo = (Resolve-Path -LiteralPath "$PSScriptRoot/../..").ProviderPath
$scratch = (Resolve-Path -LiteralPath "$validation/tmp").ProviderPath
$run = Join-Path $scratch ('controller-offhand-audit')
if (Test-Path -LiteralPath $run) { throw "Offline audit directory already exists: $run" }
$localTmp = Join-Path $run 'jvm-tmp'
$natives = Join-Path $run 'natives'
$oldTemp, $oldTmp, $oldTmpDir = $env:TEMP, $env:TMP, $env:TMPDIR
foreach ($path in @($localTmp, $natives)) { [void][IO.Directory]::CreateDirectory($path) }

function AssertHash([string]$Path, [string]$Expected) {
    if ((Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -ne $Expected) { throw "Hash drift: $Path" }
}

Push-Location -LiteralPath $run
try {
    $env:TEMP = $env:TMP = $env:TMPDIR = $localTmp
    AssertHash "$validation/inputs/forge-installer.jar" 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
    AssertHash "$validation/inputs/farmers-future-delight-9983436.download" '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
    $cpPaths = @(Get-Content -LiteralPath "$validation/tmp/bee-base-texture-pack/classpath.txt" | Select-Object -Skip 1)
    foreach ($path in $cpPaths) { if (!(Test-Path -LiteralPath $path)) { throw "Mapped classpath input missing: $path" } }
    if (@($cpPaths -match 'farmers-future-delight.*\.jar$').Count -ne 1 -or !(($cpPaths -match 'farmers-future-delight.*\.jar$') -match '9983436_mapped_snapshot')) { throw 'Expected exactly the mapped FFD 9983436 dependency' }
    $cp = $cpPaths -join ';'

    $lwjgl = Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1/org.lwjgl.lwjgl/lwjgl-platform/2.9.4-nightly-20150209/b84d5102b9dbfabfeb5e43c7e2828d98a7fc80e0/lwjgl-platform-2.9.4-nightly-20150209-natives-windows.jar'
    AssertHash $lwjgl 'f2e1f2c6bd7511a7504f389b8b716f5d8dc2fdc71e29c89b52644314cf0a228e'
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($lwjgl)
    try {
        foreach ($dll in @('lwjgl.dll', 'lwjgl64.dll')) {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry($dll), (Join-Path $natives $dll), $false)
        }
    } finally { $archive.Dispose() }

    $blob = 'a217e8e1d933718066833b41047edc28b4cc57a6'
    $old = Join-Path $run 'GuiColonyController.java'
    $source = @(git -C $repo --no-optional-locks cat-file blob $blob)
    if ($LASTEXITCODE) { throw 'Original GUI blob missing' }
    [IO.File]::WriteAllText($old, (($source -join "`n") + "`n"), [Text.UTF8Encoding]::new($false))
    if ((git -C $repo --no-optional-locks hash-object -- $old) -ne $blob) { throw 'Original GUI source differs from pinned blob' }
    $candidate = Join-Path $repo 'src/main/java/com/teamresourceful/resourcefulbees/client/GuiColonyController.java'
    $test = Join-Path $PSScriptRoot 'ColonyControllerOffhandMouseTest.java'

    foreach ($side in @('baseline', 'candidate')) {
        $src = if ($side -eq 'baseline') { $old } else { $candidate }
        $classes = Join-Path $run "classes-$side"
        [void][IO.Directory]::CreateDirectory($classes)
        & "$JavaHome/bin/javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$localTmp" -encoding UTF-8 -source 8 -target 8 -cp $cp -d $classes $src $test *> "javac-$side.log"
        if ($LASTEXITCODE -ne 0) { throw "javac $side failed: $run/javac-$side.log" }
        & "$JavaHome/bin/java.exe" '-XX:-UsePerfData' "-Djava.io.tmpdir=$localTmp" "-Djava.library.path=$natives" "-Dorg.lwjgl.librarypath=$natives" -cp "$classes;$cp" org.junit.runner.JUnitCore com.teamresourceful.resourcefulbees.client.ColonyControllerOffhandMouseTest *> "junit-$side.log"
        $code = $LASTEXITCODE
        $log = Get-Content -LiteralPath "junit-$side.log" -Raw
        if ($side -eq 'baseline') {
            if ($code -ne 1 -or $log -notmatch 'Tests run: 5,\s+Failures: 1' -or $log -notmatch '1\) sideBindingSendsOneSwapForTheClickedHotbarSlotNotThePreviousHover\(' -or $log -notmatch 'one original windowClick call expected:<1> but was:<0>') {
                throw "Baseline did not fail the sole expected assertion: $run/junit-baseline.log"
            }
            Write-Output 'baseline: expected single failure (Mouse 4 produced zero windowClick calls); other four passed'
        } else {
            if ($code -ne 0 -or $log -notmatch 'OK \(5 tests\)') { throw "Candidate failed: $run/junit-candidate.log" }
            Write-Output 'candidate: 5/5 headless GUI dispatch checks passed'
        }
    }
    Write-Output "Logs: $run"
} finally {
    $env:TEMP, $env:TMP, $env:TMPDIR = $oldTemp, $oldTmp, $oldTmpDir
    Pop-Location
}
