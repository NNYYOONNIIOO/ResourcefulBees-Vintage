param([string]$ClasspathFile, [string]$ForgeSrgJar)
$ErrorActionPreference = 'Stop'
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$validation = Join-Path (Get-Item -LiteralPath $repo).Parent.Parent.FullName 'work/forge-validation'
if (!$ClasspathFile) { $ClasspathFile = Join-Path $validation 'tmp/r92-calming-brewing-jei/offline-classpath.txt' }
$classpath = (Get-Content -LiteralPath $ClasspathFile -Raw).Trim()
$entries = $classpath -split ';'
$mappedForge, $mappedJei, $mappedFfd = $entries[0..2]
if (!$ForgeSrgJar) {
    $ForgeSrgJar = Join-Path (Get-Item -LiteralPath $mappedForge).Directory.Parent.FullName `
        '1.12.2-14.23.5.2859/forge-1.12.2-14.23.5.2859-srg.jar'
}
function Pin([string]$File, [string]$Sha) {
    if ((Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash -ne $Sha) { throw "Pin mismatch: $File" }
}
Pin $mappedForge '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
Pin $ForgeSrgJar 'c6fb88527165a8e050c230c6fbf81ae5de048606fce5baec08c9e7989ace5f91'
Pin $mappedJei 'ee2762df8c1eea1ac6051d6bfd97d68c43b8abda92e382fcfa862add3d2fe0bd'
Pin $mappedFfd 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7'
Pin "$validation/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" `
    '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'

$scratch = Join-Path (Resolve-Path -LiteralPath "$validation/tmp").Path 'r94-calming-carrier'
New-Item -ItemType Directory -Path "$scratch/tmp", "$scratch/home", "$scratch/classes", "$scratch/no-source" -Force | Out-Null
$pkg = 'com/teamresourceful/resourcefulbees'
$main = "$repo/src/main/java/$pkg"
$files = @("$main/core/R94CalmingCarrierTransformer.java", "$main/registry/R94CalmingCarrierHooks.java",
    "$main/registry/CalmingContent.java", "$main/data/RecipeItemTags.java",
    "$repo/src/r92CalmingBrewingJeiAudit/java/$pkg/registry/R92CalmingBrewingForgeFixture.java",
    "$repo/src/r93CalmingBrewingJeiAudit/java/$pkg/registry/R93CalmingBrewingJeiBootstrap.java",
    "$repo/src/r93CalmingBrewingJeiAudit/java/$pkg/data/R93CalmingBrewingTagPacketFixture.java",
    "$repo/src/r91WorkbenchJeiCompat/java/$pkg/client/jei/HeadlessForgeClasses.java",
    "$PSScriptRoot/java/$pkg/registry/R94CalmingCarrierFixture.java")

$oldTemp, $oldTmp, $oldTmpdir = $env:TEMP, $env:TMP, $env:TMPDIR
$env:TEMP = $env:TMP = $env:TMPDIR = "$scratch/tmp"
$jvm = @("-Djava.io.tmpdir=$env:TEMP", "-Duser.home=$scratch/home", '-XX:-UsePerfData', '-Duser.language=en', '-Djava.awt.headless=true')
$javacJvm = $jvm | ForEach-Object { "-J$_" }
$basecp = "$scratch/classes;$repo/build/classes/java/main;$repo/src/main/resources;$classpath"
$fixture = 'com.teamresourceful.resourcefulbees.registry.R94CalmingCarrierFixture'
$lease = [IO.File]::Open("$scratch/runner.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
Push-Location -LiteralPath $scratch
try {
    $ErrorActionPreference = 'Continue'
    $version = & java @jvm -version 2>&1 | ForEach-Object { $_.ToString() }
    if ($LASTEXITCODE -ne 0 -or "$version" -notmatch 'java version "1\.8\.0_202"') { throw 'Java 8u202 required on PATH' }
    & javac @javacJvm -encoding UTF-8 -proc:none -sourcepath "$scratch/no-source" -cp $classpath -d "$scratch/classes" @files *> "$scratch/javac.log"
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/javac.log"; throw 'Thin javac failed' }
    & java @jvm -cp $basecp 'com.teamresourceful.resourcefulbees.client.jei.HeadlessForgeClasses' "$scratch/jei" *> "$scratch/jei-setup.log"
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/jei-setup.log"; throw 'Headless JEI launch setup failed' }
    & java @jvm -cp $basecp $fixture transform $mappedForge $ForgeSrgJar "$scratch/carrier" *> "$scratch/transform.log"
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/transform.log"; throw 'Carrier bytecode verification failed' }
    Select-String -LiteralPath "$scratch/transform.log" -Pattern '^PASS:'
    foreach ($mode in 'stock', 'patched') {
        $testcp = "$scratch/jei;$basecp"
        if ($mode -eq 'patched') { $testcp = "$scratch/carrier;$testcp" }
        & java @jvm '-Xverify:all' -cp $testcp $fixture $mode *> "$scratch/$mode.log"
        if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/$mode.log" -Tail 45; throw "Carrier $mode fixture failed" }
        Select-String -LiteralPath "$scratch/$mode.log" -Pattern '^PASS:'
    }
    Write-Output "Receipts: $scratch"
} finally {
    Pop-Location
    $lease.Dispose()
    $env:TEMP, $env:TMP, $env:TMPDIR = $oldTemp, $oldTmp, $oldTmpdir
}
