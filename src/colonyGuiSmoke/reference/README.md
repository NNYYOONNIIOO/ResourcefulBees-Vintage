# Fixed 26.3 Controller reference capture

## Read-only preflight

```powershell
$ref = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\colonyGuiSmoke\reference'
$py = "$env:USERPROFILE\.cache\codex-runtimes\codex-primary-runtime\dependencies\python\python.exe"
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
& $py -B "$ref\preflight.py" --baseline source-rebuild-26.3 --client-jar $client --profile full
& $py -B "$ref\test_preflight.py"
```

Python 3.12+. Preflight does not start Java or Gradle, take the slot or fetch anything. Exit `2` means blocked with no staging plan; exit `0` means **inputs verified, not launched**. `--build` expects `moddev`, `libs`, `classes/java/main`, and `resources/main`. `--version-json` and `--java-home` select existing input paths. The official Mojang client (`41,483,720` bytes, SHA-1 `e877b6a07acd633fb3bb475002175cec036e7b87`) is checked as provenance and is **not** the launched classpath jar.

- **`historical` (default):** unchanged historical patched SHA-256 `f54f851487025489c782acf64dacc36cfee5cc6b65276c1ba1e620ec50d5cd2c` from `e3301dd:observe.py`. Still rejects the rebuilt patched JAR, does not accept its extra VM flags, and distinguishes the archived ModDev index from the official Mojang index. `254b7a7:run.py` supplies the Olympus/JEI pins.
- **`source-rebuild-26.3` (explicit):** uses the separate patched SHA-256 `c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c`. It requires [the exact local source-rebuild handoff](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/source-rebuild-26.3/controller-client-ready.json), SHA-256 `92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c`. It verifies the three unmodified native ModDev argfiles, the JDK, all 121 classpath JAR hashes and startup class origins against that handoff, both exploded RB source sets against the matching RB JAR, the fixed universal/Olympus/JEI pins, and all 5,149 official index `34` asset objects. It uses a `file:` URI for the same pinned `clientLog4j2.xml` on Windows; it does not edit native argfiles or run the generated `runClient.cmd`.

## Native capture batch

| ID | PNG | Live checkpoint |
| --- | --- | --- |
| `01` | `01-overview-empty.png` | Fresh Controller. Radius `16`, route and courier capacities `2`, stored bees `0`. |
| `02` | `02-routes-empty.png` | Routes tab shows the empty selector from the live menu. |
| `03` | `03-couriers-empty.png` | Couriers tab shows the empty selector and details. |
| `04` | `04-courier-automatic.png` | One active, idle, automatic Courier Bee with UUID `00000000-0000-0bee-0000-000000000001`, no assignment or cargo, and seven synchronized routes. |
| `05` | `05-routes-unscrolled.png` | Routes tab shows `7 / 8` and the initially selected enabled item route with priority `5`. |
| `06` | `06-route-dropdown-scrolled.png` | Native Olympus popup at scroll `44`; the last option is visible and Route 1/details are unchanged. |
| `07` | `07-route-actions-scrolled.png` | Through the still-open popup, pick the original seventh UUID after reordering. It now displays as `Route 6 - ITEM`; native details drag reaches the action buttons. |
| `08` | `08-route-confirmation.png` | Priority and disable synchronize for that UUID; capture the inline prompt before deletion. Cancel retains it; a second prompt and explicit Confirm remove only that UUID. |
| `09` | `09-manual-preferred-route-dropdown.png` | Manual scheduling confirmed on both sides. Capture the real preferred list, including any viewport clipping, before choosing an option. |
| `10` | `10-courier-manual-synced.png` | The native input selects `Route 5` (UUID `00000000-0000-00c0-0000-000000000006`); the server and live client menu agree. Preference is not dispatch. |
| `11` | `11-upgrades-before.png` | Upgrades tab enables 39 slots. Route slot has two upgrades for capacity `8`. Player hotbar index `1` holds the radius upgrade and the controller radius remains `16`. |
| `12` | `12-upgrades-synced.png` | The actual slot gesture installs the item and clears hotbar index `1` and the cursor. Both sides show radius `32`. |
| `13` | `13-reopened-overview.png` | Native `Edit Source` closes the menu and arms the actual offhand Dipper; another block use opens a new menu on Overview, with `32`, `6 / 8`, `1 / 2`, `0` retained. |

