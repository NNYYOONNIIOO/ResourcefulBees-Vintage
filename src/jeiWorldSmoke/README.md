# JEI screenshot regression on the stock Forge client

The private Windows fixture runs the real 1.12.2 Forge 14.23.5.2859 client with
an integrated world, original FFD file 9963505 and JEI 4.16.1.1013. It checks
actual models and Simplified Chinese names for the controller, three upgrades,
waxed door and beekeeper gear. Its JEI checks render the bed-use page and
compare default, world-pack replacement and disconnect-restoration views.
It also compares the live server flower predicate and JEI uses for the exact
Slimy Bee mushroom tag: two small mushrooms by default, red only after the
reload, and both again in JEI after disconnect. Huge mushroom blocks and a
poppy are negative controls. The other world recipe and entity-flower probes
still run. The same probe checks the three shared mushroom-substrate bees
and the Quartz Bee: vanilla podzol metadata and FFD nylium must round-trip
through JEI, and login append, world-pack replacement and disconnect must
update the exact item uses. At menu it compares all 30 default selectors to
the embedded, unmodified 26.3 TSV plus the two documented tag repairs. It
checks 75 representable block IDs and the baked models and atlas faces of
27 representable ordinary flowers. Four exact modern vanilla flower blocks
are absent with pinned FFD; the test reports them without substituting blocks.

