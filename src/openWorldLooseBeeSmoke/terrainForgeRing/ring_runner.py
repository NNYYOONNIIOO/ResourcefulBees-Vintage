"""Outer-ring-only entry for the frozen Forge scout; the v1 runner is not modified."""

import argparse
from hashlib import sha256
from pathlib import Path
import re
import runpy
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
BASE_RUNNER = HERE.parent / 'terrainForge/run.py'
BASE_RUNNER_SHA = 'dcadff1a6280ed82c8bff85ada903d59e2ae25c232c2447a6b5698bf967e2b2a'


def load_base():
    source = BASE_RUNNER.read_bytes().replace(b'\r\n', b'\n')
    if sha256(source).hexdigest() != BASE_RUNNER_SHA:
        raise ValueError('Frozen terrain runner changed; review the ring adapter before using it')
    return runpy.run_path(str(BASE_RUNNER))


BASE = load_base()
RING = runpy.run_path(str(HERE.parent / 'windowNavigation/outer_ring.py'))
REF, F, need = BASE['REF'], BASE['F'], BASE['need']
VALIDATION, PREFIX, sha = BASE['VALIDATION'], BASE['PREFIX'], BASE['sha']
FRAME_PATH, FRAME_SHA = RING['FRAME_PATH'], RING['FRAME_SHA']
BASE_SHA = '4912d686294cf2363b564aaf727b0d9a62185447bf33a5f968a9ab8eb940bfd4'
RECEIPT_SCHEMA = 'rb-forge-open-world-loose-bee-ring-terrain-receipt/v1'
NAME = re.compile(r'open-world-forge-plains-loose-terrain-ring320-[A-Za-z0-9_-]{1,24}\.json')
FRAME_RESOURCE = 'META-INF/rb-loose-bee-outer-ring.json'
SELECTOR = PREFIX + 'BlindTerrain.class'
PARAMETERS = PREFIX + 'RingFrame.class'
FRAME_STATE = PREFIX + 'RingFrame$Frame.class'
NATIVE_READER = PREFIX + 'NativeSurface.class'
BASE_NATIVE_READER_SHA = '57b97cc248918004e49dae62b65a2e909e2c9f00b4a14f87c5a6eddcee2d20e9'
CHANGED = {
    SELECTOR: '56c6e7634dcab4ab2fee399d6771213bd2ceb00407990ed6689e8b7b59612a88',
    PARAMETERS: '4729f963ab8f3fe796e5c0a96bf24ff26bb518346ff114ef87a6b2241e499766',
    FRAME_STATE: '50e760a0a671cafef63ca1b6bd03d58ac7a53e3dcf7dcac9c13cefb8c095e9e4',
    NATIVE_READER: '6305a6784073d4df8448b88153bf19530b354b89b408c03a65316d90ef30bbf8',
}
TWEAKER = PREFIX + 'launch/TerrainTweaker.class'
UNCHANGED = {'META-INF/MANIFEST.MF': '566ad1a80220026d05099562645ce968ff0e7c36cde22634332605bb34cc3eff',
             TWEAKER: 'c090756b8b57794528ae357511dad78eda3b7517f0183eb7e16cc5cfbdcdaeca'} | {
    PREFIX + name + '.class': digest for name, digest in {
        'BlindTerrain$Center': '886e8bf941748b83551e1aef34ece7dcbfc56eec1bb59b3343308789afa4b3e4',
        'BlindTerrain$Column': 'ea0b56c2227bed1bcd2f88bcabf6b5881bb55982f20516ab9326185b43ae1f62',
        'BlindTerrain$Source': 'd9b0f532addab7e7adb5499ca230b43c48d9e54e11b83e326f5131a7af4bf133',
        'ForgeTerrainScout$1': 'b5bd63914715caf7150418da17bb552ad45ff4f131a9713f8565baf60483063e',
        'ForgeTerrainScout$Capture': '210ea4a3d39f4e83da67189facd7a0f66f11e51f1f6b241c435035f6c86f8a68',
        'ForgeTerrainScout': '580a85c4acf61de5008864a0b96c5b6cfba100a648567fd85b0ee66f490504e6',
        'LocalJar': 'e8039e06b755b158ce8a172360279567d2615ec10f65a5f611c038fbe71798e0',
        'NativeSurface$ColumnAccess': '0c49a18693e6e2c2def586fbaedb822777296a0d9240a536251f72f680cb3f11',
    }.items()
}


def frame_bytes():
    raw = REF['read'](FRAME_PATH, 8192)
    RING['parse_frame'](raw)
    return raw


