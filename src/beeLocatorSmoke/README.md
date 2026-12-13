# Bee Locator: Forge 1.12.2 smoke

For the standalone FFD 1.7.1 saved Nether biome check, use `run-release.py --saved-nether`
with `reobfBeeLocatorProbeJar`. The [locator search handoff](../../docs/LOCATOR_SEARCH_PARITY.md)
has the current cache inputs, shared-slot command, and exact receipt rows. This mode runs one
search point before and after Anvil reload and skips the candidate matrix below.

The commands below document earlier runs with mapped FFD file **9963505 / 1.7.0**.
Use the current FFD **9983436 / 1.7.1** handoff above for the saved Nether check.
The Forge probe uses **14.23.5.2859**, MCP `20171003-1.12`, and Java **1.8.0_202**. It creates
private real `WorldServer` instances and a player with a Netty `EmbeddedChannel`.
It runs the registered Forge locator channel and native item/recipe code, but
starts no client, socket, real login or normal dedicated server. The overridden
server `init()` throws if called; the init script rejects reused run profiles
and checks for no EULA or `server.properties`.

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
$scratch = "$work/ffd17-bee-locator-repro" # choose a new path
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$scratch/gradle-home" # seed a private Gradle 4.9 cache for offline runs
$env:JAVA_OPTS = '-Xmx1536m'
$env:JAVA_TOOL_OPTIONS = '-Dnet.minecraftforge.gradle.test_certs=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 -Dsun.net.client.defaultReadTimeout=4000'
$common = @('--offline', '--no-daemon', '--console=plain', '--max-workers', '2',
    '--project-cache-dir', "$scratch/project-cache", '-Dorg.gradle.jvmargs=',
    '-I', "$work/ffd-9963505-input/use-verified-ffd.init.gradle", "-PportWorkDir=$scratch/mapped")
.\gradlew.bat @common -I src/beeLocatorSmoke/run.init.gradle test `
    --tests com.teamresourceful.resourcefulbees.locator.BeeLocatorTest `
    --tests com.teamresourceful.resourcefulbees.advancement.LegacyRecipeBookTest beeLocatorSmoke
.\gradlew.bat @common build
python -B tools/legacy_languages.py --check
```

For the 26.3 reference vector, see `reference/README.md` in this directory.
The Forge observations are in `mapped/run/server/bee-locator-result.txt`,
including the final `PASS RB112 BEE LOCATOR` line. The probe uses:

- Real crafting lookup for `resourcefulbees:bee_locator` (end rod, iron,
  compass, comparator) and `resourcefulbees:crafting/bee_locator` (captured
  jars, wax, compass). Real RB and FFD bee captures are accepted by the latter;
  empty and display-only jars are rejected. The isolated recipe-book test
  separately checks the first recipe's end-rod trigger. Neither recipe uses
  a spyglass.
- Right-click and embedded play payloads for sorted Flat Plains choices,
  slot bounds, wrong item, unknown species, duplicate suppression, live
  binding and active status. The request uses real Forge channel decoding;
  outbound inventory data is serialized by actual `SPacketSetSlot(-2, ...)`.
- Origin `(-8,81,-24)` in Plains; competing legacy Extreme Hills chunks at
  `(-24,100,-40)` and `(-24,100,-8)`. The latter is also the player position
  when the worker runs. The second world post-tick binds the first of those
  two chunks. `BeeLocatorTest` compares all 39,601 cursor positions to the
  upstream ring order; the WorldServer test does not wait 39,602 ticks for a
  full exhaustion.
- Vanilla inventory NBT save to a compressed file and reload into another
  inventory; the searching flag only travels in the locator status payload.
  Success and miss send 3,000 ticks of survival cooldown; creative uses and
  slot/world/connection loss do not add cooldown. The offhand is slot 40.
- A range-one ocean miss safely skips the nonexistent spawn entry and clears
  only the old binding. For a fresh FFD Nether with seed 9963505, FFD's own
  biome source returns Warped Forest at `(-104,32,232)` but not at
  `(-104,112,232)`. The latter is a non-hit on the first sample; after
  cancellation the former binds the Warped Fungus Bee in dimension -1 on
  the first sample. Only the Forge post-world-tick event is dispatched;
  no Nether chunk is loaded. A closed connection at the known hit cannot
  overwrite the prior binding.

## Reobfuscated release

After `build` with the same `$common`, reobfuscate the separate test harness,
then point it at the already installed Forge 14.23.5.2859 libraries and the
original FFD 9963505 JAR. Despite the mod version suffix, `build` runs
`reobfJar` on the packaged RB JAR. The runner hashes the Forge, Vanilla and
FFD inputs, checks that the item method is remapped, compares the archived
model/texture and generated locales/recipes with the package, and launches
with exactly the RB release and original FFD in `mods/` (no dev FFD, JEI or
new runtime dependency). The test harness is on the launch classpath only.

```powershell
.\gradlew.bat @common -I src/beeLocatorSmoke/run.init.gradle -PbeeLocatorRelease `
    reobfBeeLocatorProbeJar verifyFfdMapping
python -B src/beeLocatorSmoke/run-release.py --java "$env:JAVA_HOME/bin/java.exe" `
    --forge-install "$work/forge-production" --ffd-jar "$work/ffd-9963505-input/official-9963505.jar" `
    --port-jar "$scratch/mapped/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$scratch/mapped/build/bee-locator-smoke/bee-locator-probe.jar" --scratch "$scratch/release"
```

