"""Provision read-only R75 plan files from the existing paired terrain plans."""

import argparse
import io
import json
from pathlib import Path, PurePosixPath
import runpy
import sys
import zipfile

import contract as C

HERE = Path(__file__).resolve().parent
PAIR_CHECK = HERE.parent / 'openWorldLooseBeeSmoke' / 'reference' / 'verify.py'
PACKAGE_PATH = 'com/teamresourceful/resourcefulbees/smoke/r75/'
# Check only a necessary stock/SRG shape. The publisher's hash and offline bytecode
# check are still required; these constants are not a signature for a JAR.
SRG_CLASSES = {
    'NativeJoinPath.class': (b'func_77192_a',),
    'R75NaturalSpawnProbe.class': (b'RB_R75 PLAN_FROZEN {} {} {}',),
    'R75NaturalSpawnProbe$Window.class': (b'RB_R75 WINDOW_START {} {}', b'WINDOW_COMPLETE',
                                         b'func_189548_a', b'func_177434_r', b'func_177435_g'),
    'R75NaturalSpawnProbe$Candidate.class': (b'func_175733_a', b'func_70089_S', b'field_70175_ag'),
    'R75NaturalSpawnProbe$NestRow.class': (),
}


def read(path, limit, label):
    path = Path(path).resolve(strict=True)
    if not path.is_file() or path.stat().st_size <= 0 or path.stat().st_size > limit:
        raise ValueError(f'{label}: missing, empty, not a regular file, or too large')
    raw = C.bounded_read(path, limit)
    if not raw or len(raw) > limit:
        raise ValueError(f'{label}: changed while reading or outside the byte limit')
    return raw


