"""In-memory handoff and native-row counterexamples; never terrain, host or player evidence."""

from copy import deepcopy
from pathlib import Path
import runpy
from types import SimpleNamespace
import unittest
from uuid import UUID

H = SimpleNamespace(**runpy.run_path(str(Path(__file__).with_name('handoff.py'))))
C = H.C
FRAME = C.read_frame()
PINS = {side: C.sha(('FIXTURE terrain tool ' + side).encode()) for side in C.SIDES}
PINSET_SHA = 'a' * 64
TOOLS = {side: {kind: C.sha(f'FIXTURE {side} {kind}'.encode()) for kind in H.TOOL_LIMIT} for side in C.SIDES}
PAIRED = {(i, band, side) for i, band in ((2, 'N'), (3, 'N'), (4, 'F')) for side in C.SIDES}


def uid(n):
    return str(UUID(int=n))


def review(rows):
    return C.aggregate(FRAME, rows) | dict(schema=H.A.AUDIT_SCHEMA, offline_plan_sha256=H.A.plan(FRAME)['offline_plan_sha256'],
                                           pinset_sha256=PINSET_SHA, observation_status='OUT_OF_SCOPE', archived_bytes_only=True)


def fixture(ready=PAIRED | {(1, 'M', 'forge')}):
    rows = []
    for i, spec in enumerate(C.schedule(FRAME), 1):
        side = spec['side']
        qualifies = (spec['seed_index'], spec['band'], side) in ready
        count = (1 if side == 'forge' else 2) if qualifies else C.CANDIDATES
        row = C.lane_ref(spec) | dict(platform_audit='REPLAYED', run_id=uid(i), probe_sha256=PINS[side],
                                      status=C.READY if qualifies else C.UNAVAILABLE,
                                      candidate_count=count, column_count=C.CELLS * count)
        row.update({name: C.sha(f'FIXTURE {i} {name}'.encode()) for name in H.SCOUT_KEYS[2:]})
        if side == 'forge':
            row['forge_loaded_chunks'] = len(C.chunk_set(spec['centers_xz'][:count]))
        if qualifies:
            x, z = spec['centers_xz'][count - 1]
            row |= dict(anchor=[x, 63 if side == 'forge' else 70, z], survey=dict(cells=C.CELLS, focal_cells=41))
        rows.append(row)
    return review(rows)


