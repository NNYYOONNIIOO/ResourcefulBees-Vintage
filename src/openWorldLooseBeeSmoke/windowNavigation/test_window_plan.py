"""Offline wiring tests with in-memory terrain and ZIP fixtures, never runtime evidence."""

from io import BytesIO
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import window_plan as window

REF = window.REF
RUN = '44c89f5e-81af-4635-af60-256c499ba028'
WORLD = 'rb-loose-test'
PORT = window.WORK / 'inputs/test-port.jar'
OBSERVER = window.WORK / 'tools/test-observer.jar'
PROBE_SHA = '2' * 64


def inputs(side):
    artifacts = (dict(rb='1' * 64, forge=REF['FORGE_SHA'], ffd=REF['F']['FFD_SHA'])
                 if side == 'forge' else dict(REF['PINS26']))
    scout = dict(schema=REF['TERRAIN'], side=side, source=REF['SCOUT_SOURCE'][side],
                 protocol_sha256=REF['PROTOCOL_SHA'], world_seed=REF['SEED'], artifacts=artifacts,
                 candidates=[dict(center=dict(pos=[0, 64, 0], biome=REF['PLAINS'], standing='dry_clear'),
                                  cells=[dict(pos=[x, 64, z], biome=REF['PLAINS']) for x, z in REF['OFFSETS']])])
    raw = REF['encode'](scout)
    return dict(side=side, selection=REF['select_anchor'](raw, side)), raw


def plan(base, scout, **overrides):
    kwargs = dict(run_id=RUN, world=WORLD, probe_jar=OBSERVER, probe_sha256=PROBE_SHA,
                  port_jar=PORT if base['side'] == 'forge' else None, input_mode='human-visible')
    return window.prepare(base, scout, **(kwargs | overrides))


def probe(side, *, major_override=None, unexpected_file=None, manifest=None, old_forge=False):
    markers = b'PLAN_FROZEN'
    if side == 'forge':
        prefix, main, major = window.FORGE_PREFIX, 'LooseBeeRecorder', 52
        companion, content = prefix + 'LooseBeeRecorder$Window.class', b'func_82737_E func_184103_al'
        if not old_forge:
            markers = b'RB_LOOSE_WINDOW PLAN_FROZEN {} {} {}'
            content += b' RB_LOOSE_WINDOW WINDOW_COMPLETE {} {}'
    else:
        prefix, main, major = window.REFERENCE_PREFIX, 'LooseBeeObserver', 69
        companion, content = 'META-INF/neoforge.mods.toml', b'rb26_open_world_loose_bee_smoke'
    buffer = BytesIO()
    with ZipFile(buffer, 'w') as jar:
        jar.writestr(prefix + main + '.class', b'\xca\xfe\xba\xbe\x00\x00' + (major_override or major).to_bytes(2, 'big') + markers)
        jar.writestr(companion, content)
        jar.writestr(prefix + 'NativeJoinPath.class', b'bytes not used as code')
        if manifest is not None:
            jar.writestr('META-INF/MANIFEST.MF', manifest)
        if unexpected_file is not None:
            jar.writestr(unexpected_file, b'extra bytes')
    return buffer


class WindowPlan(unittest.TestCase):
    def test_forge_reuses_the_actual_artifact_pin_and_binding(self):
        base, scout = inputs('forge')
        with patch.object(window, 'checked_jar', side_effect=lambda p, h, _: {'path': str(p), 'sha256': h}) as jars, \
             patch.object(window, 'probe_shape'):
            result = plan(base, scout)
        self.assertEqual(jars.call_args_list[0].args[:2], (PORT, base['selection']['artifacts']['rb']))
        self.assertEqual(jars.call_args_list[1].args[:2], (OBSERVER, PROBE_SHA))
        raw = REF['encode'](result['plan'])
        self.assertEqual(result['plan_sha256'], REF['sha'](raw))
        self.assertEqual(result['forge_binding'], REF['forge_binding'](raw, scout))
        self.assertEqual(result['plan']['anchor'], [0, 64, 0])
        self.assertEqual(result['status'], 'PLAN_READY_NOT_STARTED')
        self.assertNotIn('data', result)

    def test_reference_plan_remains_old_schema_and_mode_is_only_intent(self):
        base, scout = inputs('reference')
        with patch.object(window, 'checked_jar') as jars, patch.object(window, 'probe_shape'):
            result = plan(base, scout, input_mode='native-keys-visible')
        self.assertEqual(jars.call_args.args[:2], (OBSERVER, PROBE_SHA))
        self.assertEqual(result['input_mode_intent'], 'native-keys-visible')
        self.assertNotIn('input_mode_intent', result['plan'])
        self.assertIsNone(result['forge_binding'])
        parsed = REF['validate_plan26'](REF['encode'](result['plan']))
        self.assertEqual(parsed['scout_sha256'], REF['sha'](scout))

    def test_unavailable_bails_before_any_jar_check(self):
        base, scout = inputs('reference')
        base['selection'] = {'status': 'UNAVAILABLE'}
        with patch.object(window, 'checked_jar') as jar, self.assertRaisesRegex(ValueError, 'No qualifying base-frame anchor'):
            plan(base, scout)
        jar.assert_not_called()

    def test_modes_and_port_are_lane_specific(self):
        ref, r = inputs('reference')
        forge, f = inputs('forge')
        for base, scout, kwargs in ((ref, r, {'port_jar': PORT}), (forge, f, {'port_jar': None}),
                                    (forge, f, {'input_mode': 'teleport'})):
            with self.subTest(side=base['side'], kwargs=kwargs), self.assertRaises(ValueError):
                plan(base, scout, **kwargs)

    def test_current_port_with_a_different_digest_is_not_substituted(self):
        with patch.object(window, 'real_file'), patch.object(window, 'file_sha', return_value='c' * 64):
            with self.assertRaisesRegex(ValueError, 'Terrain-bound Port SHA-256 mismatch'):
                window.checked_jar(PORT, '1' * 64, 'Terrain-bound Port')

    def test_slot_inputs_and_unarchived_receipts_are_rejected_without_reading(self):
        paths = (window.WORK / 'run/rb-active-instance/arbitrary.jar', window.WORK / 'tmp/unsaved.json')
        with patch.object(window, 'real_file') as file:
            with self.assertRaisesRegex(ValueError, 'outside run/'):
                window.checked_jar(paths[0], PROBE_SHA, 'Window observer')
            for side in window.LANES:
                with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'receipt'):
                    window.archive(side, paths[1])
        file.assert_not_called()

    def test_observer_payload_check_rejects_wrong_engine_or_extra_files(self):
        for side in window.LANES:
            with self.subTest(side=side):
                window.probe_shape(probe(side), side)
                with self.assertRaisesRegex(ValueError, 'stock window observer'):
                    window.probe_shape(probe(side, major_override=51), side)
                with self.assertRaisesRegex(ValueError, 'Unexpected window observer payload'):
                    window.probe_shape(probe(side, unexpected_file='other/mod.class'), side)

    def test_forge_archive_cannot_start_from_old_unbound_log_observer(self):
        with self.assertRaisesRegex(ValueError, 'PID and raw witness hash'):
            window.probe_shape(probe('forge', old_forge=True), 'forge')

    def test_agent_or_transformer_manifest_rejects(self):
        for manifest in (b'Premain-Class: Example', b'FMLCorePlugin: Example', b'TweakClass: Example'):
            with self.subTest(manifest=manifest), self.assertRaisesRegex(ValueError, 'bootstrap or transformer'):
                window.probe_shape(probe('forge', manifest=manifest), 'forge')


if __name__ == '__main__':
    unittest.main()
