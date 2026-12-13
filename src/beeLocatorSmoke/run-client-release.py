"""Exercise the same Locator save in two stock Forge SRG JVMs on private Windows desktops."""

import argparse
import os
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZipFile


HERE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(HERE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
FORGE_INSTALLER_SHA256 = "dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76"
PACKAGE = "com/teamresourceful/resourcefulbees/"
PROBE_CLASS = PACKAGE + "client/locator/BeeLocatorClientSmoke.class"
PROBE_JAR = "bee-locator-client-srg.jar"
FLAGS = ("-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 "
         "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 "
         "-Dsun.net.client.defaultReadTimeout=4000")


def validate_jars(port, probe):
    with ZipFile(port) as jar:
        manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "")
        if (PROBE_CLASS in jar.namelist() or "FMLCorePluginContainsFMLMod: true" not in manifest
                or b"func_77659_a" not in jar.read(PACKAGE + "locator/BeeLocatorItem.class")
                or b"func_146284_a" not in jar.read(PACKAGE + "client/locator/GuiBeeLocator.class")):
            raise ValueError("Expected the reobfuscated production RB JAR without the probe")
    with ZipFile(probe) as jar:
        if b"func_71410_x" not in jar.read(PROBE_CLASS):
            raise ValueError("Expected the reobfuscated Bee Locator client probe")


def run(opts):
    root = opts.scratch.resolve()
    if root.exists() or any((parent / ".git").exists() for parent in root.parents):
        raise ValueError("Use a new scratch directory outside Git")
    if sys.platform != "win32":
        raise ValueError("Requires Windows natives and the private Win32 desktop launcher; no visible fallback")
    java, cache, installer, port, ffd, probe, launcher = (path.resolve(strict=True) for path in
        (opts.java, opts.gradle_home, opts.installer, opts.port_jar, opts.ffd_jar, opts.probe_jar, opts.private_launcher))
    sha = SETUP["sha"]
    hashes = {str(path): sha(path, "sha256") for path in (installer, port, ffd, probe)}
    if hashes[str(installer)] != FORGE_INSTALLER_SHA256 or hashes[str(ffd)] != SETUP["FFD_SHA256"]:
        raise ValueError(f"Use the pinned Forge 14.23.5.2859 installer and original FFD file {SETUP['FFD_FILE_ID']} ({SETUP['FFD_VERSION']})")
    validate_jars(port, probe)

    env = {key: value for key, value in os.environ.items() if key.upper() not in
           {"JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"}}
    version = subprocess.run([str(java), "-version"], env=env, capture_output=True, timeout=20,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError("Use the Java 8 executable")

    profile, home, tmp = (root / name for name in ("client", "home", "tmp"))
    mods = profile / "mods"
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    jars = {"resourcefulbees.jar": port, SETUP["FFD_FILE"]: ffd, PROBE_JAR: probe}
    for name, source in jars.items():
        staged = SETUP["stage"](source, mods, name, reuse_input=name == SETUP["FFD_FILE"])
        if sha(staged, "sha256") != hashes[str(source)]:
            raise ValueError(f"Staged JAR does not match: {name}")
    (profile / "options.txt").write_text("fullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\n"
                                        "renderDistance:3\nmaxFps:30\nclouds:false\nlang:en_us\nguiScale:2\n",
                                        encoding="utf-8")
    cp, natives, assets, index, forge = SETUP["organize"](cache, installer, profile)
    world = profile / "saves/RBLocatorClientSmoke/level.dat"
    proof = {}
    for phase in ("write", "read"):
        args = ["-Xmx2G", f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", f"-Djava.library.path={natives}",
                f"-Dorg.lwjgl.librarypath={natives}", f"-Dnet.java.games.input.librarypath={natives}",
                "-Dforge.logging.console.level=info", "-Dresourcefulbees.locatorSmoke.client=true",
                "-Dresourcefulbees.locatorSmoke.clientRelease=true",
                f"-Dresourcefulbees.locatorSmoke.clientRead={str(phase == 'read').lower()}",
                "-cp", os.pathsep.join(map(str, cp)), forge["mainClass"], "--username", "RBLocatorSmoke",
                "--version", forge["id"], "--gameDir", str(profile), "--assetsDir", str(assets), "--assetIndex", index,
                "--uuid", "7f6d885431204b4086d4fac58e81875aa", "--accessToken", "0", "--userType", "legacy",
                "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker", "--versionType", "Forge",
                "--width", "854", "--height", "480"]
        spec, log, desktop = (root / f"{phase}-{name}" for name in ("spec.json", "client.log", "desktop.txt"))
        SETUP["write_json"](spec, {"executable": str(java), "cwd": str(profile), "args": args,
            "environment": {"JAVA_TOOL_OPTIONS": FLAGS, "USERPROFILE": str(home), "APPDATA": str(home),
                            "LOCALAPPDATA": str(home), "TMP": str(tmp), "TEMP": str(tmp)}})
        with desktop.open("wb") as output:
            result = subprocess.run([sys.executable, "-B", str(launcher), str(spec), str(log)], env=env,
                                    stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT, timeout=460,
                                    creationflags=subprocess.CREATE_NO_WINDOW)
        report = profile / f"bee-locator-client-{phase}.txt"
        lines = report.read_text(encoding="utf-8").splitlines() if report.is_file() else []
        sentinel = f"PASS RB112 LOCATOR CLIENT {phase.upper()}"
        forbidden = any(path.name.lower() in {"eula.txt", "server.properties"} for path in profile.rglob("*"))
        if (result.returncode or forbidden or not world.is_file() or not lines or not lines[0].startswith("Runtime: srg;")
                or lines[-1] != sentinel or any(line.startswith("FAIL") for line in lines)):
            raise ValueError(f"Locator SRG {phase} failed (process exit {result.returncode}); see {log}, {desktop} and {report}")
        proof[phase] = {"jvm_exit": result.returncode, "sentinel": sentinel, "runtime": lines[0],
                        "report": str(report), "desktop": str(desktop), "client_log": str(log), "spec": str(spec)}
        print(sentinel, flush=True)

    screenshots = [profile / f"locator-hud-{state}.png" for state in ("idle", "bound")]
    if not all(path.is_file() for path in screenshots):
        raise ValueError(f"Missing HUD evidence under {profile}")
    if sorted(path.name for path in mods.iterdir()) != sorted(jars):
        raise ValueError(f"Unexpected extra mods in {mods}")
    SETUP["write_json"](root / "verified-results.json", {"java_version": version.stderr.decode("utf-8"),
        "sha256": hashes, "mods_directory": sorted(jars), "client": proof, "saved_world": str(world),
        "hud_screenshots": [str(path) for path in screenshots], "eula_or_server_properties_found": False})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "probe-jar", "private-launcher", "scratch"):
        parser.add_argument("--" + name, type=Path, required=True)
    try:
        run(parser.parse_args())
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f"{error or 'Invalid pinned stock client cache or Forge installer'}\n")


if __name__ == "__main__":
    main()
