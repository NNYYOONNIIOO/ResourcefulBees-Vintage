# Experimental manual mode — Forge 1.12.2 regression

On the logical server, set `general { B:use_experimental_manual_mode=true }` in
`config/resourcefulbees/bees.cfg` and restart. The default is `false`. The
switch affects only Resourceful Bees species, not native FFD bees or their
Dipper handling. Existing orders are not cleared just by enabling it.

The [pinned reference](../reference/README.md) is the behavior oracle for mode
ON. Block flowers and hives are not discovered automatically, but known
addresses (including Dipper orders) still work. The entity selector still
wins over block flowers and runs its normal search in both profiles. An
entity visit updates the saved coordinate without hovering or earning nectar.
Only the runtime entity ID stays process-local in both profiles. A Dipper
retarget replaces the address and ID without restarting the active visit.

Manual pollination keeps a valid order and holds its movement goal after
600 reference goal updates (about 1,200 world ticks); it makes no new flight
requests until the visit is interrupted. This does not prevent invalidation
or the separate known-flower fallback from clearing an address. Assigned hive
travel has its own 2,400-world-tick threshold and still allows independent
close entry. The worker with no candidate can remain running and hold MOVE without a
path; orders do not by themselves disable this worker.

## Reproduce

Use Java 8, the shared ForgeGradle cache and the original FFD 1.7.1 file `9983436`.
The fixture opens fresh private Windows clients in sequence, each with its
own integrated world but at the same managed runtime path. It only keeps a
JSON receipt for each phase. The normal mod JAR never includes the fixture;
the opt-in Gradle init builds a **separate** SRG probe JAR. The runner does not
open existing worlds or create `eula.txt` or `server.properties`.

```powershell
$work = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$compile = "$work/port-build"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE/.gradle"
$env:TEMP = $env:TMP = $env:TMPDIR = "$work/tmp"
New-Item -ItemType Directory -Force -Path $env:TEMP | Out-Null
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Djava.io.tmpdir=$env:TEMP"
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 `
  '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  --project-cache-dir "$work/project-cache" `
  "-Drb.pinnedMaven=$work/inputs/maven" -I "$work/use-verified-ffd.init.gradle" `
  -I src/manualModeSmoke/forge/run.init.gradle "-PportWorkDir=$compile" `
  build reobfJar verifyFfdMapping manualModeSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Forge build failed' }
python -B src/manualModeSmoke/forge/run.py `
  --java "$env:JAVA_HOME/bin/java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
  --installer "$work/inputs/forge-installer.jar" `
  --port-jar "$compile/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --ffd-jar "$work/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" `
  --probe-jar "$compile/build/manual-mode-probe/srg/rb-manual-mode-probe.jar" `
  --scratch "$work/run" --receipt-dir "$work/receipts" --receipt natural-bees-ffd171 --natural-batch
if ($LASTEXITCODE -ne 0) { throw 'Forge manual-mode check failed' }
```

The default profile starts with no `bees.cfg`; the manual profile seeds only
this flag. The runner verifies the installer and FFD hashes, verifies both
SRG JARs, and checks the config actually read by Forge. Each profile checks
unassigned discovery, movement-goal boundaries, Dipper orders and native
FFD flower AI in a real integrated level. Boundary checks directly drive
registered goals and selected counters; they do not measure full paths or
scheduler cadence. The separate live trip runs on normal world ticks: the
Coal Bee starts visiting its first block, the real Dipper replaces the order,
the bee earns nectar at the new block, then enters the ordered RB nest. The
operator stays beside the raised arena, and the nest NBT must contain the
same bee UUID with nectar. The probe calls the server-side item methods
rather than injecting input or packets and checks an NBT round-trip of both
ordered addresses. Each phase requires a pass sentinel and confirmed JVM exit
0. Its `PREFIX-default.json`
or `PREFIX-manual.json` receipt records JAR hashes and check results. Receipts
land in the sibling `receipts` directory by default; `--receipt-dir` can select
another sibling, not `--scratch`. The runner removes `rb-active-instance` after
writing the receipt, then reuses that path
with a clean profile for the next phase. On assertion failure with confirmed
JVM exit, the receipt includes bounded diagnostics but the runtime is still
removed. An unconfirmed exit leaves the slot in place for inspection and
blocks the next launch. Choose a fresh `--receipt` prefix for each run; use
`--phase default` or `--phase manual` to rerun just one phase.

