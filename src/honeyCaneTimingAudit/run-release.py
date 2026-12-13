"""Run the reobfuscated honey cane probes in private, non-dedicated Forge 2859 profiles."""

import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(HERE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
TWEAKER = "com.teamresourceful.resourcefulbees.smoke.cane.launch.HoneyCaneTweaker"
PROP = "resourcefulbees.honeyCaneSmoke"
PIN = {
    "forge-1.12.2-14.23.5.2859.jar": "bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d",
    "minecraft_server.1.12.2.jar": "fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e",
    SETUP["FFD_FILE"]: SETUP["FFD_SHA256"],
}
TIMING_CASES = {"diagonal_loss", "same_inputs", "direct_loss", "random_ticks", "rescue", "naive_schedule",
                "snapshot_and_incarnation", "other_support_writes", "cross_chunk", "growth_boundaries"}


def require(ok, explanation):
    if not ok:
        raise ValueError(explanation)


def sha(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def json_file(path, value):
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


def stage(src, dst, expected):
    shutil.copyfile(src, dst)
    require(sha(dst) == expected, f"Copy failed verification: {dst}")


def run_once(root, java, forge, ffd, port, code, digs, label, *, timing=False, all_fluids=False, phase=None):
    profile = root / "profile"
    mods = profile / "mods"
    home, temp = root / "home", root / "tmp"
    env = {k: v for k, v in os.environ.items() if k.upper() not in {
        "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"}}
    env.update(USERPROFILE=str(home), APPDATA=str(home), LOCALAPPDATA=str(home), TMP=str(temp), TEMP=str(temp))
    copies = {ffd: mods / SETUP["FFD_FILE"], port: mods / "resourcefulbees.jar",
              code: root / "rb-honey-cane-probe.jar"}
    if phase != "read":
        mods.mkdir(parents=True)
        home.mkdir()
        temp.mkdir()
        for source, copy in copies.items():
            if source == ffd:
                staged = SETUP["stage"](source, mods, copy.name, reuse_input=True)
                require(sha(staged) == digs[str(source)], f"Staging changed the FFD input: {source}")
            else:
                stage(source, copy, digs[str(source)])
        shutil.copytree(HERE.parent / "honeyCaneSmoke/honey", profile / "config/resourcefulbees/honey")
        if all_fluids:
            (profile / "config/farmers_future_delight.cfg").write_text(
                "features {\n    S:waterloggingMode=ENABLED\n    S:fluidloggingScope=ALL_FLUIDS\n}\n", encoding="utf-8")
        if phase == "write":
            (profile / ".rb-honey-cane-persistence").write_text("scratch probe only\n", encoding="utf-8")
    else:
        require(root.is_dir() and (profile / "honey-cane-persistence-write.txt").is_file(), "Missing write phase")

    command = [str(java), "-Xmx1500m", "-Djava.awt.headless=true", "-Djava.net.useSystemProxies=false",
               "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=9",
               f"-Duser.home={home}", f"-Djava.io.tmpdir={temp}", f"-D{PROP}.patched=true", f"-D{PROP}.release=true",
               f"-D{PROP}.timing={str(timing).lower()}", f"-D{PROP}.allFluids={str(all_fluids).lower()}"]
    if phase:
        command.append(f"-D{PROP}.persistence={phase}")
    command += ["-cp", os.pathsep.join(map(str, (forge, copies[code]))), "net.minecraft.launchwrapper.Launch",
                "--tweakClass", TWEAKER, "--gameDir", str(profile)]
    launch = root / f"{label}-launch.json"
    json_file(launch, {"command": command, "inputSha256": digs})
    log = root / f"{label}.log"
    with log.open("xb") as stream:
        process = subprocess.run(command, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=stream,
                                 stderr=subprocess.STDOUT, timeout=180, creationflags=subprocess.CREATE_NO_WINDOW)
    require(process.returncode == 0, f"Probe {label} failed with code {process.returncode}: {log}")
    require(all(sha(copy) == digs[str(src)] for src, copy in copies.items()), "The staged probe inputs changed")
    require(not any(p.name.lower() in {"eula.txt", "server.properties"} for p in profile.rglob("*")),
            "The normal dedicated server wrote settings")
    if phase:
        result = profile / f"honey-cane-persistence-{phase}.txt"
        sentinel = f"PASS RB112 HONEY CANE PERSISTENCE {phase}"
    elif timing:
        result = profile / "honey-cane-timing-result.txt"
        sentinel = "PASS RB112 HONEY CANE TIMING: scoped deferred survival, native controls; FFD " + (
            "ALL_FLUIDS" if all_fluids else "default WATER")
    else:
        result = profile / "honey-cane-result.txt"
        sentinel = "PASS RB112 HONEY CANE patched: 41 cases; item placement, direct updates, scheduled fluid and world random ticks"
    rows = result.read_text(encoding="utf-8").splitlines()
    require(rows and rows[-1] == sentinel, f"Missing expected witness: {result}")
    if timing and not phase:
        require(TIMING_CASES <= {row.split()[1] for row in rows if row.startswith("case ")}
                and sum(row.startswith("case ffd/") for row in rows) == (15 if all_fluids else 14),
                f"The timing or FFD read-only matrix is incomplete: {result}")
    if phase:
        files = list((profile / "honey-cane-world").rglob("resourcefulbees_honey_reed_timing.dat"))
        require(len(files) == 1 and (profile / "honey-cane-world/level.dat").is_file(), "Disk persistence files missing")
    else:
        files = []
    print(sentinel, flush=True)
    return {"exit": process.returncode, "sentinel": sentinel, "launch": str(launch),
            "log": str(log), "evidence": str(result), "evidenceSha256": sha(result),
            "historyOnDisk": {str(f): sha(f) for f in files}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for field in ("java", "forge-install", "ffd-jar", "port-jar", "probe-jar", "scratch"):
        parser.add_argument("--" + field, type=Path, required=True)
    options = parser.parse_args()
    root = options.scratch.resolve()
    require(os.name == "nt" and not root.exists() and not any((p / ".git").exists() for p in root.parents),
            "Use Windows and a fresh scratch directory outside Git")
    java, ffd, port, probe = (p.resolve(strict=True) for p in (options.java, options.ffd_jar, options.port_jar, options.probe_jar))
    forge_name = "forge-1.12.2-14.23.5.2859.jar"
    server_name = "minecraft_server.1.12.2.jar"
    forge, server = ((options.forge_install / name).resolve(strict=True) for name in (forge_name, server_name))
    inputs = {str(p): sha(p) for p in (forge, server, ffd, port, probe)}
    for path, name in ((forge, forge_name), (server, server_name), (ffd, SETUP["FFD_FILE"])):
        require(inputs[str(path)] == PIN[name], f"Unpinned Forge/FFD input: {path}")
    with ZipFile(forge) as jar:
        meta = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
    classpath = next(line.split(": ", 1)[1].split() for line in meta.splitlines() if line.startswith("Class-Path: "))
    require(all((forge.parent / rel).is_file() for rel in classpath), "Incomplete read-only installation")
    with ZipFile(port) as jar:
        require(b"FMLCorePluginContainsFMLMod: true" in jar.read("META-INF/MANIFEST.MF")
                and not any("/smoke/" in n for n in jar.namelist()), "Not the release-only Resourceful Bees JAR")
    with ZipFile(probe) as jar:
        require(TWEAKER.replace(".", "/") + ".class" in jar.namelist()
                and b"func_180645_a" in jar.read("com/teamresourceful/resourcefulbees/smoke/cane/HoneyCaneTimingProbe.class"),
                "Not the reobfuscated timing probe")
    version = subprocess.run([str(java), "-version"], capture_output=True, timeout=20,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    require(version.returncode == 0 and b'version "1.8.' in version.stderr, "Use Java 8")

    runs = {}
    for name, timing, full in (("ordinary", False, False), ("water", True, False), ("all-fluids", True, True)):
        runs[name] = run_once(root / name, java, forge, ffd, port, probe, inputs, "game", timing=timing, all_fluids=full)
    for phase in ("write", "read"):
        runs[phase] = run_once(root / "reopen", java, forge, ffd, port, probe, inputs, phase, timing=True, phase=phase)
    require(runs["write"]["historyOnDisk"] == runs["read"]["historyOnDisk"], "The read witness changed its saved input")
    json_file(root / "verified-results.json", {"status": "PASS", "inputSha256": inputs,
              "eulaOrServerProperties": False, "runs": runs})


if __name__ == "__main__":
    main()