def validate_probe_jar(raw):
    """Reject the mapped MCP JAR, foreign payload and diagnostic-incompatible JARs."""
    prefix = PACKAGE_PATH
    required = {prefix + name for name in SRG_CLASSES}
    manifest = 'META-INF/MANIFEST.MF'
    try:
        with zipfile.ZipFile(io.BytesIO(raw), 'r') as archive:
            infos = archive.infolist()
            names = [info.filename for info in infos]
            C.need(0 < len(infos) <= 4096 and len(names) == len(set(names)),
                   'Probe JAR has no entries, too many entries, or duplicate paths')
            for info in infos:
                path = PurePosixPath(info.filename)
                C.need('\\' not in info.filename and not path.is_absolute() and '..' not in path.parts,
                       'Probe JAR contains an unsafe entry path')
                allowed = (info.filename in required or info.filename in ('mcmod.info', manifest)
                           or info.is_dir() and (info.filename == 'META-INF/' or prefix.startswith(info.filename)))
                C.need(not info.flag_bits & 1 and info.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED),
                       'Probe JAR entries must be unencrypted and use stock ZIP compression')
                C.need(allowed and info.file_size <= (0 if info.is_dir() else 128 * 1024),
                       'Probe JAR contains a non-R75 or oversized resource')
            C.need(required | {'mcmod.info'} <= set(names), 'Probe JAR lacks the R75 observer payload')
            C.need(archive.testzip() is None, 'Probe JAR has a corrupt entry')
            if manifest in names:
                attrs = archive.read(manifest).replace(b'\r\n', b'\n').replace(b'\n ', b'').lower()
                C.need(not any(token + b':' in attrs for token in (
                    b'fmlcoreplugin', b'tweakclass', b'class-path', b'main-class', b'premain-class',
                    b'agent-class', b'launcher-agent-class')), 'R75 probe may not install a bootstrap or transformer')
            for name, markers in SRG_CLASSES.items():
                body = archive.read(prefix + name)
                C.need(body[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34'
                       and all(token in body for token in markers), 'Expected the stock Java 8 SRG R75 observer: ' + name)
            mods = C.decode(archive.read('mcmod.info'), 16384, 'probe metadata')
    except (OSError, UnicodeDecodeError, json.JSONDecodeError, zipfile.BadZipFile, KeyError) as failure:
        raise ValueError(f'Invalid R75 probe JAR: {failure}') from failure
    C.need(type(mods) is list and len(mods) == 1 and type(mods[0]) is dict,
           'Probe JAR must declare exactly one mod')
    mod = mods[0]
    C.need(mod.get('modid') == 'rb_r75_natural_spawn_smoke'
           and mod.get('version') == '1' and mod.get('mcversion') == '1.12.2',
           'Probe JAR metadata is not the R75 Forge 1.12.2 sidecar')
    return C.sha(raw)


def pair_id(inputs):
    rows = {name: C.sha(raw) for name, raw in sorted(inputs.items())}
    material = b'R75 natural-spawn pair v1\n' + C.encode(rows)
    return C.sha(material), rows


def old_pair_check(inputs):
    # Validate the same captured bytes that will be hashed into the R75 plan.
    verifier = runpy.run_path(str(PAIR_CHECK))
    verifier['check_protocol']()
    result = verifier['check_pair'](*(inputs[name] for name in (
        'forge_plan', 'forge_scout', 'forge_binding', 'reference_plan', 'reference_scout')))
    C.fields(result, ('status', 'protocol_sha256', 'forge', 'reference'), 'existing pair result')
    C.need(result['status'] == 'PAIR_PLANS_VALID_NOT_OBSERVED'
           and result['protocol_sha256'] == C.PROTOCOL_SHA, 'Existing pair is not the fixed shared protocol')
    return result


def fixture_files(inputs):
    """Produce the existing R75 fixture bytes without writing or claiming a launch."""
    probe_hash = validate_probe_jar(inputs['probe_jar'])
    pair_result = old_pair_check(inputs)
    forge = C.decode(inputs['forge_plan'], 8192, 'Forge base plan')
    reference = C.decode(inputs['reference_plan'], 8192, '26.3 base plan')
    C.fields(forge, ('schema', 'run_id', 'world', 'anchor', 'survey', 'port_sha256', 'probe_sha256'), 'Forge base plan')
    C.fields(reference, ('schema', 'protocol_sha256', 'scout_sha256', 'run_id', 'world', 'anchor', 'survey', 'probe_sha256'),
             '26.3 base plan')
    C.need(forge['probe_sha256'] == probe_hash, 'Forge base plan must name the supplied R75 SRG probe bytes')
    pair_digest, hashes = pair_id(inputs)
    plan = {
        'schema': C.PLAN,
        'protocol_sha256': C.PROTOCOL_SHA,
        'pair_id': pair_digest,
        'run_id': forge['run_id'],
        'world': forge['world'],
        'seed': C.SEED,
        'anchor': forge['anchor'],
        'survey': forge['survey'],
        'port_sha256': forge['port_sha256'],
        'probe_sha256': hashes['probe_jar'],
        'base': {
            'forge_plan_sha256': hashes['forge_plan'],
            'forge_scout_sha256': hashes['forge_scout'],
            'forge_binding_sha256': hashes['forge_binding'],
        },
        'reference': {
            'run_id': reference['run_id'],
            'world': reference['world'],
            'anchor': reference['anchor'],
            'survey': reference['survey'],
            'plan_sha256': hashes['reference_plan'],
            'scout_sha256': hashes['reference_scout'],
            'probe_sha256': reference['probe_sha256'],
        },
        'pins': {'forge': C.FORGE, 'ffd_version': C.FFD_VERSION,
                 'ffd_curse_file': C.FFD_CURSE_FILE, 'ffd_sha256': C.FFD_SHA},
        'window': {'radius': C.RADIUS, 'warmup_ticks': C.WARMUP, 'observed_ticks': C.WINDOW,
                   'census_period': C.CENSUS, 'view_distance': C.VIEW_DISTANCE},
    }
    plan_raw = C.encode(plan)
    C.check_plan(plan_raw)
    pair_manifest = {
        'schema': 'rb-r75-natural-spawn-pair-manifest/v1',
        'status': 'FIXTURE_FILES_PREPARED_NOT_OBSERVED',
        'pair_id': pair_digest,
        'protocol_sha256': C.PROTOCOL_SHA,
        'seed': C.SEED,
        'forge': {'run_id': forge['run_id'], 'world': forge['world'], 'anchor': forge['anchor'],
                  'plan_sha256': hashes['forge_plan'], 'scout_sha256': hashes['forge_scout'],
                  'binding_sha256': hashes['forge_binding']},
        'reference': {'run_id': reference['run_id'], 'world': reference['world'], 'anchor': reference['anchor'],
                      'plan_sha256': hashes['reference_plan'], 'scout_sha256': hashes['reference_scout']},
        'probe_sha256': hashes['probe_jar'],
        'existing_pair_check': pair_result['status'],
    }
    return plan_raw, pair_manifest


def provision(args):
    limits = {'forge_plan': 8192, 'forge_scout': 1024 * 1024, 'forge_binding': 8192,
              'reference_plan': 8192, 'reference_scout': 1024 * 1024, 'probe_jar': 8 * 1024 * 1024}
    inputs = {name: read(getattr(args, name), limit, name.replace('_', ' ')) for name, limit in limits.items()}
    plan_raw, pair_manifest = fixture_files(inputs)
    target = Path(args.output_dir)
    if not target.is_absolute():
        raise ValueError('--output-dir must be absolute')
    parent = target.parent.resolve(strict=True)
    target = parent / target.name
    if target.exists() or target.is_symlink() or not target.name or target.name in ('.', '..'):
        raise ValueError('Refusing to overwrite an existing fixture directory')
    target.mkdir()
    with (target / 'plan.json').open('xb') as stream:
        stream.write(plan_raw)
    with (target / 'pair.json').open('xb') as stream:
        stream.write(C.encode(pair_manifest))
    return {'status': pair_manifest['status'], 'output_dir': str(target), 'pair_id': pair_manifest['pair_id'],
            'plan_sha256': C.sha(plan_raw), 'existing_pair_check': pair_manifest['existing_pair_check']}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--forge-plan', type=Path, required=True)
    parser.add_argument('--forge-scout', type=Path, required=True)
    parser.add_argument('--forge-binding', type=Path, required=True)
    parser.add_argument('--reference-plan', type=Path, required=True)
    parser.add_argument('--reference-scout', type=Path, required=True)
    parser.add_argument('--probe-jar', type=Path, required=True)
    parser.add_argument('--output-dir', required=True)
    args = parser.parse_args(argv)
    try:
        result = provision(args)
        sys.stdout.buffer.write(C.encode(result))
        return 0
    except (ValueError, OSError, RecursionError) as failure:
        print(f'R75 fixture provisioning rejected: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
