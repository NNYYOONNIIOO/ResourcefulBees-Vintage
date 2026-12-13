"""Synthetic, in-memory verifier cases; not observations from a Minecraft run."""
import json
from pathlib import Path
import runpy
import unittest


RUN = runpy.run_path(str(Path(__file__).with_name('run.py')))
REPLAY, SHA = (RUN[key] for key in ('replay', 'sha'))
NONCE = '0' * 32
PINS = {'installer': RUN['CONTRACT']['FORGE_SHA'], 'ffd': RUN['FFD_SHA'], 'port': '1' * 64, 'probe': '2' * 64}
TRACE = 'synthetic-trace.json'


def samples():
    base = [['resourcefulbees:ender_bee', 41, 2, 4], ['resourcefulbees:coal_bee', 53, 2, 2]]
    new = [['resourcefulbees:ender_bee', 67, 3, 3]]
    first = dict(event='ChunkEvent.Load', forge_state='SERVER_ABOUT_TO_START', tick=0, pos=[0, 1, 2], native=[], forge=base)
    site = dict(pos=[8, 1, 8], biome='minecraft:plains', native=[])
    phases = [dict(stage=stage, candidates=dict(server_thread=True, tick=21, site=dict(site, forge=pool)))
              for stage, pool in zip(('baseline', 'accepted', 'retained'), (base, new, new))]
    phases[0]['candidates']['first_chunk'] = first
    accepted, rejected = RUN['PACKS'][1:]
    content = dict(
        bee='resourcefulbees:r81_comb_worker_bee', generated_recipe='resourcefulbees:hive/r81_comb_worker_bee_hive_output',
        hive=dict(tier=2, released=8, drops=8, independent=True, sample=dict(item='minecraft:iron_pickaxe', count=1,
                  batch='r81-nest', serial=9007199254740993, damage=7, repair_cost=3, custom_repair_cost=0, unbreakable=True)),
        apiary=dict(tier=3, released=2, slot=1, independent=True, extracted_counts=[3, 3], sample=dict(
            item='resourcefulbees:r81_lane_comb_honeycomb', count=3, batch='r81-apiary', serial=9007199254740993)),
        honey=dict(defaults=dict(food_gain=1, use_ticks=40, accepted_at_full=False,
                                fluid=dict(density=1000, viscosity=1000, temperature=300, light=1, bucket_mb=1000),
                                solid=dict(speed_factor=0.4, jump_factor=0.5)),
                   effects=dict(food_gain=4, use_ticks=25, accepted_at_full=True, speed_ticks=300,
                                speed_amplifier=0, haste_present=False, bottle_only=True)),
        tints=dict(comb_item='123abc', comb_block_item='123abc', comb_block='123abc', bee_egg='155fad', bee_jar='663399',
                   default_honey_bottle='ffffff'))
    trace = dict(status='COMPLETE', run=NONCE, world=RUN['WORLD'], seed=81011202, forge='14.23.5.2859', ffd='1.7.1',
                 transport='integrated-local', player='12345678-0000-abcd-0000-1234567890ff', detached=True, saves=1,
                 spawn=phases, content=content, reloads=[
                     dict(pack=accepted, command_count=1, vanilla_loot_refreshed=True, diagnostic=''),
                     dict(pack=rejected, vanilla_loot_refreshed=False,
                          diagnostic=RUN['DIAGNOSTIC'] + ' r81_spawn:zzz_invalid Unsupported registry minecraft:worldgen/biome')])
    receipt = dict(schema=RUN['SCHEMA'], run=NONCE, status='PASS', exit_code=0, launch_attempted=True, sha256=PINS.copy(),
                   java_version='java version "1.8.0_202"', desktop='Private child PID: 42\nPrivate child exit: 0\n',
                   save={'level.dat': '3' * 64, 'region/r.-1.0.mca': '4' * 64})
    return receipt, trace


def stamp(receipt, trace):
    raw = (json.dumps(trace) + '\n').encode('utf-8')
    receipt['trace'] = dict(path=TRACE, sha256=SHA(raw))
    return raw


class R81ReplayTest(unittest.TestCase):
    def test_replays_without_game_slot_or_jvm(self):
        receipt, trace = samples()
        REPLAY(receipt, stamp(receipt, trace), TRACE, PINS)

    def test_rejects_no_launch_or_no_exact_child_exit(self):
        for values in ({'launch_attempted': False}, {'status': 'FAIL'}, {'exit_code': False},
                       {'java_version': 'java version "1.8.0_201"'}, {'desktop': 'Private child exit: 0\n'}):
            with self.subTest(values=values):
                receipt, trace = samples()
                receipt.update(values)
                with self.assertRaisesRegex(ValueError, 'closed Java 8u202'):
                    REPLAY(receipt, stamp(receipt, trace), TRACE, PINS)

    def test_rejects_cross_run_trace_or_different_ffd_or_port(self):
        receipt, trace = samples()
        raw = stamp(receipt, trace)
        for name, candidate, pins in ((TRACE, raw + b' ', PINS), ('other-trace.json', raw, PINS),
                                     (TRACE, raw, dict(PINS, ffd='5' * 64)), (TRACE, raw, dict(PINS, port='6' * 64))):
            with self.assertRaisesRegex(ValueError, 'hash mismatch'):
                REPLAY(receipt, candidate, name, pins)
        trace['run'] = '7' * 32
        with self.assertRaisesRegex(ValueError, 'incomplete stock witness'):
            REPLAY(receipt, stamp(receipt, trace), TRACE, PINS)

    def test_rejects_missing_or_non_anvil_save_summary(self):
        for change in (None, {'level.dat': '3' * 64}, {'level.dat': '3' * 64, '../r.0.0.mca': '4' * 64},
                       {'level.dat': '3' * 64, 'region/r.0.0.mca': 'not a hash'}):
            with self.subTest(save=change):
                receipt, trace = samples()
                receipt['save'] = change
                with self.assertRaisesRegex(ValueError, 'Anvil save evidence'):
                    REPLAY(receipt, stamp(receipt, trace), TRACE, PINS)

    def test_rechecks_native_assertions_even_when_changed_trace_is_rehashed(self):
        receipt, trace = samples()
        trace['spawn'][0]['candidates']['first_chunk']['tick'] = 1
        with self.assertRaisesRegex(ValueError, 'first Overworld chunk event'):
            REPLAY(receipt, stamp(receipt, trace), TRACE, PINS)
        receipt, trace = samples()
        trace['content']['apiary']['sample']['serial'] -= 1
        with self.assertRaisesRegex(ValueError, 'native apiary inventory harvest'):
            REPLAY(receipt, stamp(receipt, trace), TRACE, PINS)
        receipt, trace = samples()
        trace['reloads'][1]['vanilla_loot_refreshed'] = True
        with self.assertRaisesRegex(ValueError, 'native reload and rollback'):
            REPLAY(receipt, stamp(receipt, trace), TRACE, PINS)
