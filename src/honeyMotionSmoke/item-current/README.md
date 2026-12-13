# Placed honey: later dropped-item current

**Scope:** Forge 14.23.5.2859 and Farmer's Future Delight **1.7.1** (Curse `9983436`), compared with the fixed 26.3 reference described in [the earlier item evidence](../item-reference/PARITY.md). This does not change the existing buoyancy or `.15F` block-speed hooks.

Forge counts a thin honey neighbor with the same honey above it as a full source when calculating the horizontal gradient. 26.3 uses the neighbor's own `amount / 9`. With a west source, a middle cell at Forge `LEVEL=2`, and an east cell at `LEVEL=4` fed from above, Forge's opposing slopes cancel at the middle cell. The 26.3 slopes both point east.

The replacement direction is only for a dropped item whose inset body samples a single positive-density `BlockHoneyLiquid` cell with air above, same-honey or air horizontal neighbors, no same-honey step-down through those air cells, and at least one fed thin neighbor. The loaded-border and push gates still apply. This covers placed ordinary, rainbow, and custom honey; it does not touch `EntityResourcefulBee`, the transformer, FFD's native liquid paths, or other fluids.

## Executed offline check

Run with Python 3.11+ and JDK 8 (no Gradle or Minecraft launcher):

```powershell
python -B 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\honeyMotionSmoke\item-current\verify.py' --jdk8 'C:\Program Files\Java\jdk1.8.0_202'
```

The verifier reads the existing mapped Forge/FFD/cache and port classes, and freshly compiles the hook and JUnit class. It compiles the prior hook separately from Git object `93ae0ce29d7bba2a1fae022fe7ad472f06fe9571`, keeping all other code and the fixture fixed. It checks the original FFD jar's SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`. Use `--help` to point at alternate locations for the same inputs.

All four tests passed, including ordinary/rainbow/custom, excluded actors and geometry, and native water/lava/air and FFD contained-water controls. The latter uses the unchanged mapped FFD 1.7.1 helpers, not a launched coremod stack.

| Phase replay observation | Prior hook | New hook |
| --- | ---: | ---: |
| Tick 1 displacement `dx` (old flat-stream calibration) | 0.031185000300 | 0.031185000300 |
| Tick 11 displacement `dx` | 0.026648098240 | 0.026648098240 |
| Tick 11 end `vx` | 0.003917270673 | 0.015417270673 |
| Tick 12 displacement `dx` | 0.003878098004 | 0.026648098223 |
| Tick 14 position `x` from the west cell's edge | 1.142963301861 | 1.218382984705 |

Ticks 1-10 and the vertical samples are unchanged. At tick 11, the post-move sample first fits entirely in the middle cell and regains one `+0.0115` impulse. The 14-tick check matches 26.3 bytecode-derived arithmetic, calibrated against the first flat-stream tick reported in the [horizontal evidence](../horizontal/README.md). It directly calls the mapped hooks with an in-memory block view, not the game's tick loop. The standalone Forge release control below is a separate live measurement; there is no new 26.3 GameTest for this geometry.

## R11 shared-slot release handoff

- **JUnit filter:** `test --tests com.teamresourceful.resourcefulbees.honey.HoneyItemCurrentTest`.
- **SRG probe task:** `honeyMotionSrgProbeJar` via `-I <repo>/src/honeyMotionSmoke/run.init.gradle` and `-PportWorkDir=<external build directory>`. Use the same rebuilt SRG probe for the control and candidate.
- **Control binary:** same production inputs with only the new `HoneyCurrentHooks` change absent. Keep the preceding current, item buoyancy, and block-speed fixes on. `baseline` in **layer mode** selects the expected trajectory; it does not toggle code.

Use the existing shared `--scratch "$v/run"` and the populated `--gradle-home` cache. Run sequentially and give each invocation an unused `--receipt-name`. The launcher publishes to the sibling `$v/receipts` directory and discards the runtime slot after a confirmed JVM exit and receipt publication. The JSON is the durable artifact, not the profile or its transient result files.

In PowerShell, set `$portJar` to the reobfuscated control or candidate (outside `$v/run`). Set `$runTag` to an unused label for that binary, and `$layerMode` to `baseline` for the pre-fix control or `parity` for the corrected candidate:

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$smoke = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\honeyMotionSmoke'
$cache = "$env:USERPROFILE/.gradle"  # or the populated R11/R12 cache
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$srgProbe = "$v/port-build/build/honey-motion-probe/srg/rb-honey-motion-probe.jar"
$common = @('--java', 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe',
    '--gradle-home', $cache, '--scratch', "$v/run", '--ffd-jar', $ffd,
    '--port-jar', $portJar, '--probe-jar', $srgProbe, '--expected', 'parity')

# Standalone vertically-fed layer. Do not pass --item-expected or --speed-expected here.
python -B "$smoke/run-release.py" @common --receipt-name "${runTag}-layer.json" --item-layer-expected $layerMode
if ($LASTEXITCODE -ne 0) { throw 'Honey layer probe failed' }

