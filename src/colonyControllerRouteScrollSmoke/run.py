"""Route-selection witness using the frozen R61 controller private-desktop runner."""
from hashlib import sha256
from pathlib import Path
import re
import runpy
from types import FunctionType
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
BASE = HERE.parent / 'colonyControllerVerticalFocusSmoke/run.py'
if sha256(BASE.read_bytes()).hexdigest() != '17f7048408466a672504eeeb0a3eca911d27c14754d94e282cdf57f443fe72a9':
    raise ValueError('Review the frozen R61 runner before reusing another version')
R61 = runpy.run_path(str(BASE))  # It independently checks its R60 build/launch provider.
OFFHAND = R61['OFFHAND']
VALIDATION = R61['VALIDATION']
WORK = VALIDATION / 'tmp/colony-controller-route-scroll-smoke'
ARTIFACT = 'rb-controller-route-scroll-srg.jar'
PROBE = 'local/rb112/colonyroutescroll/ColonyRouteScrollProbe'
PORT = VALIDATION / 'inputs/resourcefulbees-1.12.2-r63-537094b9.jar'
PORT_SHA = '537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed'
SCHEMA = 'rb-controller-route-scroll/v1'
MARKER = '.rb-controller-route-scroll'
ACTIONS = 'controller-route-scroll-actions.tsv'
RESULT = 'controller-route-scroll-result.txt'
STAGED = OFFHAND['STAGED'] | {'probe_jar': ARTIFACT}


def bind(name, **values):
    original = R61[name]
    return FunctionType(original.__code__, original.__globals__ | values, name, original.__defaults__, original.__closure__)


def check_sidecar(path):
    with ZipFile(path) as jar:
        names = jar.namelist()
        if len(names) != len(set(names)) or any(name != 'META-INF/MANIFEST.MF' and not re.fullmatch(
                re.escape(PROBE) + r'(?:\$[A-Za-z0-9_]+)?\.class', name) for name in names):
            raise ValueError('Expected isolated route-scroll probe classes only')
        main = jar.read(PROBE + '.class')
        required = (SCHEMA.encode(), MARKER.encode(), b'DrawScreenEvent$Post', b'func_71371_a', b'func_187099_a',
                    b'func_73864_a', b'func_146286_b', b'scrollAt', b'rowY')
        forbidden = (b'func_147108_a', b'displayGuiScreen', b'receiveView', b'func_179290_a', b'sendPacket')
        if main[:8] != b'\xca\xfe\xba\xbe\0\0\0\x34' or not all(x in main for x in required) or any(x in main for x in forbidden):
            raise ValueError('Expected SRG survival activation, GUI inputs and draw observation, not a forced screen or snapshot')


def parse_trace(raw, nonce):
    if (not isinstance(nonce, str) or not re.fullmatch(r'[0-9a-f]{32}', nonce)
            or not raw.endswith(b'\n') or b'\r' in raw or len(raw) > 8192):
        raise ValueError('Invalid trace envelope')
    lines = raw.decode('ascii').split('\n')[:-1]
    if len(lines) != 6 or lines[:2] != [f'{SCHEMA}\t{nonce}', 'runtime\tsrg\tintegrated-local\tsurvival']:
        raise ValueError('Expected one stock window, old viewport, switched popup and new viewport')
    opened = lines[2].split('\t')
    if (len(opened) != 10 or opened[0] != 'open' or opened[2:7] != ['512', '384', '7', '1', '1']
            or any(not re.fullmatch(r'-?(0|[1-9][0-9]{0,7})', value) for value in opened[7:])):
        raise ValueError(f'Wrong window/route snapshot: {opened}')
    window = OFFHAND['integer'](opened[1], 100)
    if not window:
        raise ValueError('Missing native window ID')
    x, y, z = map(int, opened[7:])

    def view(stage, route, scroll, mask):
        disabled = route == 7
        dx = 6 if disabled else -6
        return [stage, str(window), f'00000000-0000-00c0-0000-00000000000{route}', str(scroll), mask,
                'Selected route', 'Status: Disabled' if disabled else 'Status: Enabled', 'Resource: ITEM',
                'Priority: 72' if disabled else 'Priority: 5', f'Source: {x + dx}, {y}, {z + 2}',
                f'Destination: {x + dx}, {y}, {z + 4}']

    before, after = view('before', 1, 29, '000111'), view('after', 7, 0, '111111')
    for actual, expected in zip(lines[3:], (before, ['popup', str(window), '7', '44', '29', 'Route 7 - ITEM [Disabled]'], after)):
        if actual.split('\t') != expected:
            raise ValueError(f'Unexpected after-draw evidence: expected {expected}, found {actual}')
    return dict(window=window, logical_size=[512, 384], routes=7, tab_on_both_ends='ROUTES',
                selection=[before[2], after[2]], detail_scroll=[29, 0], visible_rows=[before[4], after[4]],
                popup_scroll=44, selected_summary=after[5:])


