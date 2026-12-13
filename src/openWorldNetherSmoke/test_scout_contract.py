"""Use one synthetic cell in memory to exercise receipt parsing, never as runtime evidence."""

from contextlib import redirect_stdout
from io import StringIO
import json
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch

import scout_contract as c
from test_verify import LOCK_BYTES, MARKER_BYTES, engine_nbt, stock_gzip
import verify as v
from verify import PROTOCOL_SHA256, load_protocol, sha


class ScoutContractTest(unittest.TestCase):
    def setUp(self):
        self.protocol = load_protocol()
        self.protocol['nests'].update(scout_chunk_bounds_inclusive=[-1, -1], draw_count=1)
        self.id = 'contract-only-not-a-run'
        common = dict(run_id=self.id, protocol_sha256=PROTOCOL_SHA256)
        zero = {name: 0 for name in c.COUNTERS}
        counts = {**zero, **{name: 0 for name in c.WORLD_COUNTERS}}
        expected = {key: value for key, value in self.protocol['world'].items()
                    if key not in ('players', 'world_ticks_through_census')}
        expected.update(dimension=-1, same_as_generator_source=True, api_world_is_null=True, ffd_mode='AUTO', min_y=0,
                        provider_terrain_height=128, world_build_height=256,
                        attached_xyz_source='xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource')
        self.witness = dict(schema='rb-open-world-forge/nether-scout-witness-v1', **common,
                            scope='scout_only_no_census', world_seed=self.protocol['world_seed'], status='SCOUTED',
                            provider_observer=c.OBSERVER, forge='14.23.5.2859', ffd='1.7.1:9983436',
                            generator=self.protocol['forge']['generator'], effective_settings=expected,
                            before=counts.copy(), after=counts.copy(), shutdown=zero, frame_chunks=1, xyz_queries=48)
        self.raw = dict(schema='rb-open-world-forge/nether-scout-raw-v1', **common, xyz_queries=48,
                        palette=[dict(ffd_id=value, legacy='minecraft:hell') for value in c.PALETTE],
                        rows=[dict(chunk=[-1, -1], layers=[[0] * 16 for _ in range(3)], wastes_masks=[65535] * 3)],
                        frame=[[-1, -1]])

    def validate(self):
        raw = json.dumps(self.raw).encode('utf-8')
        self.witness['raw_sha256'] = sha(raw)
        return c.validate_capture(self.protocol, self.id, self.witness, raw)

    def test_scout_only_summary_is_not_a_census(self):
        self.assertEqual(self.validate(), ('SCOUTED', {'frame_chunks': 1, 'xyz_queries': 48}))
        self.raw['census'] = []
        with self.assertRaisesRegex(ValueError, 'raw scout shape'):
            self.validate()

    def test_provider_entry_is_rejected_even_if_loaded_count_is_zero(self):
        self.witness['after']['provider_entries'] = 1
        with self.assertRaisesRegex(ValueError, 'after: nonzero'):
            self.validate()

    def test_recompute_mask_and_frame_from_raw_values(self):
        self.raw['rows'][0]['wastes_masks'][0] = 0
        with self.assertRaisesRegex(ValueError, 'mask inconsistent'):
            self.validate()
        self.raw['rows'][0]['wastes_masks'][0] = 65535
        self.raw['frame'] = []
        with self.assertRaisesRegex(ValueError, 'Frame inconsistent'):
            self.validate()

    def test_preload_is_unavailable_with_no_raw_frame(self):
        self.witness.update(status='UNAVAILABLE', reason='preloaded_or_requested')
        self.assertEqual(c.validate_capture(self.protocol, self.id, self.witness, None), ('UNAVAILABLE', None))
        with self.assertRaisesRegex(ValueError, 'must not publish'):
            self.validate()


    def archive(self, marker=MARKER_BYTES):
        # Exercise the standalone verifier with virtual sibling files. It must never use the slot.
        replay = runpy.run_path(str(Path(__file__).with_name('run-scout.py')))['verify_receipt']
        helpers = replay.__globals__
        path = Path('memory-only') / 'scout.json'
        outputs = helpers['outputs_for'](path)
        raw = json.dumps(self.raw).encode('utf-8')
        self.witness['raw_sha256'] = sha(raw)
        files = {outputs['protocol']: v.PROTOCOL.read_bytes(), outputs['witness']: json.dumps(self.witness).encode('utf-8'),
                 outputs['raw']: raw, outputs['log']: b'not a real Forge log'}
        native = {v.LOCK: LOCK_BYTES, v.MARKER: marker}
        proof = dict(schema='rb-open-world-forge/nether-scout-receipt-v1', scope='scout_only_no_census',
                     run_id=self.id, protocol_sha256=PROTOCOL_SHA256, launch_attempted=True, child_exit_confirmed=True,
                     jvm_exit=0, status=self.witness['status'], scout={'frame_chunks': len(self.raw['frame']), 'xyz_queries': 48},
                     inputs_sha256=dict(ffd=self.protocol['forge']['ffd_sha256'], forge=helpers['HEADLESS']['FORGE_SHA'],
                                        vanilla_server=helpers['HEADLESS']['SERVER_SHA'], rb='1' * 64, probe='2' * 64),
                     files={key: dict(file=value.name, sha256=sha(files[value])) for key, value in outputs.items()},
                     world_footprint=dict(phase='scout', engine_marker=v.ENGINE, empty_region_headers=0,
                                          native_bootstrap_hex={name: data.hex() for name, data in native.items()},
                                          files_sha256={name: sha(data) for name, data in native.items()}))
        if 'reason' in self.witness:
            proof['reason'] = self.witness['reason']
        files[path] = json.dumps(proof).encode('utf-8')
        return replay, path, outputs, files

    def replay(self, replay, path, files):
        output = StringIO()
        mocks = dict(read=lambda file, _: files[file], SHA=lambda file: sha(files[file]),
                     regular=lambda file: self.assertIn(file, files), SLOT={})
        with patch.dict(replay.__globals__, mocks), patch.object(v, 'load_protocol', return_value=self.protocol), redirect_stdout(output):
            self.assertEqual(replay(path), 0)
        return json.loads(output.getvalue())

    def test_archived_scout_replays_without_a_slot(self):
        replay, path, _, files = self.archive()
        result = self.replay(replay, path, files)
        self.assertEqual(result, dict(status='SCOUTED', scope='scout_only_no_census',
                                      scout={'frame_chunks': 1, 'xyz_queries': 48}, receipt_sha256=sha(files[path])))

    def test_replay_detects_changed_archive(self):
        replay, path, outputs, files = self.archive()
        files[outputs['log']] += b' changed'
        with self.assertRaisesRegex(ValueError, 'Archived log changed'):
            self.replay(replay, path, files)

    def test_replay_checks_marker_structure_even_when_its_hash_matches(self):
        replay, path, _, files = self.archive(marker=stock_gzip(engine_nbt('legacy')))
        with self.assertRaisesRegex(ValueError, 'data.Engine'):
            self.replay(replay, path, files)

    def test_replay_accepts_short_frame_without_a_partial_population(self):
        self.raw.update(rows=[dict(chunk=[-1, -1], layers=[[1] * 16 for _ in range(3)], wastes_masks=[0] * 3)], frame=[])
        self.witness.update(status='UNAVAILABLE', reason='short_frame', frame_chunks=0)
        replay, path, _, files = self.archive()
        result = self.replay(replay, path, files)
        self.assertEqual((result['status'], result['scout']), ('UNAVAILABLE', {'frame_chunks': 0, 'xyz_queries': 48}))


if __name__ == '__main__':
    unittest.main()
