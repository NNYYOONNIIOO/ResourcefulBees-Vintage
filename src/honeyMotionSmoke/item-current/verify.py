"""Offline dropped-item current comparison using cached Forge/FFD bytes (no Gradle or game launcher)."""

import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
VALIDATION = REPO.parent.parent / "work" / "forge-validation"
FORGE_MAPPED = "1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12"
FFD_ARTIFACT = "farmers-future-delight-1637097"
FFD_FILE = "9983436"
FFD_MAPPED = FFD_FILE + "_mapped_snapshot_20171003-1.12"
FFD_SHA = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76"
MODERN_SHA = "a362163eec5d1612d520772bc16e5b39c09e3b234fdc045f56bf544284ee8ae6"
BEFORE = "93ae0ce29d7bba2a1fae022fe7ad472f06fe9571"
PACKAGE = "com/teamresourceful/resourcefulbees/honey"
HOOK = f"src/main/java/{PACKAGE}/HoneyCurrentHooks.java"
TEST = f"src/test/java/{PACKAGE}/HoneyItemCurrentTest.java"
TEST_CLASS = f"{PACKAGE}.HoneyItemCurrentTest".replace("/", ".")
DEPS = (
    "com.google.code.findbugs:jsr305:3.0.2", "com.google.guava:guava:21.0",
    "it.unimi.dsi:fastutil:7.1.0", "com.google.code.gson:gson:2.8.0", "com.mojang:authlib:1.5.25",
    "commons-io:commons-io:2.5", "org.apache.commons:commons-lang3:3.5",
    "io.netty:netty-all:4.1.9.Final", "net.minecraft:launchwrapper:1.12",
    "org.ow2.asm:asm-debug-all:5.2", "org.apache.logging.log4j:log4j-api:2.15.0",
    "org.apache.logging.log4j:log4j-core:2.15.0", "net.sf.trove4j:trove4j:3.0.3",
    "junit:junit:4.13.2", "org.hamcrest:hamcrest-core:1.3",
)


def require(condition, problem):
    if not condition:
        raise SystemExit(problem)


