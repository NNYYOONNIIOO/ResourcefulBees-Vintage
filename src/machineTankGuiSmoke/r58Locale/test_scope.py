"""Cold contract tests. All observations below are synthetic, not Forge evidence."""

import argparse
from copy import deepcopy
from pathlib import Path
import runpy
import unittest
from unittest.mock import MagicMock, Mock, patch

API = runpy.run_path(str(Path(__file__).with_name('scope.py')))


def fixture(locale):
    if locale == 'zh_cn':
        pot, gen, fluid, amount = '蜂蜜壶', '发电机', '流体：', '数量：'
        air, catnip, bucket = '空气', '猫薄荷蜂蜜', '0.5 桶'
        upgrades = ('储罐容量升级', '能量容量升级', '能量传输升级', '能量生成升级')
    else:
        pot, gen, fluid, amount = 'Honey Pot', 'Honey Generator', 'Fluid:', 'Amount: '
        air, catnip, bucket = 'Air', 'Catnip Honey', '0.5 Buckets'
        upgrades = ('Tank Capacity Upgrade', 'Energy Capacity Upgrade', 'Energy Transfer Upgrade', 'Energy Generation Upgrade')

    def panel(case, mb, title, x, y, window, png):
        draws = [{'text': label, 'x': left, 'y': top, 'font_width': len(label) * 5}
                 for label, left, top in ((title, 8, 6), (fluid, x, y), (f'{amount}{mb} mB', x, 39))]
        return dict(case=case, screenshot=png, window_id=1 + window, painted_mb=mb, draws=draws)

    def hover(lane, mb, shift, text, png):
        return dict(case=f'pot-hover-{lane}', screenshot=f'honey-pot-{png}.png', window_id=1,
                    painted_mb=mb, server_mb=mb, shift=shift, tooltip=text)

    generator_images = ('empty-upgrade-hover', 'empty-upgrade-hover-1', 'empty-upgrade-hover-2', 'empty-upgrade-hover-3')
    common = ('empty', 'empty-hover', 'outside-hover', 'half-fluid', 'filled-hover', 'filled-shift')
    shots = [f'honey-pot-{name}.png' for name in (*common, '499-hover', '500-hover', '500-shift', '500-panel')]
    shots += [f'honey-generator-{name}.png' for name in (*common, 'half-rf-hover', 'half-rf', *generator_images)]
    rows = [panel('pot-panel-empty', 0, pot, 36, 17, 0, 'honey-pot-empty.png'),
            hover('empty', 0, False, [air, '0 mB'], 'empty-hover'),
            hover('499', 499, False, [catnip, '499 mB'], '499-hover'),
            hover('500', 500, False, [catnip, bucket], '500-hover'),
            hover('500-shift', 500, True, [catnip, '500 mB'], '500-shift'),
            panel('pot-panel-500', 500, pot, 36, 17, 0, 'honey-pot-500-panel.png'),
            panel('generator-panel-empty', 0, gen, 45, 18, 1, 'honey-generator-empty.png')]
    rows += [dict(case=f'generator-slot-{i}', screenshot=f'honey-generator-{generator_images[i]}.png', window_id=2,
                  slot=i, empty=True, tooltip=[label]) for i, label in enumerate(upgrades)]
    return dict(schema='rb-machine-tank-r58-locale/v1', status='PASS', requested_locale=locale, active_locale=locale,
                options_locale=locale, screenshots=shots, rows=rows)


