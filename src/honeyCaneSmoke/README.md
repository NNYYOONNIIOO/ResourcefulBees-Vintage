# Forge 1.12.2: opt-in honey and vanilla sugar cane

The production classes extend a single water comparison in Forge 2859's `BlockReed.canPlaceBlockAt(World, BlockPos)` (SRG `func_176196_c`). Patching `canBlockStay` alone would miss normal item placement: `Items.REEDS` goes through `World.mayPlace` to `canPlaceBlockAt`, and `canBlockStay` delegates to the same method. The native method still owns soil, `canSustainPlant`, cane-on-cane, side geometry and frosted ice. Only an actual adjacent `BlockHoneyLiquid` whose existing startup `canHydrate` flag is true can add support. This does not set the fluid material to water or extend the general Forge `Beach` rule.

## Integration

The separate integration commit appends the cane transformer to the existing `HoneyBoatCorePlugin` array without changing the plugin name, post-deobfuscation sorting index (`1100`), transformer exclusions, dev property or release manifest. The positive smoke uses this production registration as-is. Only the negative control replaces this plugin in the dev process with a test-only, boat-only plugin.

## Run the probe

Use Java 8u202, Forge `14.23.5.2859`, snapshot mappings `20171003-1.12`, and official FFD **1.7.1 / 9983436**. Run the [FFD preflight](../../docs/R83_FFD171_OPERATOR_PINS.md) first. Only the operator, once the coordinated build is idle and the one slot is available, should run this mapped probe. The three JSON files in `honey/` are staged only in that slot; the shipped honey is the fourth control. For raw SRG use the [combined release runner](../../docs/HONEY_HYDRATION_RELEASE_1_12_2.md) with `--mode cane`.

```powershell
if (Test-Path -LiteralPath $slot) { throw "Validation slot is not empty: $slot" }
$env:GRADLE_USER_HOME = $gradleHome
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_OPTS = '-Xmx1536m'
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$v\tmp -Dnet.minecraftforge.gradle.test_certs=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"
$common = @('--offline', '--no-daemon', '--console=plain', '--max-workers', '2',
    '--project-cache-dir', "$slot/project-cache", '-Dorg.gradle.jvmargs=',
    '-I', 'src/honeyCaneSmoke/run.init.gradle', "-PportWorkDir=$slot") + $ffdGradleArgs
.\gradlew.bat @common honeyCaneSmoke
if ($LASTEXITCODE -ne 0) { throw 'Mapped honey cane probe failed' }
```

For the disabled-transformer control, archive the first result and free the same slot,
then repeat with `-PhoneyCaneSmokeBaseline` added. It still uses FFD 1.7.1.

The dedicated-side dev launcher loads FML, Resourceful Bees, pinned mapped FFD, and the mainline boat transformer in both runs. There is no dedicated-server `init()`, EULA, login, client or GUI. `run/server/honey-cane-result.txt` in each scratch run contains the assertions and final `PASS RB112 HONEY CANE` line.

| Cases | With cane transformer | Baseline (no cane transformer) |
| --- | --- | --- |
| `canHydrate: true`, source and flow next to valid soil | Native item use succeeds, consumes one item and retains support on direct updates; unsupplied roots are removed on the next direct check; supported roots grow | Not admitted; no growth of forced unsupported roots |
| Explicit `false`, omitted, shipped honey, source and flow | Native item use fails without consuming the item; direct neighbor checks and root random ticks remove forced unsupported cane | Same |
| Controls | Water source/flow, frosted ice and cane-on-cane still pass; ice, lava, stone soil and wrong offsets fail | Same native behavior |

Placement/neighbor tests use actual holds at Forge fluid levels `0` and `4`. Growth tests put sources into walled troughs; scheduled fluid ticks produce a real level-`1` neighbor for flow cases. Each root begins at age `0`; random ticking is disabled during setup and a further 32-tick control window, then accelerated to `randomTickSpeed=384` in Forge-ticketed chunks. The probe only calls `WorldServer.tick()` with the normal Forge world tick events; it does not call the growth method directly. Tick counts vary. On loss of honey next to the soil, that diagonally placed block update alone does not notify the root; a direct update runs the native immediate removal. The patch does not copy modern delayed survival ticks, modern soil tags, or admit honey stored inside an FFD host block. A production packaged client/server launch is outside this development probe.
