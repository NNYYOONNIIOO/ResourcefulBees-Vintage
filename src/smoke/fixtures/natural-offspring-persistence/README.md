# Forge save/restart acceptance: natural Wither offspring

This fixture was used with SRG releases `1f7a6b0` and `206eb8e` on stock Minecraft
1.12.2 / Forge **14.23.5.2859**, with original Farmer's Future Delight CurseForge
file **9963505** and Java **8u202**. The only extra mod is the separately
remapped test probe. Both phases run as ordinary integrated servers in separate
Forge client JVMs on private Windows desktops; they never open to LAN or start
an external server. Each run uses one fresh private profile inside a reusable
scratch directory and never reuses a prior world. It does not use a real
Minecraft profile, save, EULA, or server properties.

## Acceptance

| Phase | Required observations |
| --- | --- |
| **Write** | Spawn only the registered adult Coal and Skeleton on an open platform, initially ~5 blocks apart. Feed them stock poppies through the real local `EntityPlayerMP.interactOn` (creative); observe each configured feed step, love, and player attribution. Both unmodified AIs run. Within 126 actual overworld ticks, require one uncancelled `BabyEntitySpawnEvent` from those exact parents and the host, within distance <3, and the exact proposed registered Wither object alive in the world. Check all three UUIDs/species, the configured parent cooldowns and juvenile age (with up to one tick of age change on the birth tick), each parent's unchanged persistence flag, and the child's naturally assigned persistence. All three must have zero active love and feed count after birth. Vanilla retains an inactive `LoveCause` UUID on the two parents; the child must not have one. |
| **Save and stop** | Observe another **24** loaded world ticks after the birth sample, with exactly 24 ticks on each bee. On the server thread save the host and overworld chunks, witness the Forge `WorldEvent.Save`, and flush chunk I/O. Disconnect through vanilla, wait for the integrated server to stop normally, and require JVM exit 0 and `level.dat` plus populated `.mca` files. Hash the save after shutdown and again immediately before starting the verifier. |
| **Reopen** | Before Minecraft opens the same save directory, read `level.dat` and the overworld chunk records read-only. Require one record per brood species, exact UUIDs and state, and bee-containing chunks whose `LastUpdate` agrees with the saved world time. The final shutdown save may advance **0–40** world ticks beyond the explicit save; require the exact corresponding age change, not byte-for-byte equality to the earlier live ages. Open using vanilla load mode (`WorldSettings == null`). Require the three deserialized `EntityJoinWorldEvent` samples before any entity tick to match the final disk records exactly. Then check each live UUID and state at the first loaded observation and after **32** additional actual world/entity ticks. The first live age is computed from Anvil age plus/minus that bee's actual runtime ticks since deserialization. The verifier never creates, feeds, imports, or repositions bees, and must see no new birth. |

There are no manual child spawns, AI/age edits, family overrides, or world/family
RNG substitutions. The two parents use the existing natural control's platform
and entity RNG seeds. The only handoff outside the world is a JSON assertion
manifest; it supplies expectations, never entities or gameplay state. The
read-only Anvil witness uses the stock 1.12 zlib chunk layout, bounded to 32
regions / 2,048 chunks. The normal verifier shutdown may save its accrued ticks
back into the private world; the hashes in the receipt describe the world
**before** that process. A fresh profile/world is required for another run.

