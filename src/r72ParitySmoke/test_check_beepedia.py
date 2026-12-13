"""Exercise the Beepedia evidence through the real R72 receipt validator."""
import base64
import gzip
import json
from pathlib import Path
import runpy
import struct
import unittest
from uuid import UUID


HERE = Path(__file__).resolve().parent
ENVELOPE = runpy.run_path(str(HERE / 'test_runner_contract.py'))
RUNNER = ENVELOPE['RUNNER']
BEE = 'resourcefulbees:wither_bee'
TRAIT = 'resourcefulbees:nether'
LOCKED = 'resourcefulbees:coal_bee'
SEEN = 1_800_000_000  # Fits TAG_Int too; tests must distinguish it from TAG_Long.


def tag(kind, name, payload):
    encoded = name.encode('ascii')
    return struct.pack('>BH', kind, len(encoded)) + encoded + payload


def compound(name, *children):
    return tag(10, name, b''.join(children) + b'\x00')


def player_save(owner, time_type=4, seen=SEEN):
    timestamp = tag(time_type, BEE, struct.pack('>q' if time_type == 4 else '>i', seen))
    discoveries = compound('resourcefulbees:bee_discovery', timestamp)
    forge_data = compound('ForgeData', compound('PlayerPersisted', discoveries))
    most, least = struct.unpack('>qq', UUID(owner).bytes)
    return base64.b64encode(gzip.compress(compound('',
        tag(4, 'UUIDMost', struct.pack('>q', most)), tag(4, 'UUIDLeast', struct.pack('>q', least)), forge_data),
        mtime=0)).decode('ascii')


def page(id='', section='OVERVIEW', category='BEES', trait='', query=''):
    return {'page': id, 'trait': trait, 'category': category, 'section': section, 'query': query}


def beepedia_trace():
    raw = ENVELOPE['envelope'](['beepedia'])
    world = raw['server']
    world['lanes']['beepedia']['evidence'] = {
        'book': 'resourcefulbees:beepedia', 'bee': BEE, 'known_before': False,
        'first_interaction_handled': True, 'repeat_interaction_handled': True,
        'first_seen': SEEN, 'after_repeat': SEEN, 'book_has_nbt': False,
        'persisted_long': True, 'persisted_seen': SEEN, 'player_nbt_gzip_base64': player_save(world['player']),
        'position_unchanged': True, 'dimension_unchanged': True, 'container_unchanged': True,
        'player_uuid': world['player'], 'native_start_tick': world['start_tick'], 'native_end_tick': world['end_tick'],
    }
    client = raw['client']['beepedia']
    client['screen'] = 'com.teamresourceful.resourcefulbees.client.GuiBeepedia'
    query = 'wither_bee'
    client['evidence'] = {
        'driver': 'scripted-gui-handlers', 'book': 'resourcefulbees:beepedia', 'creative_book': False,
        'item_use_result': 'SUCCESS', 'player_uuid': world['player'], 'first_seen_client': SEEN,
        'locked': {'id': LOCKED, 'enabled': False, 'known': False, 'label': '???',
                   'before_click': page(), 'after_click': page(), 'query': LOCKED, 'results': []},
        'query': query, 'search_results': [BEE], 'opened_bee': page(BEE, query=query),
        'bee_traits': page(BEE, section='TRAITS', query=query),
        'trait_open': page(TRAIT, trait=TRAIT, query=query),
        'on_honey_category': page(TRAIT, category='HONEY', trait=TRAIT, query=query), 'honey_results': [],
        'on_bees_category': page(TRAIT, trait=TRAIT, query=query), 'restored_results': [BEE],
        'reselected_bee': page(BEE, query=query), 'final': page(TRAIT, trait=TRAIT, query=query),
        'final_screen': 'GuiBeepedia', 'gui_width': 512, 'gui_height': 384,
        'framebuffer_width': 1024, 'framebuffer_height': 768, 'hover_x': 230, 'hover_y': 60,
        'tooltip': {'event': 'RenderTooltipEvent.PostText', 'stack': 'minecraft:netherrack',
                    'display_name': 'Netherrack', 'lines': ['Netherrack']},
    }
    return raw


def failures(raw):
    return RUNNER.validate_trace(json.dumps(raw).encode(), raw['run'], ['beepedia'])[1]


class BeepediaContract(unittest.TestCase):
    def test_actual_runner_metadata_is_sufficient_without_a_live_save_path(self):
        self.assertEqual(failures(beepedia_trace()), {})

    def test_discovery_must_start_at_zero_to_complete_by_runner_end(self):
        raw = beepedia_trace()
        row = raw['server']['lanes']['beepedia']['evidence']
        row['native_start_tick'] += 1
        row['native_end_tick'] += 1  # 400 ticks long, but too late to fit this runner.
        self.assertRegex(failures(raw)['beepedia/server'], 'native.*tick')

    def test_numeric_int_in_player_save_cannot_pass_as_nbt_long(self):
        raw = beepedia_trace()
        raw['server']['lanes']['beepedia']['evidence']['player_nbt_gzip_base64'] = player_save(
            raw['server']['player'], time_type=3)
        self.assertRegex(failures(raw)['beepedia/server'], 'NBT long')

    def test_save_bytes_must_have_the_owner_uuid(self):
        raw = beepedia_trace()
        raw['server']['lanes']['beepedia']['evidence']['player_nbt_gzip_base64'] = player_save(
            'abcdefab-abcd-abcd-abcd-abcdefabcdef')
        self.assertRegex(failures(raw)['beepedia/server'], 'saved player UUID')

    def test_modified_saved_value_and_corrupt_compression_fail(self):
        for bad in ('Zm9v', player_save(beepedia_trace()['server']['player'], seen=SEEN + 1)):
            with self.subTest(bad=bad):
                raw = beepedia_trace()
                raw['server']['lanes']['beepedia']['evidence']['player_nbt_gzip_base64'] = bad
                self.assertIn('beepedia/server', failures(raw))

    def test_client_owner_and_timestamp_must_match_native_save(self):
        for key, bad in (('player_uuid', 'abcdefab-abcd-abcd-abcd-abcdefabcdef'), ('first_seen_client', SEEN + 1)):
            with self.subTest(key=key):
                raw = beepedia_trace()
                raw['client']['beepedia']['evidence'][key] = bad
                self.assertEqual(set(failures(raw)), {'beepedia/client'})

    def test_missing_locked_rows_and_honey_navigation_controls_cannot_pass(self):
        for change in ('locked_search', 'locked_input', 'honey_results', 'restored_results', 'tooltip'):
            with self.subTest(change=change):
                raw = beepedia_trace()
                row = raw['client']['beepedia']['evidence']
                if change == 'locked_search':
                    del row['locked']['results']
                elif change == 'locked_input':
                    row['locked']['after_click'].pop('page')
                elif change == 'honey_results':
                    row['honey_results'] = [BEE]
                elif change == 'restored_results':
                    row['restored_results'] = []
                else:
                    row['tooltip']['stack'] = 'minecraft:stone'
                self.assertEqual(set(failures(raw)), {'beepedia/client'})


if __name__ == '__main__':
    unittest.main()
