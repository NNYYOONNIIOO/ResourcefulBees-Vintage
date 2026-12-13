param([string]$MappedR90)
$ErrorActionPreference = 'Stop'
$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$root = (Get-Item -LiteralPath $repo).Parent.Parent.FullName
$fv = Join-Path $root 'work/forge-validation'
if (!$MappedR90) { $MappedR90 = Join-Path $fv 'port-build/build/classes/java/main' }
$MappedR90 = (Resolve-Path -LiteralPath $MappedR90).Path
$scratch = Join-Path $fv "tmp/r91-workbench-jei-compat/repro-$([Guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory -Path "$scratch/tmp", "$scratch/home", "$scratch/classes", "$scratch/no-source" -Force | Out-Null
$jdk = 'C:/Program Files/Java/jdk1.8.0_202/bin'
$cache = "$env:USERPROFILE/.gradle/caches"
$mapping = 'mapped_snapshot_20171003-1.12'
$forge = "$cache/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.12.2-14.23.5.2859_$mapping/forge-1.12.2-14.23.5.2859_$mapping.jar"
$jei = "$cache/forge_gradle/deobf_dependencies/mezz/jei/jei_1.12.2/4.16.1.1013_$mapping/jei_1.12.2-4.16.1.1013_$mapping.jar"
$ffd = "$cache/forge_gradle/deobf_dependencies/curse/maven/farmers-future-delight-1637097/9983436_$mapping/farmers-future-delight-1637097-9983436_$mapping.jar"
$r90 = Join-Path $root 'outputs/ResourcefulBees-Vintage-Forge-1.12.2-r90.jar'

