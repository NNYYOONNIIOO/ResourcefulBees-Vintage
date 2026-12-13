"""Release SRG archive and ordered vanilla-workbench evidence contract."""
import re
from zipfile import ZipFile

SCHEMA = 'rb-centrifuge-crafting-v1'
WORLD = 'rb112-centrifuge-crafting'
ACTIONS = 'centrifuge-crafting-actions.tsv'
RESULT = 'centrifuge-crafting-result.txt'
MARKER = '.rb-centrifuge-crafting'
PROBE = 'local/rb112/centrifugecraft/CentrifugeCraftProbe'
ARTIFACT = 'rb-centrifuge-crafting-probe.jar'
OUT = 'resourcefulbees:centrifuge'
BASIC = 'resourcefulbees:crafting/basic_centrifuge'
IRON = 'minecraft:iron_ingot'
FFD = 'farmers_future_delight:honeycomb'
COAL = 'resourcefulbees:coal_honeycomb'
MACHINE = 'resourcefulbees:waxed_machine_block'
SLAB = 'resourcefulbees:waxed_slab'
BLOCK = 'farmers_future_delight:honeycomb_block'
REDSTONE = 'minecraft:redstone_block'
EMPTY_GRID = ','.join(['-'] * 9)
CASES = (
    ('missing_iron', '-', ('-', FFD, IRON, IRON, MACHINE, IRON, SLAB, SLAB, SLAB)),
    ('ffd_comb', BASIC, (IRON, FFD, IRON, IRON, MACHINE, IRON, SLAB, SLAB, SLAB)),
    ('rb_coal_comb', BASIC, (IRON, COAL, IRON, IRON, MACHINE, IRON, SLAB, SLAB, SLAB)),
    ('classic', OUT, (MACHINE, BLOCK, MACHINE, BLOCK, REDSTONE, BLOCK, MACHINE, BLOCK, MACHINE)),
)


def verify_sidecar(path):
    pins = (b'func_71371_a', b'func_187098_a', b'func_192413_b', b'func_193055_i',
            b'func_75215_d', b'func_71263_m', b'ItemCraftedEvent', SCHEMA.encode('ascii'))
    with ZipFile(path) as jar:
        names = jar.namelist()
        if len(names) != len(set(names)) or any(not (
            name == 'META-INF/MANIFEST.MF' or re.fullmatch(re.escape(PROBE) + r'(?:\$[a-zA-Z0-9_$]+)?\.class', name)
        ) for name in names):
            raise ValueError('Expected sidecar classes only, without duplicate ZIP paths')
        for name in names:
            if name.endswith('.class'):
                raw = jar.read(name)
                if raw[:4] != b'\xca\xfe\xba\xbe' or raw[6:8] != b'\x004':
                    raise ValueError(f'Not Java 8 bytecode: {name}')
        code = jar.read(PROBE + '.class')
        if not all(token in code for token in pins):
            raise ValueError('Not a stock SRG workbench probe (use the remapped output)')


def _positive(text, maximum):
    if not re.fullmatch(r'[1-9][0-9]{0,18}', text) or int(text) > maximum:
        raise ValueError('Invalid window, tick or save count')
    return int(text)


def parse_trace(raw, run_id):
    rows = raw.decode('ascii').split('\n')
    if not re.fullmatch(r'[a-f0-9]{32}', run_id) or len(rows) != 11 or rows[-1] != '' or rows[:2] != [
        f'{SCHEMA}\t{run_id}', f'runtime\tsrg\tintegrated-local\tsurvival\t{BASIC}\t{OUT}'
    ]:
        raise ValueError('Incomplete or wrong-run stock workbench trace')
    cursor, last_tick, window = 2, 0, None
    summary = {}
    for index, (case, recipe, stacks) in enumerate(CASES):
        grid = ','.join(f'{i}*1' if i != '-' else '-' for i in stacks)
        output = OUT + '*1' if index else '-'
        fields = rows[cursor].split('\t')
        cursor += 1
        if len(fields) != 9 or fields[:2] != ['before', case] or fields[4:] != [recipe, output, output, grid, grid]:
            raise ValueError(f'Wrong workbench choice, yield or exact ingredients: {case}')
        chosen_window, tick = _positive(fields[2], 100), _positive(fields[3], 2**63 - 1)
        window = chosen_window if window is None else window
        if chosen_window != window or tick < last_tick:
            raise ValueError('Not one ordered server/workbench')
        last_tick = tick
        summary[case] = {'recipe': recipe, 'output': 1 if index else 0, 'before_tick': tick}
        if not index:
            continue
        fields = rows[cursor].split('\t')
        cursor += 1
        hotbar = ','.join([OUT + '*1'] * index + ['-'] * (3 - index))
        if len(fields) != 11 or fields[:3] != ['take', case, str(window)] or fields[4:] != [
            'window_swap', str(index - 1), str(index), hotbar, hotbar, EMPTY_GRID, EMPTY_GRID
        ]:
            raise ValueError(f'Missing exact native take, event, hotbar gain or full consumption: {case}')
        tick = _positive(fields[3], 2**63 - 1)
        if tick < last_tick:
            raise ValueError('Take preceded input/result observation')
        last_tick = tick
        summary[case].update(take_tick=tick, event=index, hotbar=index - 1, remaining=0)
    close = rows[cursor].split('\t')
    if len(close) != 4 or close[0] != 'close' or close[2:] != ['1', '1']:
        raise ValueError('Missing clean save and detach witness')
    return {'window': window, 'cases': summary, 'shutdown_saves': _positive(close[1], 1000)}
