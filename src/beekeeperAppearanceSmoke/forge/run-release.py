"""Run the standalone SRG Beekeeper appearance probe on a private stock Forge client."""

import argparse
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZipFile


REPO = Path(__file__).resolve().parents[3]
STOCK = runpy.run_path(str(REPO / "src/smoke/fixtures/honey-boating/stage-release.py"))
FORGE_SHA = "dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76"
JEI_SHA = "52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685"
PROBE = "local/rb112/beekeeper/AppearanceProbe"
KINDS = ("villager", "zombie-villager")
CASES = ("adult", "baby", "invisible-baby", "invisible-adult")
FRAMES = (
    {f"{kind}-{case}-{role}.png" for kind in KINDS for case in CASES for role in ("beekeeper", "namesake", "beekeeper-repeat")}
    | {f"ffd-{kind}-{when}.png" for kind in KINDS for when in ("before", "after")}
    | {"zombie-villager-cold-first-render.png"}
    | {f"old-fixture-baby-{label}.png" for label in ("a", "b", "b-aligned", "b-yaw-only")}
)


def verify_packages(port, probe):
    with ZipFile(port) as jar:
        manifest = jar.read("META-INF/MANIFEST.MF").replace(b"\r\n ", b"")
        if (any(name.startswith(PROBE) for name in jar.namelist()) or b"HoneyBoatCorePlugin" not in manifest
                or b"FMLCorePluginContainsFMLMod: true" not in manifest):
            raise ValueError("Expected the stock Forge release without the test mod")
        for kind in KINDS:
            name = "assets/resourcefulbees/textures/entity/" + kind.replace("-", "_") + "/profession/beekeeper.png"
            if jar.read(name) != (REPO / "upstream/26.3/main" / name).read_bytes():
                raise ValueError(f"Release overlay differs from the pinned mod snapshot: {name}")
    with ZipFile(probe) as jar:
        if (b"func_71410_x" not in jar.read(PROBE + ".class")
                or b"func_110552_b" not in jar.read(PROBE + "$TracedTexture.class")):
            raise ValueError("Expected the separately remapped SRG probe")


def run(opt):
    root = opt.scratch.resolve()
    if root.exists() or any((parent / ".git").exists() for parent in root.parents):
        raise ValueError("Use a new scratch directory outside Git")
    java, cache, installer, port, ffd, jei, probe, private = (
        p.resolve(strict=True) for p in (opt.java, opt.gradle_home, opt.installer, opt.port_jar, opt.ffd_jar,
                                         opt.jei_jar, opt.probe_jar, opt.private_launcher))
    sha = STOCK["sha"]
    inputs = {"installer.jar": installer, "resourcefulbees.jar": port, STOCK["FFD_FILE"]: ffd,
              "jei_1.12.2-4.16.1.1013.jar": jei, "beekeeper-appearance-probe.jar": probe}
    hashes = {name: sha(path, "sha256") for name, path in inputs.items()}
    if (hashes["installer.jar"], hashes[STOCK["FFD_FILE"]], hashes["jei_1.12.2-4.16.1.1013.jar"]) != (
            FORGE_SHA, STOCK["FFD_SHA256"], JEI_SHA):
        raise ValueError(f"Expected the original Forge 2859 installer, FFD {STOCK['FFD_FILE_ID']} "
                         f"({STOCK['FFD_VERSION']}) and JEI 4.16.1.1013")
    verify_packages(port, probe)
    profile, home, tmp = (root / name for name in ("client", "home", "tmp"))
    mods = profile / "mods"
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for name, path in inputs.items():
        if name == "installer.jar":
            continue
        staged = STOCK["stage"](path, mods, name, reuse_input=name == STOCK["FFD_FILE"])
        if sha(staged, "sha256") != hashes[name]:
            raise ValueError(f"Staged JAR changed: {name}")
    (profile / "options.txt").write_text("fullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\n"
                                         "renderDistance:3\nmaxFps:30\nclouds:false\nfboEnable:true\n", encoding="utf-8")
    cp, natives, assets, index, forge = STOCK["organize"](cache, installer, profile)
    args = ["-Xmx2G", f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", f"-Djava.library.path={natives}",
            f"-Dorg.lwjgl.librarypath={natives}", f"-Dnet.java.games.input.librarypath={natives}",
            "-Dfile.encoding=UTF-8", "-Dforge.logging.console.level=info", "-cp", ";".join(map(str, cp)),
            forge["mainClass"], "--username", "RBAppearanceProbe", "--version", forge["id"], "--gameDir", str(profile),
            "--assetsDir", str(assets), "--assetIndex", index, "--uuid", "ceec03dcf851459395b93186b6944056",
            "--accessToken", "0", "--userType", "legacy", "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker",
            "--versionType", "Forge", "--width", "854", "--height", "480"]
    spec, log, desktop = (root / name for name in ("launch.json", "client.log", "desktop.txt"))
    STOCK["write_json"](spec, {"executable": str(java), "cwd": str(profile), "args": args, "environment": {
        "USERPROFILE": str(home), "APPDATA": str(home), "LOCALAPPDATA": str(home), "TMP": str(tmp), "TEMP": str(tmp),
        "JAVA_TOOL_OPTIONS": "-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 "
                             "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 "
                             "-Dsun.net.client.defaultReadTimeout=4000"}})
    STOCK["write_json"](root / "input-sha256.json", hashes)
    if opt.prepare_only:
        print(f"Prepared without launching: {spec}")
        return
    # The private launcher owns the Java process timeout and waits for it to exit.
    with desktop.open("wb") as out:
        code = subprocess.run([sys.executable, "-B", str(private), str(spec), str(log)], stdin=subprocess.DEVNULL,
                              stdout=out, stderr=subprocess.STDOUT).returncode
    observations = profile / "appearance-smoke.txt"
    rows = observations.read_text(encoding="utf-8").splitlines() if observations.is_file() else []
    frames = sorted((profile / "appearance-frames").glob("*.png"))
    passed = (code == 0 and rows[-1:] == ["PASS RB112 BEEKEEPER APPEARANCE"] and {f.name for f in frames} == FRAMES
              and not any(row.startswith("FAIL:") for row in rows) and not any((profile / "crash-reports").glob("*.txt")))
    receipt = root / "verified-results.json"
    STOCK["write_json"](receipt, {"status": "PASS" if passed else "FAIL", "jvm_exit": code, "sha256": hashes,
                                 "observations": rows, "frames": {str(f): sha(f, "sha256") for f in frames},
                                 "desktop": str(desktop), "client_log": str(log)})
    if not passed:
        raise ValueError(f"Beekeeper appearance matrix failed or did not complete: {receipt}")
    print(f"PASS RB112 BEEKEEPER APPEARANCE: {receipt}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "jei-jar", "probe-jar", "private-launcher", "scratch"):
        parser.add_argument("--" + arg, type=Path, required=True)
    parser.add_argument("--prepare-only", action="store_true", help="check inputs and write the spec without starting Java")
    try:
        run(parser.parse_args())
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError) as error:
        parser.exit(1, f"{error or 'Invalid pinned client input'}\n")


if __name__ == "__main__":
    main()
