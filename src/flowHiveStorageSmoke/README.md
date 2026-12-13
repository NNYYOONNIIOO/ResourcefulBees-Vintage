# Native FFD bee / Flow Hive Anvil persistence (Forge 1.12.2)

This is a headless release-side probe for a real `WorldServer`. The 1.12 counterpart to the Flow Hive's occupant storage is the `TileBeeHouse` / `ApiaryOccupant` `Bees` record and the `TileFlowHive` `Nectar` tank. This is not a test of the 26.3 save format. The previous `agent-flowhive-reload-9963505` logs covered recipe codecs, build and tests, not an Anvil save/spawn across JVMs. The later `ffd17-flowhive-journey-dev-20261203-152506` client passed same-session entry, release and reentry; this probe does not run discovery scenarios again.

| JVM | Assertions |
| --- | --- |
| `write` | First verify the exact holder release/pulse order below. Then spawn a registered, AI-enabled, nectar-bearing FFD bee near its assigned Flow Hive. Let the living update admit it. With 123 ticks elapsed (177 remaining), one native UUID is stored, no live copy exists and the tank is empty. Save and flush Anvil. |
| `deliver` | Load that `level.dat` and region, without placing a block, recreating the occupant, or filling the tank. Assert restored UUID, nectar and timer. At 299 ticks the bee is still stored and the tank empty. At 300, exactly one live native bee with the same UUID and no nectar emerges; the stock recipe delivers 250 mB of the exact registered Forge `resourcefulbees_honey` fluid (recipe ID `resourcefulbees:honey_fluid_source`). The same bee reenters without nectar. At 41 ticks into its second occupation, save and flush again. |
| `verify` | Another JVM restores the same dry occupant with 259 ticks remaining and the same 250 mB. At 299 ticks still no live copy; when it emerges at 300, the UUID still matches and the tank remains 250 mB (no second delivery). |

A separate text oracle is only used for UUID, JVM and world-time comparisons. The state that Minecraft loads is the actual Anvil world. All ticks drive the world, not manual calls to hive `update()`, entry methods, or release/nectar methods. This tests successful saves and clean exits, not interruption or crash-atomicity during saving, other bee types, or every recipe override.

## Release and nearby-hive pulse on the same tick

Fixed 26.3 `BeeHolderBlockEntity#serverTick` checks occupants (including a possible release) and the work sound before its first 81st-tick hive-range pulse. This is the base tick for Apiaries and Flow Hives. A tiered nest has its own earlier pulse and is not changed here. The old `TileBeeHouse` instead pulsed before release, so a bee emerging exactly then missed the pulse even though it arrived inside the search range that tick.

The writer preloads separate Apiary and Flow Hive lanes. Both dry registered Coal Bees have a fixture occupation deadline of 81 ticks; production owns the actual release. An independent empty Flow Hive has a living bee already nearby. Normal world ticks leave both bees stored and the empty control unflagged up to tick 80; tick 81 must release both same UUIDs in their own lanes, with both flagged, and still pulse around the empty hive. The fixture then removes those two blocks, their control, and the test bees before starting the native FFD save matrix. No 26.3 JVM capture for this pulse; ordering comes from the fixed source.

## Build and run (Windows, Java 8)

From the repository root, add `-I src/flowHiveStorageSmoke/build.init.gradle reobfFlowHiveStorageProbeJar` to the shared offline `verifyFfdMapping build` command. It builds a probe-only SRG JAR without changing the release JAR or configuring a run task. Use only the original FFD 1.7.1 `9983436` input and the already-cached Forge `14.23.5.2859` server files.

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$b = "$v/port-build/build"
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$java = 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe'
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
python -B src/flowHiveStorageSmoke/run-release.py --java $java --gradle-home "$env:USERPROFILE/.gradle" `
    --port-jar "$b/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$b/flowhive-storage-smoke/flowhive-storage-probe.jar" `
    --ffd-jar $ffd --scratch "$v/run" --receipt-name flow-hive-ffd171-pulse-check.json
```

Use a new receipt basename for each run. The writer and both cold readers run serially in the **same** `run/rb-active-instance` world. The probe target is not `DedicatedServer.init()` or standard Forge `runServer`; it creates neither `eula.txt` nor `server.properties`, and listens on no socket. The separate probe JAR is not a mod and is not packaged into the release. After the last attempted JVM exits and the receipt has been published into `receipts`, the shared slot is reclaimed; it is retained if exit or publication cannot be confirmed. `--write-only` is for an optional historical negative and cannot pass the full matrix.

## Evidence

- The earlier native-only fixture passed on the SRG release from `4a51a0ade3ecd2e762de7b9c71dc575034143d46`: all three JVMs exited 0 with the same UUID, and releases added 250 mB and 0 mB, respectively. This is historical evidence, not a substitute for the current pin.
- **R13 negative, official FFD 1.7.1:** the real writer reached both releases, but failed `Pulse ran before release: flow=false apiary=false` (exit 1, child exit confirmed). The tick-80 and empty-holder controls passed. `flow-hive-ffd171-r13-pulse-negative.json` SHA-256 `2cb761e5086945427f2e8cdcb47f1c47bca47b913e19368ece11c4f208c931d1`.
- **R14, official FFD 1.7.1:** same fixture source after the production fix. Both releases and the empty-holder control passed at tick 81. The wet FFD bee was saved at 123 ticks, cold-reopened, released at 300 (not 299), and delivered 250 mB. That same UUID returned dry, was saved at 41 ticks, cold-reopened again, and its next release added 0 mB. The three JVMs exited `0/0/0`, with no EULA or default server properties, and the slot was reclaimed. `flow-hive-ffd171-r14-pulse-and-anvil.json` SHA-256 `2b92d010e7507d7f47b178158e913b37a36939518da50d3f1ebf267edb5b6c5f`.
- Mixed R14 release SHA-256 `fa8e46ba2b905b586dcd200b4502ef1ae62f890b8139ab099901d2c156181296`. Probe SHA-256 was `a4d90f473e98fc9b23c2d28ee0e3e1e9abb6301460eed83b1394e0a08ffee922` in R13 and `49a11a6dd9aa45c32fb753ddc2123405c009c6634afe125a0e8a59af615facf3` after the R14 rebuild; these are not byte-identical probe JARs. The separate R14 mapped JUnit run reported one failure in an unrelated new loose-spawn fixture; do not infer a green full Gradle build from this runtime receipt.
