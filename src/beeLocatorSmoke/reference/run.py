"""Probe fixed 26.3 Bee Locator using the pin-checked cane reference bootstrap."""
import argparse
from hashlib import sha256
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
HARNESS_COMMIT = "e273b930a624ee33425b8b201236b15ae3f3ebae"
PASS = "PASS RB26 BEE LOCATOR"
METADATA = '''modLoader="javafml"
loaderVersion="[1,)"
license="All Rights Reserved"

[[mods]]
modId="rb26_locator_probe"
version="1.0.0"
displayName="RB26 Bee Locator GameTest"

[[dependencies.rb26_locator_probe]]
modId="resourcefulbees"
type="required"
versionRange="[2.0.1-alpha.1]"
ordering="AFTER"
side="BOTH"
'''


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for option in ("baseline", "java-home", "work-root", "harness"):
        cli.add_argument("--" + option, required=True, type=Path)
    cli.add_argument("--ocean-negative", action="store_true", help="expect pinned worker crash on a missing RB spawn category")
    args = cli.parse_args()
    harness = args.harness.resolve(strict=True)
    # Read the audited runner directly from the named Git object, not its mutable worktree.
    code = subprocess.check_output(["git", "-C", str(harness), "show", HARNESS_COMMIT + ":run.py"])
    runner = {"__file__": str(harness / "run.py"), "__name__": "pinned_reference_runner"}
    exec(compile(code, runner["__file__"], "exec"), runner)
    baseline = args.baseline.resolve(strict=True)

    def stage(profile):
        for folder in ("config", "mods", "home"):
            (profile / folder).mkdir(parents=True)
        (profile / ".rb26-locator-probe").touch()
        if args.ocean_negative:
            (profile / "ocean-negative").touch()
        runner["write"](profile / "config/resourceful-config-web.json", runner["CONFIG_WEB"])
        with ZipFile(baseline / "source/build/libs/resourcefulbees-2.0.1-alpha.1.jar") as jar:
            names = sorted(name for name in jar.namelist() if "bee_locator" in name)
        for name in ("data/resourcefulbees/recipe/bee_locator.json", "data/resourcefulbees/recipe/crafting/bee_locator.json",
                     "assets/resourcefulbees/models/item/bee_locator.json", "assets/resourcefulbees/textures/item/bee_locator.png"):
            runner["require"](name in names, "Missing pinned JAR entry: " + name)
        runner["dump"](profile.parent / "locator-jar-entries.json", names)

    def verify(scratch, profile, code):
        if args.ocean_negative:
            log = profile / "game.log"
            text = log.read_text(encoding="utf-8", errors="replace")
            runner["require"](code != 0 and "Game test server crashed" in text and
                              "BeeLocatorWorker.work(BeeLocatorWorker.java:" in text and
                              "MobSpawnSettings.getMobsInCategory(net.minecraft.world.entity.MobCategory)\" is null" in text,
                              "Did not reproduce pinned missing-category failure: " + str(log))
            runner["require"](not any(p.name.lower() in {"eula.txt", "server.properties"} for p in scratch.rglob("*")),
                              "Unexpected dedicated-server settings")
            runner["dump"](scratch / "verified-results.json", {"expected_failure": "null RB spawn category",
                            "game_log": str(log), "jvm_exit": code, "no_eula_or_server_properties": True})
            print("Observed expected pinned worker crash on ocean / missing spawn category", flush=True)
            return
        log = runner["verify_headless"](scratch, profile, code)
        evidence = profile / "locator-evidence.txt"
        lines = evidence.read_text(encoding="utf-8").splitlines()
        runner["require"](lines[-1:] == [PASS], "Missing locator sentinel: " + str(evidence))
        domain_path = profile / "locator-domains.tsv"
        domains = domain_path.read_bytes()
        expected = (ROOT / "locator-domains.tsv").read_bytes()
        runner["require"](domains == expected, "Locator biome and menu snapshot changed: " + str(domain_path))
        runner["dump"](scratch / "verified-results.json", {"sentinel": PASS, "game_log": str(log), "evidence": str(evidence),
                        "harness_commit": HARNESS_COMMIT, "no_eula_or_server_properties": True, "jvm_exit": code,
                        "candidate_domains": str(domain_path), "candidate_domains_sha256": sha256(domains).hexdigest(),
                        "candidate_domain_rows": len(domains.splitlines()) - 1})
        print("\n".join(lines), flush=True)

    runner["run_game"](baseline, args.java_home.resolve(strict=True), args.work_root.resolve(strict=True),
                       name="rb26-bee-locator", package="local.rb26.locator", sources=ROOT, probe_class="LocatorProbe",
                       metadata=METADATA, profile_setup=stage, verify_results=verify)


if __name__ == "__main__":
    sys.dont_write_bytecode = True
    main()
