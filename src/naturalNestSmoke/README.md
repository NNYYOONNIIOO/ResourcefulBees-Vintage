# Natural nest release smoke — Forge 2859 / FFD 9983436

**R16: both JVMs passed.** [Public receipt](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/natural-nest-ffd171-r16.json), SHA-256 `bb55d83284507e68d68e65e3c4ca57f99921cacdc6ece75544d59aa90bc481ae`. The writer and cold reader exited `0`, used the same run ID and different JVMs, and both ran on the logical server side. This is a PASS for this probe and these exact inputs, not for the whole release batch.

| R16 input | SHA-256 |
| --- | --- |
| Reobfuscated Resourceful Bees release | `4e99c05f626c23d150d7857f84a9a1360f14313ebc604fcf0cbbaabfd4038715` |
| SRG natural nest probe | `ca5d4ef7d6791a587aeb9c846104710d141af1b5c1ea6c0e7d7adcd0248332ab` |
| Official FFD 1.7.1, Curse file `9983436` | `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76` |

## R16 observations

| Check | Observed |
| --- | --- |
| Real chunk population | **8 placements and 7 rejections** through Forge/FFD population, including an unedited superflat Plains hit. Caps 0/1/2 and all four facings passed. Wet fixtures replaced only matching liquid along the intended axis with native FFD `oak_wood` (X/Z); perpendicular water and solid controls stayed intact. Negatives covered rarity, water roll, polished top, sealed exit, empty warm-ocean pool, wrong region and generation disabled. The fixtures prepare terrain, not nests or nest NBT. |
| Native FFD Nether | Terrain/provider height **128**, world and RB-scoped height **256**. The 256-bound draw placed an empty west-facing `netherrack/1` nest at `(4810,209,-603)` and left the same-column 128-bound control `(4810,81,-603)` empty. The separate third-roll fixture placed `crimson/1` at `(2615,31,-525)` with `nether_quartz_bee` at elapsed **441**, threshold **2000**, from a matched crimson pool. |
| End nest and loose-spawn hook | The second-roll End nest at `(58,100,-40)` kept `ender_bee`, `TicksInHive=34`, `MinOccupationTicks=3600` (`2 × 1800`). The real End generator's on-ground row passed at the dry End stone cell `(61,100,-40)` in `minecraft:sky`: natural `CheckSpawn` gave **7 → `ALLOW`, 8 → `DENY`**, and the explicit spawner control stayed `DEFAULT` at 7. The probe did not insert the bee. Live generator/biome lists matched across phases: category cap 20, 10 Plains rows, zero warm-ocean rows, one End row, four matched Nether rows and 16 Mushroom Island rows including four rare defaults. |
| Cold Anvil read and replay | Forge logged native registry injection on `Server thread`: `netherrack/1` was ID **309** in the writer, and the reader restored **348 → 309** while loading `level.dat`, before loading target chunks. The reader matched all 15 saved case snapshots and the spawn tables at tick **8921**, and **15 checkpoint files** (`level.dat` and 14 witnessed region files) kept identical byte SHA-256s. In a separate fresh world, same-seed population reproduced `flat-natural` and `wet-north`. |

## Fixed Nether bounds and earlier red receipts

The archived 26.3 server's Nether dimension type has `min_y=0`, `height=256`, `logical_height=128`; noise terrain height is separately `128`. Native `WorldGenRegion` obtains dimension height through `ServerLevel`, and `LevelHeightAccessor.getMaxY()` is inclusive (`255`). `BeeNestFeature` pads by 10 and uses an exclusive padded upper end: **`[10,245)`**, or 235 positions, not the terrain-bound `[10,117)`. These intervals are derived from the verified bounds and source; R16's engineered high and low sites distinguish them in real population, not by tracing every checked Y.

R11's End timing expectation was wrong; R14 used Forge's five-argument spawn hook, which marks the event as originating from a spawner. R15 passed writing but its LaunchWrapper `main` thread bypassed Forge's saved-registry injection on read. R16 uses the actual natural hook overload and `SidedThreadGroups.SERVER` in both JVMs. The reader does not repair or replace blocks, and the original checkpoint byte gate remains in place.

## Limits

This is one bounded Forge `14.23.5.2859` / FFD `9983436` release check, not a 26.3 seed-for-seed match, a world-distribution sample, a vanilla-Nether or custom-dimension check, or a village-generation test. The high Nether pad is engineered; it does not demonstrate naturally generated nests above terrain. The occupied Nether case uses matching pools, not a Y-dependent biome transition. Spawn checks cover actual rows and the event decision, not live spawn cadence, pack sizes or density. Modern vanilla objects without a registered legacy equivalent are omitted, not substituted. No production worldgen code is changed by this probe.

## Handoff

Run only when the shared `work/forge-validation/run/rb-active-instance` slot is free. The private Forge worlds use native chunk population and Anvil but no installer, client, normal dedicated startup, EULA, game socket or world/entity ticks.

From the repository root, add `-I src/naturalNestSmoke/run.init.gradle naturalNestSrgProbeJar` to the existing offline shared build. The example builds both JARs; omit `reobfJar` if using an already-built release. Use a fresh receipt name to preserve R16.

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$receipt = "natural-nest-ffd171-recheck-$([Guid]::NewGuid().ToString('N')).json"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$env:TEMP -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', 'src/naturalNestSmoke/run.init.gradle')
.\gradlew.bat @flags reobfJar naturalNestSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Natural nest build failed' }

python -B src/naturalNestSmoke/run.py `
    --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
    --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$b\natural-nest-probe\srg\rb-natural-nest-probe.jar" `
    --ffd-jar $ffd --scratch "$v\run" --receipt-name $receipt
```

Both JVMs have a 240 s wait bound. The receipt includes input and checkpoint SHA-256s, case positions/states, spawn lists, per-JVM outcomes, and a log tail. On confirmed failure the runner retains failure logs next to the receipt; it never recycles an unconfirmed child or another owner's slot. Offline runner checks: `python -B src/naturalNestSmoke/test_run.py`.
