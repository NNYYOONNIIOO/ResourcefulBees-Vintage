# R94/R93 — native first-person honey overlay visual smoke

This opt-in **stock Forge SRG sidecar**, not a production mod, exercises the overlay from [R93](../../docs/R93_HONEY_SCREEN_OVERLAY.md) in a real private Forge 2859 client. Use sealed **R94** first (the same overlay code/assets were shipped in R93); the probe accepts either sealed digest, but one launch is evidence only for the loaded release. Always use official FFD **1.7.1 / 9983436** and Java 8u202 x64. It does not call the Resourceful Bees renderer, change its code, load a second profile, use keyboard/mouse injection, or allocate its own FBO.

**Current status: offline build and contract verified; GPU acceptance pending.** No game/Gradle run, lease, test instance, or system-temp output was created by this work.

## Offline ready check

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = "$r/src/r94HoneyOverlayVisualSmoke"
$b = "$v/tmp/r94-honey-overlay-visual-build"
# Build only if the scratch build isn't already there. --rebuild reuses this one directory.
if (!(Test-Path -LiteralPath "$b/build.json")) { python -B "$s/build.py" }
$proof = Get-Content -Raw -LiteralPath "$b/build.json" | ConvertFrom-Json
python -B "$s/test_contract.py" -v
python -B "$s/verify.py" --check-only --probe $proof.probe --probe-sha256 $proof.probe_sha256 --release r94
```

`build.py` uses cached mapped Forge + SpecialSource, existing MCP→SRG mapping and the cached stock SRG archive; no Gradle invocation or dependency downloads. The built JAR [and receipt](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r94-honey-overlay-visual-build/build.json) are in that one scratch directory. The build resolves all **155 distinct Minecraft/Forge/LWJGL bytecode accesses** from the SRG probe and checks Java 8 ImageIO channel bytes against both verifiable PNG decodes. The sealed R93/R94 inputs passed `INPUTS_OK_NOT_GPU` with FFD 1.7.1. **14 offline contract tests** passed, including rejection of missing/double/wrong overlays, leaked texture binding, false surfacing or perspective changes, wrong source, water fall-through, and incomplete/tampered evidence. Synthetic examples stay in memory. Nothing in the offline commands certifies pixel output, loads Forge, or touches the live slot.

## Future real GPU run — existing host only

1. Wait for the [single-slot recovery procedure](../../docs/SINGLE_SLOT_RECOVERY.md) to report `CLEAR` and the main operator to authorize the use. Do **not** run against the retained R88 instance, force its removal, create a second instance, or use a normal player profile. Use the existing [R67 stock launch transport](../r67DataClient/run-release.py) and its private desktop, default **1024×768**, no resource pack or other sidecars/JEI. The transport retains its existing JVM watchdog. No new launcher is provided here.
2. In the **existing host invocation**, load this directory's `verify.py` with `runpy.run_path`. Use `inputs(probe_path, probe_sha256, 'r94')` for `(cache, pins, paths)`, `STAGED`, `configure`, and `switches` for its launch hooks. Keep the `receipt['run']` supplied by the caller (new 32 lowercase hexadecimal characters). The existing host and main operator own all lease, launch, save check, and cleanup. For clarity, these are the parameters to that invocation, **not a standalone runner**:

   ```python
   cache, pins, paths = overlay['inputs'](probe, frozen_probe_sha256, 'r94')
   stock['launch'](owned_root, cache, pins, paths, receipt,
                   staged=overlay['STAGED'], configure=overlay['configure'], switches=overlay['switches'])
   ```

   Hooks stage only the three named JARs and opt in via `.rb-r94-honey-overlay` + the nonce/profile JVM properties. The probe independently checks the actual loaded JARs, SRG host, version, nonce, a previously unused profile save directory, and bundled-only texture selection. It opens one fresh integrated creative/flight flat world `rb112-r94-honey-overlay` (seed `94051222`) **inside that client**. Creative flight holds the tick-eye height without fake client position, and is not spectator. The server places real blocks and moves the player with native packets; the client waits for the local session, synchronized two-cell column and pose for three ticks. The top source is metadata 0, uncovered, with its top at `Y + 8/9` for honey; both rise cases maintain the same source and feet below it. No input is required.
3. The probe records two consecutive before/after pairs per case through the following strict order. Height is the actual client tick eye relative to the top cell. Only the **hand items** are canceled at `RenderHandEvent` to exclude their pixels; Forge 2859's `ItemRenderer.renderOverlays` happens outside that condition. There is no cancel or replacement of any block/water/fire or HUD event. `RenderGameOverlayEvent.Pre(ALL)` reads the same stock game color attachment after the native overlay and before HUD; `Post(ALL)` must fire for each accepted frame. Per-case waits are bounded (20 s, plus initial join and final save timeouts).

   | Case | Eye / perspective | Required evidence |
   |---|---|---|
   | `dry` | Open dry cell, first person | Before/after bytes identical; no native fluid/fire/block event |
   | `water` | `+.72` in native water, first person | One Forge `WATER` overlay event and visibly changed pixels; positive control for the bracket |
   | `ordinary` | `+.72` in ordinary RB honey | Original ordinary PNG fallback, one matching low-alpha composite; no vanilla water event |
   | `ordinary-rise` | `+.95`, same ordinary cell | No quad, RGB identical despite lower body contact |
   | `custom` | `+.72` in stock custom rainbow honey | Original custom PNG, same native draw position, no vanilla water event |
   | `custom-third` | Same rainbow column/eye, rear third-person | No overlay within the bracket; don't compare different camera backgrounds |
   | `custom-return` | Back to first-person at the same eye/cell | Custom overlay visible again |
   | `custom-rise` | `+.95`, same rainbow cell | No quad, RGB identical |

4. Save and archive only after confirmed private JVM exit (`Private child exit: 0`), successful external `saved_world(profile, 'rb112-r94-honey-overlay')` check, and the original/staged JAR pins still matching. Leave the slot under the existing recovery procedure on failure or unconfirmed exit. Keep client/desktop logs and their hashes plus the nonce-bound evidence outside the slot. The probe writes `$v/tmp/r94-honey-overlay-live-<nonce>/trace.json` and **32 native 256×192 RGB crops**, about 4.5 MiB total, raw GL row order. It records the GL identity/attachment, client and server eye heights, registry blocks/level, native overlay event sequence, projection, frame IDs, per-frame asset/state and byte hashes. Normal completion records DIM0 save and detach.
5. Cold-check the real artifacts and optionally produce an unscaled contact sheet:

   ```powershell
   # $nonce comes from that main-operator launch. Use the original frozen build receipt.
   python -B "$s/verify.py" --probe $proof.probe --probe-sha256 $proof.probe_sha256 --run $nonce --release r94 --sheet
   ```

   Expected output: `BRACKETED_GPU_PIXELS_OK`. The sheet is before/after left/right, row order as above; it only flips GL row order. Verification reads the true pairs, checks exact zero writes for dry/rise/third-person, and compares positive deltas against the pinned PNG sampled with the stock projection, actual light, and one-pass blend. It ignores near-texel boundaries, tolerates small channel quantization, and must distinguish the other asset and no draw. Both honey passes and dry controls must preserve the default texture unit/binding. Known software renderers are rejected. This is a local GPU overlay verdict **only**, not a substitute for the launch/save receipts.

**Not signed by this smoke:** donor framebuffer equality, live resource-pack override/reload, hand-item pixels, fire-on-top rendering, HUD pixel identity, multiplayer, or all custom definitions. The post-HUD event proves order/continued execution, not the appearance of health/air bars. Test pack override separately rather than substituting a synthetic image or assuming the native pack cache was exercised here.
