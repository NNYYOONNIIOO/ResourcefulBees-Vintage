#!/usr/bin/env python3
"""Verify the reobfuscated Bee Locator using just the preinstalled Forge and the original FFD JAR."""
import argparse
from csv import DictReader
from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from zipfile import BadZipFile, ZipFile

REPO = Path(__file__).resolve().parents[2]
SETUP = runpy.run_path(str(REPO / "src/smoke/fixtures/honey-boating/stage-release.py"))
FORGE = "forge-1.12.2-14.23.5.2859.jar"
SERVER = "minecraft_server.1.12.2.jar"
FFD = SETUP["FFD_FILE"]
TWEAKER = "com.teamresourceful.resourcefulbees.locator.launch.BeeLocatorTweaker"
SAVED_NETHER = (
    "unloaded_seed\t9963505\t-104,112,232\tminecraft:hell\tpending",
    "loaded_palette\t21\t-104,112,232\tminecraft:hell\tfarmers_future_delight:warped_forest",
    "bound_first_sample\tresourcefulbees:warped_fungus_bee\t-104,112,232\t"
    "farmers_future_delight:warped_forest\tminecraft:the_nether\t40\t3000",
    "PASS RB112 BEE LOCATOR SAVED NETHER",
)
PINS = {
    FORGE: "bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d",
    SERVER: "fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e",
    FFD: SETUP["FFD_SHA256"],
}


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def digest(path):
    return sha256(path.read_bytes()).hexdigest()


