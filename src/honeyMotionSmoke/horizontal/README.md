# Honey fluid: the 26.3 horizontal block speed factor

This is the `.15F` **liquid block** speed factor, not the `FluidType` current,
`canSwimIn`, or the vertical item buoyancy already present at `f593c01`.
The fixed Resourceful Bees `2.0.1-alpha.1` JAR has SHA-256
`c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7`.
Both `HoneyFluidBlock` and `CustomHoneyFluidBlock` receive
`ModBlocks.honeyFluidBlockProperties().speedFactor(0.15F)`. The modern
`Entity.move` multiplies the stored velocity X/Z **after** physical movement
and collision, not the displacement of that move. `getBlockSpeedFactor`
chooses the post-move feet cell, then the below-cell fallback unless the current
cell is water or a bubble column. Living entities can modify the factor with
`MOVEMENT_EFFICIENCY`; players bypass it during ability flight or Elytra glide,
and carts bypass it on rails. The default below offset is `0.500001F`;
`ItemEntity` and `ExperienceOrb` override it with `0.999999F`.

On Forge 2859, an existing core plugin registers one narrow ASM addition to
`Entity.move` / `func_70091_d`. It checks the terminal physical-move
`this.world.profiler.endSection()` anchor in the mapped/SRG shape and installs
an empty-stack call without changing branches or frames; an unknown shape is
left alone with a warning. Only an actual registered `BlockHoneyLiquid` at the
selected position applies the factor, even if fluid surface or configured
pushing/swimming would not imply contact. It does not look up a fluid by
material, change the incoming delta, or create chunks just to sample a block.
Vanilla water, flowing water, the real FFD bubble column, and on-rail carts
retain their below-sample exceptions; solid honey/soul-sand hooks are left alone.

**Boundary:** 1.12.2 does not track the modern supporting block position. A
center honey hit works when grounded, but the below-column fallback is applied
only when airborne. The supported stone overhang in the matrix is a negative
control, not evidence of equivalence for every grounded shape or moving
support. The 26.3 movement-efficiency attribute, detailed swimming/contact/fall
state, vehicle travel, other fluid mods, and client prediction are not ported or
claimed by this slice. FFD applies its own bubble-column Y change *inside* the
legacy move; 26.3 applies it in a separate phase. That Y result is compared
before/after Forge, not asserted equal at this phase across versions.

## Repeat the isolated checks

Use a new scratch directory for each invocation; do not run a normal dedicated
or client entry point. The 26.3 probe verifies the archived hashes and every
exploded Resourceful Bees runtime class/resource against the fixed built JAR;
it launches the unpublished NeoForge `26.3.0.46-beta` GameTestServer with
Resourceful Config Web disabled. The Forge probe uses the existing non-booting
`WorldServer` harness, Java 8, and the original FFD 9963505 JAR (SHA-256
`53ee00500a91a529c0fcab499cc04d0b1dc1c1f99b0ee6ab23467644577e6f59`).
Both use real registered fluids, blocks and entity classes, with no EULA.

```powershell
$w = 'D:/codex/2026-12-01/qi-wa/work'
$repo = "$w/agent-forge-honey-horizontal-f593c01-repo"
$f = "$repo/src/honeyMotionSmoke"
$scratch = "$w/<new-scratch-parent>"     # Create this outside all checkouts first.
python -B "$f/item-reference/run.py" --horizontal --baseline "$w/agent-rb26-baseline" --java-home 'D:/java25' --work-root $scratch
```

Run the following in a private checkout of fixture-only `d78541a` with
`$mode = 'baseline'`, and in a private checkout with the speed patch using
`$mode = 'parity'`. Keep the FFD input and Forge installation read-only. The
Gradle home shown is the populated private cache for this task; other operators
can use a separate copy. `--speed-expected` alone runs just the new 28-move
matrix; retaining `--item-expected parity` runs the original probes as a
regression against the new changes. Item parity (buoyancy) is already enabled in
both revisions; speed parity is the variable being compared.

