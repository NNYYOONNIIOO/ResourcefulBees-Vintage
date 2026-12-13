"""Pure receipt contract tests. Synthetic rows and PNG bytes in memory; no slot, JVM or image files."""
import copy
import hashlib
from io import BytesIO
import json
from pathlib import Path
import runpy
import struct
import unittest
from unittest.mock import Mock, patch
from uuid import UUID
import zlib

HERE = Path(__file__).resolve().parent
RUNNER = runpy.run_path(str(HERE / 'run.py'))
REPLAY = runpy.run_path(str(HERE / 'replay_contexts.py'))


def witness():
    captures = []
    for i, (case, entity, component, slot, tint) in enumerate(RUNNER['CAPTURE_SAMPLES']):
        captures.append(dict(case=case, entity_type=entity, component=json.dumps(component), output_slot=slot, tint=tint,
                             game_type='survival', empty_before=4-i, empty_after=3-i, filled_model=1, insertion_time=1,
                             interaction_time=1, health=6, no_ai=True, server_consumed=True, client_removed=True,
                             same_stack=True, uuid=str(UUID(int=i+100)), held_stack='held', client_stack='capture-'+case,
                             server_stack='capture-'+case))
    frames = []
    fields = ('case', 'context', 'callback', 'renderer_class', 'hand', 'perspective')
    for i, view in enumerate(RUNNER['WORLD_VIEWS']):
        subject = max(i, 3)
        frames.append(dict(zip(fields, view), stack='capture-coal', face_rgb=0x303030, tick=2+i,
                           width=800, height=600, subject_id=subject, subject_uuid=str(UUID(int=subject))))
    frames[-2].update(projected_x=400, projected_y=300, projected_depth=.8, drop_age=25)
    frames[-1].update(frame_rotation=0, facing='south', lookup_without_world_or_owner=True)
    pickup = dict(callback='ItemPickupEvent', event_count=1, drop_id=4, drop_uuid=str(UUID(int=4)),
                  player_uuid=str(UUID(int=3)), server_tick=7, server_slot=1, client_slot=1,
                  server_drop_unindexed=True, dead_index_polls=1,
                  event_stack='capture-coal', server_stack='capture-coal', client_stack='capture-coal')
    frame = dict(frame_id=5, frame_uuid=frames[-1]['subject_uuid'], facing='south', rotation=0,
                 first_person_player=True, extended_reach=False, selected_slot=1)
    aim = dict(frame, state='native-survival-hit', ray_type='ENTITY', ray_entity_id=5, ray_distance=2.46875,
               recovered_main_hand=True, main_hand_empty=False, displayed_empty=True, displayed_matches=False)
    mount = dict(frame, state='waiting-for-stock-frame-render', ray_type='MISS', recovered_main_hand=False,
                 main_hand_empty=True, displayed_empty=False, displayed_matches=True)
    return dict(run_id='example', forge=RUNNER['FORGE'], ffd=RUNNER['FFD'], language='en_us', scenario=RUNNER['WORLD_SCENARIO'],
                passed=True, renderer='example', observations=[], failed_cases=[], captures=captures,
                world_contexts=dict(actions=list(RUNNER['WORLD_ACTIONS']), frames=frames, pickup=pickup,
                                    frame_aim=aim, frame_trace=mount))


