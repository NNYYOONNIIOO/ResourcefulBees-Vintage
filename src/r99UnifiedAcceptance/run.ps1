param([Parameter(Mandatory)][string[]]$ChangedSuite,
      [ValidatePattern('^r[0-9]+$')][string]$RunId = 'r99')
$ErrorActionPreference = 'Stop'
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$workspace = (Get-Item -LiteralPath $repo).Parent.Parent.FullName
$validation = Join-Path $workspace 'work/forge-validation'
$buildRoot = Join-Path $validation 'port-build'
$projectCache = Join-Path $validation 'project-cache'
$javaTemp = Join-Path $validation 'tmp'
$receipts = Join-Path $validation 'receipts'
$init = Join-Path $validation 'use-verified-ffd.init.gradle'
$previousRunId = $env:RB_ACCEPTANCE_RUN_ID
$jdk = 'C:\Program Files\Java\jdk1.8.0_202'
foreach ($dir in @($buildRoot, $projectCache, $javaTemp, $receipts)) {
    if (!(Test-Path -LiteralPath $dir -PathType Container)) { throw "Existing validation root required: $dir" }
}
if ((Get-FileHash -LiteralPath $init -Algorithm SHA256).Hash -cne '1824A03B4F456773556C88D48CD35ED46CD4E241E1158CC6E2628EEFC1C4C102') {
    throw 'Unverified FFD repository initialization script'
}
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$env:PATH"
$env:TEMP = $env:TMP = $env:TMPDIR = $javaTemp
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$javaTemp -XX:-UsePerfData"
$env:JDK_JAVA_OPTIONS = $env:_JAVA_OPTIONS = $env:GRADLE_OPTS = $env:CLASSPATH = ''
$ver = & "$jdk\bin\java.exe" -version 2>&1 | Out-String
if ($LASTEXITCODE -or $ver -notmatch 'version "1\.8\.0_202"') { throw 'Java 8u202 required' }
$lease = [IO.File]::Open((Join-Path $javaTemp "$RunId-offline.lock"), [IO.FileMode]::OpenOrCreate,
        [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
Push-Location -LiteralPath $repo
try {
    $env:RB_ACCEPTANCE_RUN_ID = $RunId
    $auditor = Join-Path $PSScriptRoot 'audit.py'
    & python -B $auditor freeze
    if ($LASTEXITCODE) { throw 'Could not freeze the checked-in inputs' }
    $gradle = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
            '-Dnet.minecraftforge.gradle.test_certs=false', "-Djava.io.tmpdir=$javaTemp", '--project-cache-dir', $projectCache,
            "-Drb.pinnedMaven=$validation\inputs\maven", "-PportWorkDir=$buildRoot", '-I', $init,
            '-I', 'gradle/validation-bounded-workers.init.gradle', '-PvalidationTestForks=3', '-PcoalSmoke',
            'build', 'reobfJar', 'verifyFfdMapping', 'smokeClasses')
    ($gradle | ConvertTo-Json) | Set-Content -LiteralPath "$receipts/systems-ffd171-$RunId-build-arguments.json" -Encoding utf8
    $log = Join-Path $receipts "systems-ffd171-$RunId-build.log"
    & .\gradlew.bat @gradle *> $log
    $code = $LASTEXITCODE
    Get-Content -LiteralPath $log -Tail 24
    if ($code -ne 0) { throw "Gradle exited $code; see $log" }
    $candidate = Join-Path $buildRoot 'build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar'
    $linkage = Join-Path $receipts "systems-ffd171-$RunId-srg-linkage.log"
    & 'src/r94BrewingLaunchAudit/run.ps1' -Candidate $candidate -BrewingData -ChangedStacks -BeekeeperSale -HoneyContact *> $linkage
    $seal = @('seal')
    foreach ($suite in $ChangedSuite) { $seal += @('--suite', $suite) }
    & python -B $auditor @seal
    if ($LASTEXITCODE) { throw 'R99 sealing failed; no candidate accepted' }
} finally {
    Pop-Location
    $lease.Dispose()
    if ($null -eq $previousRunId) { Remove-Item Env:RB_ACCEPTANCE_RUN_ID -ErrorAction SilentlyContinue }
    else { $env:RB_ACCEPTANCE_RUN_ID = $previousRunId }
}
