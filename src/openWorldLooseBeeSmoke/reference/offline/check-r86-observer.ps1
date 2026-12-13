param([switch]$Baseline)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$utf8 = [Text.UTF8Encoding]::new($false)
$reference = Split-Path -Parent $PSScriptRoot
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../../..'))
$validation = [IO.Path]::GetFullPath((Join-Path $repo '../../work/forge-validation'))
$jdk = 'D:\java25'

function Assert-Hash([string]$Path, [string]$Expected) {
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $Path).Hash.ToLowerInvariant() -cne $Expected) {
        throw "Sealed input hash mismatch: $Path"
    }
}

$archived = Join-Path $validation 'receipts/rb26-loose-terrain-plains-01/preflight.json'
Assert-Hash $archived '93be16836b74cda60557e962513708a26f482cb654e26f08ece644ea26dab228'
$verified = (Get-Content -Raw -LiteralPath $archived | ConvertFrom-Json).verified
Assert-Hash (Join-Path $jdk 'release') $verified.java_25.release_sha256
Assert-Hash (Join-Path $jdk 'bin/java.exe') $verified.java_25.java_exe_sha256
Assert-Hash $verified.'clientRunClasspath.txt'.path $verified.'clientRunClasspath.txt'.sha256
Assert-Hash $verified.fixed_rb_jar.path 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'
Assert-Hash (Join-Path $reference 'protocol.json') 'f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6'
$cp = $verified.client_classpath_paths
foreach ($inputPath in $cp) {
    if (-not (Test-Path -LiteralPath $inputPath)) { throw "Sealed classpath entry missing: $inputPath" }
}
function ClasspathPin([string]$Name, [string]$Hash) {
    $found = @($cp | Where-Object { [IO.Path]::GetFileName($_) -ceq $Name })
    if ($found.Count -ne 1) { throw "Expected one sealed $Name" }
    Assert-Hash $found[0] $Hash
    return $found[0]
}
$patched = ClasspathPin 'minecraft-patched-26.3.0.46-beta.jar' 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c'
$bus = ClasspathPin 'bus-8.0.5.jar' '705e24f37752809499a5cd0c7dd31eaabf3d933c5d3b2060168e94e9ef62593a'
$asm = ClasspathPin 'asm-9.10.1.jar' 'ed825d10ab1399c8c0cb669e688cf0c8c82629b4c8399b58352b68e92ca10fcb'
$null = ClasspathPin 'neoforge-26.3.0.46-beta-universal.jar' 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b'
$null = ClasspathPin 'olympus-neoforge-26.3-1.9.5.jar' 'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e'
$null = ClasspathPin 'gson-2.14.0.jar' '2cbd119bf1961c28788310963dc80ba65f58cdeec1dd139c8bdb1240faa2c36f'

function Assert-Directory([string]$Path) {
    $item = Get-Item -LiteralPath $Path -Force
    if (-not $item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Expected a real directory: $Path"
    }
}
$parent = Join-Path $validation 'tmp'
Assert-Directory $parent
$root = Join-Path $parent 'r86-observer-26'
if (-not (Test-Path -LiteralPath $root)) { $null = New-Item -ItemType Directory -Path $root }
Assert-Directory $root
$mode = if ($Baseline) { 'red' } else { 'green' }
$run = (New-Item -ItemType Directory -Path (Join-Path $root "$mode-$([guid]::NewGuid().ToString('N'))")).FullName
$classes = (New-Item -ItemType Directory -Path (Join-Path $run 'classes')).FullName
$tests = (New-Item -ItemType Directory -Path (Join-Path $run 'tests')).FullName
$scratchHome = (New-Item -ItemType Directory -Path (Join-Path $run 'home')).FullName
Write-Output "Scratch: $run"