This checks one stock Coal/Skeleton → Wither hatch across one orderly local
restart. It does **not** test survival item consumption, a client interaction packet,
full maturation/cooldown expiry, weighted families, failure particles,
dedicated-server behavior, or crash recovery. With `--controls`, two additional
real-player-fed adults also test nonzero feed and love in live snapshots, Anvil,
before their first reloaded tick, and through startup plus 32 more entity ticks.
The client must observe the feed counts via ordinary entity tracking in both JVMs.
With `--despawn`, the writer checks the distance, inactivity, RNG and persistence
boundaries on registered specimens in the same server, then observes a distant
wild Coal disappear on a real entity tick. These are not extra saved brood
members. With `--hurt`, the writer feeds registered specimens using the real
host interaction and calls the real damage path, checking which hits reset
the counters and which should be rejected. These short-lived specimens are
not added to the world. With `--age`, the writer checks one real maturation
and cooldown tick plus survival-mode growth feeding. `--growth-particles`
observes the server connection's actual happy-villager packets over two
windows, including a second feed during a burst and a zero-delta feed just
before natural maturity. `--age-lock` checks real survival interactions with
FFD age-lock state and Golden Dandelions, then observes natural ticks and
reverses the lock on a Coal and a stock FFD bee. The flags are independent and
can be combined; the optional witnesses are not part of the saved brood.
`--storage-clocks` compares age-locked, freely aging and courting bees when
released from a nest, apiary, flow hive, bee box and jar, including a pair of
native FFD jar controls and a native FFD bee in a tiered nest, for 18 releases.
The observations are made at each live spawn, before an entity tick can mask a
clock error. Only in this private profile, natural nest generation is off so
background bees won't enter the isolated brood; fixture nest placement,
occupancy and release still use their normal code.

`--courier-clock` saves one real, player-fed `courier_bee` in a closed colony
controller. The reopener reads the tile's `Couriers → Occupants` records directly
from Anvil before starting the world, checks that the bee was not also a world
entity, then opens the exit at occupation tick 148. The bee must still be
inside at 149 and join once at 150 with `InLove=450` (started at 600), the same
UUID, player attribution, feed count and age lock, before its first entity
update. It watches the real released bee for eight more world ticks. These
checks do not create or import an occupant during reopen.

`--lifecycle` continues the same normally born and reloaded brood in the second
process. It watches every remaining stock server, world, and living entity
tick until both parents finish the configured 6,000-tick cooldown and the
Wither child finishes the configured 24,000-tick natural growth. It closes a
flight room around the loaded bees without moving them, replacing them,
turning off AI, or setting their ages. The private server's *wall-clock pacing*
is accelerated in its existing run loop; these are full simulation ticks, not
a claim that 20 minutes of real time elapsed or a performance measurement.
The client must see the same tracked child at both juvenile and adult sizes.

## Build and run

Run from the single working checkout with JDK 8, Python 3.11+ and a populated
ForgeGradle cache. Keep the build, project cache, run profiles and temp directory
under the workspace's `work/forge-validation`. Prepare `inputs/forge-installer.jar`
(the stock Forge 14.23.5.2859 installer); point `$ffd` at the untouched release
JAR where it already exists (e.g. the verified offline Maven mirror below).
There is no need to keep a second FFD copy under `inputs`. In offline builds Gradle must already be able to
resolve the same FFD coordinate; a verified local Maven mirror can be supplied
via an init script without changing the shipped dependency. The Gradle command
below assumes the cache is populated for that coordinate; omit `--offline` if
resolving it online. Run validation attempts sequentially, reuse one `--scratch`
directory, and choose a new receipt filename for each attempt. Results default
to the sibling `receipts` directory; `--receipt-dir` can choose another sibling
but cannot put results inside `--scratch`. Forge and the 26.3 flight references
use the same `rb-active-instance` child. They refuse to
start if the slot or a legacy per-run instance is still present. The launcher
starts with a fresh profile, shares its save only between the writer and reopener, then
removes the runtime (JAR copies, save, logs, natives and temp files) once the
receipt is written and the launched JVMs have exited. Failures retain bounded
log tails in the receipt; a runtime with an unconfirmed JVM exit is left in
place. Use `--keep-scratch` only when you need the full private runtime for
debugging; confirm it has stopped before clearing the retained slot. Paths
inside a discarded slot in a receipt are historical, not live paths.

```powershell
$work = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$fixture = 'src/smoke/fixtures/natural-offspring-persistence'
$port = "$work/port-build"
$ffd = "$work/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE/.gradle"
$env:TEMP = $env:TMP = $env:TMPDIR = "$work/tmp"
New-Item -ItemType Directory -Force -Path $env:TEMP | Out-Null
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Djava.io.tmpdir=$env:TEMP"

.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 `
    '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
    -I "$work/use-verified-ffd.init.gradle" "-Drb.pinnedMaven=$work/inputs/maven" `
    -I "$fixture/run.init.gradle" --project-cache-dir "$work/project-cache" `
    "-PportWorkDir=$port" verifyFfdMapping build naturalOffspringPersistenceSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Forge build failed' }