The default release-validation entry is `--natural-batch`: one clean launch per
mode collects block/entity-flower start, cached coal replay, actual Dipper
retargeting, hive discovery/admission, the complete ordered coal journey,
and native FFD controls. Default mode also captures wander selection and arrival;
manual mode covers its worker in the boundary checks. The gaze-control check
exercises the two-tick latch, anger pause and resource-bee-only eye height.
The batch collects old scenarios in one temporary world; it does not combine
worlds across the two different configurations. Persistence and sound have
separate probes because they require different launches/observers.

Run `compare-natural-batch.py` in the persistence fixture's `reference`
directory with the two receipts, `--port-sha256` from the same release,
`--replay-reference` from the current `compare-pollination-replay.py` 26.3
capture and a fresh `--report` path. This checks committed fixed 26.3 evidence
for the unchanged scenarios and uses the current donor gaze adapter for replay.
It can report valid sections from a failed batch without promoting the failed
journey to a pass. Old dual-version evidence is historical; this runner stages
only 1.7.1 and never starts either profile with 1.7.0.

## Default wander selection

Add `--wander-selection` to run the installed default idle goal on nine seeded
arenas (this selects only `--phase default`). The observer rejects each path
request, recording the requested block and next RNG value. This checks how a
target is chosen and whether a failed path causes another request, separately
from the pathfinder or goal scheduler. The pinned 26.3 GameTest compiles the
unchanged donor goal and sampler, applies the donor's `Bee.isHiveValid` access
transformer only in its private classpath, and supplies a native-hive adapter.
Run `compare-wander-selection.py --help` in the persistence fixture's
`reference` directory for the comparison arguments and reference reuse option.

## Wander path arrival

Add `--wander-arrival` (defaults to `--phase default`) to measure the installed
navigator directly in seven matching stone and open-air arenas. Both runtimes
report route nodes, whether the route was installed, same-target cache identity,
and explicit recomputation after moving the test bee into range. This does not
measure flight motion or the goal scheduler. Use `compare-wander-arrival.py
--help` in the persistence fixture's `reference` directory to run the pinned 26.3
GameTest or compare against a committed reference without relaunching it.

## Signed-height flight

Add `--flight-height` to use the real `ffd_cac` Overworld instead of the flat
profile. The probe checks signed block reads through `ChunkCache`, then
records dry Resourceful and native FFD bee flights at Y=8, 0 and -8. Each
lane exercises a plan and replan followed by 60 real entity ticks. Separate
queries check whether a route is accepted at either build limit. Use
`compare-flight-height.py --help` in the persistence fixture's `reference`
directory to build the fixed 26.3 witness and compare both FFD receipts.

## Entity-flower timing

Add `--entity-flower` to run this witness in both profiles. It uses real
indexed pigs, a registered bee with both selectors, and the actual Dipper
interaction. It steps the installed goal at controlled ages, recording its
saved coordinate, raw target identity, cooldown, and direct movement writes.
Use `compare-entity-flower.py --help` in the persistence fixture's `reference`
directory. `--baseline` accepts the two FFD 1.7.0 receipts; `--candidate`
accepts both profiles from each of FFD 1.7.0 and 1.7.1. Use the same SRG probe
JAR for both builds. A recorded reference may be reused without restarting
26.3. Pass ordinary runs of the exact candidate/probe/mod inputs as
`--regression` to pair native FFD and block-flower/hive checks with the result.
See the [old release baseline](../../smoke/fixtures/natural-offspring-persistence/evidence/entity-flower-baseline.json)
and [dual FFD comparison](../../smoke/fixtures/natural-offspring-persistence/evidence/entity-flower-dual-ffd.json).
The paired entity witness does not cover end-to-end scheduler timing or save and reopen.

## Entity-flower Anvil reopen

