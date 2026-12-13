"""Contract tests only: no world, files, JVM, slots, or sampled habitats are created."""

from contextlib import redirect_stderr, redirect_stdout
import gzip
from io import BytesIO, StringIO
import json
from pathlib import Path
import stat
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import verify as v


def named(tag_type, name, payload):
    key = name.encode("ascii")
    return bytes([tag_type]) + len(key).to_bytes(2, "big") + key + payload


def engine_tag(engine, key="Engine"):
    text = engine.encode("ascii")
    return named(8, key, len(text).to_bytes(2, "big") + text)


def engine_nbt(engine="modern_nether_v1", *, sibling=b"", inner=b"", key="Engine"):
    return named(10, "", named(10, "data", engine_tag(engine, key) + inner + b"\x00") + sibling + b"\x00")


def stock_gzip(payload):
    encoded = gzip.compress(payload, compresslevel=6, mtime=0)
    # Java 8 writes OS byte 0 regardless of the host.
    return encoded[:9] + b"\x00" + encoded[10:]


MARKER_BYTES = stock_gzip(engine_nbt())
LOCK_BYTES = (123456789).to_bytes(8, "big", signed=True)
REGION_NAME = "DIM-1/region/r.-2.0.mca"


class MemoryTree:
    """Path operations for an in-memory directory tree; no operating-system I/O."""

    def __init__(self):
        self.world = Path(Path.cwd().anchor) / "memory-audit" / "world"
        self.dirs = set(self.world.parents) | {self.world, *(self.world / d for d in v.DIRS)}
        self.files = {self.world / v.LOCK: LOCK_BYTES, self.world / v.MARKER: MARKER_BYTES}
        self.override = {}
        self.opened = []

    def add(self, name, content):
        path = self.world / name
        self.files[path] = content
        self.dirs.update(path.parents)

    def lstat(self, path):
        if path in self.override:
            return self.override[path]
        if path in self.dirs:
            mode = stat.S_IFDIR
        elif path in self.files:
            mode = stat.S_IFREG
        else:
            raise FileNotFoundError(str(path))
        return SimpleNamespace(st_mode=mode, st_nlink=1, st_file_attributes=0)

    def children(self, path):
        return iter(sorted(p for p in self.dirs | self.files.keys() if p != path and p.parent == path))

    def open(self, path, mode):
        if mode != "rb":
            raise AssertionError(f"Offline audit tried to open {path} with {mode}")
        self.opened.append(path)
        return BytesIO(self.files[path])

    def run(self, phase="scout"):
        with (patch.object(Path, "lstat", lambda p: self.lstat(p)),
              patch.object(Path, "iterdir", lambda p: self.children(p)),
              patch.object(Path, "open", lambda p, mode: self.open(p, mode))):
            return v.audit_world(self.world, phase)


class ProtocolAndMarkerTest(unittest.TestCase):
    def test_frozen_protocol(self):
        protocol = v.load_protocol()
        nests = protocol["nests"]
        self.assertEqual(nests["stratum"], ["nether", "nether_wastes"])
        self.assertEqual(protocol["world_seed"], 0x4E455354)
        self.assertEqual(nests["draw_seed"], 0x52424652414D45)
        self.assertEqual((nests["draw_count"], nests["max_direct_requests"]), (128, 9 * 128))
        reserialized = SimpleNamespace(read_bytes=lambda: json.dumps(protocol).encode("utf-8"))
        with patch.object(v, "PROTOCOL", reserialized), self.assertRaisesRegex(ValueError, "Frozen protocol bytes changed"):
            v.load_protocol()

    def test_pin_mismatch_is_rejected_before_inspection(self):
        wrong = SimpleNamespace(open=lambda mode: BytesIO(b"not the pinned file"))
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            v.pinned(wrong, "1" * 64, lambda _: self.fail("Unpinned data was inspected"))

    def test_exact_engine_marker(self):
        v.verify_marker(MARKER_BYTES)

    def test_engine_marker_is_not_any_nbt_or_any_gzip(self):
        crc_bad = MARKER_BYTES[:-8] + bytes([MARKER_BYTES[-8] ^ 1]) + MARKER_BYTES[-7:]
        for raw in (
            stock_gzip(engine_nbt("legacy")),
            stock_gzip(engine_nbt(key="engine")),
            stock_gzip(engine_nbt(inner=engine_tag("modern_nether_v1"))),
            stock_gzip(engine_nbt(inner=engine_tag("ignored", "Extra"))),
            stock_gzip(engine_nbt(sibling=engine_tag("ignored", "Outer"))),
            stock_gzip(engine_nbt() + b"\x00"), stock_gzip(b"\x00" * 4096),
            engine_nbt(), crc_bad, MARKER_BYTES[:-1], MARKER_BYTES + b"\x00",
            MARKER_BYTES + MARKER_BYTES, MARKER_BYTES + bytes(v.MARKER_LIMIT),
            MARKER_BYTES[:3] + b"\x10" + MARKER_BYTES[4:],  # comment flag
            MARKER_BYTES[:4] + b"\x01" + MARKER_BYTES[5:],  # nonzero mtime
        ):
            with self.subTest(raw=raw[:22]), self.assertRaisesRegex(ValueError, "ffd_nether_generation.dat"):
                v.verify_marker(raw)


