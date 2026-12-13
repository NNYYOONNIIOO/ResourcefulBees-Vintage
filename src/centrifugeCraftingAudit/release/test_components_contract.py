"""Pure R76 release contract tests. Synthetic rows here are only contract fixtures, not game evidence."""
import argparse
from decimal import Decimal
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch

import components_contract as C

NONCE = 'b96f76262e9c4ac09a3ff8f0ff7b37d0'
PORT, PROBE = 'a' * 64, 'b' * 64
RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))


def sample():
    rows = [(C.SCHEMA, NONCE), ('runtime', 'srg', 'integrated-local', 'survival', 'server_right_click'),
            ('reload', '65', '1', '1', C.RECIPE, '0', '1'),
            ('machine', '-2', '4', '11', 'resourcefulbees:centrifuge', 'resourcefulbees:centrifuge_crank', '1', '0')]
    for i in range(1, 9):
        rows.append(('step', str(i), str(65 + i), 'PASS', str(1 + i % 8), '0' if i == 8 else '1', '6' if i == 8 else '0'))
    rows += [*C.STACKS, ('width_types', *C.WIDTHS), *(('predicate', *case) for case in C.PREDICATES), ('close', '1', '1', '1')]
    return '\n'.join('\t'.join(row) for row in rows).encode('ascii') + b'\n'


def mutate(line, field, value):
    rows = sample().decode('ascii').split('\n')
    cells = rows[line].split('\t')
    cells[field] = value
    rows[line] = '\t'.join(cells)
    return '\n'.join(rows).encode('ascii')


