# Native bee Flow Hive discovery

The selection trials observe the native AI choosing a first home without setting
its target, injecting a path or registering synthetic POIs. Lifecycle trials
continue through actual entry and release. The explicitly assigned-home control
sets a target and cooldown deliberately; the other bees start without a home.
These fixtures do not simulate natural pollination or reopen the saved world.

## Reference: fixed Resourceful Bees on 26.3

At `D:\GitHub\ResourcefulBees-26.3`, `ModPOIs.getPOIBlockStates()` includes
`BeeHolderBlock` states, and the `minecraft:bee_home` tag includes
`resourcefulbees:tiered_beehive_poi`. `MixinBee.doesHiveHaveSpace` allows a
`BeeHolderBlockEntity` with a free place. The Minecraft locator searches that
POI tag within 20 blocks, then filters for space and ranks by distance. The
GameTest checks the actual POIs created by block placement, not just the source
or tag file. A native `minecraft:bee` with a null home chose the empty Flow Hive
6 blocks away at age 1 (GameTest tick 3), passing over a full Flow Hive at 3
and a vanilla hive at 10. `All 1 required tests passed`, JVM exit 0.

Run `reference/run.py` with the existing verified ModDev inputs and a fresh
scratch directory, using the staged Minecraft `26.3`, NeoForge `26.3.0.46-beta`,
Resourceful Bees `2.0.1-alpha.1`, and Java 25. The runner rechecks the baseline
hashes through `observer/observe.py`, compiles and loads only the separate test
mod, and boots the headless GameTest harness, not the dedicated server main.
The reference inputs for `ModPOIs.java`, `FlowHiveBlock.java`, `MixinBee.java`, and
`bee_home.json` were byte-compared against the fixed source tree.

```powershell
$work = 'D:\codex\2026-12-01\qi-wa\work'
$observer = "$work\agent-rb26-baseline\client-sidecar\observer"
python .\src\flowHiveDiscovery\reference\run.py $observer "$work\<new-reference-scratch>"
```

## Forge: the same probe before and after the change

The probe starts a real private integrated world with Forge `14.23.5.2859`,
Java 8, and FFD `1.7.0` file `9963505`. It places actual tiles and starts an
AI-enabled exact `farmers_future_delight:bee` without an assigned home. The
nearer full Flow Hive contains six real stored bees. The main case straddles a
chunk boundary. Each trial has a 24-tick detection window.

| Trial | Baseline `1ff920b` | With the discovery hook |
| --- | --- | --- |
| Full Flow Hive at 3, open Flow Hive at 6, FFD hive at 10 | FFD hive at age 1 | Open Flow Hive at age 1 |
| FFD hive at 3, open Flow Hive at 6 | FFD hive at age 1 | FFD hive at age 1 |
| Only an open Flow Hive, with a 12-tick cannot-enter delay | No target by age 24 | Flow Hive at age 13, not during the delay |
| Open Flow Hive 26 blocks away, local open Apiary | No target by age 24 | No target by age 24; Apiary also still rejects direct native entry |

The change wraps the pinned native locator at the same AI priority and
iteration position. The original goal still decides when to run, applies its
200-tick retry timer, and filters FFD hives. An eligible loaded Flow Hive can
win on distance; an equally close native choice is preserved. The scan does
not load chunks or maintain a second POI store. Blacklisted targets are skipped
in the first pass; the original fallback is retained unless the expanded
candidate set still has an untried Flow Hive. The probe verifies the
cannot-enter gate, not a full blacklist/retry cycle.

Supply a **private** copy of the populated `forge-gradle-home` under `work`
(set `-GradleHome` to that copy). This opt-in init script adds the probe only to
`runClient`; no changes to the shared smoke entry or root `build.gradle` are
needed. `run-client.ps1` checks the exact input JAR SHA-256
(`53ee00500a91a529c0fcab499cc04d0b1dc1c1f99b0ee6ab23467644577e6f59`), uses the verified
pin init script, and runs on the existing invisible Win32 desktop launcher. It
does not switch desktops, send input, or create or accept an EULA.

```powershell
# Run from the isolated checkout with this probe. For a negative control,
# copy only src/flowHiveDiscovery into a separate 1ff920b checkout and use
# -Expected baseline with a different fresh scratch directory.
$java = 'C:\Program Files\Java\jdk1.8.0_202'
$cache = "$work\agent-flowhive-native-discovery-9963505\gradle-home"
.\src\flowHiveDiscovery\forge\run-client.ps1 -WorkRoot $work `
    -Scratch "$work\<new-forge-scratch>" -JavaHome $java -GradleHome $cache -Expected fixed
```

Under `work/agent-flowhive-native-discovery-9963505`, the fixed reference
artifacts are in `reference-sequence` and `reference-sequence-repeat`
(`game.log` and `game/flowhive-poi-result.txt` in each). The before/after Forge
reports are in `forge-baseline-proof` and `forge-fixed-proof` (`client.log`,
`desktop.txt`, and `port/run/client/flowhive-discovery-result.txt` in each).
The Forge sentinels are `PASS: expected=baseline` and `PASS: expected=fixed`.
Offline `check build` (including `verifyFfdMapping`, 369 unit tests, and
`reobfJar`) passed; see `forge-build/build.log` in the same scratch root.
No logs, jars or saves are checked in.

## Release and reuse in the fixed reference

The native 26.3 entry mixin checks Flow Hive space at the tail of the normal
entry predicate. This is **not** a long-distance flight requirement. With the
real selector, at 6 and 15 blocks the first selected Flow Hive accepted a bee
while it was still outside the normal 2-block radius. With a preassigned home,
entry was also observed at 26 blocks and for an empty bee with a 200-tick
stay-out cooldown. A tired bee without nectar discovered and entered a hive.
All cases within the reliably ticking test area returned the original UUID at
the 300th occupation tick, with 250 mB for nectar and 0 for empty bees. Reentry
was observed in some scenarios, not guaranteed; the time and validity of the
next modern goal evaluation differs from the legacy event.

```powershell
python .\src\flowHiveDiscovery\reference\run.py $observer "$work\<new-scratch>" 6 unassigned_nectar
```

Other cases: `15 unassigned_nectar`, `6 assigned_empty_cooldown`,
`6 unassigned_tired_empty`, `26 assigned_nectar` (entry only). The ordinary
reference argument defaults to `6 unassigned_nectar`.

## Forge lifecycle

Run the same private Forge launcher with `-Expected lifecycle` on the port
that includes the native entrance override; `baseline` and `fixed` are the
historical discovery-only comparisons. The lifecycle asserts autonomous
selection while still outside, actual capture, the same native bee and home
on release at tick 300, and one possible second entry with no duplicate honey.
It also checks the assigned empty bee and the unassigned tired bee, then the
original FFD and out-of-range controls. The loaded Flow Hive entrance is scoped
to the exact FFD native bee, with `noAI` and angry bees excluded, and does not
force-load unloaded targets. The FFD locator still controls *discovery*
readiness and its retry interval. No native Apiary or tiered-hive admission is
added by this change. Long-term home retention, cross-process Anvil and
independent dedicated-server lifecycle are not covered.
