# Forge honey item buoyancy result

Only the gravity decision in `EntityItem.onUpdate` (`func_70071_h_`) is extended. The transformer validates the boolean guard and exact vanilla `motionY -= 0.03999999910593033D` shape, recognizes FFD 9963505's wrapper, and keeps the same stack and control flow. If the shape is unrecognized it leaves the class unchanged with one diagnostic. The hook runs after the existing FFD decision and does nothing when actual RB honey does not overlap the inset box to depth `> 0.1F`. It defers to other liquid blocks and to the vanilla/FFD World water/lava material queries for overlaps. It can apply to `NoGravity` items, just like the vanilla 26.3 fluid movement branch. Only the buoyancy drag/lift is added; no global water/lava code, living travel, current, collision, contact/fall state, or FFD configuration is changed.

## Repeatable checks

`compare.py` checked **65 honey rows / 75 complete vertical ticks** against the pinned 26.3 reference (absolute tolerance `2e-8` blocks or blocks/tick). Tested normal, rainbow, and three custom honeys: nondefault config, push disabled, and swimming disabled. In the same compare, **45 Forge control rows** were exactly equal across before/after, including water in a current, still water, lava with netherite and ordinary iron, lava's scheduled bounce, water/lava next to honey, FFD waterlogged stairs with and without adjacent honey, the FFD sinking rule in water, and the outside-inset edge case. The inside-inset heel, outside-center honey and honey-only item named by the FFD water sinking rule use the honey rule. The unchanged FFD stair results are actual FFD contained-water states, not a replacement by vanilla water. The 36 current and six natural-drop assertions from `62c2174`, and two earlier non-honey dropped-item rows, also produced identical observations.

Example vertical readings for ordinary honey (`dy` is displacement this tick, `vy` is after the tick):

| Sample | Forge before `dy / vy` | Forge after `dy / vy` | 26.3 `dy / vy` |
|---|---:|---:|---:|
| Exactly `0.1F`, rest | `-0.039999999106 / -0.039199999887` | same | `-0.040000000000 / -0.039200000763` |
| `0.1F` + `2^-20`, rest | `-0.039999999106 / -0.039199999887` | `+0.000500000024 / +0.000490000033` | same as after |
| Depth 0.30, starting `vy=-0.125` | `-0.164999999106 / -0.161700002271` | `-0.124499999976 / -0.122010002351` | same as after |
| Depth 0.30, `NoGravity`, rest | `0 / 0` | `+0.000500000024 / +0.000490000033` | same as after |

### Remaining differences and scope

- At `f593c01` the 26.3 honey **block** `.15F` horizontal speed factor was still separate; see the [horizontal slice](../horizontal/README.md) for its implementation and before/after receipts. With the same gradient and initial `vx=.02`, both engines now move `dx~.031185` and `dy~.000500` for the sampled first tick; the end `vx` is `0.042061300889` on Forge vs `0.016084195316` in 26.3. The extra block factor and resulting later horizontal trajectories are not equivalent. The pre-existing current sampler is unchanged: both engines sample/push before and after moving in this fixture.
- Below the buoyancy threshold the original Forge float-derived gravity and its wetness predicate remain, not the 26.3 full fluid contact/tracker behavior. In particular the Forge `canSwimIn=false` item can float without reporting wet; 26.3 reports water-like contact. Only the separate item buoyancy is aligned.
- Mixed cells keep Forge/FFD precedence rather than reproduce NeoForge's highest-type rule across arbitrary fluids. The three concrete water/lava/FFD overlaps are regression controls, not a general mixed-fluid parity claim. Honey in a foreign fluidlogged container and alternate FFD/physics mods were not tested. No long-running drift, GUI/client prediction, or swimming validation.

### Evidence

- Mapped wrapper exit `0`: `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-item-validation/forge-parity-dev-a.exit`; matrix `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-item-validation/forge-parity-dev-a/run/server/honey-item-result.txt`.
- SRG JVM exit `0`: `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-item-validation/forge-parity-release-a/verified-results.json`; exact Java command and input hashes `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-item-validation/forge-parity-release-a/launch.json`. Both modes ended with `PASS RB112 HONEY ITEM parity: 96 still/shifts, 6 currents, 10 controls`. The two matrices have SHA-256 `f5e8cdee06636854d3edd725676bcfbf644b428883cd4191c0360671482dcdc0`.
- `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-item-validation/verified-comparison.txt` records `PASS RB26/RB112 HONEY ITEM: 65 rows, 75 matched vertical ticks` and `PASS RB112 HONEY ITEM REGRESSION: 45 unchanged water/lava/air/FFD and edge controls`, with all four data hashes. No EULA, visible client, or normal dedicated boot. Re-run with [README.md](README.md).

### Separate unit-suite receipt

The broader `test` task ran 381 tests and failed only `LegacyRecipeBookTest` on both the fixture-only baseline and the patch (`Unknown item` for `resourcefulbees:honey_glass_player` and `resourcefulbees:honey_glass`). It is not a green suite; no recipe-book changes were made. Logs: `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-item-validation/forge-baseline-unit-a.log` and `D:/codex/2026-12-01/qi-wa/work/ffd17-honey-item-validation/forge-parity-unit-a.log`.
