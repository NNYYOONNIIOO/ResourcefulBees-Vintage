# 26.3 creative tabs on Forge 1.12.2

Reference: fixed Minecraft 26.3, Resourceful Bees `2.0.1-alpha.1` (JAR SHA-256
`c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7`). The source
is `common/registries/minecraft/ModCreativeTabs.java` in the fixed checkout.
ResourcefulLib `6.0.1` implements `addAndSortRegistries` by flattening all
supplied registries and sorting the combined stream by the full item ID string.
It does not group the entries by subtype before emitting them.

| Tab | Contents on the port | Icon with FFD 9963505 |
| --- | --- | --- |
| Main | The explicit 26.3 sequence, with the two dev foods prepended only if `enableDevBees` was enabled at startup and the ten A-Pick-O books appended after Pollen | Honey Dipper |
| Hives | Registered nest item forms sorted by full ID, then Apiaries 1–4 and Flow Hive | FFD Beehive |
| Honey | Registered bottle, solid block and bucket item forms, globally sorted by full ID | FFD Honey Bottle |
| Combs | Registered combs and their optional item blocks, globally sorted by full ID | FFD Honeycomb |
| Spawn Eggs | Registered Resourceful Bees species' egg items, sorted by full ID | Real `minecraft:spawn_egg` variant targeting FFD's bee |

The dynamic tabs include startup definitions from other namespaces, not just
bundled variants. In Forge 1.12.2 those registries are fixed at startup; a
world resource reload is not item registration. The tab list is rebuilt from
registered items on use. Empty categories are not installed at startup, since
Forge 1.12.2 has no equivalent to the 26.3 screen's empty-tab filter. Item-backed
Honey comes from the mod's own registrations: for example its real `honey_bucket`
is listed; the FFD icon alone does not add the FFD bottle to the contents.

No items, models, assets or translations are registered/replaced by the tab
code. The independently registered Bee Locator and all five waxed tools occupy
the original Main slots after merging their slices. The ten Hive Break books are
fresh vanilla enchanted-book stacks with a single stored level I–X. They are not
reassigned to the Resourceful Bees namespace or taken out of vanilla search.
The two machine and glass groups keep the same membership as in the initial port.
Because the pinned FFD backport has no separate bee spawn-egg item, the icon
uses the existing tagged legacy stack. If that FFD egg variant is unavailable,
the icon is empty rather than a different bee species.

## Forge lifecycle and integration

`ModelRegistryEvent` runs on the physical client after item registration and
before Minecraft builds its creative search index. The tab code sets the primary
creative group there, including the underlying block for `ItemBlock`; custom
ordered lists alone do not make an item appear in typed search. The two dev foods
also lose the default `ItemFood` Foodstuffs group when dev bees are off, without
unregistering them. Selected items move out of their previous vanilla groups;
unrelated entries keep their existing groups. The five shared hive/Apiary entries appear on both tabs,
but Forge 1.12.2 search can show only one primary group label, so Main wins for
those entries. Pagination and tab chrome are Forge's, not modern NeoForge's.
Dedicated registration, recipes and other gameplay are unmodified.

When integrating with the separate Honey Glass client smoke, keep the item ↔
block identity check and change the assertion on `getCreativeTab()` from
`CreativeTabs.BUILDING_BLOCKS` to the Main label (`resourcefulbees`). Both glass
items are explicitly on Main in 26.3, not on Honey. The locale, texture, model,
render-layer and recipe assertions should remain unchanged. The sidecar does
not edit that probe or the old headless tests of registration defaults.

## Opt-in private-client acceptance

Use Forge `14.23.5.2859`, Java 8u202, and the official FFD **1.7.1 / 9983436**
Maven input from the [read-only FFD preflight](../../docs/R83_FFD171_OPERATOR_PINS.md).
The opt-in init script stages the smoke mod and the development path uses mapped
FFD. Run one mode at a time, only after the coordinated build is idle and the
operator has the runtime slot. These runs open singleplayer creative inventory
on fresh flat saves, not a dedicated server, and do not create or accept EULA.

```powershell
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
# Archive the result and free the same slot before changing modes.
$mode = 'builtin'
.\src\creativeTabsSmoke\run-client.ps1 -Scratch $slot `
    -JavaHome $env:JAVA_HOME -GradleHome $gradleHome -FfdInputDir $v `
    -PrivateDesktopLauncher $privateLauncher -Mode $mode
```

- `builtin`: normal built-in definitions and dev foods/bees enabled.
- `external`: built-in definitions plus the existing `smokepack:orchard/…`
  fixture (three honey forms, comb without a block, egg) and dev foods/bees disabled.
