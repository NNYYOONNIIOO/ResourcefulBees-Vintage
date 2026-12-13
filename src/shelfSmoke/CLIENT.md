# Waxed shelf: Forge client waterlogging regression

This is an opt-in **rendered client** test, separate from [the headless Anvil probe](ANVIL.md).
It uses Java 8, Forge `14.23.5.2859`, and Farmer's Future Delight `1.7.0`, CurseForge file
`9963505` (origin SHA-256 `53ee00500a91a529c0fcab499cc04d0b1dc1c1f99b0ee6ab23467644577e6f59`).
The probe is a development-only mod staged by `client.init.gradle`; it does not ship in
Resourceful Bees or alter the ordinary build or FFD's defaults.

## Run on Windows

Use a populated `work/forge-gradle-home`, the verified local Maven input and
`use-verified-ffd.init.gradle` from `work/ffd-9963505-input`, and the existing
`work/ffd17-mutation-world-launch-20261203/private-desktop.py` helper. Use a new directory
under `work`, **outside** the checkout. From the shelf branch's repository root:

```powershell
$work = 'D:\codex\2026-12-01\qi-wa\work'
.\src\shelfSmoke\run-client.ps1 -WorkRoot $work `
    -Scratch "$work\my-shelf-client-run" -JavaHome 'C:\Program Files\Java\jdk1.8.0_202'
```

The runner checks the FFD origin hash and calls `runClient` offline with the pin init
script, its own `--project-cache-dir` and `-PportWorkDir`, and the ordinary mapped FFD
staging/AT tasks. Use the runner rather than running `gradlew runClient` on the input
desktop. The helper starts the command and its client on a **non-input Windows desktop**
and gives the command null stdin. The fixture does not send keyboard or mouse events. It
starts only an integrated local world; it neither writes nor accepts an `eula.txt`.

Look in scratch for `desktop.txt` (input vs. private desktop and exit), `gui.log`, and
`port/run/client/shelf-client-result.txt`. Success requires both a clean exit and a final
`PASS` with no failure marker. The four 960×540 PNGs are under
`port/run/client/shelf-client-frames/`. Captures, logs, mods, and the generated save stay
out of the checkout. Use a new scratch path to repeat the run.

## What this verifies

| Capture | Integrated-server action and synced client state | Client bake and rendered frame |
| --- | --- | --- |
| `dry_empty.png` | North-facing, unpowered shelf, empty, no fluid | Original shelf sprite, 16 solid quads; no scheduled translucent layer |
| `wet_empty.png` | A filled bucket wets the same shelf; the client sees level-0 source water | Same solid quads and UVs; FFD supplies 10 water quads in this fixture, including exposed top/front; blue water appears in the recess |
| `wet_stocked.png` | Real front-slot block interactions store tagged stacks of 2 emeralds and 4 redstone at opposite ends; middle stays empty | Both items are visible in their expected front slots through the water, without a shelf screen |
| `drained_stocked.png` | Top click falls through to the empty bucket ray, which returns a water bucket. Same shelf and the same tile on each side, with both stacks unchanged | Translucent pass is gone; the unoccupied center and solid top lip return to the dry baseline; same items are visible without the water tint |

The server thread prepares and interacts with the shelf; block and tile updates reach
`WorldClient` over the normal integrated connection. Invisible barriers isolate this
single fluid cell, so nearby actual water cannot account for the wet pixels. The probe
waits for the matching client state and world render, then reads the actual framebuffer
in `RenderWorldLastEvent`. The sample areas are projected from the shelf itself. It
compares wet and dry relative to their own empty views rather than requiring the dry item
colors underwater or a GPU-specific golden image. The baked-model checks are in addition
to, not a substitute for, the framebuffer checks.

## Comparison with the fixed 26.3 source

- The fixed `D:/GitHub/ResourcefulBees-26.3` snapshot is `2.0.1-alpha.1` on Minecraft 26.3.
  `ModBlocks` uses vanilla `ShelfBlock`; `RBeesModelProvider` uses vanilla `createShelf`.
  The fixed generated blockstate and seven shelf block-model JSONs match this repo's
  `upstream/26.3/` archive byte-for-byte. The source PNG also matches
  (`003b25bf7304f4364fd1a4e374fb4fce0f1394f4c3c3ea060930b67a8d2e46b5`).
- Against the local 26.3 ShelfBlock and vanilla shelf model templates, the NORTH shape
  has the backing at `z=13..16`, the lips at `z=11..13`, and the recess panel at `z=13`
  (`y=4..12`), in sixteenths. The baked NORTH front/back planes are checked in the probe.
  The seven legacy block models' elements (including UVs) match the resolved template
  elements. All 24 legacy multipart applications match the fixed blockstate after
  normalizing legacy model paths and the `AND` predicate syntax. Neither the original
  texture nor the shelf JSONs were changed for this regression.
- 26.3 `ShelfBlock` exposes a source fluid when waterlogged, and `SimpleWaterloggedBlock`
  clears the flag on pickup. The same wet/source/drained transitions were observed on
  the Forge client via FFD. As in 26.3, the wet bit does not select a different shelf
  model. The outer-slot spacing was checked against 26.3 `ShelfRenderer` (`5/16` from
  center). The port uses 1.12 `FIXED` item transforms; this is not an equivalence claim
  for 26.3 `ON_SHELF`, per-item alignment/lighting, or fluid meshing.

This run found no production change needed for this case. It does not establish parity
for other facings in the live renderer, powered/chained shelves, remote dedicated
multiplayer, water flow/adjacent water, submerged-camera rendering, harvest or chunk
reload in a client, or exact 26.3 pixels. Those were not run by this probe.
