"""Stock dedicated offline contracts: no Gradle, game, instance or shared slot."""

from contextlib import nullcontext, redirect_stderr, redirect_stdout
import importlib.util
import io
import json
import os
from pathlib import Path
import shutil
import sys
from tempfile import mkdtemp
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from xml.etree import ElementTree
from zipfile import ZipFile

import run as common
import stock_inputs as stock
from windows_job import read_only_file

spec = importlib.util.spec_from_file_location('stock_runner', Path(__file__).with_name('run-stock.py'))
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)
RELEASE = 'a' * 64
STOCK_LINE = f'Stock SRG inputs: Forge 14.23.5.2859, Resourceful Bees SHA-256 {RELEASE}, FFD SHA-256 {common.FFD_SHA}'
READY = {'port': 25567, 'server_jvm': '123@offline'}
SERVER = [STOCK_LINE, 'DedicatedServer JVM 123@offline ready on 127.0.0.1:25567, world-only data loaded with CommonProxy',
          'PlayerLoggedInEvent for RBDedicatedGuest over Forge TCP from /127.0.0.1:30000',
          'Console reload published the new server-only snapshot', 'PlayerLoggedOutEvent for the same TCP guest RBDedicatedGuest',
          'PASS: real DedicatedServer saw Forge TCP login, reload and logout; CommonProxy only']
CLIENT = [STOCK_LINE, 'Guest JVM 456@offline dialing DedicatedServer JVM 123@offline on 127.0.0.1:25567',
          'Applied server-only login trait, flower tag, 431 mB flow and 5 lapis apiary displays',
          'Applied replacement trait, flower tag, 723 mB flow and 7 lapis apiary displays',
          'PASS: received both snapshots; Forge disconnect restored bundled data']


class StockTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(mkdtemp(prefix='dedicated-stock-unit-', dir=TEST_TMP))
        self.assertEqual(self.tmp.parent, TEST_TMP)
        self.addCleanup(self.clean)

    def clean(self):
        self.assertEqual(common.plain(self.tmp, directory=True).parent, TEST_TMP)
        shutil.rmtree(self.tmp)

    def log(self, role, events):
        log = self.tmp / (role + '.log')
        log.write_text('\n'.join('[00:00:00] [main/INFO] [FML]: [dedicated smoke] ' + msg for msg in events), encoding='utf-8')
        return log

    def test_stock_launches_jar_and_offline_guest_with_no_dev_classpath(self):
        # Read/write no profile; only check the actual argument vectors.
        layout = SimpleNamespace(game=lambda role: self.tmp / role, eula=self.tmp / 'eula.txt', state=self.tmp / 'state')
        cache = SimpleNamespace(java=self.tmp / 'java.exe', client_cp=(self.tmp / 'official-client.jar',),
                                forge_id='1.12.2-forge-14.23.5.2859', assets=self.tmp / 'assets', asset_index='1.12')
        pair = runner.commands(layout, cache, RELEASE, 25567, self.tmp / 'plan')
        server = pair['server']
        self.assertEqual(server[server.index('-jar'):], ['-jar', str(layout.game('server') / stock.FORGE_JAR),
                                                        '--gameDir', str(layout.game('server')), 'nogui'])
        self.assertNotIn('-cp', server)
        self.assertIn(f'-Drb.dedicatedSmoke.eula={layout.eula}', server)
        client = pair['client']
        self.assertNotIn('-jar', client)
        self.assertIn('net.minecraft.launchwrapper.Launch', client)
        self.assertIn('net.minecraftforge.fml.common.launcher.FMLTweaker', client)
        self.assertIn('RBDedicatedGuest', client)
        self.assertFalse(any('.eula=' in arg for arg in client))
        for command in pair.values():
            self.assertIn('-Drb.dedicatedSmoke.mode=stock-srg', command)
            self.assertTrue(any(arg.startswith('-Dlog4j.configurationFile=file:') for arg in command))
            self.assertFalse(any('Gradle' in arg or 'dev.jar' in arg or 'PacketTweaker' in arg for arg in command))
        props = dict(line.split('=', 1) for line in runner.server_properties(25567).splitlines())
        for name, wanted in (('server-ip', '127.0.0.1'), ('server-port', '25567'), ('online-mode', 'false'),
                             ('enable-query', 'false'), ('enable-rcon', 'false'), ('level-name', 'RBDedicatedSmoke')):
            self.assertEqual(props[name], wanted)

    def test_console_keeps_real_message_text(self):
        root = ElementTree.parse(Path(__file__).with_name('stock-log4j2.xml')).getroot()
        pattern = root.find('./Appenders/Console/PatternLayout').get('pattern')
        self.assertIn('%msg{nolookups}', pattern)
        self.assertNotIn('minecraftFormatting', pattern)

    def test_wrong_eula_path_and_missing_eula_refuse_before_any_staging(self):
        # Instantiate a path-only Layout: no reservation or directory writes.
        layout = object.__new__(runner.StockLayout)
        layout.eula = self.tmp / 'not-created.txt'
        with self.assertRaisesRegex(ValueError, 'in-place operator EULA'):
            layout.authorize(self.tmp / 'different-install.txt')
        with self.assertRaisesRegex(ValueError, 'record missing'):
            layout.authorize(layout.eula)
        self.assertFalse(layout.eula.exists())
        self.assertNotEqual(layout.prepared_marker, common.Layout.prepared_marker)

    @unittest.skipUnless(os.name == 'nt', 'Windows share-mode authorization lock')
    def test_operator_data_remains_readable_but_cannot_be_changed_under_lock(self):
        path = self.tmp / 'stand-in-operator-record.txt'
        before = b'explicit offline fixture bytes'
        path.write_bytes(before)
        with read_only_file(path):
            self.assertEqual(path.read_bytes(), before)
            with self.assertRaises(PermissionError):
                path.write_bytes(b'must not overwrite')
            with self.assertRaises(PermissionError):
                path.unlink()
        self.assertEqual(path.read_bytes(), before)

    def test_ordered_positive_proof_and_distinct_jvms(self):
        self.assertEqual(runner.one_console_proof('server', self.log('server', SERVER), READY, RELEASE)['events'], SERVER)
        proof = runner.one_console_proof('client', self.log('client', CLIENT), READY, RELEASE)
        self.assertEqual(proof['events'], CLIENT)
        self.assertEqual(proof['guest_jvm'], '456@offline')
        same = [CLIENT[0], CLIENT[1].replace('456@offline', '123@offline'), *CLIENT[2:]]
        with self.assertRaisesRegex(ValueError, 'reused the server JVM'):
            runner.one_console_proof('client', self.log('client', same), READY, RELEASE)

    def test_packet_only_reordered_or_wrong_jar_logs_cannot_pass(self):
        for trace in ([SERVER[0], SERVER[-1]], [SERVER[0], SERVER[1], SERVER[3], SERVER[2], *SERVER[4:]],
                      [SERVER[0].replace(common.FFD_SHA, 'b' * 64), *SERVER[1:]],
                      ['%minecraftFormatting', *SERVER[1:]]):
            with self.subTest(trace=trace[0:2]), self.assertRaisesRegex(ValueError, 'missing ordered'):
                runner.one_console_proof('server', self.log('server', trace), READY, RELEASE)

    def test_probe_reader_rejects_mapped_combined_and_wrong_roles(self):
        path = self.tmp / 'probe.jar'

        def make(role, bytecode, extra=None):
            with ZipFile(path, 'w') as archive:
                archive.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nRB-Dedicated-Probe-Protocol: stock-srg-v1\r\n'
                                 f'RB-Dedicated-Probe-Role: {role}\r\n\r\n')
                archive.writestr(stock.ENTRY[role], bytecode)
                archive.writestr(stock.FIXTURE + 'DedicatedSmokeFixture.class', b'Stock SRG inputs')
                if extra:
                    archive.writestr(extra, b'not allowed')

        make('server', stock.SRG_CALL['server'])
        self.assertEqual(stock.probe_hash(path, 'server'), common.sha(path))
        with self.assertRaisesRegex(ValueError, 'client witness'):
            stock.probe_hash(path, 'client')
        make('server', b'initiateShutdown')
        with self.assertRaisesRegex(ValueError, 'reobfuscated'):
            stock.probe_hash(path, 'server')
        make('server', stock.SRG_CALL['server'], stock.ENTRY['client'])
        with self.assertRaisesRegex(ValueError, 'separate'):
            stock.probe_hash(path, 'server')

    def test_inspection_does_not_bind_to_slot_or_record_acceptance(self):
        cache = SimpleNamespace(server_files={}, client_cp=[], natives=[], asset_count=0)
        with (patch.object(runner.stock, 'resolve_cache', return_value=cache),
              patch.object(runner.stock, 'artifacts', return_value=({}, {'server': 'missing'})),
              patch.object(runner, 'StockLayout', side_effect=AssertionError('inspect must not access a slot')),
              redirect_stdout(io.StringIO()) as out):
            self.assertEqual(runner.main(['--validation-root', str(self.tmp), 'inspect']), 1)
        data = json.loads(out.getvalue())
        self.assertEqual(data['status'], 'INPUTS_INCOMPLETE')
        self.assertFalse(data['stock_srg_acceptance'])
        self.assertEqual(list(self.tmp.iterdir()), [])

    def test_receipt_fails_on_empty_console_even_after_two_zero_exits_and_pass_markers(self):
        path = self.tmp / 'stand-in.txt'
        before = b'dummy bytes, never an EULA'
        path.write_bytes(before)
        layout = SimpleNamespace(slot=self.tmp, eula=path, state=self.tmp, authorize=lambda _: before,
                                 game=lambda role: self.tmp / (role + '-stand-in'))
        logs = {role: self.log(role, []) for role in runner.ROLES}
        exits = {role: 0 for role in runner.ROLES}
        inputs = {'release': (path, RELEASE), 'server': (path, 'c' * 64), 'client': (path, 'd' * 64)}
        child = SimpleNamespace(pid=33)
        supervised = (READY, {role: child for role in runner.ROLES}, exits, True, [])
        args = SimpleNamespace(port=25567, authorized_eula=path)
        receipt = self.tmp / 'mock-receipt.json'

        def staged_hash(p):
            return {stock.RELEASE_NAME: RELEASE, stock.FFD_NAME: common.FFD_SHA,
                    stock.PROBES['server']: 'c' * 64, stock.PROBES['client']: 'd' * 64}.get(p.name, 'e' * 64)

        with (patch.object(runner, 'read_only_file', return_value=nullcontext()),
              patch.object(runner, 'commands'), patch.object(runner, 'stage'),
              patch.object(common, 'accepted_bytes', return_value=before), patch.object(common, 'sha', side_effect=staged_hash),
              patch.object(os.path, 'lexists', return_value=True), patch.object(common, 'read_marker', return_value='PASS'),
              patch.object(common, 'supervise', return_value=supervised), redirect_stdout(io.StringIO()),
              redirect_stderr(io.StringIO())):
            code = runner.execute(layout, args, SimpleNamespace(ffd=path), inputs, before, receipt, logs)
        data = json.loads(receipt.read_text(encoding='utf-8'))
        self.assertEqual(code, 1)
        self.assertFalse(data['stock_srg_acceptance'])
        self.assertEqual(data['status'], 'FAIL')
        self.assertEqual(data['server']['exit_code'], 0)
        self.assertEqual(data['client']['result'], 'PASS')
        self.assertTrue(all('missing ordered' in error for error in data['errors']))


if __name__ == '__main__':
    if len(sys.argv) < 2:
        raise SystemExit('Pass the existing work/forge-validation/tmp for test files')
    TEST_TMP = Path(sys.argv.pop(1)).resolve(strict=True)
    if TEST_TMP.name != 'tmp' or TEST_TMP.parent.name != 'forge-validation':
        raise SystemExit('Pass the existing work/forge-validation/tmp for test files')
    unittest.main()
