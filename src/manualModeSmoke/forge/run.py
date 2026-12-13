"""Run the default and manual Forge SRG fixtures on private Win32 desktops."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
SMOKE = HERE.parents[1] / "smoke"
sys.path.insert(0, str(SMOKE / "tools"))
from runtime_slot import discard_runtime, log_tail, receipt_directory, reserve_runtime

SETUP = runpy.run_path(str(SMOKE / "fixtures/honey-boating/stage-release.py"))
INPUTS = ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "probe-jar")
INSTALLER_SHA256 = "dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76"
PROBE = "rb-manual-mode-probe.jar"
JOURNEY_IDS = {"even_id": 100000, "odd_id": 100001}
JOURNEY_FRAME = "RETARGET_JOURNEY "
JOURNEY_CASE = "RETARGET_JOURNEY_CASE "
HIVE_DIRECT_COMPLETE = "HIVE_DIRECT_PATH COMPLETE"
PACKAGE = "com/teamresourceful/resourcefulbees/entity/"
FLAGS = ("-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 "
         "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 "
         "-Dsun.net.client.defaultReadTimeout=4000")


def launch_phase(args, phase, runtime, proof):
    manual = phase == "manual"
    ffd_version = SETUP["FFD_VERSION"]
    proof.update(ffd_curse_file=args.ffd_runtime_file, ffd_version=ffd_version,
                 wander_arrival=args.wander_arrival or args.natural_batch and not manual)
    if args.natural_batch:
        proof.update(natural_batch=True, retarget_only=False, entity_flower=True,
                     pollination_start=True, pollination_replay=True)
    if args.hive_direct_path:
        proof["hive_direct_path"] = True
    if args.beekeeper_village:
        proof["beekeeper_village"] = True
    if args.retarget_journey:
        proof["retarget_journey"] = {"seed": 109, "initialCooldown": 24, "ids": JOURNEY_IDS}
    if args.flight_height:
        proof['flight_height'] = True
    if args.entity_flower:
        proof['entity_flower'] = True
    if args.pollination_sound:
        proof['pollination_sound'] = True
    if args.pollination_start:
        proof['pollination_start'] = True
    if args.pollination_replay:
        proof['pollination_replay'] = True
    proof["artifacts"] = {kind: proof["sha256"][str(jar)] for kind, jar in
                          (("port", args.port_jar), ("probe", args.probe_jar), ("ffd", args.ffd_jar))}
    profile, home, tmp = (runtime / rel for rel in ("client", "home", "tmp"))
    mods = profile / "mods"
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {"JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"}}
    local_env = {"USERPROFILE": str(home), "APPDATA": str(home), "LOCALAPPDATA": str(home),
                 "TMP": str(tmp), "TEMP": str(tmp), "TMPDIR": str(tmp)}
    env.update(local_env)
    version = subprocess.run([str(args.java), f"-Djava.io.tmpdir={tmp}", "-version"], cwd=runtime,
                             env=env, capture_output=True, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    proof["java"] = version.stderr.decode("utf-8", errors="replace")
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError("Use the Java 8 executable")

    ffd_name = SETUP["FFD_FILE"]
    for name, jar in {"resourcefulbees.jar": args.port_jar, ffd_name: args.ffd_jar, PROBE: args.probe_jar}.items():
        staged = SETUP["stage"](jar, mods, name, reuse_input=name == ffd_name)
        if SETUP["sha"](staged, "sha256") != proof["sha256"][str(jar)]:
            raise ValueError(f"Staged JAR does not match: {name}")
        if name == ffd_name:
            proof["ffd_input_linked"] = staged.samefile(jar)
    bee_config = profile / "config/resourcefulbees"
    bees = bee_config / "bees"
    bees.mkdir(parents=True)
    (bees / "Manual_Mode_Entity.json").write_bytes((HERE.parent / "Manual_Mode_Entity.json").read_bytes())
    if manual:
        (bee_config / "bees.cfg").write_text("general {\n    B:use_experimental_manual_mode=true\n}\n", encoding="utf-8")
    sound = "0.01" if args.pollination_sound else "0.0"
    (profile / "options.txt").write_text(f"fullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:{sound}\n"
                                         "renderDistance:3\nmaxFps:30\nclouds:false\nlang:en_us\nguiScale:2\n",
                                         encoding="utf-8")
    cp, natives, assets, index, forge = SETUP["organize"](args.gradle_home, args.installer, profile)
    command = ["-Xmx2G", f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", f"-Djava.library.path={natives}",
               f"-Dorg.lwjgl.librarypath={natives}", f"-Dnet.java.games.input.librarypath={natives}",
               "-Dforge.logging.console.level=info", "-Dresourcefulbees.manualModeSmoke=true",
               f"-Dresourcefulbees.manualModeSmoke.manual={str(manual).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.naturalBatch={str(args.natural_batch).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.hiveDirectPath={str(args.hive_direct_path).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.retargetJourney={str(args.retarget_journey).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.beekeeperVillage={str(args.beekeeper_village).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.retargetOnly={str(args.retarget_only).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.wanderSelection={str(args.wander_selection).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.wanderArrival={str(args.wander_arrival).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.flightHeight={str(args.flight_height).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.entityFlower={str(args.entity_flower).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.pollinationReplay={str(args.pollination_replay).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.pollinationStart={str(args.pollination_start).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.pollinationSound={str(args.pollination_sound).lower()}",
               f"-Dresourcefulbees.manualModeSmoke.ffdFile={args.ffd_runtime_file}",
               f"-Dresourcefulbees.manualModeSmoke.ffdVersion={ffd_version}",
               "-cp", os.pathsep.join(map(str, cp)), forge["mainClass"], "--username", "RBManualSmoke",
               "--version", forge["id"], "--gameDir", str(profile), "--assetsDir", str(assets), "--assetIndex", index,
               "--uuid", "7f6d885431204b4086d4fac58e81875aa", "--accessToken", "0", "--userType", "legacy",
               "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker", "--versionType", "Forge",
               "--width", "854", "--height", "480"]
    if not args.entity_flower_save:
        launch_game(args, phase, runtime, proof, profile, bee_config, env, local_env, command)
        return

    # A single game directory is owned by both children; the writer must exit before the reopener starts.
    save = proof['entity_flower_save'] = {'children': {}}
    world = profile / 'saves/RBManualModeSmoke'
    if world.exists():
        raise ValueError('Entity-flower writer requires a new world')
    for step in ('write', 'reopen'):
        label = f'-Dresourcefulbees.manualModeSmoke.entityFlowerSave={step}'
        launch_game(args, phase, runtime, proof, profile, bee_config, env, local_env, [label, *command], step)
        save['children'][step] = {key: proof[key] for key in ('checks', 'jvm_exit', 'child_exit_confirmed')}
        pids = re.findall(r'^Private child PID: (\d+)\r?$', proof['desktop_tail'] or '', re.MULTILINE)
        if len(pids) != 1:
            raise ValueError(f'No unique JVM PID for entity-flower {step}')
        save['children'][step]['pid'] = int(pids[0])
        if step == 'write':
            regions = sorted(world.glob('region/r.*.*.mca'))
            if not (profile / 'entity-flower-checkpoint.json').is_file() or not regions or any(
                    path.stat().st_size <= 8192 for path in regions):
                raise ValueError('Entity-flower writer did not flush Anvil data and checkpoint')
            save['world_at_write_exit'] = {path.relative_to(world).as_posix(): SETUP['sha'](path, 'sha256') for path in
                                           (world / 'level.dat', *regions)}
    if save['children']['write']['pid'] == save['children']['reopen']['pid']:
        raise ValueError('Expected separate writer and reopener JVMs')


def read_retarget_journeys(rows):
    """Reject truncated captures without interpreting a timeout as a parity failure."""
    if "RETARGET_JOURNEY_COMPLETE" not in rows:
        raise ValueError("Matched journey did not reach its completion sentinel")
    frames = {name: [] for name in JOURNEY_IDS}
    summaries = {}
    for row in rows:
        if row.startswith(JOURNEY_FRAME):
            frame = json.loads(row[len(JOURNEY_FRAME):])
            frames[frame["case"]].append(frame)
        elif row.startswith(JOURNEY_CASE):
            summary = json.loads(row[len(JOURNEY_CASE):])
            name = summary["case"]
            if name in summaries:
                raise ValueError(f"Duplicate matched journey summary: {name}")
            summaries[name] = summary
    if summaries.keys() != JOURNEY_IDS.keys():
        raise ValueError("Missing matched journey case(s)")
    for name, sequence in frames.items():
        if not sequence:
            raise ValueError(f"Missing matched journey frames: {name}")
        initial = sequence[0]
        if (initial["phase"] != "initial" or initial["tick"] != 0 or initial["age"] != 0 or initial["cooldown"] != 24
                or initial["pos"] != [969.5, 66, 26.5] or initial["motion"] != [0, 0, 0] or initial["onGround"] is not False
                or initial["flower"] != [971, 65, 26] or initial["home"] != [965, 65, 28]):
            raise ValueError(f"Bad matched initial state: {name}")
        if any(frame["id"] != JOURNEY_IDS[name] or frame["age"] != frame["tick"]
               or frame["worldTick"] != initial["worldTick"] + frame["tick"] for frame in sequence):
            raise ValueError(f"Matched journey tick/ID continuity lost: {name}")
        summary = summaries[name]
        final_tick = summary["finalTick"]
        order_tick = summary["firstOrderTick"]
        expected = [(0, "initial")] + [(tick, "tick") for tick in range(1, final_tick + 1)]
        expected.insert(order_tick + 1, (order_tick, "order"))
        if (not 0 < order_tick < summary["cooldownFirstTick"] < summary["secondVisitTick"] <= final_tick <= 1749
                or [(r["tick"], r["phase"]) for r in sequence] != expected):
            raise ValueError(f"Missing or out-of-order matched journey frames: {name}")
        if ((summary["outcome"] == "nectar_at_replacement" and sequence[-1]["nectar"] is True
             and summary["secondStoppedTick"] == final_tick)
            or (summary["outcome"] == "cleared_then_stopped" and final_tick == 1749
                and summary["secondVisitTick"] <= summary["addressClearedTick"] <= summary["secondStoppedTick"] <= final_tick)):
            continue
        raise ValueError(f"Missing matched journey outcome: {name}")
    return summaries


def launch_game(args, phase, runtime, proof, profile, bee_config, env, local_env, command, save_step=None):
    manual = phase == 'manual'
    ffd_version = SETUP["FFD_VERSION"]
    spec, log, desktop = (runtime / rel for rel in ("spec.json", "client.log", "desktop.txt"))
    SETUP["write_json"](spec, {"executable": str(args.java), "cwd": str(profile), "args": command,
                              "environment": {**local_env, "JAVA_TOOL_OPTIONS": FLAGS}})
    print(f"Running {phase}{' ' + save_step if save_step else ''}: {log}", flush=True)
    try:
        with desktop.open("wb") as f:
            proof.update(launch_attempted=True, child_exit_confirmed=False, jvm_exit=None)
            # Give the private launcher time to stop its own child before timing it out.
            proof["jvm_exit"] = subprocess.run(
                [sys.executable, "-B", str(args.private_launcher), str(spec), str(log)], cwd=runtime, env=env,
                stdin=subprocess.DEVNULL, stdout=f, stderr=subprocess.STDOUT, timeout=460,
                creationflags=subprocess.CREATE_NO_WINDOW).returncode
    finally:
        proof["desktop_tail"] = log_tail(desktop)
        code = proof["jvm_exit"]
        proof["child_exit_confirmed"] = (
            code not in (None, 259) and f"Private child exit: {code}" in (proof["desktop_tail"] or "").splitlines())

    report = profile / (f'manual-mode-{save_step}.txt' if save_step else 'manual-mode.txt')
    rows = report.read_text(encoding="utf-8").splitlines() if report.is_file() else []
    sentinel = "PASS RB112 MANUAL MODE " + ("ON" if manual else "DEFAULT")
    proof.update(checks=rows[:-1], result=rows[-1] if rows else None)
    if args.retarget_journey and proof["result"] == sentinel:
        proof["retarget_journey"]["cases"] = read_retarget_journeys(rows)
    proof["no_eula_or_server_properties"] = not any(
        p.name.lower() in {"eula.txt", "server.properties"} for p in runtime.rglob("*"))
    if (not proof["child_exit_confirmed"] or proof["jvm_exit"] != 0 or proof["result"] != sentinel
            or f"Forge loaded FFD {ffd_version} from pinned file {args.ffd_runtime_file}" not in rows
            or (args.natural_batch and "NATURAL_BATCH COMPLETE" not in rows)
            or (args.hive_direct_path and rows.count(HIVE_DIRECT_COMPLETE) != 1)
            or (args.beekeeper_village and "BEEKEEPER VILLAGE COMPLETE" not in rows)
            or not (profile / "saves/RBManualModeSmoke/level.dat").is_file()
            or not proof["no_eula_or_server_properties"]
            or f"B:use_experimental_manual_mode={str(manual).lower()}" not in (bee_config / "bees.cfg").read_text()):
        raise ValueError(f"{phase} did not pass (JVM {proof['jvm_exit']}): {proof['result']}")


def run_phase(args, phase, output, hashes):
    runtime, identity = reserve_runtime(args.scratch)
    proof = dict(schema=1, phase=phase, sha256=hashes, passed=False, jvm_exit=None, launch_attempted=False,
                 retarget_only=args.retarget_only,
                 child_exit_confirmed=False)
    try:
        launch_phase(args, phase, runtime, proof)
        proof["passed"] = True
    except (OSError, ValueError, KeyError, AssertionError, BadZipFile, subprocess.SubprocessError) as error:
        proof["error"] = f"{type(error).__name__}: {error}"
        proof["client_log_tail"] = log_tail(runtime / "client.log")
    cleanup = not proof["launch_attempted"] or proof["child_exit_confirmed"]
    proof["runtime"] = {"path": str(runtime), "policy": "discard_after_receipt" if cleanup else "retain"}
    try:
        with output.open("x", encoding="utf-8", newline="\n") as saved:
            json.dump(proof, saved, indent=2, ensure_ascii=False)
            saved.write("\n")
        if cleanup:
            discard_runtime(args.scratch, runtime, identity)
    except (OSError, ValueError) as error:
        raise ValueError(f"Could not save receipt or clear the managed runtime {runtime}: {error}") from error
    print(f"Recorded {phase}: {output}", flush=True)
    if not proof["passed"]:
        print(proof["error"], file=sys.stderr, flush=True)
        if not cleanup:
            print(f"Child exit unconfirmed; kept {runtime}", file=sys.stderr, flush=True)
        return False
    print(proof["result"], flush=True)
    return True


def run(args):
    if sys.platform != "win32":
        raise ValueError("Requires the Win32 private desktop launcher; no visible fallback")
    args.scratch = root = args.scratch.resolve()
    repo = HERE.parents[2]
    if repo.is_relative_to(root) or any((d / ".git").exists() for d in (root, *root.parents)):
        raise ValueError("Use a reusable scratch directory separate from the checkout")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*", args.receipt):
        raise ValueError("--receipt must be a filename prefix, not a path")
    default_only = (args.beekeeper_village or args.wander_selection or args.wander_arrival or args.flight_height
                    or args.pollination_sound or args.retarget_journey)
    phases = args.phase or (("default",) if default_only else ("default", "manual"))
    if args.retarget_journey and "manual" in phases:
        raise ValueError("--retarget-journey requires the default profile")
    if args.pollination_sound and "manual" in phases:
        raise ValueError("--pollination-sound requires default unassigned flower search")
    if args.wander_selection and "manual" in phases:
        raise ValueError("--wander-selection requires the default goal")
    receipts = receipt_directory(root, args.receipt_dir)
    outputs = {phase: receipts / f"{args.receipt}-{phase}.json" for phase in phases}
    for output in outputs.values():
        if os.path.lexists(output):
            raise FileExistsError(f"Refusing to overwrite a receipt: {output}")
    for name in (*INPUTS, "private-launcher"):
        key = name.replace("-", "_")
        setattr(args, key, getattr(args, key).resolve(strict=True))
    installer, mod, ffd, probe = args.installer, args.port_jar, args.ffd_jar, args.probe_jar
    hashes = {str(p): SETUP["sha"](p, "sha256") for p in (installer, mod, ffd, probe)}
    ffd_version, ffd_hash = SETUP["FFD_VERSION"], SETUP["FFD_SHA256"]
    if hashes[str(installer)] != INSTALLER_SHA256 or hashes[str(ffd)] != ffd_hash:
        raise ValueError(f"Use the pinned Forge 14.23.5.2859 installer and original FFD {args.ffd_runtime_file} JAR")
    with ZipFile(ffd) as archive:
        if not any(row.get("modid") == "farmers_future_delight" and row.get("version") == ffd_version
                   and row.get("mcversion") == "1.12.2" for row in json.loads(archive.read("mcmod.info"))):
            raise ValueError("Unexpected Farmers Future Delight metadata")
    with ZipFile(mod) as z:
        if (PACKAGE + "ManualModeForgeProbe.class" in z.namelist()
                or b"func_75246_d" not in z.read(PACKAGE + "BeeWanderWorkerGoal.class")):
            raise ValueError("Expected the reobfuscated port without the fixture")
    with ZipFile(probe) as z:
        witness = z.read(PACKAGE + "ManualModeForgeProbe.class")
        if b"func_71410_x" not in witness:
            raise ValueError("Expected the reobfuscated smoke probe")
        if args.hive_direct_path:
            fixture = PACKAGE + "ManualModeForgeProbe$Fixture.class"
            if (b"resourcefulbees.manualModeSmoke.hiveDirectPath" not in witness or fixture not in z.namelist()
                    or HIVE_DIRECT_COMPLETE.encode("ascii") not in z.read(fixture)):
                raise ValueError("Rebuild manualModeSrgProbeJar for --hive-direct-path; this probe JAR predates the entry")
        if args.retarget_journey and PACKAGE + "RetargetJourneyForgeWitness.class" not in z.namelist():
            raise ValueError("Rebuild manualModeSrgProbeJar for --retarget-journey; this probe JAR predates the entry")
    root.mkdir(exist_ok=True)
    receipts.mkdir(exist_ok=True)
    # A failed assertion still leaves a safe-to-discard slot if the JVM exited. Run the other mode too.
    results = [run_phase(args, phase, output, hashes) for phase, output in outputs.items()]
    return int(not all(results))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in (*INPUTS, "scratch"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--private-launcher", type=Path, default=SMOKE / "tools/win_private_desktop.py")
    parser.add_argument("--receipt-dir", type=Path, help="separate sibling receipt directory (defaults to ../receipts)")
    parser.add_argument("--receipt", required=True, help="new prefix for PREFIX-PHASE.json in the receipt directory")
    parser.add_argument("--phase", action="append", choices=("default", "manual"))
    parser.add_argument("--ffd-runtime-file", type=int, choices=(SETUP["FFD_FILE_ID"],), default=SETUP["FFD_FILE_ID"])
    scenario = parser.add_mutually_exclusive_group()
    scenario.add_argument("--natural-batch", action="store_true",
                          help="run flower, wander, cached replay, retarget and hive checks in each mode")
    scenario.add_argument("--hive-direct-path", action="store_true",
                          help="contrast partial and complete routes to the same hive in both modes")
    scenario.add_argument("--beekeeper-village", action="store_true", help="verify the FFD plains pool and place the upstream beekeeper house")
    scenario.add_argument("--retarget-journey", action="store_true",
                          help="capture both default anchor24 ID phases with real Dipper retargets in one world")
    scenario.add_argument("--retarget-only", action="store_true", help="observe block retargets with the other goals disabled")
    scenario.add_argument("--wander-selection", action="store_true", help="observe default wander destinations before pathfinding")
    scenario.add_argument("--wander-arrival", action="store_true", help="observe real routes, target caching and arrival radius")
    scenario.add_argument("--flight-height", action="store_true", help="observe navigation across zero in an extended FFD world")
    scenario.add_argument("--entity-flower", action="store_true", help="step a real moving entity flower in both modes")
    scenario.add_argument("--pollination-replay", action="store_true", help="observe matched cached-flower flight and hover")
    scenario.add_argument("--pollination-start", action="store_true", help="observe natural flower start through the real goal selector")
    scenario.add_argument("--pollination-sound", action="store_true", help="observe real client sources during unassigned block flower visits")
    scenario.add_argument("--entity-flower-save", action="store_true", help="write and reopen a moving entity flower in separate JVMs")
    try:
        return run(parser.parse_args())
    except (OSError, ValueError, KeyError, BadZipFile) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    raise SystemExit(main())
