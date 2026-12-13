"""R76 centrifuge input/artifact and native trace contract; can verify an archived run offline."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import re
from zipfile import ZipFile

SCHEMA = 'rb-centrifuge-components-r76-v1'
WORLD = 'rb112-centrifuge-components-r76'
ACTIONS = 'centrifuge-components-r76-actions.tsv'
RESULT = 'centrifuge-components-r76-result.txt'
MARKER = '.rb-centrifuge-components-r76'
PROBE = 'local/rb112/centrifugecomponents/CentrifugeComponentsProbe'
ARTIFACT = 'rb-centrifuge-components-probe.jar'
FIXTURE = 'local/rb112/centrifugecomponents/fixture.json'
FIXTURE_SOURCE = Path(__file__).with_name('r76-components-recipe.json')
RECIPE = 'rb_r76:centrifuge/components'
STAGED_RECIPE = 'datapacks/rb-r76-components/data/rb_r76/recipe/centrifuge/components.json'
NAME = 'R76 Tempered Charcoal'
WIDTHS = ('1', '2', '3', '4', '5', '6')
STACKS = (
    ('stack', '1', 'minecraft:coal', '1', '2', NAME, '8', '5', '3', '1'),
    ('stack', '2', 'minecraft:coal', '1', '2', NAME, '8', '2', '3', '1'),
    ('stack', '3', 'minecraft:iron_ingot', '0', '2', '-', '0', '0', '0', '0'),
)
PREDICATES = (
    ('width_json', '1'), ('width_snbt_wrong_byte', '0'), ('product_count_json', '1'),
    ('product_cost_snbt', '1'), ('product_cost_json_same_value', '0'), ('empty_site', '0'),
)
OFFICIAL_FORGE = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
OFFICIAL_FFD = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
HEX = re.compile('[a-f0-9]{64}')
NONCE = re.compile('[a-f0-9]{32}')


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def fixture_bytes(wrapped=False):
    # Git's Windows checkout may convert text to CRLF; keep the frozen payload canonical.
    raw = FIXTURE_SOURCE.read_text(encoding='utf-8').encode('utf-8')
    if not wrapped:
        return raw
    return b'{"neoforge:conditions":[{"type":"neoforge:always"}],"neoforge:value":\n' + raw + b'}\n'


def verify_sidecar(path, wrapped=False):
    # Stock SRG, the server's native block click, and the only production matcher this lane calls.
    tokens = (b'func_71371_a', b'func_71263_m', SCHEMA.encode(), b'func_187251_a', b'BeeSpawnBlockPredicate',
              b'func_82838_A', b'func_77973_b', b'func_150299_b', b'/reload')
    with ZipFile(path) as jar:
        names = jar.namelist()
        classes = [name for name in names if name.endswith('.class')]
        require(len(names) == len(set(names)) and set(names) - set(classes) == {'META-INF/MANIFEST.MF', FIXTURE}
                and all(re.fullmatch(re.escape(PROBE) + r'(?:\$[a-zA-Z0-9_$]+)?\.class', name) for name in classes),
                'Expected separate R76 sidecar bytecode and exactly one inert fixture')
        main, lane = [PROBE + suffix + '.class' for suffix in ('', '$Lane')]
        require(main in names and lane in names and all(jar.read(name).startswith(bytes.fromhex('cafebabe00000034')) for name in classes),
                'Expected Java 8 probe and machine lane')
        code = jar.read(main) + jar.read(lane)
        require(all(token in code for token in tokens), 'Use the stock SRG release sidecar')
        require(jar.read(FIXTURE) == fixture_bytes(wrapped), 'Sidecar carries the wrong test recipe')


def parse_trace(raw, run_id):
    rows = [tuple(row.split('\t')) for row in raw.decode('ascii').split('\n')]
    require(isinstance(run_id, str) and NONCE.fullmatch(run_id) and len(rows) == 24 and rows[-1] == ('',)
            and rows[:2] == [(SCHEMA, run_id), ('runtime', 'srg', 'integrated-local', 'survival', 'server_right_click')],
            'Wrong nonce, runtime, or incomplete R76 actions')
    reload = rows[2]
    require(len(reload) == 7 and reload[0] == 'reload' and reload[2:] == ('1', '1', RECIPE, '0', '1')
            and re.fullmatch('[1-9][0-9]{0,17}', reload[1]), 'Missing native /reload result / newly published recipe')
    start = int(reload[1])
    machine = rows[3]
    require(len(machine) == 8 and machine[0] == 'machine'
            and all(re.fullmatch(r'-?(0|[1-9][0-9]{0,7})', coord) for coord in machine[1:4])
            and 0 <= int(machine[2]) < 255 and machine[4:] == (
                'resourcefulbees:centrifuge', 'resourcefulbees:centrifuge_crank', '1', '0'), 'Wrong live machine / starting inventory')
    for i, row in enumerate(rows[4:12], 1):
        require(row == ('step', str(i), str(start + i), 'PASS', str(1 + i % 8), '0' if i == 8 else '1', '6' if i == 8 else '0'),
                f'Wrong native crank/consumption/output at step {i}')
    require(tuple(rows[12:15]) == STACKS, 'Wrong production stack metadata, name string, count, cost, or exact NBT tag type')
    require(rows[15] == ('width_types', *WIDTHS), 'Missing all six observed NBT widths on the live tile')
    require(tuple(rows[16:22]) == tuple(('predicate', *case) for case in PREDICATES), 'Wrong actual world block predicate outcomes')
    close = rows[22]
    require(len(close) == 4 and close[0] == 'close' and close[2:] == ('1', '1')
            and re.fullmatch('[1-9][0-9]{0,2}', close[1]), 'Missing save and detach witness')
    return {'recipe': RECIPE, 'reload_tick': start, 'output_tick': start + 8, 'pos': list(map(int, machine[1:4])),
            'products': [{'id': r[2], 'metadata': int(r[3]), 'count': int(r[4]), 'name': None if r[5] == '-' else r[5],
                          'repair_cost': int(r[7]), 'repair_tag_id': int(r[8])} for r in rows[12:15]],
            'matches': {label: flag == '1' for _, label, flag in rows[16:22]}, 'shutdown_saves': int(close[1])}


def verify_receipt(path, port, probe, wrapped=False):
    require(HEX.fullmatch(port) and HEX.fullmatch(probe), 'Use independent lowercase SHA-256 pins')
    proof = json.loads(path.read_bytes())
    require(proof['schema'] == SCHEMA and proof['release'] == 'r76' and proof['minecraft'] == '1.12.2'
            and proof['forge'] == '1.12.2-14.23.5.2859' and proof['ffd'] == '1.7.1:9983436'
            and proof['sha256']['installer'] == OFFICIAL_FORGE and proof['sha256']['ffd_jar'] == OFFICIAL_FFD
            and proof['sha256']['port_jar'] == port and proof['sha256']['probe_jar'] == probe,
            'Wrong receipt or frozen Forge/FFD/production/probe pins')
    if wrapped or 'recipe_fixture_sha256' in proof:
        require(proof.get('recipe_fixture_sha256') == sha256(fixture_bytes(wrapped)).hexdigest(),
                'Wrong or missing saved recipe fixture SHA-256')
    run = proof['run_id']
    require(proof['error'] is None and proof['passed'] is True and proof['launch_attempted'] is True
            and proof['child_exit_confirmed'] is True and type(proof['exit_code']) is int and proof['exit_code'] == 0
            and proof['world_saved'] is True and proof['verdict'] == 'COMPLETE\t' + run,
            'No clean native execution and saved world')
    saves = proof['save_sha256']
    require(len(saves) == 2 and 'level.dat' in saves and any(re.fullmatch(r'region/r\.-?\d+\.-?\d+\.mca', k) for k in saves)
            and all(HEX.fullmatch(value) for value in saves.values()), 'Missing level.dat or populated native region hashes')
    trace = path.with_name(path.stem + '-actions.tsv')
    require(proof['trace']['path'] == trace.name, 'Wrong sibling trace path')
    with trace.open('rb') as stream:
        raw = stream.read(8193)
    require(len(raw) <= 8192 and sha256(raw).hexdigest() == proof['trace']['sha256'], 'Wrong archived trace hash or size')
    require(parse_trace(raw, run) == proof['witness'], 'Archived witness does not match parsed native trace')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('receipt', type=Path)
    cli.add_argument('--port-sha256', required=True)
    cli.add_argument('--probe-sha256', required=True)
    cli.add_argument('--wrapped-fixture', action='store_true')
    args = cli.parse_args()
    try:
        verify_receipt(args.receipt, args.port_sha256, args.probe_sha256, args.wrapped_fixture)
    except (ValueError, OSError, KeyError, TypeError, AttributeError) as error:
        cli.exit(1, f'FAIL_REPLAY: {error}\n')
    print('PASS_REPLAY R76 centrifuge components')


if __name__ == '__main__':
    main()
