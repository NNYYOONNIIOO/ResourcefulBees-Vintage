# Stock Forge client smoke: FFD 1.7.1 candidate inputs

Use this for a **current candidate**, not to rerun or relabel the archived A/B
results. From the repository root, follow the [FFD input preflight](../../../docs/R83_FFD171_OPERATOR_PINS.md).
Use Python 3.11+, Java 8u202, stock Forge `14.23.5.2859` and the **original official FFD
[1.7.1 / CurseForge file 9983436](https://www.curseforge.com/minecraft/mc-mods/farmers-future-delight/files/9983436)**
(`$ffdJar`). Do not pass a ForgeGradle `-dev.jar` to these launchers.

For the separate SRG probe JAR, add the chosen row's init, property (if any)
and task to the coordinated offline build with `@ffdGradleArgs`,
`verifyFfdMapping` and an external `-PportWorkDir`. The probe path is relative
to that build's `<portWorkDir>/build/`. Use a reobfuscated candidate release
JAR and a matching probe; neither path points to an older A/B artifact.

| `$fixture` | Gradle init (`-I`, from repo root) and property | Task | SRG probe under `build/` |
| --- | --- | --- | --- |
| `bee-feed-world-tags` | `src/smoke/fixtures/beepedia-zh-cn/release.init.gradle`, `-PbeepediaSmoke` | `beepediaLocalSrgProbeJar` | `beepedia-smoke-probe/srg/beepedia-smoke.jar` |
| `natural-breed-goal` | `src/smoke/fixtures/natural-breed-goal/run.init.gradle` | `naturalBreedGoalSrgProbeJar` | `natural-breed-goal-probe/srg/rb-natural-breed-goal-probe.jar` |
| `natural-offspring` | `src/smoke/fixtures/natural-offspring/run.init.gradle` | `naturalOffspringSrgProbeJar` | `natural-offspring-probe/srg/rb-natural-offspring-probe.jar` |
| `natural-offspring-particles` | `src/smoke/fixtures/natural-offspring-particles/run.init.gradle` | `naturalOffspringParticlesSrgProbeJar` | `natural-offspring-particles-probe/srg/rb-natural-offspring-particles-probe.jar` |

Set `$fixture` to the first column and set `$portJar` and `$probeJar` to the
absolute paths of those two JARs. The other variables come from the preflight.
`--gradle-home` locates the populated Forge and asset cache; the launcher does
not run Gradle. Only the operator may start a private desktop run, after
confirming the single slot is free. The runner creates the slot; archive the
receipt and confirm the JVM has exited before the operator reclaims it.

```powershell
if (Test-Path -LiteralPath $slot) { throw "Validation slot is not empty: $slot" }
python -B "src/smoke/fixtures/$fixture/run-client-release.py" `
    --java "$env:JAVA_HOME/bin/java.exe" --gradle-home $gradleHome `
    --installer $forgeInstaller --ffd-jar $ffdJar --port-jar $portJar `
    --probe-jar $probeJar --private-launcher $privateLauncher --scratch $slot
if ($LASTEXITCODE -ne 0) { throw "Stock Forge probe failed: $fixture" }
```
