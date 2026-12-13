"""Offline red/green contract controls; the temporary synthetic witnesses are not game evidence."""
import copy
import json
from pathlib import Path
import runpy
import tempfile
import unittest

R = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
validate = R['validate_observations']
PROBE_SHA = 'a' * 64
DESKTOP = 'Input desktop: Default; private child desktop: WinSta0\\RBJeiSmoke-' + '7' * 32 + '\nPrivate child PID: 42\nPrivate child exit: 0\n'


def sample():
    def slot(rect, ingredients):
        return {'index': 0, 'input': True, 'rect': list(rect), 'ingredients': list(ingredients)}

    layout = [440, 240]
    pages = [{'focus': bee, 'focus_mode': 'INPUT', 'category': R['CATEGORY'], 'title': R['TITLE'], 'origin': layout[:],
              'bee_slot': slot(R['BEE_RECT'], [bee]), 'flower_slot': slot(R['FLOWER_RECT'], ingredients)}
             for bee, (ingredients, _) in R['PAGES'].items()]
    hovers = [{'focus': bee, 'displayed': item, 'hit': item, 'tooltip_stack': item, 'hover': [489, 303],
               'post_text_events': 1, 'tooltip_rect': [503, 294, 104, 20], 'lines': ['§f' + R['NAMES'][item], '§9Vanilla/FFD annotation']}
              for bee, item in R['HOVERS']]
    return {'protocol': R['PROTOCOL'], 'locale': 'zh_cn', 'client_snapshot': True, 'display': list(R['DISPLAY']),
            'gui_scale': 1, 'pages': pages, 'hovers': hovers}


class Observations(unittest.TestCase):
    def test_four_pages_thirteen_members_five_hovers(self):
        result = validate(sample())
        self.assertEqual((result['pages'], result['slot_associations']), (4, 13))
        self.assertEqual([r['first_line'] for r in result['hovers']], ['菌丝', '灰化土', '绯红菌岩', '诡异菌岩', '石英块'])

    def test_incomplete_layout_or_hover_rejected(self):
        for group in ('pages', 'hovers'):
            with self.subTest(group=group):
                obs = sample()
                obs[group].pop()
                with self.assertRaisesRegex(ValueError, 'ordered'):
                    validate(obs)
        obs = sample()
        obs['hovers'][2] = copy.deepcopy(obs['hovers'][3])
        with self.assertRaisesRegex(ValueError, 'hover order'):
            validate(obs)

    def test_locale_snapshot_title_and_category_rejected(self):
        for key, bad in (('locale', 'en_us'), ('client_snapshot', False)):
            obs = sample()
            obs[key] = bad
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'locale, snapshot'):
                validate(obs)
        for key, bad, reason in (('title', 'gui.resourcefulbees.jei.category.bee_pollination_flowers', 'title'),
                                 ('category', 'resourcefulbees:breeding', 'category'), ('focus_mode', 'OUTPUT', 'focus')):
            obs = sample()
            obs['pages'][1][key] = bad
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, reason):
                validate(obs)

    def test_upper_entity_is_not_the_lower_item_slot(self):
        obs = sample()
        obs['pages'][1]['bee_slot']['ingredients'] = ['resourcefulbees:warped_fungus_bee']
        with self.assertRaisesRegex(ValueError, 'bee_slot ID/meta'):
            validate(obs)
        obs = sample()
        obs['pages'][0]['flower_slot']['rect'] = list(R['BEE_RECT'])
        with self.assertRaisesRegex(ValueError, 'flower_slot index, direction, or bounds'):
            validate(obs)
        obs = sample()
        obs['hovers'][0]['hover'] = [489, 258]
        with self.assertRaisesRegex(ValueError, 'hover geometry'):
            validate(obs)

    def test_exact_meta_and_namespaces_no_extras_or_duplicates(self):
        for page, index, wrong in ((0, 2, 'minecraft:dirt@0'), (1, 0, 'minecraft:crimson_nylium@0'),
                                   (2, 1, 'farmers_future_delight:warped_nylium@1'), (3, 0, 'minecraft:quartz_block@1'),
                                   (3, 0, 'minecraft:quartz_ore@0')):
            obs = sample()
            obs['pages'][page]['flower_slot']['ingredients'][index] = wrong
            with self.subTest(wrong=wrong), self.assertRaisesRegex(ValueError, 'flower_slot ID/meta'):
                validate(obs)
        obs = sample()
        obs['pages'][2]['flower_slot']['ingredients'].append(R['CRIMSON'])
        with self.assertRaisesRegex(ValueError, 'flower_slot ID/meta'):
            validate(obs)

    def test_three_independent_same_frame_stack_observations(self):
        for part in ('displayed', 'hit', 'tooltip_stack'):
            obs = sample()
            obs['hovers'][1][part] = 'minecraft:dirt@1'
            with self.subTest(part=part), self.assertRaisesRegex(ValueError, 'same-frame'):
                validate(obs)
        obs = sample()
        obs['hovers'][3]['post_text_events'] = 0
        with self.assertRaisesRegex(ValueError, 'geometry/event'):
            validate(obs)

    def test_reject_english_bare_key_swap_and_normal_quartz_description(self):
        for i, wrong in ((0, 'Mycelium'), (1, 'tile.dirt.podzol.name'), (2, '诡异菌岩'), (4, '普通石英块')):
            obs = sample()
            obs['hovers'][i]['lines'] = [wrong, R['NAMES'][R['HOVERS'][i][1]]]
            with self.subTest(wrong=wrong), self.assertRaisesRegex(ValueError, 'Wrong zh_cn first line'):
                validate(obs)