For the same launch command, use `--entity-flower-save --receipt entity-flower-save-recheck`.
Each mode spawns a pig and an entity-flower bee, moves the pig without updating
its saved address, then performs an Anvil flush. Only after the writer exits
and the level/region hashes are recorded does a fresh JVM open the same
profile. The reopener checks both entity UUIDs, load-time cooldown and the
transition from stale address to new search at the moved pig. No game files
are retained after the receipt; the next mode starts with a fresh world at the
same path. Use the persistence fixture's `reference/compare-entity-flower-save.py
--help` to compare both Forge receipts against the pinned 26.3 compressed-NBT
and donor-goal trace, or to reuse the
[archived baseline](../../smoke/fixtures/natural-offspring-persistence/evidence/entity-flower-save-baseline.json).
For the release matrix, pass `--candidate` and `--regression` for each
mode of each FFD release. The latter uses an ordinary run with the exact
same port, probe, and FFD JARs. The
[fixed release](../../smoke/fixtures/natural-offspring-persistence/evidence/entity-flower-save-dual-ffd.json)
matched all six restart frames and the fresh 20–60 tick cooldown contract
in both releases/modes. The ordinary controls completed real block flower
retargeting, nectar collection, nest entry, and the native FFD flower scan.

## Natural block-flower client sound

Use `--pollination-sound --receipt pollination-sound-recheck` with the same
launch command. The default-mode bees choose their flowers themselves: a Coal
Bee at a coal block and an independent FFD bee at a poppy. The listening client
records a playing OpenAL source for the Coal Bee at about 14 and 6 blocks and
for the native bee at about 6. The test only observes the existing playback
path; it does not play arbitrary sounds or set a source's gain. The private
client uses 1% master volume so a real source can be created.

Use the persistence fixture's `reference/compare-pollination-sound.py --help`
to compare against [the pinned 26.3 assets and client code](../../smoke/fixtures/natural-offspring-persistence/evidence/pollination-sound-range-26_3.json)
and the [Forge baseline](../../smoke/fixtures/natural-offspring-persistence/evidence/pollination-sound-forge-baseline.json).
The [release matrix](../../smoke/fixtures/natural-offspring-persistence/evidence/pollination-sound-dual-ffd.json)
pairs one old and one new run for each FFD release. At roughly 14 blocks the
Coal Bee's original source had positive gain; the fixed source is silent there
but still has positive gain at roughly 6 blocks. The native control stays at 16 blocks.
No subtitle, exact timing, or speaker-output measurement is implied.

## Block retarget timing

Add `--retarget-only --receipt block-retarget-recheck` to observe the real
Dipper action just after a goal update. One bee is approaching its first
flower; the second has just exceeded 400 dwell updates. Both are in small
private arenas with the other goals removed. The receipt records the frame
before assignment, the immediate state and the next three living ticks.
This isolates the retarget transition from idle flight and hive entry; the
normal probe still runs the unmodified journey with all goals installed.

The [baseline](../../smoke/fixtures/natural-offspring-persistence/evidence/block-retarget-baseline.json)
compares the old Forge JAR with the unchanged 26.3 pollination goal running in
a real GameTest. The 26.3 probe invokes the two bee operations from the pinned
item handler, not the whole NeoForge item. The
[scheduled-stop correction](../../smoke/fixtures/natural-offspring-persistence/evidence/block-retarget-scheduled.json)
matches the five recorded frames in both modes on Forge with FFD 1.7.0. Use
`compare-block-retarget.py --help` in the persistence fixture's `reference`
directory for the pinned inputs and the option to reuse that reference record.

### Natural first flower selection

Use `--pollination-start` with the release command if isolating the start
probe. Both modes use FFD 1.7.1. The fixture observes 20 consecutive ages per
bee without invoking the goal; only the registered pollination goal remains,
and its eligibility RNG is controlled. The old dual-version invocation of
`compare-pollination-start.py` is retained for reviewing historical results.
For current release comparison use `--natural-batch` and `compare-natural-batch.py`.

### Cached block-flower replay

Use `--pollination-replay` with the release command and run both phases on the pinned
FFD 1.7.1 release, serially in the same slot. Three cached coal-flower starts
check the active in-world goal without invoking it directly. `late` uses only
the relative position from the redirection timeout: starting motion is zero,
and the prior redirection and cooldown travel are outside this witness.

Run `compare-pollination-replay.py` in the persistence fixture's `reference`
directory with the reference runner inputs to save a reference-only receipt.
Reuse it with `--reference`, the two `--forge` receipts and
`--expected-port-sha256` to summarize the results and first field differences.
A probe PASS means the frames were captured, not that the trajectories agree.
