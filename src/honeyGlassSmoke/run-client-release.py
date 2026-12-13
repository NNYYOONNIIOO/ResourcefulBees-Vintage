"""Stage a release-rendering probe in an isolated Forge client."""

import argparse
import platform
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(HERE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
PROBES = {
    "glass": ("honey-glass-client", "glass/client/HoneyGlassClientProbe", "rb.honeyGlassClient.language",
              "HONEY GLASS CLIENT", ("en_us", "zh_cn")),
    "generator-window": ("generator-window-client", "generator/HoneyGeneratorClientProbe", "rb.generatorWindowClient.language",
                         "GENERATOR WINDOW CLIENT", ("en_us",)),
}



def run_profiles(opts):
    name, classname, property_name, label, locales = PROBES[opts.mode]
    probe_class = f"com/teamresourceful/resourcefulbees/smoke/{classname}.class"
    scratch = opts.scratch.resolve()
    if scratch.exists() or any((p / ".git").exists() for p in scratch.parents):
        raise ValueError("Use a new scratch directory outside Git")
    if platform.system() != "Windows":
        raise ValueError("This profile stages Windows LWJGL natives and requires a private desktop launcher")
    SETUP["pinned_ffd"](opts.ffd_jar)
    with ZipFile(opts.probe_jar) as jar:
        if probe_class not in jar.namelist():
            raise ValueError(f"Missing {label} probe")
    with ZipFile(opts.port_jar) as jar:
        manifest = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
        if "FMLCorePluginContainsFMLMod: true" not in manifest or probe_class in jar.namelist():
            raise ValueError("Expected the unmodified production port JAR without the probe")
    scratch.mkdir(parents=True)
    inputs = (opts.port_jar, opts.ffd_jar, opts.probe_jar, opts.installer)
    pins = {str(p.resolve()): SETUP["sha"](p, "sha256") for p in inputs}
    results = {}
    for lang in locales:
        profile = scratch / lang
        run = profile / "client"
        mods = run / "mods"
        mods.mkdir(parents=True)
        for jar, filename in zip(inputs, ("resourcefulbees.jar", SETUP["FFD_FILE"], f"{name}-probe.jar")):
            staged = SETUP["stage"](jar, mods, filename, reuse_input=filename == SETUP["FFD_FILE"])
            if SETUP["sha"](staged, "sha256") != pins[str(jar.resolve())]:
                raise ValueError(f"Incorrect staged artifact: {staged}")
        (run / "options.txt").write_text(f"lang:{lang}\nguiScale:2\n", encoding="utf-8")
        (run / f".rb-{name}").touch(exist_ok=False)
        home = profile / "home"
        home.mkdir()
        cp, natives, assets, asset_index, forge = SETUP["organize"](opts.gradle_home.resolve(strict=True), opts.installer, run)
        args = ["-Xmx2G", f"-Duser.home={home}", f"-Djava.library.path={natives}", f"-Dorg.lwjgl.librarypath={natives}",
                f"-Dnet.java.games.input.librarypath={natives}", "-Dforge.logging.console.level=info",
                f"-D{property_name}={lang}", "-cp", ";".join(map(str, cp)), forge["mainClass"],
                "--username", "RBHoneyGlassTest", "--version", forge["id"], "--gameDir", str(run),
                "--assetsDir", str(assets), "--assetIndex", asset_index, "--uuid", "4ac22b95d1f041f2bcacccb5d5738b33",
                "--accessToken", "0", "--userType", "legacy", "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker",
                "--versionType", "Forge"]
        # The private helper must never switch to the input desktop. There is no visible/headless fallback.
        spec = profile / "spec.json"
        SETUP["write_json"](spec, {"executable": str(opts.java.resolve(strict=True)), "cwd": str(run), "args": args,
                                  "environment": {"JAVA_TOOL_OPTIONS": "-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 "
                                                    "-Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"}})
        log_path = profile / "client.log"
        with (profile / "desktop.txt").open("wb") as desktop_log:
            result = subprocess.run([sys.executable, "-B", str(opts.private_launcher.resolve(strict=True)), str(spec), str(log_path)],
                                    stdin=subprocess.DEVNULL, stdout=desktop_log, stderr=subprocess.STDOUT, timeout=460)
        evidence = run / f"{name}-result.txt"
        screenshot = run / "screenshots" / (f"honey-glass-{lang}.png" if opts.mode == "glass" else "generator-filled.png")
        sentinel = f"PASS RB112 {label} {lang}"
        if (result.returncode or not evidence.is_file() or evidence.read_text(encoding="utf-8").splitlines()[-1] != sentinel
                or not screenshot.is_file() or any((run / file).exists() for file in ("eula.txt", "server.properties"))):
            raise ValueError(f"Client probe {lang} failed (exit {result.returncode}); see {log_path}")
        results[lang] = {"jvm_exit": result.returncode, "sentinel": sentinel, "evidence": str(evidence),
                         "screenshot": str(screenshot), "desktop": str(profile / "desktop.txt")}
        print(sentinel, flush=True)
    SETUP["write_json"](scratch / "verified-results.json", {"sha256": pins, "client": results})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "probe-jar", "private-launcher", "scratch"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--mode", choices=PROBES, default="glass")
    opts = parser.parse_args()
    try:
        run_profiles(opts)
    except (ValueError, OSError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
