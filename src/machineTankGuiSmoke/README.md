# Machine tank GUIs (Forge 1.12.2)

Optional stock-client regression for the **Honey Pot**, **Honey Generator** and
**Solidification Chamber**. The probe is a separate mod, not part of the
production JAR. It creates a fresh integrated world, opens the real menus by
right-clicking the blocks, and fills the actual server-side fluid handlers with
registered Resourceful Bees honey. It requires the private desktop launcher
and the same Java 8u202 / stock Forge 14.23.5.2859 / official FFD **1.7.1 / 9983436**
inputs as the other port probes. It does not touch the player's profile or saves.

## Build with the coordinated release build

With Java 8 and the coordinated build's existing `-PportWorkDir`, ForgeGradle
cache and FFD init arguments, add this optional init script and task to your
existing `build verifyFfdMapping reobfJar` invocation:

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$machineTankGradleArgs = @('-I', "$repo/src/machineTankGuiSmoke/build.init.gradle", 'machineTankGuiSrgProbeJar')
```

Splat `@machineTankGradleArgs` into the existing Gradle command. Do not run a
separate concurrent Gradle invocation against the same checkout. After the
coordinated build ends, the same options with only `machineTankGuiSrgProbeJar`
can rebuild the optional probe after a probe-only change.

## Run against the reobfuscated JARs

Run the [read-only FFD preflight](../../docs/R83_FFD171_OPERATOR_PINS.md) first.
Set `$portWorkDir` to the coordinated build's external work directory. Only run
once the operator has the one runtime slot. To check scale 3, archive the scale-2
result and free the same slot, then repeat with `--scale 3 --long-name`. The long
fluid name is supplied by a temporary resource pack in that fixture only.

```powershell
if (Test-Path -LiteralPath $slot) { throw "Release validation slot is not empty: $slot" }
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$build = "$portWorkDir/build"
$inputs = @(
    '--java', "$env:JAVA_HOME\bin\java.exe",
    '--gradle-home', $gradleHome,
    '--installer', $forgeInstaller,
    '--port-jar', "$build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar",
    '--ffd-jar', $ffdJar,
    '--probe-jar', "$build/machine-tank-gui-probe/srg/rb-machine-tank-gui-probe.jar",
    '--private-launcher', $privateLauncher
)
python -B src/machineTankGuiSmoke/run-release.py @inputs --scratch $slot
if ($LASTEXITCODE -ne 0) { throw 'Machine GUI probe failed' }
```

Both cases write `verified-results.json` and 22 PNGs under `client/screenshots`.
Coverage:

- All three: real slot counts/coordinates, client tile fluid and capacity from
  server sync, the bottom-aligned half-fill height in the rendered framebuffer,
  the inclusive left/top and exclusive right/bottom widget edges, and the
  localized fluid name plus exact bucket/mB tooltips with and without Shift.
- Pot: Catnip Honey, 499/500 mB unit break, and, at scale 3, containment of the
  long label at both clipping edges on an odd-sized physical viewport. The
  probe permits Forge's natural tooltip wrapping but checks the name and the
  final amount exactly.
- Generator: rendered half and full RF bars, exact RF tooltip, and all four
  distinct tooltips on empty upgrade slots.
- Chamber: real synchronized output stack and its ordinary item tooltip. The
  fixed 26.3 screen has no process progress bar, so none is added here.

The UI backgrounds and menu slot positions already match the pinned source.
The changes correct the fluid-name alignment/shadow/clipping, hover rectangles,
empty tank name separate from the panel's `Empty` label (`Air` in English, like
26.3), and meter bounds. This is not a test of other machine screens, recipes,
modded renderer compatibility, keyboard widget focus in modern clients, or
pixel-identical tooltip styling across Minecraft versions.

## Solidification components (one-slot release scope)

Use this separate mode for the [solidification component port](../../docs/SOLIDIFICATION_COMPONENTS_1_12_2.md), not the original 22-image tank layout check above. It uses Java 8, stock Forge `14.23.5.2859`, the coordinated production SRG JAR, and **only the official unmapped FFD 1.7.1 file `9983436`**; do not reuse the old FFD input path shown for the historical tank runs. It deliberately has no JEI, remote client, dedicated JVM, or EULA input.

For the coordinated build, append the existing `-I src/machineTankGuiSmoke/build.init.gradle machineTankGuiSrgProbeJar` to your current arguments. When the matching production classes and a candidate SRG package already exist and must remain unchanged, rebuild **only the probe** using the same cache, external build path, and verified FFD arguments (`@gradleArgs` below, excluding any other init/task):

```powershell
# From the only port checkout; do not run Gradle alongside the shared build.
.\gradlew.bat @gradleArgs -I src/machineTankGuiSmoke/build.init.gradle machineTankGuiSrgProbeJar -x compileJava
if ($LASTEXITCODE -ne 0) { throw 'Solidification probe build failed' }
```

When the shared slot is free, the main window runs the following. `JAVA_HOME` must point at the coordinator's Java 8 JDK and `GRADLE_USER_HOME` at its existing Forge cache. Change the receipt basename for each retry; the runner never overwrites one. This command does not invoke Gradle:

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$b = "$v/port-build/build"
$receipt = 'solidification-components-ffd171-r1.json'
python -B "$repo/src/machineTankGuiSmoke/run-release.py" `
  --scope solidification-components --receipt-name $receipt --scratch "$v/run" `
  --java "$env:JAVA_HOME/bin/java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
  --installer "$v/inputs/forge-installer.jar" `
  --port-jar "$b/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --ffd-jar "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" `
  --probe-jar "$b/machine-tank-gui-probe/srg/rb-machine-tank-gui-probe.jar" `
  --private-launcher "$repo/src/smoke/tools/win_private_desktop.py"
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath "$v/run/rb-active-instance")) {
    throw "Inspect $v/receipts/$receipt and the shared slot before running another probe"
}
```