The 9963505 command below is historical. For the current 9983436 pin and the
remaining-bee mode, use the [shared-slot instructions](#run-the-remaining-bee-probe).
The mapped JEI AT is only needed for development `runClient`, not the SRG
probe build or the stock client.

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
$build = "$work/<new-build>"
$run = "$work/<new-client>"
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$work/forge-gradle-home"
$env:JAVA_TOOL_OPTIONS = '-Dnet.minecraftforge.gradle.test_certs=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 -Dsun.net.client.defaultReadTimeout=3000'
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=' `
    --project-cache-dir "$build/cache" "-PportWorkDir=$build/port" `
    -I "$work/ffd-9963505-input/use-verified-ffd.init.gradle" -I src/jeiWorldSmoke/run.init.gradle `
    build verifyFfdMapping jeiWorldSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Probe build failed' }
$base = "$build/port/build"
python -B src/jeiWorldSmoke/run-client-release.py `
    --java "$env:JAVA_HOME/bin/java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
    --installer "$work/forge-1.12.2-14.23.5.2859-installer.jar" `
    --port-jar "$base/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --ffd-jar "$work/ffd-9963505-input/official-9963505.jar" `
    --jei-jar "$work/ffd17-screenshot-release-zh-20261203-143543/client/mods/jei_1.12.2-4.16.1.1013.jar" `
    --probe-jar "$base/jei-world-probe/srg/rb-jei-world-probe.jar" `
    --private-launcher "$work/ffd17-mutation-world-launch-20261203/private-desktop.py" --scratch $run
if ($LASTEXITCODE -ne 0) { throw 'JEI screenshot acceptance failed' }
```

An existing published port JAR with the expected SRG symbols may be used as
`--port-jar`. The runner checks the exact Forge, FFD and JEI distributions,
rejects mapped probes before launching and never opens the input desktop. On
success `verified-results.json` records SHA-256s and five screenshots under
`client/screenshots`. No EULA or dedicated server is involved. Normal custom
resource packs, third-party mods, and pixel comparison to 26.3 are out of scope.

## Zero-cost breeder feed

In fixed 26.3, `BeeBreedingCategory.getRecipes()` creates a wrapper for each child
and its feed slot takes `ParentInput.feedItems()`, independently of `feedAmount`.
`ParentInput.matches()` still tests the ingredient before the count check. The tile
extracts the recipe amount, not the ingredient preview count. Forge therefore
projects a count-one sample of each bound alternative for a payable amount of zero.

The login pack gives a mixed zero/positive recipe two children and a layered feed
that resolves to charcoal but not coal. The probe checks both children, charcoal
use/focus (with coal as a negative control), unchanged jar/entity/output slots,
and a real JEI hover over one charcoal with the no-consumption message
(`breeder-zero-feed.png`). It then reloads a positive-count version with a real
return, opens that page and checks that the bundled recipes recover on disconnect.

Version 8 packets still carry the same positive rows. A zero feed uses
`zero_feed_items` in its parent feed object and leaves the legacy `items` list empty,
so an old v8 reader skips only the zero row. The new reader validates the extension
and keeps any available matching alternatives. Zero with a declared return aborts
in both machines and is not advertised as a usable recipe by the port. Negative and
unrepresentable overstack counts remain out of scope, as does pixel parity to 26.3.

## JEI flower-moss bee previews and Chinese names

Add `--bee-previews`, or `--zh-names` for the preview and the registry/name audit.
Use `--gui-scale 1` to capture native 16-pixel icons. The probe opens the real
JEI `RecipesGui` with a Mutation focus and finds the same registered entity in
JEI's ingredient grid. It captures one plain frame and hovers each surface
independently, requiring the correct Forge tooltip from both. It tests Brown
Mushroom, Red Mushroom, Crimson Fungus, Warped Fungus, and Dungeon Bee.

Raster bounds use an empty-frame control. The cap/ornament has to retain its
species-specific colors in the first two rows, and the original wings must be
visible during the actual fly animation. The mod uses the 26.3 collision-box
scale, origin, and clipped 16 × 16 view for the flower-moss GEO. The top of the
ornament touching the upper edge is intentional and matches fixed upstream JEI;
shrinking the whole transparent mesh to leave a top margin is not equivalent.
The hover highlight still belongs to JEI. Fixed-function Forge and 26.3 shader
outputs are not asserted to match byte-for-byte.

The bee preview draws the registered renderer without the *world* render
manager's model-part batching and the display-list path that can repack
inherited vanilla `ModelBox` UVs instead of honoring the GEO face data. This does not change
entity meshes or render passes in the world. See the separate
[world-render probe](../beeRenderSmoke/forge/README.md) (`--flower-moss`) for
pose-matched world controls and upstream PNG/GEO integrity checks.

## Remaining default bee previews — R10

On 2026-12-07 the stock private-desktop Forge 1.12.2 / 14.23.5.2859
client passed `--remaining-bee-previews --gui-scale 1` (`rb-jei-remaining-v1`):
**25/25 live right-hand ingredient-grid cells and 3/3 registered recipe inputs**,
with an in-game `PASS`, runner `PASS`, and confirmed JVM exit `0`. The run used
Java 8u202, JEI 4.16.1.1013, and official **FFD 1.7.1 / Curse file 9983436**,
not the 9963505 path in the older example above. The default bee data ran at
1024 × 768 in `zh_cn`, with `enableDevBees=true`, `enableSupporterBees=true`,
and `unreachable: []`. This section preserves the R10 baseline; see
[R12 final evidence](#r12-final-evidence) for the frozen probe result.

### Observed slots and tooltips

Each row uses the registered production `EntityIngredientRenderer` on the
actual JEI slot, not a direct preview-helper call. The probe reads RGB before
and after the same draw and checks that the footprint remains visible at
screen-post. Hover is verified on a separate real frame. The names below are
the final tooltip's first line; every row also showed `缤纷蜜蜂：陈酿`.
Bounds are half-open `[left, top, right, bottom)` inside the native 16 × 16
slot; pixel counts are the changed RGB pixels in that draw, not golden values.

Each grid row is a separate filtered JEI view, not a simultaneous grid
position. The 18 × 18 cells had 16 × 16 draw origins at `(645,23)` except Gold
`(663,23)` and RGBee `(681,23)`; hover was at each draw origin plus `(8,8)`.
The grid footprints changed 43–74 pixels and stayed within the slot.

| Grid bee ID | `zh_cn` tooltip | Bounds | Pixels |
| --- | --- | --- | ---: |
| `abbee_bee` | AbBee蜜蜂 | `[3,3,13,13)` | 74 |
| `beeper_bee` | 哔哔蜜蜂 | `[2,5,14,11)` | 49 |
| `coal_bee` | 煤炭蜜蜂 | `[4,3,13,13)` | 54 |
| `courier_bee` | 信使蜂 | `[4,5,13,11)` | 45 |
| `diamond_bee` | 钻石蜜蜂 | `[4,2,13,12)` | 61 |
| `dragon_bee` | 龙蜜蜂 | `[2,3,14,13)` | 58 |
| `emerald_bee` | 绿宝石蜜蜂 | `[4,2,13,12)` | 61 |
| `ender_bee` | 末影蜜蜂 | `[4,3,14,13)` | 57 |
| `gold_bee` | 金蜜蜂 | `[4,3,13,13)` | 54 |
| `icy_bee` | 冰蜜蜂 | `[3,4,13,12)` | 73 |
| `iron_bee` | 铁蜜蜂 | `[4,3,13,13)` | 55 |
| `kitten_bee` | 小猫蜜蜂 | `[3,4,13,12)` | 52 |
| `lapis_bee` | 青金石蜜蜂 | `[4,2,13,12)` | 61 |
| `nether_quartz_bee` | 下界石英蜜蜂 | `[4,2,13,12)` | 61 |
| `netherite_bee` | 下界合金蜜蜂 | `[3,5,13,11)` | 46 |
| `oreo_bee` | 奥利奥蜜蜂 | `[4,5,13,11)` | 44 |
| `pigman_bee` | 猪灵蜜蜂 | `[3,5,13,11)` | 45 |
| `redstone_bee` | 红石蜜蜂 | `[4,2,13,12)` | 61 |
| `rgbee_bee` | RGBee | `[4,6,13,12)` | 48 |
| `skeleton_bee` | 骷髅蜜蜂 | `[4,5,12,11)` | 43 |
| `slimy_bee` | 史莱姆蜜蜂 | `[3,4,13,12)` | 73 |
| `starry_bee` | 星光蜜蜂 | `[3,4,13,12)` | 60 |
| `wither_bee` | 凋灵蜜蜂 | `[4,5,12,11)` | 43 |
| `yeti_bee` | 雪怪蜜蜂 | `[4,3,13,12)` | 54 |
| `zombee_bee` | 僵尸蜜蜂 | `[4,5,13,11)` | 44 |

All three recipe inputs are **slot 0**. Origins are `(x,y)` in category and
screen coordinates, respectively. These are additional surfaces for three bees
already counted in the grid, not three more species.

| Registered category | Bee | Local / screen origin | Bounds | Pixels | `zh_cn` tooltip |
| --- | --- | --- | --- | ---: | --- |
| `resourcefulbees:bee_pollination_flowers` | `iron_bee` | `(41,10)` / `(503,285)` | `[4,3,13,13)` | 54 | 铁蜜蜂 |
| `resourcefulbees:hive` | `coal_bee` | `(11,3)` / `(443,272)` | `[4,3,13,13)` | 53 | 煤炭蜜蜂 |
| `resourcefulbees:mutation` | `gold_bee` | `(17,8)` / `(470,283)` | `[4,3,13,13)` | 54 | 金蜜蜂 |

The Gold Mutation hover also showed `蜜蜂必须携带花蜜且未被激怒。` and
`每次送回蜂蜜前最多可突变 10 次。`.

### Exclusions and negative checks

- `brown_mushroom_bee`, `red_mushroom_bee`, `crimson_fungus_bee`,
  `warped_fungus_bee`, and `dungeon_bee` were excluded from R10. The older
  `--bee-previews` and `--zh-names` checks, the custom flower fixture, and the
  separate R7/R8 render matrix were not rerun.
- Neither R10 nor R12 exercised the disabled-config path. A missing `abbee_bee`
  can be attributed to `enableSupporterBees=false`; a missing `kitten_bee`,
  `oreo_bee`, `starry_bee`, or `yeti_bee` to `enableDevBees=false`. Those
  explicit skips yield `PARTIAL`, not a full pass. Unexplained missing or
  duplicate rows, wrong slots or names, blank or out-of-slot draws, and a
  missing Mutation nectar line are not accepted. The no-client contract tests
  passed separately; these are not failures injected into either client run.
- This verifies the sampled live Forge GUI draws and hovers. It does not
  cover other recipe slots or categories, exact 26.3 GUI pixels, or complete
  texture/UV, layer, animation, or world-entity parity.

### Evidence and source cutoff

The receipt is `jei-remaining-ffd171-r10.json` in
`D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts` (SHA-256
`3d7953b06338c4bb38065107a80a7e1bcff5b44060938a370d7dc696efca0bac`).
Its sibling `jei-remaining-ffd171-r10-screenshots` contains the manually
reviewed `slots.png` (700 × 384) plus four 1024 × 768 hover frames:
`grid-hover.png`, `bee_pollination_flowers-hover.png`, `hive-hover.png`, and
`mutation-hover.png`. All five PNG hashes and dimensions were checked against
the retained evidence. The receipt's 28 rows also pass the current no-client
validator against the recorded port JAR's `zh_cn.lang`. The five input hashes
were rechecked on disk:

| Runtime input | SHA-256 |
| --- | --- |
| Forge installer | `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76` |
| Port JAR | `81b72f47e31da895fdaa022b0babb9d5b3138ab1cfcfa7767ca227e2b83f7382` |
| FFD 1.7.1 / 9983436 JAR | `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76` |
| JEI 4.16.1.1013 JAR | `52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685` |
| SRG JEI probe JAR | `6fb948f1c52b3e039dcf70cf8895c3bbe8f1f9cd656d906f78e2426f9250dc67` |

The receipt applies to those artifacts, not the current source by inference.
Relative to the requested 11:50:56 cutoff (2026-12-07, build host UTC+08:00),
the R10 probe class entries are stamped **11:53:08** and the build log ends at
**11:53:09**. The current source differs:

- **11:53:37** — `run-client-release.py` (preflight validation extraction) and
  `test_remaining_previews.py` (no-client contract tests). Neither is packaged
  in the probe JAR; the receipt does not hash the Python runner source.
- **11:54:45** — `JeiWorldProbe.java` (Gold Mutation login timeout) and
  `RemainingBeePreviewChecks.java` (registration/readback diagnostics, native
  coordinate and recipe-position rechecks). The new `remainingLoginReady`,
  `nativeCoordinates` and `readbackFailure` markers are absent from the
  receipt-matched R10 classes. The runtime evidence for those Java revisions
  is R12 below.

## R12 final evidence

The frozen probe passed real private-desktop Forge on **2026-12-07**:
**25/25 live right-grid cells and 3/3 registered recipe inputs**, in-game and
runner `PASS`, clean JVM exit `0` confirmed. The pins and setup matched R10:
Forge 14.23.5.2859, Java 8u202, official FFD **1.7.1 / 9983436**, JEI
4.16.1.1013, `zh_cn`, 1024 × 768, GUI scale 1, `enableDevBees=true`,
`enableSupporterBees=true`, and `unreachable: []`. The same [exclusions and limits](#exclusions-and-negative-checks)
apply, including the five previously covered bees and no claim of strict 26.3
pixel parity.

All 28 `(surface, bee ID)` pairs, registered renderer names, slot/cell and
hover coordinates, and final tooltip lines (including both Gold Mutation
hints) matched R10. These are the only rows whose footprint bounds or changed
RGB pixel count differed; all other rows retain the values in the R10 tables.
R12's grid range was **43–76** changed pixels, all inside the slot.

| Surface | Bee | R12 bounds | R12 pixels |
| --- | --- | --- | ---: |
| Grid | `abbee_bee` | `[3,3,13,13)` | 76 |
| Grid | `beeper_bee` | `[4,5,13,11)` | 45 |
| Grid | `courier_bee` | `[2,5,13,11)` | 49 |
| Grid | `ender_bee` | `[3,3,14,13)` | 58 |
| Grid | `iron_bee` | `[4,3,13,13)` | 54 |
| Grid | `netherite_bee` | `[3,5,13,11)` | 45 |
| Grid | `starry_bee` | `[3,4,13,12)` | 62 |
| Flowers | `iron_bee` | `[4,3,13,13)` | 53 |
| Hive | `coal_bee` | `[4,3,13,13)` | 54 |
| Mutation | `gold_bee` | `[4,3,13,13)` | 53 |

### R12 artifact hashes and source match

Evidence root: `D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts`.
The receipt was written at **12:24:05** (build host UTC+08:00). The five input
and five PNG SHA-256s below were rechecked on disk against it. PNGs are in
`jei-remaining-ffd171-r12-screenshots`: `slots.png` is 700 × 384; the four
hover frames are 1024 × 768. The raw in-client observation JSON digest is
recorded by the receipt, which embeds its decoded rows.

| R12 artifact | SHA-256 |
| --- | --- |
| `jei-remaining-ffd171-r12.json` | `0ad02a4c1b7670009aad9a33a573dabe2094df50f076873281711cf08bb8560e` |
| Raw `observations.json` (as recorded) | `cc65a4dd38f8d4ac4188eabc18f1ddf8d25bd4d4ce256c0c154bc441696df783` |
| Forge installer | `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76` |
| Port JAR | `8a91bc2e2ec77cd45ca38d08982a15ef60f8c76b93a3d2a12f66e14bf6327933` |
| FFD 1.7.1 / 9983436 JAR | `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76` |
| JEI 4.16.1.1013 JAR | `52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685` |
| SRG JEI probe JAR | `62e5826409ef3a3230ab5e8d27badf55b9c96a4cd328bb921fc83ebe00749225` |
| `slots.png` | `52954f3dc3a24da1cf027a83cf30437f3d3676ca968e311dd59c782510ab9307` |
| `grid-hover.png` | `56a0c362d53f3e2d085f576f741b9a9041da7c81caf770db9c2d42c89368c520` |
| `bee_pollination_flowers-hover.png` | `6e6e5231808b47dbd64d03630cbf14fc3a42b6cbf7ebe628c2904545bcee0167` |
| `hive-hover.png` | `fae2ec9961a123ecf2bdcb4dec81483d9aae7c7a6e1ad5be0185187bc05cb930` |
| `mutation-hover.png` | `d07377a0ae3fa401380941e411ef5f49fd961cd196edeacc46c0d44c008945f0` |

`parallel-eight-ffd171-r12-build.log` records fresh `compileJeiWorldProbeJava`,
`jeiWorldSrgProbeJar` and `reobfJar` tasks. The receipt-matched probe classes
are stamped **12:19:18**, after the frozen Java files' **11:54:45** edits, and
contain `remainingLoginReady` (`JeiWorldProbe`), `nativeCoordinates`
(`RemainingBeePreviewChecks`), and `readbackFailure`
(`RemainingBeePreviewChecks$Tap`). This closes the R10 probe-version gap.
The receipt fingerprints the tested JARs, not the source text or Python runner.
The combined Gradle build still reported a separate `:test` failure in
`BeekeeperHarvestGoalTest.cooldownStartsOnSuccessfulScrapeAndIncludesBothBounds`;
this is evidence of a passing JEI runtime, not a passing full build/test suite.

### Run the remaining-bee probe

For a future rerun, use the existing cache and shared runtime slot. Run only
when the main window owns the slot; the runner refuses an occupied or retained
instance. If both SRG JARs already match the revisions under test, skip the
Gradle step. If only the port JAR matches, omit `jar reobfJar` from that step.
The listed Gradle tasks build the JEI smoke inputs without running the full
unit-test suite or starting a development client.

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
Set-Location -LiteralPath $repo
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE/.gradle"
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp/jei-remaining-build"
New-Item -ItemType Directory -Force -Path $env:TEMP | Out-Null
$env:JAVA_TOOL_OPTIONS = "-XX:-UsePerfData -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$env:TEMP"

.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 `
  '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  --project-cache-dir "$v/project-cache" "-Drb.pinnedMaven=$v/inputs/maven" `
  -I "$v/use-verified-ffd.init.gradle" -I 'src/jeiWorldSmoke/run.init.gradle' `
  "-PportWorkDir=$v/port-build" jar reobfJar verifyFfdMapping jeiWorldSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'JEI SRG probe build failed' }

$base = "$v/port-build/build"
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$jei = "$env:GRADLE_USER_HOME/caches/modules-2/files-2.1/mezz.jei/jei_1.12.2/4.16.1.1013/91767806d0329ef91b9277142a359b078c57e92d/jei_1.12.2-4.16.1.1013.jar"
$receipt = 'jei-remaining-ffd171-' + (Get-Date -Format yyyyMMdd-HHmmss) + '.json'
python -B 'src/jeiWorldSmoke/run-client-release.py' `
  --remaining-bee-previews --gui-scale 1 --scratch "$v/run" --receipt-name $receipt `
  --java "$env:JAVA_HOME/bin/java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
  --installer "$v/inputs/forge-installer.jar" --ffd-jar $ffd --jei-jar $jei `
  --port-jar "$base/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --probe-jar "$base/jei-world-probe/srg/rb-jei-world-probe.jar" `
  --private-launcher "$repo/src/smoke/tools/win_private_desktop.py"
if ($LASTEXITCODE -ne 0) { throw "JEI remaining previews are not PASS; check $v/receipts/$receipt and the slot" }
```

Use a new receipt basename; do not overwrite R12. Preflight rejects mapped or
protocol-incompatible probe JARs before reserving `run/rb-active-instance`;
it does not check for staleness within the same protocol. The runner only
removes its owned runtime after publishing evidence and confirming process
exit, or when it did not attempt a launch.