function Args-File([string]$Name, [string[]]$Values) {
    $path = Join-Path $run "$Name.args"
    [IO.File]::WriteAllLines($path, [string[]]($Values | ForEach-Object { '"' + $_.Replace('\', '\\').Replace('"', '\"') + '"' }), $utf8)
    return "@$path"
}
function Run-Jdk([string]$Tool, [string[]]$Argv, [string]$Log, [int]$Expect = 0) {
    $output = @(& (Join-Path $jdk "bin/$Tool.exe") @Argv 2>&1 | ForEach-Object { $_.ToString() })
    $code = $LASTEXITCODE
    [IO.File]::WriteAllLines((Join-Path $run "$Log.log"), [string[]]$output, $utf8)
    if ($code -ne $Expect) { throw "$Tool exited $code (expected $Expect); see $run/$Log.log" }
    return $output
}

$envOverride = @{
    TMP=$run; TEMP=$run; TMPDIR=$run; HOME=$scratchHome; USERPROFILE=$scratchHome; APPDATA=$scratchHome; LOCALAPPDATA=$scratchHome
    CLASSPATH=$null; JAVA_TOOL_OPTIONS=$null; _JAVA_OPTIONS=$null; JDK_JAVA_OPTIONS=$null; JDK_JAVAC_OPTIONS=$null
}
$saved = @{}
Push-Location -LiteralPath $run
try {
    foreach ($key in $envOverride.Keys) {
        $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        if ($null -eq $envOverride[$key]) { Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue }
        else { [Environment]::SetEnvironmentVariable($key, $envOverride[$key], 'Process') }
    }
    $vm = @('-XX:-UsePerfData', "-Djava.io.tmpdir=$run", "-Duser.home=$scratchHome")
    $jvm = @($vm | ForEach-Object { "-J$_" })
    $flags = @('--release', '25', '-proc:none', '-encoding', 'UTF-8')
    $javaSources = Join-Path $reference 'java/rb26/openworldloose'
    $observer = Join-Path $javaSources 'LooseBeeObserver.java'
    if ($Baseline) {
        $original = @(& git -C $repo show '2b761a43:src/openWorldLooseBeeSmoke/reference/java/rb26/openworldloose/LooseBeeObserver.java')
        if ($LASTEXITCODE -ne 0 -or $original.Count -eq 0) { throw 'Could not read baseline observer from Git' }
        $observer = Join-Path $run 'LooseBeeObserver.java'
        [IO.File]::WriteAllText($observer, ($original -join "`n") + "`n", $utf8)
    }
    $null = Run-Jdk javac ($jvm + (Args-File javac ($flags + @('-classpath', ($cp -join ';'), '-d', $classes,
        $observer, (Join-Path $javaSources 'NativeJoinPath.java'))))) javac
    $jar = Join-Path $run 'rb26-open-world-loose-bee-probe.jar'
    $null = Run-Jdk jar ($jvm + @('--create', '--date=2000-01-01T00:00:00Z', '--file', $jar,
        '-C', $classes, '.', '-C', (Join-Path $reference 'resources'), '.')) jar
    $testCp = (@($tests, $jar) + $cp) -join ';'
    $null = Run-Jdk javac ($jvm + (Args-File tests ($flags + @('-classpath', $testCp, '-d', $tests,
        (Join-Path $PSScriptRoot 'R86ObserverAbi.java'), (Join-Path $PSScriptRoot 'CheckNative.java'))))) tests
    $expect = if ($Baseline) { 1 } else { 0 }
    $out = Run-Jdk java (Args-File abi ($vm + @('-classpath', $testCp, 'rb26.openworldloose.R86ObserverAbi', $run))) abi $expect
    if ($Baseline) {
        if ($out -cnotcontains 'Caused by: java.lang.IllegalStateException: Wrong plan schema or protocol') {
            throw "Baseline did not reject v2 for the expected reason; see $run/abi.log"
        }
        Write-Output 'RED: baseline Java fixture exited 1 at the first v2 plan (Wrong plan schema or protocol).'
    } else {
        $out | Write-Output
        $native = Run-Jdk java ($vm + @('-classpath', (@($tests, $jar, $asm) -join ';'),
            'rb26.openworldloose.CheckNative', $patched, $bus, $jar)) native
        $nativePass = @($native | Where-Object { $_ -clike 'PASS: fixed 26.3 native stack,*' })
        if ($nativePass.Count -ne 1) { throw "Missing native stack regression result; see $run/native.log" }
        $nativePass | Write-Output
        $null = Run-Jdk javap ($jvm + @('-p', '-c', '-classpath', $jar,
            'rb26.openworldloose.LooseBeeObserver', 'rb26.openworldloose.LooseBeeObserver$Window')) bytecode
    }
    Write-Output "Offline JAR SHA-256: $((Get-FileHash -Algorithm SHA256 -LiteralPath $jar).Hash.ToLowerInvariant())  $jar"
} finally {
    foreach ($key in $saved.Keys) {
        if ($null -eq $saved[$key]) { Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue }
        else { [Environment]::SetEnvironmentVariable($key, $saved[$key], 'Process') }
    }
    Pop-Location
}
