param([string]$ClasspathFile)
$ErrorActionPreference = 'Stop'
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$validation = Join-Path (Get-Item -LiteralPath $repo).Parent.Parent.FullName 'work/forge-validation'
if (!$ClasspathFile) { $ClasspathFile = Join-Path $validation 'tmp/r92-calming-brewing-jei/offline-classpath.txt' }
$classpath = (Get-Content -LiteralPath $ClasspathFile -Raw).Trim()
$entries = $classpath -split ';'
function Pin([string]$File, [string]$Sha) {
    if ((Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash -ne $Sha) { throw "Pin mismatch: $File" }
}
Pin $entries[0] '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
Pin $entries[1] 'ee2762df8c1eea1ac6051d6bfd97d68c43b8abda92e382fcfa862add3d2fe0bd'
Pin $entries[2] 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7'
Pin "$validation/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" `
    '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'

$scratch = Join-Path $validation 'tmp/r93-calming-brewing-client/repro'
New-Item -ItemType Directory -Path "$scratch/tmp", "$scratch/home", "$scratch/classes", "$scratch/no-source" -Force | Out-Null
$pkg = 'com/teamresourceful/resourcefulbees'
$main = "$repo/src/main/java/$pkg"
$files = @("$main/registry/CalmingContent.java", "$main/data/RecipeItemTags.java",
    "$main/client/jei/JEICompat.java", "$main/client/jei/CalmingBrewingJeiRecipes.java",
    "$repo/src/r92CalmingBrewingJeiAudit/java/$pkg/registry/R92CalmingBrewingForgeFixture.java",
    "$repo/src/r91WorkbenchJeiCompat/java/$pkg/client/jei/HeadlessForgeClasses.java")
$files += Get-ChildItem -LiteralPath "$PSScriptRoot/java" -Recurse -File -Filter '*.java' | ForEach-Object FullName

$oldTemp, $oldTmp, $oldTmpdir = $env:TEMP, $env:TMP, $env:TMPDIR
$env:TEMP = $env:TMP = $env:TMPDIR = "$scratch/tmp"
$jvm = @("-Djava.io.tmpdir=$env:TEMP", "-Duser.home=$scratch/home", '-XX:-UsePerfData', '-Duser.language=en', '-Djava.awt.headless=true')
$javacJvm = $jvm | ForEach-Object { "-J$_" }
$fixture = 'com.teamresourceful.resourcefulbees.client.jei'
$lease = [IO.File]::Open("$scratch/runner.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
Push-Location -LiteralPath $scratch
try {
    $ErrorActionPreference = 'Continue'
    $version = & java @jvm -version 2>&1 | ForEach-Object { $_.ToString() }
    if ($LASTEXITCODE -ne 0 -or "$version" -notmatch 'java version "1\.8\.0_202"') { throw 'Java 8u202 required on PATH' }
    & javac @javacJvm -encoding UTF-8 -proc:none -sourcepath "$scratch/no-source" -cp $classpath -d "$scratch/classes" @files *> "$scratch/javac.log"
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/javac.log"; throw 'Thin javac failed' }
    & java @jvm -cp "$scratch/classes;$classpath" "$fixture.HeadlessForgeClasses" "$scratch/transforms" *> "$scratch/transforms.log"
    if ($LASTEXITCODE -ne 0) { throw "Fixture launch transformations failed: $scratch/transforms.log" }
    $testcp = "$scratch/transforms;$scratch/classes;$repo/build/classes/java/main;$repo/src/main/resources;$classpath"
    & java @jvm -cp $testcp "$fixture.R93CalmingBrewingJeiFixture" native-only *> "$scratch/red.log"
    if ($LASTEXITCODE -ne 1 -or !(Select-String -LiteralPath "$scratch/red.log" -SimpleMatch 'calming Recipes at form 0: expected one wrapper, found 0' -Quiet)) {
        throw "Unexpected native-only control: $scratch/red.log"
    }
    & java @jvm -cp $testcp "$fixture.R93CalmingBrewingJeiFixture" *> "$scratch/green.log"
    if ($LASTEXITCODE -ne 0 -or !(Select-String -LiteralPath "$scratch/green.log" -Pattern '^PASS:' -Quiet)) {
        throw "Failed dynamic native Brewing fixture: $scratch/green.log"
    }
    Select-String -LiteralPath "$scratch/red.log", "$scratch/green.log" -Pattern '^PASS:|AssertionError:'
    Write-Output "Receipts: $scratch"
} finally {
    Pop-Location
    $lease.Dispose()
    $env:TEMP, $env:TMP, $env:TMPDIR = $oldTemp, $oldTmp, $oldTmpdir
}
