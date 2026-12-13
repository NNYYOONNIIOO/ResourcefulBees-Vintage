"""R99 V1 input check and optional export of selected original 26.3 evidence.

No launch, slot queries, Gradle, dependency resolution, or Git index access.
Only --export-reference writes, exclusively to validation/tmp/v1-r99.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import stat
import subprocess
import sys

REPO = Path(__file__).resolve().parents[2]
VALIDATION = REPO.parents[1] / "work" / "forge-validation"
TMP = VALIDATION / "tmp"
OUTPUT = TMP / "v1-r99"
ARCHIVE_TREE = "6306c024e5962613dd0fd201e15fef01d5fcaf8e"
R98 = "a200c190fa49235b8098895354c477ec5e5cb87eefddbc580b6514a402efd556"
DONOR = "c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7"
PORT = REPO.parent / "ResourcefulBees-Vintage-Forge-1.12.2-r98.jar"
FINAL = VALIDATION / "receipts/systems-ffd171-r98-final.json"
PINS = {
    "r98": (PORT, R98),
    "r98_receipt": (FINAL, "7f0830ebaf401bc288b92efb9125265a224ac5432d5b19d288b4c8d640715a2a"),
    "java8u202": (Path("C:/Program Files/Java/jdk1.8.0_202/bin/java.exe"),
                   "c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47"),
    "forge2859_installer": (VALIDATION / "inputs/forge-installer.jar",
                             "dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76"),
    "ffd171_9983436": (
        VALIDATION / "inputs/maven/curse/maven/farmers-future-delight-1637097/9983436"
        / "farmers-future-delight-1637097-9983436.jar",
        "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76"),
    "jei_4.16.1.1013": (
        Path("C:/Users/wubid/.gradle/caches/modules-2/files-2.1/mezz.jei/jei_1.12.2/4.16.1.1013"
             "/91767806d0329ef91b9277142a359b078c57e92d/jei_1.12.2-4.16.1.1013.jar"),
        "52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685"),
    "donor_controller_receipt": (
        VALIDATION / "colony-controller-ui/source-rebuild-26.3/controller-client-ready.json",
        "92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c"),
    "donor_controller_frame_pairs": (
        VALIDATION / "colony-controller-ui/compare/source-rebuild-controller-r26-r28-tail-forge-r6-r29.json",
        "a69e82907c921a9f0eb6beed6f9b79cc9dbe9be3883ba6ab5323644bbdddbfec"),
}
CAPTURES = {
    "run-06": ("3ed44d92bcbf523ced1d9f6d64728bc4cf86ddfc071423030a38f2ebcb580dc7",
               "5d6af465e43bd5f925dc4120f396d6dbb25679b0597804370e0094642c1e1231"),
    "run-07": ("6e2b5c7936ee8c9c67227d1d52ce0b20a680d3aff68e07ae05644164a517eda5",
               "484156dc2c3b5d888ec3f58fe1274327191662f6d02fe28debd12dc7289b4bc9"),
    "run-08": ("97d0ea2345de9747fe6a411d66f7b991b4a7ba541518a655bfb16ddcd71ff3da",
               "6b5216d006fe83146db9317a4a74c3f5d2f6df52dedfb2bcd722c984391b1ef2"),
}
DONOR_INPUTS_SHA = "b3be806c421ac4b2b6f1524340ca95ef156cbe00b0d1cdde17b961a16fafc0b3"
FRAMES = {
    "run-06/game/screenshots/normal-home-before-discovery-sync.png": "43a0b11e539a2ac9fcc88fad7ffb1aeb688509bf8451ef164b545351f4186484",
    "run-06/game/screenshots/normal-home-after-discovery-sync.png": "ea690db3a74e1a45e82a5b759d530b276b68496b5eb5095a9f2c1fe19ff23255",
    "run-06/game/screenshots/normal-selected-after-abbee-revoked.png": "55ec1434874a53f18bbc829057f53868f2b426ca26e4b0f47b9b8e489dae5f49",
    "run-06/game/screenshots/bees-activate-focused-row-with-enter.png": "063ace9403b7cb953566efc65bb5f2994db24e3d9b0d553343086b754f850505",
    "run-06/game/screenshots/popup-enter-at-nonzero-offset.png": "b0dc67bb002970efae74b02d62475c9bf91b1335c005f615602d0c6ed666e999",
    "run-07/game/screenshots/normal-home.png": "a726e8f39e8d932f84cb43c2f2f60afc3af13e60a21bc2fb2a340b27cd5a6d7b",
    "run-07/game/screenshots/creative-home.png": "7221406fe252f63ae0c2334ae173e1d421bd0d630b2d1cfb8e5f25c13a2c562f",
    "run-07/game/screenshots/normal-search-hidden-coal.png": "52e8a7751d6a55ac020e964648e27c234de4a4c3f9900b939a07be83f510b658",
    "run-07/game/screenshots/normal-search-mixed-case-trimmed.png": "2ea80f21b17e6a975cb2de72e33cd8ebbe062d2f89d8f350733576e0b0c00176",
    "run-07/game/screenshots/normal-selected.png": "90ddf7584cc60dd264ce96efbbee74e4095d0ca628051275ef035fc20805526b",
    "run-07/game/screenshots/sort-popup.png": "2cad74ce901592c8971c33fcb690e041017c57a0c96bd759cb8b83d587c14f4f",
    "run-07/game/screenshots/creative-click-partial-row-inside.png": "8376b262522ca9652463e3bf681bc1c85b2b8fb9f16e7b2635c0151ef52024c4",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_hash(label, actual, expected):
    require(actual == expected, f"{label}: expected SHA-256 {expected}, got {actual}")


def pin_file(path, expected):
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
    check_hash(path, digest.hexdigest(), expected)


def archive_blob(relative):
    # Object-only read of the documented cleanup archive; never checkout, fetch or write a ref.
    env = {**os.environ, "GIT_NO_REPLACE_OBJECTS": "1", "GIT_NO_LAZY_FETCH": "1"}
    return subprocess.check_output([
        "git", "--no-optional-locks", f"--git-dir={REPO / '.git'}",
        "cat-file", "blob", f"{ARCHIVE_TREE}:{relative}",
    ], cwd=REPO, env=env)


def reference_files(read_blob=archive_blob):
    files = {}

    def read(relative, expected):
        data = read_blob(relative)
        check_hash(relative, hashlib.sha256(data).hexdigest(), expected)
        files[relative] = data
        return data

    versions = {"minecraft": "26.3", "neoforge": "26.3.0.46-beta",
                "resourcefulbees": "2.0.1-alpha.1", "olympus": "1.9.5"}
    for run, (capture_sha, exit_sha) in CAPTURES.items():
        capture = json.loads(read(f"{run}/game/sidebar-capture.json", capture_sha))
        pins = json.loads(read(f"{run}/upstream-sha256.json", DONOR_INPUTS_SHA))
        witness = read(f"{run}/desktop.txt", exit_sha)
        require(capture["versions"] == versions and capture["completed"] is True
                and capture["gui"] == [512, 384, 2] and capture["language"] == "en_us"
                and DONOR in pins.values() and b"Private child exit: 0" in witness,
                f"{run}: wrong donor, capture profile, or exit")
        named = {f"{run}/game/{frame['screenshot']}" for frame in capture["frames"]
                 if frame.get("screenshot")}
        for relative, expected in FRAMES.items():
            if relative.startswith(run + "/"):
                require(relative in named, f"{relative}: not named by the archived capture")
                read(relative, expected)
    return files


def plain_dir(path):
    info = path.lstat()
    require(stat.S_ISDIR(info.st_mode) and not (
        getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
        f"Expected a real directory: {path}")


def export_file(path, data):
    # The caller supplies only fixed paths; reject links along the output path.
    require(OUTPUT in path.parents, f"Not in V1 scratch: {path}")
    parent = TMP
    for name in path.relative_to(TMP).parts[:-1]:
        parent /= name
        parent.mkdir(exist_ok=True)
        plain_dir(parent)
    try:
        with path.open("xb") as handle:
            handle.write(data)
    except FileExistsError:
        info = path.lstat()
        require(stat.S_ISREG(info.st_mode) and not (
            getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
            f"Not a regular output file: {path}")
        require(path.read_bytes() == data, f"Will not overwrite a different file: {path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--export-reference", action="store_true", help="export the pinned donor PNGs and receipts")
    args = parser.parse_args()
    for path, sha in PINS.values():
        pin_file(path, sha)
    receipt = json.loads(FINAL.read_bytes())
    require(receipt["status"] == "offline_pass_live_not_run"
            and receipt["release_jar"]["sha256"] == R98
            and Path(receipt["release_jar"]["path"]) == PORT
            and receipt["release_jar"]["bytes"] == PORT.stat().st_size,
            "R98 receipt does not identify this sealed offline-only release")
    files = reference_files()
    report = {
        "status": "PINS_OK_R98_LIVE_NOT_RUN",
        "slot_checked": False,
        "r98_client_evidence": False,
        "inputs": {key: {"path": path.as_posix(), "sha256": sha} for key, (path, sha) in PINS.items()},
        "donor_reference": {
            "kind": "historical_26.3_beepedia_not_r98", "tree": ARCHIVE_TREE,
            "root": "reference-26.3-beepedia", "png_count": len(FRAMES),
            "files": {path: hashlib.sha256(data).hexdigest() for path, data in files.items()},
        },
    }
    if args.export_reference:
        for ancestor in reversed((TMP, *TMP.parents)):
            plain_dir(ancestor)
        for relative, data in files.items():
            export_file(OUTPUT / "reference-26.3-beepedia" / relative, data)
        export_file(OUTPUT / "preflight.json", (json.dumps(report, indent=2) + "\n").encode("utf-8"))
    print(f"{report['status']}: {len(PINS)} input pins, {len(FRAMES)} donor PNGs, {len(CAPTURES)} archived runs")
    if args.export_reference:
        print(OUTPUT / "preflight.json")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, subprocess.CalledProcessError) as error:
        print(f"V1 INPUT CHECK REFUSED: {error}", file=sys.stderr)
        sys.exit(1)
