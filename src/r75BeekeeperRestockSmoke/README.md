# R75 beekeeper: paid GUI sales → cold native restock

This opt-in sidecar implements the [R75 candidate](../../docs/R75_BEEKEEPER_CANDIDATE.md) for Minecraft 1.12.2, Forge **14.23.5.2859**, JDK **1.8.0_202**, and the untouched release of Farmer's Future Delight **1.7.1, Curse file 9983436**. The runtime FFD SHA-256 is `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`; never stage the mapped ForgeGradle dependency. No production code, normal test source set, or R74 scenario is used as a proxy for this evidence.

## Build interface (main window only)

Add `-I <absolute path to this directory>/run.init.gradle` to the existing Forge build using the external `-PportWorkDir`, and request `r75BeekeeperRestockSrgProbeJar`. The output is `<buildDir>/r75-beekeeper-restock-probe/srg/rb-r75-beekeeper-restock-probe.jar`. The mapped probe JAR without `/srg/` will not work in the release slot. The sidecar has no launch task or change to the production artifact. The Java 8 sources passed a cache-only `javac` type/flow check against mapped Forge 2859/FFD 9983436; this does not run or validate Gradle's SRG packaging.

## Serial run in the one existing slot (main window only)

Use `work/forge-validation/run/rb-active-instance`. Finish and archive A before B, or vice versa; never open a second slot. The runner uses the shared stock launcher, staging and slot guard. Each arm stages exactly the production port, the official unmodified FFD and the one SRG probe. It launches two separate private-desktop JVMs using the **same** integrated world/profile; the reader won't launch until the writer exits with code 0 and passes the writer contract. The launcher records the actual JVM PID/exit; it retains the slot if an exit is unconfirmed or archiving fails. The arm receipt and complete Forge/desktop transcripts are published without overwrite to the existing `work/forge-validation/receipts` directory. In-slot home and temp paths are used; no system temporary directory, extra worktree or test instance is needed.

For A, the port must retain `lastWorkCheck` on cold join; for B it must use the production reset. Build both from the same source base, build settings and resources, with only the production hook delta reinstated or reversed (the two Java hunks from `f502997bdbd77b62b340cb32d12ad0754aa171ff`). Record that provenance and use independent output paths for the two production artifacts. Unrelated historical releases are not valid controls. The pair checker verifies JAR hashes and uncompressed entry sets/bytes; it can only establish that the two named hook class entries differ, not that arbitrary changes *inside* those entries match the reviewed source hunks.

```powershell
# Main window: $sidecar, $java, $gradleHome, $forgeInstaller, $officialFfd, $srgProbe,
# $armAPort, $armBPort and $receipts are the absolute local paths.
$common = @('--java', $java, '--gradle-home', $gradleHome, '--installer', $forgeInstaller,
            '--ffd-jar', $officialFfd, '--probe-jar', $srgProbe)
python -B "$sidecar\run.py" @common --arm A --port-jar $armAPort --receipt-name r75-beekeeper-a01.json
# Run only once A has stopped and released the slot. Use a new receipt name for every retry.
python -B "$sidecar\run.py" @common --arm B --port-jar $armBPort --receipt-name r75-beekeeper-b01.json
```

`--scratch` defaults to the canonical `work/forge-validation/run` for this checkout; it cannot be redirected to another slot. Exit codes: `0` = arm passed, `1` = failed, `2` = all 20 B opportunities missed (inconclusive; retry in the same slot). Do not clear a retained slot until the actual JVM exit is independently confirmed and diagnostics have been archived.

### Probe protocol and evidence

