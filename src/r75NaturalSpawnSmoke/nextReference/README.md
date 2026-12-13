# 26.3 native next-frame terrain scout

**Build/offline validation only.** This is the diagnostic payload for `s01-reference` / `s02-reference`, not a launcher, player observer, or receipt writer. Read `../NEXT_FRAME.md` for the frozen order, single-slot rule, and 300-second limit. The default `next` and the independent `bootstrap-followup` require **different** probe JARs and registrations.

## Host handoff ABI

- Stage the **unchanged bytes** emitted by `next_frame.py request` as `request.json` under the actual Minecraft `--gameDir` (the canonical host uses `rb-active-instance/game`), not next to `java.args`. Pass JVM properties **before the Java main class**: `-Drb.r75.next.requestSha=<lowercase SHA-256 of those bytes>` and `-Drb.r75.next.run=<canonical lowercase UUID>`. No other scout properties, env sentinels or stamp files. No `--quickPlay*` arguments or old `rb26.multiTerrain.*` properties. Do not pre-create a save; `saves` must be absent or empty.
- Stage exactly the pinned `game/mods/rb-r75-next-reference.jar`. Its diagnostic mod ID is `rb_r75_next_reference`, version `1.0.0`. Remove the old scout/observer from this lane's mod inputs; use the audited `source-rebuild-26.3` preflight unchanged for the other sources. The payload waits for the real TitleScreen with no overlay and calls Minecraft's `createFreshLevel`; the exact directory/name comes from `request.scout_save`, not the run UUID. Shutdown is requested through `Minecraft.stop()` after the pre-init capture or a probe failure. Exit 0 alone is never acceptance.
- Raw output in `--gameDir`: `terrain.json`, `source.json`, and extra `runtime.json`. The two `RB_R75_NEXT_SCOUT` lines go to real process stdout, both with `ProcessHandle.current().pid()`. `COMPLETE` is only printed after all three raw files have been created and flushed. Archive the unmodified merged stdout/stderr as `jvm.log`. Do not add `runtime.json` to the strict common receipt `files_sha256`; archive and bind it in the host's independent audit.
- Extra `runtime.json` schema: `rb-r75-natural-next-frame/reference-runtime/v1`, keys `schema,request_sha256,run_id,pid,terrain_sha256,source_sha256,active_mods,code_sources,seed_readback,reader_counts`. `code_sources` keys: `rb_classes,rb_resources,patched,neoforge,olympus,probe`; `seed_readback` keys `level,options` are decimal strings; `reader_counts` keys `centers,columns` are integer native call counts. Compare those actual paths to the independently pinned source-rebuild preflight, including the exact exploded RB classes/resources versus fixed RB JAR. The NeoForge creature census, ticks after capture, process exit and save auditing are outside the payload's proof.

## Build and verified scope

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$build = "$repo\src\r75NaturalSpawnSmoke\nextReference\build.py"
$old = "$v\tools\rb-r75-next-reference.jar"
$new = "$v\inputs\r75-bootstrap-followup\rb-r75-next-reference.jar"
python -B $build --wire-fixture                            # default next; no export
python -B $build --frame bootstrap-followup --wire-fixture # new frame; no export
# First export only, with the canonical parent directory already present:
# python -B $build --frame bootstrap-followup --wire-fixture --jar-out $new
Get-FileHash -Algorithm SHA256 -LiteralPath $old, $new
```

| Frame | Embedded frame SHA-256 | Exported probe JAR SHA-256 |
| --- | --- | --- |
| `next` | `24d87f3ffa64453b2412c0a4b34222d0af8622e8e876419868f6bf72de6d806e` | `e0c55d5c40dc5743d03fbfa93e97f4d170ab835a2c312b0c5466e11a7a7b31b6` |
| `bootstrap-followup` | `00bf338f0ce06e120e0f6f2a1a7593a284b263983a8be8b7ab92001b3176a711` | `bb828c5f163cf680f90d91c4df25fda19530d00da3259b5499af8a5a8421717c` |

- Compile against the same audited Windows JDK 25 / `source-rebuild-26.3` classpath and official client cache. The builder does not launch Minecraft, stage the slot, download, or use Gradle. It removes only its own verified build scratch under `forge-validation/tmp/r75-bootstrap-reference`. Each frame's export path is fixed and exclusive; the default build reproduced the old JAR byte for byte without writing it.
- The builder verifies the canonical frame bytes and resolves a **single** Java frame SHA at compile time. At runtime the request hash, the embedded frame bytes and the request's registered whole-JAR pin must all match. The two packaged JARs differ only in `NextFrameRequest.class` and the embedded `META-INF/rb-r75-next-frame.json`. The original pinned 26.3 `NativeTerrain` and `NativeTerrain$ColumnView` class bytes are reused unchanged via the old `terrainMultiFrame/reference` helper. The reader uses `getBaseColumn` and the native zoomed biome sampler; it does not request or populate chunks.
- `--wire-fixture` runs with no engine or mod dependency on the isolated fixture JVM classpath. For each frame it uses both real `next_frame.py request` CLI byte sequences with synthetic pins, rejects the other frame's request/embedded bytes and malformed wire variants, and cold-replays synthetic first-match and 24-candidate exhaustion through Python. This is not live terrain evidence.
- At runtime the adapter checks the exact Save/Overworld Normal generator and both native seed values, the pre-init boundary on both sides of the scan, and hashes the actual loaded JAR paths. It also compares the actual two NeoForge RB content roots, byte-for-byte, with the separately pinned build JAR; the host still checks the baseline independently. No Minecraft was launched for this handoff. Actual code origins, pre-init lifecycle, uninterrupted native prefix, process exit, and save scope remain to be validated in the managed single slot.