`--scenes 04` requests a single automatic checkpoint; `--scenes 01,02,03,11` exercises all four tabs. The default stays `01,02,03,04,05,11`. `05` and `11` alone can use the route fixture with zero couriers. `--scenes 06,07,08` selects the route journey; `--scenes 08` runs its prerequisite gestures without taking `06/07`. `--scenes 09,10,12,13` runs the full route prefix through verified deletion, then the continuation. Omitted screenshots are not silently substituted. For `11` and `12` the fixture also checks real slot contents; a photo alone is not an item-sprite or slot-input equivalence claim.

### Upstream entry points

- `ColonyControllerBlock.useWithoutItem` runs on the integrated server player and opens the normal `ColonyControllerMenu` only after the client has observed the newly placed `ColonyControllerBlockEntity`. The fixture clicks the existing Olympus radio buttons through `ColonyControllerScreen.mouseClicked(MouseButtonEvent, boolean)` and `mouseReleased`. The screen's `onTabChanged` calls `menu.setActiveTab` and sends `SetColonyControllerTabPacket`.
- `ModItems.COLONY_ROUTE_UPGRADE` enters `getUpgradeInventory().insert` through a NeoForge `Transaction`. `addRoute` uses the Forge fixture's `UUID(0xC0, 1…7)`, two upward-facing chests at controller east `3` and `5`, item transport, priority `5`, route `2` disabled and route `3` instant. `BuiltInRegistries.ENTITY_TYPE` resolves the native `resourcefulbees:courier_bee`. `EntityType.create`, `ServerLevel.addFreshEntity` and `recruitOrTransferCourier` produce the real server courier. `BeeSetup` registers `default_bees/courier.json` with the `_bee` suffix and reads the courier trait.
- `ColonyControllerMenu.broadcastChanges` sends `SyncColonyRoutesPacket` and `SyncColonyCouriersPacket`. The probe reads the client menu's resulting snapshots and inventory gates. `ColonyControllerScreen.containerTick` refreshes the panels from those values. The fixture reads the actual route and courier selections and the pinned Olympus `TextWidget.text` for the expected visible labels. It waits two subsequent `ScreenEvent.Render.Post` events. It checks canvas color and text ink in the untouched native `Screenshot.grab` output before recording its SHA-256. The receipt records realized tab and slot geometry, mouse position and the `04` courier. It needs visual review of selection, labels, clipping and occlusion.

- [ControllerJourney.java](ControllerJourney.java) drives `ContextMenu.mouseClicked/mouseDragged/mouseReleased`, then the native `LayoutWidget` details scrollbar through `ColonyControllerScreen`. The fixture reads widget bounds, scroll offsets, button labels and selection; it does not set that state or invoke packet handlers. The one server-only perturbation is the Forge-matching `removeRoute`/`addRoute` move of disabled UUID 2 while the popup remains open. Natural `UpdateColonyRoutePacket` effects are checked using integrated-server futures and the synced client menu, including route order, priority, enabled flag and unchanged endpoints. The screenshot callback hashes only actual framebuffer PNGs; the `08` capture isn't successful until the subsequent Cancel/Confirm path is witnessed.

## Serial capture: slot owner only

Obtain an explicit lease from the shared slot owner before starting the runner or preparing a game directory. Both launchers now atomically reserve `D:\codex\2026-12-01\qi-wa\work\forge-validation\run\rb-active-instance`. The source-rebuild build and evidence root stay under `colony-controller-ui`; archived captures and the ready manifest retain their original provenance and old slot path. `--start-delay` optionally gives the caller a coordination window *after* the runner reports its atomic slot claim. Use a new `rb26-…` basename on every attempt. Neither command runs Gradle.

