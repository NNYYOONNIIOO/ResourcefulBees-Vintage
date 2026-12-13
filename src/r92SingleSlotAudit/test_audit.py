"""Cheap synthetic filesystem/Win32 fixtures; never pass the real slot to audit."""

from hashlib import sha256
from io import BytesIO
import json
import os
from pathlib import Path
import shutil
import stat
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import audit as A


PID, EXIT_MS = 9112, 20000
READER = '1' * 32
WRITER_SHA = '2' * 64
DESKTOP = f'Private child PID: {PID}\r\nPrivate child exit: 0\r\n'
LOG = b'synthetic client log\n'


def put_json(path, value):
    raw = json.dumps(value).encode()
    path.write_bytes(raw)
    return sha256(raw).hexdigest()


def process(pid, *, name='python.exe', command='', image='', created_ms=None):
    return dict(pid=pid, name=name, command=command, image=image, created_ms=created_ms)


class SingleSlotAuditTest(unittest.TestCase):
    def setUp(self):
        self.owner = Path(__file__).absolute().parent
        A.check_directory(self.owner)
        self.root = Path(tempfile.mkdtemp(prefix='audit-fixture-', dir=self.owner))
        self.addCleanup(self.remove_fixture, self.root, self.root.lstat())
        self.scratch = self.root / 'run'
        self.scratch.mkdir()
        self.slot = self.scratch / A.SLOT
        self.receipts = self.root / 'receipts'
        self.evidence = self.receipts / A.EVIDENCE
        self.pins = A.PINS.copy()

    def remove_fixture(self, path, owned):
        A.check_directory(path)
        A.require(path.parent == self.owner and path.name.startswith('audit-fixture-')
                  and os.path.samestat(A.ordinary(path, stat.S_ISDIR), owned),
                  f'Refusing to remove anything but the owned synthetic fixture: {path}')
        shutil.rmtree(path)

    def evidence_for_reader(self, *, zip_entries=None, manifest_updates=None, markers=True):
        self.evidence.mkdir(parents=True)
        self.pins[A.TRACE] = put_json(self.receipts / A.TRACE, {
            'schema': A.SCHEMA, 'run': READER, 'jvm': f'{PID}@fixture', 'jvm_start_ms': 12000,
            'status': 'COMPLETE', 'detached': True, 'ffd': '1.7.1',
        })
        self.pins[A.RECEIPT] = put_json(self.receipts / A.RECEIPT, {
            'schema': A.SCHEMA, 'run': READER, 'start_ms': 10000, 'end_ms': EXIT_MS, 'exit_code': 0,
            'status': 'PASS_COLD_REOPEN', 'launch_attempted': True, 'desktop': DESKTOP,
            'trace': {'path': A.TRACE, 'sha256': self.pins[A.TRACE]}, 'writer': {'zip_sha256': WRITER_SHA},
        })
        evidence_files = {'client.log': LOG, 'desktop.txt': DESKTOP.encode()}
        for name, raw in evidence_files.items():
            (self.evidence / name).write_bytes(raw)
        zip_entries = zip_entries or {'level.dat': b'fake', 'region/r.0.0.mca': b'not-a-world'}
        zip_path = self.evidence / 'reader-save.zip'
        with ZipFile(zip_path, 'x') as archive:
            for name, raw in zip_entries.items():
                archive.writestr(name, raw)
        evidence_files['reader-save.zip'] = zip_path.read_bytes()
        self.pins['archive.json'] = put_json(self.evidence / 'archive.json', {
            'schema': 'rb-r88-cold-reader-archive/v1', 'slot': str(self.slot), 'reader_run': READER,
            'status': 'ARCHIVED_BEFORE_REMOVAL', 'jvm_pid': PID, 'exit_code': 0,
            'receipt_sha256': self.pins[A.RECEIPT], 'trace_sha256': self.pins[A.TRACE],
            'frozen_writer_sha256': WRITER_SHA,
            'files_sha256': {name: sha256(raw).hexdigest() for name, raw in evidence_files.items()},
            'zip_members_sha256': {name: sha256(raw).hexdigest() for name, raw in zip_entries.items()},
            **(manifest_updates or {}),
        })
        if markers:
            self.slot.mkdir()
            (self.slot / 'client.log').write_bytes(LOG)
            (self.slot / 'desktop.txt').write_bytes(DESKTOP.encode())

    def expect(self, state, *processes, reason=None, archive_only=False, snapshot=None):
        result = A.classify(self.root, pins=self.pins, archive_only=archive_only,
                            snapshot=snapshot if snapshot is not None else lambda: list(processes))
        self.assertEqual(result['state'], state, result)
        self.assertEqual(result['slot'], str(self.slot))
        if reason:
            self.assertIn(reason, result['reason'])
        if state != 'ARCHIVED_INACTIVE':
            self.assertNotIn('operator_review_target', result)
        return result

    def test_absence_is_clear_repeatably_without_old_receipts(self):
        self.assertEqual(self.expect('CLEAR'), self.expect('CLEAR'))
        self.assertEqual(list(self.scratch.iterdir()), [])
        self.assertFalse(self.receipts.exists())

    def test_active_wrapper_with_relative_mixed_case_slot_and_no_archive(self):
        self.slot.mkdir()
        report = self.expect('OCCUPIED_OR_ACTIVE', process(999, command='launch --path="run/RB-ACTIVE-INSTANCE/client"'))
        self.assertEqual(report['pids'], [999])
        self.assertNotIn('command', report)

    def test_known_wrapper_blocks_even_before_slot_exists(self):
        self.expect('OCCUPIED_OR_ACTIVE', process(999, command='python win_private_desktop.py hidden-spec.json'))

    def test_suffix_of_slot_name_is_not_a_slot_reference(self):
        self.expect('CLEAR', process(999, command='some-tool rb-active-instance-backup'))

    def test_missing_inventory_and_opaque_java_fail_closed(self):
        def unavailable():
            raise TimeoutError('synthetic CIM timeout')
        self.expect('BLOCKED', snapshot=unavailable, reason='synthetic CIM timeout')
        self.expect('BLOCKED', process(999, name='javaw.exe'), reason='Java processes')
        self.expect('BLOCKED', snapshot=lambda: [{}], reason='Invalid or duplicate process')

    def test_legacy_blocker_and_non_directory_are_not_clear(self):
        legacy = self.scratch / 'rb-minecraft-retained'
        legacy.mkdir()
        self.expect('BLOCKED', reason='Legacy validation entry')
        legacy.rmdir()
        self.slot.write_text('not a slot directory', encoding='utf-8')
        self.expect('BLOCKED', reason='Not an ordinary')

    def test_slot_appearing_after_process_snapshot_is_not_clear(self):
        def reserve_between_reads():
            self.slot.mkdir()
            return []
        self.expect('BLOCKED', snapshot=reserve_between_reads, reason='Slot appeared')

    def test_unrecognized_occupied_slot_remains_blocked(self):
        self.slot.mkdir()
        self.expect('BLOCKED', reason='receipts')

    def test_archive_only_ignores_slot_and_processes(self):
        self.evidence_for_reader(markers=False)
        with patch.object(A, 'observe_slot', side_effect=AssertionError('looked at real-slot code path')):
            report = self.expect('ARCHIVE_VERIFIED', archive_only=True, snapshot=lambda: self.fail('queried processes'))
        self.assertEqual(report['archive']['zip_members'], 2)
        self.assertFalse(self.slot.exists())

    def test_archived_inactive_is_still_present_and_not_clear(self):
        self.evidence_for_reader()
        first = self.expect('ARCHIVED_INACTIVE')
        self.assertEqual(first, self.expect('ARCHIVED_INACTIVE'))
        self.assertEqual(first['operator_review_target'], str(self.slot))
        self.assertEqual(A.EXIT[first['state']], 2)
        self.assertEqual((self.slot / 'client.log').read_bytes(), LOG)

    def test_clear_after_synthetic_review_leaves_all_external_evidence_replayable(self):
        self.evidence_for_reader()
        proof = self.expect('ARCHIVED_INACTIVE')['archive']
        # Model an operator removing only the two ordinary fixture files, never the shared slot.
        for name in A.MARKERS:
            (self.slot / name).unlink()
        self.slot.rmdir()
        self.expect('CLEAR')
        self.assertEqual(self.expect('ARCHIVE_VERIFIED', archive_only=True)['archive'], proof)
        self.expect('CLEAR')

    def test_pid_ambiguity_and_pid_reuse(self):
        self.evidence_for_reader()
        for created in (None, 12000, EXIT_MS + 2000):
            with self.subTest(created=created):
                self.expect('OCCUPIED_OR_ACTIVE', process(PID, created_ms=created), reason='no proven reuse')
        self.expect('ARCHIVED_INACTIVE', process(PID, created_ms=EXIT_MS + 2001))
        self.expect('OCCUPIED_OR_ACTIVE', process(PID, created_ms=EXIT_MS + 2001, image=str(self.slot / 'launcher.exe')))

    def test_draft_hardlinks_are_accepted_but_never_replace_publication(self):
        self.evidence_for_reader()
        for name in (A.RECEIPT, A.TRACE):
            (self.slot / f'{name}.draft').hardlink_to(self.receipts / name)
        self.expect('ARCHIVED_INACTIVE')
        (self.receipts / A.RECEIPT).unlink()
        self.expect('BLOCKED', reason=A.RECEIPT)
        self.assertTrue((self.slot / f'{A.RECEIPT}.draft').is_file())

    def test_mismatched_local_draft_blocks(self):
        self.evidence_for_reader()
        (self.slot / f'{A.TRACE}.draft').write_bytes(b'unpublished data')
        self.expect('BLOCKED', reason='SHA-256 mismatch')

    def test_manifest_draft_without_final_manifest_blocks(self):
        self.evidence_for_reader()
        manifest = self.evidence / 'archive.json'
        (self.evidence / 'archive.json.draft').write_bytes(manifest.read_bytes())
        manifest.unlink()
        self.expect('BLOCKED', reason='archive.json')

    def test_modified_archived_zip_or_receipt_blocks_before_reuse(self):
        self.evidence_for_reader()
        path = self.evidence / 'reader-save.zip'
        path.write_bytes(path.read_bytes() + b'changed')
        self.expect('BLOCKED', reason='SHA-256 mismatch')
        (self.receipts / A.TRACE).write_bytes(b'{}')
        self.expect('BLOCKED', reason=A.TRACE)

    def test_stale_published_archive_cannot_certify_replaced_slot(self):
        self.evidence_for_reader()
        (self.slot / 'client.log').write_bytes(b'different occupant')
        self.expect('BLOCKED', reason='SHA-256 mismatch')

    def test_manifest_for_other_slot_refused_even_if_its_hash_is_known(self):
        self.evidence_for_reader(manifest_updates={'slot': str(self.scratch)})
        self.expect('BLOCKED', reason='not sealed for this slot')

    def test_zip_escapes_duplicates_and_member_hash_mismatch_are_rejected(self):
        # The pinned manifest still has to match the actual safe names and raw member hashes.
        for entries, index, error in [
                ({'../out.dat': b'x'}, None, 'Unsafe member'),
                ({'C:/out.dat': b'x'}, None, 'Unsafe member'),
                ({'level.dat': b'x', 'LEVEL.DAT': b'y'}, None, 'duplicates'),
                ({'level.dat': b'x'}, {'level.dat': '0' * 64}, 'member SHA-256 mismatch')]:
            with self.subTest(entries=entries):
                stream = BytesIO()
                with ZipFile(stream, 'w') as archive:
                    for name, raw in entries.items():
                        archive.writestr(name, raw)
                expected = index or {name: sha256(raw).hexdigest() for name, raw in entries.items()}
                with self.assertRaisesRegex(ValueError, error):
                    A.verify_zip(stream.getvalue(), expected)

    def test_reparse_parent_slot_and_marker_refused(self):
        self.evidence_for_reader()
        real_lstat = Path.lstat
        for reparse_path in (self.root, self.scratch, self.slot, self.evidence, self.slot / 'client.log'):
            def lstat(path):
                info = real_lstat(path)
                if path == reparse_path:
                    return SimpleNamespace(st_mode=info.st_mode, st_file_attributes=stat.FILE_ATTRIBUTE_REPARSE_POINT)
                return info
            with self.subTest(path=reparse_path.name), patch.object(Path, 'lstat', lstat):
                self.expect('BLOCKED', reason='Not an ordinary, non-reparse path')


if __name__ == '__main__':
    unittest.main()
