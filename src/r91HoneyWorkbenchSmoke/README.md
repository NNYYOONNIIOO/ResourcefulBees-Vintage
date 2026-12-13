# R91 honey workbench — one phase in the existing stock world

## Pass / pending

- **Offline PASS — five sealed recipe projections.** `OFFLINE_ASSETS_OK` compared the frozen 26.3 `2.0.1-alpha.1` JAR to the five recipe JSONs added by [sealed R91](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r91.jar). R91 release source `082c3e2e2510ce0b3b36e2e2c2340672730abc2e`; SHA-256 `ae549860befd53572424e9413a40a3b977ada475e6d4c6f1caaa79dfef85c088`. Only Minecraft 1.12.2, Forge **14.23.5.2859**, Java **8u202 x64**, and official **FFD 1.7.1 / CurseForge 9983436** (`6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`) are in scope. The preflight checked that original FFD's metadata and honey-block/sculk-catalyst assets; it did not launch or use a mapped FFD.
- **Offline PASS — Java 8 compile/remap and trace checker.** `OFFLINE_SRG_OK` from existing read-only Forge 2859 mapped outputs, the installed Java 8u202 compiler, and cached SpecialSource/TSRG. Sidecar JAR SHA-256 `480bf3d287cc90733cd5cdcb8d173bc7c3551ff0bc8cf1ef19a9e570998cf96e`. `OFFLINE_TRACE_FIXTURES_OK`: one accepted synthetic shape and nine rejected mutations (including leaked bucket, missing glass, wrong shift destination and rejected packet); all in memory. No synthetic `trace.json` or live receipt was produced.
- **Native PENDING — shared slot still blocked.** No client, integrated world, native registry observation, click acknowledgement, or cleanup was executed in this turn. No Gradle, installer, alternate slot, system TEMP, R90 tag lane, or production changes. Do not sign `PHASE_PASS` or `PHASE_TRACE_OK` on the basis of the offline checks.

## What the live phase checks

All five are `resourcefulbees:crafting/<path>` registered `ShapelessRecipes`. The sidecar reads the actual registry object and numeric ID, exact ingredient multiset (no tags/aliases/NBT substitutions), fixed output and per-slot remainders; the native `CraftingManager` and `ContainerWorkbench.craftResult` must select that same object. For ordinary honey the result is the `ItemBlock` of the actual FFD honey block, not a replacement item.

| Path | Inputs → output (metadata 0) | Exact matrix after either take |
| --- | --- | --- |
| `honey_bucket_to_block` | 1 RB honey bucket → 1 FFD honey block | empty; no bucket returned |
| `rainbow_block_to_bucket` | 1 rainbow honey block + 1 empty bucket → 1 rainbow honey bucket | empty; the empty bucket is an ingredient |
| `rainbow_bottle_to_bucket` | 1 empty bucket + 4 rainbow honey bottles → 1 rainbow honey bucket | four single glass bottles in the four source-bottle slots; the bucket slot is empty |
| `rainbow_bucket_to_block` | 1 rainbow honey bucket → 1 rainbow honey block | empty; no bucket returned |
| `rainbow_bucket_to_bottle` | 4 glass bottles + 1 rainbow honey bucket → 4 rainbow honey bottles | empty; glass is used as input, no bucket returned |

Exactly **ten single-craft attempts**, one native left `PICKUP` (output on cursor, bag empty) and one native `QUICK_MOVE` (output in bag, cursor empty) per recipe, using different 3×3 layouts. Only the private server thread seeds ingredients. The actual vanilla `GuiCrafting` must show the server-seeded matrix/result before the client calls the stock `PlayerControllerMP.windowClick` entry used by `GuiContainer`. A read-only PLAY tap pairs each actual `CPacketClickWindow` (same window, result slot 0, button 0) with its matching **accepted** `SPacketConfirmTransaction`, with unique action numbers. Each take must emit one server `ItemCraftedEvent` from that exact matrix, then both views must have the correct stacks, zero ghost result and no extra bag items or nearby entity drops. The phase removes only its observed residue, closes via native `CPacketCloseWindow`, waits for both inventory containers to return, and removes its own temporary workbench. The same world stays connected for the next test; native recipe-book unlocks can remain in this disposable save.

