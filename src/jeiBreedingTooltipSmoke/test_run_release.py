"""Offline contract controls. Synthetic rows are never written as game evidence."""
import copy
from pathlib import Path
import runpy
import unittest

RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
validate = RUNNER['validate_observations']


def sample():
    rows = []
    for locale, case in RUNNER['ROWS']:
        group, slot, is_input, item, count, species, (dx, dy, side) = RUNNER['CASES'][case]
        x, y = (440 + dx, 240 + dy)
        hints = RUNNER['HINTS'][locale][min(tuple(RUNNER['CASES']).index(case), 3)]
        rows.append({'locale': locale, 'case': case, 'category': RUNNER['CATEGORY'], 'focus': RUNNER['FOCUS'],
                     'group': group, 'slot': slot, 'input': is_input, 'ingredient': item, 'count': count,
                     'captured_species': species, 'tooltip_stack': item if group == 'item' else '',
                     'layout_origin': [440, 240], 'slot_rect': [x, y, side, side],
                     'hover': [x + side // 2, y + side // 2], 'tooltip_rect': [x + 30, y, 200, 50],
                     'lines': ['§fbase', '§9§oin-game mod name', *('§7' + h for h in hints)],
                     'screenshot': f'{locale}-{case}.png'})
    return {'protocol': RUNNER['PROTOCOL'], 'display': list(RUNNER['DISPLAY']), 'gui_scale': 1, 'samples': rows}


class ContractChecks(unittest.TestCase):
    def reject(self, index, key, value, message):
        obs = sample()
        obs['samples'][index][key] = value
        with self.assertRaisesRegex(ValueError, message):
            validate(obs)

    def test_all_ten_with_vanilla_lines(self):
        obs = sample()
        obs['samples'][0]['lines'].append('§7JEI ore dictionary annotation')
        self.assertEqual(validate(obs), [r['screenshot'] for r in obs['samples']])

    def test_wrong_locale_or_category_rejected(self):
        self.reject(0, 'locale', 'en_us', 'locale')
        self.reject(0, 'category', 'resourcefulbees:centrifuge', 'category')

    def test_missing_duplicate_or_out_of_order_rejected(self):
        obs = sample()
        obs['samples'].pop()
        with self.assertRaisesRegex(ValueError, 'ten'):
            validate(obs)
        obs = sample()
        obs['samples'][6] = copy.deepcopy(obs['samples'][5])
        with self.assertRaisesRegex(ValueError, 'order'):
            validate(obs)

    def test_cross_slot_or_wrong_native_event_rejected(self):
        self.reject(3, 'slot', 2, 'slot')
        self.reject(4, 'tooltip_stack', RUNNER['FOCUS'], 'hit')
        self.reject(1, 'captured_species', '', 'hit')
        self.reject(1, 'count', 12, 'hit')

    def test_noncentral_hover_and_clipping_rejected(self):
        self.reject(0, 'hover', [440, 268], 'center')
        self.reject(4, 'tooltip_rect', [1010, 750, 100, 20], 'clipped')

    def test_fallback_keys_cross_locale_and_reversed_callbacks_rejected(self):
        lines = sample()['samples'][0]['lines']
        self.reject(0, 'lines', [*lines[:2], 'gui.resourcefulbees.jei.breeding.tooltip.not_consumed'], 'hints')
        self.reject(5, 'lines', lines, 'hints')
        self.reject(0, 'lines', [*lines[:2], *reversed(lines[2:])], 'hints')

    def test_chance_not_conflated_and_literal_percent_rejected(self):
        lines = sample()['samples'][9]['lines']
        self.reject(9, 'lines', [*lines[:3], lines[-1].replace('12.5%', '62.5%')], 'hints')
        self.reject(9, 'lines', [*lines[:3], lines[-1] + '%'], 'hints')

    def test_return_uses_feed_amount_and_localized_item(self):
        lines = sample()['samples'][1]['lines']
        self.reject(1, 'lines', [*lines[:-1], lines[-1].replace('3 × 玻璃瓶', '12 × Glass Bottle')], 'hints')

    def test_wrong_framebuffer_filename_rejected(self):
        self.reject(1, 'screenshot', 'en_us-captured-feed.png', 'another hover')


def fluid_samples():
    rows = []
    for locale, hints in RUNNER['FLUID_HINTS'].items():
        for (name, (group, slot, input_slot, fluid, count, species, (dx, dy, side))), lines in zip(RUNNER['FLUID_CASES'].items(), hints):
            x, y = 440 + dx, 240 + dy
            rows.append({'locale': locale, 'case': name, 'category': RUNNER['FLUID_CATEGORY'], 'focus': fluid,
                         'group': group, 'slot': slot, 'input': input_slot, 'ingredient': fluid, 'count': count,
                         'captured_species': species, 'tooltip_stack': '', 'layout_origin': [440, 240],
                         'slot_rect': [x, y, side, side], 'hover': [x + side // 2, y + side // 2],
                         'tooltip_rect': [x + 30, y, 200, 50],
                         'lines': ['§fbase', *('§7' + line for line in lines)], 'screenshot': f'{locale}-{name}.png'})
    return {'protocol': RUNNER['FLUID_PROTOCOL'], 'display': list(RUNNER['DISPLAY']), 'gui_scale': 1, 'samples': rows}


class FluidContractChecks(unittest.TestCase):
    def test_eight_native_hover_frames_are_a_separate_protocol(self):
        evidence = fluid_samples()
        self.assertEqual(validate(evidence, fluid=True), [row['screenshot'] for row in evidence['samples']])
        with self.assertRaisesRegex(ValueError, 'protocol'):
            validate(evidence)

    def test_each_input_and_output_state_and_language_is_distinct(self):
        def replace_hint(replacement):
            evidence = fluid_samples()
            evidence['samples'][1]['lines'][-1] = replacement
            with self.assertRaisesRegex(ValueError, 'painted hints'):
                validate(evidence, fluid=True)
        for replacement in ('放置一个流体源方块。', 'Places a flowing fluid block.',
                            'gui.resourcefulbees.jei.mutation.places_flowing_fluid'):
            with self.subTest(replacement=replacement):
                replace_hint(replacement)

    def test_shared_texture_cannot_substitute_another_forge_fluid_or_item_slot(self):
        for key, replacement in (('ingredient', RUNNER['HONEY']), ('count', 250), ('input', True),
                                 ('group', 'item'), ('tooltip_stack', 'minecraft:bucket')):
            with self.subTest(key=key):
                evidence = fluid_samples()
                evidence['samples'][1][key] = replacement
                with self.assertRaisesRegex(ValueError, 'slot or tooltip hit'):
                    validate(evidence, fluid=True)


if __name__ == '__main__':
    unittest.main()
