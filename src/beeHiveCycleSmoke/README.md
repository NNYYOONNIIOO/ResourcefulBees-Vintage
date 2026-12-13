# Resourceful bee exits and re-entry (release smoke)

Build the optional `beeHiveCycleSrgProbeJar` task with Java 8 using
`-I src/beeHiveCycleSmoke/build.init.gradle` and the coordinated ForgeGradle
build's existing offline cache, pinned FFD init arguments and external
`-PportWorkDir`. The test JAR is emitted under
`<portWorkDir>/build/bee-hive-cycle-probe/srg/`. It is not in the release JAR.

Run `python -B src/beeHiveCycleSmoke/run-release.py --help` for invocation.
Use the [FFD input preflight](../../docs/R83_FFD171_OPERATOR_PINS.md) and pass
the reobfuscated production JAR (`--port-jar`), separate probe JAR
(`--probe-jar`), `--private-launcher $privateLauncher`, and `--scratch $slot`
once the operator has freed the slot.
For stock Forge use `--runtime forge`, `--java "$env:JAVA_HOME/bin/java.exe"`,
`--gradle-home $gradleHome`, `--installer $forgeInstaller` (2859), and
`--ffd-jar $ffdJar`: the original official FFD **1.7.1 / 9983436** JAR, not
its mapped development copy. `--runtime cleanroom` takes `--cleanroom-template`
pointing to an already installed, isolated 0.6.5-alpha template with the same
pinned FFD 1.7.1 bytes. The runner takes no instance or save from the player's
launcher. It launches a fresh integrated Minecraft 1.12.2 flat world and reports
input hashes, loader version in the client log, occupied/released UUIDs, timings
and movement in the receipt.

The [historical 14-lane receipt](../../docs/POLLINATION_FOUR_BEES_ZH_CN_EVIDENCE.md)
still records FFD 1.7.0 / 9963505, not a pass on 1.7.1.

Five lanes across oak nests, Apiary, Flow Hive and FFD hive are placed under
clear noon skies, with collision-free exits and a registered coal-block flower
in each lane. Each living coal bee is loaded just after the real nectar-search
threshold (3600 ticks) to avoid waiting three minutes for initial setup. This
also checks that an ordinary live-entity save still preserves the counter.
The real AI enters each hive, after which the test does not assign nectar,
flower positions or movement. In the two old-save lanes the already occupied
tile is serialized and reloaded with the old search timer; the normal release
therefore exercises the old occupant schema too.

- `--reference` is expected to reproduce the old package: every bee exits
  with the expired counter, travels no significant distance, and almost
  immediately enters the same hive nectarless without pollinating.
- Normal runs require an empty hive and fresh search on exit without an added
  stay-out cooldown, flight toward the coal block, actual pollination,
  new nectar, and a legitimate nectar-carrying return to the same hive.
  The fresh oak lane additionally continues through nectar delivery and
  verifies a second release with nectar cleared and one produced comb.
- The port's own hive records keep their existing UUID behavior; FFD chooses
  its own UUID on release, so that lane also correlates by unique name and
  home. The test never changes FFD's bee classes or uses a different pack's
  private player world.

## Default flower repair matrix

For the default flower-tag checks, use `--flowers` instead of `--reference`.
This opens 14 independent oak-nest lanes: each of Red Mushroom, Crimson
Fungus and Warped Fungus with all four valid substrates (mycelium, legacy
podzol `minecraft:dirt@2`, and the two registered FFD nylium blocks), plus
Nether Quartz/normal quartz block and the existing Coal/coal block control.
The fungus lanes also place ordinary dirt and the mineral lanes place the
corresponding ore nearer the exit as rejected decoys.

Each released bee must start without a flower address. The probe never
assigns one: it verifies the bee's actual pollination position, subsequent
nectar, UUID-preserving return and nectar-bearing nest occupant. No display
recipe is used as a proxy for acquisition or return. The standard five-lane
mode still covers different hive types, old occupied saves and the second coal
comb-producing cycle; the matrix is an independent fixture, not a replacement.
