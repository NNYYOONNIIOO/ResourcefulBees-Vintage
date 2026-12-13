# A-Pick-O: nested real player harvest on Forge 2859 SRG

Release-side witness for the three mapped red/green cases from `f95358a7` (`HiveBreakNestedHarvestTest`). It reuses the Bee Box standing-release probe's private server lifecycle and the existing Sculk headless classpath/launch/receipt helpers. It loads the port and FFD 1.7.1 (`9983436`) from separate `mods/` JARs; no client, dedicated `init()`, network listener, manual posting of harvest events, or direct call to a production harvest handler.

## Native entry and contract

The mapped JUnit fixture nests from a custom pickaxe's `Item#onBlockDestroyed`. In the release witness, a **registered vanilla diamond pick on its last use** supplies the native callback instead. The pinned Forge 2859 `PlayerInteractionManager#tryHarvestBlock` (`func_180237_b`) posts `BreakEvent`, copies the tool, and calls `ItemStack#onBlockDestroyed`. If the actual stack is now empty, it calls `ForgeEventFactory.onPlayerDestroyItem` with the pre-wear copy and main hand **before** `removeBlock` and `Block#harvestBlock`. The witness receives that `PlayerDestroyItemEvent` while the outer netherrack is still present, puts a normal level-I pick in the same survival player's main hand, and calls the same manager on the adjacent grass. It restores an empty hand on return. No probe-only registry entries or transformers are needed.

The observer runs at `HIGHEST` to cancel only the chosen neighbor break, and at `LOW` on real `HarvestDropsEvent` to verify air, source, player, loot and seed the following `LOWEST` production draw. It does not call production or mutate either drop list or drop chance. At the two actual break events, the picks must be X and I respectively. Rolls are `9` for the outer netherrack and `0`/`1` for the inner grass. The only intervention is the nested action, cancellation in the third lane, and deterministic RNG (as in the prior Hive Break probe).

| Lane | Neighbor result | Outer result on fixed release | Actual drops in spawn order |
| --- | --- | --- | --- |
| `neighbor-converts` | Tier-I grass nest; one neighbor durability | Tier-I netherrack nest | Dirt x1, netherrack x1 |
| `neighbor-misses` | Air; one neighbor durability | Tier-I netherrack nest | Dirt x1, netherrack x1 |
| `neighbor-canceled` | Unchanged grass; no durability used | Tier-I netherrack nest | Netherrack x1 only |

All three must trace `outer-break → destroy-item → neighbor-break → [neighbor-drops] → outer-drops`. Both drop events start with the source already removed, the outer tool really breaks, and the recorded event loot must equal the newly spawned `EntityItem` stacks including item, metadata and count. There is deliberately no packet, mouse, world tick, or standalone loot-query claim. This tests the red/green snapshot invariant via the last-use callback, not a repeat of the mapped custom tool's intact-durability assertion.

## Build and run on the sole slot

For the current build use the already compiled SRG probe shown below. To regenerate it later, append the following to the main window's existing pinned Java 8 Forge build, retaining its verified FFD init, Maven pin, and `-PportWorkDir`:

```powershell
-I "$r/src/hiveBreakSmoke/nested/run.init.gradle" hiveBreakNestedSrgProbeJar
```

The Gradle output is `$v/port-build/build/hive-break-nested-probe/srg/rb-hive-break-nested-probe.jar`. Either SRG JAR is separate from the distribution. Do not rebuild the already validated production release just to generate a probe. Wait for `$v/run/rb-active-instance` to be free. These are the R54 inputs verified by the standalone runner:

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$java = 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe'
$cache = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$env:USERPROFILE/.gradle" }
$port = "$v/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar"
$probe = "$v/tmp/rb-hive-break-nested-srg/rb-hive-break-nested-probe.jar"
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$expected = '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149'
$inputs = @('--java', $java, '--gradle-home', $cache, '--scratch', "$v/run",
            '--port-jar', $port, '--expected-port-sha256', $expected, '--probe-jar', $probe, '--ffd-jar', $ffd)
python -B "$r/src/hiveBreakSmoke/nested/run-release.py" @inputs --preflight-only
python -B "$r/src/hiveBreakSmoke/nested/run-release.py" @inputs --receipt-name hive-break-nested-ffd171-r54.json
```

If the R54 path has since been replaced, use the intended already validated SRG artifact and its independent published hash; do not replace the pin with a hash of an unknown file. For the optional red release control, point `--port-jar` and `--expected-port-sha256` to a known archived SRG release immediately before `f95358a7` (`895fba35f4439ddaad8b705a6490f09f679459a6`), use a new receipt name, and add `--expect-old`. It requires **air only at the three outer positions**, with identical trace, inner outcomes and drops. A red-control receipt with `observed: outer-snapshot-lost` is not a fixed pass. No new checkout, old binary, or runtime slot was created for the red control.

On exit the launcher writes the pinned hashes, input/phase identity, trace and drops to the named JSON in `$v/receipts`. A clean fixed pass must have `observed: independent-snapshots`, JVM exit zero, and all three rows. On a confirmed exit with a failed result it also keeps the full sibling `.forge.log`. It only reclaims its existing single slot after exit and receipt publication; unconfirmed exit or failed publication keeps the owned diagnostics. No system temporary directory is needed.

## Handoff validation

- Java 8u202 `javac` against cached Forge `snapshot_20171003-1.12`, then SpecialSource `1.8.3 --live` with cached `createMcpToSrg/output.tsrg` (no Gradle). `javap` on `NestedHiveBreakProbe$Trial` confirms both `func_180237_b` calls and `func_175623_d`, with no direct `HiveBreakHandler` call. The staged-to-run SRG probe hash is `95d4289198a1f2c4a49bca96ee732596c482790323887aadae51eb98aeb88ffa`.
- `python -B "$r/src/hiveBreakSmoke/nested/test_run.py"`: 3/3 offline contract tests (fixed vs old, missing/wrong event and loot evidence, and no slot/JVM for preflight). Actual `--preflight-only` on the R54 port, SRG probe and pinned Forge/FFD classpath passed with 25 cached JARs. This does not execute a game or count as a controlled runtime receipt.

## Main-window A/B on stock Forge SRG

Using the identical pinned sidecar `95d4289198a1f2c4a49bca96ee732596c482790323887aadae51eb98aeb88ffa` and official FFD 1.7.1, the earlier R50 release and R54 both finished with JVM exit `0`. The receipt verifier replayed all three lane witnesses for both runs. R50 leaves the outer block as air on conversion, miss, and cancellation; R54 leaves the outer Tier-I netherrack nest on all three. In both cases the inner result, the native event order, wear, and spawned loot match the corresponding lane above. A `PASS (pre-fix)` means the old bug was reproduced, not that R50 fixes it. No dedicated TCP or packet-input claim.

| Release | Receipt under `forge-validation/receipts` | Receipt SHA-256 |
| --- | --- | --- |
| R50, `fe8a512d…` | `hive-break-nested-ffd171-r50-control.json` | `8753c0875d48fb7716deab6296ed77f3d6196dd4d5ada5f46f81042694cc3c9d` |
| R54, `6d7e8c9e…` | `hive-break-nested-ffd171-r54.json` | `3e8d63181a33c831a9ddfac386dfa839d9d43a8fda4176e0b66017c4e3140c55` |