def sha(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def command(args, cwd):
    args = [str(arg) for arg in args]
    result = subprocess.run(args, cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=90)
    output = result.stdout.decode("utf-8", errors="replace")
    require(result.returncode == 0, f"Failed ({result.returncode}): {args[0]} {args[-1]}\n{output}")
    return output


def dependency(cache, coordinate):
    group, artifact, version = coordinate.split(":")
    entries = sorted((cache / "modules-2/files-2.1" / group / artifact / version).glob(f"*/{artifact}-{version}.jar"))
    require(len(entries) == 1, f"Expected one cached {coordinate} in {cache}")
    return entries[0]


def traces(stdout):
    rows = {}
    for line in stdout.splitlines():
        if line.startswith("trace "):
            _, tick, *values = line.split()
            key = int(tick)
            require(key not in rows and len(values) == 5, f"Bad trace line: {line}")
            rows[key] = tuple(map(float, values))
    require(set(rows) == set(range(1, 15)), "Missing deterministic trajectory rows")
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path.home() / ".gradle/caches", help="read-only caches root")
    parser.add_argument("--jdk8", type=Path, default=os.getenv("JAVA_HOME"), help="JDK 8 home (defaults to JAVA_HOME or PATH)")
    parser.add_argument("--port-classes", type=Path, default=VALIDATION / "port-build/build/classes/java/main",
                        help="existing mapped RB class directory; the changed hook is freshly compiled")
    parser.add_argument("--ffd-jar", type=Path, default=VALIDATION / "inputs/maven/curse/maven" / FFD_ARTIFACT
                        / FFD_FILE / f"{FFD_ARTIFACT}-{FFD_FILE}.jar", help="original FFD 1.7.1 (9983436)")
    parser.add_argument("--modern-jar", type=Path, default=VALIDATION / "bee-water-travel/minecraft-26.3.jar",
                        help="the extracted fixed, unmodified 26.3 server JAR, disassembly only")
    args = parser.parse_args()
    cache = args.cache.resolve(strict=True)
    mapped = cache / "forge_gradle/minecraft_user_repo/net/minecraftforge/forge" / FORGE_MAPPED / f"forge-{FORGE_MAPPED}.jar"
    ffd_mapped = cache / "forge_gradle/deobf_dependencies/curse/maven" / FFD_ARTIFACT / FFD_MAPPED / f"{FFD_ARTIFACT}-{FFD_MAPPED}.jar"
    port = args.port_classes.resolve(strict=True)
    assets = cache / "forge_gradle/minecraft_repo/versions/1.12.2/client-extra.jar"
    for path in (mapped, ffd_mapped, assets, port / PACKAGE / "BlockHoneyLiquid.class"):
        require(path.is_file(), f"Missing cached mapped input: {path}")
    ffd = args.ffd_jar.resolve(strict=True)
    modern = args.modern_jar.resolve(strict=True)
    require(sha(ffd) == FFD_SHA, "Expected the official original FFD 1.7.1 / 9983436 JAR")
    with ZipFile(ffd_mapped) as jar:
        mods = json.loads(jar.read("mcmod.info"))
    require(any(mod.get("modid") == "farmers_future_delight" and mod.get("version") == "1.7.1" for mod in mods),
            "Expected the mapped FFD 1.7.1 JAR")
    require(sha(modern) == MODERN_SHA, "Expected the fixed extracted Minecraft 26.3 server JAR")
    cp = os.pathsep.join(str(p) for p in (mapped, ffd_mapped, assets, port, *(dependency(cache, d) for d in DEPS)))
    jdk = args.jdk8.resolve(strict=True) if args.jdk8 else None
    exe = ".exe" if os.name == "nt" else ""
    javac, java, javap = (jdk / "bin" / (name + exe) if jdk else name for name in ("javac", "java", "javap"))
    require("javac 1.8." in command([javac, "-version"], HERE), "Use --jdk8 to select a JDK 8")

    # Confirm the disassembled coordinate rules against the actual cached engine inputs.
    legacy_flow = command([javap, "-classpath", mapped, "-p", "-c", "net.minecraftforge.fluids.BlockFluidBase"], HERE)
    modern_flow = command([javap, "-classpath", modern, "-p", "-c", "net.minecraft.world.level.material.FlowingFluid"], HERE)
    require("Method getEffectiveQuanta:" in legacy_flow and "Method hasVerticalFlow:" in legacy_flow,
            "Forge's fed-neighbor rule was not found")
    modern_flow = modern_flow.split(" getFlow(", 1)[1].split(" affectsFlow(", 1)[0]
    require(modern_flow.count("FluidState.getOwnHeight:") >= 3, "26.3's own-height gradient rule was not found")
    ffd_raw = command([javap, "-classpath", ffd, "-p", "-c", "xy177.farmersfuturedelight.core.FFDHeightTransformer"], HERE)
    require(all(f"String {anchor}" in ffd_raw for anchor in ("itemWaterBuoyancy", "modifyWaterloggedAcceleration",
                                                            "isEntityInsideWaterloggedMaterial")),
            "FFD's item and native liquid calls were not found")

    scratch = Path(tempfile.mkdtemp(prefix="verify-", dir=HERE)).resolve(strict=True)
    require(scratch.parent == HERE and scratch.name.startswith("verify-"), "Refusing scratch outside evidence directory")
    try:
        before = scratch / "before"
        after = scratch / "after"
        before.mkdir()
        after.mkdir()
        source = scratch / "HoneyCurrentHooks.java"
        source.write_bytes(subprocess.check_output(["git", "show", f"{BEFORE}:{HOOK}"], cwd=REPO))
        command([javac, "-proc:none", "-cp", cp, "-d", before, source], scratch)
        command([javac, "-proc:none", "-cp", cp, "-d", after, REPO / HOOK, REPO / TEST], scratch)

        def run(classpath, *args):
            return command([java, "-Djava.awt.headless=true", f"-Djava.io.tmpdir={scratch}",
                            "-cp", os.pathsep.join(map(str, (*classpath, cp))), *args], scratch)

        unit = run([after], "org.junit.runner.JUnitCore", TEST_CLASS)
        require("OK (4 tests)" in unit, unit)
        old = traces(run([before, after], TEST_CLASS))
        new = traces(run([after], TEST_CLASS))
        # The old archived flat-stream sample is a calibration, not a later-tick GameTest receipt.
        require(math.isclose(new[1][2], .031185000204, rel_tol=0, abs_tol=2e-9)
                and math.isclose(new[1][3], .016084195316, rel_tol=0, abs_tol=2e-9), "Failed first-tick calibration")
        require(all(old[tick] == new[tick] for tick in range(1, 11)), "The pre-transition ticks differ")
        require(old[11][:3] == new[11][:3] and math.isclose(new[11][3] - old[11][3], .0115, rel_tol=0, abs_tol=2e-12),
                "Missing exactly one restored post-move impulse on tick 11")
        require(new[14][0] - old[14][0] > .07, "Missing later horizontal drift")
        require(all(old[tick][i] == new[tick][i] for tick in old for i in (1, 4)), "The vertical trace changed")

        print(f"Forge mapped SHA-256: {sha(mapped)}")
        print(f"FFD 1.7.1 raw SHA-256: {FFD_SHA}")
        print(f"FFD 1.7.1 mapped SHA-256: {sha(ffd_mapped)}")
        print(f"26.3 engine SHA-256 (disassembly only): {MODERN_SHA}")
        print("PASS four offline Java tests, including native water/lava and FFD contained water")
        print("tick old_dx         new_dx         old_end_vx     new_end_vx     old_x          new_x")
        for tick in (1, 10, 11, 12, 14):
            print(f"{tick:>4} " + " ".join(f"{row[i]:.12f}" for i in (2, 3, 0) for row in (old[tick], new[tick])))
        print("PASS 14 reference-arithmetic ticks; first difference at tick 11; vertical values identical")
    finally:
        # Verify the absolute removal target is still the unique child created above.
        if scratch.resolve() == scratch and scratch.parent == HERE and scratch.name.startswith("verify-"):
            shutil.rmtree(scratch)


if __name__ == "__main__":
    main()
