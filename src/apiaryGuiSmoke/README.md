# Apiary screen regression (stock Forge 1.12.2)

The original layout scope uses the actual screen, including its hover, click
and drag paths, and a stock Forge integrated server. It covers live 16×16
previews, fractional scrolling, lock packets and roster shrink. It does not
claim modern pixel or lighting parity. `--reference` keeps the two historical
layout views without asserting acceptance. No scope tests natural searching for
an Apiary.

## Localized hover scope (FFD 1.7.1)

`--zh-hover` opens the actual menu through `processRightClickBlock` and renders
three occupied rows with the real `zh_cn` client catalog. The fixture stores
two real registered Coal Bees through `tryEnter` (one named `Coal Bee`) and
restores a native FFD bee with the old English `SHOW_ENTITY` name shape. It uses
a real integrated server and normal tile/menu sync. It checks the rendered
three tooltip lines against the occupant and countdown fields recorded for the
same render, not against a hardcoded stopped clock. The mouse coordinates are
fed directly to the screen render hook, not OS input. The legacy row is an
explicit save fixture; this is not a separate-English-server/TCP or real
cross-JVM save test. See [production behavior and data tests](../../docs/APIARY_ZH_CN.md).

Build the separate probe with `-I src/apiaryGuiSmoke/build.init.gradle
apiaryGuiSrgProbeJar` in the coordinated release build. Use Java 8u202, the
stock Forge `14.23.5.2859` cache, and only the pinned FFD `9983436` release.
After the previous slot owner has exited and published its receipt:

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
python -B src/apiaryGuiSmoke/run-release.py `
  --java 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
  --installer "$v\inputs\forge-installer.jar" --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --ffd-jar "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar" `
  --probe-jar "$b\apiary-gui-probe\srg\rb-apiary-gui-probe.jar" --private-launcher 'src/smoke/tools/win_private_desktop.py' `
  --scratch "$v\run" --zh-hover --receipt-name apiary-zh-hover-ffd171-recheck.json
```

The receipt binds the three original PNGs, visible tooltip TSV, separate
JARs and launch witness. Only a confirmed JVM exit and durable receipt permit
reclaiming the slot following an attempted launch. FFD is not copied when the
approved read-only same-volume input can be reused. Use a fresh receipt name,
not a fresh instance path. Omit `--zh-hover` to explicitly request the layout
scope instead; it is not part of this localization check.

R35 passed with stock Forge and official FFD 1.7.1. See the [receipt and
frame values](../../docs/APIARY_ZH_CN.md#r35-forge--ffd-171-发布客户端).

## Four item tiers and a harvested Apiary

Use the same inputs as above, replacing `--zh-hover` with
`--item-hover --receipt-name apiary-item-hover-ffd171-check.json` (only one
receipt name in the command). Build the same `apiaryGuiSrgProbeJar`; no new
instance or Gradle task is needed. In the `zh_cn` stock client, the separate
scope records five native tooltip rows: four untouched stacks, and the actual
pickup of a tier-one Apiary that contained one bee. See the [tier values and
storage contract](../../docs/APIARY_ITEM_TOOLTIPS_1_12_2.md). This is not a
claim that the probe followed a freely roaming bee into an Apiary or moved a
physical mouse.

The runner requires the distinct in-game verdict, exact ordered TSV and its
hash, and a clean observed JVM exit. It accepts either both original 854×480
inventory frames or `inventory_frames: not_captured`; a partial pair is rejected.
No-screenshot evidence checks the native client tooltip path, not its drawing.
The older occupant/layout controls do not run in this scope.