class LocaleContract(unittest.TestCase):
    def setUp(self):
        self.report = fixture('zh_cn')

    def reject(self, pattern):
        with self.assertRaisesRegex(ValueError, pattern):
            API['validate_result'](self.report, 'zh_cn')

    def test_both_cold_locales(self):
        API['validate_result'](self.report, 'zh_cn')
        API['validate_result'](fixture('en_us'), 'en_us')

    def test_no_locale_fallback(self):
        for field in ('requested_locale', 'active_locale', 'options_locale'):
            with self.subTest(field=field):
                self.report = fixture('zh_cn')
                self.report[field] = 'en_us'
                self.reject('cold locale')

    def test_reject_failed_probe(self):
        self.report.update(status='FAIL', error='frame timeout')
        self.reject('frame timeout')

    def test_empty_hover_is_vanilla_air_not_panel_empty(self):
        self.report['rows'][1]['tooltip'][0] = '空'
        self.reject('pot-hover-empty: invalid tooltip')

    def test_499_uses_mb(self):
        self.report['rows'][2]['tooltip'][1] = '0.499 桶'
        self.reject('pot-hover-499: invalid tooltip')

    def test_500_without_shift_uses_localized_buckets(self):
        for value in ('500 mB', '0.5 Buckets', 'gui.resourcefulbees.beecon.tank.buckets'):
            with self.subTest(value=value):
                self.report['rows'][3]['tooltip'][1] = value
                self.reject('pot-hover-500: invalid tooltip')

    def test_500_shift_proves_both_modifier_and_mb(self):
        self.report['rows'][4]['shift'] = False
        self.reject('pot-hover-500-shift: invalid shift')
        self.report['rows'][4]['shift'] = True
        self.report['rows'][4]['tooltip'][1] = '0.5 桶'
        self.reject('pot-hover-500-shift: invalid tooltip')

    def test_server_client_disagree(self):
        self.report['rows'][2]['server_mb'] = 500
        self.reject('pot-hover-499: invalid server_mb')

    def test_four_distinct_empty_slots_in_actual_order(self):
        for key, value in (('slot', 1), ('empty', False), ('tooltip', ['Energy Transfer Upgrade'])):
            with self.subTest(key=key):
                self.report = fixture('zh_cn')
                self.report['rows'][9][key] = value
                self.reject(f'generator-slot-2: invalid {key}')

    def test_wrong_amount_panel_text_or_font_bounds(self):
        for key, value, error in (('text', 'Amount: 500 mB', 'invalid text'), ('x', 35, 'invalid x'),
                                  ('font_width', 94, 'line does not fit'), ('font_width', 0, 'line does not fit')):
            with self.subTest(key=key, value=value):
                self.report = fixture('zh_cn')
                self.report['rows'][5]['draws'][2][key] = value
                self.reject(f'pot-panel-500: {error}')

    def test_missing_lane_or_mixed_windows(self):
        self.report['rows'].pop()
        self.reject('11 ordered')
        self.report = fixture('zh_cn')
        self.report['rows'][3]['window_id'] = 2
        self.reject('continuous pot menu')

    def test_screenshot_manifest_does_not_allow_duplicate(self):
        self.report['screenshots'][0] = self.report['screenshots'][1]
        self.reject('screenshot manifest')

    def test_check_only_does_not_reserve_or_launch(self):
        checked, launch, pinned, slot = Mock(), Mock(), Mock(return_value=([None, 'cache'], {})), Mock()
        scratch = MagicMock()
        scratch.resolve.return_value = scratch
        scratch.name, scratch.parent.name, scratch.parents = 'run', 'forge-validation', ()
        (scratch / '.git').exists.return_value = False
        args = argparse.Namespace(locale='zh_cn', long_name=False, scale=2, check_only=True, receipt_name=None, scratch=scratch)
        with patch.dict(API['run'].__globals__, check_stock_language=checked, SLOT={'reserve_runtime': slot}), patch('builtins.print'):
            self.assertEqual(0, API['run'](args, {}, pinned, launch))
        pinned.assert_called_once_with(args)
        checked.assert_called_once_with('cache', {}, 'zh_cn')
        slot.assert_not_called()
        launch.assert_not_called()

    def test_replay_rejects_mixed_pins(self):
        left = dict(port_sha256='a' * 64, probe_sha256='b' * 64, input_sha256={'port': 'a' * 64})
        for key in left:
            with self.subTest(key=key):
                right = deepcopy(left)
                right[key] = None
                with patch.dict(API['verify_pair'].__globals__, verify_receipt=Mock(side_effect=[left, right])):
                    with self.assertRaisesRegex(ValueError, f'different {key}'):
                        API['verify_pair']('zh', 'en')


if __name__ == '__main__':
    unittest.main()
