"""Offline cache-lookup tests using only small synthetic files in this subtree."""
from contextlib import redirect_stderr, redirect_stdout
from hashlib import sha1, sha256
from io import StringIO
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import reuse_reference_inputs as r

HERE = Path(__file__).resolve().parent


def put(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else json.dumps(data).encode('utf-8'))
    return path


def object_info(data):
    return {'hash': sha1(data).hexdigest(), 'size': len(data)}


class InputReuseTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix='reuse-test-', dir=HERE)
        self.root = Path(folder.name).resolve(strict=True)
        self.assertEqual(self.root.parent, HERE)
        self.addCleanup(self.discard, folder)
        self.first, self.second = self.root / 'old profile', self.root / 'other cache'
        self.index = self.root / 'trusted-index.json'
        self.meta = self.root / 'manifest.json'
        self.client = self.second / 'versions' / r.MC / f'{r.MC}.jar'

    def discard(self, folder):
        self.assertEqual(Path(folder.name).resolve(strict=True).parent, HERE)
        folder.cleanup()

    def fixture(self, client_classes=True):
        self.client.parent.mkdir(parents=True, exist_ok=True)
        with ZipFile(self.client, 'w') as jar:
            jar.writestr('version.json', json.dumps({'id': r.MC}))
            for name in sorted(r.CLIENT_CLASSES if client_classes else {'net/minecraft/server/Main.class'}):
                jar.writestr(name, b'not executable')
        self.cached, self.uncached = b'asset cached', b'asset absent'
        a, b = object_info(self.cached), object_info(self.uncached)
        put(self.index, {'objects': {'one': a, 'alias': a, 'two': b}})
        self.dependency = {'path': 'example/lib/dep.jar', 'sha1': sha1(b'lib').hexdigest(), 'size': 3}
        put(self.first / 'libraries' / self.dependency['path'], b'lib')
        put(self.meta, {'id': r.MC, 'mainClass': r.MOJANG_MAIN, 'javaVersion': {'majorVersion': 25},
                        'downloads': {'client': {'sha1': r.digest(self.client, 'sha1'), 'size': self.client.stat().st_size}},
                        'assetIndex': {'id': r.INDEX_ID, 'sha1': r.digest(self.index, 'sha1'), 'size': self.index.stat().st_size},
                        'libraries': [{'name': 'example:dep:1', 'downloads': {'artifact': self.dependency}},
                                      {'name': 'linux only', 'rules': [{'action': 'allow', 'os': {'name': 'linux'}}]}]})
        self.enterContext(patch.multiple(r, MANIFEST_SHA256=sha256(self.meta.read_bytes()).hexdigest(),
                                         CLIENT_SHA1=r.digest(self.client, 'sha1'), CLIENT_SIZE=self.client.stat().st_size,
                                         INDEX_SHA1=r.digest(self.index, 'sha1'), INDEX_SIZE=self.index.stat().st_size))

    def report(self, index=None):
        return r.plan(self.meta, [self.first, self.second], index=index, details=True)

    def stash(self, root, expected, actual):
        h = sha1(expected).hexdigest()
        return put(root / 'assets/objects' / h[:2] / h, actual)

    def test_reuse_exact_client_in_place_and_only_windows_manifest_artifacts(self):
        self.fixture()
        bad = put(self.first / self.client.relative_to(self.second), b'mislabelled server')
        plan = self.report()
        self.assertEqual(plan['official_client']['source'], str(self.client))
        self.assertEqual(plan['rejected_client_candidates'][0]['source'], str(bad))
        self.assertEqual(plan['preflight_input_flags'], ['--version-json', str(self.meta), '--client-jar', str(self.client)])
        self.assertEqual(plan['mojang_windows_libraries_only']['verified'], 1)
        self.assertEqual(plan['capture'], 'not_run')
        self.assertEqual(plan['runtime'], 'not_checked_requires_fixed_moddev_baseline')

    def test_client_classes_required_even_if_bytes_match_test_pins(self):
        self.fixture(client_classes=False)
        plan = self.report()
        self.assertIsNone(plan['preflight_input_flags'])
        self.assertIn('missing Minecraft client entry classes', plan['rejected_client_candidates'][0]['reason'])

    def test_matching_version_label_does_not_accept_a_different_manifest(self):
        self.fixture()
        self.meta.write_bytes(self.meta.read_bytes() + b'\n')
        with self.assertRaisesRegex(ValueError, 'not the fixed Mojang version manifest'):
            self.report()

    def test_34_file_name_alone_does_not_accept_an_older_index(self):
        self.fixture()
        old = put(self.first / 'assets/indexes/34.json', {'objects': {'one': object_info(self.cached)}})
        self.stash(self.first, self.cached, self.cached)
        assets = self.report()['assets']
        self.assertEqual(assets['state'], 'fixed_index_not_found')
        self.assertEqual(assets['unaccepted_indexes'][0]['source'], str(old))
        self.assertNotIn('missing_bytes', assets)  # Cannot estimate the exact shortage without the right index.

    def test_pinned_index_deduplicates_and_reuses_only_content_matching_objects(self):
        self.fixture()
        self.stash(self.first, self.cached, b'x' * len(self.cached))
        usable = self.stash(self.second, self.cached, self.cached)
        assets = self.report(self.index)['assets']
        self.assertEqual(assets['index']['variant'], 'fixed_mojang')
        self.assertEqual(assets['state'], 'objects_missing')
        self.assertEqual(assets['verified'], 1)
        self.assertEqual(assets['reuse'][0]['source'], str(usable))
        self.assertEqual(assets['missing'], 1)
        self.assertEqual(assets['missing_bytes'], len(self.uncached))
        self.assertEqual(assets['missing_inputs'][0]['sha1'], sha1(self.uncached).hexdigest())

    def test_selects_official_over_archive_unless_archive_is_explicit(self):
        self.fixture()
        archive = put(self.first / 'assets/indexes/34.json', {'objects': {'archive': object_info(self.cached)}})
        put(self.second / 'assets/indexes/34.json', self.index.read_bytes())
        self.stash(self.first, self.cached, self.cached)
        with patch.multiple(r, ARCHIVE_INDEX_SHA1=r.digest(archive, 'sha1'), ARCHIVE_INDEX_ENTRIES=1):
            self.assertEqual(self.report()['assets']['index']['variant'], 'fixed_mojang')
            historical = self.report(archive)['assets']
            self.assertEqual(historical['index']['variant'], 'archived_moddev')
            self.assertEqual(historical['state'], 'reusable_objects')

    def test_cli_exit_zero_only_means_verified_vanilla_client(self):
        self.fixture()
        argv = ['--manifest', str(self.meta), '--launcher-root', str(self.second), '--asset-root', str(self.root)]
        out = StringIO()
        with redirect_stdout(out), redirect_stderr(StringIO()):
            self.assertEqual(r.main(argv), 0)
        plan = json.loads(out.getvalue())
        self.assertEqual(plan['assets']['state'], 'fixed_index_not_found')
        self.assertIn('requires_fixed_moddev', plan['runtime'])
        self.client.unlink()
        with redirect_stdout(StringIO()):
            self.assertEqual(r.main(argv), 2)


if __name__ == '__main__':
    unittest.main(verbosity=2)