class ComponentsContract(unittest.TestCase):
    def test_wrapped_fixture_preserves_the_exact_component_payload(self):
        plain = C.fixture_bytes()
        wrapped = C.fixture_bytes(True)
        self.assertNotEqual(sha256(plain).digest(), sha256(wrapped).digest())
        self.assertEqual({'neoforge:conditions': [{'type': 'neoforge:always'}],
                          'neoforge:value': json.loads(plain, parse_float=Decimal)},
                         json.loads(wrapped, parse_float=Decimal))
        self.assertIn(plain, wrapped)

    def test_fixture_uses_three_deterministic_supported_templates(self):
        recipe = json.loads(C.FIXTURE_SOURCE.read_bytes(), parse_float=Decimal)
        self.assertEqual({k: v for k, v in recipe.items() if k != 'itemOutputs'},
                         {'type': 'resourcefulbees:centrifuge', 'ingredient': 'minecraft:stick', 'rotations': 1})
        outputs = recipe['itemOutputs']
        self.assertEqual(outputs, [
            {'pool': [{'item': {'id': item, 'count': 2, 'components': {
                **({'minecraft:custom_name': {'text': C.NAME}} if i < 2 else {}), 'minecraft:repair_cost': cost}}}]}
            for i, (item, cost) in enumerate((('minecraft:charcoal', 4294967301), ('minecraft:charcoal', Decimal('2.75')), ('minecraft:iron_ingot', 0)))
        ])

    def test_positive_report(self):
        parsed = C.parse_trace(sample(), NONCE)
        self.assertEqual((parsed['reload_tick'], parsed['output_tick']), (65, 73))
        self.assertEqual([stack['repair_cost'] for stack in parsed['products']], [5, 2, 0])
        self.assertEqual([stack['repair_tag_id'] for stack in parsed['products']], [3, 3, 0])
        self.assertEqual(list(parsed['matches'].values()), [True, False, True, True, False, False])

    def test_requires_native_runtime_reload_and_distinct_ticks_before_output(self):
        for altered in (mutate(1, 4, 'direct_finish'), mutate(2, 3, '0'), mutate(2, 4, 'rb_r76:centrifuge/wrong'),
                        mutate(6, 2, '67'), mutate(6, 6, '2'), mutate(9, 3, 'SUCCESS'), mutate(11, 4, '8'), mutate(11, 5, '1')):
            with self.subTest(altered=altered), self.assertRaisesRegex(ValueError, 'runtime|reload|crank'):
                C.parse_trace(altered, NONCE)

    def test_rejects_unstyled_equivalence_without_actual_name_or_exact_repair_nbt(self):
        for altered in (mutate(12, 3, '0'), mutate(12, 5, '{"text":"R76 Tempered Charcoal"}'), mutate(12, 6, '0'),
                        mutate(12, 8, '1'), mutate(13, 7, '5'), mutate(14, 8, '3'), mutate(14, 9, '1')):
            with self.subTest(altered=altered), self.assertRaisesRegex(ValueError, 'NBT tag type'):
                C.parse_trace(altered, NONCE)

    def test_widths_and_type_sensitive_negatives_cannot_all_be_positive(self):
        for altered in (mutate(15, 3, '6'), mutate(17, 2, '1'), mutate(18, 2, '0'), mutate(20, 2, '1'), mutate(21, 2, '1')):
            with self.subTest(altered=altered), self.assertRaisesRegex(ValueError, 'widths|predicate'):
                C.parse_trace(altered, NONCE)

    def test_nonce_close_and_lane_namespace(self):
        for altered in (sample()[:-1], mutate(22, 1, '0'), mutate(22, 3, '0')):
            with self.assertRaises(ValueError):
                C.parse_trace(altered, NONCE)
        with self.assertRaisesRegex(ValueError, 'nonce'):
            C.parse_trace(sample(), 'f' * 32)
        accept = RUNNER['receipt_name']
        self.assertEqual(accept('centrifuge-components-r76-01.json', 'r76'), 'centrifuge-components-r76-01.json')
        for bad in ('../centrifuge-components-r76-01.json', 'centrifuge-crafting-r58.json'):
            with self.assertRaises(argparse.ArgumentTypeError):
                accept(bad, 'r76')

    def test_cold_replay_rejects_unpinned_or_altered_witness(self):
        raw = sample()
        path = Path('centrifuge-components-r76-01.json')
        trace_name = path.stem + '-actions.tsv'
        report = dict(schema=C.SCHEMA, release='r76', minecraft='1.12.2', forge='1.12.2-14.23.5.2859', ffd='1.7.1:9983436',
                      sha256=dict(installer=C.OFFICIAL_FORGE, ffd_jar=C.OFFICIAL_FFD, port_jar=PORT, probe_jar=PROBE),
                      error=None, passed=True, launch_attempted=True, child_exit_confirmed=True, exit_code=0, world_saved=True,
                      verdict='COMPLETE\t' + NONCE, run_id=NONCE, save_sha256={'level.dat': PORT, 'region/r.0.-1.mca': PROBE},
                      trace=dict(path=trace_name, sha256=sha256(raw).hexdigest()), witness=C.parse_trace(raw, NONCE))
        real_open = Path.open

        def test_open(path, *args, **kw):
            if path.name.endswith('-actions.tsv'):
                return BytesIO(raw)
            return real_open(path, *args, **kw)

        with patch.object(Path, 'open', test_open), \
             patch.object(Path, 'read_bytes', side_effect=lambda: json.dumps(report).encode()):
            C.verify_receipt(path, PORT, PROBE)
            with self.assertRaisesRegex(ValueError, 'fixture'):
                C.verify_receipt(path, PORT, PROBE, True)
            report['recipe_fixture_sha256'] = sha256(C.fixture_bytes(True)).hexdigest()
            C.verify_receipt(path, PORT, PROBE, True)
            with self.assertRaisesRegex(ValueError, 'fixture'):
                C.verify_receipt(path, PORT, PROBE)
            del report['recipe_fixture_sha256']
            with self.assertRaisesRegex(ValueError, 'pins'):
                C.verify_receipt(path, 'c' * 64, PROBE)
            report['witness']['matches']['product_cost_json_same_value'] = True
            with self.assertRaisesRegex(ValueError, 'does not match'):
                C.verify_receipt(path, PORT, PROBE)
            report['trace']['sha256'] = PORT
            with self.assertRaisesRegex(ValueError, 'hash'):
                C.verify_receipt(path, PORT, PROBE)


if __name__ == '__main__':
    unittest.main()
