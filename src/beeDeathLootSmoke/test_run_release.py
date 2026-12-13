"""Offline receipt / input contract tests. No game, Gradle, slot or temporary files."""
import io
import json
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch
from zipfile import ZipFile, ZipInfo

R = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
NONCE = 'f' * 32
HOST = '00000000-0000-0000-0000-000000000099'
TABLE = (json.dumps(R['EXPORT']) + '\n').encode()
SHA = R['validate_export'](TABLE)


def rows(release='r56', wet=7):
    output = [[R['SCHEMA'], NONCE, release, R['WORLD'], HOST]]
    for i, phase in enumerate(R['PHASES'][release], 1):
        tick = str(100 + i * 20)
        if phase in R['COMMANDS']:
            delay, present = R['COMMANDS'][phase]
            output.append(['cmd', phase, tick, str(int(tick) + delay), '1', '1', present, SHA, '52' if phase == 'generate' else '0'])
        else:
            nectar = '0' if phase == 'dry' else '1'
            present = '1' if phase in ('before_reload', 'dry', 'wet') else '0'
            count = str(wet if phase == 'wet' else 0)
            output.append(['death', phase, f'00000000-0000-0000-0000-{i:012d}', R['COAL'], nectar, nectar, tick,
                           str(int(tick)+1), str(int(tick)+4), '1', '1', 'player', '1', present, count, count])
    return output + [['close', '1', '1', '1']]


def typed_rows(hashes):
    output = [[R['TYPED_SCHEMA'], NONCE, 'r57', R['WORLD'], HOST]]
    for i, phase in enumerate(R['PHASES']['r57'], 1):
        tick = 100 + i * 20
        pack = hashes.get(R['PACK_PHASES'].get(phase), '-')
        timing = (R['COMMANDS'] | R['TYPED_COMMANDS']).get(phase)
        if timing is not None:
            delay, present = timing
            feedback = 'generated' if phase == 'generate' else 'rejected' if phase == 'install_bad_type' else 'success'
            output.append(['cmd', phase, str(tick), str(tick + delay), '1', '1', present, SHA,
                           '30' if phase == 'generate' else '0', '1' if feedback == 'rejected' else '0', feedback, pack])
        else:
            nectar = '0' if phase == 'dry' else '1'
            present = '0' if phase in ('default', 'typed_active', 'reject_retained') else '1'
            count = '7' if phase in ('wet', 'lower_restored', 'typed_active', 'reject_retained') else '0'
            output.append(['death', phase, f'00000000-0000-0000-0000-{i:012d}', R['COAL'], nectar, nectar, str(tick),
                           str(tick+1), str(tick+4), '1', '1', 'player', '1', present, count, count, pack])
    return output + [['close', '1', '1', '1']]


def trace(value):
    return ('\n'.join('\t'.join(f) for f in value) + '\n').encode('ascii')


def fake_jar(entries):
    out = io.BytesIO()
    with ZipFile(out, 'w') as jar:
        for name, data in entries.items():
            jar.writestr(ZipInfo(name), data)
    out.seek(0)
    return out


def pack_bytes(kind, payload=None, **extra):
    marker = f'"type":"{R["PACK_TYPES"][kind]}",'.encode()
    if payload is None:
        payload = b'{' + marker + (TABLE[1:] if kind == 'typed-active' else b'"pools":[]}\n')
    return fake_jar({'pack.mcmeta': R['PACK_META'], R['TABLE']: payload, **extra}).getvalue()


PACK_HASHES = {kind: R['validate_world_pack'](pack_bytes(kind), kind, TABLE) for kind in R['PACK_TYPES']}