- Profile request: `.r75-beekeeper-request`, ASCII `<32 lowercase hex run ID> <A|B> <write|read>`. The SRG mod is inert without this file. It exclusively creates `r75-beekeeper-write.json` or `r75-beekeeper-read.json`; `run.py` packages their parsed data in the receipt. If orchestrating manually, keep the same request ID/arm, production and FFD JARs, physical profile, and world for both phases. Use player name `R75BeeProbe` and the staged JAR names required by `run.py`.
- Writer: the disposable survival fixture fixes seed `9963505`, nest arena and player currency, then lets FFD claim the station and do native work on unused quotes. The real integrated client opens the actual FFD merchant GUI, selects the wax quote and uses `PlayerControllerMP.windowClick` for three paid result clicks. It checks the exact payment, wax output, trade-stat increments, XP `9` and visible rank `1`, then closes the GUI and shuts down normally. It re-reads the entity, `Offers`, FFD trade clocks/binding and workstation ticket from actual Anvil/WorldSavedData after shutdown. **This is real client/container protocol, not OS-level human input.** This checkout does not need a manual UI sequence for the paid-transaction protocol. If acceptance separately requires human input, the private desktop can't receive it; the main window must arrange a separate visible, manually driven fixture in the same slot, not claim a human operated this runner.
- Reader: re-reads the on-disk checkpoint before opening it. At the first unticked join, the same UUID, ticket, station, offer NBT, XP/rank and restock budget must survive; only B drops `lastWorkCheck`. The fixture changes day time, not total time, to open the work schedule. It observes ordinary villager updates and does not invoke `useRecipe`, `tickWork`, or `restock` directly.
- A must show no native work before saved `lastWorkCheck + 300`, then a scheduled restock at or after that boundary. B must restock within the first 20 contiguous eligible ticks, before the retained boundary. The same tick must have that villager's work sound and `last_worked`, wax uses `3 → 0`, XP still `9`, rank still `1`, and one restock-budget charge. Both original quotes must match except for expected uses and demand: FFD applies `oldDemand + 2*oldUses - maxUses` to **both** quotes, including the unused bee-jar offer. No restock in 20 eligible B ticks is inconclusive, not failure or success.

## Offline replay and regression

```powershell
python -B "$sidecar\check.py" receipt "$receipts\r75-beekeeper-b01.json"
python -B "$sidecar\check.py" pair "$receipts\r75-beekeeper-a01.json" "$receipts\r75-beekeeper-b01.json" `
  --a-port-jar $armAPort --b-port-jar $armBPort
python -B -m unittest discover -s "$sidecar" -p test_contract.py -v
```

`AB_RUNTIME_CRITERIA_MET` requires passing observations and the expected class-entry isolation. It is not final acceptance: review the two same-base builds' source provenance and archived launch evidence first. Missing or mismatched JAR isolation is `DIAGNOSTIC`, and verified B misses are `INCONCLUSIVE`. The in-memory contracts exercise paid accounting, typed NBT, clock boundaries, restock demand, artifact/control pairing and launcher exit safety. They do not launch Java, Gradle, Minecraft, or a game slot.

## 2026-12-09 acceptance: Forge R76 / official FFD 1.7.1

The paid-sale and cold-native-restock fixture passed in the single Forge `14.23.5.2859` / Java `1.8.0_202` integrated-client slot using only official FFD `1.7.1 / 9983436`. The archived [A control receipt](evidence/r75-beekeeper-ffd171-a-20261209-01.json), [B production receipt](evidence/r75-beekeeper-ffd171-b-20261209-04.json) and [same-base proof](evidence/r76-a-control-proof.json) are the small Git records. The named `.write.forge.log`, `.read.forge.log` and `.desktop.log` counterparts are in the existing host receipts directory; no run worlds are retained. The original B artifact was moved without copying to `work/forge-validation/tmp/r75-beekeeper-control/r76-a/resourcefulbees-r76-production-b-srg.jar` before the next build; use this as `--b-port-jar`. The proof retains the historical build location at the time of the experiment.

| Arm | Warm tick | Saved tick | First cold work tick | Original gate | Native restock |
| --- | ---: | ---: | ---: | ---: | ---: |
| A: retains FFD work-check clock | 300 | 317 | 318 | 600 | 600 |
| B: production clock reset | 301 | 319 | 320 | 601 | 320 |

Both used the live merchant container for three paid sales, showing level 1 / XP 9. Each new JVM opened its own arm's unchanged writer Anvil checkpoint, preserving the same beekeeper UUID, assigned nest ticket, two trade rows and XP. The server emitted the work sound at the restock tick; the purchased row reset uses `3 → 0` and each quote's demand changed by the pinned FFD formula, without changing XP/rank or the underlying buy/sell stacks. A had no early work, then refilled at its original gate; B refilled on its first eligible tick before that gate. The four JVMs exited normally and the host reclaimed the only slot after archiving.

`check.py pair` cold-replayed `AB_RUNTIME_CRITERIA_MET` with the actual jars. Separately, the controlling source hunks and the same-base build proof were reviewed: B was the R76 reobfuscated production JAR built from `3e7b895b`; the B recompilation matched both hook classes byte for byte, and A reversed only the `f502997b` work-clock change. A/B hashes were re-read and `control.verify_members` reproduced the two-class delta and 2,813 unchanged raw ZIP-local records. The same SRG probe (`5b403f2f1db1366b7173fe4f52ca3cf4eebd08578f983b3279d63924bc71314d`) and official FFD JAR were used in both arms. This signs the scoped integrated-client fixture, not a TCP dedicated-server run, OS keyboard/mouse input, arbitrary 26.3 save compatibility, or every villager restock schedule.
