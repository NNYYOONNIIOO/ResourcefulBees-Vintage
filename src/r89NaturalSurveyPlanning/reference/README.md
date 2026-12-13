# R89 reference entry (fixed 26.3)

**`PACKAGED_NOT_LAUNCHED` / `NOT_OBSERVED_NO_LAUNCH_PLAN`.** This is an opt-in NeoForge client diagnostic for one terrain-only reference lane, not a process launcher, observer, or native attestation. No actual world, slot, terrain sample, or anchor was used for this work. No production/test/smoke/Gradle, Forge, FFD, or R85 changes are required.

## Native checkpoint and shutdown

- The entry is inert without its two `rb.r89.reference.*` JVM properties. With a request it runs once at a clear `TitleScreen` in the host-reserved `rb-active-instance/game` CWD, with no existing server/client world or saves. It binds the raw `request.json` digest to the embedded 57,295-byte frozen design. The one-use start file is exclusively created before opening a save; even a failed attempt must not be resumed, rearmed, or replaced.
- The entry loads fresh Normal world data via the fixed `WorldLoader` path and uses `MinecraftServer.spin` with a scoped `IntegratedServer` driver. The driver enters NeoForge `AboutToStart` and vanilla `createLevels`, not the ordinary `loadLevel`/ready wait/start/tick loop. A real Overworld `LevelEvent.Load` must be seen on that server thread. The required mixin intercepts the first `ServerLevelData.isInitialized()` call in `MinecraftServer#createLevels`, **after** the real Load dispatch and **before** `setInitialSpawn`. Success cancels the rest of `createLevels`; failure unwinds the same method before initialization. An independent entry guard denies `setInitialSpawn` if control gets there while armed. The client never connects a player or waits for a tick to declare the server ready.
- From before server construction through shutdown, the required mixins reject `ChunkMap.updateChunkScheduling` (the fixed holder allocation/update path) and `ServerChunkCache.tick` (including shutdown drain); those attempts and any native spawn/load-progress callback set a sticky failure even if another thread catches an exception. The reader checks the visible holder count **and** `ChunkMap.hasWork()` (updating/pending unload maps, tickets and outstanding work) before/after every read and at capture boundaries. A successful close also requires a quiescent Overworld immediately before and after server teardown. No failed fence is scored as exhaustion.
- Both successful and failed ordinary capture paths request native `IntegratedServer.stopServer` and NeoForge stopped/config teardown; no ordinary Ready/Starting/Started event or tick is manufactured. A failed stop cannot produce a success marker; the fallback attempts to close the world resource manager and save lock, without starting or draining chunks. The client waits for the server thread to terminate, checks that the real save lock was released, and requests normal `Minecraft.stop()`. No `System.exit`, process halt or retry. `reference.stop.json` means **server stopped / client stop requested**, not independently observed JVM exit. A crash, any rejection/forbidden log, missing marker, unlock failure or timeout invalidates the lane even if `terrain.json` exists or the process status is zero.

## Unchanged terrain contract

The native reader checks the live unpublished Normal Overworld, exact seed from the level/options/`RandomState`, Normal preset/stems and Overworld noise/biome settings, structures on, bonus chest and commands off, Survival/Normal, and build height `-64..319`. `getBaseColumn` supplies the original highest non-air floor (including fluid); `BiomeManager.withDifferentSource(level::getUncachedNoiseBiome)` preserves native zoom and samples at floor Y for surfaces and feet Y for centers. Dry standing requires dry full collision support and two in-bounds air cells with empty native fluid/collision shapes. Shapes needing other columns or block entities fail closed. No bees, nests, decorations, population, generated chunk or spawn result is read for selection.

All **792** coarse columns are read and sealed in frozen order; the **12** finalists are sealed before any center. Each center is followed by only its ordered cache misses, and every attempted row includes **52** cells even if its center is unsafe or not Plains. Stop at the first dry Plains center with at least **39/52** Plains, or after the full shortlist. `terrain.json` contains original candidates and actual read/guard trace. The companion `<lane>.screen.json` and `<lane>.exact.json` are still **unattested projections**; `<lane>.shortlist.json` is bound to the original screen bytes. Nothing emits a pair or observer plan.