`release/launch.json` records the actual JVM command and hashes;
`release/verified-results.json` records the exit, sentinel, staged mods and
absence of EULA/server-properties files. This is the same real `WorldServer`
vector, not a normal dedicated boot or a rendered release client.

The runner additionally compares the sorted species IDs in
`profile/bee-locator-candidates.tsv` to the fixed `reference/locator-domains.tsv`.
Default, Large Biomes and Amplified each match 18 candidates; Flat Plains,
Debug and fixed Plains each match 10. The standard Nether and End match 5
and 1 respectively. The FFD extended world is created with each actual
chunk generator (`legacy` and `modern_v1`), and both match the normal
Overworld's 18 IDs. Fixed Ocean independently has no candidates. The probe
asserts that opening each candidate menu does not add loaded chunks. This is
11 menu checks (10 paired with 26.3 and one Forge negative control), not a
claim of arbitrary seed, third-party biome source or per-position parity.

## Actual client on a private desktop (Windows)

Run from the repository root with the Java/Gradle/cache settings above.
Use an already seeded, private `GRADLE_USER_HOME` and a **new** scratch
path. Use the private-desktop helper; do not run `runClient` on the input
desktop. The environment flag is a launch guard, not a desktop switch.

```powershell
$gui = "$work/ffd17-bee-locator-client-repro" # must not exist
New-Item -ItemType Directory -Path $gui -ErrorAction Stop | Out-Null
@"
@echo off
cd /d "%RB_LOCATOR_REPO%" || exit /b 2
call gradlew.bat --offline --no-daemon --console=plain --max-workers 2 "--project-cache-dir=%RB_LOCATOR_SCRATCH%\cache" "-Dorg.gradle.jvmargs=" "-PportWorkDir=%RB_LOCATOR_SCRATCH%\port" -I "%RB_LOCATOR_PIN%" -I src/beeLocatorSmoke/client.init.gradle beeLocatorClientSmoke
if errorlevel 1 exit /b %ERRORLEVEL%
call gradlew.bat --offline --no-daemon --console=plain --max-workers 2 "--project-cache-dir=%RB_LOCATOR_SCRATCH%\cache" "-Dorg.gradle.jvmargs=" "-PportWorkDir=%RB_LOCATOR_SCRATCH%\port" -I "%RB_LOCATOR_PIN%" -I src/beeLocatorSmoke/client.init.gradle -PbeeLocatorClientRead beeLocatorClientSmoke
exit /b %ERRORLEVEL%
"@ | Set-Content -LiteralPath "$gui/verify.cmd" -Encoding Ascii
$spec = @{
    executable = (Join-Path $env:SystemRoot 'System32\cmd.exe')
    args = @('/d', '/c', 'verify.cmd')
    cwd = (Resolve-Path -LiteralPath $gui).Path
    environment = @{
        RB_LOCATOR_PRIVATE_DESKTOP = '1'
        RB_LOCATOR_REPO = (Get-Location).Path
        RB_LOCATOR_SCRATCH = (Resolve-Path -LiteralPath $gui).Path
        RB_LOCATOR_PIN = "$work/ffd-9963505-input/use-verified-ffd.init.gradle"
    }
}
[IO.File]::WriteAllText("$gui/gui-spec.json", ($spec | ConvertTo-Json -Depth 4))
python -B "$work/shelf-ffd-client-20261203/private-desktop.py" "$gui/gui-spec.json" "$gui/gui.log"
if ($LASTEXITCODE -ne 0) { throw 'Private Locator client smoke failed' }
```

