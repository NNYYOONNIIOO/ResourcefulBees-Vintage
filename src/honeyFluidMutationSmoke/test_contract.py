"""Synthetic rejection cases for the cold checker, not stock runtime evidence."""
import base64
import gzip
import json
import struct
import unittest
import zlib

import contract as c
import fixture as f

NONCE, PIN, TICK = '1' * 32, 'a' * 64, 55
IDS = dict(zip((c.AIR, c.HONEY, c.RAINBOW), (0, 0xA45, 0x386)))


def nbt(tags):
    formats = {1: '>b', 3: '>i', 4: '>q'}

    def string(value):
        raw = value.encode('utf-8')
        return struct.pack('>H', len(raw)) + raw

    def field(kind, value):
        if kind in formats:
            return struct.pack(formats[kind], value)
        if kind == 7:
            return struct.pack('>i', len(value)) + value
        if kind == 8:
            return string(value)
        if kind == 9:
            child, items = value
            return struct.pack('>Bi', child, len(items)) + b''.join(field(child, item) for item in items)
        if kind == 10:
            return b''.join(bytes([tag]) + string(key) + field(tag, data) for key, (tag, data) in value.items()) + b'\0'
        raise AssertionError(f'Not needed in synthetic NBT: {kind}')

    return b'\x0a\x00\x00' + field(10, tags)


