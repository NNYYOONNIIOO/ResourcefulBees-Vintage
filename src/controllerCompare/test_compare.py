"""Synthetic, offline comparator tests; never provide their files as client evidence."""
import argparse
from copy import deepcopy
from contextlib import contextmanager, redirect_stderr, redirect_stdout
from hashlib import sha256
from io import BytesIO, StringIO
import json
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import patch

from PIL import Image, PngImagePlugin

import compare as c


def png(display, color, note=None):
    meta = PngImagePlugin.PngInfo()
    if note is not None:
        meta.add_text('synthetic', note)
    out = BytesIO()
    Image.new('RGB', display, color).save(out, format='PNG', pnginfo=meta, compress_level=1)
    return out.getvalue()


def hash_to(path, content):
    path.write_bytes(content)
    return sha256(content).hexdigest()


def write_json(path, data):
    path.write_text(json.dumps(data), encoding='utf-8')


class CompareTest(unittest.TestCase):
    root: Path

    def setUp(self):
        self.case = self.root / self._testMethodName
        self.case.mkdir()
        self.make_forge()
        self.ref = self.case / '26.3.json'
        self.ref_pics = self.ref.with_name('26.3-screenshots')
        self.ref_pics.mkdir()
        self.ref_png = png(c.PROFILES['full'], (32, 37, 44))
        self.scenario = c.SHOTS[0]
        self.robj = {
            'schema': c.REFERENCE_SCHEMA, 'capture': 'minecraft-client', 'fixture': c.FIXTURE,
            'minecraft': '26.3', 'neoforge': c.NEOFORGE, 'resourcefulbees': c.UPSTREAM_VERSION,
            'screen_source_sha256': c.SCREEN_SOURCE_SHA, 'olympus_sha256': c.OLYMPUS_SHA,
            'profile': 'full', 'display': [1024, 768], 'gui_scale': 2, 'language': 'en_us',
            'client_log': self.log('startup.log', f'Synthetic only: [Render thread/INFO] {c.NEOFORGE} {c.UPSTREAM_VERSION}\n'),
            'layout': {'canvas': [128, 42, 256, 300]}, 'screenshots': {},
        }
        self.add_ref(self.scenario)

    def make_forge(self, profile='full'):
        self.forge = self.case / 'forge.json'
        display = c.PROFILES[profile]
        self.forge_png = png(display, (32, 36, 44))
        captures = self.forge.with_name('forge-screenshots')
        captures.mkdir(exist_ok=True)
        self.fobj = {
            'forge': c.FORGE, 'ffd_version': c.FFD, 'ffd_file': c.FFD_FILE, 'display': list(display), 'gui_scale': 2,
            'compact': profile == 'compact', 'passed': True, 'launch_attempted': True, 'child_exit_confirmed': True, 'world_saved': True,
            'exit_code': 0, 'error': None, 'verdict': c.forge_verdict(display), 'level_dat_sha256': 'a' * 64,
            'desktop_witness': 'Private child PID: 1234\r\nPrivate child exit: 0\r\n',
            'screenshot_directory': r'D:\synthetic\forge-screenshots',
            'input_sha256': {f'farmers-future-delight-1637097-{c.FFD_FILE}.jar': c.FFD_SHA, 'forge-installer.jar': c.INSTALLER_SHA,
                             'olympus-neoforge-26.3-1.9.5.jar': c.OLYMPUS_SHA, 'resourcefulbees-1.12.2-synthetic.jar': 'b' * 64,
                             'rb-colony-gui-probe.jar': 'c' * 64},
            'screenshots': {name: hash_to(captures / name, png(display, (34, 36, 44)) if name == c.SHOTS[3] else self.forge_png)
                            for name in c.SHOTS},
        }
        write_json(self.forge, self.fobj)

    def log(self, name, content):
        return {'file': name, 'sha256': hash_to(self.case / name, content.encode('utf-8'))}

    def add_ref(self, name, image=None, state='matched'):
        self.robj['screenshots'][name] = {
            'sha256': hash_to(self.ref_pics / name, self.ref_png if image is None else image),
            'state': state, 'note': 'Synthetic comparator fixture, not a capture.',
        }
        write_json(self.ref, self.robj)

    def forge_review(self, **overrides):
        path = self.case / 'forge-04-review.json'
        write_json(path, {'schema': c.FORGE_REVIEW_SCHEMA, 'receipt_sha256': sha256(self.forge.read_bytes()).hexdigest(),
                          'screenshot_sha256': self.fobj['screenshots'][c.SHOTS[3]], 'visible': c.AUTO_VISIBLE,
                          'reviewer': 'Synthetic test', 'note': 'Not a capture or actual review.', **overrides})
        return path

    def report(self, review=None):
        write_json(self.ref, self.robj)
        return c.profile_report('full', self.forge, self.ref, review)

    def test_forge_only_cannot_pass_required_reference(self):
        report = self.case / 'out.json'
        args = ['--forge-full', str(self.forge), '--output', str(report), '--require-reference']
        with redirect_stdout(StringIO()), redirect_stderr(StringIO()):
            self.assertEqual(c.main(args), 2)
            self.assertEqual(c.main(args), 1)  # No report overwrite.
        data = json.loads(report.read_text(encoding='utf-8'))
        profile = data['profiles']['full']
        self.assertEqual(profile['evidence'], 'forge_only')
        self.assertEqual(profile['paired_frames'], 0)
        self.assertFalse(any('pixels' in f for f in profile['frames'].values()))

    def test_capture_policy_is_supported_but_does_not_override_stale_pixels(self):
        legacy = self.report()
        self.assertFalse(legacy['forge']['probe_reports_fresh_frame_and_fixture_toast_clear'])
        self.fobj['verdict'] += c.FORGE_CAPTURE_SUFFIX
        write_json(self.forge, self.fobj)
        witnessed = self.report()
        self.assertTrue(witnessed['forge']['probe_reports_fresh_frame_and_fixture_toast_clear'])
        self.assertNotEqual(witnessed['caveats'], legacy['caveats'])
        self.assertEqual(witnessed['frames'][c.SHOTS[3]]['status'], 'forge_checkpoint_unwitnessed')
        self.fobj['verdict'] += '; unknown extra witness'
        write_json(self.forge, self.fobj)
        with self.assertRaisesRegex(c.EvidenceError, 'full controller probe verdict'):
            self.report()

    def test_nonzero_child_exit_in_witness_rejected(self):
        self.fobj['desktop_witness'] += 'Private child exit: 4\n'
        write_json(self.forge, self.fobj)
        with self.assertRaisesRegex(c.EvidenceError, 'unique clean exit'):
            self.report()

    def test_copy_and_reencoded_forge_capture_rejected(self):
        for image in [self.forge_png, png(c.PROFILES['full'], (32, 36, 44), 'different PNG metadata')]:
            with self.subTest(same_file=image == self.forge_png):
                self.add_ref(self.scenario, image)
                with self.assertRaisesRegex(c.EvidenceError, 'relabelled'):
                    self.report()

    def test_matched_checkpoints_cannot_reuse_reencoded_reference_frame(self):
        reencoded = png(c.PROFILES['full'], (32, 37, 44), 'Reencoded with another checkpoint name.')
        self.assertNotEqual(self.ref_png, reencoded)
        self.add_ref(c.SHOTS[1], reencoded)
        with self.assertRaisesRegex(c.EvidenceError, 'repeat the same decoded RGB'):
            self.report()

    def test_failed_integrity_bad_png_and_wrong_profile(self):
        self.add_ref(self.scenario, png((4, 4), (32, 36, 44)))
        with self.assertRaisesRegex(c.EvidenceError, 'native'):
            self.report()
        self.add_ref(self.scenario)
        (self.ref_pics / self.scenario).write_bytes(b'tampered')
        with self.assertRaisesRegex(c.EvidenceError, 'SHA-256 mismatch'):
            self.report()
        self.robj['profile'] = 'compact'
        with self.assertRaisesRegex(c.EvidenceError, 'wrong upstream identity'):
            self.report()

    def test_src_identity_and_actual_client_log_evidence_checked(self):
        self.robj['client_log'] = self.log('startup.log', 'No render thread or loader version in this synthetic case.')
        with self.assertRaisesRegex(c.EvidenceError, 'client log does not identify'):
            self.report()
        self.robj['screen_source_sha256'] = '0' * 64
        with self.assertRaisesRegex(c.EvidenceError, 'wrong upstream identity'):
            self.report()

    def test_partial_different_checkpoint_and_unavailable_not_counted(self):
        self.add_ref(c.SHOTS[1], state='different')
        self.robj['unavailable'] = {c.SHOTS[2]: 'Synthetic case for unreachable checkpoint.'}
        report = self.report()
        self.assertEqual(report['evidence'], 'partial_frame_pairing')
        self.assertEqual(report['paired_frames'], 1)
        self.assertEqual(report['frames'][c.SHOTS[1]]['status'], 'different_checkpoint')
        self.assertNotIn('pixels', report['frames'][c.SHOTS[1]])
        self.assertEqual(report['frames'][c.SHOTS[2]]['status'], 'reference_unavailable')

    def test_complete_pairing_still_reports_pixel_differences(self):
        for i, name in enumerate(c.SHOTS):
            self.add_ref(name, png(c.PROFILES['full'], (32, 37 + i, 44)))
        report = self.report(self.forge_review())
        self.assertEqual(report['evidence'], 'complete_frame_pairing')
        self.assertEqual(report['paired_frames'], 13)
        self.assertEqual(report['frames'][self.scenario]['pixels']['changed_pixel_fraction'], 1)
        self.assertEqual(report['interactions']['route_actions']['comparison'], 'unobserved')

    def test_stale_empty_courier_forge_frame_does_not_pair(self):
        self.add_ref(c.SHOTS[3], png(c.PROFILES['full'], (32, 38, 44)))
        pic = self.forge.with_name('forge-screenshots') / c.SHOTS[3]
        self.fobj['screenshots'][c.SHOTS[3]] = hash_to(pic, self.forge_png)
        write_json(self.forge, self.fobj)
        report = self.report()
        self.assertEqual(report['forge_frames_with_checkpoint_gaps'], 1)
        self.assertEqual(report['frames'][c.SHOTS[3]]['status'], 'forge_checkpoint_unwitnessed')
        self.assertNotIn('pixels', report['frames'][c.SHOTS[3]])
        with self.assertRaisesRegex(c.EvidenceError, 'contradicts'):
            self.report(self.forge_review())

    def test_changed_forge_04_needs_review_bound_to_receipt_and_png(self):
        self.add_ref(c.SHOTS[3], png(c.PROFILES['full'], (32, 38, 44)))
        self.assertEqual(self.report()['frames'][c.SHOTS[3]]['status'], 'forge_checkpoint_unwitnessed')
        with self.assertRaisesRegex(c.EvidenceError, 'both exact evidence hashes'):
            self.report(self.forge_review(screenshot_sha256='f' * 64))
        review = self.forge_review()
        report = self.report(review)
        self.assertEqual(report['frames'][c.SHOTS[3]]['forge']['state'], 'operator_reviewed_render_state')
        self.assertEqual(report['frames'][c.SHOTS[3]]['status'], 'paired_pixels')

    def test_popup_overflow_has_its_own_visible_rectangle(self):
        name = c.SHOTS[8]
        self.add_ref(name, png(c.PROFILES['full'], (32, 40, 44)))
        self.robj['layout']['preferred_popup'] = [16, 223, 216, 100]
        frame = self.report()['frames'][name]
        self.assertEqual(frame['pixels']['overlap_local_px'][3], 600)
        self.assertEqual(frame['popup_local_pixels']['overlap_local_px'], (0, 0, 432, 200))

    def test_layout_difference_and_checked_action_trace(self):
        self.robj['layout']['details'] = [16, 96, 224, 160]
        self.robj['interaction_log'] = self.log('interaction.log', '\nSynthetic mismatch at route cancel.\n')
        self.robj['interactions'] = {'route_actions': {'matches': False, 'lines': [2, 2], 'note': 'Synthetic mismatch.'}}
        report = self.report()
        self.assertEqual(report['layout']['details']['comparison'], 'different')
        self.assertEqual(report['interactions']['route_actions']['comparison'], 'operator_reports_difference')
        for lines in [[1, 1], [2, 3], [False, 2]]:
            self.robj['interactions']['route_actions']['lines'] = lines
            with self.assertRaisesRegex(c.EvidenceError, 'no nonblank trace'):
                self.report()

    def test_actions_need_distinct_log_and_trace_ranges(self):
        found = {'matches': True, 'lines': [1, 1], 'note': 'Synthetic match.'}
        self.robj['interactions'] = {'modal_dismissal': found}
        self.robj['interaction_log'] = self.robj['client_log']
        with self.assertRaisesRegex(c.EvidenceError, 'must be distinct'):
            self.report()
        self.robj['interaction_log'] = self.log('interaction.log', 'Synthetic evidence one.\nSynthetic evidence two.\n')
        self.robj['interactions']['route_actions'] = dict(found)
        with self.assertRaisesRegex(c.EvidenceError, 'reuses another interaction trace'):
            self.report()
        self.robj['interactions']['route_actions']['lines'] = [2, 2]
        self.assertEqual(self.report()['interactions']['route_actions']['comparison'], 'operator_reports_same')

    def test_negative_canvas_crops_without_stretching_or_padding(self):
        a_cam, b_cam = [0, 0, 4, 4], [0, -1, 4, 4]
        a = c.Shot(Path('synthetic-a'), '', Image.new('RGB', (8, 8)))
        b = c.Shot(Path('synthetic-b'), '', Image.new('RGB', (8, 8)))
        b.rgb.putpixel((3, 0), (0, 17, 0))
        overlap = c.intersect(c.visible_canvas(a_cam, a.rgb.size), c.visible_canvas(b_cam, b.rgb.size))
        result = c.pixel_diff(a, b, a_cam, b_cam, overlap)
        self.assertEqual(result['overlap_local_px'], (0, 2, 8, 8))
        self.assertEqual(result['overlap_pixel_count'], 48)
        self.assertEqual(result['changed_pixel_count'], 1)
        self.assertEqual(result['max_channel_delta'], 17)
        self.assertEqual(result['changed_bbox_local_px'], (3, 2, 4, 3))

    def make_rebuild(self, name='runner-bundle', indices=(0, 3, 10), color_offset=0, *,
                     profile='full', shared_slot=False, native_unavailable=None):
        bundle = self.case / name
        bundle.mkdir()
        (bundle / 'receipt-screenshots').mkdir()
        self.rb = bundle / 'receipt.json'
        self.ready = self.case / 'controller-client-ready.json'
        build = r'D:\synthetic\build'
        slot = r'D:\synthetic\slot'
        patched = f'minecraft-patched-{c.NEOFORGE}.jar'
        rb_jar = f'resourcefulbees-{c.UPSTREAM_VERSION}.jar'
        artifacts = {k: {'path': build + '\\' + k, 'bytes': i + 1, 'sha256': hex(i + 1)[2:] * 64}
                     for i, k in enumerate((patched, rb_jar, 'clientRunClasspath.txt', 'clientRunVmArgs.txt',
                                            'clientRunProgramArgs.txt'))}
        index = {'path': r'D:\synthetic\assets\indexes\34.json', 'sha1': 'f' * 40}
        xml = {'path': build + r'\clientLog4j2.xml', 'sha256': 'c' * 64}
        java = {'runtime_version': '25.0.3+9-LTS'}
        java_client = {'main': 'net.neoforged.fml.startup.Client', 'assets_root': r'D:\synthetic\assets', 'asset_index': '34'}
        class_sets = {build + r'\classes': 3, build + r'\resources': 5}
        cp = [*class_sets, artifacts[patched]['path']]
        cp_audit = {'jar_sha256': {cp[-1]: artifacts[patched]['sha256']},
                    'startup_class_sources': {'net/minecraft/client/main/Main.class': cp[-1]}}
        write_json(self.ready, {
            'baseline': c.REBUILD_BASELINE, 'status': 'inputs_verified_not_launched', 'expected_slot': slot, 'build': build,
            'mojang_metadata': {}, 'official_client': {'sha1': 'e' * 40}, 'java': java, 'assets': index,
            'asset_root': java_client['assets_root'], 'classpath': cp, 'classpath_audit': cp_audit,
            'source_set_files_matching_rb_jar': class_sets, 'launcher_contract': {'client_main': java_client['main']},
            'rb_and_moddev_artifacts': list(artifacts.values()), 'auxiliary_vm_files': [xml], 'universal_jei_olympus': {},
            'historical_patched_sha256': 'a' * 64,
        })
        ready_raw = self.ready.read_bytes()
        self.ready_sha = sha256(ready_raw).hexdigest()
        native_unavailable = native_unavailable or {}
        requested = [c.SHOTS[i] for i in indices]
        names = [n for n in requested if n not in native_unavailable]
        scenes = [n[:2] for n in requested]
        status = c.REBUILD_PARTIAL if native_unavailable else c.REBUILD_COMPLETE
        display = c.PROFILES[profile]
        gui = [display[0] // c.SCALE, display[1] // c.SCALE, c.SCALE]
        canvas = [(gui[0] - 256) // 2, (gui[1] - 300) // 2, 256, 300]
        runtime = c.shared_slot_path() if shared_slot else slot
        versions = {'jei': '31.9.0.56', 'minecraft': '26.3', 'neoforge': c.NEOFORGE,
                    'olympus': '1.9.5', 'resourcefulbees': c.UPSTREAM_VERSION}
        self.pre = {
            'minecraft': '26.3', 'neoforge': c.NEOFORGE, 'resourcefulbees': c.UPSTREAM_VERSION,
            'profile': profile, 'display': list(display), 'baseline': c.REBUILD_BASELINE, 'scenes': scenes,
            'status': 'inputs_verified_not_launched', 'capture': 'not_run', 'blockers': {}, 'build': build,
            'canonical_slot': runtime,
            'required_pins': {'fixed_jars_sha256': {k: artifacts[k]['sha256'] for k in (patched, rb_jar)},
                              'rebuild_moddev_args_sha256': {k: v['sha256'] for k, v in artifacts.items() if k.endswith('.txt')},
                              'official_mojang_client_sha1': 'e' * 40, 'asset_index_official_sha1': index['sha1'],
                              'rebuild_log_config_sha256': xml['sha256']},
            'verified': {'source_rebuild_ready': {'sha256': self.ready_sha, 'size': len(ready_raw)},
                         'mojang_version_json': {}, 'mojang_client_jar': {'sha1': 'e' * 40}, 'java_25': java,
                         'assets': index, 'exploded_source_sets': class_sets, 'client_classpath_paths': cp,
                         'effective_jar_classpath': cp_audit, 'client_startup': java_client,
                         'client_vm': {'auxiliary_sha256': {xml['path']: xml['sha256']}},
                         'patched_client_classes': ['net.minecraft.client.main.Main', 'net.minecraft.client.Minecraft']},
        }
        for k, item in artifacts.items():
            self.pre['verified'][{patched: 'patched_dev_jar', rb_jar: 'fixed_rb_jar'}.get(k, k)] = {
                'path': item['path'], 'size': item['bytes'], 'sha256': item['sha256'],
            }
        rendered = 'RB26CONTROLLER [Render thread] '
        loaded = '{' + ', '.join(f'{k}={v}' for k, v in versions.items()) + '}'
        client = '\n'.join([rendered + f'loaded {loaded}, profile {profile}, scenes [{", ".join(scenes)}]',
                            *(rendered + f'captured {n} after native snapshot and label checks' for n in names)])
        ledger = {n: hash_to(bundle / n, contents) for n, contents in {
            'desktop.txt': b'Private child PID: 2222\nPrivate child exit: 0\n', 'build.log': b'Synthetic fixture.',
            'client.log': client.encode(), 'latest.log': b'Synthetic native log.',
        }.items()}
        self.entry = {
            'scope': 'Controller native capture, review required', 'status': status,
            'screen': 'com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen', 'profile': profile,
            'versions': versions, 'java': java['runtime_version'], 'language': 'en_us', 'requested': requested,
            'framebuffer': list(display), 'gui': gui, 'screenshots': {},
            'unavailable': {n: native_unavailable.get(n, 'Not requested in this synthetic test.') for n in c.SHOTS if n not in names},
        }
        for i, name in enumerate(names):
            key = f'receipt-screenshots/{name}'
            ledger[key] = hash_to(bundle / key, png(display, (40 + i + color_offset, 41, 42)))
            self.entry['screenshots'][name] = {'sha256': ledger[key], 'layout': {'canvas': canvas}}
        self.rebuilt = {
            'baseline': c.REBUILD_BASELINE, 'profile': profile, 'scenes': scenes, 'runtime': runtime,
            'passed': not native_unavailable, 'launch_attempted': True, 'exit_code': 0, 'child_exit_confirmed': True,
            'runner_sha256': 'b' * 64, 'probe_sha256': 'c' * 64, 'slot_policy': 'discard_after_receipt',
            'files_sha256': ledger,
        }
        if native_unavailable:
            self.entry['nativeUnavailable'] = native_unavailable.copy()
            self.rebuilt.update(capture_status=status, native_unavailable=native_unavailable.copy())
        self.seal_rebuild()

    def seal_rebuild(self):
        # Only synthetic inputs are enrolled here; real pins remain unchanged.
        paths = {k: self.rb.with_name(k) for k in ('preflight.json', 'controller-entry.json')}
        write_json(paths['preflight.json'], self.pre)
        write_json(paths['controller-entry.json'], self.entry)
        self.rebuilt['preflight_sha256'] = sha256(paths['preflight.json'].read_bytes()).hexdigest()
        self.rebuilt['files_sha256']['controller-entry.json'] = sha256(paths['controller-entry.json'].read_bytes()).hexdigest()
        write_json(self.rb, self.rebuilt)
        self.rebuild_sha = sha256(self.rb.read_bytes()).hexdigest()

    @contextmanager
    def rebuild_pins(self, profile='full', shared_slot=False, earlier=()):
        pins = {p: set() for p in c.PROFILES}
        shared = {p: set() for p in c.PROFILES}
        pins[profile].update(earlier)
        (shared if shared_slot else pins)[profile].add(self.rebuild_sha)
        with patch.multiple(c, REBUILD_READY_SHA=self.ready_sha,
                            REBUILD_CAPTURE_PINS=pins, SHARED_REBUILD_CAPTURE_PINS=shared):
            yield

    def rebuild_report(self, visual=None, forge_visual=None):
        with self.rebuild_pins():
            return c.profile_report('full', self.forge, None, forge_visual, rebuild_path=self.rb,
                                    ready_path=self.ready, rebuild_review_path=visual)

    def test_rebuild_valid_capture_requires_visual_review_and_keeps_missing_scenes(self):
        self.make_rebuild()
        out = self.case / 'rebuild-report.json'
        argv = ['--forge-full', str(self.forge), '--rebuild-full', str(self.rb), '--rebuild-ready', str(self.ready),
                '--output', str(out), '--require-reference']
        with self.rebuild_pins(), redirect_stdout(StringIO()), redirect_stderr(StringIO()):
            self.assertEqual(c.main(argv), 2)
        p = json.loads(out.read_bytes())['profiles']['full']
        self.assertEqual(p['evidence'], 'unpaired_reference_capture')
        self.assertEqual(p['reference']['baseline'], c.REBUILD_BASELINE)
        self.assertEqual(p['reference']['ready']['sha256'], self.ready_sha)
        self.assertNotEqual(p['reference']['patched_jar_sha256'], p['reference']['historical_patched_jar_sha256'])
        self.assertEqual(p['paired_frames'], 0)
        self.assertEqual(p['frames'][c.SHOTS[0]]['status'], 'reference_review_required')
        self.assertEqual(p['frames'][c.SHOTS[5]]['status'], 'reference_unavailable')
        self.assertFalse(any('pixels' in x for x in p['frames'].values()))
        self.assertTrue(all(x['comparison'] == 'unobserved' for x in p['interactions'].values()))

    def test_new_slot_admissions_require_both_runtime_and_preflight_in_the_shared_slot(self):
        self.make_rebuild()
        approved = str(c.WORK / 'run' / 'rb-active-instance')
        original = self.pre['canonical_slot']
        for runtime, preflight, error in ((approved, approved, None), (original, approved, 'wrong ready manifest or launch slot'),
                                         (approved, original, 'wrong preflight identity/profile/slot')):
            with self.subTest(runtime=runtime, preflight=preflight):
                self.rebuilt['runtime'] = runtime
                self.pre['canonical_slot'] = preflight
                self.seal_rebuild()
                with patch.multiple(c, REBUILD_READY_SHA=self.ready_sha,
                                    REBUILD_CAPTURE_PINS={'full': set(), 'compact': set()},
                                    SHARED_REBUILD_CAPTURE_PINS={'full': {self.rebuild_sha}, 'compact': set()}):
                    if error:
                        with self.assertRaisesRegex(c.EvidenceError, error):
                            c.load_rebuild(self.rb, self.ready, None, 'full', {})
                    else:
                        ref, *_ = c.load_rebuild(self.rb, self.ready, None, 'full', {})
                        self.assertEqual(ref['runtime_slot'], approved)

    def test_rebuild_rejects_unlisted_receipt_or_ready_bytes(self):
        self.make_rebuild()
        original = self.rb.read_bytes()
        self.rb.write_bytes(original + b'\n')
        with self.assertRaisesRegex(c.EvidenceError, 'not an allowlisted full'):
            self.rebuild_report()
        self.rb.write_bytes(original)
        self.ready.write_bytes(self.ready.read_bytes() + b'\n')
        with self.assertRaisesRegex(c.EvidenceError, 'controller-client-ready.json: SHA-256 mismatch'):
            self.rebuild_report()

    def test_rebuild_requires_matching_ready_link_and_closure(self):
        self.make_rebuild()
        v = self.pre['verified']
        for key, value, message in (
            ('source_rebuild_ready', None, 'not bound to the pinned ready manifest'),
            ('client_classpath_paths', [], 'client_classpath_paths differs'),
            ('effective_jar_classpath', {'jar_sha256': v['effective_jar_classpath']['jar_sha256'],
                                        'startup_class_sources': {}}, 'effective_jar_classpath differs'),
            ('clientRunVmArgs.txt', {**v['clientRunVmArgs.txt'], 'sha256': 'e' * 64}, 'clientRunVmArgs.txt differs'),
        ):
            with self.subTest(key=key):
                old, v[key] = v[key], value
                self.seal_rebuild()
                with self.assertRaisesRegex(c.EvidenceError, message):
                    self.rebuild_report()
                v[key] = old

    def test_rebuild_rejects_tampered_witness_fixture_or_original_png(self):
        self.make_rebuild()
        for name in ('preflight.json', 'desktop.txt', 'client.log', 'controller-entry.json',
                     f'receipt-screenshots/{c.SHOTS[0]}'):
            with self.subTest(name=name):
                path = self.rb.parent / name
                original = path.read_bytes()
                path.write_bytes(original + b'\n')
                with self.assertRaisesRegex(c.EvidenceError, 'SHA-256 mismatch'):
                    self.rebuild_report()
                path.write_bytes(original)

    def test_rebuild_rejects_failed_capture_even_after_zero_child_exit(self):
        self.make_rebuild()
        self.rebuilt['passed'] = False
        self.seal_rebuild()
        with self.assertRaisesRegex(c.EvidenceError, 'not a successful, confirmed'):
            self.rebuild_report()

    def test_rebuild_rejects_profile_disagreement_and_fixture_png_conflict(self):
        self.make_rebuild()
        with self.rebuild_pins(), self.assertRaisesRegex(c.EvidenceError, 'not an allowlisted compact'):
            c.load_rebuild(self.rb, self.ready, None, 'compact', {})
        self.entry['profile'] = 'compact'
        self.seal_rebuild()
        with self.assertRaisesRegex(c.EvidenceError, 'wrong client identity or capture profile'):
            self.rebuild_report()
        self.entry['profile'] = 'full'
        self.entry['screenshots'][c.SHOTS[0]]['sha256'] = '0' * 64
        self.seal_rebuild()
        with self.assertRaisesRegex(c.EvidenceError, 'fixture hash differs from the runner ledger'):
            self.rebuild_report()

    def test_rebuild_review_binds_receipt_and_png_and_never_bypasses_forge_04(self):
        self.make_rebuild()
        visual = self.case / 'rebuild-visual-review.json'
        entries = {n: {'sha256': m['sha256'], 'state': 'different' if n == c.SHOTS[10] else 'matched',
                       'note': 'Synthetic classification, not a visual claim.'} for n, m in self.entry['screenshots'].items()}
        review = {'schema': c.REBUILD_REVIEW_SCHEMA, 'receipt_sha256': self.rebuild_sha,
                  'reviewer': 'Synthetic test', 'screenshots': entries}
        write_json(visual, review)
        report = self.rebuild_report(visual)
        self.assertEqual(report['paired_frames'], 1)
        self.assertEqual(report['frames'][c.SHOTS[3]]['status'], 'forge_checkpoint_unwitnessed')
        self.assertEqual(report['frames'][c.SHOTS[10]]['status'], 'different_checkpoint')
        self.assertEqual(self.rebuild_report(visual, self.forge_review())['paired_frames'], 2)
        write_json(visual, {**review, 'receipt_sha256': '0' * 64})
        with self.assertRaisesRegex(c.EvidenceError, 'bind the exact rebuild receipt'):
            self.rebuild_report(visual)
        write_json(visual, {**review, 'screenshots': {c.SHOTS[5]: entries[c.SHOTS[0]]}})
        with self.assertRaisesRegex(c.EvidenceError, 'only its captured frames'):
            self.rebuild_report(visual)
        entries[c.SHOTS[0]]['sha256'] = '0' * 64
        write_json(visual, review)
        with self.assertRaisesRegex(c.EvidenceError, 'review needs the original PNG hash'):
            self.rebuild_report(visual)

    def make_continuation(self):
        self.extra = self.case / 'supplement.json'
        pictures = self.extra.with_name('supplement-screenshots')
        pictures.mkdir()
        # Distinct synthetic frame contents, with the expected panel ink (no client evidence).
        def frame(index):
            image = Image.new('RGB', c.PROFILES['full'], (32, 36, 44))
            image.putpixel((400, 250), (80 + index, 36, 44))
            out = BytesIO()
            image.save(out, format='PNG')
            return out.getvalue()

        self.trace = self.extra.with_name('supplement-actions.tsv')
        route = '00000000-0000-00c0-0000-000000000007'
        preferred = '00000000-0000-00c0-0000-000000000006'
        rows = (
            (4, 'tab_slot_gate_hidden', '39 slots disabled on Routes on client/server'),
            (6, 'modal_dismissal', 'Synthetic modal dismissal.'),
            (8, 'scrollbar_track_gutter', c.SHOTS[5] + '; synthetic track click.'),
            (9, 'scrollbar_detail_popup_drag', 'Synthetic drag.'),
            (10, 'route_snapshot_reordered', 'Synthetic original popup order retained.'),
            (12, 'stable_route_uuid_priority', c.SHOTS[6] + f'; Route 6 UUID={route}; priority=6 on client/server'),
            (13, 'route_disable', 'Synthetic enabled=false.'),
            (14, 'route_delete_open_return', c.SHOTS[7] + '; synthetic Return did not delete.'),
            (15, 'route_delete_cancel', 'Synthetic cancel.'),
            (16, 'route_delete_confirm', 'Synthetic confirm.'),
            (18, 'courier_manual', 'Synthetic manual=true.'),
            (19, 'courier_preference_popup', c.SHOTS[8] + '; synthetic selection.'),
            (20, 'courier_preference_sync', c.SHOTS[9] + f'; preferred Route 5 UUID={preferred}; manual=true; preference, not dispatch'),
            (21, 'tab_slot_gate_upgrade_gesture', 'Synthetic upgrade and slot gate.'),
            (22, 'upgrade_sync', c.SHOTS[11] + '; synthetic radius upgrade.'),
            (24, 'arm_source_edit_dipper', 'Synthetic duplicate endpoint=FAIL, replacement=SUCCESS, pending=true; not a completed retarget'),
            (26, 'upgrade_reopen', c.SHOTS[12] + '; radius=32, routes=6/8, couriers=1/2; fixture-only toast queue cleared'),
        )
        trace_bytes = ('rb-colony-controller-actions-v1\n' + ''.join(f'{step}\t{key}\t{text}\n' for step, key, text in rows)).encode()
        self.extra_obj = {**deepcopy(self.fobj), 'capture_scope': 'continuation', 'language': 'en_us',
                          'verdict': 'PASS: Forge 14.23.5.2859; FFD 1.7.1; 1024x768; lang=en_us; '
                                     '06-10,12-13 only; live controller actions and synchronized reopen witnessed',
                          'runtime': {'path': str(c.WORK / 'run' / 'rb-active-instance'), 'policy': 'discard_after_receipt'},
                          'screenshot_directory': str(pictures),
                          'screenshots': {c.SHOTS[i]: hash_to(pictures / c.SHOTS[i], frame(i)) for i in (5, 6, 7, 8, 9, 11, 12)},
                          'action_trace': {'file': self.trace.name, 'schema': 'rb-colony-controller-actions-v1',
                                           'sha256': hash_to(self.trace, trace_bytes), 'events': 17}}
        self.extra_obj['input_sha256']['resourcefulbees-1.12.2-synthetic.jar'] = 'd' * 64
        self.extra_obj['input_sha256']['rb-colony-gui-probe.jar'] = 'e' * 64
        self.seal_continuation()

    def seal_continuation(self):
        write_json(self.extra, self.extra_obj)
        self.supplement_sha = sha256(self.extra.read_bytes()).hexdigest()

    @contextmanager
    def continuation_pins(self):
        self.primary_sha = sha256(self.forge.read_bytes()).hexdigest()
        with patch.multiple(c, FORGE_CONTINUATION_BASE_PINS={'full': self.primary_sha},
                            FORGE_CONTINUATION_PINS={'full': {self.supplement_sha}, 'compact': set()}):
            yield

    def test_continuation_binds_each_frame_and_actual_actions_without_replacing_r6_six(self):
        self.make_continuation()
        self.add_ref(c.SHOTS[12], png(c.PROFILES['full'], (56, 60, 44)))
        with self.continuation_pins():
            report = c.profile_report('full', self.forge, self.ref, self.forge_review(), forge_continuation_path=self.extra)
        self.assertEqual(report['forge_frames_verified'], 13)
        self.assertEqual(report['paired_frames'], 2)
        for i, name in enumerate(c.SHOTS):
            frame = report['frames'][name]['forge']
            old = i in (0, 1, 2, 3, 4, 10)
            self.assertEqual(frame['source']['role'], 'forge_primary' if old else 'forge_continuation')
            self.assertEqual(frame['source']['receipt_sha256'], self.primary_sha if old else self.supplement_sha)
            self.assertEqual(frame['sha256'], (self.fobj if old else self.extra_obj)['screenshots'][name])
        supplemental = report['forge']['continuation']
        self.assertNotEqual(report['forge']['port_jar_sha256'], supplemental['port_jar_sha256'])
        self.assertEqual(supplemental['action_trace']['sha256'], sha256(self.trace.read_bytes()).hexdigest())
        reopen = report['interactions']['upgrade_reopen']
        self.assertEqual(reopen['comparison'], 'unobserved')
        row = reopen['forge']['events'][-1]
        self.assertEqual(row['line'], 18)
        self.assertIn('routes=6/8', row['observation'])
        self.assertEqual(row['frame']['sha256'], self.extra_obj['screenshots'][c.SHOTS[12]])

    def test_continuation_pins_do_not_admit_modified_primary_or_supplement_receipt(self):
        self.make_continuation()
        with self.continuation_pins():
            for path, error in ((self.forge, 'not the pinned full R6 primary'), (self.extra, 'not an allowlisted full Forge continuation')):
                with self.subTest(path=path):
                    raw = path.read_bytes()
                    path.write_bytes(raw + b'\n')
                    with self.assertRaisesRegex(c.EvidenceError, error):
                        c.profile_report('full', self.forge, None, forge_continuation_path=self.extra)
                    path.write_bytes(raw)
            with self.assertRaisesRegex(c.EvidenceError, 'full controller probe verdict'):
                c.profile_report('full', self.extra, None)
            with self.assertRaisesRegex(c.EvidenceError, 'not an allowlisted compact Forge continuation'):
                c.load_forge_continuation(self.extra, 'compact')

    def test_continuation_role_profile_slot_and_scene_set_are_not_interchangeable(self):
        self.make_continuation()
        original = self.extra_obj
        for overrides, error in (
            ({'capture_scope': 'reopened_only'}, 'not a continuation'),
            ({'language': 'zh_cn'}, 'not a continuation'),
            ({'gui_scale': 3}, 'not the requested Forge/FFD'),
            ({'display': [854, 480]}, 'not the requested Forge/FFD'),
            ({'desktop_witness': original['desktop_witness'] + 'Private child PID: 2345\n'}, 'unique clean exit'),
            ({'runtime': {'path': r'D:\synthetic\another-slot', 'policy': 'discard_after_receipt'}}, 'canonical shared slot'),
            ({'screenshots': {**original['screenshots'], c.SHOTS[0]: self.fobj['screenshots'][c.SHOTS[0]]}}, 'exactly continuation captures'),
            ({'screenshots': {n: v for n, v in original['screenshots'].items() if n != c.SHOTS[12]}}, 'exactly continuation captures'),
        ):
            with self.subTest(overrides=overrides):
                self.extra_obj = {**original, **overrides}
                self.seal_continuation()
                with self.continuation_pins(), self.assertRaisesRegex(c.EvidenceError, error):
                    c.load_forge_continuation(self.extra, 'full')

    def test_continuation_rejects_tampered_tsv_or_png_even_with_same_receipt(self):
        self.make_continuation()
        shot = self.extra.with_name('supplement-screenshots') / c.SHOTS[12]
        with self.continuation_pins():
            for file in (self.trace, shot):
                with self.subTest(file=file):
                    raw = file.read_bytes()
                    file.write_bytes(raw + b'\n')
                    with self.assertRaisesRegex(c.EvidenceError, 'SHA-256 mismatch'):
                        c.load_forge_continuation(self.extra, 'full')
                    file.write_bytes(raw)

    def test_continuation_needs_real_ordered_trace_and_scene_bindings(self):
        self.make_continuation()
        raw = self.trace.read_bytes()
        for edited, error in (
            (b'', 'action trace length'),
            (raw.replace(b'26\tupgrade_reopen', b'25\tupgrade_reopen'), 'action trace row'),
            (raw.replace(c.SHOTS[5].encode(), c.SHOTS[0].encode()), 'action trace row'),
            (raw.replace(b'routes=6/8', b'routes=7/8'), 'action trace row'),
            (b'\n'.join(raw.splitlines()[:-1]) + b'\n', '17 ordered actions'),
        ):
            with self.subTest(error=error):
                self.extra_obj['action_trace']['sha256'] = hash_to(self.trace, edited)
                self.seal_continuation()
                with self.continuation_pins(), self.assertRaisesRegex(c.EvidenceError, error):
                    c.load_forge_continuation(self.extra, 'full')
        self.extra_obj['action_trace']['file'] = '../supplement-actions.tsv'
        self.seal_continuation()
        with self.continuation_pins(), self.assertRaisesRegex(c.EvidenceError, 'trace descriptor'):
            c.load_forge_continuation(self.extra, 'full')

    def test_continuation_rejects_duplicate_rgb_and_non_controller_reopen(self):
        self.make_continuation()
        pictures = self.extra.with_name('supplement-screenshots')
        a, b, reopened = c.SHOTS[5], c.SHOTS[6], c.SHOTS[12]
        with Image.open(pictures / a) as image:
            contents = image.copy()
        meta = PngImagePlugin.PngInfo()
        meta.add_text('synthetic', 'Same decoded pixels, different PNG bytes.')
        contents.save(pictures / b, pnginfo=meta)
        self.extra_obj['screenshots'][b] = sha256((pictures / b).read_bytes()).hexdigest()
        self.seal_continuation()
        with self.continuation_pins(), self.assertRaisesRegex(c.EvidenceError, 'repeat the same decoded RGB'):
            c.load_forge_continuation(self.extra, 'full')
        self.extra_obj['screenshots'][reopened] = hash_to(pictures / reopened, png(c.PROFILES['full'], (85, 70, 40)))
        self.extra_obj['screenshots'][b] = hash_to(pictures / b, png(c.PROFILES['full'], (74, 77, 40)))
        self.seal_continuation()
        with self.continuation_pins(), self.assertRaisesRegex(c.EvidenceError, 'reopened overview controller panel'):
            c.load_forge_continuation(self.extra, 'full')

    def make_visual(self, name, states):
        path = self.case / name
        write_json(path, {'schema': c.REBUILD_REVIEW_SCHEMA, 'receipt_sha256': self.rebuild_sha,
                          'reviewer': 'Synthetic test', 'screenshots': {
                              c.SHOTS[i]: {'sha256': self.entry['screenshots'][c.SHOTS[i]]['sha256'],
                                           'state': state, 'note': 'Synthetic state, not an actual review.'}
                              for i, state in states.items()}})
        return path

    def test_two_rebuild_batches_hold_independent_reviews_and_accumulate_only_matched_scenes(self):
        self.make_rebuild('first', (0, 3), 0)
        first = (self.rb, self.make_visual('first-review.json', {0: 'matched', 3: 'matched'}))
        first_sha = self.rebuild_sha
        self.make_rebuild('second', (5, 6, 7), 10)
        self.entry['screenshots'][c.SHOTS[5]]['layout']['route_popup'] = [16, 82, 216, 100]
        self.seal_rebuild()
        second = (self.rb, self.make_visual('second-review.json', {5: 'matched', 6: 'different'}))
        with patch.multiple(c, REBUILD_READY_SHA=self.ready_sha,
                            REBUILD_CAPTURE_PINS={'full': {first_sha, self.rebuild_sha}, 'compact': set()}):
            out = self.case / 'combined-report.json'
            args = ['--forge-full', str(self.forge), '--forge-full-review', str(self.forge_review()),
                    '--rebuild-ready', str(self.ready), '--rebuild-full', str(first[0]), '--rebuild-full-review', str(first[1]),
                    '--rebuild-full-batch', *map(str, second), '--output', str(out), '--require-reference']
            with redirect_stdout(StringIO()), redirect_stderr(StringIO()):
                self.assertEqual(c.main(args), 2)
        result = json.loads(out.read_bytes())['profiles']['full']
        self.assertEqual(result['paired_frames'], 3)
        self.assertEqual([b['sha256'] for b in result['reference']['capture_batches']], [first_sha, self.rebuild_sha])
        self.assertNotIn('sha256', result['reference'])  # no fabricated composite receipt
        frames = result['frames']
        self.assertEqual(frames[c.SHOTS[0]]['reference']['source']['receipt_sha256'], first_sha)
        popup = frames[c.SHOTS[5]]
        self.assertEqual(popup['status'], 'paired_pixels')
        self.assertEqual(popup['reference']['source']['receipt_sha256'], self.rebuild_sha)
        self.assertEqual(popup['reference']['source']['review_sha256'], sha256(second[1].read_bytes()).hexdigest())
        self.assertIn('popup_local_pixels', popup)  # frame-local geometry, not another batch's layout
        self.assertEqual(frames[c.SHOTS[6]]['status'], 'different_checkpoint')
        self.assertEqual(frames[c.SHOTS[7]]['status'], 'reference_review_required')
        self.assertNotIn('review_sha256', frames[c.SHOTS[7]]['reference']['source'])
        self.assertNotIn('pixels', frames[c.SHOTS[6]])
        self.assertNotIn('pixels', frames[c.SHOTS[7]])
        self.assertEqual(frames[c.SHOTS[12]]['status'], 'reference_unavailable')

    def test_rebuild_batches_refuse_overlapping_scenes_and_cross_bound_reviews(self):
        self.make_rebuild('first', (0,), 0)
        first = (self.rb, self.make_visual('first-review.json', {0: 'matched'}))
        first_sha = self.rebuild_sha
        self.make_rebuild('second', (0,), 20)
        second = (self.rb, self.make_visual('second-review.json', {0: 'matched'}))
        with patch.multiple(c, REBUILD_READY_SHA=self.ready_sha,
                            REBUILD_CAPTURE_PINS={'full': {first_sha, self.rebuild_sha}, 'compact': set()}):
            for supplied, error in (([second], 'overlapping rebuild scene'),
                                    ([(second[0], first[1])], 'bind the exact rebuild receipt'),
                                    ([first], 'repeated rebuild receipt')):
                with self.subTest(error=error), self.assertRaisesRegex(c.EvidenceError, error):
                    c.profile_report('full', self.forge, None, rebuild_path=first[0], rebuild_review_path=first[1],
                                     rebuild_batches=supplied, ready_path=self.ready)

    def test_rebuild_batches_refuse_reencoded_rgb_from_other_scene_and_unknown_digest(self):
        self.make_rebuild('first', (0,), 0)
        first = (self.rb, self.make_visual('first-review.json', {0: 'matched'}))
        first_sha = self.rebuild_sha
        self.make_rebuild('second', (5,), 0)
        name = c.SHOTS[5]
        key = f'receipt-screenshots/{name}'
        digest = hash_to(self.rb.parent / key, png(c.PROFILES['full'], (40, 41, 42), 'Re-encoded duplicate RGB.'))
        self.entry['screenshots'][name]['sha256'] = self.rebuilt['files_sha256'][key] = digest
        self.seal_rebuild()
        second = (self.rb, self.make_visual('second-review.json', {5: 'matched'}))
        for pins, error in (({first_sha, self.rebuild_sha}, 'repeat the same decoded RGB'), ({first_sha}, 'not an allowlisted full')):
            with self.subTest(error=error), patch.multiple(c, REBUILD_READY_SHA=self.ready_sha,
                    REBUILD_CAPTURE_PINS={'full': pins, 'compact': set()}), self.assertRaisesRegex(c.EvidenceError, error):
                c.profile_report('full', self.forge, None, rebuild_path=first[0], rebuild_review_path=first[1],
                                 rebuild_batches=[second], ready_path=self.ready)

    def make_unreachable_rebuild(self, name='partial', *, profile='compact', shared_slot=True):
        self.make_rebuild(name, (8, 9, 11, 12), 20, profile=profile, shared_slot=shared_slot,
                          native_unavailable={c.SHOTS[9]: 'compact_preferred_not_reached_by_mouse_or_tab'})
        self.native_attempt = {'method': 'not_reached', 'mouseClippedEvenAtMaxScroll': True,
                               'targetVisibleBounds': [100, 270, 216, 0], 'tabFocusIndexes': [0, 1, 2, 3, -1]}
        self.entry['nativeActions'] = {'continuation': {'preferredInput': self.native_attempt}}
        self.seal_rebuild()

    def test_compact_partial_accumulates_reviewed_frames_but_not_unreachable_checkpoint(self):
        self.make_forge('compact')
        self.make_rebuild('earlier', (0,), profile='compact')
        first = (self.rb, self.make_visual('earlier-review.json', {0: 'matched'}))
        first_sha = self.rebuild_sha
        self.make_unreachable_rebuild()
        visual = self.make_visual('partial-review.json', {8: 'matched', 11: 'matched'})
        out = self.case / 'partial-accumulated.json'
        args = ['--forge-compact', str(self.forge), '--rebuild-ready', str(self.ready),
                '--rebuild-compact-batch', *map(str, first), '--rebuild-compact-batch', str(self.rb), str(visual),
                '--require-reference', '--output', str(out)]
        with self.rebuild_pins('compact', shared_slot=True, earlier=(first_sha,)), redirect_stdout(StringIO()):
            self.assertEqual(c.main(args), 2)
        result = json.loads(out.read_bytes())['profiles']['compact']
        self.assertEqual(result['paired_frames'], 3)
        self.assertEqual(result['frames'][c.SHOTS[0]]['reference']['source']['receipt_sha256'], first_sha)
        self.assertEqual(result['frames'][c.SHOTS[12]]['status'], 'reference_review_required')
        frame = result['frames'][c.SHOTS[9]]
        self.assertEqual(frame['status'], 'reference_native_unreachable')
        self.assertNotIn('reference', frame)
        self.assertNotIn('pixels', frame)
        witness = frame['reference_unreachable']
        self.assertEqual(witness['input'], self.native_attempt)
        self.assertEqual(witness['source']['receipt_sha256'], self.rebuild_sha)
        self.assertEqual(witness['fixture_sha256'], self.rebuilt['files_sha256']['controller-entry.json'])
        action = result['interactions']['courier_preference']
        self.assertEqual(action['comparison'], 'reference_native_unreachable')
        self.assertEqual(action['reference'], witness)

    def test_compact_partial_rejects_missing_or_contradictory_native_measurements(self):
        self.make_unreachable_rebuild()
        for change in (None, {'method': 'mouse_click'}, {'mouseClippedEvenAtMaxScroll': False},
                       {'targetVisibleBounds': [100, 270, 216, 1]}, {'tabFocusIndexes': [0, 1, 2, 3, 4]},
                       {'tabFocusIndexes': [0, 1, 2, 3]}, {'tabFocusIndexes': [0, 1, 2, 3, True]}):
            self.entry['nativeActions']['continuation']['preferredInput'] = (
                None if change is None else {**self.native_attempt, **change})
            self.seal_rebuild()
            with (self.subTest(change=change), self.rebuild_pins('compact', shared_slot=True),
                  self.assertRaisesRegex(c.EvidenceError, 'native preferred-input witness')):
                c.load_rebuild(self.rb, self.ready, None, 'compact', {})

    def test_partial_requires_shared_compact_10_clean_exit_and_agreement_between_ledgers(self):
        self.make_unreachable_rebuild('partial-full', profile='full')
        with self.rebuild_pins('full', shared_slot=True), self.assertRaisesRegex(c.EvidenceError, 'not a successful'):
            c.load_rebuild(self.rb, self.ready, None, 'full', {})
        self.make_unreachable_rebuild(shared_slot=False)
        with self.rebuild_pins('compact'), self.assertRaisesRegex(c.EvidenceError, 'not a successful'):
            c.load_rebuild(self.rb, self.ready, None, 'compact', {})
        self.rebuilt['runtime'] = self.pre['canonical_slot'] = c.shared_slot_path()
        reason = self.rebuilt['native_unavailable'][c.SHOTS[9]]
        valid = deepcopy(self.rebuilt)
        for change in ({'native_unavailable': {c.SHOTS[12]: reason}}, {'exit_code': 1}, {'error': 'synthetic failure'}):
            self.rebuilt = {**deepcopy(valid), **change}
            self.seal_rebuild()
            with (self.subTest(change=change), self.rebuild_pins('compact', shared_slot=True),
                  self.assertRaisesRegex(c.EvidenceError, 'not a successful')):
                c.load_rebuild(self.rb, self.ready, None, 'compact', {})
        self.rebuilt = valid
        self.entry['nativeUnavailable'] = {}
        self.seal_rebuild()
        with self.rebuild_pins('compact', shared_slot=True), self.assertRaisesRegex(c.EvidenceError, 'fixture coverage'):
            c.load_rebuild(self.rb, self.ready, None, 'compact', {})

    def test_unreachable_checkpoint_rejects_a_review_or_png(self):
        self.make_unreachable_rebuild()
        missing = c.SHOTS[9]
        review = self.case / 'contradictory-review.json'
        write_json(review, {'schema': c.REBUILD_REVIEW_SCHEMA, 'receipt_sha256': self.rebuild_sha,
                            'reviewer': 'Synthetic test', 'screenshots': {
                                missing: {'sha256': 'a' * 64, 'state': 'matched', 'note': 'Synthetic contradiction.'}}})
        with self.rebuild_pins('compact', shared_slot=True), self.assertRaisesRegex(c.EvidenceError, 'only its captured frames'):
            c.load_rebuild(self.rb, self.ready, review, 'compact', {})
        key = f'receipt-screenshots/{missing}'
        extra = hash_to(self.rb.parent / key, png(c.PROFILES['compact'], (92, 50, 62)))
        with self.rebuild_pins('compact', shared_slot=True), self.assertRaisesRegex(c.EvidenceError, 'cannot have an original PNG'):
            c.load_rebuild(self.rb, self.ready, None, 'compact', {})
        self.rebuilt['files_sha256'][key] = extra
        self.seal_rebuild()
        with self.rebuild_pins('compact', shared_slot=True), self.assertRaisesRegex(c.EvidenceError, 'unexpected capture file ledger'):
            c.load_rebuild(self.rb, self.ready, None, 'compact', {})

    def test_rebuild_batches_cannot_mix_reference_modes_even_across_profiles(self):
        out = self.case / 'wrong-mode.json'
        with redirect_stdout(StringIO()), redirect_stderr(StringIO()) as diagnostics:
            self.assertEqual(c.main(['--forge-full', str(self.forge), '--reference-compact', str(self.ref),
                                     '--rebuild-full-batch', 'missing-receipt.json', 'missing-review.json',
                                     '--rebuild-ready', 'missing-ready.json', '--output', str(out)]), 1)
        self.assertIn('separate reports', diagnostics.getvalue())
        self.assertFalse(out.exists())

    def test_legacy_path_cannot_relabel_known_rebuild_provenance_or_pixels(self):
        self.robj['baseline'] = c.REBUILD_BASELINE
        with self.assertRaisesRegex(c.EvidenceError, 'rebuild provenance is not historical'):
            self.report()
        self.robj.pop('baseline')
        with Image.open(BytesIO(self.ref_png)) as im:
            rgb = sha256(im.tobytes()).hexdigest()
        self.add_ref(self.scenario, png(c.PROFILES['full'], (32, 37, 44), 'Re-encoded rebuild fixture.'))
        with patch.object(c, 'REBUILD_FRAME_RGB', {rgb}), self.assertRaisesRegex(c.EvidenceError, 'not historical evidence'):
            self.report()

    def test_output_path_cannot_escape_validation_root(self):
        with self.assertRaisesRegex(c.EvidenceError, 'output must stay'):
            c.output_under_work(c.WORK / '..' / 'outside.json')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--test-root', type=Path, required=True)
    args = parser.parse_args()
    base = c.output_under_work(args.test_root)
    base.mkdir(parents=True, exist_ok=True)
    case_root = Path(tempfile.mkdtemp(prefix='synthetic-controller-', dir=base)).resolve()
    if case_root.parent != base or not case_root.is_relative_to(c.WORK.resolve()):
        raise SystemExit(f'Not a validated test directory: {case_root}')
    CompareTest.root = case_root
    try:
        result = unittest.main(argv=[__file__, '-v'], exit=False).result
    finally:
        # Do not clear the shared work tree or unrelated runs.
        final = case_root.resolve()
        if final == case_root and final.parent == base and final.is_relative_to(c.WORK.resolve()):
            shutil.rmtree(final)
    raise SystemExit(0 if result.wasSuccessful() else 1)
