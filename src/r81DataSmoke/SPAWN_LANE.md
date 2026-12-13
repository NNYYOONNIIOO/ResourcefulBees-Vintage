# R81 native spawn-condition witness

`local.rb112.r81.R81Spawn.observe(WorldServer, String)` accepts `baseline`,
`accepted`, and `retained` once each, in order. The launcher alone stages packs,
executes `/reload`, validates the command result, and writes the receipt.

## Packs

Zip the `data/` tree at each root under `fixtures/spawn/` with `pack.mcmeta` at
the archive root. Keep lower packs installed: Resourceful Bees orders world
packs by path, selects one winner per modifier ID, and merges tag layers.
All authored rows target the projected `#minecraft:is_overworld` biome tag, so
neither the launcher nor this observer needs to edit the native biome or terrain.

| Root | Zip | What the native Forge list must show |
| --- | --- | --- |
| `baseline/` | `00-r81-baseline.zip` | `r81_spawn:candidate_only` contains `minecraft:stick`. The nonempty condition and projected `registered` charcoal select ender at weight 41, group 2-4. The low `resourcefulbees:coal` modifier selects coal at 53, group 2. |
| `accepted/` | `10-r81-accepted.zip` | Replaces the item tag with an empty list, selecting ender at 67, group 3. A higher `resourcefulbees:coal` winner tests missing `minecraft:cactus_flower` in the default item registry. The false condition must hide the higher payload (59), the lower authored row (53), and any synthetic coal default in the effective list. |
| `rejected/` | `20-r81-rejected.zip` | Would refill the tag and restore coal at 79, group 5, but tries `tag_empty` on unsupported `minecraft:worldgen/biome`. A native `/reload` must report `Invalid bee spawn modifier r81_spawn:zzz_invalid` and `neoforge:conditions[0].registry: Unsupported registry minecraft:worldgen/biome` after `Resourceful Bees kept the previous server resources:`. The live table must still be exactly the accepted one. |

The item tag path is `data/r81_spawn/tags/item/candidate_only.json` in all
three archives. `data/r81_spawn/neoforge/biome_modifier/zz_ender_*.json`
lives only in the baseline pack; the same definitions react to the new tag
candidate. The coal modifier exists at the same path and ID in all three
packs. The invalid modifier is `data/r81_spawn/neoforge/biome_modifier/zzz_invalid.json`.

## Native observations

- The separate `rbr81datasmoke` subscriber uses the first Overworld
  `ChunkEvent.Load` in `SERVER_ABOUT_TO_START` (tick 0). Forge has put the
  chunk in its provider's live cache and has not yet invoked population. The
  observer does not generate, edit, or hold chunks. It checks the integrated
  server's world folder, physical leased profile, and the same run nonce as
  the launcher before it samples any candidates. Capture errors are raised
  during `baseline` so the launcher can record them.
- Every stage uses the very same integrated server thread and world as the
  early sample. The three post-start queries use the same loaded spawn point.
  They read the provider's unmodified table, call Forge's `getPotentialSpawns`
  as `WorldServer` does, and also check `canCreatureTypeSpawnHere` against
  current and superseded rows. No world RNG is consumed.
- The returned `site` contains `pos`, `biome`, and ordered `native` and `forge`
  arrays of `[entity_id, weight, min_count, max_count]`. `server_thread` and
  `tick` describe the call; `baseline` also includes `first_chunk` with the
  same table shape and the early Forge event/state/tick. `accepted` marks
  `changed`; `retained` marks `same_as_accepted` after an exact site/table
  comparison. Ordinary rows and raw native defaults must not change.

## Offline check

`R81Spawn.java` alone compiled with Java 8u202 x64 against the cached mapped
Forge `14.23.5.2859`, official FFD `1.7.1` (Curse file `9983436`, verified
SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`),
and the existing port jar for the `EntityResourcefulBee` base type. An offline
SRG remap and bytecode inspection checked the native calls and Forge startup
subscriber. This is not a game run or an acceptance receipt.
