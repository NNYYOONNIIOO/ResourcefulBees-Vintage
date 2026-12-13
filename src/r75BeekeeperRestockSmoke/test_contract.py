"""Offline synthetics only: no Java subprocesses, slot creation, or temporary files."""
from copy import deepcopy
from io import BytesIO
from unittest import TestCase, mock
from zipfile import ZipFile

import check as c
import run

SITE = [10, 73, 7]
CONFIG = c.CONFIG_SHA


def offer(item, cost, goods, maximum, xp):
    return {
        'buy': {'id': c.ROSE, 'Count': f'{cost}b', 'Damage': '0s'},
        'sell': {'id': item, 'Count': f'{goods}b', 'Damage': '0s'},
        'uses': '0', 'maxUses': str(maximum), 'rewardExp': '1b',
        c.OFFER: {'demand': '0', 'experience': str(xp), 'priceMultiplier': '0.05f'},
    }


def witness(arm, delay=None, order=0):
    is_control = arm == 'A'
    if delay is None and is_control:
        delay = 295
    run_id = ('a' if is_control else 'b') * 32
    owner = f'00000000-0000-4000-8000-00000000000{1 if is_control else 2}'
    warm_at, saved_at = 399, 419  # retained boundary 699; zero missed early ticks in the fixture
    row = 1
    unused = dict(villager=owner, xp=0, rank=1, career_level=1, last_worked=0,
                  binding={'profession': 'resourcefulbees:beekeeper', 'career': 'beekeeper'},
                  offers=[offer(c.JAR, 1, 1, 7, 1), offer(c.WAX, 2, 4, 12, 3)],
                  modern_trades={'enabled': '1b', 'experience': '0', 'level': '1'})
    warm = deepcopy(unused)
    warm['last_worked'] = warm_at
    warm[c.MODERN].update({c.CHECK: f'{warm_at}L', 'lastCheckDay': '0L'})
    saved = deepcopy(warm)
    saved.update(xp=9)
    saved[c.MODERN]['experience'] = '9'
    saved['offers'][row]['uses'] = '3'
    anvil = dict(state=deepcopy(saved), ticket_owner=owner, ticket_site=SITE[:], tick=saved_at, day_time=1000,
                 region='region/r.0.0.mca', seed=c.SEED)

    def sound(at):
        return dict(id='minecraft:item.bottle.fill', category='neutral', tick=at, count=1, villager=owner,
                    site=SITE[:], distance_sq=2.1, volume=1.0, pitch=0.93)

    jvm_start = 100 + order * 200
    shared = dict(schema=c.PROBE_SCHEMA, arm=arm, run_id=run_id, forge=c.FORGE, ffd=c.FFD_VERSION, java=c.JAVA)
    sales = [dict(tick=warm_at + i * 2, payment=2, balance_before=34 - i * 2, balance_after=32 - i * 2,
                  wax_received=4, trade_stat_delta=i, xp=i * 3, uses=i) for i in (1, 2, 3)]
    writer = dict(**shared, phase='write', jvm_start_ms=jvm_start, status='PASS', vanilla_stop_observed=True,
                  closed_ui=True, villager=owner, site=SITE[:], entity_pos=[10, 73, 8], wax_row=row, window=1,
                  unused=unused, warm=warm, saved=saved, warm_tick=warm_at, save_tick=saved_at, closed_tick=417,
                  warm_sound=sound(warm_at), sales=sales, gui_rank_at_nine_xp=1, closed_balance=26, anvil=anvil)
    reopened = deepcopy(saved)
    if not is_control:
        del reopened[c.MODERN][c.CHECK]
    reader = dict(**shared, phase='read', jvm_start_ms=jvm_start + 100, status='PASS' if delay else 'INCONCLUSIVE',
                  anvil=deepcopy(anvil), entity_ticks_on_reopen=0, enter_work_tick=saved_at, reopened=reopened, ticks=[])
    for i in range(1, (delay or c.EARLY_WINDOW) + 1):
        now = saved_at + i
        work = bool(delay) and i == delay
        reader['ticks'].append(dict(tick=now, day_time=4000, eligible=True, uses=0 if work else 3,
                                    last_worked=now if work else warm_at, sounds=int(work),
                                    last_work_check=now if work else warm_at if is_control else 0))
    if delay:
        at = saved_at + delay
        restocked = deepcopy(reopened)
        restocked['last_worked'] = at
        restocked[c.MODERN].update({c.CHECK: f'{at}L', 'lastRestock': f'{at}L', 'restocksToday': '1', 'lastCheckDay': '0L'})
        restocked['offers'][0][c.OFFER]['demand'] = '-7'
        restocked['offers'][row][c.OFFER]['demand'] = '-6'
        restocked['offers'][row]['uses'] = '0'
        reader.update(restocked=restocked, work_sound=sound(at))
    inputs = dict(java='0' * 64, installer=c.INSTALLER_SHA, ffd=c.FFD_SHA, probe='1' * 64,
                  port=('a' if is_control else 'b') * 64, stock_classpath='3' * 64)
    staged = {key: inputs[key] for key in run.MODS}
    phases = {}
    for pid, proof in enumerate((writer, reader), 3000 + order * 2):
        when = proof['jvm_start_ms']
        transcript = f'Input desktop: Default\nPrivate child PID: {pid}\nPrivate child exit: 0\n'
        phases[proof['phase']] = dict(witness=proof, launch_attempted=True, child_exit_confirmed=True, jvm_exit=0, child_pid=pid,
                                      no_eula_or_server_properties=True, no_crash_reports=True, config_sha256=CONFIG,
                                      started_ms=when - 1, exited_ms=when + 10, staged_sha256=dict(staged),
                                      launcher_exit=0, desktop_tail=transcript)
    checkpoint = {name: '9' * 64 for name in (*c.CHECKPOINT, anvil['region'])}
    return dict(arm=arm, run_id=run_id, schema=c.RECEIPT_SCHEMA, status=reader['status'], ffd_version=c.FFD_VERSION,
                ffd_file=c.FFD_FILE, java=c.JAVA, forge=c.FORGE, config_sha256=CONFIG, input_sha256=inputs, phases=phases,
                runtime={'path': r'D:\work\run\rb-active-instance', 'policy': 'discard_after_receipt'},
                written_checkpoint_sha256=checkpoint, pre_read_checkpoint_sha256=dict(checkpoint))


