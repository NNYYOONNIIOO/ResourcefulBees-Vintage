# Wet Sculk vein and Anvil reopen on Forge 1.12.2

The release probe uses dedicated-side FML `14.23.5.2859`, the reobfuscated port and the original **FFD 1.7.1 file `9983436`**. It creates a real `WorldServer` and writes Anvil chunks without running normal dedicated-server startup, opening a game socket, or creating an EULA file.

## Run the write and reopen pair

Use the shared validation build and the [fixed inputs and Gradle flags](../../docs/SCULK_SMOKE.md#主窗口运行入口). Add `-I src/sculkSmoke/anvil.init.gradle` and build `sculkAnvilSrgProbeJar`. The release runner opens two successive JVMs with the same private world and the same candidate, then saves one receipt and recycles the shared slot.

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
python -B src/sculkSmoke/run-release.py --wet-anvil `
    --java 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
    --ffd-jar $ffd --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$b\sculk-anvil-probe\srg\rb-sculk-anvil-probe.jar" `
    --scratch "$v\run" --receipt-name sculk-wet-anvil-ffd171-recheck.json
```

The writer waits for the production goal to complete natural pollination under a controlled dry hover over obsidian. No nectar, cursor or vein is injected. A native FFD vein with five faces replaces the level-0 water and retains it. `WorldServer.saveAllChunks` writes the bee and its live cursor and flushes the region. A sidecar records the writer identity, bee UUID and expected cursor for the reader's assertions.

The second JVM reads `level.dat` and the existing Anvil region, finds the same UUID and compares `Pos`, `Charge`, `Faces`, `Delay` and `Life` before the first entity tick. The first tick consumes only the saved delay. Ordinary support removal prunes the wet faces and restores vanilla water at level **0** once the last face is lost. The receipt requires both JVMs to exit with code 0 and includes the two sets of observations.

On December 7, 2026 the pinned release completed pollination on entity tick **832**. The cold reader recovered face mask **61**, charge **2**, life **1**, delay **1**, the exact cursor position and the same bee UUID. It then consumed the delay and restored source water. See the [receipt hash and retry details](../../docs/SCULK_SMOKE.md#ffd-171-湿态生长和跨进程重开). A historical mapped 1.7.0 run also reopened a snapshot written with the old native cursor, recorded in [SCULK_1_12_2.md](../../docs/SCULK_1_12_2.md#复查与验收). This fixture isolates the basin and hover; free-flight and client rendering have separate probes.