## Offline build, and future host invocation

On the fixed machine, this command checks the local pinned JARs, compiles with `D:/java25` (`--release 25 -proc:none`), and prints the path and SHA-256 of `rb-r89-reference.jar` in a fresh `work/forge-validation/tmp/r89-natural-reference-*` folder. It does not launch Minecraft, open a save/slot, use shared Gradle/system TEMP, or accept an EULA.

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$ref = "$repo/src/r89NaturalSurveyPlanning/reference"
python -B "$ref/check_offline.py"
```

**Only the separately authorized host** stages that pinned artifact in the fixed 26.3/NeoForge `26.3.0.46-beta` ModDev client's `game/mods`, in its reserved instance. Keep the full pinned `source-rebuild-26.3` classpath and ordinary dev client launcher unchanged. Select the next `s01-reference`…`s04-reference` lane from the frozen serial order; no manual navigation, Quick Play, joins or overlap. Use one new lowercase UUID and a precreated canonical private lane archive (disjoint from `game`):

```powershell
# $lane, $runId, $archive: reserved by the host for this one attempt.
$sha = (python -B "$ref/archive.py" request --lane $lane --run-id $runId --archive $archive).Trim()
if ($LASTEXITCODE -ne 0) { throw 'R89 request not sealed' }
$referenceVmArgs = @("-Drb.r89.reference.request=$archive/request.json", "-Drb.r89.reference.requestSha256=$sha")
# Insert both as separate JVM arguments before the fixed client main class, not as Minecraft game options.
# After clean exit and host checks, independently replay the original archive read-only:
python -B "$ref/archive.py" audit --archive $archive
```

The save name is `rb-r89-<run_id>`; the caller cannot choose a seed, geometry or thresholds. Reconcile console `RB_R89_REFERENCE_START`, `..._CHECKPOINT`, `..._STOP` exactly once, in order, with the archive lane, run, external PID and raw start/request/stop SHA-256 respectively. `archive.py audit` compares the original `<lane>.shortlist.json` byte-for-byte with `plan.py`'s rank, uses its unchanged confirmation logic, and cross-checks actual `terrain.json` reads, phase guards, native rows, seed and start/stop bindings. A successful replay is `REFERENCE_ARCHIVE_STRUCTURALLY_REPLAYED_NOT_ATTESTED`. The full parent `plan.py replay` still needs all eight lanes' unchanged projection bytes in its flat archive; neither check substitutes for trusted host provenance.

## Verification and remaining runtime acceptance

The offline check passed the **9** prior synthetic lane/design/seal cases (4/4 cross-checked against the parent), **1** valid request plus **6** rejections, **4** fence checks including a swallowed worker-thread violation, and **1** structural archive replay plus **7** rejections. ASM checked the exact registered selectors against the pinned engine bytecode, native Load → initialization check → spawn/initialized order, the absence of a vanilla catch around the checkpoint, holder allocation inside the guarded path, and the scoped driver/stop call path. The fixture JVM loads no engine classes and no runtime mixin is applied in these tests.

Before admitting any lane, the host must verify the actual loaded artifacts and transforms (including code-source roots and pinned RB/Olympus/NeoForge/engine hashes), input registry/datapack/settings, and event and guard behavior with the complete fixed mod set. In particular, verify the real callback occurs at the reported checkpoint with all maps quiet, startup and save/stop hooks do not cause forbidden work, the native teardown logs are clean, the save lock and child PID are gone, and the complete wall clock including boot and exit is within **150 seconds per lane / 1,200 seconds for the frame**. The adapter does not enforce the host deadline or attest code sources merely by logging them. Do not relax a guard or replace an unsuccessful attempt. A structurally valid archive is not terrain eligibility; a trusted host still needs all eight native lanes and the separate pair manifest. Base-noise standing is not post-generation standing or a signed observation.
