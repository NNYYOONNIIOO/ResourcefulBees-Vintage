"""Read-only cached inputs; compile just the Controller focus code in a bounded scratch directory."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

REPO = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent
PACKAGE = Path("com/teamresourceful/resourcefulbees/client")
GUI = REPO / "src/main/java" / PACKAGE / "GuiColonyController.java"
TEST = REPO / "src/test/java" / PACKAGE / "ColonyControllerTabFocusTest.java"
BASELINE = "5b308d2d3557bd1765663c5b68898f676893cdca"
MAPPING = "mapped_snapshot_20171003-1.12"
MODULES = """
    junit/junit/4.13.2 org.hamcrest/hamcrest-core/1.3 com.google.code.findbugs/jsr305/3.0.2
    org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209 org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209
    com.google.guava/guava/21.0 com.google.code.gson/gson/2.8.0 com.mojang/authlib/1.5.25
    io.netty/netty-all/4.1.9.Final it.unimi.dsi/fastutil/7.1.0
    commons-io/commons-io/2.5 org.apache.commons/commons-lang3/3.5 commons-codec/commons-codec/1.10
    org.apache.logging.log4j/log4j-api/2.15.0 org.apache.logging.log4j/log4j-core/2.15.0
    org.ow2.asm/asm-debug-all/5.2 net.minecraft/launchwrapper/1.12 net.sf.trove4j/trove4j/3.0.3
    org.apache.maven/maven-artifact/3.5.3 java3d/vecmath/1.5.2 net.sf.jopt-simple/jopt-simple/5.0.3