function Pin([string]$File, [string]$Sha) {
    if ((Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash -ne $Sha) { throw "Pin mismatch: $File" }
    "$Sha  $File" | Add-Content -LiteralPath "$scratch/inputs.sha256" -Encoding utf8
}

function Jar([string]$Group, [string]$Name, [string]$Version) {
    $entry = "$cache/modules-2/files-2.1/$Group/$Name/$Version"
    $matches = @(Get-ChildItem -LiteralPath $entry -Directory | ForEach-Object {
        $file = Join-Path $_.FullName "$Name-$Version.jar"
        if (Test-Path -LiteralPath $file -PathType Leaf) { $file }
    })
    if ($matches.Count -ne 1) { throw "Need one exact cached JAR for ${Group}:${Name}:$Version" }
    $matches[0]
}

Pin $forge '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
Pin $jei 'ee2762df8c1eea1ac6051d6bfd97d68c43b8abda92e382fcfa862add3d2fe0bd'
Pin (Jar 'mezz.jei' 'jei_1.12.2' '4.16.1.1013') '52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685'
Pin "$fv/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
Pin $ffd 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7'
Pin $r90 '8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b'
$pkg = 'com/teamresourceful/resourcefulbees'
Pin "$MappedR90/$pkg/data/CraftingItemTagIngredient.class" '6f57410a4b23b014c409829e1958ba88d9840488175fa1a9ffd1485e149a1943'
Pin "$MappedR90/$pkg/data/BeeTraitRuntime.class" 'd8cab79082440bd8f1df8eb060514807b4cc1ffb6841232a2a4976ab995a4264'
Pin "$MappedR90/$pkg/data/WorldResourceView.class" '83427418c40b1bc93fb96eb9c05ba0cb0f07422b95205a225aa7b29b7bb2d5b2'

$cp = @($forge, $jei, $ffd, $MappedR90, "$cache/forge_gradle/mcp_repo/net/minecraft/client/1.12.2/client-1.12.2-extra.jar")
$cp += @(
    (Jar com.google.guava guava 21.0), (Jar it.unimi.dsi fastutil 7.1.0), (Jar org.apache.commons commons-lang3 3.5),
    (Jar net.minecraft launchwrapper 1.12), (Jar com.mojang authlib 1.5.25), (Jar com.google.code.gson gson 2.8.0),
    (Jar io.netty netty-all 4.1.9.Final), (Jar org.lwjgl.lwjgl lwjgl 2.9.4-nightly-20150209),
    (Jar org.apache.logging.log4j log4j-api 2.17.1), (Jar org.apache.logging.log4j log4j-core 2.17.1),
    (Jar org.ow2.asm asm-debug-all 5.2), (Jar com.google.code.findbugs jsr305 3.0.1),
    (Jar net.sf.trove4j trove4j 3.0.3), (Jar org.apache.maven maven-artifact 3.5.3), (Jar net.sf.jopt-simple jopt-simple 5.0.3),
    (Jar com.ibm.icu icu4j-core-mojang 51.2), (Jar commons-io commons-io 2.5), (Jar commons-codec commons-codec 1.10),
    (Jar net.java.jinput jinput 2.0.5), (Jar net.java.jutils jutils 1.0.0), (Jar org.lwjgl.lwjgl lwjgl_util 2.9.4-nightly-20150209)
)
$classpath = $cp -join ';'
Set-Content -LiteralPath "$scratch/classpath.txt" -Value $classpath -Encoding ascii
$source = "$repo/src/main/java/$pkg/client/jei"
$test = "$PSScriptRoot/java/$pkg"
$files = @("$source/JEICompat.java", "$source/WorkbenchJeiRecipes.java", "$test/client/jei/HeadlessForgeClasses.java",
    "$test/client/jei/WorkbenchJeiCompatFixture.java", "$test/data/WorkbenchTagFixture.java")
$files | ForEach-Object { "$((Get-FileHash -LiteralPath $_).Hash.ToLowerInvariant())  $_" } |
    Add-Content -LiteralPath "$scratch/inputs.sha256" -Encoding utf8

$oldTemp, $oldTmp, $oldTmpdir = $env:TEMP, $env:TMP, $env:TMPDIR
$env:TEMP = $env:TMP = $env:TMPDIR = "$scratch/tmp"
$jvm = @("-Djava.io.tmpdir=$env:TEMP", "-Duser.home=$scratch/home", '-XX:-UsePerfData', '-Duser.language=en', '-Xmx700m')
$javacJvm = $jvm | ForEach-Object { "-J$_" }
Push-Location -LiteralPath $scratch
try {
    $ErrorActionPreference = 'Continue'
    $version = & "$jdk/java.exe" @jvm -version 2>&1 | ForEach-Object { $_.ToString() }
    if ($LASTEXITCODE -ne 0 -or "$version" -notmatch 'java version "1\.8\.0_202"') { throw 'Java 8u202 required' }
    $version | Set-Content -LiteralPath "$scratch/java.log" -Encoding utf8
    & "$jdk/javac.exe" @javacJvm -encoding UTF-8 -proc:none -sourcepath "$scratch/no-source" -cp $classpath `
        -d "$scratch/classes" @files 2>&1 | ForEach-Object { $_.ToString() } | Set-Content -LiteralPath "$scratch/javac.log" -Encoding utf8
    if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath "$scratch/javac.log"; throw 'Thin javac failed' }
    $fixture = 'com.teamresourceful.resourcefulbees.client.jei'
    & "$jdk/java.exe" @jvm -cp "$scratch/classes;$classpath" "$fixture.HeadlessForgeClasses" "$scratch/transforms"
    if ($LASTEXITCODE -ne 0) { throw 'Fixture Forge launch transforms failed' }
    $testcp = "$scratch/transforms;$scratch/classes;$classpath"
    & "$jdk/java.exe" @jvm -cp $testcp "$fixture.WorkbenchJeiCompatFixture" red 2>&1 |
        ForEach-Object { $_.ToString() } | Set-Content -LiteralPath "$scratch/red.log" -Encoding utf8
    if ($LASTEXITCODE -ne 1 -or !(Select-String -LiteralPath "$scratch/red.log" -SimpleMatch 'NATIVE RED:' -Quiet) `
        -or !(Select-String -LiteralPath "$scratch/red.log" -SimpleMatch 'AssertionError: stale A workbench usage' -Quiet)) {
        throw "Unexpected red control: $scratch/red.log"
    }
    & "$jdk/java.exe" @jvm -cp $testcp "$fixture.WorkbenchJeiCompatFixture" 2>&1 |
        ForEach-Object { $_.ToString() } | Set-Content -LiteralPath "$scratch/green.log" -Encoding utf8
    if ($LASTEXITCODE -ne 0) { throw "Failed green fixture: $scratch/green.log" }
    Select-String -LiteralPath "$scratch/red.log", "$scratch/green.log" -Pattern '^(NATIVE RED:|PASS:)'
    Write-Output "Receipts: $scratch"
} finally {
    Pop-Location
    $env:TEMP, $env:TMP, $env:TMPDIR = $oldTemp, $oldTmp, $oldTmpdir
}