```powershell
# Set $repo and $f to the current isolated checkout, and $mode as above.
Set-Location -LiteralPath $repo
$b = "$scratch/$mode-build"
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$w/agent-creative-tabs-9963505-tools/gradle-home"
$env:GRADLE_OPTS = '-Xmx2G'
$env:JAVA_TOOL_OPTIONS = '-Djava.awt.headless=true -Dnet.minecraftforge.gradle.test_certs=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 -Dsun.net.client.defaultReadTimeout=3000'
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=' `
    --project-cache-dir "$b/cache" -I "$w/ffd-9963505-input/use-verified-ffd.init.gradle" `
    -I "$f/run.init.gradle" "-PportWorkDir=$b/port" jar verifyFfdMapping honeyMotionSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Forge build failed' }
$p = "$b/port/build"
python -B "$f/run-release.py" --java "$env:JAVA_HOME/bin/java.exe" `
    --forge-install "$w/ffd17-honey-motion-validation/forge-release-input" `
    --ffd-jar "$w/ffd-9963505-input/official-9963505.jar" `
    --port-jar "$p/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$p/honey-motion-probe/srg/rb-honey-motion-probe.jar" --scratch "$scratch/$mode-release" `
    --expected parity --item-expected parity --speed-expected $mode
if ($LASTEXITCODE -ne 0) { throw 'Forge probe failed' }
```

Run the comparator with the three new proofs (replace the reference directory
with the scratch printed by its launcher):

```powershell
$ref = "$scratch/<printed-rb26-honey-horizontal-directory>/profile/honey-horizontal-evidence.txt"
python -B "$f/horizontal/compare.py" --reference $ref `
    --before "$scratch/baseline-release/profile/honey-horizontal-result.txt" `
    --after "$scratch/parity-release/profile/honey-horizontal-result.txt" `
    --regression-before "$scratch/baseline-release/profile" --regression-after "$scratch/parity-release/profile"
```

## Measured results

| Real path | Result |
| --- | --- |
| Fixed 26.3 GameTestServer | `PASS RB26 HONEY HORIZONTAL: 28 moves` |
| Forge release, `f593c01` + fixture | `PASS RB112 HONEY HORIZONTAL baseline: 28 moves` |
| Forge release, with hook | `PASS RB112 HONEY HORIZONTAL parity: 28 moves` |
| Before/after/reference comparison | `PASS RB26/RB112 HONEY HORIZONTAL: 28 matched moves; 12 speed changes; 16 unchanged controls` |
| Original motion and item regression | `PASS RB112 HONEY HORIZONTAL REGRESSION: 45 unchanged motion rows; 128 unchanged vertical/contact item ticks` |

The direct move matrix includes source, thin flow above its fluid surface, four
honey definitions total, entering and leaving (including body-only overlap),
zero self vs zero piston move, both below offsets, grounded overhang, normal
vs flying/gliding player, no-clip, water/bubble/rail precedence, and plain
water/lava/air. From stored `(vx,vz)=(0.2,-0.1)` a qualifying move ends with
`(0.030000001192,-0.015000000596)` in both versions without changing the move's
observed displacement. In the pre-existing full item stream fixture, the first
end `vx` changed from `0.042061300889` to the reference's `0.016084195316`;
the first displacement and Y velocity did not change.

All JVMs exited 0; no `eula.txt` or `server.properties` was generated. The
Java 8 offline `jar verifyFfdMapping honeyMotionSrgProbeJar` build and 390-unit-test
suite passed. The release artifacts have `-dev.jar` filenames but were
reobfuscated by `:reobfJar` and staged separately from the SRG probe. All receipt
paths are under `D:/codex/2026-12-01/qi-wa/work/agent-forge-honey-horizontal-9963505`:

- `rb26-honey-horizontal-kjqqp2zv/verified-results.json` and `pinned-artifacts.json`
- `baseline-release-28/verified-results.json`, `baseline-regression/verified-results.json`, `parity-release/verified-results.json`; each has a `launch.json` with the artifact hashes
- `verified-comparison.txt`, `baseline-build/build.log`, `parity-build/build.log`, `parity-build/test.log`
