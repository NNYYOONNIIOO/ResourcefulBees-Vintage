"""Compile and run the fixed RB26 honey item buoyancy GameTest in private Windows scratch."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parent
CONFIG_WEB = '{"enabled":false,"validator":{"type":"false"}}\n'
PASS = "PASS RB26 HONEY ITEM: 96 still/shifts, 6 currents"
PASS_HORIZONTAL = "PASS RB26 HONEY HORIZONTAL: 28 moves"
# Optional development integrations are not needed for the reference; keep their hooks out of it.
OPTIONAL_MODS = ("jade-", "iRmWy6ga-", "jei-", "mezz_config-")
PINNED_RB_JAR = "c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7"
CLASSPATH_PINS = {
    "minecraft-patched-26.3.0.46-beta.jar": "f54f851487025489c782acf64dacc36cfee5cc6b65276c1ba1e620ec50d5cd2c",
    "neoforge-26.3.0.46-beta-universal.jar": "eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b",
    "resourcefullib-neoforge-26.3-6.0.1.jar": "e9c0e27ecfe952fa7d8b8e41c3aa0ade429bbd3369d272489e6f2a38839e613d",
    "resourcefulconfig-neoforge-26.3-6.0.1.jar": "94609489b6bf4c1aa257accac697020e8c5ffa00c9ea8d1960ef45842d1b301b",
    "olympus-neoforge-26.3-1.9.5.jar": "ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e",
    "geckolib-neoforge-26.3-5.5.7.jar": "0ec0677c0e2f24fd5925aabe999dd2af2393662a26b16b00f688cf38838b08e3",
}
SOURCE_PINS = {
    "private-maven/net/neoforged/neoforge/26.3.0.46-beta/neoforge-26.3.0.46-beta-sources.jar":
        "a4658033ce12f49c90d77a708753c2c99be71b8adf1749af94f96399b700556b",
    "private-maven/net/neoforged/neoforge/26.3.0.46-beta/neoforge-26.3.0.46-beta-userdev.jar":
        "c0d448e8ad4d1356d1b6ace0aa5bc0dee4761522eeb55efe4a44ade29a269889",
    "source/build/moddev/artifacts/minecraft-patched-26.3.0.46-beta-sources.jar":
        "1fe1005dbef9879ba82531c09f12d7297af784808c78188c4755572081df3b31",
}
MOD_METADATA = """modLoader="javafml"
loaderVersion="[1,)"
license="All Rights Reserved"

[[mods]]
modId="rb26_honey_item_probe"
version="1.0.0"
displayName="RB26 Honey Item GameTest"

