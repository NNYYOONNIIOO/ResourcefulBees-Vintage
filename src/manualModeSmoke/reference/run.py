"""Run the fixed 26.3 manual-mode behavior probe in isolated GameTest worlds."""
import argparse
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent
HARNESS_COMMIT = "e273b930a624ee33425b8b201236b15ae3f3ebae"
PACKAGE = "local.rb26.manualmode"
MOD = "rb26_manual_mode_probe"
METADATA = f'''modLoader="javafml"
loaderVersion="[1,)"
license="All Rights Reserved"

[[mods]]
modId="{MOD}"
version="1.0.0"
displayName="RB26 Manual Mode GameTest"

[[dependencies.{MOD}]]
modId="resourcefulbees"
type="required"
versionRange="[2.0.1-alpha.1]"
ordering="AFTER"
side="BOTH"
'''


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--baseline", required=True, type=Path)
    cli.add_argument("--harness", required=True, type=Path, help=f"Git repo with {HARNESS_COMMIT}:run.py")
    cli.add_argument("--java-home", required=True, type=Path)
    cli.add_argument("--work-root", required=True, type=Path)
    args = cli.parse_args()
    harness = args.harness.resolve(strict=True)
    code = subprocess.check_output(["git", "--no-replace-objects", "-C", str(harness), "show",
                                    HARNESS_COMMIT + ":run.py"])
    runner = {"__file__": str(harness / "run.py"), "__name__": "pinned_reference_runner"}
    exec(compile(code, runner["__file__"], "exec"), runner)

    def stage(profile):
        for folder in ("config/resourcefulbees/bees", "mods", "home"):
            (profile / folder).mkdir(parents=True)
        (profile / ".rb26-manual-mode-probe").touch()
        runner["write"](profile / "config/resourceful-config-web.json", runner["CONFIG_WEB"])
        runner["write"](profile / "config/resourcefulbees/bees/Manual_Mode_Entity.json",
                        (ROOT.parent / "Manual_Mode_Entity.json").read_text(encoding="utf-8"))

    def verify(scratch, profile, code):
        log = runner["verify_headless"](scratch, profile, code)
        evidence = profile / "manual-mode.txt"
        rows = evidence.read_text(encoding="utf-8").splitlines()
        runner["require"](rows[-1:] == ["PASS RB26 MANUAL MODE"] and len(set(rows)) == len(rows),
                          f"Missing or duplicate probe evidence: {evidence}")
        runner["dump"](scratch / "verified-results.json", {
            "jvm_exit": code, "harness_commit": HARNESS_COMMIT, "gametest": "All 1 required tests passed",
            "evidence": str(evidence), "game_log": str(log), "checks": rows[:-1],
            "eula_or_server_properties_found": False,
        })
        print(f"{rows[-1]}: {evidence}", flush=True)

    runner["run_game"](args.baseline.resolve(strict=True), args.java_home.resolve(strict=True),
                       args.work_root.resolve(strict=True), name="rb26-manual-mode", package=PACKAGE,
                       sources=ROOT, probe_class="ManualModeProbe", metadata=METADATA,
                       profile_setup=stage, verify_results=verify)


if __name__ == "__main__":
    main()
