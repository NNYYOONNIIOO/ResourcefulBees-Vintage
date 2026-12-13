"""Validate the Forge 2859 Beekeeper workstation using the official FFD file on a private Windows desktop."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
SMOKE = HERE.parent / "smoke"
sys.dont_write_bytecode = True
sys.path.insert(0, str(SMOKE / "tools"))
from runtime_slot import discard_runtime, log_tail, receipt_directory, reserve_runtime

SETUP = runpy.run_path(str(SMOKE / "fixtures/honey-boating/stage-release.py"))
INPUTS = ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "probe-jar", "private-launcher")
INSTALLER_SHA = "dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76"
EXAMPLE = "assets/farmers_future_delight/workstations/_example_profession_workstations.json"
CONFIG = "config/farmers_future_delight/workstations/profession_workstations.json"
PROBE = "com/teamresourceful/resourcefulbees/smoke/BeekeeperWorkstationProbe.class"
TRANSFORMER = "com/teamresourceful/resourcefulbees/core/FfdBeekeeperWorkstationTransformer.class"
WORK_HOOK = "com/teamresourceful/resourcefulbees/trade/FfdBeekeeperWork.class"
WORK_MARKER = "[beekeeper work smoke] "
WORK_CHECKS = ("reachable_first_claim", "no_idle_work_sound", "beekeeper_work", "kept_same_poi",
               "released_invalid_poi_no_work", "reserved_distant_replacement", "confirmed_replacement_on_arrival",
               "replacement_work", "native_distant_binding", "native_work")
MODE = "resourcefulbees.smoke.beekeeperWorkstation"
OLD_ROW = {"profession": "resourcefulbees:beekeeper", "career": "beekeeper", "enabled": True,
           "generatedFallback": True, "workstations": [{"block": "minecraft:chest"}]}
OVERRIDE = {"profession": "resourcefulbees:beekeeper", "career": "beekeeper",
            "workstations": [{"block": "minecraft:gold_block"}]}
DISABLED = {"profession": "resourcefulbees:beekeeper", "enabled": False,
            "workstations": [{"block": "minecraft:gold_block"}]}
RESULTS = {"fresh": "FULL LIFECYCLE AND WORKSITE PARITY", "old-fallback": "OLD FALLBACK CLAIM ONE SALE", "explicit": "EXPLICIT CLAIM ONE SALE",
           "disabled": "WILDCARD DISABLED", "baseline": "STOCK CHEST"}
FLAGS = ("-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 "
         "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 "
         "-Dsun.net.client.defaultReadTimeout=4000")


def preflight(opt):
    if sys.platform != "win32":
        raise ValueError("Requires the Win32 private-desktop launcher; no visible fallback")
    root = opt.scratch = opt.scratch.resolve(strict=True)
    if HERE.is_relative_to(root) or any((p / ".git").exists() for p in (root, *root.parents)):
        raise ValueError("Use the existing validation run directory outside Git")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*", opt.receipt):
        raise ValueError("--receipt must be a filename prefix, not a path")
    for key in INPUTS:
        attr = key.replace("-", "_")
        path = getattr(opt, attr).resolve(strict=True)
        if path.is_relative_to(root):
            raise ValueError(f"Input --{key} must live outside --scratch")
        setattr(opt, attr, path)
    installer, port, ffd, probe = opt.installer, opt.port_jar, opt.ffd_jar, opt.probe_jar
    sha = SETUP["sha"]
    hashes = {str(path): sha(path, "sha256") for path in (installer, port, ffd, probe)}
    if hashes[str(installer)] != INSTALLER_SHA or hashes[str(ffd)] != SETUP["FFD_SHA256"]:
        raise ValueError(f"Use the pinned Forge 2859 installer and original FFD {SETUP['FFD_FILE_ID']} ({SETUP['FFD_VERSION']})")
    baseline = opt.phase == "baseline"
    with ZipFile(port) as z:
        if PROBE in z.namelist() or (TRANSFORMER in z.namelist()) == baseline:
            raise ValueError("Expected only the production mod classes for the selected phase")
        if opt.phase == "fresh" and WORK_HOOK not in z.namelist():
            raise ValueError("Rebuild the production JAR with the beekeeper work hooks")
    with ZipFile(probe) as z:
        if b"func_71410_x" not in z.read(PROBE):
            raise ValueError("Expected the reobfuscated SRG probe")
    with ZipFile(ffd) as z:
        if not any(row.get("modid") == "farmers_future_delight" and row.get("version") == SETUP["FFD_VERSION"]
                   and row.get("mcversion") == "1.12.2" for row in json.loads(z.read("mcmod.info"))):
            raise ValueError("Unexpected Farmers Future Delight metadata")
        example = z.read(EXAMPLE)
    return hashes, example


def launch_phase(opt, root, proof, example):
    java, cache, installer, port, ffd, probe, launcher = (opt.java, opt.gradle_home, opt.installer, opt.port_jar,
                                                         opt.ffd_jar, opt.probe_jar, opt.private_launcher)
    sha = SETUP["sha"]
    baseline = opt.phase == "baseline"
    profile, home, tmp = (root / name for name in ("client", "home", "tmp"))
    mods = profile / "mods"
    for directory in (mods, home, tmp):
        directory.mkdir(parents=True)
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {"JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"}}
    local_env = {"USERPROFILE": str(home), "APPDATA": str(home), "LOCALAPPDATA": str(home),
                 "TMP": str(tmp), "TEMP": str(tmp), "TMPDIR": str(tmp)}
    env.update(local_env)
    version = subprocess.run([str(java), f"-Djava.io.tmpdir={tmp}", "-XX:-UsePerfData", "-version"], cwd=root,
                             env=env, capture_output=True, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    proof["java"] = version.stderr.decode("utf-8", errors="replace")
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError("Use Java 8")
    for name, jar in (("resourcefulbees.jar", port), (SETUP["FFD_FILE"], ffd),
                      ("rb-beekeeper-workstation-probe.jar", probe)):
        staged = SETUP["stage"](jar, mods, name, reuse_input=name == SETUP["FFD_FILE"])
        if sha(staged, "sha256") != proof["input_sha256"][str(jar)]:
            raise ValueError(f"Staged JAR changed: {name}")
        if name == SETUP["FFD_FILE"]:
            proof["ffd_input_linked"] = staged.samefile(jar)
    config = profile / CONFIG
    expected_config = example
    if opt.phase in ("old-fallback", "explicit", "disabled"):
        editable = json.loads(example)
        editable["mappings"].append(OLD_ROW)
        if opt.phase == "explicit":
            editable["mappings"].append(OVERRIDE)
        elif opt.phase == "disabled":
            editable["mappings"].append(DISABLED)
        expected_config = (json.dumps(editable, indent=2) + "\n").encode("utf-8")
        config.parent.mkdir(parents=True)
        config.write_bytes(expected_config)  # Fixture only; the candidate must not edit it.

    (profile / "options.txt").write_text("fullscreen:false\npauseOnLostFocus:false\nrenderDistance:3\nmaxFps:30\n"
                                         "clouds:false\nsoundCategory_master:0.0\nlang:en_us\n", encoding="utf-8")
    cp, natives, assets, index, forge = SETUP["organize"](cache, installer, profile)
    proof["forge"] = forge["id"]
    command = ["-Xmx2G", "-XX:-UsePerfData", f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", f"-Djava.library.path={natives}",
               f"-Dorg.lwjgl.librarypath={natives}", f"-Dnet.java.games.input.librarypath={natives}",
               "-Dfile.encoding=UTF-8", "-Dforge.logging.console.level=info", f"-D{MODE}=true",
               f"-D{MODE}.phase={opt.phase}", "-cp", os.pathsep.join(map(str, cp)),
               forge["mainClass"], "--username", "RBBeekeeperProbe", "--version", forge["id"], "--gameDir", str(profile),
               "--assetsDir", str(assets), "--assetIndex", index, "--uuid", "ceec03dcf851459395b93186b6944056",
               "--accessToken", "0", "--userType", "legacy", "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker",
               "--versionType", "Forge", "--width", "854", "--height", "480"]
    spec, log, desktop = (root / name for name in ("launch.json", "client.log", "desktop.txt"))
    SETUP["write_json"](spec, {"executable": str(java), "cwd": str(profile), "args": command,
                              "environment": {**local_env, "JAVA_TOOL_OPTIONS": FLAGS}})
    print(f"Running {opt.phase}: {log}", flush=True)
    try:
        with desktop.open("wb") as out:
            proof["launch_attempted"] = True
            proof["jvm_exit"] = subprocess.run([sys.executable, "-B", str(launcher), str(spec), str(log)],
                                               cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=out,
                                               stderr=subprocess.STDOUT, timeout=460,
                                               creationflags=subprocess.CREATE_NO_WINDOW).returncode
    finally:
        proof["desktop_tail"] = log_tail(desktop)
        code = proof["jvm_exit"]
        proof["child_exit_confirmed"] = (
            code not in (None, 259) and f"Private child exit: {code}" in (proof["desktop_tail"] or "").splitlines())

    report = profile / "beekeeper-workstation.txt"
    expected = "PASS RB112 BEEKEEPER WORKSTATION " + RESULTS[opt.phase]
    verdict = report.read_text(encoding="utf-8").strip() if report.is_file() else "missing"
    no_server_files = not any(p.name.lower() in {"eula.txt", "server.properties"} for p in root.rglob("*"))
    proof.update(probe=verdict, no_eula_or_server_properties=no_server_files)
    client_log = log.read_text(encoding="utf-8", errors="replace") if log.is_file() else ""
    observations = [line for line in client_log.splitlines() if "[beekeeper trade smoke]" in line]
    selected_rows = [int(row) for row in re.findall(
        r"\[beekeeper trade input\] Selected wax row ([01]) \(zero-based\)", client_log)]
    work_checks = [json.loads(line.split(WORK_MARKER, 1)[1]) for line in client_log.splitlines() if WORK_MARKER in line]
    proof.update(observations=observations, selected_wax_rows=selected_rows, work_checks=work_checks)
    if not proof["child_exit_confirmed"] or proof["jvm_exit"] != 0 or verdict != expected or not no_server_files \
            or any((profile / "crash-reports").glob("*.txt")):
        raise ValueError(f"Probe failed (JVM={proof['jvm_exit']}, {verdict})")
    actual = config.read_bytes()
    proof.update(config_sha256=sha256(actual).hexdigest(),
                 config_byte_identical=None if baseline else actual == expected_config,
                 expected_config_sha256=None if baseline else sha256(expected_config).hexdigest())
    if not baseline and not proof["config_byte_identical"]:
        raise ValueError("Candidate rewrote the profession configuration")
    if baseline:
        expected_doc = json.loads(example)
        expected_doc["mappings"].append(OLD_ROW)
        if json.loads(actual) != expected_doc:
            raise ValueError("Baseline did not generate the expected chest row")
    play = opt.phase in ("fresh", "old-fallback", "explicit")
    proof["integrated_save"] = (profile / "saves/ResourcefulBeesBeekeeperTrades/level.dat").is_file()
    if proof["integrated_save"] != play:
        raise ValueError("Expected an integrated save only for the real claim/trade phases")
    expected_clicks = 2 if opt.phase == "fresh" else int(play)
    expected_steps = {"fresh": 3, "old-fallback": 2, "explicit": 2}.get(opt.phase, 0)
    if len(selected_rows) != expected_clicks or len(observations) != expected_steps:
        raise ValueError(f"Expected {expected_clicks} real wax-row clicks and {expected_steps} trade observations")
    expected_work = WORK_CHECKS if opt.phase == "fresh" else ()
    if tuple(row["check"] for row in work_checks) != expected_work:
        raise ValueError("Missing, duplicate, or unordered workstation evidence")


def run(opt):
    hashes, example = preflight(opt)
    receipts = receipt_directory(opt.scratch, opt.receipt_dir)
    output = receipts / f"{opt.receipt}-{opt.phase}.json"
    if os.path.lexists(output):
        raise FileExistsError(f"Refusing to overwrite a receipt: {output}")
    receipts.mkdir(exist_ok=True)
    root, identity = reserve_runtime(opt.scratch)
    proof = dict(schema=1, phase=opt.phase, status="FAIL", input_sha256=hashes, ffd_version=SETUP["FFD_VERSION"],
                 ffd_curse_file=SETUP["FFD_FILE_ID"], launch_attempted=False, child_exit_confirmed=False, jvm_exit=None)
    try:
        launch_phase(opt, root, proof, example)
        proof["status"] = "PASS"
    except (OSError, ValueError, KeyError, TypeError, AssertionError, BadZipFile, subprocess.SubprocessError) as error:
        proof["error"] = f"{type(error).__name__}: {error}"
        proof["client_log_tail"] = log_tail(root / "client.log", 8192)
    cleanup = not proof["launch_attempted"] or proof["child_exit_confirmed"]
    proof["runtime"] = {"path": str(root), "policy": "discard_after_receipt" if cleanup else "retain"}
    # Write even for a failed phase; don't remove a runtime if the child may be alive or the receipt couldn't be saved.
    with output.open("x", encoding="utf-8", newline="\n") as saved:
        json.dump(proof, saved, indent=2, ensure_ascii=False)
        saved.write("\n")
    if cleanup:
        discard_runtime(opt.scratch, root, identity)
    print(f"{proof['status']}: {output}", flush=True)
    if proof["status"] != "PASS":
        print(proof["error"], file=sys.stderr, flush=True)
        if not cleanup:
            print(f"Child exit unconfirmed; kept {root}", file=sys.stderr, flush=True)
        return 1
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for flag in (*INPUTS[:-1], "scratch"):
        cli.add_argument("--" + flag, type=Path, required=True)
    cli.add_argument("--private-launcher", type=Path, default=SMOKE / "tools/win_private_desktop.py",
                     help="Win32 private-desktop launcher (defaults to the shared repository tool)")
    cli.add_argument("--phase", choices=RESULTS, default="fresh")
    cli.add_argument("--receipt", required=True, help="new prefix for PREFIX-PHASE.json in the receipt directory")
    cli.add_argument("--receipt-dir", type=Path, help="separate sibling receipt directory (defaults to ../receipts)")
    return run(cli.parse_args())


if __name__ == "__main__":
    sys.exit(main())
