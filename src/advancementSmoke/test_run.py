"""Runner contract without subprocesses, disk fixtures, or a Forge launch."""
import json
from pathlib import Path
import runpy
import unittest
from unittest.mock import MagicMock, patch

RUN = runpy.run_path(str(Path(__file__).with_name('run-release.py')))


def evidence(phase):
    return {'phase': phase, 'jvm': f'{phase}@host', 'jvm_started_ms': 100 if phase == 'write' else 200,
            'effective_side': 'SERVER',
            'players': {'KITTEN': {'criteria': {'kitten_bee/has_kitten_jar': 42}}}, 'cold_trigger': phase == 'read'}


class AdvancementRunnerTest(unittest.TestCase):
    def phase(self, phase, report, code=0, exit_confirmed=True):
        profile = MagicMock()
        result = profile.__truediv__.return_value
        result.is_file.return_value = True
        result.read_text.return_value = json.dumps(report)
        state = {'launch_attempted': False, 'child_exit_confirmed': False}

        def launch(java, cmd, active, env, log, child):
            self.assertEqual([java, f'-Dresourcefulbees.advancementSmoke={phase}', 'launch'], cmd)
            self.assertIs(profile, active)
            child.update(launch_attempted=True, child_exit_confirmed=exit_confirmed)
            return code

        with patch.dict(RUN['SCULK'], {'launch': launch}), patch.dict(RUN['SLOT'], {'log_tail': lambda *a: None}):
            return RUN['run_phase'](phase, 'java', ['java', 'launch'], profile, {}, Path('slot'), state)

    def test_cold_pair_matches_separate_jvms(self):
        phases = {name: self.phase(name, evidence(name)) for name in ('write', 'read')}
        self.assertTrue(RUN['phases_match'](phases))

    def test_cold_pair_rejects_reused_jvm_or_missing_read(self):
        write = self.phase('write', evidence('write'))
        self.assertFalse(RUN['phases_match']({'write': write}))
        read = self.phase('read', dict(evidence('read'), jvm=write['proof']['jvm']))
        self.assertFalse(RUN['phases_match']({'write': write, 'read': read}))

    def test_cold_pair_rejects_changed_criterion_time(self):
        changed = evidence('read')
        changed['players']['KITTEN']['criteria']['kitten_bee/has_kitten_jar'] += 1
        phases = {'write': self.phase('write', evidence('write')), 'read': self.phase('read', changed)}
        self.assertFalse(RUN['phases_match'](phases))

    def test_read_requires_live_trigger_and_matching_phase(self):
        self.assertFalse(self.phase('read', evidence('write'))['passed'])
        self.assertFalse(self.phase('read', dict(evidence('read'), cold_trigger=False))['passed'])

    def test_read_requires_forge_server_side(self):
        self.assertFalse(self.phase('read', dict(evidence('read'), effective_side='CLIENT'))['passed'])

    def test_failed_phase_log_is_linked_under_receipt_name(self):
        slot, receipt = Path('slot'), Path('receipts/advancement-negative.json')
        phases = {'write': {}, 'read': {}}
        with patch.object(Path, 'is_file', autospec=True, side_effect=lambda path: path.name == 'forge-write.log'), \
                patch.object(Path, 'hardlink_to', autospec=True) as link:
            RUN['publish_failure_logs'](slot, receipt, phases)
        link.assert_called_once_with(receipt.with_name('advancement-negative.write.failed.log'), slot / 'forge-write.log')
        self.assertEqual(phases, {'write': {'failure_log': 'advancement-negative.write.failed.log'}, 'read': {}})

    def test_result_requires_clean_confirmed_child_exit(self):
        self.assertFalse(self.phase('write', evidence('write'), code=1)['passed'])
        self.assertFalse(self.phase('write', evidence('write'), exit_confirmed=False)['passed'])


if __name__ == '__main__':
    unittest.main()
