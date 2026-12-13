"""Contract regression only: synthetic bytes stay in memory; no runtime slot or game events."""
import json
from pathlib import Path
import unittest
from unittest.mock import patch

import run as runner
from route_contract import LEGACY, PANEL, ROUTE, ROWS, RUNTIME, SCHEMA, parse_trace, route_steps, row

NONCE = '0123456789abcdef0123456789abcdef'
PROBE_SHA = 'f' * 64  # contract-only fake pin; never used by the CLI


def trace_bytes():
    lines = [row(SCHEMA, NONCE), RUNTIME, row('open', 17, 427, 240, -1, 0, 0, 18),
             row('select', 15, 0, 0), row('select', 15, 1, 0), row('select', 28, 1, 1),
             row('routes', 1, 1, 1, ROUTE), row('panel', *PANEL), *(row('row', *shape) for shape in ROWS)]
    focus, offset = 1, 0
    for label, key, next_focus, next_offset, picker in route_steps():
        lines.append(row('key', label, key, focus, next_focus, offset, next_offset, picker))
        focus, offset = next_focus, next_offset
    lines.extend([row('stable', 1, 1, 1, ROUTE, 0), row('rebind', 208, 9, 9, 67, 67, 'true'),
                  row('closed', 1, 17, 'true', 'true', 18)])
    return ('\n'.join(lines) + '\n').encode('ascii')


class TestRouteTrace(unittest.TestCase):
    def test_short_route_evidence(self):
        witness = parse_trace(trace_bytes(), NONCE)
        detail = witness['details']
        self.assertEqual(witness['logical_size'], [427, 240])
        self.assertEqual(witness['window'], 17)
        self.assertEqual(witness['page'], 'routes')
        self.assertEqual(detail['key_calls'], 39)
        self.assertEqual(detail['top_up_retained'], [0, 1, 2, 3])
        self.assertEqual(detail['bottom_down_retained'], 9)
        self.assertEqual((detail['viewport_height'], detail['content_height'], detail['scroll_max']), (136, 203, 67))
        self.assertEqual([(a['focus'], a['from_scroll'], a['to_scroll'], a['resulting_row_bottom'])
                          for a in detail['scroll_advances']], [(6, 0, 2, 136), (7, 2, 23, 136),
                                                                (8, 23, 44, 136), (9, 44, 67, 136)])
        self.assertEqual((detail['tab_wrap'], detail['unfocused_arrows'], detail['tab_reacquired']), ([9, 0], [-1, -1], 0))
        self.assertEqual((witness['rebound_key'], witness['close_packets'], witness['restored_inventory']), ('DOWN', 1, 'E'))
        self.assertTrue(witness['closed_on_both_ends'])

    def reject_edits(self, edits):
        trace = trace_bytes()
        for old, new in edits:
            with self.subTest(old=old, new=new):
                self.assertEqual(trace.count(old), 1)
                with self.assertRaises(ValueError):
                    parse_trace(trace.replace(old, new), NONCE)

    def test_reject_top_or_bottom_wrap_and_scrolling_without_exposure(self):
        self.reject_edits([
            (b'top-up-0\t200\t0\t0\t0\t0', b'top-up-0\t200\t0\t9\t0\t67'),
            (b'bottom-down\t208\t9\t9\t67\t67', b'bottom-down\t208\t9\t0\t67\t67'),
            (b'detail-down-6\t208\t5\t6\t0\t2', b'detail-down-6\t208\t5\t6\t0\t0'),
            (b'panel\t136\t203\t0', b'panel\t203\t203\t0'),
            (b'row\t9\t183\t20', b'row\t9\t185\t20'),
        ])

    def test_reject_picker_or_unfocused_arrow_and_tab_regressions(self):
        self.reject_edits([
            (b'picker-escape\t1\t-1\t-1\t67\t67\t-', b'picker-escape\t1\t-1\t-1\t67\t67\tROUTE'),
            (b'unfocused-up\t200\t-1\t-1\t67\t67', b'unfocused-up\t200\t-1\t9\t67\t67'),
            (b'unfocused-down\t208\t-1\t-1\t67\t67', b'unfocused-down\t208\t-1\t-1\t67\t0'),
            (b'tab-reacquires\t15\t-1\t0\t67\t67', b'tab-reacquires\t15\t-1\t-1\t67\t67'),
            (b'wrap-tab\t15\t9\t0\t67\t67', b'wrap-tab\t15\t9\t9\t67\t67'),
        ])

    def test_reject_wrong_page_window_close_or_binding(self):
        self.reject_edits([
            (b'open\t17\t427\t240', b'open\t017\t427\t240'),
            (b'routes\t1\t1\t1', b'routes\t1\t0\t1'),
            (row('stable', 1, 1, 1, ROUTE, 0).encode(), row('stable', 1, 1, 1, ROUTE, 1).encode()),
            (b'rebind\t208\t9\t9\t67\t67\ttrue', b'rebind\t208\t9\t9\t67\t67\tfalse'),
            (b'closed\t1\t17\ttrue\ttrue\t18', b'closed\t1\t18\ttrue\ttrue\t18'),
            (b'closed\t1\t17\ttrue\ttrue\t18', b'closed\t1\t17\ttrue\tfalse\t18'),
            (b'closed\t1\t17\ttrue\ttrue\t18', b'closed\t2\t17\ttrue\ttrue\t208'),
        ])

    def test_reject_incomplete_schema_nonce_and_non_lf(self):
        trace = trace_bytes()
        for invalid in (trace[:-1], trace + b'\n', trace.replace(b'\n', b'\r\n'),
                        trace.replace(b'\npanel', b'\vpanel'), trace.replace(NONCE.encode(), b'0' * 32),
                        trace.replace(SCHEMA.encode(), LEGACY.encode())):
            with self.subTest(invalid=invalid[:64]), self.assertRaises(ValueError):
                parse_trace(invalid, NONCE)
        with self.assertRaises(ValueError):
            parse_trace(trace, NONCE, LEGACY)