def selftest(_):
    nonce = '1' * 32
    raw = (f'{SCHEMA}\t{nonce}\nruntime\tsrg\tintegrated-local\tsurvival\nopen\t9\t512\t384\t7\t1\t1\t0\t4\t0\n'
           'before\t9\t00000000-0000-00c0-0000-000000000001\t29\t000111\tSelected route\tStatus: Enabled\tResource: ITEM\t'
           'Priority: 5\tSource: -6, 4, 2\tDestination: -6, 4, 4\npopup\t9\t7\t44\t29\tRoute 7 - ITEM [Disabled]\n'
           'after\t9\t00000000-0000-00c0-0000-000000000007\t0\t111111\tSelected route\tStatus: Disabled\tResource: ITEM\t'
           'Priority: 72\tSource: 6, 4, 2\tDestination: 6, 4, 4\n').encode('ascii')
    if parse_trace(raw, nonce)['detail_scroll'] != [29, 0]:
        raise AssertionError('Did not sign the exact scroll change')
    bad = [(raw, '0' * 32), (raw[:-1], nonce)]
    for a, b in ((b'after\t9\t', b'after\t8\t'), (b'007\t0\t111111', b'007\t29\t000111'),
                 (b'0\t111111', b'0\t111110'), (b'7\t44\t29', b'7\t0\t29'), (b'Priority: 72', b'Priority: 5'),
                 (b'Source: 6, 4, 2', b'Source: -6, 4, 2'), (b'0\t111111', b'1\t111111')):
        bad.append((raw.replace(a, b), nonce))
    for sample, run_id in bad:
        try:
            parse_trace(sample, run_id)
        except ValueError:
            continue
        raise AssertionError(f'Accepted a synthetic negative: {sample!r}')
    print(f'OFFLINE parser selftest: 1 synthetic positive / {len(bad)} negatives; not runtime evidence')
    return 0


reuse = R61['reuse']
build = reuse('build', HERE=HERE, WORK=WORK, PROBE=PROBE, ARTIFACT=ARTIFACT, PORT=PORT, work=reuse('work', WORK=WORK),
              check_pins=reuse('check_pins', PORT=PORT, PORT_SHA=PORT_SHA), check_sidecar=check_sidecar)
launch = reuse('launch', MARKER=MARKER, STAGED=STAGED)
inputs = bind('inputs', WORK=WORK, ARTIFACT=ARTIFACT, check_sidecar=check_sidecar)
run = bind('run', inputs=inputs, launch=launch, SCHEMA=SCHEMA, ACTIONS=ACTIONS, RESULT=RESULT, STAGED=STAGED, parse_trace=parse_trace)
verify = bind('verify', SCHEMA=SCHEMA, parse_trace=parse_trace,
              print=lambda _: print('PASS cold replay: one controller window, route B summary fully in the draw viewport'))
main = bind('main', __doc__=__doc__, build=build, run=run, verify=verify, selftest=selftest)

if __name__ == '__main__':
    raise SystemExit(main())
