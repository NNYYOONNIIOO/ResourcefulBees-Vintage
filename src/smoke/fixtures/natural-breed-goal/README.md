# Forge release smoke: natural breeding goal

The archived runs loaded an SRG test-only mod with the actual release port and
unmodified FFD 9963505. For current inputs, see [Build and run](#build-and-run).
The stock Forge client starts a new local integrated world on a private Windows
desktop; nothing launches a dedicated server, reads/writes any EULA, or opens a
user save. This is not a dev `runClient` test.

| Case | Fixture | Required observation |
| --- | --- | --- |
| `nearer-incompatible-rb` | Registered adult Coal, Skeleton, and Wither from unmodified bundled definitions, fed through real player interaction. Coal + Skeleton is a Wither-producing pair; Coal + Wither is not. Initial squared distances: Wither 1, Skeleton 4. Only Skeleton/Wither's **breeding goal entries** are removed. | The strictly nearer in-love decoy and eligible farther mate stay in scope for all 72 actual Coal ticks. The still-installed Coal goal never starts, no Forge baby event occurs, and no XP/stat is awarded. The pre-fix release instead starts for Skeleton despite the still-nearer decoy and successfully breeds on its 60th active world tick. |
| `unmasked-open-pair` | Fresh Coal and Skeleton in open air, initially about five blocks apart, no task removed from either parent. | Trace active goals, look coordinates, a real navigator path and closing distance. Exactly one real `BabyEntitySpawnEvent` and a spawned persistent Wither juvenile. The port should breed on its 59th active world tick (first active tick +58, the 30th alternate-tick update), within strict distance <3. Check both configured cooldowns, love/feed resets, juvenile age, the feeding player's stat, and one 1–7 XP orb. Baseline expects the same control to succeed on its old 60-tick cadence. |

Ordinary floor, ceiling, and partitions bound the first fixture so wandering
cannot silently reverse the distance ordering. Coal and the decoy share one
chamber; Skeleton remains within birth distance across a partition. Fixed
26.3's non-combat candidate search ignores line of sight. The probe does not
stub navigators, call goal methods, rewrite candidates, or reposition bees
mid-trial. The separate open control exercises actual mutual flight. The trace
labels scheduler-active **world ticks** separately from the production goal's
internal work updates; only the former are observed in these two default cases.

## Build and run

### Current stock Forge candidate run

Use the `natural-breed-goal` row in the [stock Forge instructions](../FFD171_STOCK_CLIENT.md)
with official FFD **1.7.1 / 9983436**, the candidate release JAR and the SRG
sidecar. Use the default `--expect pass`. The visibility and courtship flags
below remain optional for this candidate run.

### Historical build and run (FFD 1.7.0; not current instructions)

From the independent checkout containing this probe, use Java 8, Forge
`14.23.5.2859`, and the already populated local cache. Both `$build` and the
new run `--scratch` must be outside the Git checkout. Use a different run
path every time.

```powershell
$work = 'D:\codex\2026-12-01\qi-wa\work'
$scratch = "$work\rb12-natural-breed-goal-build-20261205"
$build = "$scratch\baseline"
$mirror = "$work\rb12-breeder-zero-jei-20261205"
$harness = "$work\ffd17-beepedia-overview-forge-20261204"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$work\forge-gradle-home"
New-Item -ItemType Directory -Force -Path "$scratch\home","$scratch\tmp" | Out-Null
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Duser.home=$scratch\home -Djava.io.tmpdir=$scratch\tmp -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1"

.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 `
  '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  '-Dsun.net.client.defaultConnectTimeout=4000' '-Dsun.net.client.defaultReadTimeout=4000' `
  "-Drb.mirror=$mirror\maven-mirror" `
  -I "$mirror\verified-dependencies.init.gradle" -I src/smoke/fixtures/natural-breed-goal/run.init.gradle `
  --project-cache-dir "$build-cache" "-PportWorkDir=$build" verifyFfdMapping jar reobfJar naturalBreedGoalSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Forge release or probe build failed' }

python -B src/smoke/fixtures/natural-breed-goal/run-client-release.py `
  --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
  --installer "$work\forge-1.12.2-14.23.5.2859-installer.jar" `
  --port-jar "$build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --ffd-jar "$work\ffd-9963505-input\official-9963505.jar" `
  --probe-jar "$build\build\natural-breed-goal-probe\srg\rb-natural-breed-goal-probe.jar" `
  --private-launcher "$harness\private-desktop.py" --scratch "$scratch\baseline-run2" --expect baseline
```

Remove `--expect baseline` to test a repaired reobfuscated `--port-jar`. The
probe JAR is independent, so a release built elsewhere can be tested without
rebuilding it. `--expect baseline` only succeeds if the old failure is
positively reproduced **and** the separate control passes; its receipt still
has `passed: false`. The normal success gate checks both case results and the
expected 59-tick control cadence. The runner writes `verified-results.json`
with both traces, artifact hashes, and the paths to the raw client log and
private-desktop witness. A zero Java exit alone is not a pass.

### Optional independent visibility acquisition case

Append `--include-visibility` and use a fresh scratch directory. No birth is
expected in this case: both adults remain more than three and less than eight
blocks apart. Only Skeleton's breed task is masked. The same unarmored
in-love Skeleton in an opaque cell is observed for 72 real Coal ticks with
an active invisibility potion and for 12 ticks after removing it. The Coal
goal must stay idle during the first window and start during the second,
without any modifications to the existing goal or either bee's position.
Both windows verify their potion/flag state, ranges, and that direct line of
sight stays blocked; this distinguishes vanilla's visibility-scaled search
range from its separate policy of ignoring line of sight. With `--expect
baseline`, this case must instead demonstrate the old invalid invisible
acquisition alongside visible acquisition. No panic is inferred from damage.

### Optional courtship timing and panic cases

Append `--include-courtship` (it can be combined with `--include-visibility`).
The nine additional trials hold position and velocity at world tick start,
then let the registered goal and the real Forge selector run. Only Coal
can initiate. This isolates the inclusive 8-block search, the strict
3-block birth cutoff, birth at +58 and +118 elapsed world ticks from the
first active tick, and the +120 stop if the pair never gets close enough.
The two love-state trials clear love on an intervening tick: the initiator
may still breed, but loss of the partner stops at the next goal update.
The event is cancelled in the timing trials and both parents must cool
down with no child; the unmasked open-air control tests successful birth.

The two panic trials install a controlled `EntityAIPanic` only on the
partner. The same scheduler marks it as running, first before acquisition
and then while a pair is already active. This is not a reimplementation of
natural panic flight, and no ordinary RB bee gains a panic task. The
baseline option still requires the open-air control to succeed and must
reproduce the targeted timing, range, and panic mismatches.