class HandoffTest(unittest.TestCase):
    def setUp(self):
        self.report = fixture()
        self.replay_raw = C.canonical(self.report)
        self.replay_sha = C.sha(self.replay_raw)
        campaign = H.campaign_binding(self.replay_sha, PINSET_SHA)
        self.plans = {}
        for pair in self.report['terrain_promotion_only']:
            for side in pair['side_order']:
                row = pair['lanes'][side]
                run_id = uid(100 + len(self.plans))
                self.plans[row['lane_id']] = H.plan_binding(FRAME, campaign, row, TOOLS) | dict(run_id=run_id, world='rb-loose-window-' + run_id)
        self.tool_shas = deepcopy(TOOLS)
        self.freeze()

    def freeze(self):
        self.bytes = {lane: C.canonical(plan) for lane, plan in self.plans.items()}
        self.manifest = (dict(schema=H.MANIFEST_SCHEMA) | H.campaign_binding(self.replay_sha, PINSET_SHA) |
                         dict(tools_sha256=deepcopy(TOOLS), plans=[dict(lane_id=k, plan_sha256=C.sha(v)) for k, v in self.bytes.items()]))

    def checked(self, **overrides):
        manifest_raw = C.canonical(self.manifest)
        return H.check_handoff(FRAME, **(dict(replay_raw=self.replay_raw, replay_sha=self.replay_sha,
                                              pinset_sha=PINSET_SHA, probes=PINS, manifest_raw=manifest_raw,
                                              manifest_sha=C.sha(manifest_raw), read_plan=self.bytes.__getitem__,
                                              tool_sha=lambda side, kind: self.tool_shas[side][kind]) | overrides))

    def terrain_rejected(self, report, message):
        raw = C.canonical(report)
        with self.assertRaisesRegex(ValueError, message):
            H.check_terrain_replay(FRAME, raw, C.sha(raw), PINSET_SHA, PINS)

    def test_frozen_all_promotions_in_order_and_each_own_anchor(self):
        result = self.checked()
        plans = result['windows']
        self.assertEqual([p['lane_id'] for p in plans], ['s02-n-reference', 's02-n-forge', 's04-f-reference', 's04-f-forge'])
        self.assertNotEqual(plans[0]['anchor'], plans[1]['anchor'])
        self.assertEqual(result['status'], 'HANDOFF_MATCHED_NOT_OBSERVED')
        self.assertFalse(result['run_authorized'])

    def test_incomplete_or_unverified_terrain_rejected(self):
        self.report['lanes'].pop()
        self.terrain_rejected(self.report, '24 terrain lanes')
        self.report = fixture()
        self.report['lanes'][1].pop('platform_audit')
        self.terrain_rejected(self.report, 'common and platform')

    def test_complete_no_pair_cannot_plan(self):
        self.terrain_rejected(fixture({(1, 'N', 'forge'), (2, 'N', 'reference')}), 'no paired anchor')

    def test_forged_promotion_and_duplicate_scout_ids(self):
        self.report['terrain_promotion_only'].reverse()
        self.terrain_rejected(self.report, 'derived promotion')
        rows = fixture()['lanes']
        rows[-1]['run_id'] = rows[-2]['run_id']
        self.terrain_rejected(fixture() | {'lanes': rows}, 'reused scout run IDs')

    def test_original_byte_and_tool_pins(self):
        for kwargs in (dict(replay_raw=self.replay_raw + b' '), dict(manifest_sha='0' * 64)):
            with self.subTest(arg=next(iter(kwargs))), self.assertRaisesRegex(ValueError, 'externally pinned bytes'):
                self.checked(**kwargs)
        first = next(iter(self.bytes))
        self.bytes[first] += b' '
        with self.assertRaisesRegex(ValueError, 'plan.*externally pinned bytes'):
            self.checked()
        self.freeze()
        self.tool_shas['reference']['verifier'] = '0' * 64
        with self.assertRaisesRegex(ValueError, 'verifier bytes'):
            self.checked()
        with self.assertRaisesRegex(ValueError, 'derived promotion'):
            self.checked(pinset_sha='0' * 64)

    def test_wrong_seed_rounding_band_side_or_nonlocal_anchor(self):
        first, second = list(self.plans)[:2]
        current = self.plans[first].copy()
        for key, invalid in (('seed', int(current['seed'])), ('seed', str(int(float(current['seed'])))),
                             ('seed_index', float(current['seed_index'])), ('band', 'F'), ('side', 'forge'),
                             ('anchor', self.plans[second]['anchor'])):
            with self.subTest(key=key, invalid=invalid), self.assertRaisesRegex(ValueError, 'plan binding'):
                self.plans[first] = current | {key: invalid}
                self.freeze()  # Correct new hashes cannot rescue a wrong identity.
                self.checked()

    def test_stale_scout_digest_even_if_plans_resealed(self):
        first = next(iter(self.plans))
        for key in H.SCOUT_KEYS[1:]:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'plan binding'):
                original = self.plans[first]['scout'][key]
                self.plans[first]['scout'][key] = '0' * 64
                self.freeze()
                self.plans[first]['scout'][key] = original
                self.checked()

    def test_plan_set_order_and_no_old_schema(self):
        self.manifest['plans'].reverse()
        with self.assertRaisesRegex(ValueError, 'reordered'):
            self.checked()
        self.manifest['plans'].pop()
        with self.assertRaisesRegex(ValueError, 'all and only'):
            self.checked()
        self.plans[next(iter(self.plans))]['schema'] = H.REF['PLAN26']
        self.freeze()
        with self.assertRaisesRegex(ValueError, 'plan binding'):
            self.checked()

    def test_no_save_or_run_id_reuse_including_nonpromoted_scout(self):
        first, second = list(self.plans)[:2]
        original = self.plans[first]
        for run_id in (self.report['lanes'][0]['run_id'], self.plans[second]['run_id']):
            self.plans[first] = original | dict(run_id=run_id, world='rb-loose-window-' + run_id)
            self.freeze()
            with self.assertRaisesRegex(ValueError, 'UUID reused'):
                self.checked()
        self.plans[first] = original | dict(world='rb-loose-multi-' + original['run_id'])
        self.freeze()
        with self.assertRaisesRegex(ValueError, 'canonical save name'):
            self.checked()