```powershell
# Same $py, $ref, $client as the preflight above. Run in order, not in parallel.
& $py -B "$ref\run-reference.py" --baseline source-rebuild-26.3 --client-jar $client --profile full `
    --scenes 06,07,08 --receipt-name rb26-routes-full-next --start-delay 30
if ($LASTEXITCODE -ne 0) { throw 'Full capture did not complete; check its receipt before taking the slot' }
& $py -B "$ref\run-reference.py" --baseline source-rebuild-26.3 --client-jar $client --profile compact `
    --scenes 06,07,08 --receipt-name rb26-routes-compact-next --start-delay 30
```

The runner redoes the preflight, claims the slot via `runtime_slot`, compiles and packages just the sidecar with Java 25, and starts the genuine DevLaunch / FML client on the existing Windows private desktop. Evidence is published under `…\colony-controller-ui\reference-captures\<receipt-name>`, never over an existing run. `receipt.json` binds the exact preflight, probe artifact, private child exit witness (`desktop.txt`), client logs, `controller-entry.json`, and original `receipt-screenshots/` PNGs by SHA-256. Clear the slot only after publication and a confirmed child exit; an unconfirmed JVM makes the runner retain the slot and diagnostics. A Java exit `0` by itself is insufficient: the fixture must complete the requested subset and the PNG hashes must match its manifest.

## Captured results (December 7, 2026)

Both reviewed source-rebuild runs produced `01`–`05` and `11`, exited `0` on the private desktop, and released the slot. They have the same sidecar source but separately built probe JARs; the two artifact hashes are **not** identical.

| Profile | Raw receipt | Receipt SHA-256 |
| --- | --- | --- |
| `full` `1024×768` | [rb26-full-r3](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-full-r3/receipt.json) | `1d47f2b2c54dfb6ca9fbdad311d57ac499639c2fe01d1122a4e36079fa2cf3bb` |
| `compact` `854×480` | [rb26-compact-r1](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-compact-r1/receipt.json) | `6b8dd0d236931aa76f0879109cf8077e72640518749626fc329778b9fc64ef70` |

Native `04` shows `1 / 2`, Active, Idle, Unassigned, Empty, Automatic and `Switch to Manual`. Its selected courier has a clipped native `entity_type.resourcefulbees.courier_bee` fallback, not the literal Forge label. In `11` the route stack renders as a missing-model sprite with count `2`; the radius item does too where the hotbar is visible. Both current logs report the missing route and radius upgrade item models. The modern canvas is `[128,42,256,300]` at full and `[85,-30,256,300]` at compact in GUI pixels; in compact the tab tops and menu hotbar are clipped. The JEI panel is outside the tested canvas. None of these pixels were replaced or cleaned up.

[Full r1](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-full-r1/receipt.json) is the retained fixture negative: opening during the placement task raced the client's block-entity update, causing container content to hit a zero-slot client menu. It exited `0` but captured nothing and `passed` is false. [Full r2](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-full-r2/receipt.json) captured all six after the synchronization fix; prefer r3, which also uses the strict handoff validation and working Log4j file URI.

### R28 route journey: `06`–`08`

| Profile | Raw receipt | Receipt SHA-256 | Confirmed PID / exit |
| --- | --- | --- | --- |
| `full` | [rb26-r28-routes-full-r2](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-r28-routes-full-r2/receipt.json) | `2dd3a13a475152bc1a95124ad5480c7a1ed64ddea3a5bedd8e6778ba5621ba97` | `18624 / 0` |
| `compact` | [rb26-r28-routes-compact](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-r28-routes-compact/receipt.json) | `21b9db5eedcd0ce44dff348de47cfb45a0dca767a522f633d043f71a95445b7d` | `13084 / 0` |

