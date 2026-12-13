"""Run the pinned 26.3 HiveRecipe witness: python -B check_offline.py [--raw]."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from tempfile import mkdtemp

HERE = Path(__file__).resolve().parent
PRIOR = HERE.parent / 'breederDifferenceParity'
SHARED = runpy.run_path(str(PRIOR / 'check_offline.py'))
ROOT, Tools, pin, cp, argfile = (SHARED[key] for key in ('ROOT', 'Tools', 'pin', 'cp', 'argfile'))
PREFIX = 'hive-output-components-'
SOURCE_SHA = '257fe4ced56a4801188c6bb8bb0cb01bae73ccc1a4dbb91b350fee86dd84527c'
RB_SHA = 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'
MANIFEST_SHA = '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c'
BOOTSTRAP_SHA = '89af199a9ce4073f5aa605f5c64113b65475784a9f181fd205a7a127bb7ff59a'
NEO_SHA = 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b'


def reference(args, tools):
    pin(args.reference / 'src/main/java/com/teamresourceful/resourcefulbees/common/recipes/HiveRecipe.java', SOURCE_SHA)
    rebuilt = ROOT / 'colony-controller-ui/source-rebuild-26.3'
    rb = pin(rebuilt / 'build/libs/resourcefulbees-2.0.1-alpha.1.jar', RB_SHA)
    manifest = json.loads(pin(rebuilt / 'controller-client-ready.json', MANIFEST_SHA).read_bytes())
    deps = [rb, *(pin(Path(name), manifest['classpath_audit']['jar_sha256'][name])
                  for name in manifest['classpath'] if Path(name).suffix == '.jar')]
    neo, = (path for path in deps if path.name == 'neoforge-26.3.0.46-beta-universal.jar')
    pin(neo, NEO_SHA)
    bootstrap = PRIOR / 'ReferenceCases.java'
    if sha256(bootstrap.read_bytes().replace(b'\r\n', b'\n')).hexdigest() != BOOTSTRAP_SHA:
        raise ValueError('Pinned offline loader bootstrap changed')
    version = tools.java(args.jdk25, '-version').splitlines()[0]
    if 'version "25.' not in version:
        raise ValueError('Use cached JDK 25')
    print(f'CACHE_26_3 {version} rb_sha256={RB_SHA} manifest_sha256={MANIFEST_SHA}', flush=True)
    classes = tools.wd / 'classes'
    classes.mkdir()
    tools.javac(args.jdk25, argfile(tools, 'javac', '--release', '25', '-cp', cp(deps), '-d', classes,
                                   bootstrap, HERE / 'HiveOutputReferenceCases.java'))
    result = tools.java(args.jdk25, argfile(tools, 'java', '-cp', cp([classes, *deps]),
                                          'local.rb.audit.hive.HiveOutputReferenceCases', HERE))
    observed = [line for line in result.splitlines() if line.startswith('HIVE_OUTPUT_26_3 ')]
    if len(observed) != 3:
        raise ValueError(f'Missing stock/fixture observations:\n{result}')
    print(result.rstrip() if args.raw else '\n'.join(observed))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--raw', action='store_true', help='include full JVM stdout/stderr')
    parser.add_argument('--reference', type=Path, default=Path('D:/GitHub/ResourcefulBees-26.3'))
    parser.add_argument('--jdk25', type=Path, default=Path('D:/java25'))
    args = parser.parse_args()
    try:
        base = ROOT.resolve(strict=True) / 'tmp'
        if not base.is_dir() or base.resolve(strict=True) != base or any((p / '.git').exists() for p in (base, *base.parents)):
            raise ValueError('Use the existing external validation tmp directory')
        directory = Path(mkdtemp(prefix=PREFIX, dir=base))
        identity = directory.stat()
        try:
            reference(args, Tools(directory))
        finally:
            if (directory.parent != base or directory.resolve(strict=True) != directory or not directory.name.startswith(PREFIX)
                    or not os.path.samestat(identity, directory.stat())):
                raise ValueError(f'Refusing to remove replaced scratch: {directory}')
            shutil.rmtree(directory)
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f'FAIL: {error}\n')


if __name__ == '__main__':
    main()
