"""Seal one offline Forge build. This never launches a game or reserves the live slot."""

import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile

REPO = Path(__file__).resolve().parents[2]
OUT = REPO.parent
VALIDATION = OUT.parent / 'work' / 'forge-validation'
RECEIPTS = VALIDATION / 'receipts'
BUILD = VALIDATION / 'port-build' / 'build'
CANDIDATE = BUILD / 'libs' / 'resourcefulbees-1.12.2-0.1.0-dev.jar'
BASELINE = OUT / 'ResourcefulBees-Vintage-Forge-1.12.2-r98.jar'
RUN_ID = os.environ.get('RB_ACCEPTANCE_RUN_ID', 'r99')
if not re.fullmatch(r'r[0-9]+', RUN_ID):
    raise ValueError(f'Invalid offline acceptance run id: {RUN_ID!r}')
RELEASE = OUT / f'ResourcefulBees-Vintage-Forge-1.12.2-{RUN_ID}.jar'
BASELINE_SHA = 'a200c190fa49235b8098895354c477ec5e5cb87eefddbc580b6514a402efd556'
FFD = VALIDATION / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
HISTORIC_UNTRACKED = {'?? src/openWorldLooseBeeSmoke/forgeWindowInput/', '?? src/r90WorkbenchJeiIndexAudit/'}
ALLOWED_TRACKED_DIRTY = {'docs/R99_V3_GAMEPLAY_PERSISTENCE.md'}
FFD_MIN = 'farmers_future_delight@[1.7.1,)'
R98_RECEIPT_SHA = '7f0830ebaf401bc288b92efb9125265a224ac5432d5b19d288b4c8d640715a2a'
SNBT_NAMES = 'com/teamresourceful/resourcefulbees/centrifuge/snbt-names.txt.gz'
SNBT_NAMES_SHA = '716073473117de4206bcbba3ce8f9d835c5380ce1e1a2990a4fc8348962d8353'
ZH_NAME = '缤纷蜜蜂：陈酿'
ZH_TABS = {'bees': '刷怪蛋', 'combs': '蜜脾', 'hives': '蜂巢', 'honey': '蜂蜜'}


def check(ok, reason):
    if not ok:
        raise ValueError(reason)


def path(name):
    return RECEIPTS / f'systems-ffd171-{RUN_ID}-{name}'


def file_sha(file):
    with file.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def pin(file):
    return {'path': file.as_posix(), 'bytes': file.stat().st_size, 'sha256': file_sha(file)}


def read_json(file):
    return json.loads(file.read_text(encoding='utf-8-sig'))


def write_json(file, value):
    file.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n', encoding='utf-8', newline='\n')


def git(*args):
    return subprocess.check_output(['git', '--no-optional-locks', '-C', str(REPO), *args]).decode('utf-8')


def source_state():
    statuses = git('status', '--porcelain', '--untracked-files=normal').splitlines()
    unexpected = []
    allowed_overrides = {}
    for line in statuses:
        if line in HISTORIC_UNTRACKED:
            continue
        status, separator, name = line[:2], line[2:3], line[3:]
        if separator == ' ' and name in ALLOWED_TRACKED_DIRTY and status == ' M':
            allowed_overrides[name] = {'status': status, 'sha256': file_sha(REPO / name)}
            continue
        unexpected.append(line)
    check(not unexpected, f'Commit or isolate unexpected inputs first: {sorted(unexpected)}')
    files = git('ls-files', '-z').rstrip('\0').split('\0')
    manifest = ''.join(f'{file_sha(REPO / f)}  {f}\n' for f in files).encode('utf-8')
    return git('rev-parse', 'HEAD').strip(), files, manifest, allowed_overrides


def check_ffd():
    record = pin(FFD)
    check(record['sha256'] == FFD_SHA, 'Unverified FFD original')
    with ZipFile(FFD) as z:
        check(any((m['modid'], m['version'], m['mcversion']) == ('farmers_future_delight', '1.7.1', '1.12.2')
                  for m in json.loads(z.read('mcmod.info'))), 'FFD must be 1.7.1 on Minecraft 1.12.2')
        check('assets/farmers_future_delight/blockstates/sculk_catalyst.json' in z.namelist(), 'Missing FFD sculk catalyst')
    return {**record, 'version': '1.7.1', 'file': 9983436, 'has_sculk_catalyst': True, 'runtime_min': FFD_MIN}


def freeze():
    ffd = check_ffd()
    head, files, manifest, overrides = source_state()
    path('sources.sha256').write_bytes(manifest)
    write_json(path('inputs.json'), {'commit': head, 'files': len(files), 'manifest': pin(path('sources.sha256')),
                                     'started': dt.datetime.now().astimezone().isoformat(), 'ffd': ffd,
                                     'tracked_worktree_overrides': overrides})
    print(f'Frozen {head[:8]}: {len(files)} tracked files; FFD 1.7.1 / 9983436')