class DeathLootContract(unittest.TestCase):
    def test_control_and_opt_in_bounds(self):
        old = R['validate_trace'](trace(rows('r55')), NONCE, 'r55', None)
        self.assertEqual([(r['phase'], r['world_pollen']) for r in old['steps']], [('default', 0)])
        for bound in (1, 10):
            run = R['validate_trace'](trace(rows(wet=bound)), NONCE, 'r56', SHA)
            self.assertEqual([r['world_pollen'] for r in run['steps'] if 'world_pollen' in r], [0, 0, 0, bound, 0])
        for bound in (0, 11):
            with self.assertRaises(ValueError):
                R['validate_trace'](trace(rows(wet=bound)), NONCE, 'r56', SHA)

    def test_failure_when_drop_is_not_a_matching_native_death(self):
        for index, wrong in ((2, HOST), (3, 'minecraft:chicken'), (4, '0'), (5, '0'), (7, '1'),
                             (8, '101'), (9, '0'), (10, '0'), (11, 'generic'), (12, '0'), (13, '1'), (15, '5')):
            bad = rows()
            bad[1][index] = wrong
            with self.assertRaises(ValueError, msg=(index, wrong)):
                R['validate_trace'](trace(bad), NONCE, 'r56', SHA)
        bad = rows()
        bad[5][2] = bad[1][2]  # cannot reuse the same bee death as another trial
        with self.assertRaises(ValueError):
            R['validate_trace'](trace(bad), NONCE, 'r56', SHA)

    def test_requires_real_reload_order_acks_and_original_table(self):
        for row, index, wrong in ((2, 4, '0'), (2, 8, '0'), (4, 3, '181'), (4, 4, '2'), (4, 5, '0'),
                                  (4, 7, 'a' * 64), (7, 6, '1'), (8, 13, '1')):
            bad = rows()
            bad[row][index] = wrong
            with self.assertRaises(ValueError, msg=(row, index, wrong)):
                R['validate_trace'](trace(bad), NONCE, 'r56', SHA)
        bad = rows()
        bad[3][14:16] = ['1', '1']  # an export must not activate itself before /reload
        with self.assertRaises(ValueError):
            R['validate_trace'](trace(bad), NONCE, 'r56', SHA)

    def test_export_rejects_wrong_types_conditions_or_duplicates(self):
        self.assertEqual(R['validate_export'](TABLE), SHA)
        for arg in (b'{"pools":[]}', TABLE.replace(b'"min": 1', b'"min": true'), TABLE.replace(b'"max": 10', b'"max": 9'),
                    TABLE.replace(b'bee_has_nectar', b'anything'), b'{"pools":0,' + TABLE[1:]):
            with self.assertRaises(ValueError):
                R['validate_export'](arg)

    def test_nonce_role_and_close_fail_closed(self):
        for raw, nonce, release, export in ((trace(rows()), NONCE, 'r55', None), (trace(rows('r55')), NONCE, 'r56', SHA),
                                            (trace(rows()), 'e' * 32, 'r56', SHA), (trace(rows()[:-1]), NONCE, 'r56', SHA),
                                            (trace(rows('r55')), NONCE, 'r55', SHA), (trace(rows()), NONCE, 'r56', None)):
            with self.assertRaises(ValueError):
                R['validate_trace'](raw, nonce, release, export)
        proof = {'world_saved': True, 'launch_attempted': True, 'child_exit_confirmed': True}
        self.assertTrue(R['may_discard'](proof, True))
        self.assertFalse(R['may_discard'](proof, False))
        for key in ('world_saved', 'child_exit_confirmed'):
            self.assertFalse(R['may_discard']({**proof, key: False}, True))

    def test_pins_distinguish_stock_roles_and_reject_embedded_or_mcp_probe(self):
        p = R['PORT']
        bee, pollen, loot = p + 'entity/EntityResourcefulBee.class', p + 'item/ItemPollen.class', p + 'loot/BeeDeathLoot.class'
        old = {bee: b'func_70619_bc', pollen: b''}
        new = {**old, bee: b'func_70619_bc func_70628_a serverBeeDeathLoot dropPollen', loot: b''}
        main = R['PROBE'] + 'BeeDeathLootProbe.class'
        fake_srg = b'\xca\xfe\xba\xbe\0\0\0\x34' + (R['SCHEMA'] + ' func_71371_a func_78764_a func_71165_d').encode()
        R['verify_port'](fake_jar(old), 'r55')
        R['verify_port'](fake_jar(new), 'r56')
        R['verify_port'](fake_jar(new), 'r57')
        R['verify_probe'](fake_jar({main: fake_srg}))
        R['verify_probe'](fake_jar({main: fake_srg + R['TYPED_SCHEMA'].encode()}), 'r57')
        with self.assertRaises(ValueError):
            R['verify_probe'](fake_jar({main: fake_srg}), 'r57')
        for entries, tag in ((old, 'r56'), (old, 'r57'), (new, 'r55'), ({**new, R['TABLE']: TABLE}, 'r56'),
                             ({**old, main: fake_srg}, 'r55'), ({**new, bee: old[bee]}, 'r56')):
            with self.assertRaises(ValueError):
                R['verify_port'](fake_jar(entries), tag)
        for entries in ({main: fake_srg.replace(b'func_78764_a', b'attackEntity')}, {main: fake_srg, bee: b'other'}):
            with self.assertRaises(ValueError):
                R['verify_probe'](fake_jar(entries))

    def test_all_receipt_sidecar_names_chosen_before_slot_and_never_reused(self):
        directory = Path('not-created')
        names = ('sample.json', 'sample-actions.tsv', 'sample-coal-table.json')
        typed = names + ('sample-entity-empty.zip', 'sample-alias-empty.zip', 'sample-typed-active.zip', 'sample-bad-type.zip')
        with patch.object(Path, 'exists', return_value=False), patch.object(Path, 'is_symlink', return_value=False):
            self.assertEqual(tuple(p.name for p in R['evidence_paths'](directory, names[0])), names)
            self.assertEqual(tuple(p.name for p in R['evidence_paths'](directory, names[0], 'r57')), typed)
        for already in names:
            with patch.object(Path, 'exists', lambda p: p.name == already), patch.object(Path, 'is_symlink', return_value=False):
                with self.assertRaises(FileExistsError):
                    R['evidence_paths'](directory, names[0])
        for already in typed:
            with patch.object(Path, 'exists', lambda p: p.name == already), patch.object(Path, 'is_symlink', return_value=False):
                with self.assertRaises(FileExistsError):
                    R['evidence_paths'](directory, names[0], 'r57')

    def test_typed_phase_matrix_and_retention_without_lower_table(self):
        out = R['validate_trace'](trace(typed_rows(PACK_HASHES)), NONCE, 'r57', SHA, PACK_HASHES)
        observed = {row['phase']: row for row in out['steps']}
        self.assertEqual([r['world_pollen'] for r in observed.values() if 'world_pollen' in r], [0, 0, 0, 7, 0, 7, 0, 7, 7])
        self.assertEqual([r['phase'] for r in observed.values() if r.get('command_canceled')], ['install_bad_type'])
        self.assertFalse(observed['reject_retained']['config_table_present'])
        self.assertEqual(observed['reject_retained']['world_pack_sha256'], PACK_HASHES['bad-type'])
        proof = {'launch_attempted': True, 'child_exit_confirmed': True, 'world_saved': True, 'passed': False, 'release': 'r57'}
        self.assertFalse(R['may_discard'](proof, True))
        self.assertTrue(R['may_discard']({**proof, 'passed': True}, True))

    def test_typed_trace_rejects_false_cancellation_wrong_disks_and_pollen(self):
        for phase, index, wrong in (('install_bad_type', 9, '0'), ('install_bad_type', 10, 'success'),
                                    ('install_typed_active', 9, '1'), ('install_bad_type', 5, '0'),
                                    ('typed_active', 13, '1'), ('reject_retained', 13, '1'),
                                    ('remove_entity_empty', -1, PACK_HASHES['entity-empty']),
                                    ('entity_empty', -1, PACK_HASHES['alias-empty']), ('reject_retained', -1, PACK_HASHES['typed-active'])):
            bad = typed_rows(PACK_HASHES)
            next(r for r in bad if r[1] == phase)[index] = wrong
            with self.assertRaises(ValueError, msg=(phase, index, wrong)):
                R['validate_trace'](trace(bad), NONCE, 'r57', SHA, PACK_HASHES)
        for phase, amount in (('entity_empty', '1'), ('alias_empty', '1'), ('lower_restored', '0'),
                              ('typed_active', '0'), ('reject_retained', '0')):
            bad = typed_rows(PACK_HASHES)
            next(r for r in bad if r[1] == phase)[14:16] = [amount, amount]
            with self.assertRaises(ValueError, msg=phase):
                R['validate_trace'](trace(bad), NONCE, 'r57', SHA, PACK_HASHES)
        for hashes in (None, {k: v for k, v in PACK_HASHES.items() if k != 'bad-type'},
                       {**PACK_HASHES, 'bad-type': PACK_HASHES['alias-empty']}):
            with self.assertRaises(ValueError):
                R['validate_trace'](trace(typed_rows(PACK_HASHES)), NONCE, 'r57', SHA, hashes)

    def test_packs_are_exact_raw_payloads_not_just_matching_hash_labels(self):
        for kind in PACK_HASHES:
            self.assertEqual(R['validate_world_pack'](pack_bytes(kind), kind, TABLE), PACK_HASHES[kind])
        for kind, raw in (('alias-empty', pack_bytes('entity-empty')), ('bad-type', pack_bytes('alias-empty')),
                          ('entity-empty', pack_bytes('entity-empty', b'{"type":"minecraft:entity","pools":[],"extra":true}\n')),
                          ('entity-empty', pack_bytes('entity-empty', **{'pack.mcmeta': b'{}'})),
                          ('entity-empty', pack_bytes('entity-empty', **{'other.json': b'{}'})),
                          ('typed-active', pack_bytes('typed-active', b'{"type":"minecraft:entity",' +
                                                      TABLE[1:].replace(b'bee_has_nectar', b'not_has_nectar')))):
            with self.assertRaises(ValueError):
                R['validate_world_pack'](raw, kind, TABLE)


if __name__ == '__main__':
    unittest.main()
