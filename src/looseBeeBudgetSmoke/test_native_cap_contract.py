"""Offline contract counterexamples only; no game or fabricated run receipt."""
from copy import deepcopy
from pathlib import Path
import unittest

from contract import CATEGORY, NETHER_GENERATOR, SEED
from native_cap_contract import validate_native_cap_witness
from test_run import RELEASE, make_zip

RUN = '10d68a09-ffb6-40d4-a0cc-59da592e8118'


def sample():
    rows = []
    for name, cows, rb in (('mixed-nine-native-two-rb', 8, 2), ('eleven-native-no-rb', 10, 0)):
        native = cows + 1
        counts = dict(creature=native, creature_all=11, bee=rb, bee_all=rb)
        rows.append(dict(
            id=name, dimension=0, player_chunk=[4, 8], resident_chunk=[8, 9],
            residents={'minecraft:cow': list(range(20, 20+cows)), 'farmers_future_delight:bee': [33],
                       'resourcefulbees:coal_bee': [41, 42][:rb]},
            before=dict(counts), after=dict(counts), roster_unchanged=True, spawner_return_not_births=0,
            gates={'creature': dict(before=native, limit=10, scan_count=289, eligible=0, iterator_reached=bool(rb)),
                   'bee': dict(before=rb, limit=19, scan_count=289, eligible=0, iterator_reached=True)}))
    return dict(mode='native-cap', status='OBSERVED', run_id=RUN, forge='14.23.5.2859', ffd='1.7.1:9983436',
                port='resourcefulbees-port.jar', seed=SEED, world_time=0, map_features=False,
                nether_generator=NETHER_GENERATOR, category=deepcopy(CATEGORY),
                spawner_before_probe_sha256='a' * 64, lanes=rows)


class NativeCapChecks(unittest.TestCase):
    def test_accepts_only_two_ordered_cap_controls(self):
        report = sample()
        validate_native_cap_witness(report, RUN)
        report['lanes'].reverse()
        with self.assertRaisesRegex(ValueError, 'ordered scenario matrix'):
            validate_native_cap_witness(report, RUN)

    def test_old_double_count_is_red_even_if_gate_and_snapshot_agree(self):
        report = sample()
        lane = report['lanes'][0]
        lane['before']['creature'] = lane['after']['creature'] = 11
        lane['gates']['creature'].update(before=11, iterator_reached=False)
        with self.assertRaisesRegex(ValueError, 'initial spawn and unfiltered populations'):
            validate_native_cap_witness(report, RUN)

    def test_positive_must_reach_iterator_and_negative_must_not(self):
        for index in (0, 1):
            with self.subTest(index=index):
                report = sample()
                report['lanes'][index]['gates']['creature']['iterator_reached'] = bool(index)
                with self.assertRaisesRegex(ValueError, 'observed fall-through'):
                    validate_native_cap_witness(report, RUN)

    def test_no_creature_comparison_or_extra_sent_chunk_is_not_cap_evidence(self):
        for mutated in ({'scan_count': 288}, {'eligible': 1}, {'limit': 11}):
            with self.subTest(mutated=mutated):
                report = sample()
                report['lanes'][0]['gates']['creature'].update(mutated)
                with self.assertRaisesRegex(ValueError, 'Live Forge operands'):
                    validate_native_cap_witness(report, RUN)
        report = sample()
        del report['lanes'][0]['gates']['creature']
        with self.assertRaisesRegex(ValueError, 'Live Forge operands'):
            validate_native_cap_witness(report, RUN)

    def test_resident_substitution_and_unfiltered_loss_are_rejected(self):
        report = sample()
        roster = report['lanes'][0]['residents']
        roster['minecraft:bee'] = roster.pop('farmers_future_delight:bee')
        with self.assertRaisesRegex(ValueError, 'registered resident kinds'):
            validate_native_cap_witness(report, RUN)
        report = sample()
        report['lanes'][0]['after']['creature_all'] = 9
        with self.assertRaisesRegex(ValueError, 'final spawn and unfiltered populations'):
            validate_native_cap_witness(report, RUN)

    def test_native_mode_does_not_change_legacy_flags(self):
        args = ('java', Path('probe.jar'), [], Path('profile'), Path('home'), Path('tmp'), RUN)
        command = RELEASE['java_command']
        production = '-Drb.looseBeeBudget.production=true'
        native = '-Drb.looseBeeBudget.nativeCap=true'
        self.assertIn(production, command(*args, native_cap=True))
        self.assertIn(native, command(*args, native_cap=True))
        self.assertNotIn(native, command(*args, production=True))
        self.assertNotIn(production, command(*args))

    def test_r25_srg_can_still_preflight_but_not_for_native_cap(self):
        prefix = RELEASE['PREFIX']
        port = 'com/teamresourceful/resourcefulbees/'
        release = {port + 'worldgen/BeeNaturalSpawns.class': b'', port + 'entity/EntityResourcefulBee.class': b'func_70636_d',
                   port + 'core/LooseBeeSpawnerTransformer.class': b'', port + 'worldgen/LooseBeeSpawnHooks.class': b''}
        probe = {prefix + 'BudgetFixture.class': b'func_77192_a', prefix + 'BudgetMain.class': b'',
                 prefix + 'BudgetTrace.class': b'', prefix + 'launch/BudgetAgent.class': b'localGate',
                 prefix + 'launch/BudgetTweaker.class': b'', 'META-INF/MANIFEST.MF': 'Premain-Class: ' + RELEASE['AGENT']}
        verify = RELEASE['verify_jars']
        verify(make_zip(release), make_zip(probe), production=True)
        with self.assertRaisesRegex(ValueError, 'rebuilt cap-only SRG probe'):
            verify(make_zip(release), make_zip(probe), native_cap=True)
        probe.update({prefix + 'NativeCapFixture.class': b'func_77192_a', prefix + 'NativeCapFixture$Capture.class': b'',
                      prefix + 'BudgetTrace.class': b'rb.looseBeeBudget.nativeCap'})
        verify(make_zip(release), make_zip(probe), native_cap=True)


if __name__ == '__main__':
    unittest.main()