# Separate historic regression; parity on both the control and the candidate.
python -B "$smoke/run-release.py" @common --receipt-name "${runTag}-regression.json" --item-expected parity --speed-expected parity
if ($LASTEXITCODE -ne 0) { throw 'Honey release regression failed' }
```

### R11 pre-fix results and candidate comparison

The existing control receipts are `$v/receipts/honey-motion-ffd171-r11-old-layer.json` and `$v/receipts/honey-motion-ffd171-r11-old-regression.json`. Both report `PASS`, confirmed JVM exit `0`, no EULA or server properties, and matching binary hashes. The matching candidate pair is listed in the R12 section below.

- **Layer:** the control contains 14 actual ordinary-honey ticks in `matrices.item_layer.rows`, prefixed `layer=ordinary tick=`. On tick 11, its post-move sample first fits entirely in the middle cell: `dx=0.026648098240`, `postCurrentX=0.000000000000`, `vx=0.003917270673`. Expect the candidate to retain that tick's displacement but record `postCurrentX=0.011500000000` and `vx=0.015417270673`, with the first ten ticks and all vertical samples unchanged. The sentinel is `PASS RB112 HONEY ITEM FLOW LAYER <mode>: 14 ticks`.
- **Historic regression:** compare `matrices.motion.rows`, `matrices.item.rows`, and `matrices.horizontal.rows` between binaries, excluding the motion fixture header (it includes the staged path). These are respectively `36 impulse samples; 6 natural drops; 3 item samples`, `96 still/shifts, 6 currents, 10 controls`, and `28 moves`, all with `parity` sentinels. These flat gradients and native controls are distinct from the layer case.

Keep all four JSON receipts: each retains the input SHA-256s, settings, launch command, exit checks, log tail, and matrices including sentinel, file hash, and sample rows. Require matching `forge`, `minecraft_server`, `ffd_1.7.1_9983436`, and `srg_probe` hashes; the `release` hash should agree between the two runs of each binary and change only between control and candidate. For a completely isolated A/B use only the hook change; the archived R12 candidate combines independent slices, so the narrow path and no-game hook-only test establish attribution. A quick historic row comparison uses the archived JSON rather than the discarded runtime slot:

```powershell
$control = Get-Content -Raw -LiteralPath "$v/receipts/honey-motion-ffd171-r11-old-regression.json" | ConvertFrom-Json
$candidate = Get-Content -Raw -LiteralPath "$v/receipts/${runTag}-regression.json" | ConvertFrom-Json
$pattern = '^(impulse|drop|item|current|control|speed)='
foreach ($name in @('motion', 'item', 'horizontal')) {
    $before = $control.matrices.$name.rows | Where-Object { $_ -match $pattern }
    $after = $candidate.matrices.$name.rows | Where-Object { $_ -match $pattern }
    if (!$before -or !$after -or ($before -join "`n") -cne ($after -join "`n")) {
        throw "Nonidentical or missing $name sample rows"
    }
    "PASS unchanged $name sample rows"
}
```

The layer receipt is a real Forge item tick check with fluid updates held out, not a 26.3 game receipt. A live upstream comparison would still need the same fixed geometry (`amount` 8/6/4 and a source above the east cell), iron item start `(0.84, 0.50, 0.50)` and velocity `(0.02, 0, 0)`, and equivalent pre/post current and position/velocity rows. Player honey swimming, legacy contact/fall timing, broader mixed/multicell/step-down and falling-column currents, and client prediction remain outside this slice.

### R12 candidate: actual item ticks and historical regression

The main window replayed the same geometry and the same SRG probe (`9a4512b4b3383509f349e877851c604e2ed4078c64084a84d12c5857d91c9d7a`) on the R11 control (`81b72f47…3f7382`) and the R12 combined release candidate (`8a91bc2e…327933`). All four JVMs exited 0 without normal dedicated startup. The first ten rows and all vertical fields of the 14-tick fed-layer test are unchanged. At tick 11 the candidate keeps the `+0.0115` post-move impulse as the sample clears the west source; tick-11 end `vx` is `0.015417270673` instead of `0.003917270673`. At tick 14, `x` is `1.218382984705` instead of `1.142963301861`. All 45 motion, 112 item and 28 horizontal legacy observation rows are identical, including the native-fluid controls. Four targeted JUnit tests passed. This is a true Forge item update with fixed fluid states, plus offline 26.3 arithmetic, not an actual 26.3 client or a full modern fluid-tick replay.

| Receipt | SHA-256 |
| --- | --- |
| `honey-motion-ffd171-r11-old-layer.json` | `d75da6ddedc587c3dcc439c9d5defeba382f2cfd0f8386568a78bddc6c1e8eeb` |
| `honey-motion-ffd171-r11-old-regression.json` | `9108ce03cb16f08da62f816cf203383e27fe7df55b36a25f63a172a1af9d2bf8` |
| `honey-motion-ffd171-r12-layer.json` | `1fca43a6b2f1cd304dbbb37b584d08ce58b552f52f4cd6ccfbe3412172464a76` |
| `honey-motion-ffd171-r12-regression.json` | `4f86d19ceb530de6aa0588a7c787dfdfb50425c87704ba492a7e5cd4b4e80589` |
