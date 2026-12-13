"""Read-only, R88-specific recovery audit; this is not a slot owner or launcher."""

import argparse
from fnmatch import fnmatchcase
from hashlib import sha256
from io import BytesIO
import json
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
from zipfile import BadZipFile, ZipFile
from zlib import error as CorruptCompressedData


HERE = Path(__file__).absolute().parent
VALIDATION = HERE.parents[3] / 'work' / 'forge-validation'
POLICY = runpy.run_path(str(HERE.parent / 'smoke' / 'tools' / 'runtime_slot.py'))
SLOT, LEGACY_PATTERNS = POLICY['SLOT'], POLICY['LEGACY_PATTERNS']
RUN = 'r88-data-cold-ffd171-01'
RECEIPT, TRACE, EVIDENCE = f'{RUN}.json', f'{RUN}-trace.json', f'{RUN}-evidence'
# Independently published in docs/R88_DATA_COLD_REOPEN.md. A new receipt is not a new pin.
PINS = {
    RECEIPT: '6edae0b514e8e1ca348dd7d57e38cb1009f3d007a171748689937f9d6747944c',
    TRACE: '5e158adf4b4a6fd50d3985050c4f39614b76aceb0be88146bba5b9c3418c8b0f',
    'archive.json': '52d47e8ac53e7ebe4e2df25ba8252ec3bcc99433734655e1fa89088dacd1b3e5',
}
SCHEMA = 'rb-r88-data-cold-reopen/v1'
MARKERS = ('client.log', 'desktop.txt')
JSON_LIMIT, LOG_LIMIT, ZIP_LIMIT = 64 << 10, 1 << 20, 8 << 20
IO_ERRORS = (OSError, ValueError, BadZipFile, CorruptCompressedData, EOFError, RuntimeError)
EXIT = {'CLEAR': 0, 'ARCHIVE_VERIFIED': 0, 'ARCHIVED_INACTIVE': 2,
        'OCCUPIED_OR_ACTIVE': 3, 'BLOCKED': 4}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def ordinary(path, is_type, optional=False):
    """Do not use exists()/is_dir() here: dangling links are not absent."""
    try:
        info = path.lstat()
    except FileNotFoundError:
        if optional:
            return None
        raise
    require(is_type(info.st_mode) and not (
        getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
        f'Not an ordinary, non-reparse path: {path}')
    return info


def check_directory(path):
    require(path.is_absolute() and '..' not in path.parts, f'Not an absolute contained directory: {path}')
    for component in reversed((path, *path.parents)):
        ordinary(component, stat.S_ISDIR)
    require(path.resolve(strict=True) == path, f'Directory resolves outside its literal path: {path}')


def stamp(info):
    return (info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns) if info is not None else None


def read_file(path, limit, *, optional=False, digest=None):
    original = ordinary(path, stat.S_ISREG, optional)
    if original is None:
        return None
    require(0 < original.st_size <= limit, f'Empty or oversized evidence file: {path}')
    with path.open('rb') as stream:
        require(stamp(os.fstat(stream.fileno())) == stamp(original), f'Evidence changed before read: {path}')
        raw = stream.read(limit + 1)
        require(len(raw) == original.st_size and stamp(os.fstat(stream.fileno())) == stamp(original),
                f'Evidence changed while reading: {path}')
    require(stamp(ordinary(path, stat.S_ISREG)) == stamp(original), f'Evidence was replaced: {path}')
    require(digest is None or sha256(raw).hexdigest() == digest, f'SHA-256 mismatch: {path}')
    return raw


def pinned_json(path, pins):
    value = json.loads(read_file(path, JSON_LIMIT, digest=pins[path.name]))
    require(isinstance(value, dict), f'Invalid JSON object: {path}')
    return value


def digest_index(value):
    return isinstance(value, dict) and value and all(
        isinstance(digest, str) and re.fullmatch(r'[0-9a-f]{64}', digest) for digest in value.values())


def verify_zip(raw, expected):
    with ZipFile(BytesIO(raw)) as archive:
        entries = archive.infolist()
        names = {entry.filename for entry in entries}
        require(names == set(expected) and len(entries) == len({name.casefold() for name in names})
                and len(entries) <= 64 and sum(entry.file_size for entry in entries) <= (16 << 20),
                'Archived save ZIP has the wrong members, duplicates, or exceeds the audit budget')
        for entry in entries:
            require(entry.orig_filename == entry.filename and not entry.is_dir() and not entry.flag_bits & 1
                    and stat.S_IFMT(entry.external_attr >> 16) in (0, stat.S_IFREG)
                    and all(re.fullmatch(r'[A-Za-z0-9_.-]+', part) and not part.endswith('.')
                            for part in entry.filename.split('/')),
                    f'Unsafe member in archived save ZIP: {entry.filename!r}')
            require(sha256(archive.read(entry)).hexdigest() == expected[entry.filename],
                    f'Archived save ZIP member SHA-256 mismatch: {entry.filename}')


def verify_archive(root, pins):
    """This mode does not even stat the real run directory or slot."""
    receipts = root / 'receipts'
    evidence = receipts / EVIDENCE
    check_directory(evidence)
    receipt, trace = (pinned_json(receipts / name, pins) for name in (RECEIPT, TRACE))
    manifest = pinned_json(evidence / 'archive.json', pins)
    pid = manifest.get('jvm_pid')
    run = receipt.get('run')
    start, jvm_start, end = receipt.get('start_ms'), trace.get('jvm_start_ms'), receipt.get('end_ms')
    require(type(pid) is int and pid > 0 and isinstance(run, str) and re.fullmatch(r'[0-9a-f]{32}', run)
            and all(type(ts) is int for ts in (start, jvm_start, end)) and 0 < start <= jvm_start <= end,
            'Archived R88 reader identity or times are invalid')
    require(receipt.get('schema') == trace.get('schema') == SCHEMA
            and receipt.get('status') == 'PASS_COLD_REOPEN' and receipt.get('launch_attempted') is True
            and type(receipt.get('exit_code')) is int and receipt['exit_code'] == 0
            and receipt.get('trace') == {'path': TRACE, 'sha256': pins[TRACE]}
            and trace.get('run') == run and trace.get('status') == 'COMPLETE' and trace.get('detached') is True
            and trace.get('ffd') == '1.7.1' and isinstance(trace.get('jvm'), str)
            and re.fullmatch(rf'{pid}@[^@\s]+', trace['jvm']),
            'The known R88 receipt and trace do not attest a completed FFD 1.7.1 reader')
    writer = receipt.get('writer')
    require(manifest.get('schema') == 'rb-r88-cold-reader-archive/v1'
            and manifest.get('status') == 'ARCHIVED_BEFORE_REMOVAL'
            and manifest.get('slot') == str(root / 'run' / SLOT)
            and manifest.get('receipt_sha256') == pins[RECEIPT] and manifest.get('trace_sha256') == pins[TRACE]
            and manifest.get('reader_run') == run and type(manifest.get('exit_code')) is int
            and manifest['exit_code'] == 0 and isinstance(writer, dict)
            and manifest.get('frozen_writer_sha256') == writer.get('zip_sha256'),
            'Archive is not sealed for this slot, reader and frozen writer')
    files, members = manifest.get('files_sha256'), manifest.get('zip_members_sha256')
    require(digest_index(files) and set(files) == {*MARKERS, 'reader-save.zip'} and digest_index(members),
            'Invalid sealed archive digest index')
    desktop = read_file(evidence / 'desktop.txt', LOG_LIMIT, digest=files['desktop.txt']).decode('utf-8')
    lines = desktop.splitlines()
    require(receipt.get('desktop') == desktop
            and [line for line in lines if line.startswith('Private child PID:')] == [f'Private child PID: {pid}']
            and [line for line in lines if line.startswith('Private child exit:')] == ['Private child exit: 0'],
            'External exit witness does not match the archived R88 reader PID and zero exit')
    read_file(evidence / 'client.log', LOG_LIMIT, digest=files['client.log'])
    verify_zip(read_file(evidence / 'reader-save.zip', ZIP_LIMIT, digest=files['reader-save.zip']), members)
    return {'manifest': str(evidence / 'archive.json'), 'reader_run': run, 'reader_pid': pid,
            'reader_exit_ms': end, 'zip_members': len(members)}, files


def inventory():
    """CIM is local and read-only; command lines are never printed or saved."""
    require(os.name == 'nt' and 'SystemRoot' in os.environ, 'Windows local process inventory is required')
    powershell = Path(os.environ['SystemRoot']) / 'System32/WindowsPowerShell/v1.0/powershell.exe'
    script = r"""
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
$items = @(Get-CimInstance -ClassName Win32_Process | ForEach-Object {
    [pscustomobject]@{
        pid = [long]$_.ProcessId
        name = [string]$_.Name
        command = [string]$_.CommandLine
        image = [string]$_.ExecutablePath
        created_ms = if ($_.CreationDate) { ([DateTimeOffset]$_.CreationDate).ToUnixTimeMilliseconds() }
    }
})
ConvertTo-Json -InputObject $items -Compress
"""
    try:
        output = subprocess.run([str(powershell), '-NoProfile', '-NonInteractive', '-Command', script],
                                stdin=subprocess.DEVNULL, capture_output=True, encoding='utf-8',
                                check=True, timeout=15)
        rows = json.loads(output.stdout)
    except (OSError, subprocess.SubprocessError, ValueError):
        raise ValueError('Local Win32_Process inventory failed or timed out') from None
    require(isinstance(rows, list) and any(isinstance(row, dict) and row.get('pid') == os.getpid() for row in rows),
            'Local Win32_Process inventory did not include the auditor')
    return rows


def scan_processes(rows):
    require(isinstance(rows, list), 'Invalid process inventory')
    by_pid, references, java = {}, [], []
    slot_token = re.compile(rf'(?<![\w.-]){re.escape(SLOT.casefold())}(?=$|[\\\s"\'])')
    for row in rows:
        require(isinstance(row, dict) and type(row.get('pid')) is int and row['pid'] not in by_pid
                and all(isinstance(row.get(key), str) for key in ('name', 'command', 'image'))
                and (row.get('created_ms') is None or type(row['created_ms']) is int),
                'Invalid or duplicate process inventory row')
        pid = row['pid']
        by_pid[pid] = row
        text = (row['command'] + '\n' + row['image']).replace('/', '\\').casefold()
        if slot_token.search(text) or any(wrapper in text for wrapper in (
                'win_private_desktop.py', r'r81datasmoke\coldreopen\run.py')):
            references.append(pid)
        if row['name'].casefold() in ('java', 'javaw', 'java.exe', 'javaw.exe'):
            java.append(pid)
    return by_pid, sorted(references), sorted(java)


def observe_slot(slot):
    check_directory(slot.parent)
    for entry in slot.parent.iterdir():
        require(not any(fnmatchcase(entry.name.casefold(), pattern) for pattern in LEGACY_PATTERNS),
                f'Legacy validation entry blocks the single slot: {entry}')
    return stamp(ordinary(slot, stat.S_ISDIR, optional=True))


def classify(root, *, snapshot=inventory, pins=PINS, archive_only=False):
    slot = root / 'run' / SLOT

    def result(state, **fields):
        return {'state': state, 'slot': str(slot), **fields}

    try:
        if archive_only:
            proof, _ = verify_archive(root, pins)
            return result('ARCHIVE_VERIFIED', archive=proof)
        before = observe_slot(slot)
        rows, references, java = scan_processes(snapshot())
        if references:
            return result('OCCUPIED_OR_ACTIVE', reason='Process mentions slot or known launch wrapper', pids=references)
        if before is not None:
            proof, files = verify_archive(root, pins)
            pid = proof['reader_pid']
            if pid in rows:
                created = rows[pid].get('created_ms')
                # Only a process demonstrably started after the archived exit is PID reuse.
                if created is None or created <= proof['reader_exit_ms'] + 2000:
                    return result('OCCUPIED_OR_ACTIVE', reason='Archived reader PID has no proven reuse', pids=[pid])
        if java:
            return result('BLOCKED', reason='Cannot establish that the sampled Java processes are unrelated', pids=java)
        if before is None:
            require(observe_slot(slot) is None, 'Slot appeared during audit; recheck')
            return result('CLEAR')
        check_directory(slot)
        require(stamp(ordinary(slot, stat.S_ISDIR)) == before, 'Slot changed before marker checks; recheck')
        for name in MARKERS:
            read_file(slot / name, LOG_LIMIT, digest=files[name])
        for name in (RECEIPT, TRACE):
            read_file(slot / f'{name}.draft', JSON_LIMIT, optional=True, digest=pins[name])
        require(observe_slot(slot) == before, 'Slot changed during audit; recheck')
        return result('ARCHIVED_INACTIVE', archive=proof, operator_review_target=str(slot))
    except IO_ERRORS as error:
        return result('BLOCKED', reason=str(error))


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--archive-only', action='store_true', help='Verify external R88 evidence without looking at the slot')
    args = cli.parse_args(argv)
    report = classify(VALIDATION, archive_only=args.archive_only)
    print(json.dumps(report, indent=2))
    return EXIT[report['state']]


if __name__ == '__main__':
    raise SystemExit(main())
