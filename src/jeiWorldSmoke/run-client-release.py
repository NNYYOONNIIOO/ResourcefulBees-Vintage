"""Validate screenshot resources in a stock SRG Forge client on a private Windows desktop."""
import argparse
import json
import os
import re
from pathlib import Path
import runpy
import shutil
import struct
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / "smoke/fixtures/honey-boating/stage-release.py"))
SLOT = runpy.run_path(str(HERE.parent / "smoke/tools/runtime_slot.py"))
check_backports = runpy.run_path(
    str(HERE.parents[1] / "tools/check_no_vanilla_backports.py")
)["validate_no_vanilla_backports"]
FORGE_SHA = "dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76"
JEI_SHA = "52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685"
PACKAGE = "com/teamresourceful/resourcefulbees/"
PROBE = PACKAGE + "client/jei/JeiWorldProbe.class"
REMAINING_CLASS = PACKAGE + "client/jei/RemainingBeePreviewChecks.class"
REMAINING_FLAG = "resourcefulbees.smoke.remainingBeePreviewsV1"
REMAINING_PROTOCOL = "rb-jei-remaining-v1"
REMAINING_DISPLAY = (1024, 768)
REMAINING_GRID = frozenset("""abbee_bee beeper_bee coal_bee courier_bee diamond_bee dragon_bee emerald_bee ender_bee
    gold_bee icy_bee iron_bee kitten_bee lapis_bee nether_quartz_bee netherite_bee oreo_bee pigman_bee redstone_bee
    rgbee_bee skeleton_bee slimy_bee starry_bee wither_bee yeti_bee zombee_bee""".split())
REMAINING_RECIPE = {("iron_bee", "resourcefulbees:bee_pollination_flowers"): [41, 10],
                    ("coal_bee", "resourcefulbees:hive"): [11, 3], ("gold_bee", "resourcefulbees:mutation"): [17, 8]}
REMAINING_NECTAR = "gui.resourcefulbees.jei.mutation.requires_nectar"
SCREENS = ("pollination-beds-default.png", "pollination-beds-reloaded.png", "breeder-zero-feed.png",
           "zh_cn-waxed_door.png", "zh_cn-beekeeper_helmet.png")


def validate_port(port):
    with ZipFile(port) as jar:
        check_backports(jar)
        if (any(name in jar.namelist() for name in (PROBE, REMAINING_CLASS)) or b"FMLCorePluginContainsFMLMod: true" not in jar.read("META-INF/MANIFEST.MF")
                or b"func_78088_a" not in jar.read(PACKAGE + "client/LegacyBeeModel.class")):
            raise ValueError("Expected the reobfuscated port without the JEI test probe")


def check_inputs(options):
    java, cache, installer, port, ffd, jei, probe, helper = (p.resolve(strict=True) for p in (
        options.java, options.gradle_home, options.installer, options.port_jar, options.ffd_jar,
        options.jei_jar, options.probe_jar, options.private_launcher))
    sha = STOCK["sha"]
    hashes = {str(p): sha(p, "sha256") for p in (installer, port, ffd, jei, probe)}
    for path, digest in ((installer, FORGE_SHA), (ffd, STOCK["FFD_SHA256"]), (jei, JEI_SHA)):
        if hashes[str(path)] != digest:
            raise ValueError(f"Not the pinned distribution: {path}")
    validate_port(port)
    validate_probe(probe, options.remaining_bee_previews)
    return (java, cache, installer, port, ffd, jei, probe, helper), hashes


def validate_probe(probe, remaining):
    with ZipFile(probe) as jar:
        main = jar.read(PROBE)
        if b"func_71410_x" not in main:
            raise ValueError("Expected the reobfuscated JEI world probe")
        if remaining:
            mode = jar.read(REMAINING_CLASS) if REMAINING_CLASS in jar.namelist() else b""
            if REMAINING_FLAG.encode() not in main or REMAINING_PROTOCOL.encode() not in mode or b"func_186719_a" not in mode:
                raise ValueError("Stale or mapped remaining-bee probe: rebuild jeiWorldSrgProbeJar before reserving the slot")


