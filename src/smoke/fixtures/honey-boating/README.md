# Honey boating release acceptance

This fixture uses the port's normal boat behavior. It does not patch the
production classes. Use Java 8u202, Forge `14.23.5.2859` and official FFD
**1.7.1 / 9983436**. First run the [read-only FFD preflight](../../../../docs/R83_FFD171_OPERATOR_PINS.md).
Use the coordinated build or, once it is idle, build with an approved external
`portWorkDir` and the populated cache:

```powershell
$build = 'D:\path\to\approved-external-build'
$env:GRADLE_USER_HOME = $gradleHome
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$v\tmp -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"
.\gradlew.bat --offline --no-daemon '-Dnet.minecraftforge.gradle.test_certs=false' `
    @ffdGradleArgs -I src/smoke/fixtures/honey-boating/run.init.gradle `
    --project-cache-dir "$build\cache" "-PportWorkDir=$build" -PhoneyBoatSmoke=write `
    check jar honeyBoatSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Honey boating build failed' }
```

After obtaining the one validation slot, stage the reobfuscated port and probe
from the same build. The script only stages and writes `write-spec.json` /
`read-spec.json`; it rejects anything but the original FFD JAR:

```powershell
if (Test-Path -LiteralPath $slot) { throw "Release validation slot is not empty: $slot" }
python -B src/smoke/fixtures/honey-boating/stage-release.py `
    --java "$env:JAVA_HOME\bin\java.exe" --gradle-home $gradleHome --installer $forgeInstaller `
    --resourceful-jar "$build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" --ffd-jar $ffdJar `
    --probe-jar "$build\build\honey-boating-probe\srg\rb-honey-boating-probe.jar" --scratch $slot
if ($LASTEXITCODE -ne 0) { throw 'Honey boating staging failed' }
```

On the Win32 private desktop launcher, run `write` and then `read` against the
same staged profile. Do not use `runClient` for release coverage.
Check `client/honey-boating-write-result.txt` and `client/honey-boating-read-result.txt`
for `PASS`; a zero launcher exit alone is not sufficient. The read phase also
checks both rendered Beepedia rows (`Supports Boats = Yes` / `No`) and saves
one PNG per variant under `client`. No EULA is needed for the integrated world.

The book helper keeps Minecraft member references on `GuiScreen` even though
the actual instance is `GuiBeepedia`. An independent reobfuscation must map the
owner and names of `updateScreen`, `drawScreen`, and `height`; otherwise the
release read cannot reach the framebuffer assertion. Use `javap -p -c` on the
SRG probe's `HoneyBookFlagProbe` to check `GuiScreen.func_73876_c`,
`GuiScreen.func_73863_a`, and `GuiScreen.field_146295_m`. The virtual calls still
dispatch to the real book. The private book layout members and the dual-name
Forge reflection lookups are unchanged.
