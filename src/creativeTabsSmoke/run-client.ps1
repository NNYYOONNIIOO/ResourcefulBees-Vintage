[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Scratch,
    [Parameter(Mandatory)] [string] $JavaHome,
    [Parameter(Mandatory)] [string] $GradleHome,
    [Parameter(Mandatory)] [string] $FfdInputDir,
    [Parameter(Mandatory)] [string] $PrivateDesktopLauncher,
    [ValidateSet('builtin','external','minimal')] [string] $Mode = 'builtin',
    [string] $Python = 'python'
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).ProviderPath
$jdk = (Resolve-Path -LiteralPath $JavaHome).ProviderPath
$gradle = (Resolve-Path -LiteralPath $GradleHome).ProviderPath
$launcher = (Resolve-Path -LiteralPath $PrivateDesktopLauncher).ProviderPath
$inputDir = (Resolve-Path -LiteralPath $FfdInputDir).ProviderPath
$pin = Join-Path $inputDir 'use-verified-ffd.init.gradle'
$maven = Join-Path $inputDir 'inputs\maven'
$origin = Join-Path $maven 'curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar'
$runRoot = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Scratch)
if ((Test-Path -LiteralPath $runRoot) -or $runRoot.StartsWith($repo + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Use a new scratch directory outside the checkout.'
}
foreach ($path in @($pin, $origin, (Join-Path $jdk 'bin\java.exe'), (Join-Path $gradle 'caches'))) {
    if (-not (Test-Path -LiteralPath $path)) { throw "Required probe input missing: $path" }
}
$sha = (Get-FileHash -LiteralPath $origin -Algorithm SHA256).Hash
if ($sha -ne '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76') {
    throw "Unexpected SHA-256 for the FFD 1.7.1 (9983436) Maven input: $sha"
}

New-Item -ItemType Directory -Path $runRoot | Out-Null
$command = @"
@echo off
setlocal
cd /d "%RB_CREATIVE_REPO%" || exit /b 1
call gradlew.bat --offline --no-daemon --console=plain --max-workers=2 -Dorg.gradle.jvmargs= -Dnet.minecraftforge.gradle.test_certs=false -Dsun.net.client.defaultConnectTimeout=5000 -Dsun.net.client.defaultReadTimeout=5000 "-Drb.pinnedMaven=%RB_CREATIVE_FFD_MAVEN%" -I "%RB_CREATIVE_PIN%" -I src/creativeTabsSmoke/client.init.gradle --project-cache-dir "%RB_CREATIVE_SCRATCH%\cache" "-PportWorkDir=%RB_CREATIVE_SCRATCH%\port" "-PcreativeTabsMode=%RB_CREATIVE_MODE%" runClient
exit /b %errorlevel%
"@
[IO.File]::WriteAllText((Join-Path $runRoot 'verify.cmd'), $command + "`r`n", [Text.Encoding]::ASCII)
$spec = @{
    cwd = $runRoot
    executable = Join-Path $env:WINDIR 'System32\cmd.exe'
    args = @('/d', '/c', 'verify.cmd')
    environment = @{
        JAVA_HOME = $jdk
        GRADLE_USER_HOME = $gradle
        GRADLE_OPTS = '-Xmx2G'
        RB_CREATIVE_REPO = $repo
        RB_CREATIVE_PIN = $pin
        RB_CREATIVE_FFD_MAVEN = $maven
        RB_CREATIVE_SCRATCH = $runRoot
        RB_CREATIVE_MODE = $Mode
        RB_CREATIVE_TABS_PRIVATE = '1'
    }
}
$specPath = Join-Path $runRoot 'client-spec.json'
[IO.File]::WriteAllText($specPath, ($spec | ConvertTo-Json -Depth 4), (New-Object System.Text.UTF8Encoding($false)))
$log = Join-Path $runRoot 'client.log'
Write-Host "FFD 1.7.1 (9983436) origin SHA-256: $sha"
& $Python $launcher $specPath $log | Tee-Object -FilePath (Join-Path $runRoot 'desktop.txt')
$code = $LASTEXITCODE
if ($code -ne 0) { throw "Forge client exited $code; see $log" }
Get-Content -LiteralPath (Join-Path $runRoot 'port\run\client\creative-tabs-result.txt')
