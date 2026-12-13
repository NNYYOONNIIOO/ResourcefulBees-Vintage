# Natural-offspring failure-particle RNG parity

The fixed 26.3 `BeeBreedGoal.spawnParticles()` takes three `ServerLevel.getRandom().nextGaussian()` values (× `0.02D`) before each call to `sendParticles`. `Entity.getRandomX(1.0D)`, `getRandomY()`, and `getRandomZ(1.0D)` each call `this.random.nextDouble()` and use the entity position and dimensions. This fixture checks that split in the 1.12.2 port without changing the hatch roll or particle geometry.

Pinned local references (paths relative to the enclosing `work` directory):

| Reference | SHA-256 |
| --- | --- |
| `agent-rb26-baseline/source/src/main/java/com/teamresourceful/resourcefulbees/common/entities/goals/BeeBreedGoal.java` | `dc6a33dd0ef9322134b345f738495cb26536e48fdef446560a65c7c73489c003` |
| `agent-rb26-baseline/source/build/libs/resourcefulbees-2.0.1-alpha.1.jar` | `c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7` |
| `agent-rb26-baseline/source/build/moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar` | `f54f851487025489c782acf64dacc36cfee5cc6b65276c1ba1e620ec50d5cd2c` |
| `rb26-natural-offspring-20261205/run-primary-fixed-01/bytecode/BeeBreedGoal.javap.txt` | `d884a126e52cba08da23ba40925c7c06c18949157aa1187894ccbdcd99af84e6` |
| `rb12-natural-offspring-main-20261205/reference/entity-position-rng.javap.txt` | `b6e2868459951673352bcdbc1d6c672175ac7151c6088bbc53db048e280ed3b9` |

Fresh disassembly of the two pinned JARs confirmed the goal's five-iteration loop and the three entity `nextDouble` calls. The no-argument Y accessor uses `[0, height)`; X and Z use `[-width, width)`. The reobfuscated 1.12.2 goal retains the existing `World.rand` hatch check and three `WorldServer.rand.nextGaussian` calls; only the coordinate RNG is loaded via the initiating bee's SRG `func_70681_au` (`getRNG`).

## Live Forge A/B

This is an opt-in companion JAR for the [natural-offspring fixture](../natural-offspring/README.md). The unchanged shared fixture feeds the stock Wither and Ender parents in a real private integrated world, runs their actual AIs, and forces only the world hatch float at the Forge baby event:

- `0.25F` (equality): one hatch roll, a real Dragon birth with XP, and no angry-particle packets or particle RNG calls.
- `0.25F + 2^-24` (next possible `Random.nextFloat` value): one credited attempt, both parents reset into cooldown, no child or XP, and five `VILLAGER_ANGRY` packets of 50 particles each. The observer delegates world and both parents' RNGs, counts only the direct particle calls from `BeeBreedGoal.breed`, and restores both parents' original RNG objects by the end of the tick. `nextGaussian` implementation internals are not counted as separate coordinate draws.

The recipient is the actual local player's connection. A Netty event-loop fence drains the packets. In both modes the verifier checks `Gaussian × 3 → double × 3` five times after the hatch float, then matches every group's packet position and velocity, in order, to its six observed draws using the exact 1.12.2 packet float conversion. This checks emitted packets, not the number of particles rendered by the client.

| Port tested on Java 8u202 / Forge 2859 / FFD 9963505 | World Gaussian | World double | Initiator double | Partner double | Packet groups matched |
| --- | ---: | ---: | ---: | ---: | ---: |
| Packaged `1f7a6b0` ([receipt](evidence/packaged-before-1f7a6b0.json)) | 15 | 15 | 0 | 0 | 5 |
| Clean `04bf9af` rebuild ([receipt](evidence/clean-main-before-04bf9af.json)) | 15 | 15 | 0 | 0 | 5 |
| Patched port ([receipt](evidence/candidate-after.json)) | 15 | 0 | 15 | 0 | 5 |