def checkpoint(*, wrong_meta=False, wrong_block=False, wrong_tick=False, wrong_registry=False):
    blocks, meta, add = bytearray(4096), bytearray(2048), bytearray(2048)
    for name, _, (x, z), _, _, after in c.CELLS:
        for y, state in zip((85, 84), after):
            i = (y % 16) * 256 + z * 16 + x
            key, level = state.split('@')
            h = 4 * (i % 2)
            block_id = IDS[c.RAINBOW if wrong_block and name == 'rainbow-source' and y == 84 else key]
            blocks[i] = block_id & 255
            meta[i // 2] |= (0 if wrong_meta and name == 'rainbow-source' and y == 84 else int(level)) << h
            add[i // 2] |= (block_id >> 8) << h
    layer = {'Y': (1, 5), 'Blocks': (7, blocks), 'Data': (7, meta), 'Add': (7, add)}
    chunk = nbt({'Level': (10, {'xPos': (3, 0), 'zPos': (3, 0), 'LastUpdate': (4, TICK + int(wrong_tick)),
                                'Sections': (9, (10, [layer]))})})
    registry = {'ids': (9, (10, [{'K': (8, key), 'V': (3, IDS[c.HONEY] if wrong_registry and key == c.RAINBOW else value)}
                                 for key, value in IDS.items()]))}
    level = gzip.compress(nbt({'Data': (10, {'LevelName': (8, c.WORLD), 'GameType': (3, 0),
                                            'Time': (4, TICK), 'RandomSeed': (4, 9983436)}),
                               'FML': (10, {'Registries': (10, {'minecraft:blocks': (10, registry)})})}), mtime=0)
    return chunk, level


def observed_text():
    rows = [c.SCHEMA, f'runtime\tsrg\tintegrated-local\tsurvival\t{NONCE}', f'reload\t/reload\t0\t4\t{TICK}']
    for name, recipe, (x, z), before, success, after in c.CELLS:
        row = ['sample', name, f'{c.NAMESPACE}:{c.RECIPES[recipe]}', f'{x},86,{z}', str(TICK), *before, str(success).lower(), *after]
        rows.append('\t'.join(row))
    return '\n'.join(rows + [f'checkpoint\t0\t0\t{TICK}', c.OBSERVED, ''])


def evidence(**flags):
    text = observed_text()
    chunk, level = checkpoint(**flags)
    pack = {k: json.dumps(v) for k, v in c.expected_pack().items()}
    return {'text': text, 'text_sha256': c.digest(text.encode()), 'world_pack': pack,
            'world_pack_sha256': {k: c.digest(v.encode()) for k, v in pack.items()},
            'chunk_zlib': base64.b64encode(zlib.compress(chunk)).decode(), 'chunk_sha256': c.digest(chunk),
            'level_gzip': base64.b64encode(level).decode(), 'level_sha256': c.digest(level)}


class ColdMutationContract(unittest.TestCase):
    def test_exact_cells_and_saved_extended_block_ids(self):
        actual = c.verify_evidence(evidence(), NONCE)
        self.assertEqual(actual['saved_registry_ids'], IDS)
        self.assertEqual(actual['saved_near_far']['rainbow-source'], [c.RAINBOW + '@5', c.HONEY + '@1'])
        self.assertEqual(actual['saved_near_far']['different-honey'], [c.HONEY + '@0', c.HONEY + '@3'])

    def test_rows_fail_for_wrong_nonce_or_lookalike_action_or_tick(self):
        valid = observed_text()
        for text, nonce in ((valid, 'b' * 32), (valid.replace('\tfalse\t', '\ttrue\t'), NONCE),
                            (valid.replace('0\t4\t55', '0\t3\t55'), NONCE),
                            (valid.replace('3,86,13\t55', '3,86,13\t56'), NONCE)):
            with self.subTest(nonce=nonce, tail=text[-180:]), self.assertRaises(ValueError):
                c.parse_rows(text, nonce)

    def test_live_rows_cannot_substitute_for_saved_state_and_tick(self):
        for flag in ('wrong_meta', 'wrong_block', 'wrong_tick', 'wrong_registry'):
            with self.subTest(flag=flag), self.assertRaises(ValueError):
                c.verify_evidence(evidence(**{flag: True}), NONCE)

    def test_wrong_world_pack_fails_even_with_its_own_hash(self):
        proof = evidence()
        path = f'data/{c.NAMESPACE}/recipe/{c.RECIPES[0]}.json'
        pack = proof['world_pack']
        pack[path] = pack[path].replace('rainbow_honey_fluid_source', 'rainbow_honey_fluid_flowing')
        proof['world_pack_sha256'][path] = c.digest(pack[path].encode())
        with self.assertRaises(ValueError):
            c.verify_evidence(proof, NONCE)

    def test_corrupt_checkpoint_data_is_rejected(self):
        chunk, _ = checkpoint()
        for raw in (chunk[:-2], chunk + b'\0'):
            with self.subTest(size=len(raw)), self.assertRaises(ValueError):
                c.read_nbt(raw)
        proof = evidence()
        proof['chunk_sha256'] = '0' * 64
        with self.assertRaises(ValueError):
            c.verify_evidence(proof, NONCE)

    def test_replay_pins_private_exit_inputs_and_recomputed_summary(self):
        raw = evidence()
        proof = dict(schema=c.SCHEMA, nonce=NONCE, passed=True, error=None, launch_attempted=True,
                     exit_code=0, child_exit_confirmed=True, desktop_witness='Private child exit: 0\r\n',
                     runtime_policy='discard_after_receipt', forge=f.STOCK['FORGE'], ffd_file=9983436,
                     sha256=dict(installer=f.SUPPORT['INSTALLER_SHA'], ffd_jar=f.STOCK['FFD_SHA256'],
                                 port_jar=f.R65_SHA, probe_jar=PIN), evidence=raw, anvil=c.verify_evidence(raw, NONCE))
        self.assertEqual(f.verify_receipt(proof, f.R65_SHA, PIN)['tick'], TICK)
        for key, val in (('desktop_witness', 'Private child exit: 259'), ('anvil', {}), ('ffd_file', 9678659)):
            with self.subTest(key=key), self.assertRaises(ValueError):
                f.verify_receipt({**proof, key: val}, f.R65_SHA, PIN)
        with self.assertRaises(ValueError):
            f.verify_receipt(proof, 'b' * 64, PIN)
