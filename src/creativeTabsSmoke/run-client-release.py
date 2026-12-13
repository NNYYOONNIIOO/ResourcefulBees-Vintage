"""Run the opt-in Creative Tabs SRG probe on a stock Forge client, on a private Windows desktop."""

import argparse
import json
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZipFile


HERE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(HERE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
MODES = ("builtin", "external", "minimal")
LOCALES = ("en_us", "zh_cn")
PROBE_CLASS = "local/rb12/creativetabs/CreativeTabsProbe.class"
SAMPLER_CLASS = "local/rb12/creativetabs/GuiTextSample.class"
PORT_CLASS = "com/teamresourceful/resourcefulbees/client/ModCreativeTabs.class"


def validate(port, plain, external):
    with ZipFile(port) as jar:
        manifest = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
        if (PORT_CLASS not in jar.namelist() or PROBE_CLASS in jar.namelist()
                or "FMLCorePluginContainsFMLMod: true" not in manifest):
            raise ValueError("Expected the unchanged production port JAR without the probe")
    for probe, with_fixture in ((plain, False), (external, True)):
        with ZipFile(probe) as jar:
            has_fixture = any(name.startswith("data/smokepack/") for name in jar.namelist())
            # Reference to Minecraft.getMinecraft(), remapped by ForgeGradle's reobf task.
            if (PROBE_CLASS not in jar.namelist() or SAMPLER_CLASS not in jar.namelist()
                    or b"func_71410_x" not in jar.read(PROBE_CLASS)
                    or has_fixture != with_fixture):
                raise ValueError(f"Expected a current reobfuscated Creative Tabs branding probe (external fixture={with_fixture}): {probe}")


def run_profiles(opts):
    scratch = opts.scratch.resolve()
    if scratch.exists() or any((parent / ".git").exists() for parent in scratch.parents):
        raise ValueError("Use a new scratch directory outside Git")
    if sys.platform != "win32":
        raise ValueError("This launcher requires Windows natives and an invisible Win32 desktop helper")
    port, ffd, plain, external, installer = (path.resolve(strict=True) for path in
        (opts.port_jar, opts.ffd_jar, opts.probe_jar, opts.external_probe_jar, opts.installer))
    java, cache, launcher = (path.resolve(strict=True) for path in (opts.java, opts.gradle_home, opts.private_launcher))
    pins = {path: SETUP["sha"](path, "sha256") for path in (port, ffd, plain, external, installer)}
    if pins[ffd] != SETUP["FFD_SHA256"]:
        raise ValueError(f"Give the original, unmapped FFD {SETUP['FFD_VERSION']} ({SETUP['FFD_FILE_ID']})")
    validate(port, plain, external)
    scratch.mkdir(parents=True)

    modes = tuple(dict.fromkeys(opts.mode or MODES))
    locales = tuple(dict.fromkeys(opts.locale or ("en_us",)))
    results = {}
    for locale in locales:
        for mode in modes:
            # Preserve the original per-mode path and result keys for single-locale runs.
            key = mode if len(locales) == 1 else f"{locale}/{mode}"
            results[key] = run_profile(scratch / key, mode, locale, opts, port, ffd, plain, external,
                                       installer, java, cache, launcher, pins)
    SETUP["write_json"](scratch / "verified-results.json", {"sha256": {str(p): digest for p, digest in pins.items()}, "client": results})


def checked_locales(locale, live_reload):
    return [locale, next(code for code in LOCALES if code != locale)] if live_reload else [locale]


def verify_chinese_asset(assets, asset_index):
    index = json.loads((assets / "indexes" / f"{asset_index}.json").read_text(encoding="utf-8"))
    entry = index["objects"].get("minecraft/lang/zh_cn.lang", {})
    digest = entry.get("hash", "")
    path = assets / "objects" / digest[:2] / digest
    if not path.is_file() or SETUP["sha"](path, "sha1") != digest:
        raise ValueError(f"Missing or corrupt vanilla zh_cn.lang in the stock 1.12.2 asset cache: {assets}")


def run_profile(profile, mode, locale, opts, port, ffd, plain, external, installer, java, cache, launcher, pins):
    run = profile / "client"
    mods = run / "mods"
    mods.mkdir(parents=True)
    stage = ((port, "resourcefulbees.jar"), (ffd, SETUP["FFD_FILE"]),
             (external if mode == "external" else plain, "creative-tabs-probe.jar"))
    for src, name in stage:
        staged = SETUP["stage"](src, mods, name, reuse_input=name == SETUP["FFD_FILE"])
        if SETUP["sha"](staged, "sha256") != pins[src]:
            raise ValueError(f"Staged JAR differs from input: {name}")

    (run / "options.txt").write_text("fullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\n"
                                     f"renderDistance:3\nmaxFps:30\nclouds:false\nlang:{locale}\nguiScale:2\n", encoding="utf-8")
    if mode != "builtin":
        defaults = "false" if mode == "minimal" else "true"
        (run / "config").mkdir()
        (run / "config/resourcefulbees.cfg").write_text(f"general {{\n    B:enableDevBees=false\n"
            f"    B:enableSupporterBees={defaults}\n    B:generateDefaults={defaults}\n}}\n", encoding="utf-8")
    home = profile / "home"
    home.mkdir()
    cp, natives, assets, asset_index, forge = SETUP["organize"](cache, installer, run)
    if "zh_cn" in checked_locales(locale, opts.live_reload):
        verify_chinese_asset(assets, asset_index)
    args = ["-Xmx2G", f"-Duser.home={home}", f"-Djava.library.path={natives}", f"-Dorg.lwjgl.librarypath={natives}",
            f"-Dnet.java.games.input.librarypath={natives}", "-Dforge.logging.console.level=info",
            "-Drb.creativeTabs.runtime=srg", f"-Drb.creativeTabs.mode={mode}", f"-Drb.creativeTabs.locale={locale}",
            f"-Drb.creativeTabs.liveReload={str(opts.live_reload).lower()}",
            "-cp", ";".join(map(str, cp)), forge["mainClass"], "--username", "RBCreativeTabsTest",
            "--version", forge["id"], "--gameDir", str(run), "--assetsDir", str(assets), "--assetIndex", asset_index,
            "--uuid", "4ac22b95d1f041f2bcacccb5d5738b33", "--accessToken", "0", "--userType", "legacy",
            "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker", "--versionType", "Forge",
            "--width", "640", "--height", "480"]
    spec = profile / "spec.json"
    SETUP["write_json"](spec, {"executable": str(java), "cwd": str(run), "args": args,
        "environment": {"JAVA_TOOL_OPTIONS": "-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 "
                        "-Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"}})
    # The supplied helper creates a distinct desktop without switching to it. No visible fallback.
    log = profile / "client.log"
    desktop = profile / "desktop.txt"
    with desktop.open("wb") as output:
        result = subprocess.run([sys.executable, "-B", str(launcher), str(spec), str(log)], stdin=subprocess.DEVNULL,
                                stdout=output, stderr=subprocess.STDOUT, timeout=460)
    report = run / "creative-tabs-result.txt"
    lines = report.read_text(encoding="utf-8").splitlines() if report.is_file() else []
    sentinel = f"PASS: creative-tabs mode={mode}"
    verified = checked_locales(locale, opts.live_reload)
    tab_count = 3 if mode == "minimal" else 5
    branding = [f"BRANDING PASS: {phase} locale={code} tabs={tab_count} mods=1"
                for phase, code in zip(("startup", "reload"), verified)]
    if (result.returncode or not lines or lines[-1] != sentinel or not lines[0].startswith("Runtime: srg;")
            or [line for line in lines if line.startswith("BRANDING PASS:")] != branding
            or any(line.startswith("FAIL:") for line in lines)
            or any((run / name).exists() for name in ("eula.txt", "server.properties"))):
        raise ValueError(f"Creative Tabs SRG {locale}/{mode} failed (JVM exit {result.returncode}); "
                         f"see {report}, {log} and {desktop}")
    for check in branding:
        print(f"{mode}: {check}", flush=True)
    print(sentinel, flush=True)
    return {"jvm_exit": result.returncode, "sentinel": sentinel, "report": str(report), "desktop": str(desktop),
            "client_log": str(log), "startup_locale": locale, "locales_verified": verified, "tab_count": tab_count,
            "branding": branding}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "probe-jar", "external-probe-jar", "private-launcher", "scratch"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--mode", action="append", choices=MODES, help="repeat to select modes (default: all three)")
    parser.add_argument("--locale", action="append", choices=LOCALES, help="repeat for separate cold boots (default: en_us)")
    parser.add_argument("--live-reload", action="store_true", help="also switch to and verify the other locale in each client")
    try:
        run_profiles(parser.parse_args())
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f"{error or 'Invalid Forge installer or local stock client cache'}\n")


if __name__ == "__main__":
    main()