[[dependencies.rb26_honey_item_probe]]
modId="resourcefulbees"
type="required"
versionRange="[2.0.1-alpha.1]"
ordering="AFTER"
side="BOTH"
"""


def write(path, text):
    path.write_text(text, encoding="utf-8", newline="\n")


def dump(path, value):
    write(path, json.dumps(value, indent=2) + "\n")


def require(ok, problem):
    if not ok:
        raise ValueError(problem)


def run(command, cwd, log, env, timeout):
    with log.open("wb") as output:
        return subprocess.run([str(arg) for arg in command], cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                              stdout=output, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW,
                              timeout=timeout).returncode


def assert_sha(path, expected):
    with path.open("rb") as f:
        actual = hashlib.file_digest(f, "sha256").hexdigest()
    require(actual == expected, f"Wrong artifact SHA-256 ({actual}): {path}")


def stage_mod(baseline, scratch):
    moddev = baseline / "source/build/moddev"
    cp_lines = (moddev / "clientRunClasspath.txt").read_text(encoding="utf-8").splitlines()
    require(len(cp_lines) == 2 and cp_lines[0] == "-classpath", "Unexpected ModDev classpath format")
    classpath = [Path(p.replace("\\\\", "\\")).resolve(strict=True) for p in cp_lines[1].strip('"').split(';')]
    mod_jar = baseline / "source/build/libs/resourcefulbees-2.0.1-alpha.1.jar"
    pins = {mod_jar: PINNED_RB_JAR, **{baseline / path: digest for path, digest in SOURCE_PINS.items()}}
    for name, digest in CLASSPATH_PINS.items():
        (jar,) = [p for p in classpath if p.name == name]
        pins[jar] = digest
    for path, digest in pins.items():
        assert_sha(path, digest)

    # Preserve the layout used by RB26 to discover bundled definitions when loaded from classes.
    copied = {}
    verified_entries = set()
    with ZipFile(mod_jar) as mod:
        for relative in ("build/classes/java/main", "build/resources/main"):
            source = (baseline / "source" / relative).resolve(strict=True)
            require(source in classpath, f"Missing exploded mod path: {source}")
            dest = scratch / "reference" / relative
            shutil.copytree(source, dest)
            copied[source] = dest
            for file in dest.rglob("*"):
                if file.is_file():
                    entry = file.relative_to(dest).as_posix()
                    require(entry not in verified_entries and file.read_bytes() == mod.read(entry),
                            f"Runtime mod entry differs from pinned jar: {entry}")
                    verified_entries.add(entry)
        archive_only = {info.filename for info in mod.infolist() if not info.is_dir()} - verified_entries
        require(archive_only == {"META-INF/MANIFEST.MF", "META-INF/jarjar/metadata.json",
                                 "META-INF/jarjar/olympus-neoforge-26.3-1.9.5.jar"},
                f"Unexpected differences in the exploded mod: {archive_only}")
    dump(scratch / "pinned-artifacts.json", {"sha256": {str(p): digest for p, digest in pins.items()},
                                             "verified_exploded_entries": len(verified_entries)})
    return [copied.get(p, p) for p in classpath if not p.name.startswith(OPTIONAL_MODS)], list(copied.values()), moddev


def cp_argfile(path, entries):
    write(path, '-classpath\n"' + ';'.join(p.as_posix() for p in entries) + '"\n')


def stage_profile(profile):
    for folder in ("config/resourcefulbees", "mods", "home"):
        (profile / folder).mkdir(parents=True)
    (profile / ".rb26-honey-item-probe").touch()
    write(profile / "config/resourceful-config-web.json", CONFIG_WEB)
    shutil.copytree(ROOT.parent / "honey", profile / "config/resourcefulbees/honey")


def verify(scratch, profile, exit_code, horizontal):
    require(not any(p.name.lower() in {"eula.txt", "server.properties"} for p in scratch.rglob("*")),
            f"Unexpected dedicated server settings: {scratch}")
    require((profile / "config/resourceful-config-web.json").read_text(encoding="utf-8") == CONFIG_WEB,
            "Resourceful Config Web setting changed")
    game_log = profile / "game.log"
    log = game_log.read_text(encoding="utf-8", errors="replace")
    require(not any(message in log for message in ("Resourceful Config Web Server started",
                                                    "Failed to start Resourceful Config Web Server")),
            f"Resourceful Config Web tried to start: {game_log}")
    require(exit_code == 0 and "All 1 required tests passed" in log and not (profile / "crash-reports").exists(),
            f"No successful required GameTest (exit {exit_code}): {game_log}")
    path = profile / ("honey-horizontal-evidence.txt" if horizontal else "honey-item-evidence.txt")
    sentinel = PASS_HORIZONTAL if horizontal else PASS
    evidence = path.read_text(encoding="utf-8").splitlines()
    require(evidence and evidence[-1] == sentinel, f"Missing sentinel: {path}")
    require(evidence[0] == "mode=GameTestServer dedicated=false published=false version=26.3",
            f"Missing unpublished GameTest mode check: {path}")
    counts = {"speed=": 28} if horizontal else {"item=": 96, "current=": 6}
    for key, expected in counts.items():
        require(sum(line.startswith(key) for line in evidence) == expected, f"Missing {key} samples: {path}")
    dump(scratch / "verified-results.json", {
        "jvm_exit": exit_code,
        "gametest_result": "All 1 required tests passed",
        "sentinel": sentinel,
        "evidence": str(path),
        "game_log": str(game_log),
        "evidence_sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        "launcher_and_probe_javac_exit": [0, 0],
        "unpublished_game_test_server": True,
        "resourceful_config_web_enabled": False,
        "eula_or_server_properties_found": False,
    })
    print(sentinel, flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", required=True, type=Path, help="existing agent-rb26-baseline build; read only")
    parser.add_argument("--java-home", required=True, type=Path, help="JDK 25 directory")
    parser.add_argument("--work-root", required=True, type=Path, help="existing non-production scratch parent")
    parser.add_argument("--horizontal", action="store_true", help="run only the Entity.move speed-factor matrix")
    args = parser.parse_args()
    baseline = args.baseline.resolve(strict=True)
    java_home = args.java_home.resolve(strict=True)
    work_root = args.work_root.resolve(strict=True)
    if work_root.is_relative_to(baseline) or any((d / ".git").exists() for d in (work_root, *work_root.parents)):
        parser.error("work root must be outside the baseline and any Git checkout")
    prefix = "rb26-honey-horizontal-" if args.horizontal else "rb26-honey-item-"
    scratch = Path(tempfile.mkdtemp(prefix=prefix, dir=work_root))
    print(f"Scratch: {scratch}", flush=True)
    classpath, mod_dirs, moddev = stage_mod(baseline, scratch)
    profile = scratch / "profile"
    stage_profile(profile)

    env = dict(os.environ)
    for key in ("CLASSPATH", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS"):
        env.pop(key, None)
    temp, home = scratch / "tmp", profile / "home"
    temp.mkdir()
    env.update(JAVA_HOME=str(java_home), TMP=str(temp), TEMP=str(temp), USERPROFILE=str(home),
               APPDATA=str(home), LOCALAPPDATA=str(home))
    java = java_home / "bin/java.exe"
    require(run([java, "-version"], scratch, scratch / "java-version.txt", env, 20) == 0, "Could not run JDK")
    compile_args = scratch / "compile-classpath.args"
    cp_argfile(compile_args, classpath)
    for source, folder in (("HeadlessGameTestLaunch.java", "launcher"), ("HoneyItemProbe.java", "probe")):
        output = scratch / folder
        output.mkdir()
        log = scratch / f"compile-{folder}.log"
        sources = [ROOT / source]
        if folder == "probe":
            shared = ROOT.parent / "java/com/teamresourceful/resourcefulbees/smoke/motion"
            sources.extend([ROOT / "HoneyHorizontalReference.java", ROOT / "HoneyContactReference.java",
                            shared / "HorizontalCase.java", shared / "HoneyContactCase.java"])
        rc = run([java_home / "bin/javac.exe", "@" + str(compile_args), "--release", "25", "-proc:none",
                  "-encoding", "UTF-8", "-d", output, *sources], scratch, log, env, 45)
        print(f"Compile {source}: exit {rc}", flush=True)
        require(rc == 0, f"Compilation failed: {log}")
    jar = profile / "mods/rb26-honey-item-probe.jar"
    with ZipFile(jar, "w") as mod:
        mod.writestr("META-INF/neoforge.mods.toml", MOD_METADATA)
        for file in sorted((scratch / "probe").rglob("*.class")):
            mod.write(file, file.relative_to(scratch / "probe").as_posix())

    cp = scratch / "runtime-classpath.args"
    cp_argfile(cp, [scratch / "launcher", *classpath])
    logger = scratch / "log4j2.xml"
    shutil.copyfile(moddev / "clientLog4j2.xml", logger)
    vm = scratch / "runtime-vm.args"
    vm_lines = (moddev / "clientRunVmArgs.txt").read_text(encoding="utf-8").splitlines()
    write(vm, '\n'.join(line for line in vm_lines if not line.startswith(("-Dlog4j2.configurationFile=",
          "-Dneoforge.enabledGameTestNamespaces=", "-Dforge.logging.markers="))) + '\n')
    mod_folders = ';'.join(f"resourcefulbees%%{p.as_posix()}" for p in mod_dirs)
    command = [str(java), "@" + str(cp), "@" + str(vm), "-Djava.awt.headless=true", "-Dneoforge.enableGameTest=true",
               "-XX:ActiveProcessorCount=4", "-Xmx2G", f"-Dlog4j2.configurationFile={logger.as_uri()}",
               f"-Duser.home={home.as_posix()}", f"-Djava.io.tmpdir={temp.as_posix()}", f"-Dfml.modFolders={mod_folders}",
               "local.rb26.item.HeadlessGameTestLaunch", "--gameDir", str(profile)]
    if args.horizontal:
        command.insert(1, "-Drb.reference.honeyHorizontal=true")
    dump(scratch / "launch.json", command)
    rc = run(command, profile, profile / "game.log", env, 120)
    print(f"GameTest JVM exit: {rc}", flush=True)
    verify(scratch, profile, rc, args.horizontal)


if __name__ == "__main__":
    main()