In the first JVM, the client uses the offhand Locator against a real
integrated server over Forge's local play channel. The probe drives the
production chooser/button callbacks, observes the searching tooltip and
updated slot, and compares the actual rendered overlay with an unbound
baseline. The flat-world fixture binds Zombee at `(-40,70,-40)` from
`(8,70,8)`, at horizontal distance 96. The second JVM opens the saved
world, checks the same offhand binding and confirms there is no stale
search marker. Under `port/run/client`, expect `PASS RB112 LOCATOR CLIENT WRITE`
and `PASS RB112 LOCATOR CLIENT READ` in the two phase text files, plus
`locator-hud-idle.png` and `locator-hud-bound.png`. This covers local play in
the mapped client, not TCP login or an obfuscated client.

## Stock Forge release client (SRG, private Windows desktops)

The same client fixture can run against the reobfuscated RB package on
stock Forge 14.23.5.2859. The init script's release mode is **build-only**;
it puts the reobfuscated probe in a separate test JAR, not in the port JAR.
The launcher reuses the stock-client staging helper under
`src/smoke/fixtures/honey-boating`, reading the pinned installer, libraries,
vanilla client, assets and natives from local inputs. Use Python 3.11+ and
the Java 8, private cache and `$common` settings above.

```powershell
.\gradlew.bat @common -I src/beeLocatorSmoke/client.init.gradle -PbeeLocatorClientRelease `
    build reobfBeeLocatorClientProbeJar verifyFfdMapping
python -B src/beeLocatorSmoke/run-client-release.py --java "$env:JAVA_HOME/bin/java.exe" `
    --gradle-home "$env:GRADLE_USER_HOME" --installer "$work/forge-1.12.2-14.23.5.2859-installer.jar" `
    --port-jar "$scratch/mapped/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --ffd-jar "$work/ffd-9963505-input/official-9963505.jar" `
    --probe-jar "$scratch/mapped/build/bee-locator-client-smoke/bee-locator-client-srg.jar" `
    --private-launcher "$work/shelf-ffd-client-20261203/private-desktop.py" --scratch "$scratch/srg-client"
```

The launcher checks that both JARs have SRG bytecode and stages only the RB
release, the original FFD 9963505 distribution, and the test mod. Each
client checks Forge's actual mapping environment and the loaded mod paths.
Two private JVMs share only the new test profile; the first uses the real
chooser and records the rendered HUD and save, and the second reloads the
saved world and verifies the same offhand binding without a searching flag.
Expect `PASS RB112 LOCATOR CLIENT WRITE` and `PASS RB112 LOCATOR CLIENT READ`
in `client/bee-locator-client-*.txt`. `verified-results.json` records hashes,
private desktop logs, JVM exits and evidence paths; `write-spec.json` and
`read-spec.json` contain the exact launch arguments. No dedicated boot, EULA,
visible-client fallback or TCP login is involved.

## Parity boundaries

The search queries the existing RB natural spawn list of the actual sampled
biome, not a bee entity, spawn light check or nest. The menu uses the exact
fixed 1.12 biome or the shipped FFD modern Nether biomes where those are
available. Variable legacy generators have no public `possibleBiomes()`
registry set; their menu uses the installed RB spawn pools for the projected
region and can list a species that a particular seed, customized generator
or modded biome source never supplies. This affects the offered choices,
not the search's per-sample eligibility. Unknown IDs are rejected before
creating work; missing categories are safe misses; a moved locator does
not retain the pinned version's stale search indicator.

The item model and PNG are the archived upstream bytes. The GUI/HUD is a
legacy client screen and overlay, not a copy of the modern widget renderer.
The HUD prefers the main hand, shows X/Z, biome and horizontal Manhattan
distance, or the stored dimension when in a different one. In `zh_cn` the
inventory title key
`item.resourcefulbees.bee_locator.name` is `蜜蜂定位器`.
