"""Offline build and optional callbacks for the existing R67 single-slot host. No launcher."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
PROFILE = VALIDATION / 'run/rb-active-instance/client'
JOB = VALIDATION / 'tmp/r94-calming-runtime'
PACKAGE = 'local/rb112/r94calming/'
PROBE = 'rb-r94-calming-runtime-srg.jar'
MARKER = '.rb-r94-calming-runtime'
WORLD = 'rb112-r94-calming'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar',
          'jei': 'jei_1.12.2-4.16.1.1013.jar', 'probe': PROBE}
PINS = {'port': '41baf547a4f660e8f2b446613fb2b4a866daffd662e2edfe949b213674a04f43',
        'ffd': '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76',
        'jei': '52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685',
        'installer': 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'}


def identity(profile, receipt):
    run, probe_sha = receipt['run'], receipt['sha256']['probe']
    if (profile != PROFILE or profile.resolve(strict=True) != PROFILE or not re.fullmatch(r'[0-9a-f]{32}', run)
            or not re.fullmatch(r'[0-9a-f]{64}', probe_sha) or any(receipt['sha256'].get(k) != sha for k, sha in PINS.items())):
        raise ValueError('Need the already authorized canonical profile, a fresh nonce and frozen inputs')
    return run, probe_sha


def configure(profile, paths, receipt):
    """Future host callback, after the host stages and checks its exact inputs. Never takes a lease."""
    run, _ = identity(profile, receipt)
    mods = profile / 'mods'
    save = profile / 'saves' / WORLD
    if (mods.resolve(strict=True) != mods or {p.name for p in mods.iterdir()} != set(STAGED.values())
            or save.resolve() != save or os.path.lexists(save)):
        raise ValueError('Refusing unexpected staged mods or an existing/redirected test save')
    with (profile / MARKER).open('xb') as marker:
        marker.write(f'{run}\n'.encode('ascii'))


def switches(profile, receipt):
    run, probe_sha = identity(profile, receipt)
    prefix = '-Drb.r94CalmingRuntime.'
    return [f'{prefix}run={run}', f'{prefix}profile={profile}', f'{prefix}probeSha={probe_sha}']


def build(args):
    api = runpy.run_path(str(HERE.with_name('r89CraftingTagSmoke') / 'build-probe.py'))
    out = args.out_dir.absolute()
    if (JOB.parent.resolve(strict=True) != JOB.parent or JOB.resolve() != JOB or out.parent != JOB
            or out.resolve() != out or os.path.lexists(out)):
        raise ValueError(f'Choose a fresh direct child of {JOB}')
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    bin_dir = args.java_home.resolve(strict=True) / 'bin'
    pin, digest, cached = (api[name] for name in ('pinned', 'digest', 'cached_jar'))
    java = pin(bin_dir / 'java.exe', 'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47')
    ffd_coord = 'curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
    stock = {
        'port': pin(HERE.parents[2] / 'ResourcefulBees-Vintage-Forge-1.12.2-r94.jar', PINS['port']),
        'ffd': pin(VALIDATION / 'inputs/maven' / ffd_coord, PINS['ffd']),
        'jei': cached(cache, 'mezz.jei/jei_1.12.2/4.16.1.1013', STAGED['jei'], PINS['jei']),
        'installer': pin(VALIDATION / 'inputs/forge-installer.jar', PINS['installer']),
    }
    mc, jei = api['MAPPED'], '4.16.1.1013_mapped_snapshot_20171003-1.12'
    mapped = pin(cache / f'forge_gradle/minecraft_user_repo/net/minecraftforge/forge/{mc}/forge-{mc}.jar', api['MAPPED_SHA'])
    jei_mapped = pin(cache / f'forge_gradle/deobf_dependencies/mezz/jei/jei_1.12.2/{jei}/jei_1.12.2-{jei}.jar',
                     'ee2762df8c1eea1ac6051d6bfd97d68c43b8abda92e382fcfa862add3d2fe0bd')
    mapping = pin(VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg', api['MAPPING_SHA'])
    special, *libs = (cached(cache, *lib) for lib in api['LIBS'])
    lwjgl = cached(cache, 'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar',
                   '833e721817f70d1445eec13d8ce5a86e12af70efac5014356302e2bbc68b3fe2')
    cp = [mapped, jei_mapped, lwjgl, *libs]
    out.mkdir(parents=True)
    classes, temp, home = (out / part for part in ('classes', 'tmp', 'home'))
    for path in (classes, temp, home):
        path.mkdir()
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(temp)) | dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    discard = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in discard} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    jflags = ['-J' + flag for flag in flags]

    def run(label, argv):
        result = subprocess.run([str(arg) for arg in argv], cwd=out, env=env, capture_output=True, timeout=90)
        log = out / (label + '.log')
        text = result.stdout + result.stderr
        log.write_bytes(text)
        if result.returncode:
            raise ValueError(f'{label}: exit {result.returncode}; see {log}')
        return text

    version = run('java-version', [java, *flags, '-version'])
    if b'version "1.8.0_202"' not in version or b'64-Bit' not in version:
        raise ValueError('Expected the existing Java 8u202 x64')
    sources = sorted((HERE / 'java' / PACKAGE).glob('*.java'))
    if [source.name for source in sources] != ['LiveBrewingJei.java', 'NativeBrewer.java', 'R94CalmingRuntime.java']:
        raise ValueError('Unexpected probe source set')
    run('javac', [bin_dir / 'javac.exe', *jflags, '-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8',
                  '-sourcepath', classes, '-cp', os.pathsep.join(map(str, cp)), '-d', classes, *sources])
    archive = api['archive']
    mcp, srg, artifact = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', PROBE))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    run('remap', [java, *flags, '-cp', os.pathsep.join(map(str, [special, *cp])), 'net.md_5.specialsource.SpecialSource',
                  '--live', '-i', mcp, '-o', srg, '-m', mapping])
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    if not entries or not all(name.startswith(PACKAGE) and data[:8] == bytes.fromhex('cafebabe00000034') for name, data in entries.items()):
        raise ValueError('Expected only isolated Java 8 probe classes')
    entries[PACKAGE + 'input-pins.properties'] = ''.join(f'{key}={sha}\n' for key, sha in PINS.items() if key != 'installer').encode('ascii')
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(artifact, entries)
    for cls, checks in [('R94CalmingRuntime', (b'func_71410_x', b'func_71371_a', b'func_71053_j')),
                        ('NativeBrewer', (b'func_180639_a', b'func_174887_a', b'func_70299_a')),
                        ('LiveBrewingJei', (b'RecipeRegistry.getRecipeWrappers', b'recipeLayouts', b'getDisplayedIngredient'))]:
        dump = run('javap-' + cls, [bin_dir / 'javap.exe', *jflags, '-p', '-c', '-classpath', artifact, PACKAGE.replace('/', '.') + cls])
        if not all(check in dump for check in checks):
            raise ValueError('Expected stock SRG linkage markers for ' + cls)
    stock['probe'] = artifact
    recorded = lambda inputs: {key: {'file': str(path), 'sha256': digest(path)} for key, path in inputs.items()}
    result = {'status': 'BUILT_SRG_NOT_LAUNCHED', 'stock': recorded(stock), 'build_inputs': recorded(
        {'java': java, 'forge_mcp': mapped, 'jei_mcp': jei_mapped, 'mapping': mapping, 'specialsource': special,
         **{p.name: p for p in [lwjgl, *libs]}})}
    (out / 'build.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    print(f"{result['status']} {result['stock']['probe']['sha256']} {artifact}")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--out-dir', type=Path, default=JOB / 'build-01')
    cli.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle', help='read already-cached files only')
    cli.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    try:
        build(cli.parse_args())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
