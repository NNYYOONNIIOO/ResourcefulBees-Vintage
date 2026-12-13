# Breeder `feedAmount` smoke

Use Java 8u202, Forge `14.23.5.2859` and official FFD **1.7.1 / 9983436**.
Run the [FFD input preflight](../../docs/R83_FFD171_OPERATOR_PINS.md) from the
repository root and use `@ffdGradleArgs` with a populated offline Gradle home.
ForgeGradle maps the official input; do not put the original JAR in the dev `mods/`.

Headless, with `$headlessWork` set to an external build directory:

```powershell
.\gradlew.bat --offline @ffdGradleArgs '-Dnet.minecraftforge.gradle.test_certs=false' `
    "-PportWorkDir=$headlessWork" test --tests '*Breeder*' verifyFfdMapping
```

The tests exercise the actual Forge tile and handler using a minimal server-side `World`.
They check all inventory slots, including after repeated failed ticks, and
capture the one-shot warnings. No game process or EULA is needed.

The opt-in live probe is not shipped with the mod. It adds a world data pack
and checks the placed tile for 21 cases on the integrated server thread. It
then leaves three machines to the normal world ticker: a legal commit, a
negative extraction and a zero-count return. The two invalid machines must
keep ticking with their original inventories. Raw overstacks are inserted
with the public handler setter, not a normal slot or hopper transfer.

Run only in a coordinated live session on a private desktop with an isolated,
populated Gradle home. Use the external `$slot` from the preflight only after the
operator confirms it is free. `runClient` runs `verifyFfdMapping` and stages the
mapped `farmers-future-delight-9983436-dev.jar` automatically.

```powershell
if (Test-Path -LiteralPath $slot) { throw "Validation slot is not empty: $slot" }
.\gradlew.bat --offline @ffdGradleArgs '-Dnet.minecraftforge.gradle.test_certs=false' `
    -I src/breederFeedSmoke/run.init.gradle "-PportWorkDir=$slot" runClient
```

The task must exit zero. In `run/client` under that directory,
`breeder-feed-result.txt` must read `PASS` and `breeder-feed-evidence.txt` must
contain `PASS BREEDER_FEED_MATRIX 21 cases + 3 natural-tick controls`.

## Deliberate difference from the fixed 26.3 reference

In Resourceful Bees 2.0.1-alpha.1 on Minecraft 26.3 / NeoForge 26.3.0.46-beta,
a negative extraction or a declared return with a zero feed count throws
from the normal tile ticker after the inventory transaction rolls back.
Forge stops only that transaction. It logs the first rejection per decoded
recipe instance, including the recipe ID, breeder position, input slot and
reason. The recipe keeps matching normally, so a lower-priority match is not
selected. Subsequent attempts and other rows may still tick. A blocked output
at an earlier transfer step is not itself a diagnostic.

The legacy display snapshot now includes representable zero-feed recipes without a
return. The real matching input is still mandatory; the machine leaves it intact.
The live probe checks that the zero-paper row projects one paper with amount `0`
and no return. Negative amounts, counts above `64` and zero-feed sides with a
return are still evaluated by the machine but omitted from the legacy display.
This probe does not model `minecraft:max_stack_size` or verify that raw overstacks
survive saving and reopening a world.
