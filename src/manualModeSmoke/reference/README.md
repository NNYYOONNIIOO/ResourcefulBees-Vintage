# Fixed 26.3 experimental manual-bee reference

This GameTest exercises the AI implementation shipped in Resourceful Bees
`2.0.1-alpha.1`, Minecraft `26.3`, NeoForge `26.3.0.46-beta`. The runner
pin-checks the RB JAR (`c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7`),
its exploded ModDev classes/resources and the pinned runtime JARs. It does not
patch the mod. The temporary pig-flower species is registered from the
adjacent JSON through the mod's normal local-bee loader. Coal Bee is shipped.

The config entry's declared ID is `bee.use_experimental_manual_mode` and its
Java default is false. The pinned **GameTest** runtime has no RB entry in
Resourceful Config's registry; the fixture drives the consumed `BeeConfig.manualMode`
field instead of assuming a modern config file/UI can enable it. It creates
new bees after each change because the wander goal is chosen at construction.

| Boundary | Pinned behavior |
| --- | --- |
| No flower order | Default Coal Bee scans nearby blocks. Manual Coal Bee skips the scan, without a failed-search cooldown. An entity-flower selector still searches in both modes, takes precedence over blocks, and sets the regular 600-tick miss cooldown away from a beekeeper. |
| Honey Dipper | Assigned blocks start visits in both modes. Reassigning a block calls `stopPollinating`; reassigning an entity writes the ID/position without stopping the active visit or resetting the timer. A moving entity updates its saved position on an eligible fifth tick. That branch updates its address but does not call the block-hover/dwell helper (in either mode); the probe sees no accumulated dwell even next to the pig. |
| Pollination timeout | At goal update 601 the default clears the target; manual retains a valid target and keeps owning MOVE, but the goal issues no new movement instructions. Target invalidation during continuation still clears the saved position. The inherited known-flower goal is registered in both and has separate distance/timeout clears. |
| Hive | Only the locate goal is disabled. An assigned hive still qualifies for travel/entry. For `GoToHiveGoal.dropAndBlacklistHive`, the default drops the hive, manual suppresses the drop; at the travel timeout the still-eligible goal stays running but issues no new travel. The inherited 48-block direct drop and the close/full entry clear bypass that override. |
| Wander | Default registers `BeeWanderGoal`; manual registers `WanderWorkerGoal`, even when neither target is set. It starts a real path on a supported air-pass candidate and can remain running without one after the ground fallback. Having orders does not by itself prevent idle wander, though higher MOVE goals can preempt it. Native bees do not get RB goals. |

The fixture calls registered production goals in a real GameTest level; it
advances goal methods/counters instead of waiting for random movement or
measuring scheduler frequency. Modern non-every-tick goals are advanced by
the main selector cadence (every other world tick after startup); the vanilla
hive/known-flower threshold uses `adjustedTickDelay(2400)` (= 1200 goal
updates). The pollination threshold is a raw 600 **goal** updates. The Dipper
calls use a mock game player and the real mod item, not a network connection.
The fixture does not test full flight trajectories or a UI setting.

## Reproduce

Requires Python 3.11+, Git, JDK 25 and the prepared pinned ModDev baseline
(`source/build/moddev/clientRunClasspath.txt` must resolve). The existing cane
harness is read via Git object `e273b930a624ee33425b8b201236b15ae3f3ebae`,
not from its mutable worktree. It compiles and launches the transformed probe
through NeoForge's headless `GameTestServer`, not its dedicated-server entry
point. No downloads, EULA acceptance, or existing worlds are used.

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
$scratch = New-Item -ItemType Directory "$work/manual-mode-reference-recheck"
python -B src/manualModeSmoke/reference/run.py `
  --baseline "$work/agent-rb26-baseline" `
  --harness "$work/rb26-can-hydrate-cane-reference" `
  --java-home 'D:/java25' --work-root $scratch.FullName
```

Expect JVM exit 0, `All 1 required tests passed`, and `PASS RB26 MANUAL MODE`
in the scratch result. `verified-results.json` lists each asserted boundary.