All three runs used the same reobfuscated probe bytes. The existing natural Wither birth, cancel, null-child, replacement, and rejected-child-join heart/XP controls also passed. The clean `04bf9af` and patched JARs have identical file payloads except for `BeeBreedGoal.class`; the prior `1f7a6b0` package has the same baseline class and only ten line-ending differences from the clean rebuild. `build verifyFfdMapping reobfJar` passed with 467 JUnit tests. Each committed receipt records the exact hashes and absolute paths of the retained raw draw/packet trace, shared outcomes, client log, and private-desktop witness in `work/rb12-natural-offspring-particles-20261205-run`.

The clean mainline `206eb8e` package was also tested with a single freshly
built probe on both that candidate and the prior packaged `1f7a6b0`, with the
same split and all five packet groups matching. See the
[mainline release receipt](../natural-offspring/evidence/release-206eb8e.json).
The packaged JAR comparison now differs only in `BeeBreedGoal.class`.

## Reproduce

### Current stock Forge candidate run

Use the `natural-offspring-particles` row in the [stock Forge instructions](../FFD171_STOCK_CLIENT.md)
with official FFD **1.7.1 / 9983436**. The candidate uses the default
`--expect-position-rng initiator` and requires `verified-particles.json`.
The earlier `world` control below is not a candidate pass.

### Historical A/B commands (FFD 1.7.0; not current instructions)

From the checkout containing this fixture, use a new external run root and the existing offline dependency inputs. The combined probe is built separately from the production JAR and can be used unchanged with both port JARs.

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$work = "$root\work"
$run = "$work\rb12-particle-repro" # new directory
if (Test-Path -LiteralPath $run) { throw 'Use a fresh run root' }
New-Item -ItemType Directory -Path "$run\home","$run\tmp" -Force | Out-Null
foreach ($part in 'caches','wrapper') {
    robocopy "$work\forge-gradle-home\$part" "$run\gradle-home\$part" /E /XJ /XF *.lock /R:1 /W:1
    if ($LASTEXITCODE -ge 8) { throw 'Could not seed the offline Gradle cache' }
}
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$run\gradle-home"
$env:TMP = $env:TEMP = "$run\tmp"
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Duser.home=$run\home -Djava.io.tmpdir=$run\tmp -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dsun.net.client.defaultConnectTimeout=4000 -Dsun.net.client.defaultReadTimeout=4000"
$fixture = 'src/smoke/fixtures/natural-offspring-particles'
$mirror = "$work\rb12-breeder-zero-jei-20261205"
$prev = "$work\rb12-natural-offspring-final-20261205"
$build = "$run\build-work"

.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 `
    '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' "-Drb.mirror=$mirror\maven-mirror" `
    -I "$prev\forge-local-maven.init.gradle" -I "$mirror\verified-dependencies.init.gradle" `
    -I "$fixture/run.init.gradle" --project-cache-dir "$run\project-cache" "-PportWorkDir=$build" `
    build verifyFfdMapping reobfJar naturalOffspringParticlesSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Forge build failed' }

$probe = "$build\build\natural-offspring-particles-probe\srg\rb-natural-offspring-particles-probe.jar"
$before = "$root\outputs\ResourcefulBees-Vintage-Forge-1.12.2-1f7a6b0\resourcefulbees-vintage-1.12.2-0.1.0-dev.jar"
$after = "$build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar"
$common = @('--java', "$env:JAVA_HOME\bin\java.exe", '--gradle-home', $env:GRADLE_USER_HOME,
    '--installer', "$work\forge-1.12.2-14.23.5.2859-installer.jar",
    '--ffd-jar', "$work\ffd-9963505-input\official-9963505.jar", '--probe-jar', $probe,
    '--private-launcher', "$work\ffd17-beepedia-overview-forge-20261204\private-desktop.py")
python -B "$fixture/run-client-release.py" @common --port-jar $before --scratch "$run\before" --expect-position-rng world
if ($LASTEXITCODE -ne 0) { throw 'Baseline did not reproduce the defect' }
python -B "$fixture/run-client-release.py" @common --port-jar $after --scratch "$run\after" --expect-position-rng initiator
if ($LASTEXITCODE -ne 0) { throw 'Particle parity did not pass' }
```

Use a separate, unused `--scratch` directory for each launch. The baseline receives a zero driver exit only for the measured old behavior; its `verified-particles.json` has `passed: false` and `baseline_defect_reproduced: true`. The private launcher starts a new client home and world for each launch. It does not consult the user's launcher directory or accept an EULA.
