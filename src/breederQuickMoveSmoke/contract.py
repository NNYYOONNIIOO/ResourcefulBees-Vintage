"""Cold contract for the stock breeder GUI's one-window QUICK_MOVE witness."""
import re
from zipfile import ZipFile

SCHEMA = 'rb-breeder-quick-move/v1'
PROBE = 'local/rb112/breederquickmove/BreederQuickMoveProbe'
ARTIFACT = 'rb-breeder-quick-move-r60-srg.jar'
ACTIONS = 'breeder-quick-move-actions.tsv'
RESULT = 'breeder-quick-move-result.txt'
MARKER = '.rb-breeder-quick-move'
RUNTIME = 'runtime\tsrg\tintegrated-local\tsurvival\tGuiBreeder\tContainerBreeder'
CASES = (('blocked-main', 29), ('blocked-hotbar', 56), ('partial-main', 29), ('fits-main', 29))
LIMIT = 8192


def verify_sidecar(path):
    with ZipFile(path) as jar:
        entries = jar.namelist()
        if len(set(entries)) != len(entries) or any(not (
            name == 'META-INF/MANIFEST.MF' or re.fullmatch(re.escape(PROBE) + r'(?:\$[A-Za-z0-9_]+)?\.class', name)
        ) for name in entries):
            raise ValueError('Expected Java 8 sidecar classes only, without duplicate ZIP paths')
        for name in entries:
            if name.endswith('.class'):
                raw = jar.read(name)
                if raw[:4] != b'\xca\xfe\xba\xbe' or raw[6:8] != b'\x004':
                    raise ValueError(f'Not Java 8 bytecode: {name}')
        main, tap = (jar.read(PROBE + name) for name in ('.class', '$Tap.class'))
        if not all(token in main for token in (SCHEMA.encode(), b'func_187098_a', b'func_187099_a', b'func_71400_g',
                                                b'GuiBreeder', b'ContainerBreeder', b'DrawScreenEvent$Post')) or not all(
            token in tap for token in (b'CPacketClickWindow', b'SPacketConfirmTransaction', b'func_148888_e')
        ):
            raise ValueError('Not the SRG stock breeder GUI/transaction probe')


def expected(label, source, after):
    states = ['-'] * 65
    states[1:11] = ['B64'] * 10
    states[source] = 'D7'
    if label == 'partial-main':
        states[10], states[source] = ('D64', 'D5') if after else ('D62', 'D7')
    if label == 'fits-main':
        states[10], states[source] = ('D7', '-') if after else ('-', 'D7')
    return ','.join(states)


def bounded_positive(text, maximum):
    if not re.fullmatch('[1-9][0-9]{0,18}', text) or int(text) > maximum:
        raise ValueError('Bad tick, window, frame or transaction')
    return int(text)


def parse_trace(raw, run_id):
    if (not isinstance(run_id, str) or not re.fullmatch('[a-f0-9]{32}', run_id) or len(raw) > LIMIT
            or b'\r' in raw or not raw.endswith(b'\n')):
        raise ValueError('Wrong-run or oversized breeder trace')
    lines = raw.decode('ascii').split('\n')[:-1]
    if len(lines) != 10 or lines[:2] != [f'{SCHEMA}\t{run_id}', RUNTIME]:
        raise ValueError('Expected four complete actions from a stock integrated breeder screen')
    last_tick = last_frame = last_action = 0
    window, cases = None, {}
    for i, (label, source) in enumerate(CASES):
        before, after = (row.split('\t') for row in lines[2 + 2*i:4 + 2*i])
        want_before, want_after = (expected(label, source, state) for state in (False, True))
        if (len(before) != 10 or before[:2] != ['before', label]
                or before[5:] != [str(source), want_before, want_before, '-', '-']):
            raise ValueError(f'{label}: wrong before slots or cursor')
        if (len(after) != 14 or after[:3] != ['after', label, before[2]]
                or after[4:7] != [str(source), 'QUICK_MOVE', '0'] or after[9] != '1'):
            raise ValueError(f'{label}: missing native accepted click for the same window and source')
        if after[10:] != [want_after, want_after, '-', '-']:
            raise ValueError(f'{label}: wrong exact server/client after slots or cursor')
        wid = bounded_positive(before[2], 100)
        window = wid if window is None else window
        b, a = (bounded_positive(row[3], 2**63 - 1) for row in (before, after))
        frame = bounded_positive(before[4], 2**31 - 1)
        action, ack = (bounded_positive(after[p], 32767) for p in (7, 8))
        if wid != window or not (last_tick <= b < a and last_frame < frame and last_action < action == ack):
            raise ValueError(f'{label}: unordered or unpaired window, rendered frame or confirm transaction')
        last_tick, last_frame, last_action = a, frame, action
        cases[label] = {
            'source': source, 'before_tick': b, 'after_tick': a, 'frame': frame, 'native_transaction': action,
            'source_after': want_after.split(',')[source], 'input_10_after': want_after.split(',')[10],
        }
    return {'window': window, 'cases': cases}