Both use the shared slot above, and the runner reclaimed it after confirming each child exit. Independent action evidence is `client.log`, `latest.log` and `controller-entry.json#/nativeActions` beside each receipt; original PNGs live in `receipt-screenshots/`. Full and compact have separately packaged fixture JARs, `961c4ad842b63f28937eb424076bdc07d60906c8956904ac1ca2a70c92b05a11` and `d19b3aa973485728f6479861c72ee8082b6c2b086d698728238fd4ba5d1d5988` respectively. The [offline raw-frame and action review](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/compare/source-rebuild-route-review-r28.json) binds both sides of every pair to receipt and PNG hashes. Its `matched` annotations mean same pictured state only. Modern outside wheel does **not** consume at the tested off-popup point, unlike Forge. Both preserve the popup's captured drag, stable selection UUID, and correct Cancel/Confirm behavior.

The retained [full attempt 1](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-r28-routes-full/receipt.json), SHA-256 `a7e56a51d6f19d582ba727394de440fc222665e3a001cb1e263f90524d2b19e8`, captured `06` but did not pass: the native container-level wheel did not reach the Olympus details scroll. The final sidecar exercises the genuine relative scrollbar drag instead. This negative was not overwritten or substituted for the r2 photos.

`captured_review_required` is raw capture success, not a Forge/26.3 parity verdict. The [comparison contract](../../../docs/COLONY_CONTROLLER_COMPARE.md) preserves observed state and differences. R28 was formally compared in `d7468fe3`; that enrollment does not cover any later receipt.

### Continuation `09/10/12/13` — actual captures, review required

Both are real captures on `source-rebuild-26.3`. The separate runs used the canonical slot, exited `0` with private-child confirmation, and released it. Their fixture JARs differ; compact was not repeated with the revised full probe. No comparison is enrolled here.

| Profile / PID | Receipt and SHA-256 | Probe JAR SHA-256 |
| --- | --- | --- |
| Full `1024×768` / `4040` | [rb26-controller-tail-full-r2](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-controller-tail-full-r2/receipt.json) `0d5a8c183423d11e21b30950381cfa7c15f03f0f33a9b08a3115664291c2dd13` | `91ce1ccdca81381fc6ad9ecb72bdb82a8ea3bdfcf1b39cb521f54ed0eb708b19` |
| Compact `854×480` / `30212` | [rb26-controller-tail-compact-r1](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-controller-tail-compact-r1/receipt.json) `25601a00e23f392aef2d6dcc6b6438a915172f222fb9867e1a56dd22e77090d1` | `80e46ff3a352f06a7ab49b109b38f51d5deea525626f101254b6a89819016cf8` |

- **`09/10`, full:** `ContextMenu.getChildAt` and `ListWidget.getChildAt` resolve GUI `(247,355)` to the native fifth button in its visible `202×17` region. Olympus closes the popup and rebuilds the background. The immediate selector is `None` (zero UUID) again, but the ordinary `SetCourierSchedulingPacket` effect later synchronizes `Route 5` (`00000000-0000-00c0-0000-000000000006`) to both sides. The probe checks both snapshots and the rebuilt control, not just that a screen accepted the press. The retained [full r1 negative](D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/reference-captures/rb26-controller-tail-full-r1/receipt.json) `ec0c8d761290749a8045604db916e5766f633b17cdee8ae7e419957ef3195d6f` saved `09` (PNG SHA-256 `8ef25f00f4444587ce33d426231ddb99e728dbb8cdcf291bb7f2ecee2bbd5813`) before its premature selector assertion failed; it does not prove a missing packet or serve as the `09` paired frame.
- **`09/10`, compact:** Olympus `BOTTOM_LEFT` shows `45 / 97` GUI pixels of the popup, with zero pixels of the fifth row even at maximum list scroll. The native Tab focus sequence `[0,1,2,3,4]` and Enter select the same synchronized `Route 5`; that is keyboard reachability, not the Forge short-window mouse action. Both remain Manual/Idle, with no assigned route or dispatch.
- **`12`, full and compact:** full's hotbar is visible, but `AbstractContainerScreen.mouseClicked` delegates to `Screen` first: the Olympus `LayoutWidget` wins the hit everywhere over the visible radius slot, including its one-pixel mouse hit halo. Compact's hotbar is below the viewport. Both actually hover the native radius slot and press its hotbar `2` binding (`ContainerInput.SWAP`), with distinct reasons `keyboard_hotbar_2_swap_widget_intercept` and `keyboard_hotbar_2_swap_clipped`. Both sides must confirm the real item installed, the hotbar and cursor empty, and radius `32`. The original screenshots show missing-model sprites for upgrades; the item identity comes from the slot witness, not the sprite. Neither run proves Forge's mouse pickup/place or secondary-tab protection during pickup.
- **`13`, both:** native `Edit Source` closes the old menu and arms the server offhand Dipper with the first route's `SOURCE` context. `MultiPlayerGameMode.useItemOn` opens a new Controller menu (`1 → 2`) showing the default Overview with radius `32`, routes `6 / 8`, couriers `1 / 2`, and stored bees `0`. This proves arming/close/reopen, not completing or queuing an endpoint replacement on modern.

