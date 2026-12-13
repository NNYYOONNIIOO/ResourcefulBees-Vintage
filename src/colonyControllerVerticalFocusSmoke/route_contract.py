"""Cold trace contract: stock route window v2, or an explicitly legacy Overview v1 receipt."""
import re

SCHEMA = 'rb-controller-route-keyboard/v2'
LEGACY = 'rb-controller-vertical-focus/v1'
RUNTIME = 'runtime\tsrg\tintegrated-local\tsurvival\tcode-keyTyped'
ROUTE = '00000000-0000-c076-0000-000000000001'
PANEL = (136, 203, 0)  # viewport, content, initial offset in logical pixels
ROWS = ((4, 72, 20), (5, 95, 20), (6, 118, 20), (7, 141, 18), (8, 162, 18), (9, 183, 20))


def route_steps():
    yield 'first-tab', 203, 0, 0, '-'
    for tab in range(4):
        if tab:
            yield f'next-tab-{tab}', 15, tab, 0, '-'
        yield f'top-up-{tab}', 200, tab, 0, '-'
    yield 'enter-summary', 208, 12, 0, '-'
    for id_, offset in enumerate((0, 0, 2, 23, 44, 67), 4):
        yield f'detail-down-{id_}', 208, id_, offset, '-'
    yield 'bottom-down', 208, 9, 67, '-'
    yield 'detail-up', 200, 8, 67, '-'
    yield 'return-bottom', 208, 9, 67, '-'
    yield 'wrap-tab', 15, 0, 67, '-'
    yield 'wrapped-top-up', 200, 0, 67, '-'
    order = (1, 2, 3, 12, 4, 5, 6, 7, 8, 9)
    for id_ in order[:4]:
        yield f'to-picker-{id_}', 15, id_, 67, '-'
    yield 'picker-open', 28, -1, 67, 'ROUTE'
    yield 'picker-escape', 1, -1, 67, '-'
    yield 'unfocused-up', 200, -1, 67, '-'
    yield 'unfocused-down', 208, -1, 67, '-'
    yield 'tab-reacquires', 15, 0, 67, '-'
    for id_ in order:
        yield f'to-final-{id_}', 15, id_, 67, '-'


def envelope(raw, nonce, schema):
    if (type(nonce) is not str or not re.fullmatch(r'[0-9a-f]{32}', nonce) or len(raw) > 8192
            or not raw.endswith(b'\n') or b'\r' in raw):
        raise ValueError('Invalid action trace envelope')
    lines = raw.decode('ascii').split('\n')[:-1]
    if not lines or lines[0] != f'{schema}\t{nonce}':
        raise ValueError('Action trace schema or nonce does not bind this run')
    return lines


def row(*parts):
    return '\t'.join(map(str, parts))


def expect(actual, expected):
    if actual != expected:
        raise ValueError(f'Unexpected controller trace: expected {expected!r}, found {actual!r}')


def window_line(value, width, height):
    opened = value.split('\t')
    if (len(opened) != 8 or opened[0] != 'open' or not re.fullmatch(r'[1-9][0-9]?|100', opened[1])
            or opened[2:] != [str(width), str(height), '-1', '0', '0', '18']):
        raise ValueError(f'Wrong starting window: {opened}')
    return int(opened[1])


def panel_trace(lines):
    """Check measured detail rows plus every actual input and before/after state."""
    steps = tuple(route_steps())
    if len(lines) != 1 + len(ROWS) + len(steps):
        raise ValueError('Incomplete/extra route panel events')
    expect(lines[0], row('panel', *PANEL))
    for actual, shape in zip(lines[1:7], ROWS):
        expect(actual, row('row', *shape))
    visibility = {id_: (top, top + height) for id_, top, height in ROWS}
    focus, offset = 1, 0
    advances = []
    for actual, (label, key, next_focus, after, picker) in zip(lines[7:], steps):
        expect(actual, row('key', label, key, focus, next_focus, offset, after, picker))
        if next_focus in visibility:
            top, bottom = visibility[next_focus]
            if not 0 <= top - after < bottom - after <= PANEL[0]:
                raise ValueError(f'{label}: focused row is still clipped')
            if label.startswith('detail-down-') and bottom - offset > PANEL[0] and after > offset:
                advances.append(dict(focus=next_focus, from_scroll=offset, to_scroll=after,
                                     prior_row_bottom=bottom - offset, resulting_row_bottom=bottom - after))
        focus, offset = next_focus, after
    if not advances:
        raise ValueError('No direction key exposed a clipped row')
    return dict(viewport_height=PANEL[0], content_height=PANEL[1], scroll_max=PANEL[1] - PANEL[0],
                key_calls=len(steps), top_up_retained=[0, 1, 2, 3], bottom_down_retained=9,
                scroll_advances=advances, tab_wrap=[9, 0], picker_dismissed_focus=-1,
                unfocused_arrows=[-1, -1], tab_reacquired=0)


def parse_trace(raw, nonce, schema=SCHEMA):
    if schema == LEGACY:
        lines = envelope(raw, nonce, LEGACY)
        if len(lines) != 8 or lines[1] != 'runtime\tsrg\tintegrated-local\tsurvival':
            raise ValueError('Expected the archived Overview-only witness')
        window = window_line(lines[2], 512, 384)
        expect(lines[3:], ['key\tTAB\t15\t0\t0\ttrue', 'key\tUP\t200\t0\t0\ttrue',
                           'key\tDOWN\t208\t0\t0\ttrue', 'rebind\t200\t0\t0\t0\ttrue',
                           row('closed', 1, window, 'true', 'true', 18)])
        return dict(window=window, logical_size=[512, 384], default_focus=[0, 0, 0], rebound_key='UP',
                    focus_after_rebound=0, close_packets=1, closed_on_both_ends=True, restored_inventory='E')
    if schema != SCHEMA:
        raise ValueError('Unexpected receipt schema')
    lines = envelope(raw, nonce, SCHEMA)
    if len(lines) < 10:
        raise ValueError('Missing stock route events')
    expect(lines[1], RUNTIME)
    window = window_line(lines[2], 427, 240)
    expect(lines[3:7], [row('select', 15, 0, 0), row('select', 15, 1, 0), row('select', 28, 1, 1),
                        row('routes', 1, 1, 1, ROUTE)])
    details = panel_trace(lines[7:-3])
    expect(lines[-3:], [row('stable', 1, 1, 1, ROUTE, 0), row('rebind', 208, 9, 9, 67, 67, 'true'),
                        row('closed', 1, window, 'true', 'true', 18)])
    return dict(window=window, logical_size=[427, 240], input_mode='code-keyTyped', page='routes', route=ROUTE,
                details=details, rebound_key='DOWN', focus_after_rebound=9, close_packets=1,
                closed_on_both_ends=True, restored_inventory='E')
