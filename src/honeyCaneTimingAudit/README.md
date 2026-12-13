# Honey-supported cane: scoped survival timing

The Forge port now delays the survival check **only when cane has lost support from the mod's opt-in honey**. Ordinary water/frosted-ice cane keeps the native 1.12.2 rule. This is an interaction with Resourceful Bees' own liquid, not a backport of the 26.3 vanilla cane block or fluid rules. No vanilla assets, registry entries, or FFD fluidlogging changes are involved.

## Reproduce

Windows; no GUI, EULA, published server, or normal dedicated init. Use fresh scratch outside all Git repos and don't modify the original inputs. From the root of the cane checkout, with the already verified e273b93 reference checkout and ModDev build:

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
$scratch = "$work/honey-cane-timing-repro"
New-Item -ItemType Directory -Path $scratch
python -B .\src\honeyCaneTimingAudit\run_neo.py --reference "$work/rb26-can-hydrate-cane-reference" `
  --baseline "$work/agent-rb26-baseline" --java-home 'D:/java25' --work-root $scratch
```

The runner reads the launcher, config fixtures and hash-checked runtime bootstrap from exact Git commit `e273b930a624ee33425b8b201236b15ae3f3ebae`, without writing to that checkout. It compiles this audit's test and runs fixed Minecraft 26.3 / NeoForge `26.3.0.46-beta` / RB `2.0.1-alpha.1`. The resulting `verified-results.json` names the game log and `cane-timing-evidence.txt`. `pinned-artifacts.json` records the checked files.

### Current mapped Forge timing probe