def writer(receipt):
    return receipt['phases']['write']['witness']


def reader(receipt):
    return receipt['phases']['read']['witness']


def binary(arm, unrelated=False, duplicate=False):
    result = BytesIO()
    with ZipFile(result, 'w') as out:
        for entry in c.HOOK_CLASSES:
            out.writestr(entry, b'\xca\xfe\xba\xbe' + (b'resetWorkCheckOnLoad' if arm == 'B' else b'old'))
        out.writestr('assets/rb/example', b'unrelated' if unrelated else b'same')
        if duplicate:
            with mock.patch('warnings.warn'):
                out.writestr('assets/rb/example', b'other')
    return result


class Contract(TestCase):
    def test_acknowledges_late_a_and_early_b_without_claiming_acceptance(self):
        a, b = witness('A'), witness('B', delay=1, order=1)
        left, right = c.verify_pair(a, b)
        self.assertEqual((left['boundary'], left['restock_tick'], right['restock_tick']), (699, 714, 420))
        self.assertEqual(c.assess_pair(a, b)['status'], 'DIAGNOSTIC')
        aj, bj = binary('A'), binary('B')
        with mock.patch.object(c, 'sha', side_effect=(a['input_sha256']['port'], b['input_sha256']['port'])):
            report = c.assess_pair(a, b, aj, bj)
        self.assertEqual(report['status'], 'AB_RUNTIME_CRITERIA_MET')
        self.assertFalse(report['acceptance'])
        self.assertEqual(set(report['changed_class_entries']), set(c.HOOK_CLASSES))

    def test_all_twenty_eligible_misses_only_inconclusive_for_b(self):
        b = witness('B')
        self.assertEqual(c.verify_receipt(b)['status'], 'INCONCLUSIVE')
        reader(b)['ticks'].pop()
        with self.assertRaisesRegex(ValueError, 'complete early B window'):
            c.verify_receipt(b)
        self.assertEqual(c.verify_receipt(witness('B', delay=20))['restock_tick'], 439)
        with self.assertRaisesRegex(ValueError, 'window length'):
            c.verify_receipt(witness('B', delay=21))

    def test_retained_boundary_allowed_at_equality_not_one_tick_less(self):
        self.assertEqual(c.verify_receipt(witness('A', delay=280))['restock_tick'], 699)
        with self.assertRaisesRegex(ValueError, 'restocked early'):
            c.verify_receipt(witness('A', delay=279))
        with self.assertRaisesRegex(ValueError, 'late positive-control window'):
            c.verify_receipt(witness('A', delay=580))

    def test_requires_contiguous_work_and_eligible_early_ticks(self):
        b = witness('B', delay=2)
        reader(b)['ticks'][0]['eligible'] = False
        with self.assertRaisesRegex(ValueError, 'contiguous eligible ticks'):
            c.verify_receipt(b)
        a = witness('A')
        reader(a)['ticks'].pop(1)
        with self.assertRaisesRegex(ValueError, 'Missing contiguous'):
            c.verify_receipt(a)

    def test_writer_accepts_missing_default_xp_but_requires_persisted_positive_xp(self):
        b = witness('B', delay=2)
        for phase in ('unused', 'warm'):
            del writer(b)[phase][c.MODERN]['experience']
        self.assertEqual(c.verify_receipt(b)['status'], 'PASS')
        del writer(b)['saved'][c.MODERN]['experience']
        with self.assertRaisesRegex(ValueError, 'XP/rank/state'):
            c.verify_receipt(b)

    def test_control_also_observes_first_twenty_eligible_ticks(self):
        a = witness('A')
        reader(a)['ticks'][0]['eligible'] = False
        with self.assertRaisesRegex(ValueError, 'A did not observe the first contiguous eligible ticks'):
            c.verify_receipt(a)

    def test_rejects_altered_writer_sales_and_nbt_types(self):
        for key, false_value in (('payment', 1), ('trade_stat_delta', True), ('xp', 9), ('wax_received', 0)):
            with self.subTest(key=key):
                b = witness('B', delay=5)
                writer(b)['sales'][0][key] = false_value
                with self.assertRaisesRegex(ValueError, 'result-click accounting'):
                    c.verify_receipt(b)
        b = witness('B', delay=5)
        writer(b)['warm'][c.MODERN][c.CHECK] = '399'
        with self.assertRaisesRegex(ValueError, 'typed NBT number'):
            c.verify_receipt(b)

    def test_join_changes_only_clock_and_retains_uuids_claims_and_offers(self):
        b = witness('B', delay=2)
        reader(b)['reopened'][c.MODERN]['restocksToday'] = '0'
        with self.assertRaisesRegex(ValueError, 'Cold join changed'):
            c.verify_receipt(b)
        a = witness('A')
        reader(a)['anvil']['ticket_owner'] = 'something else'
        with self.assertRaisesRegex(ValueError, 'Wrong raw checkpoint'):
            c.verify_receipt(a)
        a = witness('A')
        del reader(a)['reopened'][c.MODERN][c.CHECK]
        with self.assertRaisesRegex(ValueError, 'Cold join changed'):
            c.verify_receipt(a)

    def test_native_work_requires_same_sound_and_both_demands(self):
        b = witness('B', delay=5)
        reader(b)['restocked']['offers'][0][c.OFFER]['demand'] = '0'
        with self.assertRaisesRegex(ValueError, 'wrong offers, demand'):
            c.verify_receipt(b)
        b = witness('B', delay=5)
        reader(b)['work_sound']['site'] = [10, 73, 8]
        with self.assertRaisesRegex(ValueError, 'Wrong scheduled work sound'):
            c.verify_receipt(b)
        b = witness('B', delay=5)
        reader(b)['ticks'][-1]['sounds'] = 0
        with self.assertRaisesRegex(ValueError, 'Unexpected work, sound'):
            c.verify_receipt(b)

    def test_host_rejects_overlap_exit_uncertainty_checkpoint_or_artifact_drift(self):
        b = witness('B', delay=5)
        b['phases']['read']['started_ms'] = 90
        with self.assertRaisesRegex(ValueError, 'overlapped'):
            c.verify_receipt(b)
        b = witness('B', delay=5)
        b['phases']['write']['desktop_tail'] = 'Private child PID: 3000\nPrivate child exit: 259\n'
        with self.assertRaisesRegex(ValueError, 'transcript'):
            c.verify_receipt(b)
        b = witness('B', delay=5)
        b['pre_read_checkpoint_sha256']['level.dat'] = '7' * 64
        with self.assertRaisesRegex(ValueError, 'exact writer checkpoint'):
            c.verify_receipt(b)
        b = witness('B', delay=5)
        b['input_sha256']['ffd'] = '7' * 64
        with self.assertRaisesRegex(ValueError, 'input hashes'):
            c.verify_receipt(b)

    def test_pair_cannot_overlap_or_vary_reference_inputs(self):
        a, b = witness('A'), witness('B', delay=1)
        with self.assertRaisesRegex(ValueError, 'Arms overlapped'):
            c.verify_pair(a, b)
        b = witness('B', delay=1, order=1)
        b['input_sha256']['stock_classpath'] = '2' * 64
        with self.assertRaisesRegex(ValueError, 'fixed input: stock_classpath'):
            c.verify_pair(a, b)

    def test_hook_delta_detects_extra_changed_member_duplicate_and_wrong_arm(self):
        with self.assertRaisesRegex(ValueError, 'not exactly the two hook classes'):
            c.hook_delta(binary('A'), binary('B', unrelated=True))
        with self.assertRaisesRegex(ValueError, 'Duplicate JAR member'):
            c.hook_delta(binary('A'), binary('B', duplicate=True))
        with self.assertRaisesRegex(ValueError, 'Unexpected retained/reset'):
            c.hook_delta(binary('B'), binary('A'))

    def test_pair_with_no_byte_isolation_stays_diagnostic(self):
        a, b = witness('A'), witness('B', delay=4, order=1)
        with mock.patch.object(c, 'sha', side_effect=(a['input_sha256']['port'], b['input_sha256']['port'])):
            result = c.assess_pair(a, b, binary('A'), binary('B', unrelated=True))
        self.assertEqual(result['status'], 'DIAGNOSTIC')
        self.assertIn('exactly the two hook classes', result['reason'])

    def test_runner_protects_slot_when_helper_did_not_confirm_actual_child(self):
        text = 'Private child PID: 21\nPrivate child exit: 0\n'
        self.assertEqual(c.confirmed_child(0, text), (21, 0))
        self.assertEqual(c.confirmed_child(None, text), (None, None))
        self.assertEqual(c.confirmed_child(0, text * 2), (None, None))
        self.assertFalse(run.safe_to_discard({'write': dict(launch_attempted=True, child_exit_confirmed=False)}))
        self.assertTrue(run.safe_to_discard({'write': dict(launch_attempted=True, child_exit_confirmed=True)}))

    def test_rejects_duplicate_json_and_ambiguous_receipt_names(self):
        with self.assertRaisesRegex(ValueError, 'Duplicate JSON key'):
            c.load(mock.Mock(**{'read_text.return_value': '{"arm":"A","arm":"B"}'}))
        with self.assertRaisesRegex(ValueError, 'Non-finite JSON'):
            c.load(mock.Mock(**{'read_text.return_value': '{"number":NaN}'}))
        self.assertEqual(run.receipt_name('r75-beekeeper-a01.json'), 'r75-beekeeper-a01.json')
        for name in ('../unsafe.json', 'CON.json', 'out.log', 'A.json:alternate'):
            with self.subTest(name=name), self.assertRaises(run.argparse.ArgumentTypeError):
                run.receipt_name(name)
