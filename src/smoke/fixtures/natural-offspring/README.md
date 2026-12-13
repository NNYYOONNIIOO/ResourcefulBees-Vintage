# Forge release smoke: generic and natural offspring

This opt-in SRG mod runs against the reobfuscated port on the stock Forge
`14.23.5.2859` client. The archived A/B used the original Farmers Future Delight
file `9963505` (self-reported 1.7.0); for current inputs, see [Reproduce](#reproduce).
The fixture uses a new integrated flat world on a **private Windows
desktop**, separate game directory, Java home, and temp directory. The test does
not use a user launcher, user saves, or a dedicated server/EULA. No probe code
is added to the production JAR or to any existing smoke suite.

## Initial gate

| Path | Calls or interactions | Fixed behavior | Verified e5a760b baseline signature required by runner |
| --- | --- | --- | --- |
| Public `EntityAgeable.createChild` | Coal + Skeleton; Skeleton + Coal; Coal + unrelated Wither, loved-state-independent vanilla Chicken, and `null` | Fresh, registered, not-yet-spawned child of the initiating parent's own species on every call | First two calls return Wither; last three return `null` |
| Public `EntityAnimal.canMateWith` | Loved Coal against loved Skeleton, loved Wither, itself, loved vanilla Chicken, and a non-loved Skeleton on cooldown | `true, true, false, false, false` | `true, false, false, false, false` |
| Natural AI | Real adults from stock entity registries, both AIs enabled, five blocks apart; a real player feeds each with the stock poppy interaction | Actual non-cancelled Forge baby callback proposing Wither; a live persistent Wither juvenile appears, both cooldowns start and love/feed counts clear; exactly one breeding stat and one 1–7 XP orb | Same positive control required |

The two generic calls use the vanilla base types, not port internals. The fixture
checks that the real bundled natural family table still allows Coal/Skeleton
and does not allow Coal/Wither. It observes the natural callback without invoking
any goal or manually spawning a child. The direct API cases use unspawned
vanilla and mod entities; they cannot affect the separate natural AI trial.

## Optional outcome suite

Append `--include-outcomes` to either mode. The default above remains the
small direct-API regression, with the original stock-pair positive control.
The extended suite adds five real natural AI trials without data overrides:

| Case | At the Forge callback | Expected result |
| --- | --- | --- |
| `dragon_equal` | Stock Wither + Ender proposes Dragon; actual breed-path World RNG float is `0.25`, equal to the bundled chance | Dragon juvenile, persistence, cooldowns/love/feed reset, stat and XP |
| `dragon_above` | Same pair and event, float is `0.25 + 2^-24` (first possible `Random.nextFloat` draw above the threshold) | No child or XP but parents enter cooldown, clear love/feed counts, and player earns the stat |
| `cancel` | Cancel the real stock Wither proposal | Both parents enter cooldown and clear love/feed, no chance draw, child, stat or XP |
| `null_child` | Set the callback's child to `null`, without canceling | Both remain in love, with food progress and no cooldown; natural AI retries on another world tick, without chance draw, child, stat or XP |
| `replace_child` | Substitute an unspawned vanilla Chicken for the real Wither proposal | Only that Chicken enters the world as a persistent juvenile with the selected family's age; stat, XP and both cooldowns still apply |

The extended probe temporarily wraps the actual `World.rand` after a real
matching baby callback, on the server thread. It substitutes only a breed
call-stack `nextFloat`, records all such draws, delegates other calls to the
original random, and restores the field at world-tick end. It never changes
entity RNG, family data, navigation, or either parent's AI. The unmodified
natural Wither control runs before any temporary RNG hook. The outcome suite
does not claim to test weighted multi-child selection.

## Separate child join-rejection trial

Append `--include-join-rejection` to either command (with or without
`--include-outcomes`). A normal Coal/Skeleton AI callback proposes a Wither.
The baby event is not modified or canceled; the normal chance roll succeeds.
At `EntityJoinWorldEvent`, the probe cancels **only the exact selected child
object**, not either parent, any XP, or any other entity. It checks one attempted
join, that no child entered the world, breeding credit, and both cooldowns and
love/feed resets. It measures the XP orb and the actual outgoing entity-status
packet with opcode 18 (birth hearts), for the initiating and target parents.
The two parents must both be tracked by the actual local player. An event-loop
fence excludes the earlier feeding-heart packets and a second bounded fence
drains the birth window. The ordinary unblocked birth is the positive control
for the same packet observer.

The fixed source attempts the add and then emits hearts/XP (with mob drops on),
so candidate mode requires `preserved`: no child but one initiator heart packet
and one 1–7 XP orb. The pinned `--expect baseline` defaults to `early-return`:
no child, XP or birth heart packet, despite breeding credit and parent cooldowns.
To diagnose another known affected JAR, specify `--expect-join early-return`;
that can match the observed defect but cannot set `passed: true`.

Same-probe Forge results (`--include-outcomes --include-join-rejection`):

| Port JAR | Receipt | Rejected child | Credit / both cooldowns | XP / initiator hearts |
| --- | --- | --- | --- | --- |
| `e5a760b` original baseline | [JSON](evidence/baseline-join-e5a760b.json) | Not spawned | Yes | 0 / 0 |
| `4d5aed0` codec-only build | [JSON](evidence/prefix-join-4d5aed0.json) | Not spawned | Yes | 0 / 0 |
| `1f7a6b0` join-effect fix | [JSON](evidence/candidate-join-1f7a6b0.json) | Not spawned | Yes | 1 / 1 |

## Optional real-world 1:3 family

`--include-weighted` stages the exact six JSON definitions from the pinned
26.3 [GameTest](D:/codex/2026-12-01/qi-wa/work/rb26-natural-offspring-20261205/RESULTS.md)
fixture at `a677908`, in the fresh client's `config/resourcefulbees/bees` before
Forge registers anything. No production asset or data is replaced. The probe
requires the live A/B pair's cumulative keys to be 1.0 (Light) and 4.0 (Heavy),
observes separate RNG instances for its A/A and B/B control pairs, and checks
that Other/Other is registered with no weighted entries. It does not schedule
the empty pair. The same probe recognizes the older actual list implementation
and empty-pair omission only in the pinned `e5a760b` negative control.

The test scripts just the actual `BeeFamilies.choose` call's `nextDouble()`;
it wraps the one real pair RNG for all four scheduled cases and observes the
initiator RNG separately, without modifying entries or calling the goal by
hand. The scoped World's `nextFloat()` is set only after the real baby event.
Each trial keeps the two player-fed parents 2.5 blocks apart at tick start and
masks only the target's breeding task so that A (then B) is the initiator.
The initial ordinary Coal/Skeleton control remains unmasked and exercises
real flight. Direct custom A/B `createChild` calls must return the fresh
initiating species and use neither weighted donor; the old control instead
uses the initiator RNG to return Heavy in both directions.

| Natural goal | Weighted `double` | World chance roll | Required result |
| --- | --- | --- | --- |
| A → B | immediately below 0.25 | 0.25f | Persistent Light juvenile, age −1234, one XP orb |
| A → B | exactly 0.25 | 0.5f | Persistent Heavy juvenile, age −2345, one XP orb |
| B → A | immediately above 0.25 | 0.25f | Persistent Heavy juvenile, age −2345, one XP orb |
| B → A | exactly 0.25 | next float above 0.5f | Heavy proposed, no spawned child or XP |

Each baby callback must occur 58 world ticks after the first active goal
update and after exactly one weighted draw. Both parents enter their own
cooldowns (A=1301, B=1709), their feed/love state clears, and the player gets
one breeding stat including in the failed hatch. On the old JAR, scripting
the initiator's RNG also exercises the weighted boundary, but it gives a
**different RNG donor**, not a separate pair stream. On the fixed JAR all
four draws—including when B initiates—come from the same wrapped pair RNG.
A positive weighted test does not exercise save/restart, arbitrary spawn
positions, or dedicated server behavior.

[Same-probe A/B receipt](evidence/weighted-live-comparison.json) exercises all
four cases plus the original default, outcome, and join gates. Reproduce it by
adding `--include-weighted --include-outcomes --include-join-rejection` to both
runs below; use `e5a760b` (with `--expect baseline`) and `1f7a6b0` as the inputs.
The runner hashes all six staged definitions and rejects the baseline unless
both its old generic results and its exact old RNG-donor behavior reappear.

## Birth placement suite

Add `--include-placement` to the SRG client runner. The five native-goal cases
compare open original, open replacement, wide wall at X=7, single corner at
(1, 8, 1), and an original child whose parent is obstructed at (8, 8, 9). The
pair and obstacle coordinates come from the pinned 26.3 GameTest. The pair is
held at (8.5, 8, 9.5) and (6, 8, 9.5) without invoking its breed goal; only the
mate's breeding task is removed. Replacement uses the registered Wither bee,
starts at (1, 0, 0), and arrives with legacy body yaw/pitch 37/-19. Obstacles
are added inside the baby callback, not during goal acquisition. The forge flat
constructor origin is cleared to match the modern fixture's open shaft.

The observer captures the actual event child, the selected entity at its
Forge join hook, and its first real living update before travel. The isolated
stock FFD bee control traverses the same corner outside breeding; it must
retain normal 1.12.2 X-first sorting even when Resourceful Bees use 26.3 corner
sweeps during normal flight. The birth path must use one Forge
collision sweep and keep the oriented juvenile box and collision flags at join.
A regression check with `--include-placement --expect-placement absolute`
requires the exact `206eb8e` release hash and the five observations of old
absolute positioning (no sweep, zero rotation). It exits successfully only
for that known defect, with `passed: false` in the separate receipt.

## Reproduce

### Current stock Forge candidate run

Select `natural-offspring` in the [stock Forge instructions](../FFD171_STOCK_CLIENT.md)
and use official FFD **1.7.1 / 9983436** with the candidate release and separate
SRG probe. The default `--expect pass` runs the initial gate; the suite flags
above select additional cases. `--expect baseline` below describes the archived A/B.

### Historical A/B commands (FFD 1.7.0; not current instructions)

Run from the independent checkout containing this fixture with Java 8, Python
3.11+, and the already populated local Forge cache. The runtime only reads the
pinned dependency/asset inputs; the probe build, project cache, private desktop,
and world are separate. Use a **new** `--scratch` directory for every run.

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$work = "$root\work"
$scratch = "$work\rb12-natural-offspring-run-20261205"
$build = "$scratch\build-verify"
$mirror = "$work\rb12-breeder-zero-jei-20261205"
$harness = "$work\ffd17-beepedia-overview-forge-20261204"
$fixture = 'src/smoke/fixtures/natural-offspring'
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$work\forge-gradle-home"
New-Item -ItemType Directory -Force -Path "$scratch\home","$scratch\tmp" | Out-Null
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Duser.home=$scratch\home -Djava.io.tmpdir=$scratch\tmp -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1"

.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 `
  '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  '-Dsun.net.client.defaultConnectTimeout=4000' '-Dsun.net.client.defaultReadTimeout=4000' `
  "-Drb.mirror=$mirror\maven-mirror" `
  -I "$mirror\verified-dependencies.init.gradle" -I "$fixture/run.init.gradle" `
  --project-cache-dir "$build-cache" "-PportWorkDir=$build" verifyFfdMapping naturalOffspringSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Forge probe build failed' }

$port = "$root\outputs\ResourcefulBees-Vintage-Forge-1.12.2-e5a760b\resourcefulbees-vintage-1.12.2-0.1.0-dev.jar"
$probe = "$build\build\natural-offspring-probe\srg\rb-natural-offspring-probe.jar"
python -B "$fixture/run-client-release.py" `
  --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
  --installer "$work\forge-1.12.2-14.23.5.2859-installer.jar" `
  --port-jar $port --ffd-jar "$work\ffd-9963505-input\official-9963505.jar" --probe-jar $probe `
  --private-launcher "$harness\private-desktop.py" --scratch "$scratch\baseline-repro" --expect baseline
```

For candidate regression, keep the exact same `$probe`, point `--port-jar` to
its separate reobfuscated release, use a new `--scratch`, and leave off
`--expect baseline`. A zero exit in baseline mode requires the pinned old JAR,
the specific observable API mismatches, and the independent real birth control;
its `verified-results.json` has `baseline_defect_reproduced: true` and
`passed: false`. Candidate mode requires all fixed outputs. The receipt records
artifact SHA-256s, raw observations, the client log, and private desktop witness.
The initial two A/B receipts in `evidence` used the initial probe (no optional
outcomes); the extended and separate join-rejection receipts identify their own
same-probe SHA-256.