def payload(jar):
    entries = [entry for entry in jar.infolist() if not entry.is_dir()]
    need(len(entries) == len({entry.filename for entry in entries}) <= 20
         and all(entry.file_size <= 128 * 1024 for entry in entries), 'Invalid ring scout archive entries')
    return {entry.filename: jar.read(entry) for entry in entries}


def check_probe(probe):
    with ZipFile(probe) as jar:
        check_payload(payload(jar))


def check_payload(entries):
    need(entries.get(NATIVE_READER) is not None and REF['sha'](entries[NATIVE_READER]) != BASE_NATIVE_READER_SHA,
         'Outer-ring scout still has the old inner-frame native geometry')
    need(entries.keys() == {*UNCHANGED, *CHANGED, FRAME_RESOURCE}, 'Expected only the outer-ring scout payload')
    need(all(REF['sha'](entries[name]) == digest for name, digest in UNCHANGED.items()),
         'Outer-ring scout collision reader, selector ABI or bootstrap differs from the pinned base probe')
    need(entries[FRAME_RESOURCE] == frame_bytes(), 'Outer-ring resource differs from the frozen frame')
    for name in CHANGED:
        need(entries[name][:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34', 'Expected Java 8 ring classes')
    need(RING['TERRAIN_SCHEMA'].encode() in entries[SELECTOR] and b'RingFrame' in entries[SELECTOR]
         and REF['TERRAIN'].encode() not in entries[SELECTOR] and FRAME_SHA.encode() in entries[PARAMETERS],
         'Probe does not implement the separate outer-ring selector')
    reader = entries[NATIVE_READER]
    need(all(symbol in reader for symbol in (b'RingFrame', b'includes', b'chunkLimit', b'func_186025_d',
                                             b'func_186026_b', b'func_177419_t')),
         'Probe lacks the exact outer-ring admission or the SRG provider/population checks')
    need(all(REF['sha'](entries[name]) == digest for name, digest in CHANGED.items()),
         'Expected the reviewed geometry-v2 selector and SRG admission bytecode')


def check_jars(port, probe):
    with ZipFile(port) as jar:
        manifest = jar.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n ', '').replace('\n ', '')
        need('FMLCorePlugin: com.teamresourceful.resourcefulbees.core.HoneyBoatCorePlugin' in manifest.splitlines()
             and not any(name.startswith((PREFIX, 'xy177/', 'net/minecraft/')) for name in jar.namelist()),
             'Expected the standalone production Port JAR')
    check_probe(probe)


def capture(raw, log, run_id, inputs):
    need(inputs['frame'] == FRAME_SHA, 'Wrong outer-ring run pin')
    result = RING['check_terrain'](raw, 'forge', RING['parse_frame'](frame_bytes()))
    need(result['artifacts'] == {key: inputs[key] for key in ('rb', 'forge', 'ffd')}, 'Ring terrain artifacts differ from the launch')
    data = REF['decode'](raw, REF['MAX_SCOUT_BYTES'], 'ring terrain')
    chunks = {(x >> 4, z >> 4) for row in data['candidates'] for cell in (row['center'], *row['cells'])
              for x, _, z in [cell['pos']]}
    events = re.findall(rb'RB12_BLIND_TERRAIN ([^\r\n]*)', log)
    # BEGIN pins the sidecar JAR containing the frame; COMPLETE pins the frame-tagged raw bytes.
    expected = (f'BEGIN {run_id} {inputs["protocol"]} {inputs["rb"]} {inputs["probe"]}',
                f'COMPLETE {run_id} {result["terrain_sha256"]} {result["candidate_count"]} {len(chunks)}')
    need(events == [event.encode('ascii') for event in expected], 'Ring scout markers or native footprint do not match')
    return result, {f'region/r.{cx >> 5}.{cz >> 5}.mca' for cx, cz in chunks}


def receipt_name(name):
    if not NAME.fullmatch(name):
        raise argparse.ArgumentTypeError('Use a distinct open-world-forge-plains-loose-terrain-ring320-<id>.json name')
    return name


def adapter():
    # run_path creates private function globals. Only this entry redirects selection and receipt identity.
    scope = load_base()['main'].__globals__
    verify_base = scope['verify']

    def verify(receipt):
        need(receipt.parent == VALIDATION / 'receipts' and receipt.resolve(strict=True) == receipt
             and NAME.fullmatch(receipt.name), 'Expected an independent, archived ring320 receipt')
        return verify_base(receipt)

    scope.update(PINS=scope['PINS'] | {'frame': FRAME_SHA}, RECEIPT_SCHEMA=RECEIPT_SCHEMA,
                 HEADLESS=scope['HEADLESS'] | {'receipt_name': receipt_name},
                 capture=capture, check_jars=check_jars, verify=verify)
    return scope


if __name__ == '__main__':
    sys.exit(adapter()['main']())
