[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $WorkRoot,
    [Parameter(Mandatory)] [string] $Scratch,
    [Parameter(Mandatory)] [string] $JavaHome,
    [string] $Python = 'python'
)

$ErrorActionPreference = 'Stop'
$work = (Resolve-Path -LiteralPath $WorkRoot).ProviderPath
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).ProviderPath
$jdk = (Resolve-Path -LiteralPath $JavaHome).ProviderPath
$runRoot = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Scratch)
if (-not $runRoot.StartsWith($work.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase) -or
        $runRoot.StartsWith($repo + '\', [StringComparison]::OrdinalIgnoreCase) -or (Test-Path -LiteralPath $runRoot)) {
    throw 'Use a new scratch directory under -WorkRoot and outside the checkout.'
}
$launcher = Join-Path $work 'ffd17-mutation-world-launch-20261203\private-desktop.py'
$inputDir = Join-Path $work 'forge-validation'
$pin = Join-Path $inputDir 'use-verified-ffd.init.gradle'
$maven = Join-Path $inputDir 'inputs\maven'
$origin = Join-Path $maven 'curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar'
$gradleHome = Join-Path $work 'forge-gradle-home'
foreach ($path in @($launcher, $pin, $origin, (Join-Path $jdk 'bin\java.exe'), $gradleHome)) {
    if (-not (Test-Path -LiteralPath $path)) { throw "Required shelf client input missing: $path" }
}
$sha = (Get-FileHash -LiteralPath $origin -Algorithm SHA256).Hash
if ($sha -ne '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76') {
    throw "Unexpected SHA-256 for the FFD 1.7.1 (9983436) Maven input: $sha"
}

New-Item -ItemType Directory -Path $runRoot | Out-Null
$command = @"
@echo off
setlocal
cd /d "%RB_SHELF_REPO%" || exit /b 1
call gradlew.bat --offline --no-daemon --console=plain --max-workers=2 -Dorg.gradle.jvmargs= -Dnet.minecraftforge.gradle.test_certs=false -Dsun.net.client.defaultConnectTimeout=5000 -Dsun.net.client.defaultReadTimeout=5000 "-Drb.pinnedMaven=%RB_SHELF_FFD_MAVEN%" -I "%RB_SHELF_FFD_PIN%" -I src/shelfSmoke/client.init.gradle --project-cache-dir "%RB_SHELF_SCRATCH%\cache" "-PportWorkDir=%RB_SHELF_SCRATCH%\port" runClient
exit /b %errorlevel%
"@
[IO.File]::WriteAllText((Join-Path $runRoot 'verify.cmd'), $command + "`r`n", [Text.Encoding]::ASCII)
$spec = @{
    cwd = $runRoot
    executable = Join-Path $env:WINDIR 'System32\cmd.exe'
    args = @('/d', '/c', 'verify.cmd')
    environment = @{
        JAVA_HOME = $jdk
        GRADLE_USER_HOME = $gradleHome
        GRADLE_OPTS = '-Xmx2G'
        RB_SHELF_REPO = $repo
        RB_SHELF_FFD_PIN = $pin
        RB_SHELF_FFD_MAVEN = $maven
        RB_SHELF_SCRATCH = $runRoot
        RB_SHELF_PRIVATE_LAUNCH = '1'
    }
}
$specPath = Join-Path $runRoot 'gui-spec.json'
[IO.File]::WriteAllText($specPath, ($spec | ConvertTo-Json -Depth 4), (New-Object System.Text.UTF8Encoding($false)))
# Use the existing CreateDesktop + STARTUPINFO.lpDesktop helper, not Start-Process on the user desktop.
$log = Join-Path $runRoot 'gui.log'
Write-Host "FFD 1.7.1 (9983436) origin SHA-256: $sha"
& $Python $launcher $specPath $log | Tee-Object -FilePath (Join-Path $runRoot 'desktop.txt')
$code = $LASTEXITCODE
$run = Join-Path $runRoot 'port\run\client'
if (Test-Path -LiteralPath (Join-Path $run 'eula.txt')) { throw "Unexpected EULA file in $run" }
if ($code -ne 0) { throw "Shelf client exited $code; see $log" }
Get-Content -LiteralPath (Join-Path $run 'shelf-client-result.txt')