class WorldReceiptContractTest(unittest.TestCase):
    def test_ordered_bound_views(self):
        RUNNER['verify_world_rows'](witness(), 'example')

    def test_reject_an_explicit_failure_even_with_complete_native_rows(self):
        item = witness()
        item['passed'] = False
        with self.assertRaisesRegex(ValueError, 'Incomplete live world contexts witness: None'):
            RUNNER['verify_world_rows'](item, 'example')

    def test_reject_contradictory_error_even_with_completed_rows(self):
        item = witness()
        item['error'] = 'timed out before shutdown'
        with self.assertRaisesRegex(ValueError, 'Incomplete live world contexts witness'):
            RUNNER['verify_world_rows'](item, 'example')

    def test_reject_other_scenarios_and_missing_native_pickup(self):
        item = witness()
        item['scenario'] = RUNNER['ICON_SCENARIO']
        with self.assertRaisesRegex(ValueError, 'Incomplete live world contexts'):
            RUNNER['verify_world_rows'](item, 'example')
        item = witness()
        item['world_contexts']['actions'].remove('recovered-same-stack')
        with self.assertRaisesRegex(ValueError, 'Missing stock hand/toss/pickup/frame'):
            RUNNER['verify_world_rows'](item, 'example')

    def test_reject_wrong_hand_stack_and_native_frame(self):
        original = witness()
        for i, edits in [(2, {'hand': 'MAIN_HAND'}), (4, {'stack': 'different'}), (5, {'frame_rotation': 1}),
                         (5, {'lookup_without_world_or_owner': False})]:
            with self.subTest(i=i, edits=edits):
                item = copy.deepcopy(original)
                item['world_contexts']['frames'][i].update(edits)
                with self.assertRaises(ValueError):
                    RUNNER['verify_world_rows'](item, 'example')

    def test_require_true_post_pickup_then_cleanup_and_exact_slot(self):
        for edits in ({'callback': 'EntityItemPickupEvent'}, {'server_drop_unindexed': False}, {'client_slot': 7},
                      {'drop_uuid': str(UUID(int=8))}, {'event_count': 2}, {'event_stack': 'not-the-capture'}):
            with self.subTest(edits=edits):
                item = witness()
                item['world_contexts']['pickup'].update(edits)
                with self.assertRaisesRegex(ValueError, 'Missing exact native pickup'):
                    RUNNER['verify_world_rows'](item, 'example')
        item = witness()
        del item['world_contexts']['pickup']
        with self.assertRaisesRegex(ValueError, 'Missing exact native pickup'):
            RUNNER['verify_world_rows'](item, 'example')

    def test_require_the_native_survival_hit_on_the_recovered_slot_and_fixed_subject(self):
        for edits in ({'ray_type': 'MISS'}, {'ray_distance': 3.001}, {'ray_distance': float('nan')},
                      {'ray_distance': True}, {'first_person_player': False}, {'extended_reach': True},
                      {'ray_entity_id': 4}, {'frame_uuid': str(UUID(int=6))}, {'selected_slot': 0},
                      {'recovered_main_hand': False}, {'displayed_empty': False}):
            with self.subTest(edits=edits):
                item = witness()
                item['world_contexts']['frame_aim'].update(edits)
                with self.assertRaisesRegex(ValueError, 'Missing exact native survival frame aim'):
                    RUNNER['verify_world_rows'](item, 'example')
        item = witness()
        del item['world_contexts']['frame_aim']
        with self.assertRaisesRegex(ValueError, 'Missing exact native survival frame aim'):
            RUNNER['verify_world_rows'](item, 'example')

    def test_allow_inclusive_reach_and_no_later_ray_at_the_render_stage(self):
        item = witness()
        item['world_contexts']['frame_aim']['ray_distance'] = 3.0
        # The later trace observes the fitted stack, not a second click or aim.
        RUNNER['verify_world_rows'](item, 'example')

    def test_require_the_synchronized_mount_trace_for_the_fixed_subject(self):
        for edits in ({'state': 'waiting-for-authoritative-mount'}, {'displayed_matches': False},
                      {'main_hand_empty': False}, {'rotation': 1}, {'frame_id': 4}):
            with self.subTest(edits=edits):
                item = witness()
                item['world_contexts']['frame_trace'].update(edits)
                with self.assertRaisesRegex(ValueError, 'Missing synchronized wall-frame mount trace'):
                    RUNNER['verify_world_rows'](item, 'example')
        item = witness()
        del item['world_contexts']['frame_trace']
        with self.assertRaisesRegex(ValueError, 'Missing synchronized wall-frame mount trace'):
            RUNNER['verify_world_rows'](item, 'example')

    def test_reject_unframed_or_reused_drop(self):
        item = witness()
        item['world_contexts']['frames'][4]['projected_y'] = 25
        with self.assertRaisesRegex(ValueError, 'not visibly framed'):
            RUNNER['verify_world_rows'](item, 'example')
        item = witness()
        item['world_contexts']['frames'][4]['subject_id'] = 3
        with self.assertRaisesRegex(ValueError, 'distinct tracked drop'):
            RUNNER['verify_world_rows'](item, 'example')


def chunk(kind, payload=b''):
    return struct.pack('>I', len(payload)) + kind + payload + struct.pack('>I', zlib.crc32(kind + payload))


def framebuffer(sample, *, width=800, height=600, compressed=None):
    if compressed is None:
        compressed = zlib.compress((b'\x00' + bytes([sample]) * (width * 3)) * height)
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', compressed) + chunk(b'IEND'))


class WorldFramebufferTest(unittest.TestCase):
    def setUp(self):
        self.frames = {case + '.png': framebuffer(i) for i, case in enumerate(RUNNER['WORLD_CASES'])}

    def verify(self):
        captured = {name: hashlib.sha256(data).hexdigest() for name, data in self.frames.items()}
        captured['result.json'] = 'synthetic'
        with patch.object(Path, 'open', lambda path, *args, **kwargs: BytesIO(self.frames[path.name])):
            RUNNER['verify_world'](witness(), 'example', captured, Path('memory-only'))

    def test_accept_complete_distinct_framebuffers_for_review(self):
        self.verify()

    def test_reject_truncated_corrupt_or_wrong_size_framebuffers(self):
        original = self.frames['fixed.png']
        for bad in (original[:24], original[:-12], original[:-1] + b'\x00',
                    framebuffer(5, width=799), framebuffer(5, compressed=b'bad IDAT'),
                    framebuffer(5, compressed=zlib.compress(b'short image'))):
            with self.subTest(length=len(bad)):
                self.frames['fixed.png'] = bad
                with self.assertRaisesRegex(ValueError, 'world framebuffer'):
                    self.verify()

    def test_reject_missing_or_duplicated_framebuffers(self):
        self.frames['fixed.png'] = self.frames['ground.png']
        with self.assertRaisesRegex(ValueError, 'Incomplete or repeated raw world framebuffer'):
            self.verify()
        del self.frames['fixed.png']
        with self.assertRaisesRegex(ValueError, 'Incomplete or repeated raw world framebuffer'):
            self.verify()


class WorldColdReplayGateTest(unittest.TestCase):
    def test_reject_failed_or_contradictory_session_before_reading_artifacts(self):
        completed = dict(scenario=RUNNER['WORLD_SCENARIO'], verdict='CAPTURED_REVIEW_REQUIRED', launcher_exit=0,
                         jvm_exit=0, image_review_required=True)
        for edits in ({'verdict': 'FAIL'}, {'verdict': 'PASS'}, {'error': 'incomplete'},
                      {'launcher_exit': False}, {'jvm_exit': 1}, {'image_review_required': 1}):
            with self.subTest(edits=edits):
                session = Mock(spec=Path)
                session.resolve.return_value = session
                session.name = 'session.json'
                session.parent = Path('memory-only')
                session.read_bytes.return_value = json.dumps(dict(completed, **edits)).encode()
                with self.assertRaisesRegex(ValueError, 'Not a completed world-context capture'):
                    REPLAY['replay'](session, '', '')


if __name__ == '__main__':
    unittest.main()
