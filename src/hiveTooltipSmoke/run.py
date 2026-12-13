"""Run the hive-hover comparer on an unused Windows profile and the private desktop launcher."""
import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
from uuid import uuid4
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(HERE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
NEO = "26.3.0.46-beta"
RB26 = "resourcefulbees-2.0.1-alpha.1.jar"
RB26_SHA = "c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7"
MC26_SHA = "f54f851487025489c782acf64dacc36cfee5cc6b65276c1ba1e620ec50d5cd2c"
NEO_SHA = "eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b"
OFFLINE = ["-Djava.net.useSystemProxies=false", "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=1",
           "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1"]


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def write_json(path, obj):
    path.write_text(json.dumps(obj, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def stage_jars(game, jars):
    return [checked_copy(src.resolve(), game / "mods" / name, digest) for name, src, digest in jars]


def checked_copy(src, target, expected=None):
    digest = sha(src)
    require(expected is None or digest == expected, f"SHA-256 mismatch for {src}: {digest}")
    if target.name == SETUP["FFD_FILE"]:
        SETUP["stage"](src, target.parent, target.name, reuse_input=True)
    else:
        shutil.copyfile(src, target)
    require(sha(target) == digest, f"Copied JAR changed: {target}")
    return {"source": str(src), "loadedCopy": str(target), "sha256": digest}


def reference(args, root, game, env):
    base = args.baseline26.resolve()
    md = base / "source/build/moddev"
    mc = md / f"artifacts/minecraft-patched-{NEO}.jar"
    neo = base / f"private-maven/net/neoforged/neoforge/{NEO}/neoforge-{NEO}-universal.jar"
    rb = md.parent / "libs" / RB26
    for path, digest in [(mc, MC26_SHA), (neo, NEO_SHA), (rb, RB26_SHA)]:
        require(sha(path) == digest, f"Pin mismatch: {path}")
    flag, cp = (md / "clientRunClasspath.txt").read_text(encoding="utf-8-sig").splitlines()
    entries = [Path(path) for path in cp.strip('"').replace("\\\\", "\\").split(";")]
    split_rb = [md.parent / "classes/java/main", md.parent / "resources/main"]
    require(flag == "-classpath" and all(path in entries for path in [mc, neo, *split_rb]), "Unexpected ModDev classpath")
    # FML discovers the actual RB JAR from mods/. No compiled upstream source set is loadable.
    runtime = [path for path in entries if path not in split_rb]
    require(all(path.is_file() and path.resolve().is_relative_to(base) for path in runtime), "Unexpected non-JAR runtime entry")
    require(rb not in runtime, "RB must be discovered from the mods directory only")
    cp_file = root / "runtime-classpath.txt"
    compile_cp = root / "compile-classpath.txt"
    for path, jars in [(cp_file, runtime), (compile_cp, [*runtime, rb])]:
        path.write_text('-classpath\n"' + ';'.join(p.as_posix() for p in jars) + '"\n', encoding="utf-8")
    fixture = HERE / "reference26"
    classes = root / "classes"
    classes.mkdir()
    with (root / "compile.log").open("wb") as out:
        subprocess.run([str(args.java25 / "bin/javac.exe"), "@" + str(compile_cp), "--release", "25", "-proc:none",
                        "-encoding", "UTF-8", "-d", str(classes), *map(str, sorted(fixture.rglob("*.java")))],
                       env=env, check=True, stdout=out, stderr=subprocess.STDOUT)
    helper = root / "rb26-hive-tooltip-reference.jar"
    with ZipFile(helper, "w") as jar:
        jar.writestr(ZipInfo("META-INF/MANIFEST.MF"), b"Manifest-Version: 1.0\r\n\r\n", compress_type=ZIP_DEFLATED)
        jar.writestr(ZipInfo("META-INF/neoforge.mods.toml"), (fixture / "neoforge.mods.toml").read_bytes(), compress_type=ZIP_DEFLATED)
        for path in sorted(classes.rglob("*.class")):
            jar.writestr(ZipInfo(path.relative_to(classes).as_posix()), path.read_bytes(), compress_type=ZIP_DEFLATED)
    inputs = stage_jars(game, [(RB26, rb, RB26_SHA), (helper.name, helper, None)])
    # With the staged MDG game NeoForge is in dev mode, so RB's PathUtils
    # looks three parents above its mod file for resources/main. Mirror only
    # packaged bee/honey definitions there, not lang files or class files.
    data_root = root / "resources/main"
    prefixes = tuple("data/resourcefulbees/" + folder + "/" for folder in ("defaults", "dev", "supporter"))
    with ZipFile(rb) as jar:
        entries = [name for name in jar.namelist() if name.startswith(prefixes) and name.endswith(".json")]
        for name in entries:
            path = data_root / name
            require(path.resolve().is_relative_to(data_root), f"Unsafe packaged data path: {name}")
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(jar.read(name))
    require(bool(entries), "No packaged definitions to stage for the integrated world")
    inputs += [{"source": str(path), "sha256": digest} for path, digest in [(mc, MC26_SHA), (neo, NEO_SHA)]]
    assets = base / "client-sidecar/assets"
    require((assets / "indexes/34.json").is_file(), "26.3 client language/assets not staged")
    vm = root / "client-vm.txt"
    vm.write_text("\n".join(line for line in (md / "clientRunVmArgs.txt").read_text(encoding="utf-8-sig").splitlines()
                            if not line.startswith(("-Dneoforge.enable", "-Dforge.logging.markers="))) + "\n", encoding="utf-8")
    (game / "config").mkdir()
    (game / "config/resourceful-config-web.json").write_text('{"enabled":false,"validator":{"type":"false"}}\n', encoding="utf-8")
    return args.java25 / "bin/java.exe", ["@" + str(cp_file), "@" + str(vm), "-XX:ActiveProcessorCount=6", "-Xmx3G",
            "net.neoforged.devlaunch.Main", "net.neoforged.fml.startup.Client", "--version", NEO,
            "--assetIndex", "34", "--assetsDir", str(assets), "--gameDir", str(game),
            "--offlineDeveloperMode", "--username", "RBHoverReference"], inputs, "PASS RB26 HIVE ITEM TOOLTIPS " + args.locale


def forge(args, game):
    template = json.loads(args.forge_spec.read_text(encoding="utf-8-sig"))
    original = str(args.template_cache.resolve())
    cache = str(args.private_cache.resolve())
    require(cache != original, "Supply the private cache copy, not the source template cache")
    launch = template["args"]
    require(launch.count("-cp") == 1, "Expected one release classpath in the Forge template")
    start = launch.index("-cp")
    # A previous receipt is a valid template. Do not inherit its locale, mode,
    # home/temp paths or any other probe's JVM switches after setting ours.
    retained = ("-Xmx", "-Djava.library.path=", "-Dorg.lwjgl.librarypath=",
                "-Dnet.java.games.input.librarypath=", "-Dforge.logging.console.level=")
    vm = [flag for flag in launch[:start] if flag.startswith(retained)]
    launch = [val.replace(original, cache) for val in [*vm, *launch[start:]]]
    classpath = [Path(path) for path in launch[launch.index("-cp") + 1].split(";")]
    require(all(path.is_file() and path.resolve().is_relative_to(cache) for path in classpath), "Non-release or missing Forge classpath entries")
    require("net.minecraft.launchwrapper.Launch" in launch and "net.minecraftforge.fml.common.launcher.FMLTweaker" in launch,
            "Not a Forge release client template")
    require(any(path.name == "forge-1.12.2-14.23.5.2859-universal.jar" for path in classpath), "Wrong Forge version")
    for flag, value in {"--gameDir": str(game), "--username": "RBHoverForge", "--uuid": uuid4().hex,
                        "--accessToken": "0", "--userType": "legacy"}.items():
        launch[launch.index(flag) + 1] = value
    inputs = stage_jars(game, [("resourcefulbees-port.jar", args.port_jar, None), (SETUP["FFD_FILE"], args.ffd_jar, SETUP["FFD_SHA256"]),
                               (args.jei_jar.name, args.jei_jar, None), ("rb-hive-tooltip-probe.jar", args.probe_jar, None)])
    return Path(template["executable"]), [f"-Drb.hiveTooltipSmoke.expect={args.expect}", *launch], inputs, (
        f"PASS RB112 HIVE ITEM TOOLTIPS {args.expect} {args.locale}")


def main():
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("run_dir", type=Path, help="unused external profile directory")
    common.add_argument("--locale", required=True, choices=("en_us", "zh_cn"))
    common.add_argument("--desktop", type=Path, required=True, help="verified private-desktop.py (never switches desktops)")
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest="platform", required=True)
    ref = modes.add_parser("reference", parents=[common])
    ref.add_argument("--baseline26", type=Path, required=True, help="staged fixed 26.3 baseline, read-only")
    ref.add_argument("--java25", type=Path, default=Path("D:/java25"))
    port = modes.add_parser("forge", parents=[common])
    for flag in ("forge-spec", "template-cache", "private-cache", "port-jar", "ffd-jar", "jei-jar", "probe-jar"):
        port.add_argument("--" + flag, type=Path, required=True)
    port.add_argument("--expect", choices=("baseline", "parity"), required=True)
    args = parser.parse_args()
    require(os.name == "nt" and args.desktop.is_file(), "Windows and the verified private desktop launcher are required")
    root = args.run_dir.resolve()
    require(not root.is_relative_to(HERE.parent.parent), "Use scratch space outside the checkout")
    root.mkdir()  # Refuse existing profiles.
    game, home, tmp = (root / name for name in ("game", "java-home", "tmp"))
    for path in (game / "mods", home, tmp):
        path.mkdir(parents=True)
    (game / ".rb-hive-tooltip-fixture").touch()
    options = "version:5023\nonboardAccessibility:false\n" if args.platform == "reference" else "noRealms:true\n"
    (game / "options.txt").write_text(options + f"lang:{args.locale}\npauseOnLostFocus:false\nfullscreen:false\n", encoding="utf-8")
    env = {key: value for key, value in os.environ.items()
           if key.upper() not in {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"}}
    exe, launch, inputs, sentinel = reference(args, root, game, env) if args.platform == "reference" else forge(args, game)
    spec = root / "launch.json"
    write_json(spec, {"executable": str(exe), "cwd": str(game), "environment": {"TEMP": str(tmp), "TMP": str(tmp)},
                      "args": [f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", f"-Drb.hiveTooltipSmoke.locale={args.locale}",
                               "-Dfile.encoding=UTF-8", *OFFLINE, *launch]})
    write_json(root / "inputs.json", inputs)
    print(f"Private client only: {root}", flush=True)
    with (root / "desktop.log").open("wb") as out:
        code = subprocess.run([sys.executable, "-B", str(args.desktop.resolve()), str(spec), str(root / "client.log")],
                              env=env, stdout=out, stderr=subprocess.STDOUT).returncode
    result = game / "hive-tooltip-result.txt"
    lines = result.read_text(encoding="utf-8").splitlines() if result.is_file() else []
    clean = not list(root.rglob("eula.txt")) and not list((game / "crash-reports").glob("*.txt"))
    saves = game / "saves"
    if args.platform == "reference":
        save_ok = (saves / "rb26-hive-tooltip/level.dat").is_file()
    else:
        # 1.12.2 can create the empty saves directory at the title screen.
        save_ok = not saves.exists() or (saves.is_dir() and not any(saves.iterdir()))
    ok = code == 0 and bool(lines) and lines[-1] == sentinel and clean and save_ok
    write_json(root / "receipt.json", {"status": "PASS" if ok else "FAIL", "exitCode": code, "sentinel": sentinel,
                                       "noEulaOrCrash": clean, "expectedWorldState": save_ok, "inputs": inputs, "observed": lines})
    print(f"{sentinel if ok else 'FAIL'}: {root / 'receipt.json'}", flush=True)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
