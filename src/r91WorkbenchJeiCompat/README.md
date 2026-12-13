# R91: live workbench lookups in JEI 4

Forge still owns crafting and recipe IDs. For the four standard shaped/shapeless recipe classes, the optional JEI bridge replaces only Resourceful Bees workbench rows containing reloadable item tags. It hides their startup rows once per JEI registry and supplies current inputs through the public `IRecipeRegistryPlugin`. It does not register additional static rows or reset categories. Replacement wrappers keep the original recipe, registry ID, layout and vanilla transfer handler. A required slot with no valid members suppresses the row until the tag recovers. Machine categories and the centrifuge/crank bee rows are unchanged.

## Offline regression

Run `run.ps1` with PowerShell on the port machine. It uses Java 8u202, mapped Forge 2859 and JEI 4.16.1.1013, the official FFD 1.7.1 (9983436), and read-only mapped R90 classes (override their path with `-MappedR90`). It checks the pinned inputs and writes receipts only below `work/forge-validation/tmp/r91-workbench-jei-compat/`. No Gradle, game, shared test slot, or system TEMP is used. Fixture-only bootstrapping transforms are written to scratch; the shared JARs are untouched.

- **Red (expected exit 1):** without the bridge, the native JEI registry still returns the old A use and misses B after accepting B (`AssertionError: stale A workbench usage`).
- **Green (exit 0):** new lookups follow A → B, empty → restored, and startup-empty recovery; repeated lookups do not duplicate rows. Compound slots, outputs, catalyst/no-focus queries, stable IDs and shape, and unrelated rows/categories are checked. The real JEI workbench and player-inventory transfer handlers reject A and accept B in dry-run mode. The same registry also works after disconnect/reconnect, modeled by calling the existing `clearClient()` hook and accepting a fresh snapshot, not by opening a network connection.

## Boundary of this fix

A **new lookup** sees the new snapshot; a JEI layout already on screen is not invalidated. The fixture checks that a pre-existing layout keeps its old inputs. JEI merges registry plugin results by appending them: this plugin adds no rows to the static index, but cannot retract a row another plugin independently appends or guarantee that plugin’s later hide policy. An actual active screen, key handling, and a clicked transfer (including its server packet) still need in-game verification; the offline dry-run is not that verification.