$jar = "$port/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar"
$commit = (git rev-parse HEAD).Trim()
$sha = (Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash.ToLowerInvariant()
python -B "$fixture/run-client-release.py" `
    --java "$env:JAVA_HOME/bin/java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
    --installer "$work/inputs/forge-installer.jar" --port-jar "$jar" `
    --ffd-jar "$ffd" `
    --probe-jar "$port/build/natural-offspring-persistence-probe/srg/rb-natural-offspring-persistence-probe.jar" `
    --port-commit $commit --port-sha256 $sha --controls `
    --scratch "$work/run" --receipt-dir "$work/receipts" --receipt feed-controls.json
if ($LASTEXITCODE -ne 0) { throw 'Forge save/restart acceptance failed' }
```

Current captures run only with the unmodified FFD 1.7.1 file `9983436`;
Gradle resolves the same input before mapping. The runner checks SHA-256, JAR
metadata, and the FFD version loaded by both JVMs. Historical receipts are
not rewritten. Pass `--port-commit` (full Git SHA) and `--port-sha256` (its
reobfuscated JAR hash) for the release being validated. The runner
also verifies the production JAR is SRG and does not embed this probe. The
fixture clears just the constructor-origin shaft of the private flat world so
it tests an unobstructed nursery like the modern placement fixture, rather
than legacy terrain that clips a birth near the origin and outside the
player's ticking area. This does not change the normal save/load assertions.

A successful exit requires **both** phases. The JSON receipt (default filename
`verified-results.json`) records the
staged JAR hashes, input hashes, separate PIDs/desktops and exit codes, world
file fingerprints, hashes/paths of each phase's log and receipt, and the full
observed tick and state snapshots. A nonzero exit or missing/failed phase
receipt cannot count as a pass. Normally only the aggregate JSON remains in
the specified receipt directory. The client probe has a 180-second wall-clock
guard once initialized;
the private launcher bounds each JVM even if Forge stalls before initialization.

## Recorded validation

[Two complete `1f7a6b0` runs](evidence/release-1f7a6b0.json) passed on December 5,
2026 using the same SRG probe but fresh worlds. They each observed a real birth
59 world ticks after feeding, then the same three UUIDs in final Anvil NBT, at
pre-tick rejoin, and through 32 loaded ticks in the second process. Both phases
in both runs exited 0. Full receipts and logs are in `acceptance-live-02` and
`acceptance-live-03` under the scratch root above.

The same reobfuscated probe passed both phases on the exact mainline
`206eb8e` artifact. [Release receipt](../natural-offspring/evidence/release-206eb8e.json)
links the retained phase data. The final shutdown save held age 5970 for both
parents and −23970 for the child, unchanged at pre-tick deserialization. After
23 startup ticks and 32 further observed ticks they were 5915 and −23915.
This is a Forge save/restart result, not a cross-version save conversion test.

[Release `486a4f4` with nonzero controls](evidence/release-486a4f4.json) passed
both phases. Partial Coal held `FeedCount=3`, `InLove=0`. Adult Wither held
`FeedCount=12` and the real player's love attribution. Its love fell from 600
at feeding to 584 at the explicit save, 580 at final shutdown and pre-tick
rejoin, 559 after 21 actual startup ticks, and 527 after another 32. The client
received feed counts 3 and 12 before shutdown in each process.

[Same-probe despawn A/B](evidence/despawn-comparison-efa0d4a.json): `486a4f4`
kept a wild Coal alive just beyond the hard limit; `efa0d4a` passed 15 boundary
and protection cases and naturally removed a different wild Coal on its first
entity tick. Its FFD native control did not despawn. With both flags the same
candidate also completed the natural birth, saved and reopened the brood, and
observed both nonzero feed counts over normal client tracking.

[Damage A/B](evidence/damage-comparison-fe7078e.json): `efa0d4a` lost health
without clearing a partial feed count. `fe7078e` cleared it on resolved hits
(including full absorption) and retained exact love/feed state on rejected
or canceled hits. The same candidate passed all three optional checks plus
the ordinary birth and two-JVM save/restart sequence.

[Maturation A/B](evidence/maturation-comparison-b4eda9c.json) adds `--age`.
In the old JAR the one-tick-old juvenile expanded but stayed at fractional
coordinates. The fix snaps its feet to the containing block when maturing;
an adult at the end of its cooldown does not snap. A survival player also
feeds a juvenile Diamond two lava buckets, observes one bucket return each,
and verifies the rounded growth and the next real entity tick. All four
options and the two separate JVMs passed on `b4eda9c`; this is a boundary
check, not a full 6,000/24,000-tick lifecycle.

[Growth feedback and age lock A/B](evidence/growth-age-lock-comparison-39b3252.json)
used identical SRG probe and FFD bytes. The old build sent no growth particles
and let FFD consume or reject three resource bee food interactions. `39b3252`
delivered two 10-packet bursts at four-entity-tick intervals and verified eight
FFD compatibility interactions, plus the ordinary birth and double-JVM save
round trip with all six options. The native FFD bee kept its original behavior.

[Full lifecycle and FFD runtime matrix](evidence/lifecycle-ffd-matrix-39b3252.json):
On stock FFD 1.7.0, two loaded parents finished all 6,000 cooldown ticks and
the same naturally born Wither finished the entire 24,000-tick juvenile phase.
The client observed the same UUID resize. The identical Resourceful Bees and
probe JARs also passed the six shorter controls and both JVM phases against
actual FFD 1.7.1; the lifecycle option was only run against 1.7.0.

[Historical stored-age A/B](evidence/storage-clock-comparison-feaa138.json)
records six fixed age-lock cases and the timer values observed at the time.
Its original courtship expectations were incorrect; use the experiment below
to assess courtship parity.

## Stored courtship and controller restart comparison

[Same-probe A/B evidence](evidence/courtship-clock-comparison-e8e2166.json)
compares the pinned `53fc912` release (`a0d60357beff8c043a845a205f04d427dd999c5fb2c456a902a369f12b7f02ae`)
with `e8e2166`. Run the build and launcher above with `--storage-clocks
--courier-clock --controls` on the candidate, once per FFD release. On the
baseline run `--storage-clocks` and `--courier-clock --controls` separately:
the former should reject five observed timer mismatches on the writer, and
the latter should reject `300` instead of `450` after a successful write and
normal reopen. Use a different `--receipt` name, not a different scratch root.

The 26.3 oracle is RB source plus vanilla `BeehiveBlockEntity$Occupant`
bytecode from the pinned server JAR, not a fresh launch of the modern RB mod.
Custom storage deducts one interval for both kinds of bee. The tiered hive
invokes only `Bee.setInLoveTime`, a no-op on a custom bee; the native control
still deducts one interval. The Forge run tests actual spawns and storage,
not a reconstruction of the complete modern world or scheduler.


## Airborne corner comparison

Add `--flight-corners` to the write/reopen command. Seven live juveniles wait
three world ticks with unstarted goals removed (not `NoAI`, which would suppress
travel). The fourth travel tick uses the recorded input without teleporting the
specimen, and the observer records the resulting pose, collision and velocity.
Use the same SRG probe on both the pinned `feaa138` jar and the candidate. Then
compare both complete receipts against the pinned vanilla 26.3 shape solver:

```powershell
python -B "$fixture/reference/compare-flight-corners.py" `
    --before "$work/receipts/flight-corners-legacy-live.json" `
    --after "$work/receipts/flight-corners-fixed.json" `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --report "$work/receipts/flight-corner-comparison.json"
```

The comparator checks both Minecraft JAR hashes and uses bundled libraries in
scratch. It does not start a 26.3 server or assume 26.3 terrain or AI parity.
[Evidence](evidence/flight-corner-comparison-d0fe3f9.json): the new build matches
26.3 on all six resource-bee geometries, correcting three; native FFD retains
its original collision order. Ground steps have a separate probe below;
complex navigation is not covered by either one.

## Dry landing and stair comparison

Build the SRG probe once. Run the release launcher twice with `--flight-steps
--flight-corners`, pinning the `d0fe3f9` baseline JAR and then the candidate.
Use the same Forge/FFD/probe bytes and reusable `--scratch "$work/run"` and
`--receipt-dir "$work/receipts"` with `--receipt flight-steps-baseline-native-high.json`
and `--receipt flight-steps-candidate.json`. Build the baseline from its Git commit only when
rerunning the comparison; use the temporary path `$work/run/rb-baseline.jar`
and remove it after both launches have exited and the receipts are saved.
The original baseline binary had SHA-256
`31e1c3b002d1a4a8517d962a3594105de4f45e92a7f33b4739ea0dafc61463f6`.

```powershell
python -B "$fixture/reference/compare-flight-steps.py" `
    --before "$work/receipts/flight-steps-baseline-native-high.json" `
    --after "$work/receipts/flight-steps-candidate.json" `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --report "$work/receipts/flight-step-comparison.json"
```

The Java probe reads the default bee `STEP_HEIGHT` attribute and calls the
actual 26.3 `collideWithShapes` and `collectCandidateStepUpHeights`. Its adapter
replays the step gate on recorded rectangular block bounds, without starting
a modern world or claiming full travel, block speed, or AI parity. The Forge
side observes a tick on a live juvenile and cross-checks displacement, box,
collision flags, and retained velocity after legacy drag. Both reference
comparators read the same pinned 26.3 bundle. They extract and verify its inner
JAR and libraries only inside the current comparison's scratch child; the
extracted copies, logs, and Java temp files are removed on exit, including on
comparison failure.
[Evidence](evidence/flight-step-comparison-53fc912.json): three corrected,
five matching resource-bee controls plus one unchanged native FFD control.

## Historical waypoint replay

The historical test ran the same SRG probe and FFD release against `e8e2166` and the port candidate
with `--flight-navigation`. The stone arena is built before routing, has a low
roof, and has a gap at the south end of the wall. A second diamond bee flies
on the open control lane, and a native FFD bee uses an identical wall arena.
A valid failure saves the sampled path and outcome before returning nonzero;
there is no need to preserve the Forge world or repeat either observed run.

```powershell
python -B "$fixture/reference/compare-flight-navigation.py" `
    --before "$work/receipts/flight-navigation-legacy-repin.json" `
    --after "$work/receipts/flight-navigation-fixed-170.json" `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --report "$work/receipts/flight-navigation-replay.json"
```

[The `e967665` result](evidence/flight-navigation-comparison-e967665.json) is
**not a passing detour**. The source-file probe calls the pinned 26.3
`followThePath` with a real block clip on the equivalent fixture, at each
recorded position whose next tick is also available. It compares cursor
choices on Forge's precomputed routes, not modern route search, move controls,
or travel. A complete but failing detour may still yield a diagnostic report
and exits nonzero. The historical verifier required the bee to take that turn successfully. The
[live 26.3 control below](#live-263-travel) supersedes that requirement: the
reference also cannot take that turn. The replay script only consumes the
original three-arena receipts.

## 26.3 route search and node types

The planner reference compiles the unchanged donor `BeePathNavigation.java`
and `BeeNodeEvaluator.java` from the supplied 26.3 source tree with Java 25.
It calls the navigator's actual `PathFinder` on the same stone grid, with the
pinned Diamond bee hitbox, follow range, and base bee maluses. It also compares
ordinary `PathfindingContext` classifications against vanilla's flyer after
applying server block/fluid tags. The small `LevelUtils` adapter supplies only
built-in fluid types; neither modded block hooks nor movement are tested.

```powershell
$annotations = (Get-ChildItem -LiteralPath "$env:GRADLE_USER_HOME/caches/modules-2/files-2.1/org.jetbrains/annotations/26.1.0" `
    -Recurse -Filter 'annotations-26.1.0.jar' | Select-Object -First 1).FullName
python -B "$fixture/reference/compare-flight-planning.py" `
    --forge "$work/receipts/flight-navigation-fixed-170.json" `
    --donor-root 'D:/GitHub/ResourcefulBees-26.3' --annotations $annotations `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --report "$work/receipts/flight-planning-e967665.json"
```

[Diagnostic record](evidence/flight-planning-e967665.json): the open path is
identical, but the 26.3 wall route enters the detour via `(1,1,1) → (2,1,2)`
instead of Forge's `(0,1,1) → (1,1,2)`. Both exact-goal routes reach the south
gap on paper. This does not establish whether a modern live bee travels the
maze successfully, or which planner differences account for its route choice.
An observed mismatch is still a valid diagnostic output. Replaying the same
comparison with `--forge "$work/receipts/flight-planner-weighted-170.json"` produces
the [`624ef75` record](evidence/flight-planning-624ef75.json): both Forge routes
now match the exact 26.3 coordinates, but the wall bee still never reaches its
goal. All compiled classes and bundled libraries are confined to the disposable
reference child.

## Live 26.3 travel

Use the current SRG probe and release launcher with `--flight-navigation`.
Both endpoints receive the same starting feet, yaw, pitch, and zero velocity.
The stone roof prevents going over the wall. `rb_wall` tries to turn back at
its narrow corner, `rb_gap` has the same wall but targets an exit aligned
with the opening, and `rb_open` removes the wall. The Forge-only `ffd_wall`
control measures the dependency's own untouched path follower. Every bee
keeps AI enabled; only its independent target-selection goals are removed.
Forge also requires the normal save/reopen flow to pass. If offline Gradle
cannot find the published FFD artifact, reuse the pinned local Maven input
with `"-Drb.pinnedMaven=$work/inputs/maven" -I "$work/use-verified-ffd.init.gradle"`;
this does not change the mod's dependency declaration.

```powershell
python -B "$fixture/reference/compare-flight-travel.py" `
    --forge "$work/receipts/flight-travel-baseline-170.json" `
    --donor-root 'D:/GitHub/ResourcefulBees-26.3' --annotations $annotations `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --report "$work/receipts/flight-travel-comparison.json"
```

The reference runs a real 160-tick private GameTest world (not a dedicated
server). It replaces no pathfinding methods: the compiled donor navigator
and evaluator tick a vanilla 26.3 `Bee` with a Diamond hitbox and movement
attributes. It reports requested and clipped displacement as well as exact
travel input; the release probe observes Forge's actual entity fields **after**
the tick without intercepting movement. Add more `--forge` receipts for A/B.
`--verify-commit <full production commit>` gates every supplied receipt of
that commit on matching waypoint, travel input, and collision observations;
it still writes the comparison before returning nonzero on divergence.
[The tested `d9d89ad` package](evidence/flight-travel-d9d89ad.json) passes on
FFD 1.7.0 and 1.7.1. The baseline and input-only stage remain diagnostic.
Neither this nor the planner loads full NeoForge, runs a hive/pollination
goal, or verifies other block geometries. Test worlds, expanded reference
libraries and JVM logs are discarded on exit. Keep only the shared inputs
and receipts under the existing validation root.

## Flight node classification

Add `--flight-node-types` to the Forge write/reopen command. The writer queries
the real installed Resourceful and native FFD evaluators with live registries
and the correct mob argument, on read-only layouts at `(0, 64, 0)`. It records
one-cell classification, body-volume classification, and the actual accepted
node's cost (no cost means no node). The rose and dripstone are FFD's existing
blocks; the dripstone is an upward tip and sweet berries are tested at ages 0
and 3. No test block is placed in the saved world.

```powershell
python -B "$fixture/reference/compare-flight-node-types.py" `
    --forge "$work/receipts/flight-node-types-d9d89ad-170.json" `
    --forge "$work/receipts/flight-node-types-d9d89ad-171.json" `
    --donor-root 'D:/GitHub/ResourcefulBees-26.3' --annotations $annotations `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --report "$work/receipts/flight-node-types-d9d89ad.json"
```

The reference passes the same coordinates, states and bee dimensions to the
unmodified donor navigator's evaluator, including the two cases where the bee
is in the cell below the sample. This is an evaluator comparison, not hazard
path selection or travel in a ticking NeoForge world. [Baseline evidence](evidence/flight-node-types-d9d89ad.json)
shows the same 25 category or cost differences in both tested FFD versions.
For a candidate, insert both runtime receipts and add `--verify-commit <full
commit> --baseline "$fixture/evidence/flight-node-types-d9d89ad.json"`. This
normalizes the specific legacy enum aliases, requires both FFD versions with
identical candidate JAR bytes, and fails on a changed native control. It also
compares all cell and body-volume categories, priorities and accepted costs.
[The tested candidate](evidence/flight-node-types-ef39842.json) aligns all 29
layouts on both versions, and the write probe confirms costs are restored
after the evaluator finishes.

## Long-running flight clocks

Add `--flight-clocks` to the Forge write/reopen command. This calls the
installed navigator on unspawned bees in the private integrated world; an
identical Java scenario runner schedules calls to the unmodified donor
navigator in a 26.3 GameTest. It scripts position and speed so it can
distinguish a displacement-window stop from a next-waypoint timeout. The
short wall-clock stall happens entirely within one world tick. The replan
and fresh-plan cases ask for real A* routes in an open stone arena. No
probe entity is saved, and neither endpoint has its navigation methods
replaced. These inputs isolate the navigator, not autonomous pollination or
the world's notification that a block has changed.

```powershell
python -B "$fixture/reference/compare-flight-clocks.py" `
    --forge "$work/receipts/flight-clocks-ef39842-170.json" `
    --forge "$work/receipts/flight-clocks-ef39842-171.json" `
    --donor-root 'D:/GitHub/ResourcefulBees-26.3' --annotations $annotations `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --report "$work/receipts/flight-clocks-ef39842.json"
```

[The baseline](evidence/flight-clocks-ef39842.json) finds ten differing
checkpoints per FFD version. The legacy baseline does not expose a stuck
flag, so its absence is not counted as a difference.
[The candidate](evidence/flight-clocks-2f1aacf.json) matches all 24 checkpoints
on both versions. Use the candidate Forge receipts with `--verify-commit
<full commit> --baseline "$fixture/evidence/flight-clocks-ef39842.json"` to
enforce the checkpoint and stable native FFD comparisons. The legacy native
bee still uses wall-clock time; six samples on its unslept tick timelines
are recorded but not gated across separate runs.

## Natural block pollination approach

Add `--pollination-approach` to the Forge write/reopen command. Two living
Coal Bees independently find the same relative coal block in open and
pillar arenas. Neither receives a preselected flower, nectar, or a move
command from the fixture. The first 32 active ticks are recorded, and the
first 12 must still be outside the one-block hover radius. Compare those 12
ticks for the `(4.5, 2.5, 0.5)` local target at speed `0.5` and a parked
initial path. Physical movement samples are diagnostic only.

```powershell
$commit = (git rev-parse 45d7cd4).Trim()
python -B "$fixture/reference/compare-pollination-approach.py" `
    --forge "$work/receipts/pollination-approach-2f1aacf-170.json" `
    --forge "$work/receipts/pollination-approach-45d7cd4-170.json" `
    --forge "$work/receipts/pollination-approach-45d7cd4-171.json" `
    --donor-root 'D:/GitHub/ResourcefulBees-26.3' --annotations $annotations `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --verify-commit $commit `
    --report "$work/receipts/pollination-approach-45d7cd4.json"
```

The [baseline](evidence/pollination-approach-baseline.json) advances the
initial path in both arenas. The [candidate](evidence/pollination-approach-45d7cd4.json)
uses the direct controller and leaves the path parked in both FFD versions.
The same candidate receipts include the three [ordinary flight regressions](evidence/pollination-approach-45d7cd4-flight-regression.json).
The reference runs the original donor goal and navigator in 26.3 with a
small dry-arena adapter, not the full NeoForge mod. This is not an
end-to-end check of hover, nectar, collisions, entity flowers or hive return.

## Natural block pollination clocks

Run the Forge write/reopen probe with `--pollination-clocks`. It observes a
normal visit, a visit with Resolve, and a bee whose direct approach is blocked.
The same JAR and probe were run with both FFD releases. Compare the saved
receipts without starting the Forge clients again:

```powershell
$commit = (git rev-parse 0068802).Trim()
python -B "$fixture/reference/compare-pollination-clocks.py" `
    --forge "$work/receipts/pollination-clocks-45d7cd4-170.json" `
    --forge "$work/receipts/pollination-clocks-0068802-170.json" `
    --forge "$work/receipts/pollination-clocks-0068802-171.json" `
    --donor-root 'D:/GitHub/ResourcefulBees-26.3' --annotations $annotations `
    --java 'D:/java25/bin/java.exe' --bundle "$work/inputs/minecraft-server-26.3.jar" `
    --scratch "$work/run" --verify-commit $commit `
    --report "$work/receipts/pollination-clocks-0068802-recheck.json"
```

The [dual-FFD report](evidence/pollination-clocks-0068802.json) matches the
26.3 visit cadence, strict nectar dwell thresholds and blocked timeout.
The GameTest reference runs the unchanged donor goal and navigator with
small adapters for Resolve and the completion callback. It does not gate
first target selection, individual hover offsets, sound playback or complete
movement trajectories.

## Pollination sound range reference

[The 26.3 sound reference](evidence/pollination-sound-range-26_3.json) runs the
pinned **client's** `SoundEventRegistrationSerializer` on the real asset-index
34 definitions, loads and hashes the four local OGG files, then calls the
same `Sound.getAttenuationDistance(volume)` used by `SoundEngine`. All four
variants give range 12 at volumes 0.5 and 1, and 24 at volume 2. The donor
pollination goal requests volume and pitch 1. In both original FFD JARs the
OGGs match this witness byte for byte and declare the same range, but the
Forge 1.12.2 serializer ignores `attenuation_distance` and its `SoundManager`
initially supplies 16 for a unit-volume clip. The
[Forge baseline](evidence/pollination-sound-forge-baseline.json) observes 16 in
both FFD releases and positive gain at about 14 blocks, where 26.3's range
would give zero. This uses actual sources from natural pollination and includes
an unmodified FFD bee control. The
[fixed release matrix](evidence/pollination-sound-dual-ffd.json) repeats both
Forge runs: the port-only sound event keeps the four FFD clips, lowers the
Coal Bee source to 12, and leaves the native bee at 16. The reported gain
is the engine's linear distance factor, not loudness measured at a speaker.
This does not compare the modern subtitle overlay, natural scheduling, or
complete movement trajectories.

To rerun without another game instance, use Java 25 source-file mode with
the installed `26.3.jar` and the non-native library JARs listed by its version
manifest on the classpath. Run `reference/PollinationSoundRangeReference.java`
with the installed `assets` directory as its only argument. Set `TEMP`, `TMP`,
`TMPDIR` and `-Djava.io.tmpdir` to the existing workspace validation `tmp`.
The probe verifies its client, asset index, JSON and OGG hashes and only prints
JSON; it does not start Minecraft or use the user's saves.

## Interrupted checkpoint

`--interrupt-after-flush` uses the same private write/reopen flow. The writer
first proves a real Anvil flush and issues a ticket in the marked test profile.
The desktop launcher owns the process handle from creation and terminates only
that process; the fixture accepts only exit `86`, the ticket/receipt pair and
no normal shutdown log. The verifier opens the original save in a new JVM,
requires the exact pre-interruption level/region checkpoint and finishes
normally. `--controls` also checks the two nonzero client feed counters.

[Evidence](evidence/interrupted-checkpoint-d0fe3f9.json) uses `--ffd-runtime-file
9983436` and confirms five UUIDs across the interruption. This validates a
completed flush, not a kill during a disk write or simulated power loss.
