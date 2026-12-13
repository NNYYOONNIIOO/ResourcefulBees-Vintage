param(
    [string]$ClasspathFile,
    [string]$Jdk = 'C:\Program Files\Java\jdk1.8.0_202',
    [switch]$IncludeShared
)
$ErrorActionPreference = 'Stop'
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$validation = Join-Path (Get-Item -LiteralPath $repo).Parent.Parent.FullName 'work/forge-validation'
if (!$ClasspathFile) { $ClasspathFile = Join-Path $validation 'tmp/r92-calming-brewing-jei/offline-classpath.txt' }
$entries = (Get-Content -Raw -LiteralPath $ClasspathFile).Trim() -split ';'
function Pin([string]$File, [string]$Sha) {
    if ((Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash -ne $Sha) { throw "Pin mismatch: $File" }
}
Pin $entries[0] '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
Pin $entries[1] 'ee2762df8c1eea1ac6051d6bfd97d68c43b8abda92e382fcfa862add3d2fe0bd'
Pin $entries[2] 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7'
if (@($entries | Where-Object { $_ -match 'farmers-future-delight' }).Count -ne 1) { throw 'Expected only mapped FFD 1.7.1' }
Pin "$validation/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" `
    '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
foreach ($module in @('junit/junit/4.13.2', 'org.hamcrest/hamcrest-core/1.3')) {
    $jars = @(Get-ChildItem -LiteralPath "$env:USERPROFILE/.gradle/caches/modules-2/files-2.1/$module" -Recurse -File -Filter '*.jar' |
        Where-Object { $_.Name -notmatch 'sources|javadoc' })
    if ($jars.Count -ne 1) { throw "Expected exactly one cached test dependency: $module" }
    $entries += $jars[0].FullName
}
# Current source and resources take precedence. The cached build supplies generated resources/bee classes only.
$classpath = (@("$repo/src/main/resources", "$validation/port-build/build/resources/main", "$validation/port-build/build/resources/test") + $entries) -join ';'
$scratch = Join-Path $validation "tmp/r95-brewing-lane/repro-$([Guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory -Path "$scratch/tmp", "$scratch/home", "$scratch/classes" -Force | Out-Null
$pkg = 'com/teamresourceful/resourcefulbees'
$suites = @('core/CalmingRemainderTransformerTest', 'data/CalmingNativeStandRemainderTest', 'data/CalmingBrewingTagTest')
if ($IncludeShared) {
    $suites += @('data/WorldResourceViewTest', 'data/MachineHoneyIntakeTest', 'data/RecipeFluidTagDependencyTest',
        'data/RecipeRegistryConditionsTest', 'item/BeeJarDimensionTest')
}
$files = @($suites | ForEach-Object { "$repo/src/test/java/$pkg/$_.java" })
$files += @("$repo/src/r92CalmingBrewingJeiAudit/java/$pkg/registry/R92CalmingBrewingForgeFixture.java",
    "$repo/src/r93CalmingBrewingJeiAudit/java/$pkg/registry/R93CalmingBrewingJeiBootstrap.java",
    "$repo/src/r91WorkbenchJeiCompat/java/$pkg/client/jei/HeadlessForgeClasses.java")
$files += Get-ChildItem -LiteralPath "$PSScriptRoot/java" -Recurse -File -Filter '*.java' | ForEach-Object FullName
$testClasses = $suites | ForEach-Object { 'com.teamresourceful.resourcefulbees.' + ($_ -replace '/', '.') }
$jei = 'com.teamresourceful.resourcefulbees.client.jei'
$previous = @{}
foreach ($key in @('TEMP', 'TMP', 'TMPDIR', 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS')) {
    $previous[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
    $value = if ($key -in @('TEMP', 'TMP', 'TMPDIR')) { "$scratch/tmp" } else { $null }
    [Environment]::SetEnvironmentVariable($key, $value, 'Process')
}
$jvm = @("-Djava.io.tmpdir=$env:TEMP", "-Duser.home=$scratch/home", '-XX:-UsePerfData', '-Duser.language=en', '-Djava.awt.headless=true')
$javacJvm = $jvm | ForEach-Object { "-J$_" }
Push-Location -LiteralPath $scratch
try {
    $ErrorActionPreference = 'Continue'
    $version = & "$Jdk/bin/java.exe" @jvm -version 2>&1 | ForEach-Object { $_.ToString() }
    if ($LASTEXITCODE -ne 0 -or "$version" -notmatch 'java version "1\.8\.0_202"') { throw 'Java 8u202 required' }
    & "$Jdk/bin/javac.exe" @javacJvm -encoding UTF-8 -proc:none -Xprefer:source -sourcepath "$repo/src/main/java" `
        -cp $classpath -d "$scratch/classes" @files *> "$scratch/javac.log"
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/javac.log"; throw 'Mapped javac failed' }
    $testcp = "$scratch/classes;$classpath"
    & "$Jdk/bin/java.exe" @jvm -cp $testcp org.junit.runner.JUnitCore @testClasses *> "$scratch/junit.log"
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/junit.log" -Tail 65; throw 'Brewing JUnit failed' }
    & "$Jdk/bin/java.exe" @jvm -cp $testcp "$jei.HeadlessForgeClasses" "$scratch/transforms" *> "$scratch/transforms.log"
    if ($LASTEXITCODE -ne 0) { throw "Test-only JEI access/event transforms failed: $scratch/transforms.log" }
    $testcp = "$scratch/transforms;$testcp"
    & "$Jdk/bin/java.exe" @jvm -cp $testcp "$jei.R95BrewingDataJeiFixture" native-only *> "$scratch/jei-red.log"
    if ($LASTEXITCODE -ne 1 -or !(Select-String -LiteralPath "$scratch/jei-red.log" -SimpleMatch `
            'accepted RB rows are indexed: expected 3, found 0' -Quiet)) { throw "Unexpected native-only control: $scratch/jei-red.log" }
    & "$Jdk/bin/java.exe" @jvm -cp $testcp "$jei.R95BrewingDataJeiFixture" *> "$scratch/jei-green.log"
    if ($LASTEXITCODE -ne 0 -or !(Select-String -LiteralPath "$scratch/jei-green.log" -Pattern '^PASS:' -Quiet)) {
        Get-Content -LiteralPath "$scratch/jei-green.log" -Tail 40
        throw "Failed native JEI fixture: $scratch/jei-green.log"
    }
    Select-String -LiteralPath "$scratch/junit.log", "$scratch/jei-red.log", "$scratch/jei-green.log" `
        -Pattern '^OK \(', 'AssertionError:', '^PASS:' | Select-Object -ExpandProperty Line
    Write-Output "Receipts: $scratch"
} finally {
    Pop-Location
    foreach ($key in $previous.Keys) { [Environment]::SetEnvironmentVariable($key, $previous[$key], 'Process') }
}
