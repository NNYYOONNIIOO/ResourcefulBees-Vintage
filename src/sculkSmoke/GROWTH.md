# Headless Sculk bee growth, substrate projection and native catalyst (FFD 9983436)

This opt-in probe runs dedicated-side FML, Resourceful Bees and **FFD 1.7.1 (9983436)** under Forge `14.23.5.2859`. It constructs a real `WorldServer`, but does not call normal `DedicatedServer.init()`, listen on a server socket, open a client or accept/create `eula.txt`. It does not save and reopen a fixture world.

See [the single-slot release command](../../docs/SCULK_SMOKE.md) to build the separate SRG test JAR with `sculkGrowthSrgProbeJar` and run it using the original 9983436 JAR. The launcher keeps the receipt outside the disposable runtime. Use the release run as the acceptance gate. The mapped `runServer` path in `growth.init.gradle` uses the mapped 9983436 input and a fresh development `run/server`. Use a new `--receipt-name` for each release run.

## What is exercised

Each case starts with an empty, loaded high-altitude room in a flat world. The startup JSON registers `resourcefulbees:sculk_smoke_bee` with obsidian as its flower and an exclusive `sculkCharge` of 10. The six-block room has only that flower and an east support, one block east of `flower.up()`. The bee starts dry with no nectar or cursor. The probe holds a hover and uses real entity updates. The goal grants charge and the spreader starts in the same tick. The test world observes the first successful vein write (delegating to `WorldServer` normally) to read the cursor NBT at `flower.up()` before the bee cursor spends charge; it leaves the write and its return value unchanged. The probe checks the first spend for both a continuing 6-charge cursor and a minimum 1-charge cursor, each earned by the production callback.

The first FFD 1.7.1 release run loaded FML and reached `shrieker-edge`. The first vein write exposed a legal fresh `Charge:1` before spending. The fixture needed more than one charge for the next tick and failed before the native catalyst death cases. Seeding the bee at spawn left the reward draw dependent on prior AI and pollination calls. The retry passed. It recorded an uncontrolled `shrieker-edge` reward of 3 and the controlled reward of 6, then observed the conversion spend and the native shrieker. The two retained receipts and the launch command are documented in [SCULK_SMOKE.md](../../docs/SCULK_SMOKE.md).

| Case | World assertion after real pollination |
| --- | --- |
| `polished-control` | The vein attaches to polished andesite and the obsidian flower, but neither support becomes sculk. The seeded failed-conversion step halves live charge (6 → 3), then the cursor exhausts without any solid conversion. Extra vein faces over the stone are allowed. |
| `sensor-near` | Natural andesite becomes registered FFD `sculk`, costing one charge (6 → 5). The same cursor enters it. With the bee **3** blocks from that sculk and the sensor roll selected, the space above it stays air; the cursor takes the one-charge decay (5 → 4). |
| `sensor-edge` | Same natural andesite layout and sensor seed; with the bee exactly **4** blocks from the newly converted sculk, the same cursor produces registered FFD `sculk_sensor` above it, with its native tile entity. The cursor is exhausted. |
| `shrieker-edge` | The same conversion and **4**-block setup with the shrieker seed produces registered FFD `sculk_shrieker` and its native tile entity, dry and with `can_summon=false`. The cursor is exhausted. |
| Ordinary sandstone and red sandstone | Both convert to registered FFD `sculk`, spending one charge, through the same pollen-earned queue. |
| Chiseled and `SMOOTH` sandstone and red sandstone (four cases) | The vein attaches, but both supports survive through charge exhaustion. `SMOOTH` is the legacy name for cut sandstone. |
| `with-idle-catalyst` | A real FFD catalyst seven horizontal blocks from the earned cursor stays idle and has no queue on each bee tick, while the bee independently converts natural andesite. |
| `minimum-charge-control` | A fresh 1-charge cursor converts natural andesite, spends its only charge, leaves an empty bee cursor queue, and places no sensor or shrieker. |
| `wet-sensor`, `wet-shrieker` | At four blocks, native growth replaces level-0 water with a waterlogged FFD sensor or non-summoning shrieker. The correct native tile exists, the water source survives, and the five remaining charges are spent. |
| `flowing-control` | Level-3 flowing water remains in the cell, no growth tile appears, and the cursor decays from five to four charges. |

The bee's ordinary RNG stream starts at `9963506`. The probe substitutes only `nextInt(9)` in `BeeAbilities.pollinationComplete` after the goal grants nectar. The reward seed `3` yields 6 charge for the continuing cases and seed `10` yields 1 for the minimum case. The wrapper still consumes and records the corresponding ordinary draw, and the probe requires exactly one reward draw and the matching fresh cursor. The production goal still grants nectar and enqueues charge during real entity updates.

After each world tick and before updating the bee, the probe resets the **world** RNG to `2` during hover/initial spread. After conversion the probe moves the bee to a controlled block position, consumes the normal one-tick cursor delay and resets the world RNG to `101` or `1220` for the growth update. In the latter two cases the first two `nextInt(10)` draws are zero, and `nextInt(11)` yields 3 (sensor) or 0 (shrieker).

## Native controls and exhaustive projection

These deterministic pads create cursors directly to exercise individual substrate steps in addition to the twelve pollination cases.

- A direct, unchanged FFD level cursor still converts chiseled sandstone (6 → 5 charge). In a two-vein movement control (seed `1`), FFD chooses the vein on chiseled sandstone; the RB cursor instead prefers the one on ordinary sandstone.
- An independently enumerated 26.3 projection (35 vanilla + 14 FFD members, three unavailable) is checked against **every** `minecraft` and `farmers_future_delight` state in the loaded Forge registry. Ordinary and red sandstone only match metadata 0. The sweep rejects, among others, polished stones, cobblestone, glazed terracotta, processed sandstone and worldgen-only deep slate states.
- Every distinct eligible saved (block + metadata) state is placed in a real `WorldServer` pad and converted by the RB cursor. A mirrored pad runs the native cursor with the same seed and compares the local block states, cursor NBT relative to the pad, and next world RNG draw. Cobblestone, cobbled deepslate and polished basalt are mirrored rejection controls. The FFD 1.7.1 release retry examined **26,982** states and converted **55** eligible saved states. The counts match the historical mapped FFD 1.7.0 run.

See [the pinned bytecode and fixed tag audit](../../docs/SCULK_1_12_2.md) for the projection and remaining cursor, growth, particle and persistence differences. The upstream audit is not a 26.3 gameplay run.

## Native catalyst death lanes

`nearest`, `inclusive-eight` and `outside-nine` use real lethal Forge fake-player damage and genuine world/entity ticks. The first two require FFD to bloom, charge the real tile at the rounded death position (5 XP), convert chiseled sandstone, reset bloom and suppress XP orbs. The nine-block control must not bloom or spread, and the zombie must yield 5 orb XP. The alternate, farther in-range catalyst in `nearest` must neither bloom nor queue charge. The 1.7.1 release retry reached this group and passed all three death lanes and the separate pollination-only control. See [SCULK_SMOKE.md](../../docs/SCULK_SMOKE.md) for the results and receipt hashes.