class FootprintTest(unittest.TestCase):
    def test_scout_only_accepts_lock_and_marker(self):
        tree = MemoryTree()
        evidence = tree.run()
        self.assertEqual(evidence["files_sha256"], {v.LOCK: v.sha(LOCK_BYTES), v.MARKER: v.sha(MARKER_BYTES)})
        self.assertEqual(evidence["empty_region_headers"], 0)
        tree.add(REGION_NAME, v.EMPTY_HEADER)
        with self.assertRaisesRegex(ValueError, "Unexpected scout world file"):
            tree.run()

    def test_census_can_also_accept_exact_lookup_headers(self):
        tree = MemoryTree()
        tree.add(REGION_NAME, v.EMPTY_HEADER)
        tree.add("DIM-1/region/r.0.-1.mca", v.EMPTY_HEADER)
        evidence = tree.run("census")
        self.assertEqual(evidence["empty_region_headers"], 2)
        self.assertEqual(evidence["files_sha256"][REGION_NAME], v.sha(v.EMPTY_HEADER))

    def test_missing_initialization_file_is_not_an_empty_world_pass(self):
        for name in (v.LOCK, v.MARKER):
            tree = MemoryTree()
            del tree.files[tree.world / name]
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "Missing stock initialization files"):
                tree.run()

    def test_session_lock_positive_java_long_only(self):
        for raw in (b"", bytes(8), b"\xff" * 8, LOCK_BYTES[:-1], LOCK_BYTES + b"\x00"):
            tree = MemoryTree()
            tree.add(v.LOCK, raw)
            with self.subTest(raw=raw), self.assertRaisesRegex(ValueError, "positive big-endian Java long"):
                tree.run()

    def test_marker_path_must_contain_the_correct_engine(self):
        tree = MemoryTree()
        tree.add(v.MARKER, stock_gzip(engine_nbt("legacy")))
        with self.assertRaisesRegex(ValueError, "modern_nether_v1"):
            tree.run("census")

    def test_header_never_contains_offsets_timestamps_or_extra_sectors(self):
        for raw in (b"", bytes(4096), bytes(12288), v.EMPTY_HEADER + b"\x00",
                    b"\x01" + bytes(8191), bytes(4096) + b"\x01" + bytes(4095)):
            tree = MemoryTree()
            tree.add(REGION_NAME, raw)
            with self.subTest(length=len(raw), head=raw[:1]), self.assertRaisesRegex(ValueError, "two zero sectors"):
                tree.run("census")

    def test_only_canonical_nether_region_coordinates(self):
        for name in ("DIM-1/region/r.-0.0.mca", "DIM-1/region/r.01.0.mca", "DIM-1/region/r.0.+1.mca",
                     "DIM-1/region/r.0.67108864.mca", "DIM-1/region/r.0.-67108865.mca", "DIM-1/region/r.0.0.mcr",
                     "region/r.0.0.mca", "DIM1/region/r.0.0.mca"):
            tree = MemoryTree()
            tree.add(name, v.EMPTY_HEADER)
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "Unexpected"):
                tree.run("census")
            self.assertNotIn(tree.world / name, tree.opened)

    def test_world_saves_and_nonempty_bootstrap_directories_fail(self):
        for name in ("level.dat", "level.dat_old", "playerdata/abc.dat", "data/villages.dat", "data/idcounts.dat",
                     "data/functions/a.mcfunction", "data/advancements/a.json", "structures/a.nbt",
                     "DIM-1/data/ffd_nether_generation.dat", "DIM-1/data/idcounts.dat"):
            tree = MemoryTree()
            tree.add(name, MARKER_BYTES)
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "Unexpected"):
                tree.run("census")
            self.assertNotIn(tree.world / name, tree.opened)
        tree = MemoryTree()
        tree.dirs.add(tree.world / "DIM-1/poi")
        with self.assertRaisesRegex(ValueError, "Unexpected directory"):
            tree.run("census")

    def test_junction_ancestor_linked_files_and_special_files_fail_closed(self):
        for component, mode, attrs, count in (
            ("..", stat.S_IFDIR, stat.FILE_ATTRIBUTE_REPARSE_POINT, 1),
            (".", stat.S_IFLNK, 0, 1),
            ("DIM-1", stat.S_IFDIR, stat.FILE_ATTRIBUTE_REPARSE_POINT, 1),
            (v.MARKER, stat.S_IFLNK, 0, 1),
            (v.MARKER, stat.S_IFREG, 0, 2),
            (v.LOCK, stat.S_IFIFO, 0, 1),
        ):
            tree = MemoryTree()
            path = tree.world.parent if component == ".." else tree.world / component
            tree.override[path] = SimpleNamespace(st_mode=mode, st_nlink=count, st_file_attributes=attrs)
            with self.subTest(component=component, mode=mode), self.assertRaises(ValueError):
                tree.run("census")
            self.assertNotIn(path, tree.opened)

    def test_cli_cannot_publish_a_runtime_observation_and_rejection_has_no_json(self):
        opts = ["footprint", "--world", "unused", "--phase", "scout"]
        output = StringIO()
        with patch.object(v, "audit_world", return_value=MemoryTree().run()), redirect_stdout(output):
            self.assertEqual(v.main(opts), 0)
        self.assertIs(json.loads(output.getvalue())["runtime_observed"], False)
        output, error = StringIO(), StringIO()
        with (patch.object(v, "audit_world", side_effect=ValueError("bad marker")),
              redirect_stdout(output), redirect_stderr(error)):
            self.assertEqual(v.main(opts), 2)
        self.assertEqual(output.getvalue(), "")
        self.assertIn("bad marker", error.getvalue())


if __name__ == "__main__":
    unittest.main()
