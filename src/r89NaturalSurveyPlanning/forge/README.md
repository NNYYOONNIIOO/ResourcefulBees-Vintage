# R89 Forge 2859 single-lane terrain sidecar

**Offline verified; never launched.** The SRG sidecar has an R89-only LaunchWrapper target. It is not a mod, a slot/host controller, a registration, or an observer. This does not reopen [R85 spread](../../r75NaturalSpawnSmoke/R85_SPREAD.md), modify the [R89 design](../README.md) or production, or issue an observer plan.

## Main window: integration ABI (description, not authorization to run)

1. **Register and check independently.** Pin the parent's original 57,295 design bytes (`2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1`), both R89 sidecars, the host/verifier, the exact Port and the actual JDK/classpaths/configs before any R89 terrain. Only Forge **14.23.5.2859**, Oracle Java **8u202**, and official **Farmer's Future Delight 1.7.1 / 9983436** (`6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`). Effective FFD modern villages must be on. Do not reuse the R85 frame, request parser, or staged probe. Keep the eight lanes/seed pairs in the parent's order; one slot, one authorized fresh JVM/profile/save and one attempt per lane. The host owns **150 s** per lane including boot, teardown and exit; total active budget **1,200 s**.
2. **Stage below the already-authorized private profile.** These files must be ordinary, exclusively created and independently hash-checked before spawn. No old world, receipts, extra mods, stale bootstrap state or alternate library siblings:

   | Relative filename | Raw contents |
   | --- | --- |
   | `design.json` | Exact binary `plan.py plan` stdout. No text transcoding. |
   | `request.json` | `wire.py` → `request_bytes(design_raw, lane=…, run_id=…, registration_sha256=…, port_sha256=…, sidecar_sha256=…)`. Pass independent pins, not ones learned from the child. |
   | `r89-forge-terrain-srg.jar` | Newly checked **SRG** sidecar; first explicit classpath entry, not in `mods/`. |
   | `mods/resourcefulbees-port.jar` | The independently registered production SRG Port. |
   | `mods/farmers-future-delight-9983436.jar` | The exact official FFD file above, not in the explicit classpath. |

   The request is canonical ASCII JSON with terminal LF, schema `rb-r89-natural-survey/forge-request/v1`, and exactly eight string fields: `schema`, `design_sha256`, `registration_sha256`, `lane`, `run_id`, `world_seed`, `port_sha256`, `sidecar_sha256`. The only accepted lanes are `s01-forge` … `s04-forge`; select one according to the host's durable frame order/claim. `world_seed` is the frozen signed decimal string for that lane. The lowercase canonical UUID is bound to both request and JVM arguments; save name is always `r89-forge-<run_id>`. The registration digest is an opaque binding here: the **host** determines authorization and supplies `sha256(request_raw)` independently.
3. **Wire the existing headless host, not the old frame.** Reuse the reviewed [Forge platform host](../../r75NaturalSpawnSmoke/nextForgeHost/platform_forge.py)'s cached input locator `engine_inputs(gradle_home, forge_sha)` (the `.gradle` directory, not `.gradle/caches`), input fingerprint checks and `runtime_env(slot, java)` semantics. The engine classpath after the staged SRG sidecar is the fixed Forge universal (`bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d`), stock 1.12.2 `server.jar` (`fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e`), and the same **22 libraries in Forge manifest order**. No mapped Forge, extras, or R85 launcher/adapter. Reuse the existing `-server -XX:-UsePerfData`/headless and private tmp/home/appdata, no version check, loopback-only proxy settings, console-only Log4j and clean allowlisted environment. `cwd` and `--gameDir` must be the same absolute profile. In the host's **argv list**, append (placeholders denote values; no shell):

   ```text
   -Drb.r89.forge.requestSha=<sha256 of request.json raw bytes>
   -Drb.r89.forge.run=<the same lowercase run UUID>
   -cp <staged sidecar then exact stock runtime classpath>
   net.minecraft.launchwrapper.Launch
   --tweakClass com.teamresourceful.resourcefulbees.smoke.r89forge.launch.R89ForgeTweaker
   --gameDir <absolute profile>
   ```

   Do **not** call `ForgeLaneMain` directly or use the vanilla server main. Capture binary combined stdout/stderr from the same child whose PID and normal exit the host observes. The code uses the reviewed 2859 FML startup sequence, sets the private owner thread and save-folder name before `AboutToStart`, and constructs only an unticked Normal Overworld with structures on, bonus chest/commands off. The normal dedicated `init` is disabled; no spawn preparation, listener, tick loop or save call. Teardown posts world unload, flushes and detaches the world, and calls legal FML stop transitions only after a successful `SERVER_STARTED`. Errors preserve their original stage. No R85 lifecycle is executed by the offline checker.

## Raw child transaction and refusal

The entry calls the existing `ForgeTerrain` reader, with no changes to seed, ranking/order, standing, thresholds, or selected coordinates. It checks actual loaded Forge/vanilla/LaunchWrapper/sidecar/Port/FFD sources, a fresh empty provider and an owner-thread, playerless zero-tick phase. Native reads are still through the stock provider and stored unsigned biome array, with the original same-column standing check. The complete loaded prefix is checked before and after each load. It does not inspect bees, nests or any other occupants.

