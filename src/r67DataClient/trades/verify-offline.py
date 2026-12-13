#!/usr/bin/env python3
"""Check the three startup fixtures and compile/remap only TradeLane; never launch Minecraft."""
from hashlib import sha256
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
from tempfile import mkdtemp
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[4] / 'work/forge-validation'
TRADE = 'rb_r67_uniform_trade_probe'
AUTHOR = f'config/resourcefulbees/honeycombs/{TRADE}.json'
PACK = 'datapacks/rb-r67-uniform-trades'
DRAW = f'{PACK}/data/resourcefulbees/trade_set/beekeeper/level_3.json'
META = f'{PACK}/pack.mcmeta'
CLASS = 'local/rb112/r67client/TradeLane'


def require(ok, message):
    if not ok:
        raise ValueError(message)


def fixtures():
    root = HERE / 'resources'
    files = {p.relative_to(root).as_posix(): p.read_bytes() for p in root.rglob('*') if p.is_file()}
    require(set(files) == {AUTHOR, DRAW, META}, 'Expected only the startup comb, draw and pack metadata')
    authored = json.loads(files[AUTHOR])
    require(authored == {'honeycomb': {'block': False, 'edible': False, 'tradeData': {
        'amount': 2, 'maxTrades': 7, 'xp': 5, 'reputationDiscount': {
            'type': 'minecraft:uniform', 'min': 0.125, 'max': 0.625}}}}, 'Wrong author fixture')
    require(json.loads(files[META])['pack']['pack_format'] == 3, 'Wrong pack format')
    r67 = VALIDATION / 'inputs/resourcefulbees-1.12.2-r67-0a6d83be.jar'
    require(sha256(r67.read_bytes()).hexdigest() == '0a6d83beb1a78c547393496e3b904182c28fceee8934e9317a16e2e6632bb1af',
            'Wrong R67 comparison JAR')
    with ZipFile(r67) as jar:
        top = 'resourcefulbees-port/trades/main/'
        stock = json.loads(jar.read(top + 'trade_set/beekeeper/level_3.json'))
        tag = json.loads(jar.read(top + 'tags/villager_trade/beekeeper/level_3.json'))
        require(len(set(tag['values'])) == 21 and all(TRADE not in entry for entry in jar.namelist() + tag['values']),
                'Unexpected stock L3 pool or private ID already shipped')
    require(stock['amount'] == 2 and stock['allow_duplicates'] is False
            and json.loads(files[DRAW]) == dict(stock, amount=64), 'The draw must change only the stock L3 amount')
    return files


def check():
    files = fixtures()
    tmp = VALIDATION / 'tmp'
    require(tmp.is_dir() and tmp.resolve(strict=True) == tmp, 'Use the existing, unlinked validation tmp root')
    cache = Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle').resolve(strict=True)
    mapped = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
    forge = cache / f'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/{mapped}/forge-{mapped}.jar'
    entries = (VALIDATION / 'coal-water-cycle-static/forge.cp').read_text(encoding='utf-8-sig').strip().split(os.pathsep)
    require(len(entries) > 3 and Path(entries[0]).resolve(strict=True) == forge, 'Unexpected cached Forge classpath')
    libs = [Path(p).resolve(strict=True) for p in entries[3:]]  # Never link FFD or rolling main.output.
    require(all(p.is_file() and p.is_relative_to(cache) and p.suffix == '.jar' for p in libs), 'Unexpected library')
    cp = os.pathsep.join(map(str, [forge, *libs]))
    special = cache / 'caches/forge_gradle/maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    mapping = VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg'
    java = Path('C:/Program Files/Java/jdk1.8.0_202/bin')
    work = Path(mkdtemp(prefix='r67-rb-trades-offline-', dir=tmp))
    identity = work.lstat()
    try:
        classes, home = work / 'classes', work / 'home'
        classes.mkdir()
        home.mkdir()
        paths = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(work)) | dict.fromkeys(
            ('USERPROFILE', 'HOME', 'APPDATA', 'LOCALAPPDATA'), str(home))
        drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *paths}
        env = {k: v for k, v in os.environ.items() if k.upper() not in drop} | paths
        flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={work}', f'-Duser.home={home}']
        kwargs = dict(cwd=work, env=env, check=True, timeout=60)
        version = subprocess.run([java / 'java.exe', *flags, '-version'], capture_output=True, **kwargs)
        require(b'version "1.8.0_202"' in version.stderr, 'Use Java 8u202')
        subprocess.run([java / 'javac.exe', *[f'-J{flag}' for flag in flags], '-proc:none', '-encoding', 'UTF-8',
                        '-cp', cp, '-d', classes, HERE / 'java' / f'{CLASS}.java'], **kwargs)
        raw, srg = work / 'lane-mcp.jar', work / 'lane-srg.jar'
        with ZipFile(raw, 'x') as jar:
            for p in sorted(classes.rglob('*.class')):
                jar.write(p, p.relative_to(classes).as_posix())
            for name, body in sorted(files.items()):
                jar.writestr(name, body)
        subprocess.run([java / 'java.exe', *flags, '-cp', f'{special}{os.pathsep}{cp}',
                        'net.md_5.specialsource.SpecialSource', '--live', '-i', raw, '-o', srg, '-m', mapping], **kwargs)
        with ZipFile(srg) as jar:
            lane, sender = (jar.read(f'{CLASS}{suffix}.class') for suffix in ('', '$CommandWitness'))
            require(all(c.startswith(b'\xca\xfe\xba\xbe\x00\x00\x00\x34') for c in (lane, sender))
                    and all(s in lane for s in (b'func_71556_a', b'func_70014_b', b'func_70934_b', b'func_72838_d',
                                                b'func_175733_a', b'func_186521_a', b'func_74760_g'))
                    and all(s in sender for s in (b'func_70003_b', b'func_184102_h', b'func_145747_a')),
                    'Expected Java 8 SRG command, world, villager, loot-cache and native NBT calls')
            require(jar.testzip() is None and all(jar.read(name) == body for name, body in files.items()),
                    'Remap lost or changed a startup fixture')
    finally:
        current = work.lstat()
        require(work.parent == tmp and work == work.resolve(strict=True) and os.path.samestat(identity, current)
                and stat.S_ISDIR(current.st_mode)
                and not getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
                f'Will not remove a changed scratch directory: {work}')
        shutil.rmtree(work)
    print('R67_TRADES_OFFLINE_OK: 3 startup fixtures; Java 8u202 compile and SRG remap; no client launched')


if __name__ == '__main__':
    check()
