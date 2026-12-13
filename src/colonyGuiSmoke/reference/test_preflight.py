"""Synthetic offline checks. No JVM, network, real slot or client evidence."""
from hashlib import sha1
import argparse
import json
import os
import runpy
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import preflight as p


def write(path, contents):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(contents if isinstance(contents, bytes) else contents.encode('utf-8'))
    return path


def make_zip(path, entries):
    path.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(path, 'w') as jar:
        for name, data in entries.items():
            jar.writestr(name, data)
    return path


class PreflightTest(unittest.TestCase):
    def setUp(self):
        scratch = (p.WORK / 'tmp').resolve(strict=True)
        self.assertTrue(scratch.is_relative_to(p.WORK.resolve(strict=True)))
        temp = tempfile.TemporaryDirectory(prefix='rb26-preflight-test-', dir=scratch)
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve(strict=True)
        self.assertEqual(self.root.parent, scratch)
        self.reference = self.root / 'colony-controller-ui'
        self.reference.mkdir()
        self.slot = self.root / 'run' / 'rb-active-instance'
        self.enterContext(patch.multiple(p, SLOT=self.slot, REFERENCE_ROOT=self.reference))
        self.build = self.root / 'source path' / 'build'
        self.md = self.build / 'moddev'
        self.classes, self.resources = self.build / 'classes/java/main', self.build / 'resources/main'
        self.assets = self.root / 'asset path'
        self.java = self.root / 'Java'
        self.ver = self.root / 'version.json'
        self.raw = self.root / 'official-client.jar'

    def seed(self, server=False):
        mc = {'version.json': json.dumps({'id': '26.3'})}
        if not server:
            mc.update({p.entry(name): b'bytes' for name in p.MC_CLASSES})
        else:
            mc[p.entry('net.minecraft.server.Main')] = b'not a client'
        make_zip(self.raw, mc)
        patched = make_zip(self.md / 'artifacts' / p.PATCHED, {**mc, 'extra/client_patch': b'patched'})
        rb_classes = {name: b'class' for name in (p.RB_SCREEN, p.RB_PACKAGE + 'common/menus/ColonyControllerMenu.class',
                                                   p.RB_PACKAGE + 'common/blocks/ColonyControllerBlock.class')}
        rb_data = {'assets/resourcefulbees/lang/en_us.json': b'{}'}
        for folder, entries in ((self.classes, rb_classes), (self.resources, rb_data)):
            for name, data in entries.items():
                write(folder / name, data)
        rb = make_zip(self.build / 'libs' / p.RB_JAR, {**rb_classes, **rb_data, **dict.fromkeys(p.JAR_ONLY, b'jar only')})
        libs = {name: make_zip(self.root / 'maven' / name, {'data': name}) for name in (p.UNIVERSAL, p.OLYMPUS, p.JEI)}
        launcher = make_zip(self.root / 'cache' / 'devlaunch.jar', {p.entry(p.DEV_MAIN): b'devlaunch'})
        loader = make_zip(self.root / 'cache' / 'loader.jar', {p.entry(p.CLIENT_MAIN): b'loader'})
        cp = [self.classes, self.resources, patched, *libs.values(), launcher, loader]
        self.cp = self.md / p.ARGFILES[0]
        self.vm = self.md / p.ARGFILES[1]
        self.program = self.md / p.ARGFILES[2]
        log_config = write(self.md / 'clientLog4j2.xml', '<Configuration/>')
        write(self.cp, '# synthetic ModDev classpath\n' + p.argfile(['-classpath', ';'.join(map(str, cp))]))
        write(self.vm, p.argfile(['-Dforge.logging.markers=REGISTRIES', '-Dlog4j2.configurationFile=' + str(log_config),
                                 '--add-opens', 'java.base/java.lang=ALL-UNNAMED']))
        write(self.program, p.argfile([*p.PROGRAM_PREFIX, str(self.assets)]))
        data = b'synthetic asset bytes'
        asset_hash = sha1(data).hexdigest()
        self.object = write(self.assets / 'objects' / asset_hash[:2] / asset_hash, data)
        item = {'hash': asset_hash, 'size': len(data)}
        index = write(self.assets / 'indexes/34.json', json.dumps({'objects': {'a': item, 'alias': item}}))
        write(self.ver, json.dumps({'id': p.MC, 'mainClass': p.MOJANG_MAIN, 'javaVersion': {'majorVersion': 25},
                                    'downloads': {'client': {'sha1': p.digest(self.raw, 'sha1'), 'size': self.raw.stat().st_size}},
                                    'assetIndex': {'id': '34', 'sha1': p.digest(index, 'sha1'), 'size': index.stat().st_size}}))
        for tool in ('java.exe', 'javac.exe', 'jar.exe'):
            write(self.java / 'bin' / tool, b'never execute')
        write(self.java / 'release', 'JAVA_VERSION="25.0.3"\nOS_NAME="Windows"\nOS_ARCH="x86_64"\n')
        self.jars = {p.PATCHED: patched, p.RB_JAR: rb, **libs}
        self.enterContext(patch.multiple(p, PINS={name: p.digest(path) for name, path in self.jars.items()},
                                         VERSION_HASH=p.digest(self.ver), CLIENT_HASH=p.digest(self.raw, 'sha1'),
                                         CLIENT_SIZE=self.raw.stat().st_size, OFFICIAL_INDEX_HASH=p.digest(index, 'sha1')))

    def seed_rebuild(self):
        self.seed()
        log = self.md / 'clientLog4j2.xml'
        write(self.vm, p.argfile(p.args_from(self.vm) + sorted(p.REBUILT_VM_FLAGS)))
        cp = p.split_paths(p.args_from(self.cp)[1])
        patched = self.jars[p.PATCHED]
        handoff = {'baseline': p.REBUILD, 'status': 'inputs_verified_not_launched', 'build': str(self.build),
                   'java': p.java_version(self.java), 'classpath': list(map(str, cp)), 'module_path': [],
                   'classpath_audit': p.inspect_classpath(cp, [], self.build, patched, self.classes, self.resources)}
        self.ready = write(self.build.parent / 'controller-client-ready.json', json.dumps(handoff))
        self.enterContext(patch.multiple(p, REBUILT_READY_SHA=p.digest(self.ready), REBUILT_PATCHED_SHA=p.digest(patched),
                                         REBUILT_ARGS={name: p.digest(self.md / name) for name in p.ARGFILES},
                                         REBUILT_LOG_CONFIG_SHA=p.digest(log), PINS=p.PINS | {p.PATCHED: '0' * 64}))

    def check(self, profile='full', baseline=p.HISTORICAL):
        return p.audit(self.build, self.ver, self.raw, self.java, profile, baseline=baseline)

    def test_rebuild_explicitly_uses_different_pins_and_pinned_log_uri(self):
        self.seed_rebuild()
        historical = self.check()
        self.assertIn('patched_dev_jar', historical['blockers'])
        self.assertIn('client_vm', historical['blockers'])
        rebuild = self.check(baseline=p.REBUILD)
        self.assertEqual(rebuild['status'], 'inputs_verified_not_launched', rebuild['blockers'])
        self.assertEqual(rebuild['verified']['source_rebuild_ready']['sha256'], p.digest(self.ready))
        args = p.args_from(write(self.root / 'rebuilt-java.args', rebuild['plan']['files']['java.args']))
        self.assertTrue(p.REBUILT_VM_FLAGS <= set(args))
        self.assertIn('-Dlog4j2.configurationFile=' + (self.md / 'clientLog4j2.xml').as_uri(), args)

    def test_rebuild_rejects_even_semantically_identical_argfile_or_handoff_changes(self):
        self.seed_rebuild()
        self.vm.write_bytes(self.vm.read_bytes() + b'\n# harmless but wrong pin')
        self.ready.write_bytes(self.ready.read_bytes() + b'\n')
        report = self.check(baseline=p.REBUILD)
        self.assertIn('sha256', report['blockers']['clientRunVmArgs.txt'])
        self.assertIn('sha256', report['blockers']['source_rebuild_ready'])
        self.assertNotIn('plan', report)

    def test_rebuild_rejects_changed_transitive_jar_jdk_and_log_configuration(self):
        self.seed_rebuild()
        lib = next(path for path in p.split_paths(p.args_from(self.cp)[1]) if 'devlaunch' in path.name.lower())
        with ZipFile(lib, 'a') as jar:
            jar.writestr('extra/resource', b'looks good but is the wrong digest')
        (self.java / 'bin/java.exe').write_bytes(b'different JVM')
        (self.md / 'clientLog4j2.xml').write_text('<Configuration status="fatal"/>', encoding='utf-8')
        rejected = self.check(baseline=p.REBUILD)['blockers']
        self.assertIn('JDK differs', rejected['java_25'])
        self.assertIn('sha256', rejected['client_vm'])
        write(self.md / 'clientLog4j2.xml', '<Configuration/>')
        self.assertIn('classpath bytes', self.check(baseline=p.REBUILD)['blockers']['effective_jar_classpath'])

    def test_runner_requires_real_exit_witness_and_exact_subset_hashes(self):
        runner = runpy.run_path(str(p.HERE / 'run-reference.py'))
        desktop = write(self.root / 'desktop.txt', 'Private child PID: 123\nPrivate child exit: 0\n')
        self.assertTrue(runner['child_exited'](desktop, 0))
        self.assertFalse(runner['child_exited'](desktop, 1))
        write(desktop, 'Private child PID: 123\nPrivate child exit: 259\n')
        self.assertFalse(runner['child_exited'](desktop, 259))
        self.assertFalse(runner['child_exited'](write(desktop, 'Private child exit: 0\n'), 0))
        with self.assertRaises(argparse.ArgumentTypeError):
            runner['receipt_name']('rb26-../overwritten')
        png = '04-courier-automatic.png'
        digest = '0' * 64  # synthetic receipt, not a PNG or runtime run
        fixture = {'status': 'captured_review_required', 'profile': 'full', 'requested': [png],
                   'screenshots': {png: {'sha256': digest}}}
        path = write(self.root / 'controller-entry.json', json.dumps(fixture))
        files = {path.name: p.digest(path), f'receipt-screenshots/{png}': digest}
        self.assertEqual(runner['validated_capture'](self.root, files, {'profile': 'full', 'scenes': ('04',)}),
                         {'capture_status': 'captured_review_required'})
        self.assertIsNone(runner['validated_capture'](self.root, files, {'profile': 'full', 'scenes': ('01', '04')}))
        files[f'receipt-screenshots/{png}'] = '1' * 64
        self.assertIsNone(runner['validated_capture'](self.root, files, {'profile': 'full', 'scenes': ('04',)}))

    @unittest.skipUnless(os.name == 'nt', 'Windows private-desktop runner contract')
    def test_runner_refuses_the_forge_slot_without_touching_it(self):
        self.seed_rebuild()
        runner = runpy.run_path(str(p.HERE / 'run-reference.py'))
        owner_file = write(self.slot / 'forge-owner.txt', 'reserved by Forge')
        identity = self.slot.lstat()
        args = argparse.Namespace(receipt_name='rb26-test-occupied', baseline=p.REBUILD, build=self.build,
                                  version_json=self.ver, client_jar=self.raw, java_home=self.java,
                                  profile='compact', scenes=('06', '07', '08'), start_delay=0)
        with patch('subprocess.run', side_effect=AssertionError('Must not compile or launch')):
            self.assertEqual(runner['run'](args), 1)
        self.assertEqual(list(self.slot.iterdir()), [owner_file])
        self.assertTrue(os.path.samestat(self.slot.lstat(), identity))
        self.assertEqual(owner_file.read_text('utf-8'), 'reserved by Forge')
        evidence = p.REFERENCE_ROOT / 'reference-captures' / args.receipt_name
        proof = json.loads((evidence / 'receipt.json').read_bytes())
        self.assertEqual(proof['runtime'], str(self.slot))
        self.assertEqual(proof['slot_policy'], 'not_reserved')
        self.assertFalse(proof['launch_attempted'])
        self.assertIn('Validation instance already exists', proof['error'])
        self.assertEqual(p.default_build(p.REBUILD), self.reference / 'source-rebuild-26.3/build')
        self.assertFalse((self.slot.parent / 'reference-captures').exists())

    def test_route_subset_keeps_the_six_case_default(self):
        self.assertEqual(p.scene_subset('08,06,07'), ('06', '07', '08'))
        self.assertEqual(p.scene_subset('08'), ('08',))
        self.assertEqual(p.DEFAULT_SCENES, ('01', '02', '03', '04', '05', '11'))

    def test_continuation_subset_compiles_with_pins_and_canonical_order(self):
        self.seed_rebuild()
        scenes = p.scene_subset('13,10,12,09')
        self.assertEqual(scenes, ('09', '10', '12', '13'))
        report = p.audit(self.build, self.ver, self.raw, self.java, 'compact', scenes, p.REBUILD)
        self.assertEqual(report['status'], 'inputs_verified_not_launched', report['blockers'])
        files = report['plan']['files']
        args = p.args_from(write(self.root / 'subset-java.args', files['java.args']))
        compile_args = p.args_from(write(self.root / 'subset-javac.args', files['fixture-javac.args']))
        self.assertIn('-Drb26.controller.scenes=09,10,12,13', args)
        for source in p.FIXTURE_SOURCES:
            self.assertIn(source.as_posix(), compile_args)
            self.assertEqual(report['verified']['sidecar_and_private_launcher'][str(source)], p.digest(source))
        self.assertFalse(self.slot.exists())

    def test_compact_partial_requires_exact_native_clip_and_focus_evidence(self):
        validate = runpy.run_path(str(p.HERE / 'run-reference.py'))['validated_capture']
        scenes = ('09', '10', '12', '13')
        requested = [p.SCENE_PNGS[s] for s in scenes]
        unavailable = {p.SCENE_PNGS['10']: 'compact_preferred_not_reached_by_mouse_or_tab'}
        shots = {n: {'sha256': 'a' * 64} for n in requested if n not in unavailable}
        action = {'method': 'not_reached', 'mouseClippedEvenAtMaxScroll': True,
                  'targetVisibleBounds': [100, 270, 216, 0], 'tabFocusIndexes': [0, 1, 2, 3, -1]}
        fixture = {'status': 'partial_capture_review_required', 'profile': 'compact', 'requested': requested,
                   'screenshots': shots, 'nativeUnavailable': unavailable, 'unavailable': unavailable,
                   'nativeActions': {'continuation': {'preferredInput': action}}}
        path = self.root / 'controller-entry.json'
        files = {f"receipt-screenshots/{name}": shot['sha256'] for name, shot in shots.items()}

        def validate_fixture(profile='compact'):
            write(path, json.dumps(fixture))
            return validate(self.root, {path.name: p.digest(path), **files}, {'profile': profile, 'scenes': scenes})

        self.assertEqual(validate_fixture(), {'capture_status': fixture['status'], 'native_unavailable': unavailable})
        fixture['profile'] = 'full'
        self.assertIsNone(validate_fixture('full'))
        fixture['profile'] = 'compact'
        action['targetVisibleBounds'][-1] = 2
        self.assertIsNone(validate_fixture())
        action['targetVisibleBounds'][-1] = 0
        action['tabFocusIndexes'][-1] = 4  # the fixture must try Enter if it reaches that row
        self.assertIsNone(validate_fixture())
        action['tabFocusIndexes'][-1] = -1
        files[f"receipt-screenshots/{p.SCENE_PNGS['10']}"] = 'b' * 64  # cannot discard a captured corrupt/extra frame
        self.assertIsNone(validate_fixture())
        files.pop(f"receipt-screenshots/{p.SCENE_PNGS['10']}")
        name = p.SCENE_PNGS['12']
        fixture['screenshots'] = {n: shot for n, shot in shots.items() if n != name}
        missing = files.pop(f'receipt-screenshots/{name}')
        self.assertIsNone(validate_fixture())
        fixture['screenshots'] = shots
        files[f'receipt-screenshots/{name}'] = missing
        fixture['status'] = 'captured_review_required'
        self.assertIsNone(validate_fixture())
        fixture['status'] = 'fixture_failed'
        self.assertIsNone(validate_fixture())

    def test_complete_synthetic_inputs_yield_unlaunched_plan(self):
        self.seed()
        report = self.check('compact')
        self.assertEqual(report['status'], 'inputs_verified_not_launched', report['blockers'])
        self.assertEqual(report['capture'], 'not_run')
        self.assertEqual(report['verified']['assets']['object_files_verified'], 1)  # deduplicated aliases
        self.assertEqual(report['verified']['assets']['variant'], 'official_mojang_metadata')
        self.assertFalse(self.slot.exists())
        plan = report['plan']
        argv = p.args_from(write(self.root / 'test-java.args', plan['files']['java.args']))
        self.assertEqual(argv.count(p.DEV_MAIN), 1)
        self.assertEqual(argv[argv.index(p.DEV_MAIN) + 1], p.CLIENT_MAIN)
        self.assertEqual(argv[argv.index('--width') + 1:argv.index('--height') + 2], ['854', '--height', '480'])
        self.assertEqual(plan['environment']['TEMP'], str(self.slot / 'tmp'))
        self.assertTrue(all(str(self.slot) in value for key, value in plan['environment'].items() if value))

    def test_selected_scenes_reach_the_private_client_in_fixture_order(self):
        self.seed()
        scenes = p.scene_subset('11,04,01')
        report = p.audit(self.build, self.ver, self.raw, self.java, 'compact', scenes)
        self.assertEqual(report['status'], 'inputs_verified_not_launched', report['blockers'])
        self.assertEqual(report['scenes'], ('01', '04', '11'))
        args = p.args_from(write(self.root / 'subset-java.args', report['plan']['files']['java.args']))
        self.assertIn('-Drb26.controller.scenes=01,04,11', args)
        self.assertIn('-Drb26.controller.profile=compact', args)

    def test_scene_ids_reject_unknown_empty_or_repeated_values(self):
        for text in ('00', '14', '', '01,', '03,03'):
            with self.subTest(text=text), self.assertRaises(argparse.ArgumentTypeError):
                p.scene_subset(text)

    def test_missing_inputs_and_server_substitution_are_not_ready(self):
        report = self.check()
        self.assertEqual(report['status'], 'blocked')
        self.assertIn('mojang_client_jar', report['blockers'])
        self.assertNotIn('plan', report)
        self.seed(server=True)  # even matching byte pins do not upgrade a server archive into a client
        report = self.check()
        self.assertIn('lacks the Minecraft client', report['blockers']['mojang_client_jar'])
        self.assertIn('lacks the Minecraft client', report['blockers']['patched_client_classes'])
        self.assertNotIn('plan', report)

    def test_mojang_manifest_is_pinned_not_just_a_version_label(self):
        self.seed()
        self.ver.write_bytes(self.ver.read_bytes() + b'\n')
        self.assertIn('sha256', self.check()['blockers']['mojang_version_json'])

    def test_rejects_server_data_wrong_neoforge_and_custom_arguments(self):
        self.seed()
        for offset, value in ((0, 'net.neoforged.fml.startup.Server'), (2, '26.3.0.45-beta'), (4, '33')):
            tokens = [*p.PROGRAM_PREFIX, str(self.assets)]
            tokens[offset] = value
            write(self.program, p.argfile(tokens))
            self.assertIn('client_startup', self.check()['blockers'])
        write(self.program, p.argfile([*p.PROGRAM_PREFIX, str(self.assets), '--gameDir', str(self.root)]))
        self.assertIn('client_startup', self.check()['blockers'])

    def test_vm_cannot_replace_main_use_agent_or_change_private_dirs(self):
        for tokens in (['-classpath', 'override'], ['-javaagent:other.jar'], ['-Duser.home=elsewhere'], ['-jar', 'server.jar']):
            with self.subTest(tokens=tokens), self.assertRaises(ValueError):
                p.vm_args(tokens)
        with self.assertRaisesRegex(ValueError, 'argument syntax'):
            p.args_from(write(self.root / 'nested.args', '@elsewhere.args\n'))

    def test_missing_or_modified_asset_blocks_staging(self):
        self.seed()
        self.object.write_bytes(b's' * self.object.stat().st_size)
        self.assertIn('object failures', self.check()['blockers']['assets'])
        self.object.unlink()
        self.assertIn('missing', self.check()['blockers']['assets'])

    def test_historical_asset_index_is_reported_separately(self):
        self.seed()
        index = self.assets / 'indexes/34.json'
        official = {'size': index.stat().st_size}
        item = json.loads(index.read_bytes())['objects']['a']
        write(index, json.dumps({'objects': {f'old/{i}': item for i in range(5149)}}))
        with patch.object(p, 'ARCHIVED_INDEX_HASH', p.digest(index, 'sha1')):
            scanned = p.asset_objects(self.assets, official)
        self.assertEqual(scanned['variant'], 'archived_moddev_index')
        self.assertEqual(scanned['object_files_verified'], 1)

    def test_cp_uses_actual_pins_and_no_shadowed_client_startup(self):
        self.seed()
        old = p.args_from(self.cp)
        other = make_zip(self.root / 'cache' / 'another.jar', {p.entry(p.DEV_MAIN): b'wrong'})
        write(self.cp, p.argfile([old[0], old[1] + ';' + str(other)]))
        self.assertIn('ambiguous', self.check()['blockers']['effective_jar_classpath'])
        write(self.cp, p.argfile(old))
        self.jars[p.UNIVERSAL].write_bytes(self.jars[p.UNIVERSAL].read_bytes() + b'tampered')
        self.assertIn('sha256', self.check()['blockers']['effective_jar_classpath'])

    def test_exploded_source_set_matches_rb_pin_and_rejects_extra_bytes(self):
        self.seed()
        write(self.classes / p.RB_SCREEN, b'wrong controller content with the right name')
        self.assertIn('different bytes', self.check()['blockers']['exploded_source_sets'])

    def test_staging_checks_exact_slot_and_does_not_reuse_nonempty_slot(self):
        self.seed()
        report = self.check()
        self.slot.mkdir(parents=True)
        with self.assertRaisesRegex(ValueError, 'canonical'):
            p.stage_owned_slot(report, self.slot.parent, self.slot.parent.lstat())
        identity = self.slot.lstat()
        p.stage_owned_slot(report, self.slot, identity)
        self.assertTrue((self.slot / 'game/.rb26-controller-fixture').is_file())
        self.assertTrue((self.slot / 'spec.json').is_file())
        self.assertFalse((self.slot / 'game/screenshots').exists())
        with self.assertRaisesRegex(ValueError, 'not empty'):
            p.stage_owned_slot(report, self.slot, identity)


if __name__ == '__main__':
    unittest.main(verbosity=2)