- At the pre-read boundary it emits `BEGIN`; it screens all **792** fixed surface columns and exclusively writes and forces `screen.json` and `shortlist.json` before `SCREEN_SEALED` and before any exact read. It then reads center first, only its ordered uncached columns, and accounts for all **52** columns even on failure to qualify. **39/52** with exact Plains and dry-clear still gates the first anchor; otherwise all 12 finalists are required. Cap **1,272** unique native loads, including centers.
- After successful teardown it exclusively writes `exact.json` (unaltered parent format) and `read-prefix.json` (ordered roles/XZ/chunk coordinates and raw projection digests) and finally `forge-child.json`, schema `rb-r89-natural-survey/forge-child/v1`. Outputs are canonical JSON/LF, with no overwrite; the terrain projections remain `unattested_terrain_projection`. The child receipt binds registration/design/request, lane/run/seed/save/PID, reported loaded-source hashes, `before`/`screen`/`after` zero-tick/player and native loaded-chunk snapshots, and names/sizes/SHA-256 of each fully written raw output. Only then does it emit `COMPLETE` and request exit **0** through FML. `TERRAIN_COMPLETE_NOT_OBSERVED` covers both a qualifying prefix and complete shortlist exhaustion; it does not say which and is not an admission.
- With a bound request in an ordinary fresh profile, a failed lane attempts a `REJECTED_NOT_OBSERVED` child receipt with the failing phase and only the successfully written artifacts, followed by `REJECT` and exit **1**. There is no completion after a failed seal, truncated exact phase or failed teardown. Unbound input/unsafe profile yields `ENTRY_REJECTED` with no new receipt; early launcher crash or forced exit may leave no child receipt at all. If an error follows creation of the child receipt (e.g. stdout fails), it is never overwritten: an exit failure or missing/extra marker defeats completion even if that attempted receipt says complete. Preserve partial originals for diagnosis; do not retry, treat as exhaustion, or advance.

The raw stdout marker lines are, in order, `RB_R89_FORGE BEGIN <id> <design_sha256>`, `RB_R89_FORGE SCREEN_SEALED <id> <screen_sha256> <shortlist_sha256>`, and `RB_R89_FORGE COMPLETE <id> <forge-child.json_sha256>`. `<id>` is four ASCII tokens: `<request_sha256> <run_id> <lane> <pid>`. A bound failure is `RB_R89_FORGE REJECT <id> <phase> <rejection_receipt_sha256-or-dash>`. Plain `RB_R89_FORGE ENTRY_REJECTED` has no valid lane identity.

After the **same PID** exits normally within budget, pass the independently generated request plus the raw originals (`design.json`, `request.json`, the four outputs and `forge-child.json`) and merged binary `jvm.log` to `wire.py` → `verify_complete(expected_request, pid=…, returncode=…, forced=…, originals=…, log=…)`. It checks all bindings and reconstructs the complete ordered prefix against the frozen planner. Any error is rejection. It is not the owner's source, lifecycle, path/region, clean-exit/timing or admission audit. Archive all originals and host checks before reclaim/advance. For parent replay only, copy exact original `screen.json` and `exact.json` bytes as `<lane>.screen.json` and `<lane>.exact.json`; preserve per-lane originals/receipt. A later same-seed terrain eligibility check needs all eight independently admitted native lanes; no observer plan is produced here.

## Cold reproduction (no game, slot, Gradle or network)

From the repository root with Python 3.9+ and existing caches:

```powershell
$validation = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
python -B 'src/r89NaturalSurveyPlanning/forge/check_offline.py' `
  --jdk 'C:/Program Files/Java/jdk1.8.0_202' `
  --gradle-cache 'C:/Users/wubid/.gradle/caches' `
  --mapping "$validation/port-build/build/createMcpToSrg/output.tsrg" `
  --ffd "$validation/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
python -B -m unittest discover -s src/r89NaturalSurveyPlanning -v
```

The checker pins real Forge mapped/SRG/universal, stock server, LaunchWrapper and official FFD bytes, runs `javac -proc:none`, remaps with cached SpecialSource, and inspects 2859 reader/lifecycle bytecode. All scratch and subprocess tmp/home remain below ignored `.offline/check-*`. Inspect `checksums.txt`, `adapter-srg.txt`, `engine-srg.txt`, `forge-universal.txt`, and `entry-method-handles.txt` for static evidence. The fixture JVMs contain no Minecraft, Forge, LaunchWrapper or FFD; `synthetic-fixtures.tsv` and `synthetic-entry/` are fabricated test data, including the fixture PID. The checks cover 12 synthetic terrain prefixes and 25 terrain rejections; two complete synthetic child transactions (anchor and exhaustion), six failed transactions, 19 entry/lifecycle rejections and cold wire tampering. The unchanged planner's 13 regressions also pass.

Tested module-only outputs (not published or registered):

| Artifact | SHA-256 |
| --- | --- |
| `r89-forge-terrain-mcp.jar` (compile inspection only) | `b1a25304a7a569287be9a667acea57ce07d2702fa20ca93a243d211223dfc095` |
| `r89-forge-terrain-srg.jar` (LaunchWrapper sidecar) | `0756bc022e0b62ccfa1c7ca904b3f0d582eb7bec5f24cd06a659b8100e604ffe` |

**Pending native checks:** Loaded transformers and actual FML/RB/FFD hooks, phase/event history (including any transient load→unload between snapshots), actual standing/terrain values and end-to-end duration or clean exit under the registered stack. `getLoadedChunk` probes the loaded map without generating new chunks but may clear its unload-queued flag. Stock neighbor-gate disassembly and a matching raw child receipt cannot attest that history. No native terrain, paired anchor, human observation, bee sample or valid zero was obtained. The runtime slot was neither inspected nor used during this work.
