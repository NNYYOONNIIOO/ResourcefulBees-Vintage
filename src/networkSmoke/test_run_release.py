"""Pure receipt checks. No game JVM, Gradle, cache staging or temp files."""

import argparse
from io import BytesIO
from pathlib import Path
import runpy
import unittest
from zipfile import ZipFile

RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
CHECK = RUNNER['verify_dipper_evidence']
CLA = 'com/teamresourceful/resourcefulbees/client/GuiBeepedia.class'
P = 'items.resourcefulbees.honey_dipper.'
U = '00000000-0000-d1c2-0000-00000000000'
HOST = '\n'.join((
    'case\tlocale\tspecies\tname_kind\tname\tuuid\tassignment\tposition',
    f'coal_default\ten_us\tresourcefulbees:coal_bee\tdefault\tCoal Bee\t{U}1\thive_set\t8, 64, 10',
    f'ffd_default\ten_us\tfarmers_future_delight:bee\tdefault\tBee\t{U}2\tflower_set\t7, 64, 9',
    f'coal_custom\ten_us\tresourcefulbees:coal_bee\tcustom\tCoal Bee\t{U}3\tflower_set\t9, 64, 9',
)) + '\n'
TEXT = (
    '已选中[煤炭蜜蜂]！', '已将[煤炭蜜蜂]的蜂巢位置设为 8, 64, 10。',
    '已选中[蜜蜂]！', '已将[蜜蜂]的授粉位置设为 7, 64, 9。',
    '已选中[Coal Bee]！', '已将[Coal Bee]的授粉位置设为 9, 64, 9。',
)
GUEST = '\n'.join((
    'case\taction\ttype\tkey\tname_kind\tname_arg\tuuid\ttext',
    f'coal_default\tbee_set\tSYSTEM\t{P}bee_set\ttranslation\tentity.resourcefulbees.coal_bee.name\t{U}1\t{TEXT[0]}',
    f'coal_default\thive_set\tSYSTEM\t{P}hive_set\ttranslation\tentity.resourcefulbees.coal_bee.name\t{U}1\t{TEXT[1]}',
    f'ffd_default\tbee_set\tSYSTEM\t{P}bee_set\ttranslation\tentity.farmers_future_delight.bee.name\t{U}2\t{TEXT[2]}',
    f'ffd_default\tflower_set\tSYSTEM\t{P}flower_set\ttranslation\tentity.farmers_future_delight.bee.name\t{U}2\t{TEXT[3]}',
    f'coal_custom\tbee_set\tSYSTEM\t{P}bee_set\tliteral\tCoal Bee\t{U}3\t{TEXT[4]}',
    f'coal_custom\tflower_set\tSYSTEM\t{P}flower_set\tliteral\tCoal Bee\t{U}3\t{TEXT[5]}',
)) + '\n'
HUD = lambda text: f'[23:42:00] [Client thread/INFO]: [CHAT] {text}\n'
LOG = HUD('RBNetGuest 加入了游戏') + ''.join(HUD(text) for text in TEXT)


def memory_zip(entries):
    stream = BytesIO()
    with ZipFile(stream, 'w') as archive:
        for name, content in entries.items():
            archive.writestr(name, content)
    stream.seek(0)
    return stream


class DipperChatReceiptTests(unittest.TestCase):
    def test_two_roles_and_actual_gui_chat(self):
        CHECK(HOST, GUEST, LOG)

    def test_legacy_locale_is_unchanged(self):
        self.assertEqual(RUNNER['locales']('traits'), dict(host='en_us', guest='en_us'))
        self.assertEqual(RUNNER['locales']('dipper-chat'), dict(host='en_us', guest='zh_cn'))

    def test_swapped_host_locale_or_assignment_does_not_count(self):
        for bad in (HOST.replace('en_us', 'zh_cn'), HOST.replace('8, 64, 10', '8, 64, 9'), HOST.replace('Coal Bee', '煤炭蜜蜂')):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'host witness'):
                CHECK(bad, GUEST, LOG)

    def test_decoded_default_name_must_not_be_literal_even_if_text_matches(self):
        for bad in (GUEST.replace('translation\tentity.resourcefulbees.coal_bee.name', 'literal\tCoal Bee'),
                    GUEST.replace('entity.farmers_future_delight.bee.name', 'entity.resourcefulbees.coal_bee.name')):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'guest witness'):
                CHECK(HOST, bad, LOG)

    def test_custom_name_must_remain_literal(self):
        bad = GUEST.replace('literal\tCoal Bee', 'translation\tentity.resourcefulbees.coal_bee.name')
        with self.assertRaisesRegex(ValueError, 'guest witness'):
            CHECK(HOST, bad, LOG)

    def test_wire_type_or_bee_uuid_cannot_be_mixed(self):
        for bad in (GUEST.replace('\tSYSTEM\t', '\tCHAT\t'), GUEST.replace(U + '3', U + '1')):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'guest witness'):
                CHECK(HOST, bad, LOG)

    def test_decoded_rows_without_ordinary_chat_do_not_pass(self):
        with self.assertRaisesRegex(ValueError, 'GuiNewChat'):
            CHECK(HOST, GUEST, LOG.replace('[CHAT]', '[fixture]'))

    def test_duplicate_out_of_order_and_english_fallback_do_not_pass(self):
        for bad in (LOG + HUD(TEXT[0]), ''.join(HUD(text) for text in reversed(TEXT)),
                    LOG.replace(TEXT[0], '[Coal Bee] has been selected!'),
                    LOG + HUD(P + 'bee_set')):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'GuiNewChat'):
                CHECK(HOST, GUEST, bad)

    def test_legacy_probe_cannot_pass_as_new_probe(self):
        port = memory_zip({CLA: b'func_73863_a'})
        probe = memory_zip({RUNNER['PROBE_CLASS']: b'func_71410_x'})
        RUNNER['check_srg'](port, probe, 'traits')
        with self.assertRaisesRegex(SystemExit, 'networkWorldSrgProbeJar'):
            RUNNER['check_srg'](port, probe, 'dipper-chat')

    def test_new_probe_requires_both_remapped_input_methods(self):
        port = memory_zip({CLA: b'func_73863_a'})
        code = {RUNNER['PROBE_CLASS']: b'func_71410_x', RUNNER['DIPPER_CLASS']: b'func_187097_a guest-dipper-chat.tsv'}
        with self.assertRaisesRegex(SystemExit, 'SRG entity-use and block-use'):
            RUNNER['check_srg'](port, memory_zip(code), 'dipper-chat')
        code[RUNNER['DIPPER_CLASS']] += b' func_187099_a'
        RUNNER['check_srg'](port, memory_zip(code), 'dipper-chat')

    def test_receipt_name_cannot_escape_or_overwrite_shared_files(self):
        self.assertEqual(RUNNER['receipt_name']('dipper-chat-ffd171-r1'), 'dipper-chat-ffd171-r1')
        for name in ('../r1', 'dipper-chat-../r1', 'dipper-chat-Foo\\bar', 'dipper-chat-a.json', 'con'):
            with self.subTest(name=name), self.assertRaises(argparse.ArgumentTypeError):
                RUNNER['receipt_name'](name)


if __name__ == '__main__':
    unittest.main()
