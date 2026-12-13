"""Optional hooks for the existing stock profile; this module cannot launch or lease it."""
from io import BytesIO
import json
import os
from pathlib import Path
import re
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
PROFILE = VALIDATION / 'run/rb-active-instance/client'
PACKAGE = 'local/rb112/r91jei/'
PROBE = 'rb-r91-workbench-jei-srg.jar'
BASELINE = '00-r91-jei-chain-a.zip'
REPLACE = '10-r91-jei-chain-b.zip'
MARKER = '.rb-r91-workbench-jei'
A, B = 'farmers_future_delight:iron_chain', 'minecraft:iron_bars'
PORT_SHA = 'ae549860befd53572424e9413a40a3b977ada475e6d4c6f1caaa79dfef85c088'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
JEI_SHA = '52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar',
          'jei': 'jei_1.12.2-4.16.1.1013.jar', 'probe': PROBE}


def pack(item):
    if item not in (A, B):
        raise ValueError('Unknown chain fixture')
    data = BytesIO()
    with ZipFile(data, 'w') as archive:
        for name, value in (
            ('pack.mcmeta', {'pack': {'pack_format': 1, 'description': 'R91 workbench JEI witness'}}),
            ('data/c/tags/item/chains.json', {'replace': True, 'values': [item]}),
        ):
            entry = ZipInfo(name)
            entry.create_system = 0
            archive.writestr(entry, json.dumps(value, separators=(',', ':')).encode('ascii') + b'\n')
    return data.getvalue()


def identity(profile, receipt):
    run, world = receipt['run'], receipt['world']
    if (profile != PROFILE or profile.resolve(strict=True) != PROFILE
            or not re.fullmatch(r'[a-f0-9]{32}', run)
            or not re.fullmatch(r'rb112-[A-Za-z0-9_-]{1,48}', world)):
        raise ValueError('Use the canonical leased stock profile, a fresh nonce and a disposable rb112-* save')
    return run, world


def configure(profile, paths, receipt):
    """Only the main window calls this on its already allocated disposable stock profile."""
    run, world = identity(profile, receipt)
    packs = profile / 'saves' / world / 'datapacks'
    for path in reversed([packs, packs.parent, packs.parent.parent]):
        if path.resolve() != path:
            raise ValueError('Refusing redirected save/pack path: ' + str(path))
        path.mkdir(exist_ok=True)
    baseline, replace, marker = packs / BASELINE, packs / REPLACE, profile / MARKER
    if any(os.path.lexists(p) for p in (baseline, replace, marker)):
        raise ValueError('Witness setup already exists; do not overwrite a prior phase')
    with ZipFile(paths['probe']) as jar:
        if any(jar.read(PACKAGE + name) != pack(item) for name, item in ((BASELINE, A), (REPLACE, B))):
            raise ValueError('Unexpected embedded R91 fixtures')
    with baseline.open('xb') as stream:
        stream.write(pack(A))
    with marker.open('xb') as stream:
        stream.write(f'{run}\n{world}\n'.encode('ascii'))


def switches(profile, receipt):
    run, world = identity(profile, receipt)
    return [f'-Drb.r91Jei.run={run}', f'-Drb.r91Jei.world={world}']
