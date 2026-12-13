# Native advancement / recipe-book reload witness

**Offline compile and SRG checks only. No live verdict yet.** This is an isolated client-side test JAR for stock Forge **14.23.5.2859**, Java **8u202 x64**, and the original official Farmer's Future Delight **1.7.1 / 9983436** only. It needs no dev mod, JEI, second process running a server, or change to the port. See [R93 tag scope](../../docs/R93_ADVANCEMENT_TAGS.md) and the [R95 delivery design](../../docs/R95_INVENTORY_CHANGE_PARITY_DESIGN.md).

## Frozen R94 (or R93) contract

The probe boots one fresh integrated survival world and keeps real player window **0** open and warmed. For both `#c:honeycombs` and `#resourcefulbees:beehives` it reads the server's published snapshot, distinguishing a present empty tag from a missing tag. It writes only its two own ZIPs into that world's `datapacks` directory and issues real `/reload` on the server thread via the native command manager. Each accepted command must replace the live tag snapshot **and** refresh a native loot-table object. No direct tag publication, advancement grant, recipe grant, packet injection, or inventory insertion is used.

| Checkpoint | Native action / observation | Expected |
| --- | --- | --- |
| `BASELINE` | Both selected default members of each family are resolved, fresh inventory | Both gameplay nodes and both recipes locked |
| `EMPTY_RELOAD` | Real `/reload`: replace both tags with explicit `[]` | No pickup or unlock |
| `EMPTY_PICKUPS` | Normal pickups of ordinary FFD honeycomb and RB oak nest T1 | No unlock |
| `REPLACE_RELOAD` | Real `/reload`: tags now exactly `[resourcefulbees:coal_honeycomb]` and `[farmers_future_delight:bee_nest]` | No pickup or unlock |
| `REMOVED` | Pick up those two removed default members again | No unlock |
| `UNRELATED` | Pick up a feather, with **no current member held** | No unlock |
| `COMB` | Pick up coal honeycomb | Gameplay `honeycomb/has_honeycomb` and both hidden `has_honeycomb` criteria complete; `honey_pot` and `honey_dipper` unlock on both ends, one native ADD per recipe. Nest stays pending. |
| `NEST` | Pick up FFD `bee_nest` | Gameplay `obtain_bee_nest/has_nest` completes; no extra ADD for either recipe. |

The spawned `EntityItem` must be consumed by natural player collision and reported by Forge's pickup event. The server compares actual player-slot contents and the native comparison cache; the only slot changes must be the stated pickups. Rows wait at least 20 natural server ticks from the action/last pickup and require eight consecutive client ticks with the corresponding native player slots, gameplay advancement progress, recipe book and read-only PLAY packet counts. The hidden recipes must complete through their inventory criteria, not merely through a recipe already being known. The trace masks use bits 0–3 for gameplay comb, gameplay nest, hidden pot and hidden dipper; client gameplay and book each use their own two low bits.

### Optional changed-slot witness (separate fresh run)

Both witness modes additionally pick up coal honeycomb and FFD nest **under the empty sets**, keep them in exactly the same warmed slots across the second reload, and skip `REMOVED` so the next inventory change is **only** the feather. Reload itself must not grant progress. `legacy-scan` (frozen R94/R93) expects the feather's delta to provoke the native full-inventory scan and grant both gameplay nodes and both recipes. Its receipt is `LEGACY_SCAN_OBSERVED`, **not** a parity pass. `changed-slot` (pinned R95 candidate) expects no grant on the same feather delta; then a second real pickup of each currently eligible item must still give the `COMB` / `NEST` positives. The frozen pass neither requires nor implies that the held-member negative should pass on R93/R94. The legacy red and R95 green are both unexecuted here.

This checks local integrated PLAY, not TCP, rendering or craftability, other tag families, chest/offhand/cursor/close histories, or cross-JVM save reload.

## Rebuild and host

The following is the exact handoff for the main host. Without `--launch`, the adapter only checks input pins, the probe archive and the existing stock cache. With `--launch` it uses the existing R67 private desktop transport and R89 stock-cache/single-slot plumbing, not the R89 workbench-specific probe contract. The adapter never reclaims a slot, even after failure. Run each lane on its own fresh profile in the **same** slot, only after the previous owner has exited and the main host has archived and reclaimed it. Do not run `--launch` against the currently occupied slot.

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$smoke = "$r/src/r95AdvancementReloadSmoke"
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
$cache = "$env:USERPROFILE/.gradle"
$probe = "$v/tmp/r95-advancement-reload-jdk8u202-02/rb-r95-advancement-reload-srg.jar"
$probeSha = 'e22c0cc3fbe0cdd3375c057cf109ebca3ce29cf7e0bd97a283ff379212db75d8'

# Only to rebuild: use a new, unused subdirectory of the existing tmp root.
# python -I -S -B "$smoke/build-probe.py" --java-home $jdk --gradle-home $cache --out-dir "$v/tmp/r95-advancement-reload-rebuild-01"
# If rebuilding, point $probe and $probeSha at the emitted artifact and digest.
$common = @('--gradle-home', $cache, '--probe-jar', $probe, '--probe-sha256', $probeSha)
python -I -S -B "$smoke/fixture.py" @common --release r94 --mode frozen  # read-only

# Main host only, after release of the single slot:
python -I -S -B "$smoke/fixture.py" @common --release r94 --mode frozen --launch r94-frozen-01
# Substitute --release r93 and a new label for a separate R93 run if needed.
# After another clean handoff, optional old-behavior control:
# python -I -S -B "$smoke/fixture.py" @common --release r94 --mode legacy-scan --launch r94-legacy-01
# After another handoff, optional R95 replay (use the candidate's independent build receipt SHA):
# python -I -S -B "$smoke/fixture.py" @common --mode changed-slot --candidate $r95Jar --candidate-sha256 $r95Sha --launch r95-changed-slot-01
```

`fixture.py` fixes R94 (`41baf547…`), R93 (`8150924e…`), the Forge installer and the official FFD original (`6bf5dce0…`); the adapter installs only the pinned port, original FFD and the separate SRG probe. All builder scratch lives under `work/forge-validation/tmp`; the stock private JVM's home/temp stay inside the leased slot. Use `receipts/r95-advancement-reload-<label>.json` and its `-trace.json`: require `COMPLETE` (or the separately labeled legacy observation), confirmed private JVM exit 0, detached PLAY, intact input and staged pins, the exact packs, and native `level.dat` / Anvil hashes. Archive these with the retained `client.log` and `desktop.txt` before reclaiming the slot. Absent or failed evidence is not a pass.

**Completed here:** Java 8u202 offline compile against the cached Forge MCP JAR, SpecialSource 1.8.3 live remap against the pinned TSRG, Java 8/SRG archive validation and `javap` of the native command, pickup, advancement and recipe-book references; read-only stock preflights for sealed R93 **and** R94 and inspection of their selected advancement/recipe entries. The port and FFD were hashed, not linked by the compiler. No Gradle, Forge/game startup, real `/reload`, pickup, client synchronization, or slot lease/reclaim was performed.
