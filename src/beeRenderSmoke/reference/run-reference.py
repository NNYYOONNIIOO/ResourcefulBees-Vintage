"""Measure the pinned RB 26.3 renderer root scale without launching a game."""

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
# Share the pinned artifacts and argument-file runner without writing in the wing probe directory.
WING = runpy.run_path(str(HERE.parents[1] / 'beeWingProbe/reference/run-reference.py'))
FNAME = 'scale-observations.tsv'
FIELDS = ('bee', 'input', 'age', 'size_modifier', 'living_scale', 'age_scale', 'caller_width',
          'caller_height', 'root_x', 'root_y', 'root_z', 'submitted_x', 'submitted_y', 'submitted_z')
DEFAULTS = ('resourcefulbees:coal_bee', 'resourcefulbees:dragon_bee', 'resourcefulbees:icy_bee')
MOD_METADATA = '''modLoader="javafml"
loaderVersion="[1,)"
license="MIT"
[[mods]]
modId="rb26_render_scale_probe"
version="1.0.0"
displayName="RB26 Headless Render Scale Probe"
[[mixins]]
config="bee-render-scale.mixins.json"
'''


def entity_shader_contract(minecraft):
    entries = tuple(f'assets/minecraft/shaders/core/entity.{suffix}' for suffix in ('vsh', 'fsh'))
    with ZipFile(minecraft) as jar:
        vertex, fragment = (jar.read(name) for name in entries)
    # Read the exact stock shader programs selected by the actual submitted glow pass.
    # Packed light continues to exist on geometry, but is neither sampled nor applied in this branch.
    if (b'#if !defined(EMISSIVE) && !defined(OIT_ALPHA_ONLY)\n    lightMapColor = sample_lightmap' not in vertex
            or b'#elif defined(NO_CARDINAL_LIGHTING)\n    vertexColor = Color;' not in vertex
            or b'#ifndef EMISSIVE\n    color *= lightMapColor;' not in fragment):
        raise SystemExit('Unexpected core/entity emissive lightmap or directional lighting contract')
    if (b'if (color.a < ALPHA_CUTOUT)' not in fragment
            or b'gl_FrontFacing ? vertexPerFaceColorFront : vertexPerFaceColorBack' not in fragment
            or b'color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);' not in fragment):
        raise SystemExit('Unexpected core/entity ordinary alpha, overlay or two-sided lighting contract')
    return {entry: sha256(source).hexdigest() for entry, source in zip(entries, (vertex, fragment), strict=True)}