- `minimal`: no generated/default, dev, supporter or external definitions;
  Main, Hives and Honey stay visible (Honey has the registered base bucket),
  while empty Combs and Spawn Eggs do not appear.

The probe opens the stock `GuiContainerCreative`, clicks Forge's page arrow and
actual tab hit regions, and observes a rendered frame before checking each
`ContainerCreative.itemList`. It checks ordered IDs and single default stacks,
visible grid slots, icons with a real baked model, the exact Main/Hives overlap,
and both empty and typed search results. `desktop.txt` records the separate
Win32 desktop and process exit; `port/run/client/creative-tabs-result.txt` ends
with `PASS: creative-tabs mode=<mode>` on success.

### Recorded evidence

The final private-client runs all exited 0. Each directory under
`D:\codex\2026-12-01\qi-wa\work` has `desktop.txt`, `client.log`, and the probe
report at `port/run/client/creative-tabs-result.txt`:

| Scratch directory | Main / Hives / Honey / Combs / Spawn Eggs | Search, unique tab entries | Sentinel |
| --- | --- | --- | --- |
| `agent-creative-tabs-9963505-builtin-final` | 60 / 73 / 10 / 38 / 30 | 206 | `PASS: creative-tabs mode=builtin` |
| `agent-creative-tabs-9963505-external-final` | 58 / 73 / 7 / 35 / 27 | 195 | `PASS: creative-tabs mode=external` |
| `agent-creative-tabs-9963505-minimal-final` | 58 / 73 / 1 / hidden / hidden | 127 | `PASS: creative-tabs mode=minimal` |

On the requested base, `LegacyRecipeBookTest` reports two unknown Honey Glass
items because its isolated registry fixture lacks those registrations. The exact
failure also reproduces in the untouched `62c2174` clone
(`agent-creative-tabs-9963505-baseline/build.log`). In a separate scratch copy of
later main `0aed6b7` (which has the fixture registrations) with the same tab
source, `test verifyFfdMapping jar` passed all 385 tests and `reobfJar`; the release
JAR contained the tab classes and no probe. See
`agent-creative-tabs-9963505-main-integration/build.log`. This scratch build did
not run or edit the separate Honey Glass client smoke.


## SRG release-client acceptance

This is distinct from the mapped `runClient` checks above. Use an existing
**reobfuscated** production port JAR (after `reobfJar`), not the compiler output
or the probe-build checkout as the client classpath. The runner stages the port
without modification, the original FFD 1.7.1 / 9983436 SRG JAR, and a separate
reobfuscated probe into each fresh `mods/` directory. Only the `external` probe
JAR carries the three existing `smokepack` fixture definitions. The two probe
JARs are test-only and are not tasks of the production build.

Run from the checkout root. Use the **current Vintage** reobfuscated port, the
local Forge 2859 installer and populated Windows cache (including the 1.12 asset
index and `minecraft/lang/zh_cn.lang` for the Chinese checks), 64-bit Java 8,
Python 3.11+, and the existing Win32 private desktop helper.
Use the same FFD preflight variables. For a rebuild, choose an approved
external build path and wait for the coordinated build to be idle. The helper
must accept `spec.json client.log`, launch on a desktop other than the input
desktop without switching it, wait for the child, and return its exit code;
there is no visible fallback.

```powershell
$build = 'D:\path\to\approved-external-build'
$port = (Resolve-Path -LiteralPath $env:RB_VINTAGE_RELEASE_JAR -ErrorAction Stop).Path # set to the reobfuscated Vintage JAR
$env:GRADLE_USER_HOME = $gradleHome
$env:GRADLE_OPTS = '-Xmx2G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$v\tmp -Dnet.minecraftforge.gradle.test_certs=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 -Dsun.net.client.defaultReadTimeout=3000"
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=' `
    @ffdGradleArgs -I src/creativeTabsSmoke/client.init.gradle `
    --project-cache-dir "$build\cache" "-PportWorkDir=$build\port" -PcreativeTabsRelease creativeTabsReleaseProbes
if ($LASTEXITCODE -ne 0) { throw 'SRG probe build failed' }
# Launch only after the operator has the one runtime slot.
if (Test-Path -LiteralPath $slot) { throw "Release validation slot is not empty: $slot" }
$probes = "$build\port\build\creative-tabs-probe"
python -B .\src\creativeTabsSmoke\run-client-release.py `
    --java "$env:JAVA_HOME\bin\java.exe" --gradle-home $gradleHome `
    --installer $forgeInstaller --port-jar $port `
    --ffd-jar $ffdJar --probe-jar "$probes\creative-tabs-srg.jar" `
    --external-probe-jar "$probes\creative-tabs-external-srg.jar" `
    --private-launcher $privateLauncher --scratch $slot `
    --mode builtin --locale en_us --locale zh_cn --live-reload
if ($LASTEXITCODE -ne 0) { throw 'SRG client acceptance failed' }
```

