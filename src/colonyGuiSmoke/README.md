# Colony Controller GUI regression (Forge 1.12.2)

This optional probe is built as a separate SRG JAR and is never shipped in the port JAR. The real client opens the four-page controller in a disposable integrated world, exercises the GUI, and compares client state with the integrated server. The pinned runtime is **Forge 14.23.5.2859 + Farmer’s Future Delight 1.7.1 (Curse Maven 9983436)**. Olympus `1.9.5` is an asset-audit input only; do not put it in `mods`.

Use the [handoff and exact PowerShell commands](../../docs/COLONY_CONTROLLER_UI_PARITY.md#主窗口构建一次按两档串行复验). Add `-I src/colonyGuiSmoke/build.init.gradle` and `colonyGuiSrgProbeJar` to the coordinated release build. Then run `run-release.py` twice, sequentially, with the **same existing `--scratch "$v\run"`** and distinct, unused `--receipt-name` values:

```powershell
# $runner, $inputs (including --scratch), and $v are defined in the handoff above.
python -B $runner @inputs --receipt-name colony-gui-ffd171-full-r1.json
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath "$v\run\rb-active-instance")) { throw 'Inspect full-size evidence before continuing' }
python -B $runner @inputs --receipt-name colony-gui-ffd171-compact-r1.json --compact
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath "$v\run\rb-active-instance")) { throw 'Inspect compact evidence' }
```

The shared `run/rb-active-instance` is exclusive. Use `1024×768` first and `854×480` with `--compact`; both use GUI scale 2. A pass records the matching Forge/FFD and display verdict, 13 PNGs, a nonempty saved-world witness and confirmed JVM exit. The JSON and screenshots are published under the sibling `receipts` directory before the runner reclaims the slot. If exit cannot be confirmed after a timeout, the slot is retained; inspect its logs and confirm shutdown before doing anything with it. Never work around an occupied slot by creating a second instance.

## Colony screens: language handoff

The fixed 26.3 controller title, tabs, rows and route-type choices are literals.
The reused keys are `container.inventory`, `gui.resourcefulbees.bee_locator.cancel`
(Cancel), `gui.resourcefulbees.fluids.empty` (Empty), and the existing chooser
heading `items.resourcefulbees.honey_dipper.select_route_type`. The fixed source
has a centrifuge `Unknown` declaration, but no usable shipped entry for it in
these locale files. The block name is not the controller's window title.

Only presentation changes: tab and action IDs, hitboxes, canvas, row heights,
scrolling, priority arithmetic, original disabled-before-not-courier order, and
network data stay the same. Courier names and nonempty cargo names are opaque
snapshot values (a custom item name, fluid registry ID, or server-provided name).
The screen localizes the cargo heading, amount format, empty and unknown states;
it does not reinterpret names or modify the snapshot format or chat messages.

### R20 live Simplified Chinese acceptance

Both runs used the same R18b release candidate (`a4b605522dc8c0b87eb0154bbf92e1a90be41f0c164edb68707517962237ee97`) and corrected SRG probe (`7ea3926fb6e24b37d338f397d5680b1a851cb7542b9441423f2b4aa5e4929f00`) with Forge 2859 and official FFD 1.7.1 `9983436`; this was a combined release candidate, not a clean single-commit build. The clients loaded `zh_cn` natively at GUI scale 2, saved the private world, exited `0`, and reclaimed the same slot. Each receipt has 14 verified PNGs, including the actual route-type chooser with 物品 / 流体 / 能量.

| Display | Receipt (`work/forge-validation/receipts`) | SHA-256 |
| --- | --- | --- |
| 1024×768 | `colony-gui-zh-cn-ffd171-full-r20.json` | `40f732f664bd5ffeb72579aa5ad3060191968d1773472a25485d7c2638a19674` |
| 854×480 | `colony-gui-zh-cn-ffd171-compact-r20.json` | `88a5082d0254523aed464bec19de2e9983cb4c22c3981ef5fcfdf794e779cb43` |

R18b initially rejected 能量 because the scale-2 probe sampled only even-X/even-Y framebuffer pixels, missing the ink of the stock 量 glyph. R20 used the same release JAR, measured all native pixels in the crop, and checked each glyph separately without changing the GUI, its colors or its translated labels. This is live Forge localization plus the existing route/slot/layout regression. It is not a 26.3 screenshot match or a validation of the separate server chat text for endpoint editing.

### Shared-slot Simplified Chinese check

After the language owner has supplied these keys in both locales and the
emitted `.lang` files are in the release JAR, include
`-I src/colonyGuiSmoke/build.init.gradle` and `colonyGuiSrgProbeJar` in the main
window's existing offline Forge build. Reuse its `$runner` and `$inputs`
above. Before reserving the shared slot, the runner reads the candidate JAR and
checks the language table below: exact English values in both modes, plus
nonempty Chinese entries with the agreed `%s` arity in `zh_cn` mode.
The default remains `en_us`; one native `zh_cn` run is:

```powershell
python -B $runner @inputs --language zh_cn --receipt-name colony-gui-zh-cn-ffd171-r1.json
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath "$v\run\rb-active-instance")) { throw 'Inspect Chinese GUI evidence and the slot' }
```

The same route and click regression runs; the verdict witnesses the actual
loaded language. The Chinese mode also checks live framebuffer label widths
for the four tabs, overview radius, enabled item route, courier/empty cargo,
automatic scheduling and the upgrade-page title. It opens the actual chooser
through the stock S2C prompt with all three types offered, checks the real
button texts, ordinals and inclusive/exclusive hitbox edges, and adds
`14-route-type-chooser.png`. The prompt fixture does not submit a route with
its synthetic token. The remaining glyphs in the existing PNGs can be
visually reviewed; this is not an OCR comparison of every string.

### Exact keys for the language owner

New keys only; use the English values verbatim to preserve the existing labels,
including uppercase resource choices and selector badges. Chinese is proposed.
Keep each `%s` in order: counts are current/max, coordinates are the unchanged
`x, y, z` string, route choice is route label/resource, courier choice is
name/location, and positive cargo is amount/name.

| Key | English | Suggested zh_cn |
| --- | --- | --- |
| `gui.resourcefulbees.colony_controller.title` | `Colony Logistics Controller` | `蜂群物流控制器` |
| `gui.resourcefulbees.colony_controller.tab.overview` | `Overview` | `概览` |
| `gui.resourcefulbees.colony_controller.tab.routes` | `Routes` | `路线` |
| `gui.resourcefulbees.colony_controller.tab.couriers` | `Couriers` | `信使蜂` |
| `gui.resourcefulbees.colony_controller.tab.upgrades` | `Upgrades` | `升级` |
| `gui.resourcefulbees.colony_controller.radius` | `Radius: %s blocks` | `范围：%s 格` |
| `gui.resourcefulbees.colony_controller.operating_radius` | `Operating radius: %s blocks` | `工作范围：%s 格` |
| `gui.resourcefulbees.colony_controller.bee_limit` | `Bees: %s` | `蜜蜂上限：%s` |
| `gui.resourcefulbees.colony_controller.stored_bees` | `Stored bees: %s` | `已收纳蜜蜂：%s` |
| `gui.resourcefulbees.colony_controller.unknown` | `Unknown` | `未知` |
| `gui.resourcefulbees.colony_controller.route.count` | `Routes: %s / %s` | `路线：%s / %s` |
| `gui.resourcefulbees.colony_controller.route.limit` | `Routes: %s` | `路线数上限：%s` |
| `gui.resourcefulbees.colony_controller.route.empty` | `No routes configured.` | `尚未配置路线。` |
| `gui.resourcefulbees.colony_controller.route.select` | `Select a route.` | `请选择路线。` |
| `gui.resourcefulbees.colony_controller.route.selected` | `Selected route` | `选中的路线` |
| `gui.resourcefulbees.colony_controller.route.status` | `Status: %s` | `状态：%s` |
| `gui.resourcefulbees.colony_controller.route.enabled` | `Enabled` | `已启用` |
| `gui.resourcefulbees.colony_controller.route.disabled` | `Disabled` | `已停用` |
| `gui.resourcefulbees.colony_controller.route.resource` | `Resource: %s` | `资源类型：%s` |
| `gui.resourcefulbees.colony_controller.route.priority` | `Priority: %s` | `优先级：%s` |
| `gui.resourcefulbees.colony_controller.route.source` | `Source: %s` | `起点：%s` |
| `gui.resourcefulbees.colony_controller.route.destination` | `Destination: %s` | `终点：%s` |
| `gui.resourcefulbees.colony_controller.route.edit_source` | `Edit Source` | `修改起点` |
| `gui.resourcefulbees.colony_controller.route.edit_destination` | `Edit Destination` | `修改终点` |
| `gui.resourcefulbees.colony_controller.route.disable` | `Disable Route` | `停用路线` |
| `gui.resourcefulbees.colony_controller.route.enable` | `Enable Route` | `启用路线` |
| `gui.resourcefulbees.colony_controller.route.priority_up` | `Priority +1` | `优先级 +1` |
| `gui.resourcefulbees.colony_controller.route.priority_down` | `Priority -1` | `优先级 -1` |
| `gui.resourcefulbees.colony_controller.route.delete_warning` | `Delete this route? This cannot be undone.` | `删除这条路线？此操作无法撤销。` |
| `gui.resourcefulbees.colony_controller.route.delete_confirm` | `Confirm Delete` | `确认删除` |
| `gui.resourcefulbees.colony_controller.route.delete` | `Delete Route` | `删除路线` |
| `gui.resourcefulbees.colony_controller.route.unknown` | `Unknown route` | `未知路线` |
| `gui.resourcefulbees.colony_controller.route.number` | `Route %s` | `路线 %s` |
| `gui.resourcefulbees.colony_controller.route.choice` | `%s - %s` | `%s — %s` |
| `gui.resourcefulbees.colony_controller.route.badge_disabled` | `%s [Disabled]` | `%s［已停用］` |
| `gui.resourcefulbees.colony_controller.route.badge_not_courier` | `%s [Not Courier]` | `%s［非信使路线］` |
| `gui.resourcefulbees.colony_controller.route.unassigned` | `Unassigned` | `未分配` |
| `gui.resourcefulbees.colony_controller.route.none` | `None (Idle)` | `无（空闲）` |
| `gui.resourcefulbees.colony_controller.route.deleted` | `Deleted route` | `路线已删除` |
| `gui.resourcefulbees.colony_controller.courier.count` | `Couriers: %s / %s` | `信使蜂：%s / %s` |
| `gui.resourcefulbees.colony_controller.courier.registered_count` | `Registered couriers: %s / %s` | `已登记信使蜂：%s / %s` |
| `gui.resourcefulbees.colony_controller.courier.empty` | `No couriers registered.` | `尚未登记信使蜂。` |
| `gui.resourcefulbees.colony_controller.courier.select` | `Select a courier.` | `请选择信使蜂。` |
| `gui.resourcefulbees.colony_controller.courier.name` | `Courier: %s` | `信使蜂：%s` |
| `gui.resourcefulbees.colony_controller.courier.location` | `Location: %s` | `所在位置：%s` |
| `gui.resourcefulbees.colony_controller.courier.state` | `State: %s` | `状态：%s` |
| `gui.resourcefulbees.colony_controller.courier.assigned` | `Assigned route: %s` | `已分配路线：%s` |
| `gui.resourcefulbees.colony_controller.courier.cargo` | `Cargo: %s` | `货物：%s` |
| `gui.resourcefulbees.colony_controller.courier.cargo_amount` | `%s %s` | `%s %s` |
| `gui.resourcefulbees.colony_controller.courier.scheduling` | `Scheduling: %s` | `调度：%s` |
| `gui.resourcefulbees.colony_controller.courier.manual` | `Manual` | `手动` |
| `gui.resourcefulbees.colony_controller.courier.automatic` | `Automatic` | `自动` |
| `gui.resourcefulbees.colony_controller.courier.switch_automatic` | `Switch to Automatic` | `切换为自动` |
| `gui.resourcefulbees.colony_controller.courier.switch_manual` | `Switch to Manual` | `切换为手动` |
| `gui.resourcefulbees.colony_controller.courier.preferred` | `Preferred route:` | `首选路线：` |
| `gui.resourcefulbees.colony_controller.courier.choice` | `%s [%s]` | `%s［%s］` |
| `gui.resourcefulbees.colony_controller.resource.item` | `ITEM` | `物品` |
| `gui.resourcefulbees.colony_controller.resource.fluid` | `FLUID` | `流体` |
| `gui.resourcefulbees.colony_controller.resource.energy` | `ENERGY` | `能量` |
| `gui.resourcefulbees.colony_controller.location.active` | `Active` | `活动中` |
| `gui.resourcefulbees.colony_controller.location.stored` | `Stored` | `已收纳` |
| `gui.resourcefulbees.colony_controller.location.unloaded` | `Unloaded` | `未加载` |
| `gui.resourcefulbees.colony_controller.location_badge.active` | `ACTIVE` | `活动中` |
| `gui.resourcefulbees.colony_controller.location_badge.stored` | `STORED` | `已收纳` |
| `gui.resourcefulbees.colony_controller.location_badge.unloaded` | `UNLOADED` | `未加载` |
| `gui.resourcefulbees.colony_controller.state.idle` | `Idle` | `空闲` |
| `gui.resourcefulbees.colony_controller.state.traveling_to_source` | `Traveling To Source` | `前往起点` |
| `gui.resourcefulbees.colony_controller.state.picking_up` | `Picking Up` | `正在取货` |
| `gui.resourcefulbees.colony_controller.state.traveling_to_destination` | `Traveling To Destination` | `前往终点` |
| `gui.resourcefulbees.colony_controller.state.delivering` | `Delivering` | `正在交付` |
| `gui.resourcefulbees.colony_controller.state.returning` | `Returning` | `正在返回` |
| `gui.resourcefulbees.colony_controller.state.blocked` | `Blocked` | `受阻` |
| `gui.resourcefulbees.colony_controller.state.waiting_for_route_update` | `Waiting For Route Update` | `等待路线更新` |
