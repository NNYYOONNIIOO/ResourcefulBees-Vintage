# Headless waxed shelf bucket and Anvil smoke

This opt-in probe uses dedicated-side FML and the real FFD coremod (Forge `14.23.5.2859`, official FFD `1.7.1` / file `9983436`). It follows the Sculk Anvil harness: a private `WorldServer` runs inside each JVM, but the tweaker bypasses normal dedicated-server startup. The probe runs in Forge's SERVER thread group so the normal `level.dat` load applies the saved registry mapping. No GUI, socket listener, client, or EULA file is needed. The probe is not compiled into the shipped mod.

## Run both phases

Use Java 8u202 and the existing populated cache. First run the [read-only FFD preflight](../../docs/R83_FFD171_OPERATOR_PINS.md) at the repository root. These commands are for the operator, only after the coordinated Gradle build is idle and the one runtime slot is available. The runs stage the **mapped** FFD, never its original SRG bytes.

```powershell
$env:GRADLE_USER_HOME = $gradleHome
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$v\tmp -Djava.awt.headless=true -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"
$scratch = $slot
if (Test-Path -LiteralPath $scratch) { throw "Validation slot is not empty: $scratch" }
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$scratch\project-cache",
    '-I', 'src/shelfSmoke/anvil.init.gradle', "-PportWorkDir=$scratch") + $ffdGradleArgs
.\gradlew.bat @flags '-PshelfAnvilSmoke=write' runServer
if ($LASTEXITCODE -ne 0) { throw 'Shelf Anvil write failed' }
.\gradlew.bat @flags '-PshelfAnvilSmoke=read' runServer
if ($LASTEXITCODE -ne 0) { throw 'Shelf Anvil read failed' }
```

Start `write` in unused scratch outside the checkout; use the **same** scratch for `read`. Find `shelf-anvil-write-result.txt` and `shelf-anvil-read-result.txt` (`PASS`) under `run/server`. Both the launcher and the probe reject an `eula.txt`. The reader requires a different JVM and a real saved chunk; the writer sidecar records its JVM identity only, not world or inventory data.

## What it checks

- A detached but real survival `EntityPlayerMP` places the registered `resourcefulbees:waxed_shelf` through `ItemBlock`. The front interaction moves two tagged stacks, including one damaged tool, into the left and right slots without opening a menu. A real filled bucket wets the shelf through FFD's `RightClickBlock` handler, without replacing the block or tile. Redstone from below powers the wet shelf before `WorldServer.saveAllChunks` and flush save it to Anvil.
- The second JVM cold-loads `level.dat` and the populated Anvil chunk, then checks the exact block, facing, power bit, contained source water, stacks, damage, tags, and `1 | 4` comparator occupancy before ticking. The empty bucket is used from the **top**, where the shelf's front-slot interaction doesn't consume the click. The normal item ray goes through Forge `FillBucketEvent`; it returns a filled water bucket and leaves the same dry tile and contents. Refilling uses that returned bucket.
- Normal survival harvest of the wet shelf removes the tile and drops one plain shelf plus the original stacks separately. The cell becomes an actual vanilla level-0 water block and stays a source after ticks in the basin. Placing another shelf in that cell with the item retains the existing source via FFD and creates a new empty tile. The reader does not resave the changed shelf.

## Client/26.3 verification boundary

The Anvil probe exercises server actions and rejects a window-open packet; it does not start a client or validate visible rendering. The separate [rendered client probe](CLIENT.md) checks a north-facing unpowered shelf through wet/dry sync, two visible front stacks, and drainage in a real integrated Forge client. The following remain outside those checks:

- Toggle neighboring same-facing shelves on and off, remove a center or end, and try to join two runs with a fourth shelf. Compare left-first grouping, the three-shelf limit, powered indicators and the rightmost `3 / 6 / 9` hotbar slots exchanged from any member. Opposite-facing or unpowered neighbors must not join.
- On a remote client, compare main-hand and hotbar stacks, counts/tags, and displayed slot contents after front clicks, water changes and chunk reload. The 1.12 comparator reports the same occupancy bits, but its callback cannot restrict reads to the rear as 26.3 does.
