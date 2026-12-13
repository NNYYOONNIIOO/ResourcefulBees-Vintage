"""Run one source-file probe against the pinned 26.3 inner JAR and bundled libraries."""

import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / 'tools'))
from runtime_slot import disposable_runtime

BUNDLE = 'd052f14d7a173734fba553711e5b570162e2f2a313267ee31a21b975a679be64'
INNER = 'a362163eec5d1612d520772bc16e5b39c09e3b234fdc045f56bf544284ee8ae6'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    with path.open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest()


def extract_verified(path, bundle, entry, checksum):
    with bundle.open(entry) as source, path.open('xb') as target:
        shutil.copyfileobj(source, target)
    require(sha(path) == checksum, f'Invalid bundled 26.3 file: {entry}')


def run_reference(bundle, java, program, tsv, scratch, *, extra_sources=(), extra_jars=(), prepare_classes=None):
    require(sha(bundle) == BUNDLE, 'Expected the pinned Minecraft 26.3 server bundle')
    with disposable_runtime(scratch) as root:
        # Keep only the original bundle between runs; these are verified, derived copies.
        library = root / 'libs'
        library.mkdir()
        inner = root / 'minecraft.jar'
        libraries = []
        with ZipFile(bundle) as source:
            extract_verified(inner, source, 'META-INF/versions/26.3/server-26.3.jar', INNER)
            for row in source.read('META-INF/libraries.list').decode('utf-8').splitlines():
                expected, _, entry = row.split('\t')
                jar = library / entry.rsplit('/', 1)[-1]
                require(jar not in libraries, f'Duplicate bundled library: {entry}')
                extract_verified(jar, source, 'META-INF/libraries/' + entry, expected)
                libraries.append(jar)
        source_path, output_path = root / 'forge-input.tsv', root / 'reference.tsv'
        source_path.write_text(tsv, encoding='utf-8')
        home, tmp = root / 'home', root / 'tmp'
        home.mkdir()
        tmp.mkdir()
        env = {k: v for k, v in os.environ.items() if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS'}}
        env.update(TEMP=str(tmp), TMP=str(tmp), TMPDIR=str(tmp))
        jars = (inner, *libraries, *extra_jars)
        vm_options = ('-Djava.awt.headless=true', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}')
        log = root / 'reference.log'

        def launch(command, label):
            with log.open('ab') as stream:
                rc = subprocess.run(command, env=env, cwd=root, stdin=subprocess.DEVNULL, stdout=stream,
                                    stderr=subprocess.STDOUT, timeout=100).returncode
            require(rc == 0, f'{label} exited {rc}: {log.read_bytes()[-4096:].decode("utf-8", errors="replace")}')

        def cp(paths):
            return os.pathsep.join(map(str, paths))

        entrypoint = str(program)
        if extra_sources:
            # Some probes compile the unchanged donor Java against the pinned client-independent
            # APIs. All class output stays in the same disposable child as the runtime libraries.
            compiler = java.with_name('javac' + java.suffix)
            classes = root / 'classes'
            classes.mkdir()
            jars = (classes, *jars)
            if prepare_classes is not None:
                launch([str(java), *vm_options, str(prepare_classes), str(inner), str(classes)], 'Reference access transform')
            launch([str(compiler), *('-J' + flag for flag in vm_options), '-proc:none', '-encoding', 'UTF-8',
                    '-cp', cp(jars), '-d', str(classes), str(program), *map(str, extra_sources)], 'Reference javac')
            entrypoint = program.stem
        launch([str(java), *vm_options, '-cp', cp(jars), entrypoint, str(source_path), str(output_path)],
               'Minecraft 26.3 reference')
        require(output_path.is_file(), 'Minecraft 26.3 reference did not write its results')
        return output_path.read_text(encoding='utf-8').splitlines(), sha(log)