The independent action JSON is `controller-entry.json#/nativeActions/continuation` beside each receipt (full SHA-256 `98a546e9a836dbb22588afda781e712923afa27d35eafda00d4bcfa7b8c84ed3`; compact `e5a4e4eadba2f9cd92f4ab8ba0f2317e75ac7eb6887c2b0c0f8961f75077dfe7`). Each bundle also retains `client.log`, `latest.log`, `desktop.txt` and the untouched `receipt-screenshots/` PNGs. The PNG SHA-256 values below were independently recomputed from disk:

| Original PNG | Full r2 | Compact r1 |
| --- | --- | --- |
| `09-manual-preferred-route-dropdown.png` | `67eb42cbf1d5c7d083d6673fa232be05c937030a333986c431a441ec4a5c72d9` | `9e3179542ebfc4cf9797086d324c24e9d2b565965c1d05367430205a2de66ff1` |
| `10-courier-manual-synced.png` | `569fa7762507feebe50c5432d8a372f055908b67f6b29467d2d47aaabaac5b6d` | `69b456f597b7a323d2721fc245f1dfdca6a6b4c0c8b0a8e72be4319ded1aadb5` |
| `12-upgrades-synced.png` | `ffa90931cc9dc582661986a41f6b7a91fd4ec9a8f3ec460294bfd8ae80bdc29e` | `9bda14e9ab948f662438eb3982281377d1a94c2390f4b3bc89d5c6b838892e6d` |
| `13-reopened-overview.png` | `3091e483506d1e09e051f714d641cd9a55cb75651d57940adb9a858a0cac3c14` | `9dd4efbb3c93ed96bab53e3d7769b5be5a69b08cb3e1d760639a460e72f22951` |

For a later, explicitly authorized rerun only, use the same `$py`, `$ref`, `$client` as the preflight above and a **new** receipt name. The completed full r2 / compact r1 are not rerun or overwritten:

```powershell
$common = @('--baseline','source-rebuild-26.3','--client-jar',$client,'--scenes','09,10,12,13')
& $py -B "$ref\run-reference.py" @common --profile full --receipt-name rb26-controller-tail-full-next
# Only with a compact lease, after confirming full JVM exit and slot release:
& $py -B "$ref\run-reference.py" @common --profile compact --receipt-name rb26-controller-tail-compact-next
```

Expect exit `0` with a confirmed JVM exit and every requested original PNG. If compact `10` alone cannot be reached even via native focus, exit `3` means `partial_capture_review_required` with `passed: false`, retained `09/12/13` and focus/geometric evidence, not a fully captured or matched run. Other failed checkpoints or unconfirmed exit cannot pass. Full r2's pinned Java 25 compilation and all 20 offline launcher/preflight tests passed before launch. No dependency, historical pin or comparator whitelist was changed.