The command creates two independent clients with fresh English and Simplified
Chinese options (no shared game directory, account or world). `--live-reload`
also uses Forge's language-only resource reload in each running client, then
checks the other language's tabs in that same world and opens a fresh real Mods
menu. Omit `--live-reload` for just the cold boots, omit `--locale` for the
original English default, and omit `--mode` for all three content profiles.
`--mode` and `--locale` can both be repeated. `builtin` and `external` check all
five tabs; `minimal` verifies the three visible tabs and keeps the old
empty-category checks. Existing contents, icons, paging, slots and search
checks run once per cold boot.

The probe clicks the main menu's Mods button, filters the stock Forge list and
observes the full Resourceful Bees row drawn on screen. It checks the active
locale and `mod.resourcefulbees.name`, then clicks and hovers the real creative
tabs. Each `Tab branding:` line reports the literal foreground and tooltip
texts, the loaded `FontRenderer`'s raw `heading_px`, the stock unpadded-right
budget `panel_px` (195−8 = 187 GUI pixels), and `rendered_px` after any model-view
scale. `overhang_px` is the distance that the painted text advance crosses the
panel's right edge, not a pixel analysis of glyphs or a screenshot. Panel
overhang and viewport clipping both fail the probe.
The `Forge Mods:` line records the actual visible name and its font width, so a
name shortened by Forge's list width cannot pass.

The runner verifies that Forge runs in SRG and all three mods come from staged
JARs. It requires an exit code of zero, the original per-profile `PASS` and the
exact requested `BRANDING PASS` records, and rejects EULA or server properties
files. On success it writes `verified-results.json` with hashes and evidence
paths. For two startup locales, inspect
`<scratch>/<locale>/<mode>/client/creative-tabs-result.txt`; a single startup
locale retains the old `<scratch>/<mode>/client/creative-tabs-result.txt` layout.
These are singleplayer clients, not dedicated servers. The evidence below
predates the Vintage branding check; use its matching historical probe
(`cce092f` for `229485b`), not this runner, to replay it.

### Frozen release evidence

- The read-only input is main `229485b94522a86862bb0378edee19c21e1cecb2`.
  The JAR filename ends in `-dev.jar`, but the frozen build log records
  `:reobfJar` and `BUILD SUCCESSFUL`. Its SHA-256 is
  `2c5ef32fab1cda043b3fd8e75624de13df12d5d72ebeee686791c5ab195b2723`.
- Both probe reobfuscation tasks passed. Build log:
  `D:\codex\2026-12-01\qi-wa\work\agent-creative-tabs-srg-229485b-build\build.log`.
  The existing mapped `creativeTabsProbeJar` also built, without repeating
  the previously accepted mapped GUI runs (`mapped-probe-build.log`).
- Run summary with all input hashes and per-profile reports:
  `D:\codex\2026-12-01\qi-wa\work\agent-creative-tabs-srg-229485b-run\verified-results.json`.
  Each profile has `desktop.txt`, `client.log`, and `client/creative-tabs-result.txt`.
  All three clients logged `Runtime: srg; Java 1.8.0_202; Forge 14.23.5.2859`,
  used the original FFD 9963505 JAR, and exited 0 from separate private desktops.

| Profile | Main / Hives / Honey / Combs / Spawn Eggs | Unique search entries | Sentinel |
| --- | --- | --- | --- |
| `builtin` | 61 / 73 / 10 / 38 / 30 | 207 | `PASS: creative-tabs mode=builtin` |
| `external` | 59 / 73 / 7 / 35 / 27 | 196 | `PASS: creative-tabs mode=external` |
| `minimal` | 59 / 73 / 1 / hidden / hidden | 128 | `PASS: creative-tabs mode=minimal` |

The Main count is one higher than in the mapped evidence above because the
frozen release includes the actual Locator. Negative input checks rejected a
non-FFD JAR, a mapped probe, and a probe without the external fixture in the
external slot, before creating scratch or launching a client.

### Integrated Waxed Tools / A-Pick-O acceptance

The integrated build (`ffd17-main-hive-break-integration-r1` outside Git) uses
Java 8u202, Forge 2859, the original FFD 9963505, and the reobfuscated port.
All three private clients passed; the actual Main list contains 76 / 74 / 74
stacks in builtin / external / minimal mode. Each list ends with Pollen and
then book levels I–X. Each enchantment uses a single stored entry, not an
applied enchantment, and the English labels are A-Pick-O I through X. The
vanilla search tab retains other enchantments and returns each level of
A-Pick-O exactly once, including when typing its display name.
