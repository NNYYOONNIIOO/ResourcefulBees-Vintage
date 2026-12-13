"""Run the exact-tick NeoForge witness with the read-only e273b93 bootstrap."""

import argparse
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory


ROOT = Path(__file__).resolve().parent
REFERENCE = "e273b930a624ee33425b8b201236b15ae3f3ebae"
PASS = "PASS RB26 CANE TIMING: next-tick survival, rescue, and ungated random growth"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("reference", "baseline", "java-home", "work-root"):
        parser.add_argument("--" + name, required=True, type=Path)
    args = parser.parse_args()
    reference = args.reference.resolve(strict=True)
    baseline = args.baseline.resolve(strict=True)
    work = args.work_root.resolve(strict=True)
    if any((p / ".git").exists() for p in (work, *work.parents)) or any(
            work.is_relative_to(p) for p in (reference, baseline)):
        raise ValueError("Use a scratch parent outside the reference, baseline, and all Git checkouts")
    # Read committed inputs even if the caller's reference checkout is on a different branch.
    with TemporaryDirectory(prefix="rb26-cane-bootstrap-", dir=work) as temp:
        files = {"run.py": "run.py", "run_cane.py": "run_cane.py",
                 "cane/HeadlessGameTestLaunch.java": "HeadlessGameTestLaunch.java",
                 "honey/Dry Probe.json": "honey/Dry Probe.json", "honey/Hydrating Probe.json": "honey/Hydrating Probe.json"}
        sources = Path(temp)
        for blob, name in files.items():
            path = sources / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(subprocess.check_output(["git", "-C", str(reference), "show", f"{REFERENCE}:{blob}"]))
        (sources / "CaneProbe.java").write_bytes((ROOT / "neo/CaneProbe.java").read_bytes())
        sys.path.insert(0, temp)
        sys.dont_write_bytecode = True
        from run import dump, require, run_game, verify_headless
        from run_cane import MOD_METADATA, stage

        def verify(scratch, profile, exit_code):
            log = verify_headless(scratch, profile, exit_code)
            evidence = profile / "cane-timing-evidence.txt"
            lines = evidence.read_text(encoding="utf-8").splitlines()
            require(lines and lines[-1] == PASS, f"Missing timing sentinel: {evidence}")
            dump(scratch / "verified-results.json", {"jvm_exit": exit_code, "evidence": str(evidence), "game_log": str(log),
                                                     "bootstrap_commit": REFERENCE, "sentinel": PASS})
            print(PASS, flush=True)

        run_game(baseline, args.java_home.resolve(strict=True), work, name="rb26-honey-cane-timing",
                 package="local.rb26.cane", sources=sources, probe_class="CaneProbe", metadata=MOD_METADATA,
                 profile_setup=stage, verify_results=verify)


if __name__ == "__main__":
    main()