class SampleTest(unittest.TestCase):
    def fixture(self, side):
        # Deliberately only a kernel fixture, not even a serialized raw witness or host receipt.
        spec = C.lane(FRAME, side, 2, 'N')
        x, z = spec['centers_xz'][0]
        run_id = uid(199)
        window = dict(side=side, plan_sha256='c' * 64, run_id=run_id, world='rb-loose-window-' + run_id,
                      seed_index=2, seed=spec['seed'], band='N', anchor=[x, 64, z])
        start = 750
        sample = deepcopy(window) | dict(status='COMPLETE', dimension=H.DIMENSION[side], player_uuid=uid(200),
                                          ticks=[[t, t + 1] for t in range(start, start + H.F['WARMUP'] + H.F['WINDOW'])], joins=[])
        bat = dict(tick=start + H.F['WARMUP'], uuid=uid(201), pos=[x, 30, z], biome='minecraft:plains',
                   species='minecraft:bat', stack=list(H.STACK[side]), cancelled=False, end='same_alive')
        return window, sample, bat

    def test_positive_rb_without_bat_and_bat_zero_branch_both_platforms(self):
        for side in C.SIDES:
            window, sample, bat = self.fixture(side)
            for species, control, counts in (('resourcefulbees:gravel', 'NATIVE_RB', (1, 0)), ('minecraft:bat', 'SAME_WINDOW_BAT', (0, 1))):
                with self.subTest(side=side, control=control):
                    result = H.inspect_native_sample(window, sample | dict(joins=[bat | dict(species=species)]))
                    self.assertEqual(result['control'], control)
                    self.assertEqual((result['confirmed_rb_rows'], result['confirmed_bat_rows']), counts)
                    self.assertFalse(result['observation_accepted'])

    def test_no_control_or_unconfirmed_bat_no_value(self):
        window, sample, bat = self.fixture('forge')
        for joins in ([], [bat | dict(end='missing', cancelled=True)], [bat | dict(end='different')], [bat | dict(end='not_live')]):
            with self.subTest(joins=joins):
                result = H.inspect_native_sample(window, sample | dict(joins=joins))
                self.assertEqual(result['control'], 'NO_CONFIRMED_NATIVE_CONTROL')
                self.assertNotIn('confirmed_rb_rows', result)
                self.assertNotIn('confirmed_bat_rows', result)

    def test_wrong_session_cannot_borrow_bat(self):
        window, sample, bat = self.fixture('reference')
        sample['joins'] = [bat]
        for key, wrong in (('run_id', uid(202)), ('plan_sha256', 'f' * 64), ('world', 'old'),
                           ('seed', str(int(float(sample['seed'])))), ('band', 'M'), ('dimension', 0),
                           ('status', 'ABORTED')):
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'window identity'):
                H.inspect_native_sample(window, sample | {key: wrong})

    def test_only_contiguous_window_ticks_not_warmup_or_next_window(self):
        window, sample, bat = self.fixture('reference')
        for tick in (bat['tick'] - 1, sample['ticks'][-1][1]):
            with self.subTest(tick=tick), self.assertRaisesRegex(ValueError, 'Join tick'):
                H.inspect_native_sample(window, sample | dict(joins=[bat | dict(tick=tick)]))
        with self.assertRaisesRegex(ValueError, 'tick count'):
            H.inspect_native_sample(window, sample | dict(ticks=sample['ticks'][:-1]))
        with self.assertRaisesRegex(ValueError, 'Nonconsecutive'):
            H.inspect_native_sample(window, sample | dict(ticks=sample['ticks'][:10] + [sample['ticks'][9]] + sample['ticks'][11:]))

    def test_other_stack_outside_cancellation_and_duplicate_cannot_control(self):
        window, sample, bat = self.fixture('forge')
        x, y, z = bat['pos']
        for rows, label in (([bat | dict(stack=H.STACK['reference'])], 'insertion stack'),
                            ([bat | dict(stack=H.STACK['forge'][:3] + ['ChunkGen.populate'] + H.STACK['forge'][3:])], 'insertion stack'),
                            ([bat | dict(pos=[x + 128, y, z + 1])], 'radius'),
                            ([bat | dict(cancelled=True)], 'cancelled'), ([bat, bat], 'Duplicate')):
            with self.subTest(label=label), self.assertRaisesRegex(ValueError, label):
                H.inspect_native_sample(window, sample | dict(joins=rows))


if __name__ == '__main__':
    unittest.main()
