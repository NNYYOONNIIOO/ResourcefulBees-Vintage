"""Audit the existing Forge evidence, then compare genuine 26.3 client captures if supplied.

Read-only inputs; no game, build, launch, network or automatic parity verdict.
An optional Forge continuation supplies only 06-10 and 12-13; R6 owns the other six.
Repeat --rebuild-{profile}-batch RECEIPT REVIEW for disjoint, separately pinned and
reviewed modern runs. An unreachable checkpoint is not a frame pair.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path, PureWindowsPath
import re
import sys

from PIL import Image, ImageChops

WORK = Path(__file__).resolve().parents[4] / 'work' / 'forge-validation'
FIXTURE = 'colony-controller-2192377-v1'
REFERENCE_SCHEMA = 'colony-controller-26.3-client-v1'
REBUILD_BASELINE = 'source-rebuild-26.3'
REBUILD_REVIEW_SCHEMA = 'colony-controller-source-rebuild-review-v1'
REBUILD_READY_SHA = '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c'
# Enrol exact runner receipts out of band, not labels or digests supplied by the input.
REBUILD_CAPTURE_PINS = {
    'full': {'1d47f2b2c54dfb6ca9fbdad311d57ac499639c2fe01d1122a4e36079fa2cf3bb'},     # rb26-full-r3
    'compact': {'6b8dd0d236931aa76f0879109cf8077e72640518749626fc329778b9fc64ef70'},  # rb26-compact-r1
}
# New admissions bind the runner to the one shared physical slot. Older pins keep their
# original ready-manifest slot; moving the runtime does not rewrite that ready evidence.
SHARED_REBUILD_CAPTURE_PINS = {
    'full': {
        '2dd3a13a475152bc1a95124ad5480c7a1ed64ddea3a5bedd8e6778ba5621ba97',  # rb26-r28-routes-full-r2
        '0d5a8c183423d11e21b30950381cfa7c15f03f0f33a9b08a3115664291c2dd13',  # rb26-controller-tail-full-r2
    },
    'compact': {
        '21b9db5eedcd0ce44dff348de47cfb45a0dca767a522f633d043f71a95445b7d',  # rb26-r28-routes-compact
        '25601a00e23f392aef2d6dcc6b6438a915172f222fb9867e1a56dd22e77090d1',  # rb26-controller-tail-compact-r1
    },
}
# Prevent relabelling known rebuild frames as historical, even after PNG re-encoding.
# Includes superseded full-r2; none of these are historical binary captures.
REBUILD_FRAME_RGB = frozenset('''
400c8c2b2171a914f8fa3d116635f5f5484bab4ee80cdf771a130ea55d80b718
5a34c85348ff0f2ff179e6795690a69e289cc679636c6db4be0976179e892826
8813a2be3e7f5bb4eadaa6a6b84fcaa257454c4987bcde2d1d949a0d13cdbe5d
a1d1747bcae69426e8880f6b0042c98cb0c61c465606cd9938f9c4ff8686557c
185eda8f0096f2923d07d901bd6952eeb9f2e651e8db0e75fe88b4968b627564
46a8d7152ad42ada8827718f10653d78963a8b537c7ada78b5c8511d1687f301
d11633973a23ce0e694ad8aa3a3befc399dbfe859704a44b642f6373adffbed4
a605681a592ca350c6ceeeca4f8f1ff8b53b6ae4a5da75e5de71902703601fee
d40d1dd8c45607a8eaa4d7673f2816b1c596604ade1c9ca48720860e8fec8c93
aa578300a2a5bb67d55fb2f13181860a03306ef1ae81ea6d820ddd52ba70514e
7e835f58c351f8b67484c75870161ac2d9c65ba486805215592d53fe44de26b2
989dfa95b1534c5b8f4091d1b3e316222695758dd05345cc087698fcb02d1e23
8210f1b572f4f9f6133c65d6b4f306b7ffa902e65ce56ded8056ff447559ed89
1126aaddd2b948e494c906a6bbafae1fac652a294173080b767df4477610e08b
7559795a089b6dc2509d355bade46f481c81c0d1d248a450afa2981080c0cb45
5af774f35afe5fb1b59064396b7256ff935032cb322171638145a337162e964b
6041d2fa8b60a4132bfefc1dda1ddd6d02e66e72bed39543e64ba59800de297a
442c2951b22488e75bec8a451a5f7c98b8af16f181eaa8cddb20824d7e41ffc6
9cb9d1763a9c813d4ac54b2e6c74e82a6b46a563aeaf7f86504ee5a49313414b
4afae4eaa27082c42d9c1e32b42cb4fdfffe760200a1a5936cec7dc0a4620c1d
31763850793de49e1e025b8e18b5bde065c24a52241a5328dba69e07b2f92d09
9d0b71fbbd1f0cc1f6ebc55a0e50483a8703c27db98cc1f4d3ae29d1b55f2ff0
767cada3f49533f8e65206edd463e46c580756251b3ae6fa7220b28a9bfdeeeb
4994fba87e84d905e43b7242684b3f778b60b670536e5b562e6e3f1ca3ef0720
671c566d831cce47064b2569803b7787b2d54a09007b89f10a6957cf682d568f
add3e46036e3b1ada43c8f45b181fdf329cb6137519dadf53fcf6620d853972a
78381fd512fcfd0c062ab50968fb138e210d811f7a593c3052bd26c0010f549f
ce1f0e79053bbedd504c03ca43770bf65f01ea7f63c2e3e1aa1d74d6be83accb
cf4a213b186066efb3386e1eb8fe746cabaaf96ff2276c4683ad3bc01ba7f430
bb638658ae551d019503e50d9f2db3f36d5de871cb8423489b740304b1d19b33
2f93c77c10f015ef41df41bc4f81e30f11d4dde84481a70a3d2174eb1188c7eb
d87cd9c46e3f85b4d8c713a05cf6471afeb57b16a91b0ac61c7b0ec04b39ef1c
3a3970c1b12d03b85801d0aa1e778db56cdeda150a804388100683996b4a3dfa
'''.split())
FORGE_REVIEW_SCHEMA = 'colony-controller-forge-04-review-v1'
FORGE_CAPTURE_SUFFIX = '; 04 fresh-frame pixel gate passed; fixture-only controller toast queue cleared'
# Independent roles: the reviewed R6 primary is never replaced by R29, or vice versa.
FORGE_CONTINUATION_BASE_PINS = {
    'full': '96e44b3e12028fd88914dbed9dbfac358e142a0e248bcbf48732a9a3b5168573',
    'compact': '7a63c28c70c067f85088c5e4e02fe081fdeb349578813b78ec5fba892bf3c871',
}
FORGE_CONTINUATION_PINS = {
    'full': {'ea7993003306f6c4e8574cad114d13602dfed854b9be16d634f03a94c3e853c5'},
    'compact': {'c0babe103ac642c0adc26564c3039a47d7111b534cc8f8881dbf38be1e4e766d'},
}
FORGE_TRACE_SCHEMA = 'rb-colony-controller-actions-v1'
FORGE_CONTINUATION_VERDICT = '06-10,12-13 only; live controller actions and synchronized reopen witnessed'
REBUILD_COMPLETE = 'captured_review_required'
REBUILD_PARTIAL = 'partial_capture_review_required'
UPSTREAM_VERSION = '2.0.1-alpha.1'
NEOFORGE = '26.3.0.46-beta'
FORGE = '1.12.2-14.23.5.2859'
FFD = '1.7.1'
FFD_FILE = 9983436
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
OLYMPUS_SHA = 'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e'
INSTALLER_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
SCREEN_SOURCE_SHA = '06240d62f4e6e60f8589e8d1104c60a54d8e55a535777be9303178dbfedb4f15'
SCALE = 2
PROFILES = {'full': (1024, 768), 'compact': (854, 480)}
SHOTS = tuple(name + '.png' for name in (
    '01-overview-empty', '02-routes-empty', '03-couriers-empty', '04-courier-automatic',
    '05-routes-unscrolled', '06-route-dropdown-scrolled', '07-route-actions-scrolled', '08-route-confirmation',
    '09-manual-preferred-route-dropdown', '10-courier-manual-synced', '11-upgrades-before',
    '12-upgrades-synced', '13-reopened-overview',
))
AUTO_VISIBLE = {'count': '1 / 2', 'selected': 'Courier Bee [ACTIVE]', 'scheduling': 'Automatic'}
ACTIONS = {
    'tab_slot_gate': 'Only Upgrades enables 3 upgrade and 36 inventory slots on both sides of the menu.',
    'modal_dismissal': 'An open selector captures outside wheel input; outside click dismisses without changing tab.',
    'scrollbar_input': 'Popup track click/drag scrolls and stays open; detail drag reaches the action row.',
    'stable_route_uuid': 'An open list still selects the same UUID after the server reorders snapshots.',
    'route_actions': 'Priority and toggle synchronize; opening and cancelling confirmation preserve the route; confirm deletes it.',
    'courier_preference': 'Switch to manual and select the last enabled courier route; both reach the server.',
    'upgrade_reopen': 'Place the radius item in its slot; radius 32 synchronizes and survives closing/opening the menu.',
    'arm_source_edit': 'Edit Source closes the menu and arms the server-side offhand Honey Dipper (not a completed retarget).',
}


# TSV v1 rows (step, probe action, comparison criterion, bound frame index or None).
FORGE_TRACE_ROWS = (
    (4, 'tab_slot_gate_hidden', 'tab_slot_gate', None),
    (6, 'modal_dismissal', 'modal_dismissal', None),
    (8, 'scrollbar_track_gutter', 'scrollbar_input', 5),
    (9, 'scrollbar_detail_popup_drag', 'scrollbar_input', None),
    (10, 'route_snapshot_reordered', 'stable_route_uuid', None),
    (12, 'stable_route_uuid_priority', 'stable_route_uuid', 6),
    (13, 'route_disable', 'route_actions', None),
    (14, 'route_delete_open_return', 'route_actions', 7),
    (15, 'route_delete_cancel', 'route_actions', None),
    (16, 'route_delete_confirm', 'route_actions', None),
    (18, 'courier_manual', 'courier_preference', None),
    (19, 'courier_preference_popup', 'courier_preference', 8),
    (20, 'courier_preference_sync', 'courier_preference', 9),
    (21, 'tab_slot_gate_upgrade_gesture', 'tab_slot_gate', None),
    (22, 'upgrade_sync', 'upgrade_reopen', 11),
    (24, 'arm_source_edit_dipper', 'arm_source_edit', None),
    (26, 'upgrade_reopen', 'upgrade_reopen', 12),
)
FORGE_CONTINUATION_SHOTS = frozenset(SHOTS[index] for _, _, _, index in FORGE_TRACE_ROWS if index is not None)
FORGE_TRACE_STATE = {
    'stable_route_uuid_priority': ('Route 6 UUID=00000000-0000-00c0-0000-000000000007', 'priority=6 on client/server'),
    'courier_preference_sync': ('preferred Route 5 UUID=00000000-0000-00c0-0000-000000000006', 'manual=true', 'preference, not dispatch'),
    'arm_source_edit_dipper': ('duplicate endpoint=FAIL', 'replacement=SUCCESS', 'pending=true', 'not a completed retarget'),
    'upgrade_reopen': ('radius=32', 'routes=6/8', 'couriers=1/2', 'fixture-only toast queue cleared'),
}
COMPACT_UNREACHABLE = {SHOTS[9]: 'compact_preferred_not_reached_by_mouse_or_tab'}


class EvidenceError(ValueError):
    pass


def require(condition: bool, detail: str) -> None:
    if not condition:
        raise EvidenceError(detail)


def unique_pairs(pairs):
    out = {}
    for key, value in pairs:
        require(key not in out, f'duplicate JSON key: {key}')
        out[key] = value
    return out


def decode_receipt(raw, path):
    content = json.loads(raw.decode('utf-8-sig'), object_pairs_hook=unique_pairs)
    require(isinstance(content, dict), f'{path}: expected JSON object')
    return content


def json_receipt(path):
    raw = path.read_bytes()
    return decode_receipt(raw, path), sha256(raw).hexdigest()


def hash_string(value):
    return isinstance(value, str) and re.fullmatch(r'[0-9a-f]{64}', value) is not None


def verified_bytes(path, expected):
    require(hash_string(expected), f'{path}: missing/malformed SHA-256')
    raw = path.read_bytes()
    require(sha256(raw).hexdigest() == expected, f'{path}: SHA-256 mismatch')
    return raw


def anchored_name(name):
    return isinstance(name, str) and re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_.-]*', name) is not None


def log_bytes(receipt, descriptor):
    require(isinstance(descriptor, dict) and anchored_name(descriptor.get('file')),
            f'{receipt}: log must be a file beside the receipt')
    return verified_bytes(receipt.with_name(descriptor['file']), descriptor.get('sha256'))


@dataclass
class Shot:
    path: Path
    sha: str
    rgb: Image.Image
    state: str = 'matched'
    note: str | None = None
    layout: dict | None = None

    def info(self):
        return {'path': str(self.path), 'sha256': self.sha, 'state': self.state, 'note': self.note}

    def rgb_hash(self):
        return sha256(self.rgb.tobytes()).hexdigest()


def load_shot(receipt, name, expected, display, state='matched', note=None):
    path = receipt.with_name(receipt.stem + '-screenshots') / name
    raw = verified_bytes(path, expected)
    with Image.open(BytesIO(raw), formats=['PNG']) as im:
        require(im.size == display and im.mode in ('RGB', 'RGBA') and not getattr(im, 'is_animated', False),
                f'{path}: expected native {display} single-frame RGB/RGBA PNG, got {im.size} {im.mode}')
        im.verify()
    with Image.open(BytesIO(raw), formats=['PNG']) as im:
        require(im.mode != 'RGBA' or im.getchannel('A').getextrema() == (255, 255),
                f'{path}: screenshot has non-opaque pixels')
        return Shot(path, expected, im.convert('RGB'), state, note)


def port_layout(profile):
    compact = profile == 'compact'
    shift = -64 if compact else 0
    return {
        'canvas': [85, 2, 256, 236] if compact else [128, 42, 256, 300],
        'tab_strip': [16, 25, 222, 20],
        'selector': [16, 50, 224, 42],
        'details': [16, 96, 224, 136 if compact else 174],
        'route_popup': [16, 82, 216, 100],
        'preferred_popup': [16, 103 if compact else 223, 216, 100],
        'slot_positions': (
            [[62 + 57 * i, 183 + shift] for i in range(3)]
            + [[47 + 18 * (i % 9), (216 + 18 * (i // 9) if i < 27 else 274) + shift] for i in range(36)]
        ),
    }


def forge_verdict(display):
    width, height = display
    return (f'PASS: Forge 14.23.5.2859; FFD 1.7.1; {width}x{height}; '
            'four pages and palette; modal clicks, clipping, drag and stable UUID; route toggle/priority/delete/cancel; '
            'courier scheduling and preferred route; 39 slot coordinates and upgrade synchronization; '
            'server endpoint edit and reopening')


def shared_slot_path():
    return str(WORK / 'run' / 'rb-active-instance')


def forge_runtime_evidence(receipt, obj, profile, role):
    display = PROFILES[profile]
    require(obj.get('forge') == FORGE and obj.get('ffd_version') == FFD and obj.get('ffd_file') == FFD_FILE
            and type(obj.get('ffd_file')) is int and obj.get('display') == list(display)
            and type(obj.get('gui_scale')) is int and obj['gui_scale'] == SCALE
            and obj.get('compact') is (profile == 'compact'), f'{receipt}: not the requested Forge/FFD 1.7.1 profile')
    witness = obj.get('desktop_witness')
    lines = witness.splitlines() if isinstance(witness, str) else []
    pids = [line for line in lines if line.startswith('Private child PID:')]
    require(all(obj.get(k) is True for k in ('passed', 'launch_attempted', 'child_exit_confirmed', 'world_saved'))
            and type(obj.get('exit_code')) is int and obj['exit_code'] == 0 and obj.get('error') is None
            and hash_string(obj.get('level_dat_sha256')) and len(pids) == 1
            and re.fullmatch(r'Private child PID: [1-9]\d*', pids[0])
            and [line for line in lines if line.startswith('Private child exit:')] == ['Private child exit: 0'],
            f'{receipt}: missing unique clean exit, world or {role} controller probe verdict')
    inputs = obj.get('input_sha256')
    require(isinstance(inputs, dict) and all(hash_string(v) for v in inputs.values()), f'{receipt}: missing input hashes')
    files = unique_pairs((PureWindowsPath(k).name.lower(), v) for k, v in inputs.items())
    pinned = {f'farmers-future-delight-1637097-{FFD_FILE}.jar': FFD_SHA,
              'olympus-neoforge-26.3-1.9.5.jar': OLYMPUS_SHA, 'forge-installer.jar': INSTALLER_SHA}
    require(all(files.get(k) == v for k, v in pinned.items()), f'{receipt}: pinned JAR hash mismatch')
    ports = [v for k, v in files.items() if re.fullmatch(r'resourcefulbees-1\.12\.2-.+\.jar', k)]
    require(len(ports) == 1 and 'rb-colony-gui-probe.jar' in files, f'{receipt}: missing/ambiguous port or probe identity')
    return {'port_jar_sha256': ports[0], 'probe_jar_sha256': files['rb-colony-gui-probe.jar'], 'ffd_jar_sha256': FFD_SHA}


def load_forge(receipt, profile, *, pinned_primary=False):
    obj, digest = json_receipt(receipt)
    if pinned_primary:
        require(digest == FORGE_CONTINUATION_BASE_PINS[profile],
                f'{receipt}: not the pinned {profile} R6 primary (SHA-256 {digest})')
    display = PROFILES[profile]
    identity = forge_runtime_evidence(receipt, obj, profile, 'full')
    verdict = obj.get('verdict')
    legacy_verdict = forge_verdict(display)
    has_capture_witness = verdict == legacy_verdict + FORGE_CAPTURE_SUFFIX
    require('capture_scope' not in obj and (verdict == legacy_verdict or has_capture_witness),
            f'{receipt}: missing full controller probe verdict')
    hashes = obj.get('screenshots')
    require(isinstance(hashes, dict) and set(hashes) == set(SHOTS), f'{receipt}: expected exactly 13 named captures')
    require(PureWindowsPath(str(obj.get('screenshot_directory'))).name == receipt.stem + '-screenshots',
            f'{receipt}: missing screenshot directory witness')
    shots = {name: load_shot(receipt, name, hashes[name], display) for name in SHOTS}
    return ({'path': str(receipt), 'sha256': digest, **identity,
             'probe_verdict': verdict, 'probe_reports_fresh_frame_and_fixture_toast_clear': has_capture_witness,
             'layout_basis': '2192377 source and asserted probe geometry'}, shots)


def forge_action_trace(receipt, descriptor, hashes):
    require(isinstance(descriptor, dict) and set(descriptor) == {'file', 'schema', 'sha256', 'events'}
            and descriptor['schema'] == FORGE_TRACE_SCHEMA and descriptor['file'] == receipt.stem + '-actions.tsv'
            and hash_string(descriptor['sha256']) and type(descriptor['events']) is int
            and descriptor['events'] == len(FORGE_TRACE_ROWS), f'{receipt}: invalid continuation trace descriptor')
    path = receipt.with_name(descriptor['file'])
    require(path.resolve() == receipt.parent.resolve() / path.name, f'{path}: trace must be bundle-local')
    with path.open('rb') as stream:
        raw = stream.read(8193)
    require(len(raw) <= 8192, f'{path}: invalid action trace length')
    require(sha256(raw).hexdigest() == descriptor['sha256'], f'{path}: SHA-256 mismatch')
    require(raw.endswith(b'\n'), f'{path}: invalid action trace length or terminator')
    rows = raw.decode('utf-8').split('\n')[:-1]
    require(len(rows) == len(FORGE_TRACE_ROWS) + 1 and rows[0] == FORGE_TRACE_SCHEMA,
            f'{path}: expected action trace v1 and 17 ordered actions')
    events = []
    for line, (text, (step, action, criterion, index)) in enumerate(zip(rows[1:], FORGE_TRACE_ROWS), start=2):
        fields = text.split('\t')
        frame = SHOTS[index] if index is not None else None
        require(len(fields) == 3 and fields[:2] == [str(step), action] and fields[2].isprintable() and fields[2].strip()
                and (frame is None or fields[2].startswith(f'{frame}; '))
                and all(token in fields[2] for token in FORGE_TRACE_STATE.get(action, ())),
                f'{path}: invalid action trace row {line} ({action})')
        event = {'line': line, 'step': step, 'action': action, 'criterion': criterion, 'observation': fields[2]}
        if frame is not None:
            event['frame'] = {'name': frame, 'sha256': hashes[frame]}
        events.append(event)
    return {**descriptor, 'path': str(path), 'rows': events}


def load_forge_continuation(receipt, profile):
    obj, digest = json_receipt(receipt)
    require(digest in FORGE_CONTINUATION_PINS[profile],
            f'{receipt}: not an allowlisted {profile} Forge continuation (SHA-256 {digest})')
    display = PROFILES[profile]
    identity = forge_runtime_evidence(receipt, obj, profile, 'continuation')
    verdict = (f'PASS: Forge 14.23.5.2859; FFD {FFD}; {display[0]}x{display[1]}; lang=en_us; '
               f'{FORGE_CONTINUATION_VERDICT}')
    require(obj.get('capture_scope') == 'continuation' and obj.get('language') == 'en_us'
            and obj.get('verdict') == verdict and obj.get('continuation_error') is None,
            f'{receipt}: not a continuation probe pass')
    require(obj.get('runtime') == {'path': shared_slot_path(), 'policy': 'discard_after_receipt'},
            f'{receipt}: continuation did not use the canonical shared slot')
    hashes = obj.get('screenshots')
    require(isinstance(hashes, dict) and set(hashes) == FORGE_CONTINUATION_SHOTS,
            f'{receipt}: expected exactly continuation captures 06-10, 12, 13')
    folder = receipt.with_name(receipt.stem + '-screenshots')
    parent = receipt.parent.resolve()
    require(PureWindowsPath(str(obj.get('screenshot_directory'))).name == folder.name
            and folder.resolve() == parent / folder.name and folder.is_dir(),
            f'{receipt}: continuation screenshots must be bundle-local')
    paths = list(folder.iterdir())
    require({path.name for path in paths} == set(hashes)
            and all(p.is_file() and p.resolve() == parent / folder.name / p.name for p in paths),
            f'{receipt}: expected exactly continuation captures as bundle-local PNG files')
    trace = forge_action_trace(receipt, obj.get('action_trace'), hashes)
    shots = {name: load_shot(receipt, name, hashes[name], display) for name in SHOTS if name in hashes}
    require(sample_panel(shots[SHOTS[12]], port_layout(profile)['canvas']) == '#20242c',
            f'{receipt}: 13 does not show the reopened overview controller panel')
    require(len({s.rgb_hash() for s in shots.values()}) == len(shots),
            f'{receipt}: continuation checkpoints repeat the same decoded RGB')
    return ({'path': str(receipt), 'sha256': digest, **identity, 'capture_scope': 'continuation',
             'runtime_slot': obj['runtime']['path'], 'probe_verdict': verdict, 'action_trace': trace}, shots)


def int_tuple(value, length):
    return (isinstance(value, list) and len(value) == length
            and all(type(n) is int and -4096 <= n <= 4096 for n in value))


def rect(value):
    return int_tuple(value, 4) and value[2] > 0 and value[3] > 0


def valid_note(value):
    return isinstance(value, str) and bool(value.strip())


def validate_layout(receipt, profile, layout):
    require(isinstance(layout, dict) and set(layout) <= set(port_layout(profile)) and rect(layout.get('canvas'))
            and visible_canvas(layout['canvas'], PROFILES[profile]) is not None, f'{receipt}: invalid reference canvas/layout')
    for key, value in layout.items():
        require((isinstance(value, list) and len(value) <= 64 and all(int_tuple(v, 2) for v in value))
                if key == 'slot_positions' else rect(value), f'{receipt}: invalid {key} geometry')


def verify_reference_frames(receipt, shots, forge_shots, historical=False):
    seen_raw = {s.sha for s in forge_shots.values()}
    seen_rgb = {s.rgb_hash() for s in forge_shots.values()}
    matched_rgb = {}
    for name, shot in shots.items():
        rgb_hash = shot.rgb_hash()
        require(shot.sha not in seen_raw and rgb_hash not in seen_rgb,
                f'{receipt}: {name} is a Forge capture relabelled as 26.3 (raw or decoded RGB)')
        require(not historical or rgb_hash not in REBUILD_FRAME_RGB,
                f'{receipt}: {name} is a known source-rebuild frame, not historical evidence')
        if shot.state == 'matched':
            require(rgb_hash not in matched_rgb,
                    f'{receipt}: matched checkpoints {matched_rgb.get(rgb_hash)} and {name} repeat the same decoded RGB')
            matched_rgb[rgb_hash] = name


def load_reference(receipt, profile, forge_shots):
    obj, digest = json_receipt(receipt)
    display = PROFILES[profile]
    expected = {'schema': REFERENCE_SCHEMA, 'capture': 'minecraft-client', 'fixture': FIXTURE,
                'minecraft': '26.3', 'neoforge': NEOFORGE, 'resourcefulbees': UPSTREAM_VERSION,
                'screen_source_sha256': SCREEN_SOURCE_SHA, 'olympus_sha256': OLYMPUS_SHA,
                'profile': profile, 'display': list(display), 'gui_scale': SCALE, 'language': 'en_us'}
    require(all(obj.get(k) == val for k, val in expected.items()), f'{receipt}: wrong upstream identity or capture profile')
    require(not {'baseline', 'preflight_sha256', 'runner_sha256', 'files_sha256'} & obj.keys(),
            f'{receipt}: rebuild provenance is not historical; use the separate --rebuild inputs')
    run_log = log_bytes(receipt, obj.get('client_log')).lower()
    require(all(token.lower().encode('ascii') in run_log for token in ('Render thread', NEOFORGE, UPSTREAM_VERSION)),
            f'{receipt}: client log does not identify a render thread and the pinned loader/mod versions')
    layout = obj.get('layout')
    validate_layout(receipt, profile, layout)
    raw = obj.get('screenshots')
    unavailable = obj.get('unavailable', {})
    require(isinstance(raw, dict) and raw and isinstance(unavailable, dict) and set(raw) <= set(SHOTS)
            and set(unavailable) <= set(SHOTS) and not (set(raw) & set(unavailable))
            and all(valid_note(note) for note in unavailable.values()), f'{receipt}: invalid screenshot coverage')
    shots = {}
    for name, meta in raw.items():
        require(isinstance(meta, dict) and meta.get('state') in ('matched', 'different') and valid_note(meta.get('note')),
                f'{receipt}: {name} needs an observed checkpoint/state note')
        shots[name] = load_shot(receipt, name, meta.get('sha256'), display, meta['state'], meta['note'])
    verify_reference_frames(receipt, shots, forge_shots, historical=True)
    actions = obj.get('interactions', {})
    require(isinstance(actions, dict) and set(actions) <= set(ACTIONS), f'{receipt}: unknown interaction key')
    descriptor = obj.get('interaction_log')
    if actions or descriptor is not None:
        action_bytes = log_bytes(receipt, descriptor)
        require(descriptor['file'].lower() != obj['client_log']['file'].lower()
                and descriptor['sha256'] != obj['client_log']['sha256'],
                f'{receipt}: interaction log must be distinct from the client identity log')
        lines = action_bytes.decode('utf-8-sig', errors='replace').splitlines()
        spans = []
        for key, entry in actions.items():
            require(isinstance(entry, dict) and type(entry.get('matches')) is bool and valid_note(entry.get('note')),
                    f'{receipt}: {key} needs an observed boolean result and note')
            span = entry.get('lines')
            require(isinstance(span, list) and len(span) == 2 and all(type(n) is int for n in span)
                    and 1 <= span[0] <= span[1] <= len(lines)
                    and any(line.strip() for line in lines[span[0] - 1:span[1]]),
                    f'{receipt}: {key} has no nonblank trace in the checked interaction log')
            require(all(span[1] < start or span[0] > end for start, end in spans),
                    f'{receipt}: {key} reuses another interaction trace range')
            spans.append(span)
    return ({'path': str(receipt), 'sha256': digest, 'client_log': obj['client_log'],
             'interaction_log': descriptor, 'layout_basis': '26.3 capture observations supplied by operator'},
            shots, layout, unavailable, actions)


def verify_rebuild_preflight(path, preflight, ready, ready_size, profile, scenes, expected_slot):
    expected = {
        'baseline': REBUILD_BASELINE, 'status': 'inputs_verified_not_launched', 'capture': 'not_run', 'blockers': {},
        'minecraft': '26.3', 'neoforge': NEOFORGE, 'resourcefulbees': UPSTREAM_VERSION,
        'profile': profile, 'display': list(PROFILES[profile]), 'scenes': scenes,
        'build': ready['build'], 'canonical_slot': expected_slot,
    }
    require(all(preflight.get(k) == v for k, v in expected.items()), f'{path}: wrong preflight identity/profile/slot')
    verified = preflight.get('verified')
    require(isinstance(verified, dict), f'{path}: missing preflight verification')
    link = verified.get('source_rebuild_ready')
    require(isinstance(link, dict) and link.get('sha256') == REBUILD_READY_SHA and link.get('size') == ready_size,
            f'{path}: preflight is not bound to the pinned ready manifest')
    checks = {
        'mojang_version_json': ready['mojang_metadata'], 'mojang_client_jar': ready['official_client'],
        'java_25': ready['java'], 'assets': ready['assets'], 'exploded_source_sets': ready['source_set_files_matching_rb_jar'],
        'client_classpath_paths': ready['classpath'], 'effective_jar_classpath': ready['classpath_audit'],
        'patched_client_classes': ['net.minecraft.client.main.Main', 'net.minecraft.client.Minecraft'],
        'client_startup': {'main': ready['launcher_contract']['client_main'], 'assets_root': ready['asset_root'],
                           'asset_index': PureWindowsPath(ready['assets']['path']).stem},
        'client_vm': {'auxiliary_sha256': {v['path']: v['sha256'] for v in ready['auxiliary_vm_files']}},
    }
    for key, value in checks.items():
        require(verified.get(key) == value, f'{path}: {key} differs from the pinned ready manifest')
    artifact_keys = {f'resourcefulbees-{UPSTREAM_VERSION}.jar': 'fixed_rb_jar',
                     f'minecraft-patched-{NEOFORGE}.jar': 'patched_dev_jar'}
    jars = {name: item['sha256'] for name, item in ready['universal_jei_olympus'].items()}
    args = {}
    for item in ready['rb_and_moddev_artifacts']:
        name = PureWindowsPath(item['path']).name
        key = artifact_keys.get(name, name)
        hit = verified.get(key)
        require(isinstance(hit, dict) and hit.get('path') == item['path'] and hit.get('size') == item['bytes']
                and hit.get('sha256') == item['sha256'], f'{path}: {key} differs from the pinned ready manifest')
        (jars if name in artifact_keys else args)[name] = item['sha256']
    pins = preflight.get('required_pins')
    require(isinstance(pins, dict) and pins.get('fixed_jars_sha256') == jars
            and pins.get('rebuild_moddev_args_sha256') == args
            and pins.get('official_mojang_client_sha1') == ready['official_client']['sha1']
            and pins.get('asset_index_official_sha1') == ready['assets']['sha1']
            and pins.get('rebuild_log_config_sha256') == ready['auxiliary_vm_files'][0]['sha256'],
            f'{path}: preflight pins differ from the pinned ready manifest')
    return verified['patched_dev_jar']['sha256']


def rebuild_review(path, digest, raw):
    if path is None:
        return None, {}
    obj, review_sha = json_receipt(path)
    entries = obj.get('screenshots')
    require(set(obj) == {'schema', 'receipt_sha256', 'reviewer', 'screenshots'}
            and obj['schema'] == REBUILD_REVIEW_SCHEMA and obj['receipt_sha256'] == digest
            and valid_note(obj['reviewer']) and isinstance(entries, dict) and entries and set(entries) <= set(raw),
            f'{path}: review must bind the exact rebuild receipt and only its captured frames')
    for name, entry in entries.items():
        require(isinstance(entry, dict) and set(entry) == {'sha256', 'state', 'note'}
                and entry['sha256'] == raw[name]['sha256'] and entry['state'] in ('matched', 'different')
                and valid_note(entry['note']), f'{path}: {name} review needs the original PNG hash, state and note')
    return {'path': str(path), 'sha256': review_sha, 'reviewer': obj['reviewer']}, entries


def compact_preferred_witness(entry_path, entry):
    actions = entry.get('nativeActions')
    continuation = actions.get('continuation') if isinstance(actions, dict) else None
    attempt = continuation.get('preferredInput') if isinstance(continuation, dict) else None
    require(isinstance(attempt, dict), f'{entry_path}: missing native preferred-input witness')
    bounds, focus = attempt.get('targetVisibleBounds'), attempt.get('tabFocusIndexes')
    require(attempt.get('method') == 'not_reached' and attempt.get('mouseClippedEvenAtMaxScroll') is True
            and int_tuple(bounds, 4) and bounds[2] > 0 and bounds[3] == 0
            and isinstance(focus, list) and len(focus) == 5 and all(type(i) is int and -1 <= i < 4 for i in focus),
            f'{entry_path}: invalid native preferred-input witness (mouse clipping and attempted keyboard focus required)')
    return {key: attempt[key] for key in ('method', 'mouseClippedEvenAtMaxScroll', 'targetVisibleBounds', 'tabFocusIndexes')}


def load_rebuild(receipt, ready_path, review_path, profile, forge_shots):
    receipt_bytes = receipt.read_bytes()
    digest = sha256(receipt_bytes).hexdigest()
    shared_slot = digest in SHARED_REBUILD_CAPTURE_PINS[profile]
    require(receipt.name == 'receipt.json' and (shared_slot or digest in REBUILD_CAPTURE_PINS[profile]),
            f'{receipt}: not an allowlisted {profile} source-rebuild receipt (SHA-256 {digest})')
    obj = decode_receipt(receipt_bytes, receipt)
    status = obj.get('capture_status', REBUILD_COMPLETE)
    native_unavailable = obj.get('native_unavailable', {})
    partial = (shared_slot and profile == 'compact' and status == REBUILD_PARTIAL
               and obj.get('passed') is False and native_unavailable == COMPACT_UNREACHABLE)
    complete = status == REBUILD_COMPLETE and obj.get('passed') is True and native_unavailable == {}
    require(obj.get('baseline') == REBUILD_BASELINE and obj.get('profile') == profile
            and (partial or complete) and all(obj.get(k) is True for k in ('launch_attempted', 'child_exit_confirmed'))
            and type(obj.get('exit_code')) is int and obj['exit_code'] == 0 and obj.get('error') is None
            and obj.get('slot_policy') == 'discard_after_receipt'
            and all(hash_string(obj.get(k)) for k in ('runner_sha256', 'probe_sha256')),
            f'{receipt}: not a successful, confirmed source-rebuild client capture')
    scene_names = {name[:2]: name for name in SHOTS}
    scenes = obj.get('scenes')
    require(isinstance(scenes, list) and scenes and all(isinstance(s, str) and s in scene_names for s in scenes)
            and len(set(scenes)) == len(scenes), f'{receipt}: invalid capture scene IDs')
    requested = [scene_names[s] for s in scenes]
    require(native_unavailable.keys() <= set(requested), f'{receipt}: unreachable scene was not requested')
    wanted = [name for name in requested if name not in native_unavailable]
    ready_bytes = verified_bytes(ready_path, REBUILD_READY_SHA)
    ready = decode_receipt(ready_bytes, ready_path)
    expected_slot = shared_slot_path() if shared_slot else ready['expected_slot']
    require(ready.get('baseline') == REBUILD_BASELINE and ready.get('status') == 'inputs_verified_not_launched'
            and obj.get('runtime') == expected_slot, f'{receipt}: wrong ready manifest or launch slot')
    pre_path = receipt.with_name('preflight.json')
    pre = decode_receipt(verified_bytes(pre_path, obj.get('preflight_sha256')), pre_path)
    patched = verify_rebuild_preflight(pre_path, pre, ready, len(ready_bytes), profile, scenes, expected_slot)
    require(patched != ready['historical_patched_sha256'], f'{receipt}: rebuild cannot stand in for the historical patched JAR')

    # Never open absolute paths reported by the producer: all evidence is bundle-local.
    files = obj.get('files_sha256')
    logs = {'build.log', 'desktop.txt', 'client.log', 'controller-entry.json'}
    pics = {name: f'receipt-screenshots/{name}' for name in wanted}
    required = logs | set(pics.values())
    require(isinstance(files, dict) and required <= files.keys() <= required | {'latest.log'},
            f'{receipt}: incomplete or unexpected capture file ledger')
    if partial:
        absent = receipt.with_name('receipt-screenshots') / SHOTS[9]
        require(not absent.exists() and not absent.is_symlink(),
                f'{receipt}: the unreachable checkpoint cannot have an original PNG')
    checked = {name: verified_bytes(receipt.with_name(name), files[name]) for name in files.keys() - set(pics.values())}
    witness = checked['desktop.txt'].decode('utf-8-sig').splitlines()
    require(sum(bool(re.fullmatch(r'Private child PID: [1-9]\d*', line)) for line in witness) == 1
            and sum(line.startswith('Private child PID:') for line in witness) == 1
            and [line for line in witness if line.startswith('Private child exit:')] == ['Private child exit: 0'],
            f'{receipt}: missing unique clean private client exit')
    entry_path = receipt.with_name('controller-entry.json')
    entry = decode_receipt(checked[entry_path.name], entry_path)
    display = PROFILES[profile]
    versions = {'jei': '31.9.0.56', 'minecraft': '26.3', 'neoforge': NEOFORGE,
                'olympus': '1.9.5', 'resourcefulbees': UPSTREAM_VERSION}
    values = {'scope': 'Controller native capture, review required', 'status': status,
              'profile': profile, 'requested': requested, 'versions': versions, 'java': ready['java']['runtime_version'],
              'screen': 'com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen',
              'framebuffer': list(display), 'gui': [display[0] // SCALE, display[1] // SCALE, SCALE], 'language': 'en_us'}
    require(all(entry.get(k) == v for k, v in values.items()), f'{entry_path}: wrong client identity or capture profile')
    raw, unavailable = entry.get('screenshots'), entry.get('unavailable')
    require(isinstance(raw, dict) and set(raw) == set(wanted) and isinstance(unavailable, dict)
            and set(unavailable) == set(SHOTS) - set(wanted) and all(valid_note(note) for note in unavailable.values())
            and entry.get('nativeUnavailable', {}) == native_unavailable and entry.get('error') is None
            and all(unavailable.get(name) == value for name, value in native_unavailable.items()),
            f'{entry_path}: fixture coverage does not account for all controller checkpoints')
    unreachable_data = {SHOTS[9]: {'reason': native_unavailable[SHOTS[9]], 'input': compact_preferred_witness(entry_path, entry),
                                   'fixture_file': entry_path.name, 'fixture_sha256': files[entry_path.name]}} if partial else {}
    log = checked['client.log'].decode('utf-8-sig', errors='replace').splitlines()
    loaded = '{' + ', '.join(f'{k}={v}' for k, v in versions.items()) + '}'
    prefix = 'RB26CONTROLLER [Render thread] '
    stamp, suffix = prefix + 'captured ', ' after native snapshot and label checks'
    logged_shots = {line.removeprefix(stamp).removesuffix(suffix) for line in log if line.startswith(stamp) and line.endswith(suffix)}
    require(prefix + f'loaded {loaded}, profile {profile}, scenes [{", ".join(scenes)}]' in log and logged_shots == set(wanted),
            f'{receipt}: client log does not witness the requested native captures')
    layouts = {}
    for name, meta in raw.items():
        require(isinstance(meta, dict) and meta.get('sha256') == files[pics[name]],
                f'{entry_path}: {name} fixture hash differs from the runner ledger')
        frame_layout = meta.get('layout')
        validate_layout(entry_path, profile, frame_layout)
        layouts[name] = frame_layout
    # The comparer uses a single canvas per profile; retain only geometry common to all captures.
    layout = common_layout(layouts.values())
    require(not wanted or 'canvas' in layout, f'{entry_path}: frames do not share one reference canvas')
    review, notes = rebuild_review(review_path, digest, raw)
    shots = {name: load_shot(receipt, name, raw[name]['sha256'], display,
                             notes.get(name, {}).get('state', 'unreviewed'), notes.get(name, {}).get('note'))
             for name in wanted}
    for name, shot in shots.items():
        shot.layout = layouts[name]
    verify_reference_frames(receipt, shots, forge_shots)
    return ({'path': str(receipt), 'sha256': digest, 'baseline': REBUILD_BASELINE,
              'capture_status': status, 'requested_checkpoints': requested, 'native_unreachable': unreachable_data,
             'ready': {'path': str(ready_path), 'sha256': REBUILD_READY_SHA}, 'preflight_sha256': obj['preflight_sha256'],
             'patched_jar_sha256': patched, 'historical_patched_jar_sha256': ready['historical_patched_sha256'],
             'runner_sha256': obj['runner_sha256'], 'probe_jar_sha256': obj['probe_sha256'],
              'runtime_slot': expected_slot,
             'client_log': {'file': 'client.log', 'sha256': files['client.log']}, 'visual_review': review,
             'layout_basis': 'common native fixture geometry from the pinned rebuild capture'},
            shots, layout, unavailable, {})


def common_layout(layouts):
    layouts = tuple(layouts)
    return {key: value for key, value in layouts[0].items()
            if all(other.get(key) == value for other in layouts)} if layouts else {}


def frame_source(evidence, role, review=None):
    source = {'role': role, 'receipt_path': evidence['path'], 'receipt_sha256': evidence['sha256']}
    if review is not None:
        source.update(review_path=review['path'], review_sha256=review['sha256'])
    return source


def load_rebuild_batches(batches, ready_path, profile, forge_shots):
    captures, batch_layouts = [], []
    digests, requested = set(), set()
    seen, unavailable, sources, unreachable = {}, {}, {}, {}
    for receipt, visual in batches:
        info, shots, layout, missing, _ = load_rebuild(receipt, ready_path, visual, profile, forge_shots)
        digest = info['sha256']
        require(digest not in digests, f'{receipt}: repeated rebuild receipt')
        digests.add(digest)
        batch_scenes = set(info['requested_checkpoints'])
        overlap = batch_scenes & requested
        require(not overlap, f'{receipt}: overlapping rebuild scene(s): {", ".join(sorted(overlap))}')
        requested.update(batch_scenes)
        captures.append(info)
        if layout:
            batch_layouts.append(layout)
        seen.update(shots)
        unavailable.update(missing)
        for name, shot in shots.items():
            sources[name] = frame_source(info, REBUILD_BASELINE, info['visual_review'] if shot.state != 'unreviewed' else None)
        for name, witness in info['native_unreachable'].items():
            unreachable[name] = {**witness, 'source': frame_source(info, REBUILD_BASELINE)}

    if len(captures) == 1:
        return captures[0], seen, batch_layouts[0] if batch_layouts else {}, unavailable, sources, unreachable

    # A batch saying "not selected" cannot erase another batch's capture or measured blocker.
    unavailable = {name: 'Scene was not selected in any supplied source-rebuild batch.' for name in SHOTS if name not in requested}
    unavailable.update({name: witness['reason'] for name, witness in unreachable.items()})
    verify_reference_frames(ready_path, seen, forge_shots)
    layout = common_layout(batch_layouts)
    require(not seen or 'canvas' in layout, f'{profile}: source-rebuild batches do not share a reference canvas')
    first = captures[0]
    return ({'baseline': REBUILD_BASELINE, 'ready': first['ready'], 'patched_jar_sha256': first['patched_jar_sha256'],
             'historical_patched_jar_sha256': first['historical_patched_jar_sha256'], 'capture_batches': captures,
             'layout_basis': 'common native geometry across independent source-rebuild batches'},
            seen, layout, unavailable, sources, unreachable)


def intersect(a, b):
    l, t, r, d = max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])
    return (l, t, r, d) if r > l and d > t else None


def visible_canvas(canvas, display):
    """Visible half-open bounds in raw pixels measured from the declared canvas origin."""
    x, y, w, h = (n * SCALE for n in canvas)
    return intersect((0, 0, w, h), (-x, -y, display[0] - x, display[1] - y))


def crop(im, canvas, box):
    x, y = canvas[0] * SCALE, canvas[1] * SCALE
    l, t, r, b = box
    return im.crop((l + x, t + y, r + x, b + y))


def sample_panel(shot, canvas):
    x, y = ((n + 4) * SCALE for n in canvas[:2])
    rgb = shot.rgb.getpixel((x, y)) if 0 <= x < shot.rgb.width and 0 <= y < shot.rgb.height else None
    return '#%02x%02x%02x' % rgb if rgb is not None else None


def region_canvas(canvas, region):
    x, y, w, h = region
    return [canvas[0] + x, canvas[1] + y, w, h]


def forge_auto_review(path, forge, shot):
    obj, digest = json_receipt(path)
    require(obj.get('schema') == FORGE_REVIEW_SCHEMA and obj.get('receipt_sha256') == forge['sha256']
            and obj.get('screenshot_sha256') == shot.sha and obj.get('visible') == AUTO_VISIBLE
            and valid_note(obj.get('reviewer')) and valid_note(obj.get('note')),
            f'{path}: 04 visual review must name the reviewer, visible state and both exact evidence hashes')
    return {'path': str(path), 'sha256': digest, 'reviewer': obj['reviewer'],
            'visible': obj['visible'], 'note': obj['note']}


def forge_checkpoint_gaps(shots, layout, display, review):
    # The menu can be synchronized while the framebuffer remains old. Only compare the two courier
    # content regions; a pixel change (including mouse/overlay) is not positive evidence of state.
    empty, automatic = (shots[SHOTS[i]].rgb for i in (2, 3))
    for key in ('selector', 'details'):
        area = region_canvas(layout['canvas'], layout[key])
        box = visible_canvas(area, display)
        if ImageChops.difference(crop(empty, area, box), crop(automatic, area, box)).getbbox() is not None:
            break
    else:
        require(review is None, 'Forge 04 review contradicts the byte-identical empty courier selector and details')
        return {SHOTS[3]: 'Courier selector and details are pixel-identical to the empty Couriers capture (03). '
                          'The named 04 capture cannot witness the rendered automatic courier.'}
    if review is None:
        return {SHOTS[3]: 'A pixel change alone does not prove the rendered automatic courier; '
                          'the 04 capture requires an explicit visual review bound to its receipt and PNG.'}
    return {}


def pixel_diff(a, b, a_canvas, b_canvas, box):
    if box is None:
        return None
    dr, dg, db = ImageChops.difference(crop(a.rgb, a_canvas, box), crop(b.rgb, b_canvas, box)).split()
    changes = ImageChops.lighter(dr, ImageChops.lighter(dg, db))
    l, t, r, d = box
    total = (r - l) * (d - t)
    changed = total - changes.histogram()[0]
    bbox = changes.getbbox()
    return {'overlap_local_px': box, 'overlap_pixel_count': total, 'changed_pixel_count': changed,
            'changed_pixel_fraction': changed / total, 'max_channel_delta': changes.getextrema()[1],
            'changed_bbox_local_px': (bbox[0] + l, bbox[1] + t, bbox[2] + l, bbox[3] + t) if bbox else None}


def profile_report(profile, forge_path, reference_path, forge_review_path=None, *,
                   forge_continuation_path=None, rebuild_path=None, ready_path=None, rebuild_review_path=None,
                   rebuild_batches=()):
    batches = ([(rebuild_path, rebuild_review_path)] if rebuild_path is not None else []) + list(rebuild_batches)
    require(not batches or (reference_path is None and ready_path is not None),
            f'{profile}: select either a historical reference or a rebuild with its ready manifest')
    require(rebuild_review_path is None or rebuild_path is not None, f'{profile}: rebuild review needs its capture receipt')
    forge, primary_shots = load_forge(forge_path, profile, pinned_primary=forge_continuation_path is not None)
    forge_shots, forge_guard_shots = primary_shots, primary_shots
    sources = {name: frame_source(forge, 'forge_primary') for name in primary_shots}
    traced = {}
    if forge_continuation_path is not None:
        supplemental, extra_shots = load_forge_continuation(forge_continuation_path, profile)
        retained_rgb = {shot.rgb_hash() for name, shot in primary_shots.items() if name not in extra_shots}
        require(all(shot.rgb_hash() not in retained_rgb for shot in extra_shots.values()),
                f'{forge_continuation_path}: continuation repeats decoded pixels of a different R6 checkpoint')
        forge_shots = {**primary_shots, **extra_shots}
        # Anti-relabel also covers the unused R6 images; they are never selected for this comparison.
        forge_guard_shots = {**primary_shots, **{f'continuation:{name}': shot for name, shot in extra_shots.items()}}
        trace = supplemental['action_trace']
        forge['continuation'] = supplemental
        for name in extra_shots:
            sources[name] = {**frame_source(supplemental, 'forge_continuation'),
                             'action_trace_sha256': trace['sha256'],
                             'action_trace_line': next(row['line'] for row in trace['rows'] if row.get('frame', {}).get('name') == name)}
        traced = {key: {'source': 'verified_continuation_action_trace', 'receipt_sha256': supplemental['sha256'],
                        'trace_sha256': trace['sha256'], 'events': [r for r in trace['rows'] if r['criterion'] == key]}
                  for key in ACTIONS}

    ports = port_layout(profile)
    ref, other, layout, unavailable, actions, ref_sources, unreachable = (None, {}, {}, {}, {}, {}, {})
    if batches:
        ref, other, layout, unavailable, ref_sources, unreachable = load_rebuild_batches(batches, ready_path, profile, forge_guard_shots)
    elif reference_path is not None:
        ref, other, layout, unavailable, actions = load_reference(reference_path, profile, forge_guard_shots)
        ref_sources = {name: frame_source(ref, 'historical-26.3') for name in other}
    a_canvas = ports['canvas']
    b_canvas = layout.get('canvas')
    dim = PROFILES[profile]
    review = forge_auto_review(forge_review_path, forge, forge_shots[SHOTS[3]]) if forge_review_path else None
    forge_gaps = forge_checkpoint_gaps(forge_shots, ports, dim, review)
    if sample_panel(forge_shots[SHOTS[12]], a_canvas) != '#20242c':
        forge_gaps[SHOTS[12]] = 'The expected reopened controller panel is absent. A named 13 file is not sufficient.'
    visible_a = visible_canvas(a_canvas, dim)
    visible_b = visible_canvas(b_canvas, dim) if b_canvas else None
    overlap = intersect(visible_a, visible_b) if visible_b else None
    changes = {}
    for key, value in ports.items():
        reference = layout.get(key)
        changes[key] = {'forge': value, 'reference': reference,
                        'comparison': 'unobserved' if reference is None else 'same' if reference == value else 'different'}
    actions_report = {key: {'criterion': criterion, 'forge': traced.get(key, 'asserted_by_aggregate_probe_verdict'),
                            'reference': actions.get(key), 'comparison': (
                                'unobserved' if key not in actions else 'operator_reports_same' if actions[key]['matches']
                                else 'operator_reports_difference')}
                      for key, criterion in ACTIONS.items()}
    if forge_continuation_path is not None:
        actions_report['modal_dismissal']['criterion'] = (
            'Check outside-wheel consumption and outside-click dismissal separately; the trace describes the pinned Forge run only.')
    if SHOTS[9] in unreachable:
        actions_report['courier_preference'].update(reference=unreachable[SHOTS[9]], comparison='reference_native_unreachable')
    frames = {}
    for name, shot in forge_shots.items():
        entry = {'forge': {**shot.info(), 'source': sources[name]}, 'forge_panel_sample': sample_panel(shot, a_canvas),
                 'status': 'reference_unavailable' if name in unavailable else 'reference_not_supplied'}
        entry['forge']['state'] = 'named_probe_checkpoint'
        if name == SHOTS[3] and review is not None:
            entry['forge']['state'] = 'operator_reviewed_render_state'
            entry['forge']['visual_review'] = review
        if name in unavailable:
            entry['note'] = unavailable[name]
        if name in unreachable:
            entry.update(status='reference_native_unreachable', reference_unreachable=unreachable[name])
        if name in other:
            ref_shot = other[name]
            checkpoint_layout = ref_shot.layout if ref_shot.layout is not None else layout
            entry['reference'] = {**ref_shot.info(), 'source': ref_sources[name]}
            entry['reference_panel_sample'] = sample_panel(ref_shot, b_canvas)
            if ref_shot.layout is not None:
                entry['reference']['layout'] = ref_shot.layout
            if name not in forge_gaps and ref_shot.state == 'matched' and overlap is not None:
                entry['status'] = 'paired_pixels'
                entry['pixels'] = pixel_diff(shot, ref_shot, a_canvas, b_canvas, overlap)
                # Independent lower-region diagnostic; this does not mask the full comparison.
                lo = max(overlap[1], 2 * (32 - a_canvas[1]), 2 * (32 - b_canvas[1]))
                below = intersect(overlap, (overlap[0], lo, overlap[2], overlap[3]))
                entry['below_screen_y32_pixels'] = pixel_diff(shot, ref_shot, a_canvas, b_canvas, below)
                # A popup can extend below the canvas. Use its own scene's geometry, never a different batch's.
                key = {SHOTS[5]: 'route_popup', SHOTS[8]: 'preferred_popup'}.get(name)
                if key in checkpoint_layout:
                    a_popup = region_canvas(a_canvas, ports[key])
                    b_popup = region_canvas(b_canvas, checkpoint_layout[key])
                    a_visible, b_visible = visible_canvas(a_popup, dim), visible_canvas(b_popup, dim)
                    shared = intersect(a_visible, b_visible) if a_visible and b_visible else None
                    entry['popup_local_pixels'] = pixel_diff(shot, ref_shot, a_popup, b_popup, shared)
            else:
                entry['status'] = {'different': 'different_checkpoint', 'unreviewed': 'reference_review_required'}.get(
                    ref_shot.state, 'no_visible_overlap')
        if name in forge_gaps:
            entry['status'] = 'forge_checkpoint_unwitnessed'
            entry['forge']['state'] = 'unwitnessed_render_state'
            entry['forge']['note'] = forge_gaps[name]
        frames[name] = entry
    paired = sum(entry['status'] == 'paired_pixels' for entry in frames.values())
    toast_caveat = ('The primary Forge probe reports clearing the fixture controller toast queue; still review original pixels for occlusion.'
                    if forge['probe_reports_fresh_frame_and_fixture_toast_clear'] else
                    'The legacy Forge probe does not report toast isolation; review original pixels for possible HUD occlusion.')
    caveats = ['Pixel results use only common visible canvas coordinates; no scaling, masking or parity verdict.',
               toast_caveat, 'Checkpoint and action annotations are bound to their own evidence; same scene does not mean equal pixels or actions.']
    if forge_continuation_path is not None:
        caveats.append('Forge R6 primary and continuation are independent runs; the selected frame sources may use different port and probe JARs.')
        caveats.append('The recorded Forge outside-wheel behavior applies only to the pinned continuation, not subsequent builds.')
    if len(batches) > 1:
        caveats.append('Rebuild coverage is a union of disjoint scene IDs from independently pinned and reviewed runs, not one capture.')
    return {'evidence': ('forge_only' if ref is None else 'complete_frame_pairing' if paired == len(SHOTS)
                         else 'unpaired_reference_capture' if batches and paired == 0
                         else 'partial_frame_pairing'), 'display': dim, 'gui_scale': SCALE, 'paired_frames': paired,
            'forge_frames_verified': len(forge_shots), 'forge_frames_with_checkpoint_gaps': len(forge_gaps),
            'forge': forge, 'reference': ref, 'layout': changes, 'forge_visible_canvas_px': visible_a,
            'reference_visible_canvas_px': visible_b, 'interactions': actions_report, 'caveats': caveats, 'frames': frames}

def output_under_work(path):
    dest = path.resolve()
    require(dest != WORK.resolve() and dest.is_relative_to(WORK.resolve()), f'output must stay inside {WORK}')
    return dest


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for profile in PROFILES:
        parser.add_argument(f'--forge-{profile}', type=Path)
        parser.add_argument(f'--forge-{profile}-review', type=Path, help='optional hash-bound primary Forge frame 04 visual review')
        parser.add_argument(f'--forge-{profile}-continuation', type=Path,
                            help='pinned continuation receipt for 06-10, 12, 13; requires the corresponding R6 primary')
        parser.add_argument(f'--reference-{profile}', type=Path, help='historical 26.3 reference receipt')
        parser.add_argument(f'--rebuild-{profile}', type=Path, help='allowlisted source-rebuild runner receipt.json')
        parser.add_argument(f'--rebuild-{profile}-review', type=Path, help='optional hash-bound rebuild checkpoint review')
        parser.add_argument(f'--rebuild-{profile}-batch', type=Path, nargs=2, action='append', default=[], metavar=('RECEIPT', 'REVIEW'),
                            help='independently pinned source-rebuild receipt and its hash-bound review; repeat for disjoint scenes')
    parser.add_argument('--rebuild-ready', type=Path, help='pinned controller-client-ready.json (source-rebuild only)')
    parser.add_argument('--output', type=Path, required=True, help='new JSON report inside work/forge-validation')
    parser.add_argument('--require-reference', action='store_true',
                        help='exit 2 after writing diagnostics unless every requested profile has 13 matched frame pairs')
    args = parser.parse_args(argv)
    try:
        output = output_under_work(args.output)
        require(not output.exists(), f'report already exists: {output}')
        profiles = {}
        ready = args.rebuild_ready
        has_rebuild = any(getattr(args, f'rebuild_{p}') or getattr(args, f'rebuild_{p}_batch') for p in PROFILES)
        require(ready is None or has_rebuild, '--rebuild-ready needs a rebuild receipt')
        require(not has_rebuild or not any(getattr(args, f'reference_{p}') for p in PROFILES),
                'Historical and source-rebuild inputs require separate reports')
        for profile in PROFILES:
            forge, ref = getattr(args, f'forge_{profile}'), getattr(args, f'reference_{profile}')
            review = getattr(args, f'forge_{profile}_review')
            rebuild, rebuild_visual = getattr(args, f'rebuild_{profile}'), getattr(args, f'rebuild_{profile}_review')
            batches = getattr(args, f'rebuild_{profile}_batch')
            continuation = getattr(args, f'forge_{profile}_continuation')
            require(forge is not None or not any((ref, review, rebuild, rebuild_visual, batches, continuation)),
                    f'{profile} continuation/reference/review needs its Forge primary')
            if forge:
                profiles[profile] = profile_report(profile, forge.resolve(), ref.resolve() if ref else None,
                                                   review.resolve() if review else None,
                                                   forge_continuation_path=continuation.resolve() if continuation else None,
                                                   rebuild_batches=[tuple(path.resolve() for path in pair) for pair in batches],
                                                   rebuild_path=rebuild.resolve() if rebuild else None,
                                                   ready_path=ready.resolve() if ready else None,
                                                   rebuild_review_path=rebuild_visual.resolve() if rebuild_visual else None)
        require(profiles, 'supply at least one Forge receipt')
        report = {'schema': 'colony-controller-compare-v1', 'fixture': FIXTURE, 'profiles': profiles,
                  'conclusion': 'evidence and differences only; no parity verdict'}
        with output.open('x', encoding='utf-8', newline='\n') as file:
            json.dump(report, file, indent=2, ensure_ascii=False)
            file.write('\n')
        for profile, evidence in profiles.items():
            print(f"{profile}: {evidence['evidence']} ({evidence['paired_frames']}/{len(SHOTS)} frame pairs)")
        print(output)
        return 2 if args.require_reference and any(p['paired_frames'] != len(SHOTS) for p in profiles.values()) else 0
    except (OSError, ValueError, SyntaxError) as exc:
        print(f'controller compare: {exc}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
