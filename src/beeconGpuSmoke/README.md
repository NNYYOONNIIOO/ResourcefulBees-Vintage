# Beecon stock GPU witness: one half tank, west face

**Verified on the pinned Java 8u202 stock client, one release at a time.** This sidecar does not change the previous CPU verifier, production code, block/beam renderer, tint/blend, or any asset bytes. One loaded tile, one camera and one RGB readback per release; no modern client and no matrix.

## Run in the existing slot (main window only)

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$p = "$repo\src\beeconGpuSmoke"
python -B "$p\run-release.py" --validation-root $v --mode r54
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v\run\rb-active-instance")) { throw 'Review R54 evidence before continuing' }
python -B "$p\run-release.py" --validation-root $v --mode r55
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v\run\rb-active-instance")) { throw 'Review R55 evidence before comparing' }
python -B "$p\contract.py" --r54 "$v\receipts\beecon-gpu-ffd171-r54-west-8u202" --r55 "$v\receipts\beecon-gpu-ffd171-r55-west-8u202"
```

The runner resolves immutable `inputs/resourcefulbees-1.12.2-r54-6d7e8c9e.jar` and `inputs/resourcefulbees-1.12.2-r55-eebd8ae0.jar`, Forge 2859, and FFD **1.7.1 / 9983436**. Same Java 8 SRG sidecar in both runs: `inputs/rb-beecon-gpu-west-probe.jar`, SHA-256 `155ba193adce0077aec6e492c669e50fd260cc51963288dd8ee7ad839a15fe8a`. Defaults are `C:\Program Files\Java\jdk1.8.0_202\bin\java.exe` and `$HOME\.gradle` (`--java` accepts a different path to the same hashed executable; `--gradle-home` selects the existing cache); all game home/temp writes stay inside the normal `run/rb-active-instance`. The runner uses the existing stock cache preparation, slot helper and private desktop launcher, with no user input or second instance. Native phase matching takes at most about 10 seconds at normal 20 TPS after sync (up to 192 client ticks to see frame 16 then frame 0); world startup time is additional. Probe waits are bounded, private launcher cap is 420 seconds.

Per release expect `PASS BEEcon GPU WEST r54|r55` and `receipt.json` in the above evidence directory. `witness.json` is the probe's observation; `west.rgb` is **160×160 packed RGB, GL row order (bottom-up), unchanged**. `west.png` is only a lossless top-down view of those bytes. `atlas-phase00.rgba` and `atlas-phase16.rgba` are **16×16 raw RGBA** for the registered sprite. Keep full `client.log` and `desktop.txt` even on failure. The launcher accepts only a matching private PID/exit record; reclaim requires confirmed termination (or no launch) and the written receipt. No matching client result, FBO error, shader/renderer incompatibility, or unmatched marker is not a pass. Do not overwrite a failure; use a new `--receipt-name beecon-gpu-…` only for a main-authorized rerun, and point the comparator at that directory. Do not remove a retained slot until its owner confirms exit.

## Acceptance criteria

1. The actual integrated server places the registered `resourcefulbees:ender_beecon`, metadata `3` (no beam, sound, or water), in loaded air with no lower tank. Its stock capability must accept exactly **32000 mB of ordinary honey** into the 64000 mB tank. The actual client tile must receive the same half fill through normal synchronization. No client-side block/tank substitution.
2. During `RenderWorldLastEvent`, the sidecar uses the live blocks atlas; it waits once per client tick for raw uploaded phase **16** and then phase **0**, without forcing counters or uploading replacement pixels. It attaches level zero to an FBO for reads only. The production draw starts with texture binding `0`; the already registered `RenderBeecon` called via the vanilla `TileEntityRendererDispatcher` must bind the real atlas ID. Readback after the draw checks phase zero remained the same. Level 0 / nearest magnification are frozen for the fixture; a different configuration is rejected, not forced into parity.
3. The renderer draws the actual tile to a separate depth-backed FBO, with orthographic west camera (+Z to the right, +Y up), fixed `(32,48,64)` matte and ordinary back-face culling, with no block mesh/lightmap/fog. Only this isolated TESR uses the controlled camera; this is not the normal terrain-composited world screenshot. `glReadPixels` of **that color buffer** is the GPU witness. The atlas read is evidence of uploaded source/phase, not by itself a GPU sampling verdict. Driver identity must identify a hardware renderer, and match across releases.
4. The raw image must keep the same **7,938-pixel** west silhouette; the marker is GL pixel `(43,68)` (PNG pixel `(43,91)`). Measured at phase 0, the expected texel for R54 is `(12,13)` RGBA `(249,164,20,180)`; for R55 it is `(3,13)` RGBA `(246,153,9,180)`. With the same alpha and matte, the expected RGB is `(185,130,33)` versus `(183,122,25)` (driver rounding tolerance ±2 per channel; must reject the other mapping). These are the numeric expectations; the independently read RGB values are recorded below. The pair gate replays both receipts and can only print `PASS BEEcon GPU WEST A/B` after seeing distinct actual RGB, identical atlas phases, and identical west silhouette. This isolates the horizontal mirror change at the marker; it does not claim cross-version shading parity or live results for other faces, fluids, fill levels, mips, beam or interpolation phases.

## Offline evidence / rebuild

On the existing cache: Java 8 compile and SpecialSource 1.8.3 `--live` succeeded; `javap` showed server `func_152344_a` and `func_180501_a`, dispatcher `func_192854_a`, Forge `IFluidHandler.fill` and the native `GL11.glReadPixels` calls. Both `run-release.py … --preflight-only` invocations passed without reserving a slot or starting a game JVM. Four contract self-tests check numerical/index, exit and Java identity gates, not GPU behavior.

If the sidecar does not already exist, `python -B "$p\build-probe.py" --validation-root $v` compiles with the existing Java 8/Forge/TSRG caches, no Gradle. It publishes just the sidecar in `inputs`, cleans one bounded `$v\tmp\rb-beecon-gpu-build-*` workspace, and refuses to overwrite the pinned sidecar. Compare the printed SHA to the one above before either run. No system temp, cloned checkout, or shared build is needed.

## Main window stock A/B result

Both pinned Java `1.8.0_202` clients (same executable SHA `c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47`) saved and exited `0`. The comparator re-read both archives and their untouched GL bytes on the same RTX 4060 Laptop driver. The native live-atlas phase 0 and phase 16 reads were byte-identical across releases. In both runs the production TESR bound the atlas, the integrated server and client tile both held `32000 / 64000 mB`, and the entire `7938`-pixel silhouette was unchanged. Exactly `3916` RGB pixels changed. At GL `(43,68)`, R54 actually read `[185,130,33]` and R55 `[183,122,25]`, each matching the declared alternative texel exactly.

| Release | Receipt SHA-256 | Packed GL `west.rgb` SHA-256 |
| --- | --- | --- |
| [R54](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/beecon-gpu-ffd171-r54-west-8u202/receipt.json) | `20e0790a5bace153a4575db67d1337c4670c7a24e0b8ab0028a90a93e60040d5` | `b7156005105fcce9838c838aa8d584ed1cf3466de8adb0041624c15221bdcd3b` |
| [R55](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/beecon-gpu-ffd171-r55-west-8u202/receipt.json) | `33d380bf6b1a4b240630e5ca54dba72315f6b5d60c4e7f0d830fa19a8d1ff679` | `f9e621bfd3900264b0e9b939f8533f6520b70dbf626ea2dc2a98a990d562589a` |

The earlier directories without `-8u202` are unmodified exploratory archives from the other installed Java 8 build (8u504), not release-acceptance inputs; the current preflight and comparator reject it. All four serial processes exited before their slots were reclaimed. The formal GPU result is one controlled west-face draw per pinned Forge build; it does not assert overlay/terrain composition, per-frame interpolation, or full client parity against 26.3.