It pins English, GUI scale 2 and a 1024×768 frame. Expect exactly `tool`, `different-nbt`, `no-space`, and `merged` in `receipts/<name>.json`, plus four PNGs in `receipts/<stem>-screenshots`. The stock launcher and the in-game evidence must both pass: exit `0` alone is not enough. The receipt stays outside the active slot even when the runtime is reclaimed; an unconfirmed JVM leaves the slot in place. The current release side checks are **not** a dedicated server run, real Anvil reopen, exact upstream pixels, or a rerun of the old tank mode.

Offline-only scope tests (no JVM, Gradle, Minecraft, or actual slot access; fixture paths are under the existing validation `tmp`):

```powershell
$env:RB_VALIDATION_TMP = "$v/tmp"
python -B -m unittest discover -s "$repo/src/machineTankGuiSmoke" -p test_solidification_scope.py -v
```

At handoff: both probe sources compiled against the cached mapped Java 8 inputs, and all 15 offline scope tests passed. Real stock Forge scope receipt is still pending at handoff.

R36 completed the four-case scope with the same verified Forge + FFD 1.7.1
release as the Apiary hover. The [receipt and observations](../../docs/SOLIDIFICATION_COMPONENTS_1_12_2.md#r36-实测四案通过)
are separate from the previous three-machine layout suite.

## `minecraft:custom_data` output and optional Anvil reopen

This is a separate `--scope solidification-custom-data` alongside the four R36
component cases. It needs a **new production SRG containing the `custom_data`
recipe change**, plus the new `machineTankGuiSrgProbeJar` sidecar. The R36
production and sidecar JARs are rejected by preflight. Build the new production
candidate as usual, including `reobfJar`, and append the existing init/task to
that same Gradle invocation:

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$machineTankGradleArgs = @('-I', "$repo/src/machineTankGuiSmoke/build.init.gradle", 'machineTankGuiSrgProbeJar')
```

Use `-x compileJava` for a sidecar-only rebuild **only if** the matching
production classes and new production SRG have already been built. Keep the
same external build directory, Java 8, Forge 2859 and official FFD 1.7.1
(`9983436`) inputs. Run only when the shared slot is available:

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$b = "$v/port-build/build"  # or the exact output location of your new candidate
$receipt = 'solidification-custom-data-ffd171-r1.json' # fresh name per invocation
python -B "$repo/src/machineTankGuiSmoke/run-release.py" `
  --scope solidification-custom-data --reopen --receipt-name $receipt --scratch "$v/run" `
  --java 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe' --gradle-home "$env:GRADLE_USER_HOME" `
  --installer "$v/inputs/forge-installer.jar" `
  --port-jar "$b/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --ffd-jar "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" `
  --probe-jar "$b/machine-tank-gui-probe/srg/rb-machine-tank-gui-probe.jar" `
  --private-launcher "$repo/src/smoke/tools/win_private_desktop.py"
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath "$v/run/rb-active-instance")) {
    throw "Inspect $v/receipts/$receipt and the slot before starting another probe"
}
```

Omit `--reopen` for hot-only acceptance (one JVM); its receipt does **not**
claim cold-read coverage. With `--reopen`, both phases use the same client
profile, save, pinned JARs and reserved slot. The runner does not start a
second JVM until the writer exits `0`, the hot evidence passes, and the
written `level.dat` and target `.mca` files are present and hashed.

| Writer case | Production server Tile and actual synchronized menu slot |
| --- | --- |
| `custom-tool` | An empty chamber produces one iron pickaxe and spends 250 mB. Its typed nested payload includes a 64-bit serial and conflicting `Damage`, `RepairCost`, `Unbreakable` and `display`. The actual tool remains damage 7, repair cost 3, unbreakable, and named `Iron Pickaxe`. |
| `custom-different-batch` | Room for two in a stack of 62 iron ingots does not permit a different `quest_batch` tag to stack or debit the 1000 mB tank. |
| `custom-merged` | The matching batch grows from 62 to 64 and spends exactly 250 mB. |

The writer applies the tool and ingot recipes using production `/reload`.
Each row uses at least six natural world ticks, exact server/menu stack
equality, the real slot tooltip and one PNG. The writer explicitly saves and
flushes the world. The
optional reader, in a separately witnessed JVM, first reads the writer's
actual Anvil chunk data at the tool and merged positions before any world is
opened, using Minecraft's region/Tile loaders. It then opens that same save
and checks the two live server Tiles without replacing blocks, applying a
fixture reload, or seeding the tanks or outputs. The runner compares both
cold observations with the writer, including the typed payload and tank
amount. It requires zero exits and the proper per-JVM evidence, not just a
JVM exit or an existing `level.dat`. Receipts and the three writer screenshots
are published outside the slot; an unconfirmed child exit retains the slot.
Neither mode runs the old R36 four-case matrix.

Offline boundary: the two probe Java files compiled with JDK 8 against cached
mapped inputs. The 12 scoped Python tests passed with fake launchers and
fixtures under `forge-validation/tmp`. Neither mode has been run in Forge as
part of this handoff; in particular no release-client or actual second-JVM
Anvil PASS is claimed.

```powershell
$env:RB_VALIDATION_TMP = "$v/tmp"
python -B -m unittest discover -s "$repo/src/machineTankGuiSmoke" -p test_solidification_custom_data.py -v
```
