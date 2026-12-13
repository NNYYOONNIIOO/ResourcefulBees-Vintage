# Build only the existing bee-render sidecar with its R79/R80 option, against cached inputs.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$ValidationRoot)
$ErrorActionPreference = 'Stop'
$v = (Get-Item -LiteralPath $ValidationRoot).FullName
$tmp = Join-Path $v 'tmp'
$scratch = Join-Path $tmp 'r80-layer-live'
$out = Join-Path $scratch 'build'
foreach ($path in $v, $tmp, $scratch, $out) {
    if ($path -in $scratch, $out -and !(Test-Path -LiteralPath $path)) { $null = New-Item -ItemType Directory -Path $path }
    $dir = Get-Item -LiteralPath $path
    if (!$dir.PSIsContainer -or ($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Expected a real validation directory: $path"
    }
}
$cache = Join-Path $env:USERPROFILE '.gradle/caches'
$jdk = 'C:/Program Files/Java/jdk1.8.0_202/bin'
$forgeVersion = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
$forge = Join-Path $cache "forge_gradle/minecraft_user_repo/net/minecraftforge/forge/$forgeVersion/forge-$forgeVersion.jar"
$port = Join-Path $v 'inputs/resourcefulbees-1.12.2-r77-6896cef3.jar'  # Unchanged renderer API; not the runtime candidate.
$ffd = Join-Path $v 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
$map = Join-Path $v 'port-build/build/createMcpToSrg/output.tsrg'
$remapper = Join-Path $cache 'forge_gradle/maven_downloader/net/md-5/SpecialSource/1.11.0/SpecialSource-1.11.0-shaded.jar'
$pins = [ordered]@{
    $forge = '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
    $port = '7da5ca15177a4bfb1d6a5b8ff61b62704e5baa56b02df5db52bc16c220d75af4'
    $ffd = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
    $map = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
    $remapper = '1551cebac79de89602ab26ee1a7036c3831cdfaeaf3d981f5192c90181c9d03a'
}
$manifest = foreach ($path in $pins.Keys) {
    if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ine $pins[$path]) { throw "Input hash mismatch: $path" }
    "$($pins[$path])  $path"
}
$libraries = @(
    'com.google.guava/guava/21.0', 'com.google.code.gson/gson/2.8.0',
    'org.apache.logging.log4j/log4j-api/2.15.0', 'org.apache.logging.log4j/log4j-core/2.15.0',
    'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209',
    'com.mojang/authlib/1.5.25', 'io.netty/netty-all/4.1.9.Final', 'net.minecraft/launchwrapper/1.12'
)
$deps = foreach ($coordinate in $libraries) {
    $group, $artifact, $version = $coordinate.Split('/')
    $files = @(Get-ChildItem -LiteralPath (Join-Path $cache "modules-2/files-2.1/$coordinate") -Recurse -File -Filter "$artifact-$version.jar")
    if ($files.Count -ne 1) { throw "Expected exactly one cached JAR for $coordinate" }
    $files[0].FullName
}
$cp = (@($forge, $port, $ffd) + $deps) -join ';'
$classes = (New-Item -ItemType Directory -Path (Join-Path $out 'classes')).FullName  # No reuse of stale classes.
$mcp = Join-Path $out 'bee-render-probe-r80-mcp.jar'
$srg = Join-Path $out 'bee-render-probe-r80-srg.jar'
$vm = @('-XX:-UsePerfData', '-Djava.awt.headless=true', '-Duser.language=en', '-Dfile.encoding=UTF-8', "-Duser.home=$out", "-Djava.io.tmpdir=$out", "-Dio.netty.native.workdir=$out")
$tools = $vm | ForEach-Object { "-J$_" }
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'java') -Recurse -File -Filter '*.java' | Sort-Object FullName | ForEach-Object FullName)
$envBefore = @{}
Push-Location -LiteralPath $out
try {
    foreach ($key in 'TEMP', 'TMP', 'TMPDIR', '_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH') {
        $envBefore[$key] = [Environment]::GetEnvironmentVariable($key)
        [Environment]::SetEnvironmentVariable($key, $(if ($key -in 'TEMP', 'TMP', 'TMPDIR') { $out }))
    }
    $manifest | Set-Content -LiteralPath 'build-inputs.sha256' -Encoding ascii
    $version = (& "$jdk/javac.exe" @tools -version 2>&1 | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $version -ne 'javac 1.8.0_202') { throw "Expected javac 8u202, got $version" }
    $version | Set-Content -LiteralPath 'javac.log' -Encoding ascii
    & "$jdk/javac.exe" @tools -encoding UTF-8 -proc:none -implicit:none -cp $cp -d $classes @sources 2>&1 | Tee-Object -Append -FilePath 'javac.log'
    if ($LASTEXITCODE) { throw "Probe javac failed: $LASTEXITCODE" }
    & "$jdk/jar.exe" @tools cf $mcp -C $classes .
    if ($LASTEXITCODE) { throw "Probe jar failed: $LASTEXITCODE" }
    & "$jdk/java.exe" @vm -cp "$remapper;$cp" net.md_5.specialsource.SpecialSource --live `
        --in-jar $mcp --out-jar $srg --srg-in $map 2>&1 | Tee-Object -FilePath 'remap.log'
    if ($LASTEXITCODE) { throw "Probe MCP-to-SRG remap failed: $LASTEXITCODE" }
    $listing = @(& "$jdk/jar.exe" @tools tf $srg)
    if ($LASTEXITCODE -or ($listing | Where-Object { $_ -notmatch '(/$|^META-INF/MANIFEST\.MF$|^(local/rb112/beerender/|com/teamresourceful/resourcefulbees/client/BeeDisplay).*\.class$)' })) {
        throw 'Unexpected entries in the SRG sidecar'
    }
    $code = @(& "$jdk/javap.exe" @tools -classpath $srg -c -p local.rb112.beerender.BeeRenderProbe local.rb112.beerender.ColoredLayerProbe)
    if ($LASTEXITCODE) { throw "Cannot disassemble SRG sidecar: $LASTEXITCODE" }
    $code | Set-Content -LiteralPath 'srg-javap.log' -Encoding ascii
    $text = $code -join "`n"
    foreach ($marker in 'EntityList.func_188429_b:', 'Render.func_76986_a:', 'RenderManager.func_78713_a:',
            'TextureManager.func_110579_a:', 'rb112.beeRenderProbe.layerData', 'layer-data-observations.tsv') {
        if (!$text.Contains($marker)) { throw "Missing SRG capture marker: $marker" }
    }
    $hash = (Get-FileHash -LiteralPath $srg -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $srg" | Tee-Object -FilePath 'probe.sha256'
    'OFFLINE_SRG_CHECKED_NOT_LAUNCHED'
} finally {
    foreach ($key in $envBefore.Keys) { [Environment]::SetEnvironmentVariable($key, $envBefore[$key]) }
    Pop-Location
}
