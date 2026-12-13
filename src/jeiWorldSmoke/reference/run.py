"""Probe fixed 26.3 flower domains using the pin-checked cane reference bootstrap."""
import argparse
from difflib import unified_diff
import hashlib
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent
HARNESS_COMMIT = "e273b930a624ee33425b8b201236b15ae3f3ebae"
BEE_COUNT = 30
HEADER = "bee\tblock_tag\tentity_tag\tblock_ids\tentity_ids"
PASS = "PASS RB26 DEFAULT FLOWER DOMAINS"
METADATA = '''modLoader="javafml"
loaderVersion="[1,)"
license="All Rights Reserved"

[[mods]]
modId="rb26_flower_domains"
version="1.0.0"
displayName="RB26 Default Flower Domains GameTest"

[[dependencies.rb26_flower_domains]]
modId="resourcefulbees"
type="required"
versionRange="[2.0.1-alpha.1]"
ordering="AFTER"
side="BOTH"
'''


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--baseline", required=True, type=Path, help="prepared fixed 26.3 ModDev baseline (read only)")
    cli.add_argument("--harness", required=True, type=Path, help=f"Git repo containing cane harness {HARNESS_COMMIT}")
    cli.add_argument("--java-home", required=True, type=Path, help="JDK 25 directory")
    cli.add_argument("--work-root", required=True, type=Path, help="existing private scratch parent outside both checkouts")
    args = cli.parse_args()
    harness = args.harness.resolve(strict=True)
    # As in the Bee Locator reference, use the audited code, not the current harness worktree.
    try:
        code = subprocess.check_output(["git", "--no-replace-objects", "-C", str(harness), "show",
                                        HARNESS_COMMIT + ":run.py"])
    except subprocess.CalledProcessError:
        cli.error(f"--harness must contain {HARNESS_COMMIT}:run.py")
    runner = {"__file__": str(harness / "run.py"), "__name__": "pinned_reference_runner"}
    exec(compile(code, runner["__file__"], "exec"), runner)

    def stage(profile):
        for folder in ("config", "mods", "home"):
            (profile / folder).mkdir(parents=True)
        (profile / ".rb26-flowers-probe").touch()
        runner["write"](profile / "config/resourceful-config-web.json", runner["CONFIG_WEB"])

    def verify(scratch, profile, code):
        log = runner["verify_headless"](scratch, profile, code)
        evidence = profile / "flower-domains.tsv"
        expected = ROOT / evidence.name
        actual_bytes = evidence.read_bytes()
        lines = actual_bytes.decode("utf-8").splitlines()
        runner["require"](len(lines) == BEE_COUNT + 2 and lines[:1] == [HEADER] and lines[-1:] == [PASS]
                          and all(len(line.split("\t")) == 5 for line in lines[1:-1]),
                          f"Expected a five-column TSV for {BEE_COUNT} bees and the PASS marker: {evidence}")
        expected_bytes = expected.read_bytes()
        if actual_bytes != expected_bytes:
            diff = "".join(unified_diff(expected_bytes.decode("utf-8").splitlines(keepends=True),
                                        actual_bytes.decode("utf-8").splitlines(keepends=True),
                                        fromfile=str(expected), tofile=str(evidence)))
            raise SystemExit(f"Flower domains differ from the checked-in snapshot: {evidence}\n{diff}")
        runner["dump"](scratch / "verified-results.json", {
            "harness_commit": HARNESS_COMMIT, "jvm_exit": code, "bee_count": BEE_COUNT, "sentinel": PASS,
            "evidence": str(evidence), "snapshot_sha256": hashlib.sha256(actual_bytes).hexdigest(),
            "game_log": str(log), "no_eula_or_server_properties": True,
        })
        print(f"{PASS}: {BEE_COUNT} bees, byte-for-byte snapshot match ({evidence})", flush=True)

    runner["run_game"](args.baseline.resolve(strict=True), args.java_home.resolve(strict=True),
                       args.work_root.resolve(strict=True), name="rb26-flower-domain", package="local.rb26.flowers",
                       sources=ROOT, probe_class="FlowersProbe", metadata=METADATA,
                       profile_setup=stage, verify_results=verify)


if __name__ == "__main__":
    main()
