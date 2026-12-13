# Native honey fluid and bucket smoke (Forge 1.12.2)

This opt-in **client-only test mod** runs on a private desktop with a copied or freshly generated world. It never opens or writes the player’s PCL instance. Build and launch it separately from the production JAR. It does not require a Gradle invocation and is not included in `reobfJar`.

## Build and run against the complete candidate

The build helper uses the pinned Java 8 executable, cached Forge 2859 MCP/SRG mappings and SpecialSource from the prior test build, and the checked-out 26.3 artwork for the probe's test-only textures. The run helper uses the staged Forge 2859 and Cleanroom 0.6.5-alpha launch templates from this workspace. Cleanroom also stages the isolated FFD 1.7.1 and Actinium test inputs; no live files are used from the PCL instance. Pass a full `reobfJar` output for release acceptance. `build-probe.py --patch-base` is only a three-file development fixture, not a substitute for the complete JAR.

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$work = 'D:/codex/2026-12-01/qi-wa/work'
$test = "$repo/src/nativeHoneyFluidSmoke"
$out = "$work/native-honey-fluid-20261204/acceptance"
$portJar = '<absolute path to the complete SRG candidate>'
$baselineJar = '<absolute path to a pre-fluid-fix SRG mod JAR>'

python -B "$test/build-probe.py" --out "$out/probe-build"
$probeJar = "$out/probe-build/rb-native-honey-fluid-probe-srg.jar"

# Generates an old-format save and verifies the two pre-fix rendering paths.
python -B "$test/run.py" --runtime forge --port-jar $baselineJar --probe-jar $probeJar --scratch "$out/old-forge" --baseline

# Full candidate, stock Forge on Java 8 with FFD Curse file 9963505. Opens a copy of the old save.
python -B "$test/run.py" --runtime forge --port-jar $portJar --probe-jar $probeJar --scratch "$out/forge" --reopen-from "$out/old-forge"

# Full candidate, Cleanroom 0.6.5-alpha + FFD 1.7.1 + Actinium. Same fixtures and copied save.
python -B "$test/run.py" --runtime cleanroom --port-jar $portJar --probe-jar $probeJar --scratch "$out/cleanroom" --reopen-from "$out/old-forge"
```

Each `--scratch` must be new. Omit `--reopen-from` for a candidate test with a fresh world. `--ffd-jar` overrides the selected runtime's default artifact; `--without-actinium` makes a separate Cleanroom control case. Each successful run writes `verified-results.json` and eight frame captures under `profile/fluid-captures/`; on failure check `profile/rb-native-fluid-results.tsv`, `client.log`, and `desktop.txt` in that run directory.

## Assertions

- **World:** Vanilla water and lava sit alongside ordinary, rainbow, and namespaced custom honey in a single scene. A confined source and a separate sloping channel verify the real Forge extended fluid state, still/flow atlas sprites, runtime `Fluid` ARGB and the one intended model tint path. The probe also invokes the actual Forge `BlockFluidBase` fog hook at an immersed viewpoint: the old custom fluid returns white, while the patched fluid contributes the configured color. Ordinary honey is supplied by the already-colored 26.3 sprites and remains untinted. Four frames and their sample coordinates record the live world appearances.
- **Filled bucket:** The original stacks appear in a real inventory alongside the vanilla empty, water, and lava buckets. The inspected override must be the Forge bucket pipeline with the native base/mask/cover and the exact fluid still sprite. Only the liquid can receive tint; the world and item models must avoid multiplying the custom color twice. Four inventory frames record actual output.
- **Custom/animated:** The independently namespaced `rbfluidprobe:orchard/mint` definition uses its own still and flow paths, with the pinned neutral artwork relabeled only in the test mod and the tint `#63CE91`. The probe checks rainbow color samples through both `Fluid#getColor` overloads over several frames; it does not change the color clock.
- **Persistence and transfer:** Check the old Forge fluid name, source and flowing aliases, placed block ID, original filled-bucket item ID, and 1,000 mB item capability. Exercise real Forge placement, vanilla bucket fill handling, and capability drain back to a vanilla empty bucket. A replay opens a byte-for-byte copy of the old profile's world and validates saved source blocks, filled buckets in a chest, and fluid types/amounts in actual Honey Pots.