This uses the native stock container dispatch, not physical mouse/Shift injection or GUI pixel checks. It does not cover multi-craft stacked input, fluid placement/drain, JEI, `/reload`, R90 tag fixtures, cold reopen or a dedicated server.

## Combine with an authorized stock run later

Reuse the existing [stock transport](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/r67DataClient/run-release.py) and [single-slot conventions](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/r89CraftingTagSmoke/README.md) after the main window has released/acquired the **one** private lease. This directory does not provide a launcher and does not take/reclaim a lease. The host owns world creation, save/disconnect, exit/status and archive; a host with an automatic shutdown must wait for the phase to finish before continuing.

1. Add the sidecar JAR to the caller's existing `staged`, `paths`, and `pins` maps under an unused key (e.g. `r91_honey`). File names inside `mods` must be `resourcefulbees-port.jar`, `farmers-future-delight-9983436.jar`, and `rb-r91-honey-workbench-srg.jar`; other authorized sequential workbench probes may coexist. Compose the existing callbacks, not a second launch. Read [offline.py](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/r91HoneyWorkbenchSmoke/offline.py) via `runpy.run_path`; append `switches(profile, receipt['run'], worldFolder)` to the parent's JVM args, and in the parent's `configure` write `.rb-r91-honey-lease` in the leased `client` directory (`open('xb')`, the same 32 lowercase hexadecimal nonce followed by a single LF). `worldFolder` is the host's new `rb112-...` save folder, not a player save. No args means the probe is inert.
2. Expect `R91_HONEY_WORKBENCH_ARMED <nonce> <worldFolder>` at the **fresh title screen**. The probe refuses a pre-existing target save or request at that point, a redirected profile, the wrong staged JARs, or a non-stock host. Let the existing host open that one new private integrated survival world as usual.
3. At the chosen quiet boundary, remain in the same unpaused Overworld with a single player, empty inventory and cursor, no screen, normal crafting enabled (`doLimitedCrafting=false`), and quiet air within two blocks for the temporary table. No other phase may click, change the inventory, reload, or close the world during these ten attempts. Publish `.rb-r91-honey-request` in the **same** leased client directory with the same nonce + LF: write a fresh sibling file, close it, then rename to the absent request name. Do not pre-publish at title time. That activates this one-shot phase; it has a 60-second budget checked by client ticks. No second request, new world, or new instance is needed. On failure retain the scene and logs; the sidecar does not erase failed evidence or shut down the host.
4. Wait for `R91_HONEY_WORKBENCH_PHASE_PASS` or `R91_HONEY_WORKBENCH_FAILED`. On pass the host can proceed in the same world. On activation the sidecar creates a fresh `work/forge-validation/tmp/r91-honey-native-<nonce>/trace.json` evidence destination (no active-slot writes by the verifier). A refused gate before activation may only appear in JVM logs. When the combined run finishes, independently retain the real JVM log/private desktop exit, staged JAR hashes and designated save evidence as for other stock witnesses. The sidecar does not claim those lifecycle checks itself.

## Read-only check and isolated rebuild

Python 3.11+; existing compiler and mapped inputs only. No build task has been added to the repo. Each run of `build` requires a new directory within the same task scratch, isolating cwd, output, Java home and all JVM/Python temp work there. Input and compiler/remap logs accompany the [already built sidecar](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r91-honey-workbench-smoke/offline-final/rb-r91-honey-workbench-srg.jar). Its JAR contains only private QA classes, their expectation JSON, and a manifest; no recipes, datapacks, or production classes are registered by the sidecar.

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$script = "$repo/src/r91HoneyWorkbenchSmoke/offline.py"
python -I -S -B $script assets
python -I -S -B $script fixture-tests
# Optional: choose a fresh child within this same task scratch.
python -I -S -B $script build --out-dir "$v/tmp/r91-honey-workbench-smoke/recheck-01"
# Only after an actual authorized run, using the original staged sidecar, nonce and folder:
$probe = "$v/tmp/r91-honey-workbench-smoke/offline-final/rb-r91-honey-workbench-srg.jar"
python -I -S -B $script verify --probe $probe --run $nonce --world $worldFolder
```

`verify` checks the exact five registry rows, ten client/server before/after records, packet pairs, remainder slots, output delivery, and cleanup against the pinned inputs and caller's nonce/folder. `PHASE_TRACE_OK` means the actual trace has the expected phase evidence, not that the overall host run or any other R91 lane passed.