def launch_client(options, root, inputs, hashes, execution):
    java, cache, installer, port, ffd, jei, probe, helper = inputs
    sha = STOCK["sha"]
    profile, home, tmp = (root / name for name in ("client", "home", "tmp"))
    mods = profile / "mods"
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    isolated = {key: str(tmp) for key in ("TMP", "TEMP", "TMPDIR")}
    isolated.update({key: str(home) for key in ("HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA")})
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {"JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH", *isolated}}
    env.update(isolated)
    java_isolation = ["-XX:-UsePerfData", f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}"]
    version = subprocess.run([str(java), *java_isolation, "-version"], capture_output=True, env=env, cwd=root, timeout=20,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    execution["java_version"] = version.stderr.decode("utf-8", errors="replace")
    expected = b'version "1.8.0_202"' if options.remaining_bee_previews else b'version "1.8.'
    if version.returncode or expected not in version.stderr:
        raise ValueError("Use Java 8u202 for remaining previews (Java 8 for the legacy modes)")
    for name, source in (("resourcefulbees-port.jar", port), (STOCK["FFD_FILE"], ffd),
                         ("jei_1.12.2-4.16.1.1013.jar", jei), ("rb-jei-world-probe.jar", probe)):
        staged = STOCK["stage"](source, mods, name, reuse_input=name == STOCK["FFD_FILE"])
        if sha(staged, "sha256") != hashes[str(source)]:
            raise ValueError(f"Staged JAR changed: {name}")
    if not options.remaining_bee_previews:
        fixture = HERE / "fixtures/Jei Entity Flower.json"
        bee_dir = profile / "config/resourcefulbees/bees"
        bee_dir.mkdir(parents=True)
        shutil.copyfile(fixture, bee_dir / fixture.name)
    (profile / "options.txt").write_text(f"lang:zh_cn\nguiScale:{options.gui_scale}\nfullscreen:false\nnoRealms:true\n", encoding="utf-8")
    cp, natives, assets, index, forge = STOCK["organize"](cache, installer, profile)
    if options.remaining_bee_previews:
        switches = [f"-D{REMAINING_FLAG}=true"]
        display = ["--width", str(REMAINING_DISPLAY[0]), "--height", str(REMAINING_DISPLAY[1])]
    else:
        switches = ["-Dresourcefulbees.smoke.screenshotResources=true",
                    f"-Dresourcefulbees.smoke.beePreviews={str(options.bee_previews or options.zh_names).lower()}",
                    f"-Dresourcefulbees.smoke.zhNames={str(options.zh_names).lower()}"]
        display = []
    args = ["-Xmx2G", *java_isolation, f"-Djava.library.path={natives}", f"-Dorg.lwjgl.librarypath={natives}",
            f"-Dnet.java.games.input.librarypath={natives}", "-Dfile.encoding=UTF-8", "-Dforge.logging.console.level=info",
            *switches, "-cp", os.pathsep.join(map(str, cp)), forge["mainClass"], "--username", "RBResourcesQA", "--version", forge["id"],
            "--gameDir", str(profile), "--assetsDir", str(assets), "--assetIndex", index, *display,
            "--uuid", "4ac22b95d1f041f2bcacccb5d5738b33", "--accessToken", "0", "--userType", "legacy",
            "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker", "--versionType", "Forge"]
    spec, log, desktop = (root / n for n in ("spec.json", "client.log", "desktop.txt"))
    STOCK["write_json"](spec, {"executable": str(java), "cwd": str(profile), "args": args, "environment": {
        **isolated, "JAVA_TOOL_OPTIONS": "-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 "
        "-Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"}})
    STOCK["write_json"](root / "input-sha256.json", hashes)
    with desktop.open("wb") as output:
        execution["launch_attempted"] = True
        execution["jvm_exit"] = subprocess.run([sys.executable, "-B", str(helper), str(spec), str(log)], stdin=subprocess.DEVNULL,
                                              stdout=output, stderr=subprocess.STDOUT, env=env, cwd=root, timeout=460,
                                              creationflags=subprocess.CREATE_NO_WINDOW).returncode


def run(options):
    if os.name != "nt":
        raise ValueError("Requires Windows natives and a Win32 private desktop launcher (no visible fallback)")
    root = options.scratch.resolve()
    if any((p / ".git").exists() for p in (root, *root.parents)):
        raise ValueError("Use a scratch directory outside Git")
    if options.remaining_bee_previews:
        if not root.is_dir() or (root.name, root.parent.name, root.parent.parent.name) != ("run", "forge-validation", "work"):
            raise ValueError("Use the existing shared work/forge-validation/run as --scratch")
        return run_remaining(options, root)
    if root.exists():
        raise ValueError("Use an unused scratch directory outside Git")
    inputs, hashes = check_inputs(options)
    execution = {}
    launch_client(options, root, inputs, hashes, execution)
    code = execution["jvm_exit"]
    profile, log, desktop = root / "client", root / "client.log", root / "desktop.txt"
    report = profile / "jei-world-result.txt"
    screens = [profile / "screenshots" / name for name in SCREENS]
    if (code or not report.is_file() or report.read_text(encoding="utf-8").strip() != "PASS"
            or not all(path.is_file() for path in screens)
            or any(p.name.lower() in {"eula.txt", "server.properties"} for p in profile.rglob("*"))
            or any((profile / "crash-reports").glob("*.txt"))):
        raise ValueError(f"JEI screenshot acceptance failed: {log}")
    logged = log.read_text(encoding="utf-8", errors="replace")
    domain_evidence = [line for line in logged.splitlines() if "[flower domains]" in line]
    if (not any("30 default bees, 75 represented block IDs, 27/31 ordinary flowers" in line for line in domain_evidence)
            or not any("27 ordinary flowers have baked" in line for line in domain_evidence)):
        raise ValueError(f"Missing verification of the available vanilla and FFD flowers: {log}")
    repaired_flower_uses = [line for line in logged.splitlines() if "[pollination smoke] restored source uses:" in line]
    for expected in ("4 substrates / 2 quartz sources (login)", "1 substrates / 1 quartz sources (reload)",
                     "4 substrates / 1 quartz sources (disconnected)"):
        if not any(expected in line for line in repaired_flower_uses):
            raise ValueError(f"Missing repaired flower usage evidence ({expected}): {log}")
    coverage = [line for line in logged.splitlines() if "[zh names] PASS:" in line]
    if options.zh_names and len(coverage) != 1:
        raise ValueError(f"Missing explicit zh_cn registry coverage: {log}")
    if options.bee_previews or options.zh_names:
        measurements = profile / "bee-preview-bounds.tsv"
        rows = [row.split("\t") for row in measurements.read_text(encoding="utf-8").splitlines()[1:]]
        photo_paths = sorted((profile / "screenshots").glob("jei-bee-*.png"))
        STOCK["write_json"](root / "bee-preview-results.json", {"sha256": hashes,
            "bounds": [{"id": bee_id, "surface": surface, "slot": [int(x), int(y)], "gui_scale": int(scale),
                        "raster": list(map(float, box)), "hover": hover,
                        "legend": "left, top, right, bottom (slot-local, exclusive maximum)"}
                       for bee_id, surface, x, y, scale, *box, hover in rows],
            "screenshots": list(map(str, photo_paths))})
        if (len(rows) != 10 or len(photo_paths) != 15
                or len({(bee, surface) for bee, surface, *_ in rows}) != 10
                or any(not (0 <= float(x0) < float(x1) <= 16 and 0 <= float(y0) < float(y1) <= 16
                            and 12 <= float(x1) - float(x0) and 11 <= float(y1) - float(y0)
                            and float(y0) <= 1
                            and abs((float(x0) + float(x1)) / 2 - 8) <= 3
                            and abs((float(y0) + float(y1)) / 2 - 8) <= 3)
                       for _, _, _, _, _, x0, y0, x1, y1, _ in rows)):
            raise ValueError(f"An entity preview is missing, off-center or overflows its JEI slot: {measurements}")
    STOCK["write_json"](root / "verified-results.json", {"jvm_exit": code, "sentinel": "PASS", "no_vanilla_backport": True,
        "flower_domain_checks": domain_evidence, "restored_flower_uses": repaired_flower_uses, "zh_name_coverage": coverage,
        "sha256": hashes, "java_version": execution["java_version"], "evidence": str(report),
        "screenshots": [str(p) for p in screens], "log": str(log), "desktop": str(desktop)})
    print(f"PASS: {report}")
    return 0


def release_locale(port):
    with ZipFile(port) as jar:
        text = jar.read("assets/resourcefulbees/lang/zh_cn.lang").decode("utf-8-sig")
    return dict(line.split("=", 1) for line in text.splitlines() if "=" in line and not line.startswith("#"))


def check_remaining(observations, locale):
    def expect(condition, message):
        if not condition:
            raise ValueError(message)

    def ints(values, count):
        return isinstance(values, list) and len(values) == count and all(type(value) is int for value in values)

    expect(isinstance(observations, dict) and observations.get("protocol") == REMAINING_PROTOCOL,
           "Missing or stale remaining-bee evidence protocol")
    width, height = REMAINING_DISPLAY
    expect(observations.get("display") == [width, height] and observations.get("gui_scale") == 1
           and observations.get("language") == "zh_cn", "Wrong display, language or scale")
    permitted = {"abbee_bee": "enableSupporterBees", **dict.fromkeys(
        ("kitten_bee", "oreo_bee", "starry_bee", "yeti_bee"), "enableDevBees")}
    expect(all(type(observations.get(key)) is bool for key in permitted.values()), "Missing runtime config flags")
    rows, unreachable = observations.get("samples"), observations.get("unreachable")
    expect(isinstance(rows, list) and isinstance(unreachable, list), "Missing preview observations or unreachable reasons")
    skipped = set()
    for row in unreachable:
        bee = row.get("id") if isinstance(row, dict) else None
        gate = permitted.get(bee) if isinstance(bee, str) else None
        expect(gate and observations[gate] is False and row.get("reason") == f"{gate}=false" and bee not in skipped,
               f"Unexplained missing bee: {row}")
        skipped.add(bee)
    expected = {(bee, "grid") for bee in REMAINING_GRID - skipped} | REMAINING_RECIPE.keys()
    seen = set()
    for row in rows:
        expect(isinstance(row, dict) and all(isinstance(row.get(key), str) for key in ("id", "surface")), "Malformed sample")
        key = row["id"], row["surface"]
        expect(key in expected and key not in seen, f"Unexpected or duplicate preview: {key}")
        seen.add(key)
        expect(row.get("renderer") == (PACKAGE + "client/jei/EntityIngredientRenderer").replace("/", "."),
               f"Missing registered production renderer witness: {key}")
        slot, cell, bounds, hover = (row.get(key) for key in ("slot", "cell", "bounds", "hover"))
        expect(ints(slot, 4) and ints(cell, 4) and ints(bounds, 4) and ints(hover, 2), f"Malformed geometry: {key}")
        x, y, w, h = slot
        expect(w == h == 16 and 2 <= x <= width - 18 and 2 <= y <= height - 18 and hover == [x + 8, y + 8],
               f"Wrong 16px viewport or hover hit for {key}: {slot}, {hover}")
        if key[1] == "grid":
            expect(x > width // 2 and cell == [x - 1, y - 1, 18, 18] and row.get("local") is None,
                   f"Not a real padded right-grid cell: {key}")
        else:
            expect(cell == slot and row.get("local") == REMAINING_RECIPE[key], f"Wrong registered recipe slot: {key}")
        x0, y0, x1, y1 = bounds
        pixels = row.get("pixels")
        expect(0 <= x0 <= x1 - 4 and x1 <= 16 and 0 <= y0 <= y1 - 4 and y1 <= 16
               and type(pixels) is int and 12 <= pixels <= (x1 - x0) * (y1 - y0),
               f"Missing, tiny or overflowing renderer footprint: {key}, {bounds}, {pixels}")
        expected_name = locale.get(f"entity.resourcefulbees.{key[0]}.name")
        lines = row.get("tooltip")
        expect(expected_name and expected_name != f"resourcefulbees:{key[0]}" and isinstance(lines, list) and lines
               and all(isinstance(line, str) for line in lines) and lines[0] == expected_name, f"Wrong final zh_CN hover: {key}, {lines}")
        if key[1] == "resourcefulbees:mutation":
            expect(locale.get(REMAINING_NECTAR) in lines, f"Missing registered Mutation nectar tooltip for {key}")
    expect(seen == expected, f"Missing actual preview rows: {sorted(expected - seen)}")
    return len(REMAINING_GRID) - len(skipped)


def check_remaining_png(path, dimensions):
    with path.open("rb") as f:
        header = f.read(24)
    if (len(header) != 24 or header[:16] != b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"
            or struct.unpack(">II", header[16:]) != dimensions or path.stat().st_size <= 24):
        raise ValueError(f"Missing or wrong-sized preview PNG: {path}")


def run_remaining(options, scratch):
    receipts = SLOT["receipt_directory"](scratch, None)
    receipt = receipts / options.receipt_name
    image_dir = receipt.with_name(receipt.stem + "-screenshots")

    def check_name():
        if any(p.exists() or p.is_symlink() for p in (receipt, image_dir)):
            raise FileExistsError(f"Evidence already exists: {receipt}; use a new --receipt-name")

    check_name()
    inputs, hashes = check_inputs(options)  # No slot acquisition for stale/test-only/mismatched JARs.
    locale = release_locale(inputs[3])
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT["reserve_runtime"](scratch)
    proof = {"status": "FAIL", "protocol": REMAINING_PROTOCOL, "forge": STOCK["FORGE"], "ffd_version": STOCK["FFD_VERSION"],
             "ffd_file": STOCK["FFD_FILE_ID"], "jei_version": "4.16.1.1013", "input_sha256": hashes,
             "launch_attempted": False, "jvm_exit": None, "child_exit_confirmed": False, "error": None, "screenshots": {}}
    published = False
    try:
        check_name()
        try:
            launch_client(options, root, inputs, hashes, proof)
        except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as error:
            proof["error"] = f"{type(error).__name__}: {error}"
        proof["desktop_witness"] = SLOT["log_tail"](root / "desktop.txt")
        code = proof["jvm_exit"]
        proof["child_exit_confirmed"] = (code not in (None, 259)
                                         and f"Private child exit: {code}" in (proof["desktop_witness"] or "").splitlines())
        if proof["child_exit_confirmed"]:
            profile = root / "client"
            output = profile / "jei-remaining"
            try:
                proof["verdict"] = (profile / "jei-world-result.txt").read_text(encoding="utf-8").strip()
                obs = output / "observations.json"
                if obs.is_file():
                    proof["observations_sha256"] = STOCK["sha"](obs, "sha256")
                    proof["observations"] = json.loads(obs.read_text(encoding="utf-8"))
                if code != 0 or proof["verdict"] != "PASS" or any((profile / "crash-reports").glob("*.txt")):
                    raise ValueError(f"JVM exit {code}; in-game verdict: {proof['verdict']}")
                proof["grid_count"] = check_remaining(proof.get("observations"), locale)
                proof["recipe_count"] = len(REMAINING_RECIPE)
                pictures = {"slots.png": (700, 384), **dict.fromkeys(("grid-hover.png", "bee_pollination_flowers-hover.png",
                            "hive-hover.png", "mutation-hover.png"), REMAINING_DISPLAY)}
                for name, dims in pictures.items():
                    check_remaining_png(output / name, dims)
            except (OSError, ValueError) as error:
                proof["error"] = f"{type(error).__name__}: {error}"
            else:
                image_dir.mkdir()
                for name in pictures:
                    image = output / name
                    digest = STOCK["sha"](image, "sha256")
                    shutil.copyfile(image, image_dir / name)
                    if STOCK["sha"](image_dir / name, "sha256") != digest:
                        raise ValueError(f"Screenshot changed during publication: {name}")
                    proof["screenshots"][name] = digest
                proof["screenshot_directory"] = str(image_dir)
                proof["status"] = "PASS" if proof["grid_count"] == len(REMAINING_GRID) else "PARTIAL"
        if proof["status"] == "FAIL":
            proof["client_log_tail"] = SLOT["log_tail"](root / "client.log", limit=16384)
            if proof["error"] is None:
                proof["error"] = "Stock child exit was not confirmed"
        cleanup = not proof["launch_attempted"] or proof["child_exit_confirmed"]
        proof["runtime"] = {"path": str(root), "policy": "discard_after_receipt" if cleanup else "retain"}
        draft = root / "receipt.json"
        with draft.open("x", encoding="utf-8", newline="\n") as stream:
            json.dump(proof, stream, ensure_ascii=False, indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
        receipt.hardlink_to(draft)
        published = True
    finally:
        if not proof["launch_attempted"] or (proof["child_exit_confirmed"] and published):
            SLOT["discard_runtime"](scratch, root, identity)
        else:
            print(f"Kept unpublished diagnostics or unconfirmed JVM at {root}", file=sys.stderr)
    print(f"{proof['status']}: {receipt}")
    return 0 if proof["status"] == "PASS" else 1


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "jei-jar", "probe-jar", "private-launcher", "scratch"):
        cli.add_argument("--" + name, type=Path, required=True)
    cli.add_argument("--bee-previews", action="store_true", help="capture and verify the five flower-moss JEI bee slots")
    cli.add_argument("--zh-names", action="store_true", help="verify actual zh_CN names; implies --bee-previews")
    cli.add_argument("--remaining-bee-previews", action="store_true", help="only the other 25 in the live grid and three registered recipe inputs")
    cli.add_argument("--receipt-name", help="new .json basename in the shared receipts directory; only used by --remaining-bee-previews")
    cli.add_argument("--gui-scale", type=int, choices=(1, 2), default=2, help="1 captures native 16 px ingredient cells")
    options = cli.parse_args()
    if options.remaining_bee_previews:
        if options.bee_previews or options.zh_names:
            cli.error("--remaining-bee-previews cannot be combined with --bee-previews or --zh-names")
        if options.gui_scale != 1 or not re.fullmatch(r"[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json", options.receipt_name or ""):
            cli.error("--remaining-bee-previews requires --gui-scale 1 and a new --receipt-name NAME.json")
    elif options.receipt_name:
        cli.error("--receipt-name requires --remaining-bee-previews")
    try:
        return run(options)
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired) as error:
        cli.exit(1, f"{error or 'Invalid pinned stock client cache'}\n")


if __name__ == "__main__":
    sys.exit(main())
