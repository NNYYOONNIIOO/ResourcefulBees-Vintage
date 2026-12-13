"""Run the Hive Break probe against reobfuscated release JARs on a private Windows desktop."""
import argparse
from collections import Counter
from hashlib import file_digest
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
from uuid import uuid4
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(HERE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
SENTINEL = "PASS RB112 HIVE BREAK RELEASE"
NON_PLAYER_SENTINEL = "PASS RB112 HIVE BREAK NON-PLAYER BOUNDARY"
POOL_SENTINEL = "PASS RB112 HIVE BREAK POOLS"
MATRIX = "hive-break-pools.tsv"


def need(ok, message):
    if not ok:
        raise ValueError(message)


def sha(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def pool_rows(path):
    rows = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        source, seed, hit, rng, nbt = line.split("\t", 4)
        key = source, int(seed)
        need(key not in rows and hit in {"0", "1"}, f"Bad pool row: {key}")
        rows[key] = (hit, int(rng), nbt)
    return rows


def compare_pools(baseline, matrix, inputs):
    receipt = json.loads((baseline / "receipt.json").read_text(encoding="utf-8"))
    need(receipt["status"] == "PASS" and receipt["poolMode"] == "legacy"
         and f"{POOL_SENTINEL} BASELINE" in receipt["observed"], "Expected a successful legacy baseline")
    baseline_matrix = baseline / "game" / MATRIX
    need(receipt["poolMatrixSha256"] == sha(baseline_matrix), "Baseline pool matrix changed")
    before = {Path(v["loadedCopy"]).name: v["sha256"] for v in receipt["inputs"].values()}
    after = {Path(v["loadedCopy"]).name: v["sha256"] for v in inputs.values()}
    need(before.keys() == after.keys() and all(before[name] == after[name] for name in before if name != "resourcefulbees-port.jar")
         and before["resourcefulbees-port.jar"] != after["resourcefulbees-port.jar"], "Expected identical probe/mod inputs except the port JAR")
    old, new = pool_rows(baseline_matrix), pool_rows(matrix)
    need(old and old.keys() == new.keys(), "Pool draw coverage differs")
    identical, replaced = Counter(), Counter()
    for key in old:
        source, _ = key
        if source != "explicit-hive-break" and old[key][0] == "1":
            need(new[key][0] == "0", f"Random Hive Break still present: {key}")
            replaced[source] += 1
        else:
            need(old[key] == new[key], f"Output NBT or next RNG value changed: {key}")
            identical[source] += 1
    need(replaced.keys() == {"implicit-book", "implicit-pickaxe", "dungeon", "ancient-city", "legacy-librarian"},
         "Expected leaks in each baseline source")
    return {"sentinel": "PASS RB112 HIVE BREAK POOL COMPARISON", "baseline": str(baseline.resolve()),
            "identicalNbtAndNextRng": dict(identical), "implicitHiveBreakRemoved": dict(replaced)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_dir", type=Path, help="unused directory outside any source checkout")
    for name in ("desktop", "forge-spec", "template-cache", "private-cache", "port-jar", "ffd-jar", "jei-jar", "probe-jar"):
        parser.add_argument("--" + name, required=True, type=Path)
    pool_mode = parser.add_mutually_exclusive_group()
    pool_mode.add_argument("--legacy-pools", action="store_true", help="expect and record leaks from the original 1aad5b7 release")
    pool_mode.add_argument("--compare-pools-with", type=Path, help="compare corrected draws to this passed legacy run directory")
    args = parser.parse_args()
    root, launcher = args.run_dir.resolve(), args.desktop.resolve()
    need(os.name == "nt" and launcher.is_file(), "Use the verified private-desktop.py on Windows")
    need(not any((p / ".git").exists() for p in (root, *root.parents)), "Use scratch outside Git checkouts")
    old, cache = args.template_cache.resolve(), args.private_cache.resolve()
    need(old != cache, "Supply an independent Forge cache copy")
    settings = json.loads(args.forge_spec.read_text(encoding="utf-8-sig"))
    retained = ("-Xmx", "-Dforge.logging.console.level=")
    game_args = settings["args"]
    start = game_args.index("-cp")
    args_prefix = [field for field in game_args[:start] if field.startswith(retained)]
    launch = [field.replace(str(old), str(cache)) for field in game_args[start:]]
    classpath = [Path(p) for p in launch[1].split(";")]
    need(all(p.is_file() and p.resolve().is_relative_to(cache) for p in classpath), "Invalid non-release Forge classpath")
    need(any(p.name == "forge-1.12.2-14.23.5.2859-universal.jar" for p in classpath)
         and launch[2] == "net.minecraft.launchwrapper.Launch" and launch[launch.index("--tweakClass") + 1]
         == "net.minecraftforge.fml.common.launcher.FMLTweaker", "Wrong Forge client")
    native_prefixes = ("-Djava.library.path=", "-Dorg.lwjgl.librarypath=", "-Dnet.java.games.input.librarypath=")
    natives = {Path(field.split("=", 1)[1]).resolve() for field in game_args[:start] if field.startswith(native_prefixes)}
    need(len(natives) == 1 and next(iter(natives)).is_dir(), "No common native directory in the approved template")

    root.mkdir()
    game, home, tmp = (root / p for p in ("game", "home", "tmp"))
    for p in (game / "mods", home, tmp):
        p.mkdir(parents=True)
    shutil.copytree(next(iter(natives)), root / "natives")
    (game / ".rb112-hive-break-probe").touch()
    (game / "options.txt").write_text("lang:en_us\npauseOnLostFocus:false\nfullscreen:false\nnoRealms:true\n", encoding="utf-8")
    override = {"--gameDir": str(game), "--username": "RBHiveBreak", "--uuid": uuid4().hex, "--accessToken": "0", "--userType": "legacy"}
    need(all(launch.count(flag) == 1 for flag in override), "Expected anonymous launch template fields")
    for flag, value in override.items():
        launch[launch.index(flag) + 1] = value
    # Refuse unrecognized application arguments rather than inheriting credentials from a launcher.
    known = set(override) | {"--version", "--assetsDir", "--assetIndex", "--tweakClass", "--versionType"}
    need(set(launch[3::2]) == known and len(launch) == 3 + 2 * len(known), "Unexpected app arguments in launch template")
    assets = Path(launch[launch.index("--assetsDir") + 1])
    need(assets.is_dir() and assets.resolve().is_relative_to(cache), "Use private cached assets")

    inputs = {}
    files = [("resourcefulbees-port.jar", args.port_jar, None), (SETUP["FFD_FILE"], args.ffd_jar, SETUP["FFD_SHA256"]),
             (args.jei_jar.name, args.jei_jar, None), ("rb-hive-break-probe.jar", args.probe_jar, None)]
    for name, src, expected in files:
        src, dest = src.resolve(), game / "mods" / name
        digest = sha(src)
        need(expected is None or digest == expected, f"Wrong pinned input {src}: {digest}")
        if name == SETUP["FFD_FILE"]:
            SETUP["stage"](src, dest.parent, name, reuse_input=True)
        else:
            shutil.copyfile(src, dest)
        need(sha(dest) == digest, f"Copy mismatch: {dest}")
        inputs[str(src)] = {"loadedCopy": str(dest), "sha256": digest}
    with ZipFile(args.port_jar) as production, ZipFile(args.probe_jar) as probe:
        need(not any("/smoke/hivebreak/" in item for item in production.namelist())
             and any(item.endswith("/HiveBreakEnchantment.class") for item in production.namelist())
             and any(item.endswith("/HiveBreakProbe.class") for item in probe.namelist()), "Unexpected production/probe archive contents")

    spec = root / "launch.json"
    write_json(spec, {"executable": settings["executable"], "cwd": str(game), "environment": {"TMP": str(tmp), "TEMP": str(tmp)},
                      "args": [f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", "-Drb.hiveBreakSmoke=true",
                               f"-Drb.hiveBreakLegacyPools={str(args.legacy_pools).lower()}",
                               "-Dfile.encoding=UTF-8", "-Djava.net.useSystemProxies=false", "-Dhttp.proxyHost=127.0.0.1",
                               "-Dhttp.proxyPort=1", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1",
                               *args_prefix, *(prefix + str(root / "natives") for prefix in native_prefixes), *launch]})
    write_json(root / "inputs.json", inputs)
    env = {key: value for key, value in os.environ.items() if key.upper() not in
           {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"}}
    with (root / "desktop.log").open("wb") as out:
        rc = subprocess.run([sys.executable, "-B", str(launcher), str(spec), str(root / "client.log")], env=env,
                            stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT).returncode
    evidence = game / "hive-break-result.txt"
    lines = evidence.read_text(encoding="utf-8").splitlines() if evidence.is_file() else []
    log = (root / "client.log").read_text(encoding="utf-8", errors="replace") if (root / "client.log").is_file() else ""
    clean = not any(p.name.lower() in {"eula.txt", "server.properties"} for p in root.rglob("*")) and not list((game / "crash-reports").glob("*.txt"))
    world_saved = (game / "saves/rb112-hive-break/level.dat").is_file() and "Stopping server" in log
    matrix = game / MATRIX
    pool_sentinel = POOL_SENTINEL + (" BASELINE" if args.legacy_pools else " FIXED")
    ok = (rc == 0 and lines[-1:] == [SENTINEL] and NON_PLAYER_SENTINEL in lines and pool_sentinel in lines and matrix.is_file()
          and clean and world_saved and "FAIL RB112 HIVE BREAK RELEASE" not in log)
    comparison = None
    if ok and args.compare_pools_with:
        try:
            comparison = compare_pools(args.compare_pools_with, matrix, inputs)
            print(comparison["sentinel"], flush=True)
        except (OSError, ValueError, KeyError) as ex:
            comparison = {"error": str(ex)}
            print(f"FAIL pool comparison: {ex}", flush=True)
            ok = False
    write_json(root / "receipt.json", {"status": "PASS" if ok else "FAIL", "exitCode": rc, "inputs": inputs,
                                        "cleanProfile": clean, "integratedWorldSaved": world_saved, "observed": lines,
                                        "poolMode": "legacy" if args.legacy_pools else "fixed",
                                        "poolMatrixSha256": sha(matrix) if matrix.is_file() else None, "poolComparison": comparison})
    print(f"{SENTINEL if ok else 'FAIL'}: {root / 'receipt.json'}", flush=True)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
