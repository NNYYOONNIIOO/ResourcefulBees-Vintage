# Portable Bee Box: standing release after `/reload` (stock Forge SRG)

This standalone probe covers the existing portable Bee Box world-tag repair (`19cdbc6d`). It uses the real Forge 14.23.5.2859 server classes, production SRG release, and original FFD 1.7.1 file 9983436. It does not rerun the Hive Break enchantment probe, sneaking, creative, or other storage features.

## Build and run

Append to the current pinned Java 8 release build (keep the same verified Maven init and `-PportWorkDir`):

```powershell
-I src/hiveBreakSmoke/beebox/run.init.gradle beeBoxReleaseSrgProbeJar
```

The witness is separate from the distribution: `<portWorkDir>/build/bee-box-release-probe/srg/rb-bee-box-release-probe.jar`. Run from the checkout when the existing `run/rb-active-instance` slot is free:

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$java = 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe'
$port = "$v\port-build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar"
$probe = "$v\port-build\build\bee-box-release-probe\srg\rb-bee-box-release-probe.jar"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$sha = (Get-FileHash -LiteralPath $port -Algorithm SHA256).Hash
python -B src/hiveBreakSmoke/beebox/run-release.py --java $java `
    --gradle-home "$env:USERPROFILE\.gradle" --scratch "$v\run" `
    --port-jar $port --expected-port-sha256 $sha --probe-jar $probe --ffd-jar $ffd `
    --receipt-name bee-box-release-ffd171-first.json
```

For the optional binary negative control, reuse the **same** probe and inputs except `--port-jar` and its `--expected-port-sha256`. Use a known archived pre-`19cdbc6d` SRG port, append `--expect-old`, and use a different receipt name. In that mode the witness must reproduce the original **extra Coal release in both restricted boxes** even though the real reload publishes exactly the FFD member. `passed: true` with `observed: pre-fix-coal-leak` means the negative control reproduced the bug, not that the old port satisfies the fixed contract. A default-mode run on an old JAR fails on the extra UUID, not on an intentionally canceled reload.

The runner uses the shared headless stock classpath/launch helpers and the existing sole slot. Java home/temp for the fixture are inside that slot; it does not download artifacts, use a normal dedicated server profile, or open a network listener. The runner keeps the durable JSON receipt in `receipts/`, with the input hashes, exact captured/released UUIDs, item drops, command outcomes, and a bounded Forge log tail. A launched slot is reclaimed only after Java has exited and that evidence is published; unconfirmed JVM exit or failed publication retains it.

## Required evidence

Six real registered box Tiles are populated **before** the first reload. Each uses production `TileBeeBox.storeBee` to capture one registered FFD bee and one Coal Bee, with the original UUID read back from stored NBT. The originals are never added to the world, so they cannot cause a false positive or trigger duplicate-UUID rejection. This seeds occupancy, not release or loot. The server player stands in survival with drops enabled; `PlayerInteractionManager.tryHarvestBlock` must remove the block and Tile. Entity and item evidence comes from the actual `WorldServer` after each break.

| Phase | Tag and expected production releases from each box |
| --- | --- |
| Default | Default tag contains both registered bee IDs; both original UUIDs join the world. |
| Restricted | Write `data/minecraft/tags/entity_type/beehive_inhabitors.json` to a world datapack with `{"replace":true,"values":["minecraft:bee"]}`. The stock `/reload` command dispatched through the server command manager succeeds, and the resulting set is exactly `farmers_future_delight:bee`. Both box types release only their captured FFD UUID; the Coal UUID never appears in the world. |
| Restored | Remove that fixture tag file and dispatch `/reload` again. The complete default tag returns, and both original UUIDs from each as-yet-unbroken box join the world. This does not attempt to recover a bee from a box already destroyed. |

In every phase, a standing ordinary box drops exactly one untagged empty `resourcefulbees:bee_box`; the standing temporary box drops no items. This is the real harvest path in a loaded flat world, not a click/packet or save/reopen test. No weather/AI/timing claim follows from it. The prior isolated reload/NBT regression remains in `docs/BEE_BOX_RELEASE_1_12_2.md`.

Before handoff, the probe was compiled with Java 8 and remapped using the current `createMcpToSrg` output and mapped FFD 9983436 cache; the runner's SRG/pin preflight and its receipt checks for wrong UUID, wrong drop, missing reload, stale ID and old-vs-fixed shape were exercised offline. No Forge run or shared Gradle build was performed for this handoff.
