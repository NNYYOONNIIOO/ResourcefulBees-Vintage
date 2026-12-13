param([string]$Candidate, [switch]$BrewingData, [switch]$ChangedStacks, [switch]$BeekeeperSale, [switch]$HoneyContact)
$ErrorActionPreference = 'Stop'
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$workspace = (Get-Item -LiteralPath $repo).Parent.Parent.FullName
$validation = Join-Path $workspace 'work/forge-validation'
$paths = (Get-Content -LiteralPath "$validation/tmp/r92-calming-brewing-jei/offline-classpath.txt" -Raw).Trim().Split(';')
if ($paths.Count -lt 5) { throw 'Pinned Java 8 classpath is incomplete' }
$forge = Join-Path (Split-Path (Split-Path $paths[0] -Parent) -Parent) '1.12.2-14.23.5.2859/forge-1.12.2-14.23.5.2859-srg.jar'
$ffd = Join-Path $validation 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
if (!$Candidate) { $Candidate = Join-Path $workspace 'outputs/ResourcefulBees-Vintage-Forge-1.12.2-r94.jar' }
$Candidate = (Resolve-Path -LiteralPath $Candidate).Path
function RequireHash([string]$path, [string]$hash) {
    if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $hash) { throw "Hash mismatch: $path" }
}
RequireHash $forge 'c6fb88527165a8e050c230c6fbf81ae5de048606fce5baec08c9e7989ace5f91'
RequireHash $ffd '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
$jdk = 'C:/Program Files/Java/jdk1.8.0_202/bin'
$dirs = Join-Path $validation 'tmp'
$scratch = Join-Path $dirs 'r94-brewing-launch-audit'
New-Item -ItemType Directory -Path $scratch -Force | Out-Null
$lease = [IO.File]::Open("$scratch/run.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
$oldTemp, $oldTmp, $oldTmpdir = $env:TEMP, $env:TMP, $env:TMPDIR
$env:TEMP = $env:TMP = $env:TMPDIR = $dirs
$cp = (@($forge, $Candidate, $ffd) + @($paths | Select-Object -Skip 4)) -join ';'
Push-Location -LiteralPath $scratch
try {
    $run = @('-XX:-UsePerfData', "-Djava.io.tmpdir=$dirs", '-Djava.awt.headless=true')
    $compile = @($run | ForEach-Object { "-J$_" })
    & "$jdk/javac.exe" @compile -encoding UTF-8 -proc:none -cp $cp -d $scratch "$PSScriptRoot/R94BrewingLaunchAudit.java" *> javac.log
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath javac.log; throw 'Could not compile linkage verifier' }
    $features = @()
    if ($BrewingData) { $features += '--brewing-data' }
    if ($ChangedStacks) { $features += '--changed-stacks' }
    if ($BeekeeperSale) { $features += '--beekeeper-sale' }
    if ($HoneyContact) { $features += '--honey-contact' }
    & "$jdk/java.exe" @run '-Xverify:all' -cp "$scratch;$cp" R94BrewingLaunchAudit @features *> linkage.log
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath linkage.log -Tail 28; throw 'SRG LaunchWrapper linkage did not pass' }
    if (!(Select-String -LiteralPath linkage.log -Pattern '^PASS:' -Quiet)) { throw 'Missing final linkage witness' }
    if ($HoneyContact -and !(Select-String -LiteralPath linkage.log -Pattern 'PASS: common Forge transformer list linked 6 post-remap classes through LaunchWrapper; checked\s+13 transformed hook call\s+sites' -Quiet)) { throw 'Missing R99 honey SRG hook witness' }
    (Get-FileHash -LiteralPath $Candidate -Algorithm SHA256).Hash
    Get-Content -LiteralPath linkage.log | Select-String -Pattern '^PASS:'
} finally {
    Pop-Location
    $env:TEMP, $env:TMP, $env:TMPDIR = $oldTemp, $oldTmp, $oldTmpdir
    $lease.Dispose()
}