""".split()


def verify_sha(path, expected):
    actual = hashlib.sha256(path.read_bytes()).hexdigest()
    if actual != expected:
        raise ValueError(f"Unexpected SHA-256 for {path}: {actual}")
    print(f"SHA256 {actual} {path.name}", flush=True)


def verify_modern(root, java25, scratch, run):
    rebuild = root / "colony-controller-ui/source-rebuild-26.3"
    manifest = json.loads((rebuild / "controller-client-ready.json").read_bytes())
    pins = {
        rebuild / "build/libs/resourcefulbees-2.0.1-alpha.1.jar":
            "c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7",
        rebuild / "build/moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar":
            "c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c",
        root / "inputs/olympus-neoforge-26.3-1.9.5.jar":
            "ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e",
    }
    for path, sha in pins.items():
        verify_sha(path, sha)
    # Use the fixed RB JAR, never rolling expanded classes or a different Olympus JAR.
    pinned_names = {p.name for p in pins}
    rest = [p for p in map(Path, manifest["classpath"]) if p.suffix == ".jar" and p.name not in pinned_names]
    cp = os.pathsep.join(map(str, [*pins, *rest]))
    out = scratch / "reference"
    out.mkdir()
    run(java25 / "javac.exe", f"-J-Djava.io.tmpdir={scratch}", "-J-XX:-UsePerfData", "-J-Duser.language=en",
        "-J-Duser.country=US", "-encoding", "UTF-8",
        "-proc:none", "-cp", cp, "-d", out, HERE / "ControllerTabFocusReference.java")
    output = run(java25 / "java.exe", f"-Djava.io.tmpdir={scratch}", "-XX:-UsePerfData", "-Djava.awt.headless=true",
                 "--sun-misc-unsafe-memory-access=allow", "-cp", f"{out}{os.pathsep}{cp}", "ControllerTabFocusReference")
    if output.count("CONTROLLER_TAB_FOCUS ") != 4:
        raise ValueError("Missing a fixed reference page result")


def verify_forge(root, cache, java8, scratch, run):
    deps = cache / "forge_gradle"
    forge = f"1.12.2-14.23.5.2859_{MAPPING}"
    ffd = deps / "deobf_dependencies/curse/maven/farmers-future-delight-1637097" / f"9983436_{MAPPING}"
    ffd /= f"farmers-future-delight-1637097-9983436_{MAPPING}.jar"
    verify_sha(ffd, "ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7")
    libs = [root / "port-build/build/classes/java/main", root / "port-build/build/resources/main",
            deps / "minecraft_user_repo/net/minecraftforge/forge" / forge / f"forge-{forge}.jar",
            ffd, deps / "minecraft_repo/versions/1.12.2/client-extra.jar"]
    for module in MODULES:
        jars = list((cache / "modules-2/files-2.1" / module).glob("*/*.jar"))
        if len(jars) != 1:
            raise ValueError(f"Need exactly one cached JAR for {module}, found {jars}")
        libs.extend(jars)
    cp = os.pathsep.join(map(str, libs))

    def javac(source, out):
        out.mkdir()
        run(java8 / "javac.exe", f"-J-Djava.io.tmpdir={scratch}", "-J-XX:-UsePerfData", "-J-Duser.language=en",
            "-J-Duser.country=US", "-encoding", "UTF-8",
            "-proc:none", "-cp", cp, "-d", out, source)

    stock = scratch / GUI.name
    stock.write_bytes(subprocess.check_output(["git", "cat-file", "blob", BASELINE], cwd=REPO))
    junit = scratch / "junit"
    javac(TEST, junit)  # Run the exact same test bytecode against each GUI.
    for name, source in (("baseline", stock), ("candidate", GUI)):
        out = scratch / name
        javac(source, out)
        print(f"FORGE_MAPPED {name}", flush=True)
        output = run(java8 / "java.exe", f"-Djava.io.tmpdir={scratch}", f"-Dio.netty.native.workdir={scratch}",
                     "-XX:-UsePerfData", "-Djava.awt.headless=true", "-cp", os.pathsep.join(map(str, [out, junit, *libs])),
                     "org.junit.runner.JUnitCore", ".".join(PACKAGE.parts + (TEST.stem,)),
                     expected=1 if name == "baseline" else 0)
        if name == "baseline":
            if "page=0 step=1 expected:<1> but was:<0>" not in output or "Tests run: 3,  Failures: 1" not in output:
                raise ValueError("Baseline must fail at the missing right-arrow focus, and only there")
        elif "OK (3 tests)" not in output:
            raise ValueError("Incomplete candidate result")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--validation-root", type=Path, required=True)
    parser.add_argument("--gradle-home", type=Path, default=Path.home() / ".gradle")
    parser.add_argument("--java8-bin", type=Path, default=Path("D:/java8/bin"))
    parser.add_argument("--java25-bin", type=Path, default=Path("D:/java25/bin"))
    args = parser.parse_args()
    root = args.validation_root.resolve(strict=True)
    parent = (root / "tmp").resolve(strict=True)
    if parent.parent != root:
        raise ValueError("Use the validation root's own tmp directory")
    scratch = Path(tempfile.mkdtemp(prefix="rb-controller-tab-focus-", dir=parent)).resolve(strict=True)
    if scratch.parent != parent:
        raise ValueError("Scratch escaped the validation tmp directory")
    env = {k: v for k, v in os.environ.items()
           if k.upper() not in {"TEMP", "TMP", "CLASSPATH", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"}}
    env.update(TEMP=str(scratch), TMP=str(scratch))

    def run(*cmd, expected=0):
        result = subprocess.run(list(map(str, cmd)), cwd=scratch, env=env, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, encoding="utf-8", errors="replace")
        print(result.stdout, end="", flush=True)
        if result.returncode != expected:
            raise ValueError(f"{cmd[0]} exit {result.returncode}, expected {expected}")
        return result.stdout

    try:
        verify_modern(root, args.java25_bin.resolve(), scratch, run)
        verify_forge(root, args.gradle_home.resolve() / "caches", args.java8_bin.resolve(), scratch, run)
    finally:
        if scratch.resolve(strict=True) != scratch or scratch.parent != parent:
            raise ValueError("Refusing to clean a relocated scratch directory")
        shutil.rmtree(scratch)
    print("CONTROLLER_TAB_FOCUS_OFFLINE PASS")


if __name__ == "__main__":
    main()
