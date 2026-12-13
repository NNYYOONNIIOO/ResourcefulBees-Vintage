# Honey Dipper pending-route retry — stock Forge 1.12.2

This runner launches **only the pending-retry scenario**, once at 1024 × 768 / GUI scale 2 / `en_us`. The old chooser fixture remains in the probe source but is not activated or recaptured. No `runClient`, new instance, Olympus, comparison screenshot, or FFD 1.7.0 run is needed.

## Main window: coordinated build, then one leased stock run

Add `-I "$repo\src\dipperRouteGuiSmoke\build.init.gradle"` and `dipperRouteSrgProbeJar` to the existing main-window build. Do not run a second Gradle against the shared cache. A matching SRG port and probe are both required; if already built, skip the build block. The path in `build/libs` must hold the **reobfuscated** candidate produced by that batch, not the mapped development output.

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-XX:-UsePerfData -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$env:TEMP"
$ga = @('--offline', '--no-daemon', '--console=plain', '--max-workers=2', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-PportWorkDir=$v\port-build", "-Drb.pinnedMaven=$v\inputs\maven",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$repo\src\dipperRouteGuiSmoke\build.init.gradle")
Push-Location -LiteralPath $repo
try {
    .\gradlew.bat @ga verifyFfdMapping build reobfJar dipperRouteSrgProbeJar
    if ($LASTEXITCODE -ne 0) { throw 'Dipper SRG batch failed' }
} finally { Pop-Location }
```

After main approves the shared lease, use a new receipt name if the one below already exists:

```powershell
python -B "$repo\src\dipperRouteGuiSmoke\run-release.py" `
    --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
    --installer "$v\inputs\forge-installer.jar" `
    --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --ffd-jar "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar" `
    --probe-jar "$b\dipper-probe\srg\rb-dipper-route-gui-probe.jar" `
    --private-launcher "$repo\src\smoke\tools\win_private_desktop.py" `
    --scratch "$v\run" --receipt-name dipper-pending-ffd171-r1.json
if ($LASTEXITCODE -ne 0) { throw 'Inspect the pending-retry receipt before doing anything with the slot' }
```

The runner pins the official Forge 14.23.5.2859 installer and the unmodified FFD 1.7.1 / **9983436** bytes, checks the built SRG entrypoints, and reserves only `run/rb-active-instance`. The child uses the existing cache and keeps its profile, home, natives and temp inside that lease. On confirmed child exit it publishes the nonce-bound six-row `-actions.tsv` and JSON under `receipts`, including input/trace/save SHA-256 values. It removes its own runtime only **after** publishing the receipt. A launch timeout or missing exit witness preserves the lease. The first stock result is recorded below.

## What the single scene verifies

1. A stock AI courier picks up 13 iron ingots from the original chest. The fixture fills the original destination with sticks after pickup and queues the first **destination** edit. It never changes the courier's delivery state or NBT. The real Controller opens; the Routes tab is clicked and a pending active route is drawn before the Edit Source hitbox is clicked.
2. The GUI closes and the client receives the localized `edit_source_selected` system chat. Both sides must hold the same source-edit marker. The client ray-tests the valid replacement furnace's west face and invokes `PlayerControllerMP.processRightClickBlock`; the server must send `edit_endpoint_rejected` and leave the whole edit marker and route revision unchanged. Client-side `SUCCESS` is prediction, not evidence that the server accepted the click.
3. Once the real courier reaches the full receiver and is blocked, the fixture frees storage. The original 13 ingots must reach the **old** chest, not the new destination. Normal ticks apply the first edit. Without reopening or reselecting, the client uses the same Dipper and furnace again; it must receive `edit_endpoint_queued`, clear the marker, and preserve the first edit with exactly one further queue and one application. The final revision is checked over ten further world ticks.

The probe uses the native screen mouse handler and native client block-use method; it does not inject their packets, call `beginEdit` / `onItemUseFirst` on behalf of either input, or claim OS mouse input. Initial world setup and the first pending edit are fixture setup. This is a single Forge release behavior check, not a modern comparison or pixel claim.

Offline runner contract tests (pure inputs and mocked slot/child lifecycle):

```powershell
python -B "$repo\src\dipperRouteGuiSmoke\test_run_release.py" -v
```

## R44 stock result

The fixed 1.7.1 client built from R43 passed only this scenario. The real GUI showed the pending edit at tick 78 and armed a source edit at tick 81. A real client right-click was refused at tick 137 without losing the edit or changing revision 2. At tick 160 the courier completed the old trip; the original chest received all 13 iron ingots. Retrying with the same tool without reselection then applied exactly one additional edit (revision 5, tick 190). The protected input and six-row action trace were verified after the client exited `0`; the slot was reclaimed. Fourteen Python contract tests also passed. This is not a rerun of the original chooser or a cross-version screenshot.

[Receipt](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/dipper-pending-ffd171-r44.json) SHA-256 `bfb43763d4ffd360f2a5dd8f582bb29543b9b2153832eb5057c1fa9d084f121c`; [actions](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/dipper-pending-ffd171-r44-actions.tsv) SHA-256 `e77eba900c0556b95b07cd1e4b1f9b431858741b07815089491f8c8e7e045d56`. Port `594d2284a843af98fa88ba095d02b55ad044ba82b2d866d3569c7c385bd814ec`, probe `c5d88ca106772076892908532aec58ca7b70246ff5a6cc42a7c5bc38a1cade8a`.
