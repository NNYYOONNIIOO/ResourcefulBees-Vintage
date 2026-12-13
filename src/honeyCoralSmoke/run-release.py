"""Run the SRG probe on the installed Forge server distribution without its dedicated main."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from zipfile import ZipFile

FIXTURE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(FIXTURE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
FORGE = "forge-1.12.2-14.23.5.2859.jar"
SERVER = "minecraft_server.1.12.2.jar"
TWEAKER = "com.teamresourceful.resourcefulbees.smoke.coral.launch.HoneyCoralTweaker"
SHA_FORGE = "bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d"
SHA_SERVER = "fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e"


def sha(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def require(ok, error):
    if not ok:
        raise SystemExit(error)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("java", "forge-install", "ffd-jar", "port-jar", "probe-jar", "scratch"):
        parser.add_argument("--" + name, required=True, type=Path)
    parser.add_argument("--expected", choices=("baseline", "parity"), required=True)
    args = parser.parse_args()
    root = args.scratch.resolve()
    require(not root.exists() and not any((parent / ".git").exists() for parent in root.parents),
            "Use a new scratch directory outside every checkout")
    java = args.java.resolve(strict=True)
    forge = (args.forge_install / FORGE).resolve(strict=True)
    server = (args.forge_install / SERVER).resolve(strict=True)
    ffd_input, port_input, probe_input = (path.resolve(strict=True) for path in (args.ffd_jar, args.port_jar, args.probe_jar))
    for p, expected in ((forge, SHA_FORGE), (server, SHA_SERVER), (ffd_input, SETUP["FFD_SHA256"])):
        require(sha(p) == expected, f"Wrong artifact for the pinned release: {p}")
    with ZipFile(forge) as jar:
        manifest = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
    dependencies = next(line.split(": ", 1)[1].split() for line in manifest.splitlines() if line.startswith("Class-Path: "))
    require(all((forge.parent / rel).is_file() for rel in dependencies), "Incomplete read-only Forge installation")
    with ZipFile(port_input) as jar:
        require("FMLCorePluginContainsFMLMod: true" in jar.read("META-INF/MANIFEST.MF").decode(), "Missing release core plugin")
    with ZipFile(probe_input) as jar:
        require(TWEAKER.replace(".", "/") + ".class" in jar.namelist(), "Missing dedicated-side probe tweaker")

    profile = root / "profile"
    mods = profile / "mods"
    mods.mkdir(parents=True)
    home = root / "home"
    home.mkdir()
    tmp = root / "tmp"
    tmp.mkdir()
    (profile / ".rb-solid-coral-probe").write_text("release\n", encoding="utf-8")
    shutil.copytree(FIXTURE / "honey", profile / "config/resourcefulbees/honey")
    probe = root / "rb-honey-coral-probe.jar"
    inputs = {forge: forge, server: server, ffd_input: mods / SETUP["FFD_FILE"],
              port_input: mods / "resourcefulbees-port.jar", probe_input: probe}
    pins = {}
    for source, target in inputs.items():
        if source == ffd_input:
            SETUP["stage"](source, mods, target.name, reuse_input=True)
        elif source != target:
            shutil.copyfile(source, target)
        pins[str(target)] = sha(target)
    command = [str(java), "-Djava.awt.headless=true", "-Djava.net.useSystemProxies=false", "-Dhttp.proxyHost=127.0.0.1",
               "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=9", "-Xmx1500m",
               f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", f"-Drb.coral.expected={args.expected}",
               "-cp", os.pathsep.join(map(str, (forge, probe))), "net.minecraft.launchwrapper.Launch",
               "--tweakClass", TWEAKER, "--gameDir", str(profile)]
    (root / "launch.json").write_text(json.dumps({"command": command, "sha256": pins}, indent=2), encoding="utf-8")
    env = {key: val for key, val in os.environ.items() if key not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH")}
    env.update(TMP=str(tmp), TEMP=str(tmp), USERPROFILE=str(home), APPDATA=str(home), LOCALAPPDATA=str(home))
    with (root / "java-version.txt").open("wb") as log:
        java_version = subprocess.run([str(java), "-version"], cwd=profile, env=env, stdout=log, stderr=subprocess.STDOUT,
                                      stdin=subprocess.DEVNULL, creationflags=subprocess.CREATE_NO_WINDOW, timeout=20)
    require(java_version.returncode == 0 and 'version "1.8.' in (root / "java-version.txt").read_text(encoding="utf-8"), "Use Java 8")
    log_path = root / "game.log"
    with log_path.open("wb") as log:
        run = subprocess.run(command, cwd=profile, env=env, stdout=log, stderr=subprocess.STDOUT,
                             stdin=subprocess.DEVNULL, creationflags=subprocess.CREATE_NO_WINDOW, timeout=120)
    result = profile / "solid-coral-result.txt"
    forbidden = any(p.name.lower() in {"eula.txt", "server.properties"} for p in profile.rglob("*"))
    require(not forbidden and run.returncode == 0 and result.is_file(), f"Probe failed, exit {run.returncode}: {log_path}")
    evidence = result.read_text(encoding="utf-8").splitlines()
    prefix = f"PASS RB112 SOLID CORAL {args.expected}: 38 plots;"
    require(evidence and evidence[-1].startswith(prefix) and sum(line.startswith("phase=final ") for line in evidence) == 38,
            f"Missing pass sentinel or incomplete matrix: {result}")
    (root / "verified-results.json").write_text(json.dumps({"jvm_exit": run.returncode, "sentinel": evidence[-1],
                "expected": args.expected, "eula_or_server_properties_found": forbidden, "game_log": str(log_path),
                "evidence": str(result)}, indent=2), encoding="utf-8")
    print(evidence[-1])
    print(result)


if __name__ == "__main__":
    main()