class ColdReplay(unittest.TestCase):
    def setUp(self):
        parent = R['VALIDATION'].resolve(strict=True)
        tmp = (parent / 'tmp').resolve(strict=True)
        self.assertEqual(tmp.parent, parent)
        self.folder = Path(tempfile.mkdtemp(prefix='jei-flower-replay-controls-', dir=tmp))
        self.receipt = self.folder / 'control.json'
        self.evidence = self.folder / 'control-evidence'
        self.addCleanup(self.clear)
        self.evidence.mkdir()
        self.write('observations.json', json.dumps(sample(), ensure_ascii=False))
        self.write(R['VERDICT'], 'CAPTURED\n')
        self.write('desktop.txt', DESKTOP)
        self.write('client.log', 'Synthetic control, not a game run.\n')
        self.proof = {'status': 'PASS', 'protocol': R['PROTOCOL'], 'launch_attempted': True, 'child_exit_confirmed': True,
                      'verdict': 'CAPTURED', 'runtime_cleanup': 'discard_after_publication', 'jvm_exit': 0,
                      'stock_zh_asset_sha1': R['STOCK_ZH_SHA1'], 'java_version': 'java version "1.8.0_202"',
                      'input_sha256': R['pins'](PROBE_SHA), 'summary': validate(sample())}
        self.publish_control()

    def clear(self):
        if self.evidence.is_dir():
            for file in self.evidence.iterdir():
                file.unlink()
            self.evidence.rmdir()
        self.receipt.unlink(missing_ok=True)
        self.folder.rmdir()

    def write(self, name, text):
        (self.evidence / name).write_text(text, encoding='utf-8', newline='\n')

    def publish_control(self):
        self.proof['evidence_sha256'] = {p.name: R['sha'](p, 'sha256') for p in self.evidence.iterdir()}
        self.receipt.write_text(json.dumps(self.proof), encoding='utf-8')

    def test_cold_replay_recomputes_from_originals(self):
        self.assertEqual(R['replay'](self.receipt, PROBE_SHA)['slot_associations'], 13)
        self.write('client.log', 'Modified witness.\n')
        with self.assertRaisesRegex(ValueError, 'Evidence SHA-256 mismatch'):
            R['replay'](self.receipt, PROBE_SHA)

    def test_rehashed_incomplete_or_shifted_report_rejected(self):
        obs = sample()
        obs['hovers'][0]['tooltip_stack'] = 'minecraft:air@0'
        self.write('observations.json', json.dumps(obs))
        self.publish_control()
        with self.assertRaisesRegex(ValueError, 'same-frame'):
            R['replay'](self.receipt, PROBE_SHA)
        (self.evidence / R['VERDICT']).unlink()
        self.publish_control()
        with self.assertRaisesRegex(ValueError, 'Incomplete or extra'):
            R['replay'](self.receipt, PROBE_SHA)

    def test_receipt_zero_not_sufficient_without_confirmed_child(self):
        for text in (DESKTOP.replace('exit: 0', 'exit: 259'), DESKTOP.rsplit('Private child exit:', 1)[0],
                     DESKTOP.replace('Input desktop: Default', 'Input desktop: RBJeiSmoke-' + '7' * 32)):
            self.write('desktop.txt', text)
            self.publish_control()
            with self.assertRaisesRegex(ValueError, 'No confirmed successful private client'):
                R['replay'](self.receipt, PROBE_SHA)

    def test_wrong_pack_probe_or_copied_summary_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Wrong pinned inputs'):
            R['replay'](self.receipt, 'b' * 64)
        self.proof['summary']['pages'] = 1
        self.publish_control()
        with self.assertRaisesRegex(ValueError, 'summary disagrees'):
            R['replay'](self.receipt, PROBE_SHA)


if __name__ == '__main__':
    unittest.main()