def collect(scratch, inputs, jdk_release, record):
    log = scratch / 'java.log'
    text = log.read_text(encoding='utf-8', errors='replace')
    prefix = 'RB26_BEE_ROOT_SCALE\t'
    samples = [line.removeprefix(prefix).split('\t') for line in text.splitlines() if line.startswith(prefix)]
    if len(samples) != 10 or 'RB26_BEE_ROOT_SCALE_OK rows=10' not in text.splitlines():
        raise SystemExit(f'Missing verified measurements: {log}')
    rows = [dict(zip(FIELDS, row, strict=True)) for row in samples]
    shipped = {(r['bee'], r['age']): r['root_x'] for r in rows if r['input'] == 'shipped'}
    if set(shipped) != {(bee, age) for bee in DEFAULTS for age in ('adult', 'baby')}:
        raise SystemExit(f'Unexpected shipped measurement set: {log}')
    observations = 'bee\tadult\tbaby\n' + ''.join(
        f'{bee}\t{shipped[bee, "adult"]}\t{shipped[bee, "baby"]}\n' for bee in DEFAULTS)
    (scratch / FNAME).write_text(observations, encoding='utf-8', newline='\n')
    (scratch / 'scale-details.tsv').write_text(
        '\t'.join(FIELDS) + '\n' + ''.join('\t'.join(row) + '\n' for row in samples),
        encoding='utf-8', newline='\n')
    if not record and observations != (HERE / FNAME).read_text(encoding='utf-8'):
        raise SystemExit(f'Shipped measurements differ from {HERE / FNAME}: {scratch / FNAME}')
    glow_prefix = 'RB26_BEE_GLOW\t'
    glow = [line.removeprefix(glow_prefix).split('\t') for line in text.splitlines() if line.startswith(glow_prefix)]
    if len(glow) != 4 or {(bee, light, int(count)) for bee, light, count, _ in glow} != {
            (f'resourcefulbees:{bee}_bee', light, count)
            for bee, count in (('coal', 0), ('dragon', 1)) for light in ('dark', 'full')}:
        raise SystemExit(f'Incomplete stock glow measurements: {log}')
    glow_path = scratch / 'glow-details.tsv'
    glow_path.write_text('bee\tlight\temissive_passes\tpipeline\n' + ''.join('\t'.join(row) + '\n' for row in glow),
                         encoding='utf-8', newline='\n')
    colored_prefix = 'RB26_BEE_COLORED\t'
    colored = [line.removeprefix(colored_prefix).split('\t') for line in text.splitlines() if line.startswith(colored_prefix)]
    expected = {(fixture, mode) for fixture in ('stock', 'paired')
                for mode in ('dry', 'calm-wet', 'angry-wet', 'hurt-wet')}
    if len(colored) != len(expected) or {tuple(row[:2]) for row in colored} != expected:
        raise SystemExit(f'Incomplete ordinary layer measurements: {log}')
    colored_path = scratch / 'colored-details.tsv'
    colored_path.write_text('fixture\tmode\ttexture\tvertices\targb\tpacked_light\tpacked_overlay\n'
                            + ''.join('\t'.join(row) + '\n' for row in colored), encoding='utf-8', newline='\n')
    minecraft, = (Path(pin['path']) for pin in inputs if Path(pin['path']).name.startswith('minecraft-patched-'))
    shaders = entity_shader_contract(minecraft)
    unexpected = {'eula.txt', 'server.properties', 'level.dat', 'level.dat_old', 'saves', 'world'}
    if found := [str(path) for path in scratch.rglob('*') if path.name.lower() in unexpected]:
        raise SystemExit(f'Unexpected world or EULA artifacts: {found}')
    receipt = {
        'minecraft': '26.3', 'neoforge': '26.3.0.46-beta', 'geckolib': '5.5.7',
        'jdk': jdk_release, 'java_exit_code': 0, 'world_or_eula_artifacts': [],
        'committed_observations_match': not record, 'inputs': inputs,
        'java_log': str(log), 'observations': str(scratch / FNAME), 'details': str(scratch / 'scale-details.tsv'),
        'glow_details': str(glow_path), 'colored_details': str(colored_path), 'entity_core_shader_sha256': shaders,
        'samples': [{key: float(value) if key in FIELDS[3:] else value for key, value in row.items()} for row in rows],
    }
    output = scratch / 'verified-results.json'
    output.write_text(json.dumps(receipt, indent=2) + '\n', encoding='utf-8', newline='\n')
    print(f'RB26_BEE_ROOT_SCALE_VERIFIED {output}', flush=True)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--baseline', type=Path, required=True, help='fixed agent-rb26-baseline build and runtime inputs')
    cli.add_argument('--jdk', type=Path, required=True, help='Java 25 JDK directory')
    cli.add_argument('--scratch', type=Path, required=True, help='a fresh directory outside any checkout')
    cli.add_argument('--record', action='store_true', help='write measurements in scratch without comparing the committed TSV')
    args = cli.parse_args()
    baseline = args.baseline.resolve(strict=True)
    scratch = args.scratch.resolve()
    if scratch.is_relative_to(baseline) or any((p / '.git').exists() for p in (scratch, *scratch.parents)):
        cli.error('choose an external scratch directory')
    jdk = args.jdk.resolve(strict=True)
    release, = [line.split('=', 1)[1].strip('"') for line in (jdk / 'release').read_text(encoding='utf-8').splitlines()
                if line.startswith('JAVA_VERSION=')]
    if not (release == '25' or release.startswith('25.')):
        cli.error(f'expected Java 25, got {release}')
    scratch.mkdir(parents=True, exist_ok=False)

    mod = baseline / WING['RB26']
    cp_file = baseline / WING['MODDEV'] / 'clientRunClasspath.txt'
    option, cp_line = cp_file.read_text(encoding='utf-8').splitlines()
    if option != '-classpath':
        raise SystemExit(f'Unexpected classpath argfile: {cp_file}')
    jars = [Path(s.replace('\\\\', '\\')).resolve(strict=True) for s in cp_line.strip('"').split(';') if s.endswith('.jar')]
    jars = [p for p in jars if not p.name.startswith(('jade-', 'iRmWy6ga-', 'jei-', 'mezz_config-'))]
    inputs = []
    for artifact, sha256 in WING['PINNED'].items():
        pinned, = [p for p in (mod, *jars) if p.name == artifact]
        WING['verify'](pinned)
        inputs.append({'path': str(pinned), 'sha256': sha256})

    env = {k: v for k, v in os.environ.items() if k not in (
        'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH')}
    launcher, probe, mods, home, tmp = (scratch / name for name in ('launcher', 'probe', 'mods', 'home', 'tmp'))
    for path in (launcher, probe, mods, home, tmp):
        path.mkdir()
    env.update(JAVA_HOME=str(jdk), USERPROFILE=str(home), APPDATA=str(home), LOCALAPPDATA=str(home),
               TMP=str(tmp), TEMP=str(tmp))
    run, classpath, quoted = (WING[name] for name in ('run', 'classpath', 'quoted_path'))
    for output, sources in ((launcher, ('HeadlessRenderScaleLaunch.java',)),
                            (probe, ('PinnedBeeRenderScaleProbe.java', 'ObserveBeeScale.java'))):
        run(jdk / 'bin/javac.exe', ['-proc:none', '-encoding', 'UTF-8', '-classpath', classpath([mod, *jars]),
                                   '-d', quoted(output), *(quoted(HERE / source) for source in sources)],
            scratch, output.name, env)
    mixins = 'bee-render-scale.mixins.json'
    with ZipFile(mods / 'rb26_render_scale_probe.jar', 'w') as jar:
        jar.writestr('META-INF/neoforge.mods.toml', MOD_METADATA)
        jar.write(HERE / mixins, mixins)
        for cls in sorted(probe.rglob('*.class')):
            jar.write(cls, cls.relative_to(probe).as_posix())
    run(jdk / 'bin/java.exe', ['-Djava.awt.headless=true', '--sun-misc-unsafe-memory-access=allow',
                              '--enable-native-access=ALL-UNNAMED', '--add-opens=java.base/java.lang.invoke=ALL-UNNAMED',
                              '--add-exports=jdk.naming.dns/com.sun.jndi.dns=java.naming', '-XX:ActiveProcessorCount=4',
                              '"-Duser.home=' + home.as_posix() + '"', '"-Djava.io.tmpdir=' + tmp.as_posix() + '"',
                              '-classpath', classpath([launcher, mod, *jars]), 'local.rb26.render.HeadlessRenderScaleLaunch',
                              quoted(mod)], scratch, 'java', env)
    collect(scratch, inputs, release, args.record)


if __name__ == '__main__':
    main()