def baseline_regression():
    receipt = RECEIPTS / 'systems-ffd171-r98-final.json'
    manifest = RECEIPTS / 'systems-ffd171-r98-test-xml.sha256'
    check(file_sha(receipt) == R98_RECEIPT_SHA, 'R98 test baseline receipt changed')
    test = read_json(receipt)['test']
    check(file_sha(manifest) == test['xml_manifest']['sha256'], 'R98 test baseline manifest changed')
    names = {line.split('  ', 1)[1] for line in manifest.read_text(encoding='utf-8').splitlines()}
    check(len(names) == test['suites'], 'Incomplete R98 test suite manifest')
    return test, names


def collect_tests(directory, expected_suites, expected_skips, minimum_tests, baseline_reports, started):
    totals = dict(tests=0, failures=0, errors=0, skipped=0)
    names = {}
    skips = []
    files = sorted(directory.glob('TEST-*.xml'))
    check(files, 'No Gradle test XML')
    missing = sorted(baseline_reports - {file.name for file in files})
    check(not missing, f'Baseline test suites no longer ran: {missing}')
    for file in files:
        check(file.stat().st_mtime >= started, f'Test report predates freeze: {file.name}')
        suite = ET.parse(file).getroot()
        name = suite.attrib['name']
        check(name not in names, f'Duplicate test suite: {name}')
        cases = suite.findall('testcase')
        names[name] = int(suite.attrib['tests'])
        check(names[name] == len(cases), f'Inconsistent test count: {name}')
        for key in totals:
            totals[key] += int(suite.attrib.get(key, '0'))
        for case in cases:
            check(case.find('failure') is None and case.find('error') is None, f'Failing test: {case.attrib}')
            if case.find('skipped') is not None:
                skips.append(case.attrib['classname'] + '.' + case.attrib['name'])
    check(totals['failures'] == totals['errors'] == 0, f'Test suite failures: {totals}')
    check(sorted(skips) == sorted(expected_skips) and len(skips) == totals['skipped'], f'Unexpected skipped tests: {skips}')
    check(totals['tests'] >= minimum_tests, f'Incomplete regression: {totals}')
    changed = {}
    for expected in expected_suites:
        matches = [v for k, v in names.items() if k == expected or k.endswith('.' + expected)]
        check(len(matches) == 1 and matches[0] > 0, f'Missing or ambiguous changed suite: {expected}')
        changed[expected] = matches[0]
    return {'suites': len(files), **totals, 'passed': totals['tests'] - totals['skipped'], 'skips': sorted(skips),
            'changed_suites': changed}, ''.join(f'{file_sha(p)}  {p.name}\n' for p in files)


def active_members(archive):
    names = archive.namelist()
    check(len(names) == len(set(names)), 'Duplicate package name')
    return {k for k in names if not k.endswith('/')}


def unfolded_manifest(body):
    return re.sub(r'\r+\n', '\n', body.decode('utf-8')).replace('\n ', '')


def compare_package(candidate, baseline):
    check(file_sha(baseline) == BASELINE_SHA, 'Incorrect R98 comparison JAR')
    with ZipFile(candidate) as z, ZipFile(baseline) as prev:
        current, previous = active_members(z), active_members(prev)
        check(z.testzip() is None, 'Corrupt candidate JAR')
        added, removed = sorted(current - previous), sorted(previous - current)
        changed = sorted(n for n in current & previous if z.read(n) != prev.read(n))
        resource_prefix = ('assets/', 'data/', 'resourcefulbees-port/')
        check(not any(n.startswith(resource_prefix) for n in added + removed + changed), 'Unexpected packaged asset/data change')
        jar_entry = 'com/teamresourceful/resourcefulbees/ResourcefulBees.class'
        check(FFD_MIN.encode() in z.read(jar_entry), 'Wrong runtime FFD requirement')
        check(not any(n.startswith(('net/minecraft/', 'net/minecraftforge/', 'xy177/', 'assets/farmers_future_delight/'))
                      for n in current), 'Third-party game or mod content entered the JAR')
        check(not any('Acceptance' in n or '/smoke/' in n for n in added), 'Validation sidecar entered the JAR')
        check('FMLCorePlugin: com.teamresourceful.resourcefulbees.core.HoneyBoatCorePlugin\n'
              in unfolded_manifest(z.read('META-INF/MANIFEST.MF')), 'Missing core plugin')
        check(any(m['modid'] == 'resourcefulbees' and m['name'] == 'Resourceful Bees: Vintage' and m['mcversion'] == '1.12.2'
                  for m in json.loads(z.read('mcmod.info'))), 'Wrong packaged mod identity')
        check(hashlib.sha256(z.read(SNBT_NAMES)).hexdigest() == SNBT_NAMES_SHA, 'Wrong packaged SNBT name table')
        zh = z.read('assets/resourcefulbees/lang/zh_cn.lang').decode('utf-8').splitlines()
        for k, expected in {'mod.resourcefulbees.name': ZH_NAME, 'itemGroup.resourcefulbees': ZH_NAME,
                            **{f'itemGroup.resourcefulbees.{k}': f'{ZH_NAME} | {v}' for k, v in ZH_TABS.items()}}.items():
            check([line for line in zh if line.startswith(k + '=')] == [f'{k}={expected}'],
                  f'Wrong packaged zh_cn value: {k}')
        return {'unchanged_resources': sum(n.startswith(resource_prefix) for n in current),
                'snbt_name_table_sha256': SNBT_NAMES_SHA, 'zh_creative_tabs': len(ZH_TABS),
                'added': added, 'removed': removed, 'changed': changed}