Use Forge `14.23.5.2859` and official FFD **1.7.1 / 9983436**. Follow the
[existing honey-cane launcher](../honeyCaneSmoke/README.md#run-the-probe),
including its pinned Gradle inputs and the operator's single-slot check. After
setting up `@common` as shown there, run the default `WATER` mode:

```powershell
.\gradlew.bat @common -PhoneyCaneTimingAudit honeyCaneSmoke
```

After archiving the first result and freeing the same slot, run `ALL_FLUIDS`:

```powershell
if (Test-Path -LiteralPath $slot) { throw "Validation slot is not empty: $slot" }
.\gradlew.bat @common -PhoneyCaneTimingAudit -PhoneyCaneFfdAllFluids honeyCaneSmoke
```

Each run must exit zero and report `PASS RB112 HONEY CANE TIMING:` in
`$slot/run/server/honey-cane-timing-result.txt`. These are mapped timing commands,
not the stock SRG or write/reopen runs recorded below.

### Historical Forge commands (FFD 1.7.0 / 9963505)

These commands record the original mapped and stock SRG inputs. Do not use
them as current instructions or treat their results as 1.7.1 evidence.

For Forge `14.23.5.2859` and FFD `9963505`, seed a private Gradle 4.9 cache first (for this offline run, copy the `caches`, `native` and `wrapper` directories from the previously verified Gradle home to `$scratch/gradle-home`). The timing mode uses the existing Forge smoke launcher and the **production** core plugin, with only its boot/test classes on the probe classpath. Run each in an unused scratch directory:

```powershell
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$scratch/gradle-home"
$env:JAVA_OPTS = '-Xmx1536m'
$env:JAVA_TOOL_OPTIONS = '-Dnet.minecraftforge.gradle.test_certs=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'
$common = @('--offline', '--no-daemon', '--console=plain', '--max-workers', '2',
    '--project-cache-dir', "$scratch/project-cache", '-Dorg.gradle.jvmargs=',
    '-I', "$work/ffd-9963505-input/use-verified-ffd.init.gradle", '-I', 'src/honeyCaneSmoke/run.init.gradle')
.\gradlew.bat @common "-PportWorkDir=$scratch/forge-water" -PhoneyCaneTimingAudit honeyCaneSmoke
.\gradlew.bat @common "-PportWorkDir=$scratch/forge-all-fluids" -PhoneyCaneTimingAudit -PhoneyCaneFfdAllFluids honeyCaneSmoke
```

`forge-water` uses FFD defaults (waterlogging `AUTO`, scope `WATER`, no competing fluidlogging mod). `forge-all-fluids` writes only its own scratch config (`ENABLED`/`ALL_FLUIDS`) before startup. Read `run/server/honey-cane-timing-result.txt` in each. For the pre-existing gameplay regression run `honeyCaneSmoke` without timing properties and repeat in another scratch dir with `-PhoneyCaneSmokeBaseline`.

To verify the actual SRG artifact rather than the mapped development launcher, use a local, unmodified Forge 2859 installation with the pinned vanilla server JAR and libraries:

```powershell
.\gradlew.bat @common "-PportWorkDir=$scratch/forge-release" -PhoneyCaneTimingAudit -PhoneyCaneRelease `
    build verifyFfdMapping reobfHoneyCaneProbeJar
if ($LASTEXITCODE) { throw 'Forge release build failed' }
$build = "$scratch/forge-release/build"
python -B src/honeyCaneTimingAudit/run-release.py --java "$env:JAVA_HOME/bin/java.exe" `
    --forge-install "$work/forge-production" --ffd-jar "$work/ffd-9963505-input/official-9963505.jar" `
    --port-jar "$build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$build/honey-cane-smoke/honey-cane-probe.jar" --scratch "$scratch/srg"
```

`verified-results.json` ties all five processes to the exact release/test inputs. The probe JAR stays on the launcher classpath; never install it in `mods/`.

## Timing results and sources

The probes separate diagonal liquid removal from a direct, face-adjacent update. `randomTickSpeed`/`random_tick_speed` is zero; the growth witnesses explicitly invoke the native random callback. This is not a measurement of natural growth rates.

| Transition | Fixed 26.3 | Forge 2859 with formerly honey-only cane |
|---|---|---|
| Remove the soil-side liquid but send no direct update | Cane no longer has support, but stays for eight observed ticks and has no scheduled survival check | Same on the tested plots |
| Unsupported root receives a direct update at `T` | Root remains through `T`, drops at `T+1`, and stem above drops at `T+2` | Same; two stems give exactly two reed drops |
| Restore flowing honey or water before the check | Root stays at its existing age; refilling after removal does not revive it | Same; replacing the honey with water does not make the next ordinary water loss deferred |
| Invoke random growth on an unsupported root | Age 14 advances to 15; at age 15 a top grows and the resulting direct update queues survival for `T+1` | Same; height capped at three, blocked top does not grow; survival itself never grows cane |
| Quiescent chunk, canceled placement, or same-position replacement | Reference clocks apply to a single existing stem | Forge's cross-chunk probes wait for loaded support without force-loading; canceled speculative writes preserve provenance; replacement does not inherit the old check |

The former Forge hook only supplied the honey predicate. It dropped unsupported cane immediately on a direct update, and the legacy `BlockReed.updateTick` combines survival with growth. Calling `scheduleUpdate(root, Blocks.REEDS, 1)` still invokes this combined callback; the negative-control test rescues an age-15 root before it fires and sees an unwanted top and age reset. Water, frost, water-grown replacements at the same position, and mixed plots whose last remaining donor was water still use the native Forge rule. The unnotified honey and vanilla-control plots intentionally have indistinguishable current block states.

Read-only source trail:

- Fixed NeoForge patched sources: `D:/codex/2026-12-01/qi-wa/work/agent-rb26-baseline/source/build/moddev/artifacts/minecraft-patched-26.3.0.46-beta-sources.jar` (SHA-256 `1fe1005dbef9879ba82531c09f12d7297af784808c78188c4755572081df3b31`), entry `net/minecraft/world/level/block/SugarCaneBlock.java`: `tick` 36–40, `randomTick` 43–63, `updateShape` 67–82, `canSurvive` 85–107. `ServerLevel.java:403–414` advances time and runs the block tick queue. RB's `D:/GitHub/ResourcefulBees-26.3/src/main/java/com/teamresourceful/resourcefulbees/common/fluids/CustomHoneyFluidType.java:14` supplies `canHydrate` independently of timing; the vanilla side predicate also checks the fluid and frosted-ice tags.
- Fixed Forge mapped sources: `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-cane-timing-20261203/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12/forge-1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12-sources.jar` (SHA-256 `563e6bc58e69a6e6b638b51557e9c64c2287ca8507205365044b8569ec8dd0b5`), entries `net/minecraft/block/BlockReed.java:41–74, 76–130` and `Block.java:506–509`; `net/minecraft/world/WorldServer.java:222–225, 476, 737` (scheduled vs random dispatch). `World.java:318–381, 487–497` writes before notifying; `NeighborNotifyEvent` has the notifying cell's *current* state, not the overwritten support state or a history for a subsequently notified cane. The block/type argument to `neighborChanged` belongs to the **direct** notification, not an earlier diagonal liquid removal. `net/minecraft/world/chunk/Chunk.java:567` calls `breakBlock` for an old block type, but that hook alone misses loss via soil/substitution and cannot validate commit/rollback or later native support.

## Implemented boundary

- Observe committed writes before neighbor notification, including quiet writes and accepted Forge snapshots. Canceled snapshots do not change history. Track only exposed opt-in honey next to native eligible soil, with enough donor information to keep vanilla water or frost from inheriting honey's grace period. Clearing and replanting starts a new root incarnation.
- On a direct notification, queue a **survival-only** next-world-tick check. Due checks revisit the current state/support, wait for required loaded chunks, and cascade only from an already-qualified stem. History and deadlines round-trip through per-dimension `WorldSavedData`; canceled/replanted stems do not inherit them.
- On genuinely random updates, skip the former survival precheck only for the qualified unsupported root. Continue to use the native Forge growth path. No changes to the placement or growth paths of non-RB canes are intended.

Supported evidence is limited to the fixed loaders, soils, block-write routes and fixtures. General third-party soils, world editors that bypass notified writes, arbitrary fluidlogging/host support, and existing user saves have not been validated. An ordinary standalone dedicated server was not started.

## FFD lookup: equivalent for the fixed water predicate, not a general modern fluid state

For a **loaded, known adjacent cell**, FFD's public `xy177.farmersfuturedelight.api.WaterloggedBlockApi.containsWater(IBlockAccess, BlockPos)` tests `getContainedFluid(world,pos) == FluidRegistry.WATER`. On the fixed vanilla tag baseline, `supports_sugar_cane_adjacently` contains `#minecraft:water` (water source + flowing); frosted ice is a separate block tag with empty fluid. At the level of that water boolean the FFD world overload represents the corresponding inputs, but using it to admit waterlogged Forge cells **would change** the legacy cane rule. This sidecar only reads it.

| Reading | What the Forge audit checks |
|---|---|
| `containsWater(world,pos)` | True for bare source, ordinary and falling water flows, waterlogged oak slab filled through official `setContainedFluid`, and a seeded FFD stored flow; false for dry slab, frost, and both open RB honey forms. |
| `containsWater(state)` | Misleading for world queries: under `ALL_FLUIDS` both opt-in and disabled honey in a `waterlogged=true` slab return true here, but false in the world overload. On a `waterlogged=false` slab with FFD's separately seeded flow, the state-only call misses the water. |
| `getContainedFluid` / `getSourceFluid` | Identity can distinguish water, opt-in honey, disabled honey; source-only lookup drops flows. FFD's default `WATER` policy rejects filling a slab with honey; the `ALL_FLUIDS` scratch profile permits it. Both slab forms remain out of the existing Forge cane support rule. |
| `getFluidState(world,pos)` | Preserves legacy `BlockLiquid.LEVEL` for actual/FFD-stored flow and projects a normal waterlogged slab to source water. The stored-flow probe uses FFD's internal storage *only to seed* the read test, not to claim public placement/propagation or saved-world behavior. |

If “amount” means 26.3 `FluidState.getAmount`, the FFD boolean/identity/source APIs do not carry it. For **vanilla water only**, the fixed `LiquidBlock.java:49–58` cache gives `LEVEL=0` → source amount 8, `1..7` → horizontal amount `8-LEVEL`, `8..15` → falling non-source amount 8; the 26.3 probe checks all 16. On Forge, the world-state API kept raw `LEVEL=0/1/4/7/8/15` and distinguishes source from falling water; the legacy oak slab is projected as source. This is not a generic quantity/height conversion for mod fluids, configurable tags, other waterlogging providers, or host geometry. If separately approved, query `getContainedFluid(world,pos)` for a registered opted-in RB honey type; don't substitute water or look only for sources.

Pinned API authority: `D:/codex/2026-12-01/qi-wa/work/ffd-9963505-input/official-9963505.jar` (SHA-256 `53ee00500a91a529c0fcab499cc04d0b1dc1c1f99b0ee6ab23467644577e6f59`), `javap -p -c` on `xy177.farmersfuturedelight.api.WaterloggedBlockApi`; the world behavior above is tested with its ForgeGradle-mapped counterpart. No FFD edits, no use of registry replacement, no water/ice behavior changes.

## Archived baseline runs (December 3, 2026; before the fix)

- Fixed NeoForge: one required GameTest, exit 0; `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-cane-timing-20261203/rb26-honey-cane-timing-h29fgato/verified-results.json` and its `profile/cane-timing-evidence.txt`.
- Fixed Forge/FFD: timing probes for default WATER and explicit ALL_FLUIDS, both exit 0: `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-cane-timing-20261203/forge-water-r3.log` and `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-cane-timing-20261203/forge-all-fluids.log`. Staged mapped FFD SHA-256: `8bdf8e12857c7bb657b052130092dfdb9958ace7713690310560d2c14b34190b`.
- Existing Forge smoke through the same bootstrap still passes 41 production-plugin and 40 baseline assertions: `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-cane-timing-20261203/forge-original-smoke.log` and `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-cane-timing-20261203/forge-original-baseline.log`. All four runs kept EULA and normal dedicated-server settings absent.

## Forge release verification (December 4, 2026)

Scratch: `D:/codex/2026-12-01/qi-wa/work/honey-reed-timing-forge-main-01`.

- `reference.log`: fixed 26.3 GameTest, exit 0. `release-build.log`: `build`, `verifyFfdMapping`, and reobfuscation succeeded; 411 JUnit tests passed, including three history/deadline NBT tests.
- `verified-srg-02/verified-results.json`: ordinary 41-case regression, extended water/default and explicit `ALL_FLUIDS` matrices, and two independent JVMs writing and reopening the same Anvil world all passed with official FFD `9963505`. The restart fixture distinguishes a queued two-stem drop, an unsupported unnotified stem, a rescued stem, and a native-water control. No EULA or server properties were written.
- The first SRG cross-chunk attempt raced Forge's asynchronous Anvil write. The acceptance probe waits for the write and requires an actual disk reload, rather than allowing Forge to silently generate an empty sample chunk. That earlier attempt is not acceptance evidence.