def report(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def verify_candidate_domains(path):
    modern = Path(__file__).with_name("reference") / "locator-domains.tsv"
    with modern.open(encoding="utf-8", newline="") as stream:
        expected = {(row["profile"], row["dimension"]): row["locator_bees"] for row in DictReader(stream, delimiter="\t")}
    with path.open(encoding="utf-8", newline="") as stream:
        results = list(DictReader(stream, delimiter="\t"))
    overworld, nether, end = "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"
    profiles = {(name, overworld): name for name in ("normal", "large_biomes", "amplified", "debug_all_block_states", "single_biome_surface")}
    profiles.update({("flat", dimension): "flat" for dimension in (overworld, nether, end)})
    generators = {"ffd_extended_legacy": "ChunkGeneratorExtended", "ffd_extended_modern": "ChunkGeneratorModern"}
    profiles.update({(name, overworld): "normal" for name in generators})
    keys = [(row["profile"], row["dimension"]) for row in results]
    require(len(keys) == len(set(keys)) and set(keys) == set(profiles) | {("fixed_ocean", overworld)}, "Incomplete candidate matrix")
    for row, (name, dim) in zip(results, keys):
        bees = "" if name == "fixed_ocean" else expected[(profiles[(name, dim)], dim)]
        require(row["locator_bees"] == bees, f"Candidate mismatch for {name}/{dim}: {row['locator_bees']} != {bees}")
        if name in generators:
            require(row["provider"] == "FFDModernBiomeProvider" and row["generator"] == generators[name],
                    f"Did not use the real FFD generator for {name}")
    return len(profiles), modern


def verify_package(port):
    prefix = "assets/resourcefulbees/"
    names = [prefix + path for path in ("models/item/bee_locator.json", "textures/item/bee_locator.png",
             "lang/en_us.lang", "lang/zh_cn.lang", "recipes/bee_locator.json", "recipes/crafting/bee_locator.json")]
    hashes = {}
    with ZipFile(port) as jar:
        classes = jar.namelist()
        require(not any(name.startswith("xy177/") or name.endswith(("BeeLocatorProbe.class", "BeeLocatorTweaker.class"))
                        for name in classes), "Release bundled FFD or the probe")
        manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8")
        require("FMLCorePluginContainsFMLMod: true" in manifest, "Not the production Forge package")
        item = jar.read("com/teamresourceful/resourcefulbees/locator/BeeLocatorItem.class")
        require(b"func_77659_a" in item, "Locator was not remapped to the release SRG methods")
        for i, name in enumerate(names):
            path = REPO / ("upstream/26.3/main" if i < 2 else "src/main/resources") / name
            packed = jar.read(name)
            require(packed == path.read_bytes(), f"Unexpected packaged resource: {name}")
            hashes[name] = sha256(packed).hexdigest()
        for locale, title in (("en_us", "Bee Locator"), ("zh_cn", "\u871c\u8702\u5b9a\u4f4d\u5668")):
            lang = jar.read(prefix + f"lang/{locale}.lang").decode("utf-8").splitlines()
            require("item.resourcefulbees.bee_locator.name=" + title in lang, f"Missing Locator title in {locale}")
    return hashes


def verify_saved_nether(profile):
    require(not any((profile / name).exists() for name in (
        "eula.txt", "server.properties", "bee-locator-result.txt", "bee-locator-candidates.tsv")),
        "Saved Nether mode ran an unexpected server or candidate matrix")
    lines = (profile / "bee-locator-saved-nether.txt").read_text(encoding="utf-8").splitlines()
    require(tuple(lines) == SAVED_NETHER, "Saved Nether sample, binding or cooldown differs: " + repr(lines))
    region = profile / "locator-world/DIM-1/region/r.-1.0.mca"
    size = region.stat().st_size
    require(size > 8192, "Anvil region contains no saved chunk")
    return {"observations": lines, "region_bytes": size}


def run_saved_nether(args):
    headless = runpy.run_path(str(REPO / "src/sculkSmoke/run-release.py"))
    slots = headless["SLOT"]
    scratch = args.scratch.resolve(strict=True)
    require(scratch.name == "run" and not any((p / ".git").exists() for p in (scratch, *scratch.parents)),
            "Use the existing external validation run directory")
    receipt = slots["receipt_directory"](scratch, None) / headless["receipt_name"](args.receipt_name)
    require(receipt.parent.is_dir() and not receipt.exists() and not receipt.is_symlink(),
            f"Use a fresh receipt name in the existing receipts directory: {receipt}")
    java, ffd, port, probe = (path.resolve(strict=True) for path in (args.java, args.ffd_jar, args.port_jar, args.probe_jar))
    classpath = headless["server_classpath"](args.gradle_home.resolve(strict=True), probe)
    require(digest(ffd) == PINS[FFD], "Use original FFD 1.7.1 (9983436)")
    with ZipFile(probe) as jar:
        jar.getinfo(TWEAKER.replace(".", "/") + ".class")
        item = jar.read("com/teamresourceful/resourcefulbees/locator/BeeLocatorProbe.class")
        require(b"resourcefulbees.locatorSmoke.savedNether" in item and b"func_186026_b" in item,
                "Build the saved Nether probe with reobfBeeLocatorProbeJar")
    assets = verify_package(port)
    hashes = {**PINS, "release": digest(port), "probe": digest(probe)}

    slot, identity = slots["reserve_runtime"](scratch)
    log = slot / "forge.log"
    state = {"launch_attempted": False, "child_exit_confirmed": False}
    proof = {"scope": "saved_nether_biome", "status": "FAIL", "jvm_exit": None, "sha256": hashes,
             "packaged_resources": assets}
    published = False
    try:
        try:
            profile, home, tmp = (slot / name for name in ("profile", "home", "tmp"))
            mods = profile / "mods"
            mods.mkdir(parents=True)
            home.mkdir()
            tmp.mkdir()
            release = SETUP["stage"](port, mods, "resourcefulbees-port.jar")
            actual_ffd = SETUP["stage"](ffd, mods, FFD, reuse_input=True)
            require(digest(release) == hashes["release"] and digest(actual_ffd) == hashes[FFD], "Staged mod JARs differ")
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {"JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home), HOME=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            cmd = [str(java), "-Xmx1500m", "-XX:-UsePerfData", "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8",
                   "-Dfml.noVersionCheck=true", "-Djava.net.useSystemProxies=false", "-Dhttp.proxyHost=127.0.0.1",
                   "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=9", f"-Duser.home={home}",
                   f"-Djava.io.tmpdir={tmp}", "-Dresourcefulbees.locatorSmoke.release=true",
                   "-Dresourcefulbees.locatorSmoke.savedNether=true", "-cp", os.pathsep.join(map(str, classpath)),
                   "net.minecraft.launchwrapper.Launch", "--tweakClass", TWEAKER, "--gameDir", str(profile)]
            proof["command"] = cmd
            proof["jvm_exit"] = headless["launch"](java, cmd, profile, env, log, state)
            require(state["child_exit_confirmed"] and proof["jvm_exit"] == 0,
                    f"Locator JVM failed or exit is unconfirmed ({proof['jvm_exit']})")
            require({p.name for p in mods.iterdir()} == {release.name, actual_ffd.name}, "Unexpected mods in the slot")
            require(digest(release) == hashes["release"] and digest(actual_ffd) == hashes[FFD]
                    and digest(probe) == hashes["probe"], "Runtime JARs changed during the run")
            proof.update(verify_saved_nether(profile), status="PASS")
        except (OSError, ValueError, RuntimeError, BadZipFile, subprocess.TimeoutExpired, KeyboardInterrupt) as error:
            proof["error"] = f"{type(error).__name__}: {error}"
        proof.update(state, log_tail=slots["log_tail"](log, 12000))
        headless["publish_receipt"](slot, receipt, proof)
        published = True
    finally:
        if published and (not state["launch_attempted"] or state["child_exit_confirmed"]):
            slots["discard_runtime"](scratch, slot, identity)
        else:
            print(f"Retained unpublished diagnostics or unconfirmed JVM at {slot}", flush=True)
    print(f"{proof['status']}: {receipt}", flush=True)
    return 0 if proof["status"] == "PASS" else 1


def run_candidate_release(args):
    root = args.scratch.resolve()
    require(not root.exists() and not any((p / ".git").exists() for p in root.parents), "Use a new scratch outside Git")
    forge, server = ((args.forge_install / name).resolve(strict=True) for name in (FORGE, SERVER))
    java, ffd, port, probe = (path.resolve(strict=True) for path in (args.java, args.ffd_jar, args.port_jar, args.probe_jar))
    for name, path in ((FORGE, forge), (SERVER, server), (FFD, ffd)):
        require(digest(path) == PINS[name], f"Wrong pinned input: {path}")
    with ZipFile(forge) as jar:
        manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "")
    libs = next(line.split(": ", 1)[1].split() for line in manifest.splitlines() if line.startswith("Class-Path: "))
    require(all((forge.parent / lib).is_file() for lib in libs), "Incomplete read-only Forge install")
    with ZipFile(probe) as jar:
        require(TWEAKER.replace(".", "/") + ".class" in jar.namelist(), "Missing reobfuscated probe")
    assets = verify_package(port)

    profile, home, tmp = (root / p for p in ("profile", "home", "tmp"))
    mods = profile / "mods"
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    release = mods / "resourcefulbees-port.jar"
    actual_ffd = mods / FFD
    shutil.copyfile(port, release)
    SETUP["stage"](ffd, mods, FFD, reuse_input=True)
    hashes = {**PINS, release.name: digest(release), probe.name: digest(probe)}
    require(hashes[release.name] == digest(port) and digest(actual_ffd) == PINS[FFD], "Staged mod bytes differ")

    cmd = [str(java), "-Xmx1500m", "-Djava.awt.headless=true", "-Djava.net.useSystemProxies=false",
           "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=9",
           f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", "-Dresourcefulbees.locatorSmoke.release=true",
           "-cp", os.pathsep.join(map(str, (forge, probe))), "net.minecraft.launchwrapper.Launch",
           "--tweakClass", TWEAKER, "--gameDir", str(profile)]
    report(root / "launch.json", {"command": cmd, "sha256": hashes, "packaged_resources": assets})
    env = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH")}
    env.update(TMP=str(tmp), TEMP=str(tmp), USERPROFILE=str(home), APPDATA=str(home), LOCALAPPDATA=str(home))
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    version = subprocess.run([str(java), "-version"], env=env, capture_output=True, timeout=20, creationflags=flags)
    require(version.returncode == 0 and b'version "1.8.' in version.stderr, "Use Java 8")
    log = root / "game.log"
    with log.open("wb") as output:
        run = subprocess.run(cmd, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT,
                             creationflags=flags, timeout=150)
    evidence = profile / "bee-locator-result.txt"
    forbidden = any(p.name.lower() in {"eula.txt", "server.properties"} for p in profile.rglob("*"))
    require(run.returncode == 0 and not forbidden and evidence.is_file(), f"Release probe failed: {log}")
    sentinel = evidence.read_text(encoding="utf-8").splitlines()[-1]
    require(sentinel == "PASS RB112 BEE LOCATOR", f"Incomplete release evidence: {evidence}")
    domains = profile / "bee-locator-candidates.tsv"
    matches, reference = verify_candidate_domains(domains)
    report(root / "verified-results.json", {"jvm_exit": run.returncode, "sentinel": sentinel,
           "game_log": str(log), "evidence": str(evidence), "eula_or_server_properties_found": forbidden,
           "mods_directory": sorted(p.name for p in mods.iterdir()), "java_version": version.stderr.decode("utf-8"),
           "candidate_domains": str(domains), "candidate_domains_sha256": digest(domains),
           "candidate_reference_sha256": digest(reference), "candidate_reference_matches": matches, "fixed_ocean_negative": True})
    print(sentinel)
    print(evidence)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ("java", "ffd-jar", "port-jar", "probe-jar", "scratch"):
        cli.add_argument("--" + name, required=True, type=Path)
    cli.add_argument("--forge-install", type=Path, help="Preinstalled Forge for the existing candidate fixture")
    cli.add_argument("--saved-nether", action="store_true", help="Run only the saved-biome search point in the shared slot")
    cli.add_argument("--gradle-home", type=Path, help="Read-only Forge runtime cache for --saved-nether")
    cli.add_argument("--receipt-name", help="Fresh JSON basename in the shared receipts directory")
    args = cli.parse_args()
    if args.saved_nether:
        if args.forge_install or not args.gradle_home or not args.receipt_name:
            cli.error("--saved-nether requires --gradle-home and --receipt-name in place of --forge-install")
        return run_saved_nether(args)
    if not args.forge_install or args.gradle_home or args.receipt_name:
        cli.error("The candidate fixture requires --forge-install")
    return run_candidate_release(args)


if __name__ == "__main__":
    raise SystemExit(main())