def seal(expected_suites):
    frozen = read_json(path('inputs.json'))
    head, files, manifest, overrides = source_state()
    check(head == frozen['commit'] and len(files) == frozen['files'] and manifest == path('sources.sha256').read_bytes()
          and pin(path('sources.sha256')) == frozen['manifest']
          and overrides == frozen.get('tracked_worktree_overrides', {}), 'Frozen inputs changed during validation')
    ffd = check_ffd()
    check(ffd == frozen['ffd'], 'FFD changed during validation')
    started = dt.datetime.fromisoformat(frozen['started']).timestamp()
    log_path, witness_path = path('build.log'), path('srg-linkage.log')
    for f in (CANDIDATE, log_path, witness_path):
        check(f.stat().st_mtime >= started, f'Artifact predates freeze: {f.name}')
    log = log_path.read_text(encoding='utf-8-sig', errors='replace')
    for line in ('> Task :test', '> Task :verifyFfdMapping', '> Task :reobfJar'):
        check(line in log.splitlines(), f'No fresh task witness: {line}')
    check('BUILD SUCCESSFUL' in log, 'Gradle did not finish successfully')
    witness = witness_path.read_text(encoding='utf-8-sig', errors='replace')
    check(re.search(r'PASS: common Forge transformer list linked 6 post-remap classes through LaunchWrapper; checked\s+13 transformed hook call\s+sites',
                    witness) and file_sha(CANDIDATE).upper() in witness, 'SRG check did not link all acceptance hook sites in the candidate')
    prior, baseline_reports = baseline_regression()
    tests, test_manifest = collect_tests(BUILD / 'test-results/test', expected_suites,
                                         prior['baseline_windows_skips'], prior['tests'], baseline_reports, started)
    path('test-xml.sha256').write_text(test_manifest, encoding='utf-8', newline='\n')
    diff = compare_package(CANDIDATE, BASELINE)
    check(diff['unchanged_resources'] == 1641, 'Unexpected resource member count')
    if RELEASE.exists():
        check(file_sha(RELEASE) == file_sha(CANDIDATE), 'Refusing to overwrite a different frozen R99 candidate')
    else:
        with CANDIDATE.open('rb') as source, RELEASE.open('xb') as target:
            shutil.copyfileobj(source, target)
    check(file_sha(RELEASE) == file_sha(CANDIDATE), 'Published candidate hash differs')
    data = {'status': 'offline_candidate_only', 'date': dt.datetime.now().astimezone().isoformat(),
            'java': '8u202', 'forge': '14.23.5.2859', 'ffd': ffd, 'inputs': pin(path('inputs.json')),
            'commit': head, 'source_files': len(files), 'test': tests, 'test_xml': pin(path('test-xml.sha256')),
            'build_log': pin(log_path), 'srg_linkage': pin(witness_path), 'jar': pin(RELEASE), 'diff_r98': diff}
    write_json(path('offline.json'), data)
    print(json.dumps({k: data[k] for k in ('commit', 'test', 'jar')}, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase', choices=('ffd', 'freeze', 'seal'))
    parser.add_argument('--suite', action='append', default=[])
    args = parser.parse_args()
    try:
        if args.phase == 'ffd':
            print(json.dumps(check_ffd(), indent=2))
        elif args.phase == 'freeze':
            freeze()
        else:
            check(args.suite, 'Name the changed JUnit suites before sealing')
            seal(args.suite)
    except (OSError, ValueError, KeyError, ET.ParseError) as exc:
        print(str(exc), file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