class TestColdContract(unittest.TestCase):
    def setUp(self):
        # These are test doubles for the cold parser only. No files or success receipts are published.
        self.files = runner.evidence_paths(Path('synthetic-for-unittest.json'))
        profile = str(runner.SLOT_PATH / 'client')
        java = str(runner.OFFHAND['JAVA_HOME'] / 'bin/java.exe')
        self.spec = dict(executable=java, cwd=profile, args=[
            runner.KEY_PREFIX + 'enabled=true', runner.KEY_PREFIX + 'game=' + profile, runner.KEY_PREFIX + 'run=' + NONCE,
            'net.minecraft.launchwrapper.Launch', '--gameDir', profile, '--width', '854', '--height', '480',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker'], environment={})
        desktop = (r'Input desktop: Default; private child desktop: WinSta0\RBJeiSmoke-' + NONCE
                   + '\r\nPrivate child PID: 123\r\nPrivate child exit: 0\r\n')
        verdict = 'COMPLETE\t' + NONCE
        self.raw = {'client.log': b'unit test log only\r\n', 'desktop.txt': desktop.encode('utf-8'),
                    'spec.json': json.dumps(self.spec).encode('utf-8'), 'actions.tsv': trace_bytes(),
                    'result.txt': (verdict + '\n').encode('ascii')}
        self.proof = dict(schema=SCHEMA, minecraft=runner.STOCK['MINECRAFT'], forge=runner.STOCK['FORGE'],
                          ffd='1.7.1:9983436', input_mode=runner.INPUT_MODE, run_id=NONCE,
                          sha256=runner.PINS | dict(port_jar=runner.PORT_SHA, probe_jar=PROBE_SHA, java=runner.JAVA_SHA),
                          java_executable=java, passed=True, launch_attempted=True, child_exit_confirmed=True,
                          exit_code=0, error=None, verdict=verdict, desktop_witness=desktop,
                          trace=self.stamp('actions.tsv'), result=self.stamp('result.txt'),
                          witness=parse_trace(self.raw['actions.tsv'], NONCE),
                          host_files={name: self.stamp(name) for name in runner.HOST_FILES},
                          runtime=dict(path=str(runner.SLOT_PATH), policy='discard_after_receipt'))

    def stamp(self, name):
        return runner.stamp(self.files[name], self.raw[name])

    def replay(self):
        originals = {path: self.raw[name] for name, path in self.files.items() if name in self.raw}
        schema = runner.verify_receipt(self.proof, runner.PORT_SHA, PROBE_SHA)
        return runner.archived_trace(self.proof, schema, self.files, lambda path, limit: originals[path][:limit + 1])

    def test_raw_spec_exit_and_verdict_replay(self):
        self.assertEqual(self.replay(), self.files['actions.tsv'])

    def test_old_official_ffd_or_production_sha_rejected(self):
        self.proof['ffd'] = '1.7.0:9959153'
        with self.assertRaises(ValueError):
            self.replay()
        self.proof['ffd'] = '1.7.1:9983436'
        self.proof['sha256']['port_jar'] = PROBE_SHA
        with self.assertRaises(ValueError):
            runner.verify_receipt(self.proof, PROBE_SHA, PROBE_SHA)

    def test_changed_raw_host_bytes_rejected(self):
        self.raw['client.log'] += b'changed'
        with self.assertRaisesRegex(ValueError, 'Archived host bytes changed'):
            self.replay()

    def test_wrong_size_or_nonce_even_with_rehashed_spec_rejected(self):
        for old, new in (('854', '1024'), (runner.KEY_PREFIX + 'run=' + NONCE, runner.KEY_PREFIX + 'run=' + '0' * 32)):
            with self.subTest(new=new):
                self.raw['spec.json'] = json.dumps(self.spec | {'args': [new if x == old else x
                                                                      for x in self.spec['args']]}).encode()
                self.proof['host_files']['spec.json'] = self.stamp('spec.json')
                with self.assertRaisesRegex(ValueError, 'short, nonce-bound'):
                    self.replay()

    def test_nonprivate_desktop_rejected_after_rehash(self):
        self.raw['desktop.txt'] = self.raw['desktop.txt'].replace(b'Default', b'RBJeiSmoke-' + NONCE.encode())
        self.proof['desktop_witness'] = self.raw['desktop.txt'].decode()
        self.proof['host_files']['desktop.txt'] = self.stamp('desktop.txt')
        with self.assertRaisesRegex(ValueError, 'private desktop'):
            self.replay()

    def test_original_probe_verdict_required_after_rehash(self):
        self.raw['result.txt'] = self.raw['result.txt'].replace(b'COMPLETE', b'FAIL')
        self.proof['result'] = self.stamp('result.txt')
        with self.assertRaisesRegex(ValueError, 'original successful probe verdict'):
            self.replay()

    def test_short_launcher_adapter_changes_only_size(self):
        stock = dict(args=['a', '--width', '1024', '--height', '768', 'b'], cwd='unchanged')
        saved = {}
        with patch.dict(runner.STOCK, write_json=lambda _, spec: saved.update(spec)):
            runner.short_launch_spec(None, stock)
            with self.assertRaises(ValueError):
                runner.short_launch_spec(None, {'args': ['--width', '1024', '--height']})
            with self.assertRaises(ValueError):
                runner.short_launch_spec(None, {'args': stock['args'] + ['--width', '1024']})
        self.assertEqual(saved, dict(args=['a', '--width', '854', '--height', '480', 'b'], cwd='unchanged'))
        self.assertIn('1024', stock['args'])


if __name__ == '__main__':
    unittest.main()
