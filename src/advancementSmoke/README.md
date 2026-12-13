# Resourceful Bees gameplay advancements — headless SRG smoke

Uses the release mod's advancement definitions, ordinary survival `EntityPlayerMP`, and `ContainerPlayer` slot detection. It never calls a criterion trigger, grants progress, or supplies mock registry entries. Bees and item inputs are controlled by the fixture; this tests inventory-to-progress, not natural acquisition. Each phase uses the real Forge logical SERVER thread group. Native recipe rewards can send packets through each player's `NetworkManager` and Forge dispatcher on an in-memory Netty channel; no client, network login, or normal dedicated server initialization is involved.

- **Write JVM:** eight separate UUIDs keep one-shot criteria independent. Empty jars grant `bee_jar` but not `collect_bee`. Capturing FFD's bee, Kitten and Oreo via the actual interaction awards `collect_bee` and only the correct dev challenge (single jar for Kitten, a two-jar stack for Oreo). An unregistered occupant is a negative control. The normal bee box does not grant Lost and Found. FFD `bee_nest` and `beehive`, and Resourceful Bees oak tiers 1 and 4, each grant `obtain_bee_nest` on a fresh player; a log and the flow hive do not. The native `PlayerList` saves the player inventory and advancement files.
- **Cold read JVM:** the same eight UUIDs reopen the saved world with a new `PlayerList`. Before loading inventory or attaching container listeners, require the exact completed and incomplete criteria. Then read the native player NBT and verify the relevant items, captured species and bee UUIDs. The two snapshots must match, including original criterion timestamps (vanilla's second precision). Only after these checks, the waiting player's live listener must grant `collect_bee` for a valid type-only jar without granting either dev challenge.

This does not rerun the existing FFD honeycomb or honey-glass recipe-book witnesses, grant the Lost Bee Box, or claim equivalent 26.3 and 1.12 trigger timing or GUI behavior. See [advancement parity](../../docs/ADVANCEMENTS_1_12_2.md).

## R19 runtime evidence

[Held receipt](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/advancement-ffd171-r19.json), SHA-256 `cba3d5dab05be75976f76a1e981974eeedf72b6a70fc460bf8b3d15241504f73`. The reobfuscated R15 release SHA-256 is `4e99c05f626c23d150d7857f84a9a1360f14313ebc604fcf0cbbaabfd4038715` and the R19 SRG probe is `e46392833fde876d53f91ab7e7b8d24e867e20d5bc9aaa5b504cc2ba235375bc`. Both logical SERVER JVMs exited `0`; all eight snapshots matched, and the waiting player's cold-read inventory trigger passed. The slot was reclaimed after the receipt was written.

R17 failed when a native recipe reward tried to use a missing fixture channel. R19 attaches a real Netty `EmbeddedChannel` and Forge `NetworkDispatcher` to each player's `NetworkManager`, using the unmodified advancement, recipe reward, and `PlayerList` paths. Seven offline runner checks passed.

## Run on the shared release slot

Append `-I src/advancementSmoke/build.init.gradle advancementSrgProbeJar` to the existing offline Java 8 release build with the pinned Maven mirror and the usual `-PportWorkDir`. The witness JAR is separate; do not enable `-PcoalSmoke` or replace the reobfuscated port JAR with mapped classes. No additional dependency is needed.

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
python -B src/advancementSmoke/run-release.py `
    --java 'D:\java8\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
    --port-jar "$v\port-build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$v\port-build\build\advancement-probe\srg\rb-advancement-probe.jar" `
    --ffd-jar "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar" `
    --scratch "$v\run" --receipt-name advancement-ffd171-baseline.json
```

Wait for `run/rb-active-instance` to be free and give each run a new receipt name. The runner uses Sculk's stock 1.12.2/Forge 2859 classpath and original FFD 1.7.1 file `9983436`. Both JVMs use the same single slot, installed JARs and world; the second starts only after the first exits successfully. The receipt records both phase exits, per-player proof, and pinned input hashes; on failure with confirmed child exits, complete phase logs are published as `<receipt-stem>.<phase>.failed.log` before discarding the slot. Runner-only checks: `python -B src/advancementSmoke/test_run.py` (no JVMs or filesystem fixtures).
