# Baseline: `4232e2016dae3632f9008aacdc2857e95935dc39`

Forge `14.23.5.2859`, Java `1.8.0_202`, original CurseForge FFD `9963505`
(self-reported `1.7.0`), SRG probe from `9ec5d0be3ac7b44084b9320de901a60a4eec37fa`.
`verifyFfdMapping`, `reobfJar`, and `naturalBreedGoalSrgProbeJar` succeeded.
The private desktop client exited 0. The **regression verdict is FAIL**;
`--expect baseline` returned 0 because it reproduced the defect, not because
both cases passed. The exact raw runner receipt is `baseline-4232e20.json`.

- **FAIL, nearer incompatible Wither:** Coal began its real goal at world
  tick 1 (`d² = 1` to Wither; `d² = 4` to Skeleton), looked toward Skeleton,
  and bred with Skeleton on its 60th active world tick at `d² ≈ 5.69`. The
  nearer, in-love ordering was maintained until that event. Actual Wither
  child, 5 XP, and player stat +1. The masking did not remove Coal's task
  or turn off either candidate's AI.
- **PASS, unmasked open pair:** Both ordinary goals ran; Coal-to-Skeleton
  `d²` started at `25.0225` and crossed below 9 at tick 18. First birth at
  tick 60, `d² ≈ 0.988`; the child was spawned and persistent at age
  `-23999`, both parents were at `5999` with love/feed cleared, one 5 XP orb
  spawned and the player stat was incremented once.

The corresponding fixed 26.3 live probe (a separate task) used same-class
registered custom bees. Its `SHADOWED` case confirmed that an incompatible
closer bee blocks a compatible one; its close-pair control measured the
first birth at first active tick +58. The Forge test uses stock RB types to
protect the equivalent behavior across this port's per-species Java subclasses.
The two suites are not identical and the receipt does not claim end-to-end
parity beyond these cases.

## Same-probe A/B including visibility

The runner's raw, SHA-256-recorded receipts are `baseline-visibility-4232e20.json`
(`--expect baseline --include-visibility`) and `candidate-visibility-e5a760b.json`
(`--include-visibility`). Both staged the same SRG probe from
`6f6bbdf5d696b7190f9bc6f27cc9d3b69cf88ec7` and the same original FFD. The
production JAR for `e5a760b28f886b272fbec9e5684e5c4e1ed14f30` was supplied
by the port owner, not rebuilt or modified by this sidecar. Its read-only
staging hash was `b1ce0b45d505540b7b7e0ceb2a8528b72ce4464251c6e7310fc7c656e8256c00`.
Both Java clients completed normally on private desktops.

| Case | Old port | Candidate |
| --- | --- | --- |
| Nearer incompatible Wither | **FAIL:** 60 Coal active world ticks, a real birth despite the closer decoy. | **PASS:** 72/72 qualified ticks, zero Coal goal activity, births, stat increment, or XP. |
| Unmasked open pair | **PASS:** within 3 at tick 18, Wither born on the old 60th active world tick. | **PASS:** within 3 at tick 18, Wither born on the 59th active world tick, `d² ≈ 0.865`. Persistent juvenile at `-23999`; parents `5999` with love/feed cleared; player stat +1 and one 2 XP orb. Real paths observed. |
| Target invisibility at `d² = 25` with blocked direct sight throughout | **FAIL:** 69 active ticks during 72 qualifying invisible ticks; active during all 12 visible ticks. | **PASS:** 0/72 invisible active ticks; 12/12 visible active ticks immediately after clearing invisibility on the same Skeleton. No births in either visibility phase. |

The sidecar did not inject a panic goal or test late courtship attempts / loss
of Love during courtship. Those are separate regressions.

## Controlled courtship A/B and the pinned upstream

[courtship-comparison.json](courtship-comparison.json) pins the two modern
GameTest receipts (8 primary and 2 supplemental scenarios) and the Forge
old/new runs using the same probe bytes. The nine timing/panic traces use
real scheduler state with controlled position. A value of `-1` means the
corresponding event did not occur within a case's window. In the repaired
Forge package the first/last possible events start at +58/+118 world ticks
relative to acquisition, and expiry is observed at +120. The old build
stopped on a different schedule and did not give the same visibility,
partner range, or active-panic results. The test cancellation controls
check no child is inserted and both parents cool down; the open-air case
still intentionally hatches the real Wither juvenile.
