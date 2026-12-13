"""Run the fixed 26.3 release JAR in a private, headless NeoForge GameTest profile."""
import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
NEO = "26.3.0.46-beta"
RB = "resourcefulbees-2.0.1-alpha.1.jar"
PINS = (
    (f"source/build/moddev/artifacts/minecraft-patched-{NEO}.jar", "f54f851487025489c782acf64dacc36cfee5cc6b65276c1ba1e620ec50d5cd2c"),
    (f"private-maven/net/neoforged/neoforge/{NEO}/neoforge-{NEO}-universal.jar", "eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b"),
    ("source/build/libs/" + RB, "c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7"),
)
SENTINEL = "PASS RB26 HIVE BREAK"
NON_PLAYER_SENTINEL = SENTINEL + " NON-PLAYER BOUNDARY"


def need(ok, message):
    if not ok:
        raise ValueError(message)


def sha(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def classpath(path, entries):
    path.write_text('-classpath\n"' + ';'.join(p.as_posix() for p in entries) + '"\n', encoding="utf-8")


def run(args, cwd, log, env, timeout):
    with log.open("wb") as out:
        return subprocess.run(list(map(str, args)), cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                              stdout=out, stderr=subprocess.STDOUT, timeout=timeout,
                              creationflags=subprocess.CREATE_NO_WINDOW).returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline26", type=Path, help="fixed, staged baseline (read-only)")
    parser.add_argument("run_dir", type=Path, help="new directory outside the baseline and Git checkout")
    parser.add_argument("--java25", type=Path, default=Path("D:/java25"))
    args = parser.parse_args()
    base, root = args.baseline26.resolve(), args.run_dir.resolve()
    need(os.name == "nt", "This runner expects the staged Windows classpath")
    need(not root.is_relative_to(base) and not any((p / ".git").exists() for p in (root, *root.parents)),
         "Use a fresh directory outside all source checkouts and the baseline")
    root.mkdir()
    game, home, tmp = (root / p for p in ("game", "home", "tmp"))
    for p in (game / "mods", game / "config", home, tmp):
        p.mkdir(parents=True)
    (game / ".rb26-hive-break-probe").touch()
    (game / "config/resourceful-config-web.json").write_text('{"enabled":false,"validator":{"type":"false"}}\n', encoding="utf-8")
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"}}
    env.update(TMP=str(tmp), TEMP=str(tmp), USERPROFILE=str(home), APPDATA=str(home), LOCALAPPDATA=str(home))

    inputs = {str(base / path): digest for path, digest in PINS}
    need(all(sha(Path(p)) == h for p, h in inputs.items()), "Fixed input SHA-256 mismatch")
    mc, neo, rb = map(Path, inputs)
    loaded = game / "mods" / RB
    shutil.copyfile(rb, loaded)
    need(sha(rb) == sha(loaded), "Staged original JAR changed")
    inputs[str(loaded)] = inputs[str(rb)]
    md = base / "source/build/moddev"
    flag, cp = (md / "clientRunClasspath.txt").read_text(encoding="utf-8-sig").splitlines()
    entries = [Path(p) for p in cp.strip('"').replace('\\\\', '\\').split(';')]
    split = [md.parent / "classes/java/main", md.parent / "resources/main"]
    need(flag == "-classpath" and all(p in entries for p in [mc, neo, *split]), "Unexpected ModDev classpath")
    runtime = [p for p in entries if p not in split]
    need(all(p.is_file() and p.resolve().is_relative_to(base) for p in runtime) and rb not in runtime,
         "Only staged JARs may be on the classpath; RB must load from mods/")

    # MDG PathUtils looks above the installed mod file for bee/honey definitions in dev mode.
    # Mirror only those packaged definitions. Enchantment, recipe, tag and class bytes load from the JAR.
    with ZipFile(rb) as jar:
        prefixes = tuple("data/resourcefulbees/" + p + "/" for p in ("defaults", "dev", "supporter"))
        data = root / "resources/main"
        for prefix in prefixes:
            for subdir in ("bees", "honey"):
                (data / prefix / subdir).mkdir(parents=True, exist_ok=True)
        for name in jar.namelist():
            if name.startswith(prefixes) and name.endswith(".json"):
                target = data / name
                need(target.resolve().is_relative_to(data), "Unsafe packaged data path")
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(jar.read(name))
        lang = json.loads(jar.read("assets/resourcefulbees/lang/en_us.json"))
        write_json(root / "packaged-enchantment.json", {"definition": json.loads(jar.read("data/resourcefulbees/enchantment/hive_break.json")),
                   "en_us": {key: value for key, value in lang.items() if key.startswith("enchantment.resourcefulbees.hive_break")}})

    compile_args = root / "compile-classpath.txt"
    classpath(compile_args, [*runtime, rb])
    fixture = HERE / "java/local/rb26/hivebreak"
    launcher, probe = (root / name for name in ("launcher-classes", "probe-classes"))
    javac, java = (args.java25.resolve() / "bin" / name for name in ("javac.exe", "java.exe"))
    for dest, source in [(launcher, "HeadlessLaunch.java"), (probe, "HiveBreakReference.java")]:
        dest.mkdir()
        log = root / ("compile-" + dest.name + ".log")
        need(run([javac, "@" + str(compile_args), "--release", "25", "-proc:none", "-encoding", "UTF-8",
                  "-d", dest, fixture / source], root, log, env, 45) == 0, f"Compile failed: {log}")
    helper = game / "mods/rb26-hive-break-probe.jar"
    with ZipFile(helper, "w", compression=ZIP_DEFLATED) as jar:
        jar.write(HERE / "neoforge.mods.toml", "META-INF/neoforge.mods.toml")
        for p in sorted(probe.rglob("*.class")):
            jar.write(p, p.relative_to(probe).as_posix())
    inputs[str(helper)] = sha(helper)
    cp = root / "runtime-classpath.txt"
    classpath(cp, [launcher, *runtime])
    vm = root / "vm.txt"
    vm.write_text("\n".join(line for line in (md / "clientRunVmArgs.txt").read_text(encoding="utf-8-sig").splitlines()
                            if not line.startswith(("-Dneoforge.enable", "-Dforge.logging.markers="))) + "\n", encoding="utf-8")
    cmd = [java, "@" + str(cp), "@" + str(vm), "-Djava.awt.headless=true", "-Dneoforge.enableGameTest=true",
           f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=1",
           "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1", "-XX:ActiveProcessorCount=6", "-Xmx2G",
           "local.rb26.hivebreak.HeadlessLaunch", "--gameDir", game]
    write_json(root / "launch.json", list(map(str, cmd)))
    write_json(root / "inputs.json", inputs)
    rc = run(cmd, game, root / "game.log", env, 150)
    evidence = game / "hive-break-result.txt"
    lines = evidence.read_text(encoding="utf-8").splitlines() if evidence.is_file() else []
    clean = not any(p.name.lower() in {"eula.txt", "server.properties"} for p in root.rglob("*"))
    log = (root / "game.log").read_text(encoding="utf-8", errors="replace")
    ok = (rc == 0 and lines[-1:] == [SENTINEL] and NON_PLAYER_SENTINEL in lines
          and "All 1 required tests passed" in log and clean)
    write_json(root / "receipt.json", {"status": "PASS" if ok else "FAIL", "exitCode": rc,
                                        "noServerSettingsOrEula": clean, "inputs": inputs, "observed": lines})
    print(f"{SENTINEL if ok else 'FAIL'}: {root / 'receipt.json'}", flush=True)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
