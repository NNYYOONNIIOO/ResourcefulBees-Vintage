"""Run the SRG bee renderer raster comparison on a private stock Forge client."""
import argparse
from csv import DictReader
import json
from pathlib import Path
import runpy
import struct
import subprocess
import sys
from zipfile import BadZipFile, ZipFile


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
REFERENCE = HERE.parent / "reference/scale-observations.tsv"
STOCK = runpy.run_path(str(REPO / "src/smoke/fixtures/honey-boating/stage-release.py"))
FORGE_SHA = "dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76"
PROBE = "local/rb112/beerender/BeeRenderProbe.class"
RENDER = "com/teamresourceful/resourcefulbees/client/RenderResourcefulBee.class"
TEXTURES = ("icy/icy_bee.png", "ores/coal/coal_bee.png")
SPECIES = ("icy_bee", "coal_bee")
FLOWER_MOSS = {"brown_mushroom_bee": "mushroom/bee_brown.png", "red_mushroom_bee": "mushroom/bee_red.png",
               "crimson_fungus_bee": "mushroom/bee_crimson.png", "warped_fungus_bee": "mushroom/bee_warped.png",
               "dungeon_bee": "dungeon/dungeon_bee.png"}
DRAGON_MASK = "dragon/dragon_bee_emissive.png"
DRAGON_CONTROLS = ("white-unlit", "dark-unlit", "white-lit")
COLORED_TEXTURES = ("custom_nectar.png", "icy/icy_bee_angry.png")
COLORED_CONTROLS = ("stock-wet", "stock-dry", "stock-dark", "stock-hurt", "caller-state", "paired-calm", "paired-angry",
                    "alpha25", "alpha26")

LAYER_DATA_TINTS = {"r79-stock-dry": ("494b3f",), "r79-invalid": (), "r80-prededup": ("ff0000", "00ff00"),
                    "r80-duplicate": ("ff0000", "00ff00"), "r80-reversed": ("00ff00", "ff0000"),
                    "r80-alpha-distinct": ("ff0000", "00ff00", "ff0000")}
LAYER_DATA_PROPERTY = "rb112.beeRenderProbe.layerData"
COAL_DEFINITION = "resourcefulbees-port/defaults/default_bees/Coal.json"
RENDERING_V1 = "resourcefulbees:rendering/v1"

CRYSTALS = ("diamond", "emerald", "lapis", "redstone")
ENCHANTED_PROBE = "local/rb112/beerender/EnchantedCrystalProbe.class"
ENCHANTED_TEXTURES = tuple(f"ores/{ore}/{ore}_bee_glint.png" for ore in CRYSTALS) + (
    "icy/icy_bee_angry.png", "custom_nectar.png", "ores/diamond/diamond_bee_angry.png")
ENCHANTED_REFERENCES = {
    **{f"{ore}-stock": "none" for ore in CRYSTALS},
    "coal-isolated": "none", "coal-before": "none", "coal-immediate": "coal-before",
    "diamond-baby": "diamond-stock", "diamond-no-glint": "diamond-stock", "diamond-substrate-red": "diamond-no-glint",
    "diamond-substrate-green": "diamond-substrate-red", "diamond-glint-white": "diamond-substrate-red",
    "diamond-dark": "diamond-substrate-red", "diamond-dark-glint": "diamond-dark", "diamond-hurt": "diamond-substrate-red",
    "diamond-opaque-base": "diamond-substrate-red", "diamond-ordinary-wet": "diamond-substrate-red",
    "diamond-rear-alone": "diamond-substrate-red", "diamond-alpha-zero": "diamond-substrate-red",
    "diamond-alpha-zero-light": "diamond-alpha-zero", "diamond-alpha-zero-occludes": "diamond-alpha-zero",
    "custom-neutral": "none", "custom-angry": "custom-neutral", "custom-flags-wet": "custom-neutral",
    "custom-flags-dry": "custom-neutral",
    "uv-square": "none", "uv-half-width": "uv-square", "uv-half-height": "uv-square",
}
ENCHANTED_COUNTS = ("covered", "depth_writes", "rgb_delta", "depth_delta", "mask_delta", "matched_depth",
                    "matched_rgb_delta", "receded_depth", "added_depth", "brighter", "transfer_errors")


def verify_package(port, probe, dragon_glow, colored_layer, enchanted=False, flower_moss=False, layer_data=False):
    with ZipFile(port) as jar:
        if (any(name.startswith("local/rb112/beerender/") for name in jar.namelist())
                or b"FMLCorePluginContainsFMLMod: true" not in jar.read("META-INF/MANIFEST.MF")
                or b"func_77041_b" not in jar.read(RENDER)):
            raise ValueError("Expected the reobfuscated release without the bee renderer probe")
        paths = TEXTURES + ((DRAGON_MASK,) if dragon_glow else ()) + (COLORED_TEXTURES if colored_layer else ())
        if enchanted:
            paths += ENCHANTED_TEXTURES
        if flower_moss:
            paths += tuple(FLOWER_MOSS.values())
            model = "assets/resourcefulbees/geckolib/models/flower_moss.geo.json"
            if jar.read(model) != (REPO / "upstream/26.3/main" / model).read_bytes():
                raise ValueError("The tested flower moss model differs from its 26.3 origin")
        for name in dict.fromkeys(paths):
            path = "assets/resourcefulbees/textures/entity/" + name
            if jar.read(path) != (REPO / "upstream/26.3/main" / path).read_bytes():
                raise ValueError(f"The tested texture differs from its 26.3 origin: {path}")
    with ZipFile(probe) as jar:
        if b"func_71410_x" not in jar.read(PROBE):
            raise ValueError("Expected the reobfuscated bee renderer probe")
        if enchanted and (b"local/rb112/beerender/EnchantedCrystalProbe" not in jar.read(PROBE)
                          or b"func_110434_K" not in jar.read(ENCHANTED_PROBE)
                          or any(name.startswith("assets/") for name in jar.namelist())):
            raise ValueError("Expected the reobfuscated enchanted probe without bundled assets")
        if layer_data:
            colored = jar.read("local/rb112/beerender/ColoredLayerProbe.class")
            if (LAYER_DATA_PROPERTY.encode("ascii") not in colored or b"func_175598_ae" not in colored
                    or any(name.startswith("assets/") for name in jar.namelist())):
                raise ValueError("Expected the reobfuscated R79/R80 layer-data probe without bundled assets")


def read_tsv(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(DictReader(stream, delimiter="\t"))


def compare(observations, reference):
    rows = read_tsv(observations)
    pixels = {(r["bee"], r["life"]): r for r in rows}
    if len(rows) != 4 or set(pixels) != {(bee, life) for bee in SPECIES for life in ("adult", "baby")}:
        raise ValueError("Incomplete release framebuffer matrix")
    modern = {row["bee"]: row for row in read_tsv(reference)}
    issues, measurements = [], {}
    for bee in SPECIES:
        expected = modern["resourcefulbees:" + bee]
        goal = float(expected["baby"]) / float(expected["adult"])
        adult, baby = (pixels[(bee, age)] for age in ("adult", "baby"))
        axes = {axis: int(baby[axis]) / int(adult[axis]) for axis in ("width", "height")}
        # Pixel coverage is discrete at a silhouette boundary, not an exact floating-point matrix.
        if any(abs(ratio - goal) > .018 for ratio in axes.values()):
            issues.append(f"{bee}: baby/adult raster ratios {axes} != {goal:.6f} (fixed 26.3 pose)")
        for row in (adult, baby):
            transmitting, alpha190 = (int(row[col]) for col in ("transmitting", "alpha190"))
            if bee == "icy_bee" and (transmitting < 100 or alpha190 < 40):
                issues.append(f"{bee}/{row['life']}: native translucency not drawn ({transmitting} mixed, {alpha190} near alpha 190)")
            if bee == "coal_bee" and (transmitting != 0 or alpha190 != 0):
                issues.append(f"{bee}/{row['life']}: opaque control transmitted the background")
        measurements[bee] = {"adult": adult, "baby": baby, "measured_ratios": axes, "modern_ratio": goal}
    return measurements, issues


def compare_dragon(profile, sha):
    observations = profile / "dragon-glow-observations.tsv"
    frames = sorted((profile / "dragon-glow-frames").glob("*.png"))
    rows = read_tsv(observations)
    matrix = {row["control"]: row for row in rows}
    controls = set(DRAGON_CONTROLS)
    if len(rows) != len(controls) or set(matrix) != controls or {frame.stem for frame in frames} != controls:
        raise ValueError("Incomplete Dragon glow framebuffer matrix")
    issues, measurements = [], {}
    for control in DRAGON_CONTROLS:
        row = matrix[control]
        covered, purple, different, depth = (int(row[key]) for key in (
            "covered_pixels", "purple_pixels", "different_from_white", "depth_writes"))
        state = row["state_changes"]
        if not (covered >= purple >= 100):
            issues.append(f"Dragon glow/{control}: original purple mask not visible ({purple} purple, {covered} covered)")
        if different:
            issues.append(f"Dragon glow/{control}: {different} pixels differ from white-unlit")
        if depth:
            issues.append(f"Dragon glow/{control}: {depth} depth pixels written by translucent overlay")
        if state != "none":
            issues.append(f"Dragon glow/{control}: caller GL state changed ({state})")
        measurements[control] = {"covered_pixels": covered, "purple_pixels": purple,
                                 "different_from_white": different, "depth_writes": depth, "state_changes": state}
    return {"observations": str(observations), "frames": {str(p): sha(p, "sha256") for p in frames},
            "controls": measurements}, issues


def compare_colored(profile, sha):
    observations = profile / "colored-layer-observations.tsv"
    rows = read_tsv(observations)
    matrix = {row["control"]: row for row in rows}
    frames = {p.stem: p for p in (profile / "colored-layer-frames").glob("*.png")}
    if len(rows) != len(COLORED_CONTROLS) or set(matrix) != set(COLORED_CONTROLS) or set(frames) != set(COLORED_CONTROLS):
        raise ValueError("Incomplete ordinary layer framebuffer matrix")
    issues, measurements = [], {}
    for control in COLORED_CONTROLS:
        row = matrix[control]
        values = {key: int(row[key]) for key in ("covered", "depth_writes", "different_from_stock", "red_shift")}
        if control in ("stock-dry", "alpha25"):
            if values["covered"] or values["depth_writes"]:
                issues.append(f"{control}: the rejected fragment wrote color or depth")
        elif values["covered"] < 100 or values["depth_writes"] < 100:
            issues.append(f"{control}: missing visible color/depth coverage")
        if row["state_changes"] != "none":
            issues.append(f"{control}: ordinary layer leaked {row['state_changes']}")
        measurements[control] = {**values, "state_changes": row["state_changes"],
                                 "frame": str(frames[control]), "sha256": sha(frames[control], "sha256")}
    if measurements["stock-dark"]["different_from_stock"] < 100:
        issues.append("stock-dark: ordinary pixels ignored a black lightmap")
    if measurements["stock-hurt"]["red_shift"] < 80:
        issues.append("stock-hurt: the real Forge damage path did not tint the overlay red")
    if measurements["paired-calm"]["sha256"] != measurements["paired-angry"]["sha256"]:
        issues.append("paired-angry: the ordinary layer selected the alternate angry texture")
    if measurements["caller-state"]["sha256"] != measurements["stock-wet"]["sha256"]:
        issues.append("caller-state: incoming alpha, depth, cull or blend changed the layer image")
    return {"observations": str(observations), "controls": measurements}, issues


def layer_data_bee(control):
    return "coal_bee" if control == "r79-stock-dry" else "rb112_probe_" + control.replace("-", "_") + "_bee"


def stage_layer_data(port, bee_dir):
    with ZipFile(port) as jar:
        coal = json.loads(jar.read(COAL_DEFINITION))
    red = {"texture": "rb112_probe/layer_order", "color": "#ff0000"}
    green = dict(red, color="#00ff00")
    # Both surrounding entries are visible if the malformed item leaks a valid prefix or suffix.
    fixtures = {
        "r79-invalid": [red, dict(green, isPollen="true"), green],
        "r80-prededup": [red, green],
        "r80-duplicate": [red, green, dict(red, color=0xff0000)],
        "r80-reversed": [green, red],
        "r80-alpha-distinct": [red, green, dict(red, color={"r": 255, "g": 0, "b": 0, "a": 127})],
    }
    bee_dir.mkdir(parents=True)
    for control, layers in fixtures.items():
        # Load through BundledDefaults.loadStartup as new authored IDs; leave stock Coal on disk untouched.
        raw = {"resourcefulbees:core/v1": coal["resourcefulbees:core/v1"],
               RENDERING_V1: dict(coal[RENDERING_V1], layers=layers)}
        path = bee_dir / (layer_data_bee(control)[:-4] + ".json")  # Startup appends _bee.
        path.write_text(json.dumps(raw, indent=2) + "\n", encoding="utf-8")
        yield path


def compare_layer_data(profile, sha):
    observations = profile / "layer-data-observations.tsv"
    rows = read_tsv(observations)
    matrix = {row["control"]: row for row in rows}
    frames = {p.stem: p for p in (profile / "layer-data-frames").glob("*.png")}
    controls = LAYER_DATA_TINTS
    if len(rows) != len(controls) or set(matrix) != set(controls) or set(frames) != set(controls):
        raise ValueError("Incomplete R79/R80 layer-data framebuffer matrix")
    measurements, issues = {}, []
    for control, tints in controls.items():
        count = len(tints)
        row, frame = matrix[control], frames[control]
        values = {key: int(row[key]) for key in ("decoded_layers", "renderer_layers", "covered", "pixel_delta")}
        if row["bee"] != "resourcefulbees:" + layer_data_bee(control):
            issues.append(f"{control}: did not use the expected registered bee")
        if values["decoded_layers"] != count or values["renderer_layers"] != count:
            issues.append(f"{control}: expected {count} decoded/registered renderer layers, got "
                          f"{values['decoded_layers']}/{values['renderer_layers']}")
        if row["renderer_tints"] != (",".join(tints) or "-"):
            issues.append(f"{control}: unexpected registered renderer tint order ({row['renderer_tints']})")
        if not 100 <= values["covered"] <= 512 * 512:
            issues.append(f"{control}: missing base/overlay coverage")
        measurements[control] = {**values, "bee": row["bee"], "renderer_tints": row["renderer_tints"],
                                 "frame": str(frame), "sha256": sha(frame, "sha256")}
    for control, reference in (("r79-invalid", "r79-stock-dry"), ("r80-duplicate", "r80-prededup")):
        if (measurements[control]["pixel_delta"] != 0
                or measurements[control]["sha256"] != measurements[reference]["sha256"]):
            issues.append(f"{control}: does not match {reference}")
    for control, reference in (("r80-prededup", "r79-stock-dry"), ("r80-reversed", "r80-prededup"),
                               ("r80-alpha-distinct", "r80-prededup")):
        if (not 100 <= measurements[control]["pixel_delta"] <= 512 * 512
                or measurements[control]["sha256"] == measurements[reference]["sha256"]):
            issues.append(f"{control}: ineffective drawing/order control relative to {reference}")
    return {"observations": str(observations), "controls": measurements}, issues


def compare_enchanted(profile, sha):
    observations = profile / "enchanted-crystal-observations.tsv"
    rows = read_tsv(observations)
    matrix = {row["control"]: row for row in rows}
    frames = {p.stem: p for p in (profile / "enchanted-crystal-frames").glob("*.png")}
    controls = set(ENCHANTED_REFERENCES)
    if len(rows) != len(controls) or set(matrix) != controls or set(frames) != controls:
        raise ValueError("Incomplete enchanted crystal framebuffer matrix")
    measurements, issues = {}, []
    for control, reference in ENCHANTED_REFERENCES.items():
        row, frame = matrix[control], frames[control]
        if (set(row) != {"control", "reference", "state_changes", *ENCHANTED_COUNTS}
                or any(value is None for value in row.values())
                or row["reference"] != reference or not row["state_changes"]):
            raise ValueError(f"Malformed enchanted crystal observation: {control}")
        with frame.open("rb") as stream:
            header = stream.read(24)
        if header != b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR" + struct.pack(">II", 512, 512):
            raise ValueError(f"Invalid 512x512 enchanted crystal framebuffer: {frame}")
        counts = {key: int(row[key]) for key in ENCHANTED_COUNTS}
        if any(not (0 <= value <= 512 * 512) for value in counts.values()):
            raise ValueError(f"Invalid enchanted crystal counts: {control}")
        measurements[control] = {**counts, "reference": reference, "state_changes": row["state_changes"],
                                 "frame": str(frame), "sha256": sha(frame, "sha256")}
        if row["state_changes"] != "none":
            issues.append(f"{control}: caller GL state changed ({row['state_changes']})")

    def check(control, condition, message, *keys):
        m = measurements[control]
        if not condition(m):
            actual = ", ".join(f"{key}={m[key]}" for key in keys)
            issues.append(f"{control}: {message} ({actual})")

    def visible(m):
        return min(m["covered"], m["depth_writes"]) >= 100

    for control in ENCHANTED_REFERENCES:
        if control != "coal-isolated":
            check(control, visible, "missing visible color/depth", "covered", "depth_writes")
    check("coal-isolated", lambda m: not (m["covered"] or m["depth_writes"]),
          "Coal without base/nectar must be clear", "covered", "depth_writes")

    def same_surface(m):
        return m["mask_delta"] <= 4 and m["depth_delta"] <= 4

    def same_pixels(m):
        return same_surface(m) and m["rgb_delta"] <= 4

    for control in ("diamond-no-glint", "diamond-substrate-red", "diamond-substrate-green", "diamond-glint-white",
                    "diamond-dark", "diamond-dark-glint", "diamond-hurt", "diamond-alpha-zero", "diamond-alpha-zero-light",
                    "diamond-alpha-zero-occludes", "custom-angry", "custom-flags-wet", "custom-flags-dry",
                    "uv-half-width", "uv-half-height"):
        check(control, same_surface, "crystal depth/coverage changed", "mask_delta", "depth_delta")
    check("diamond-substrate-green", lambda m: m["matched_rgb_delta"] >= max(100, .75 * m["matched_depth"]),
          "changing the authored RB substrate did not change the visible material", "matched_rgb_delta", "matched_depth")
    check("diamond-glint-white", lambda m: m["brighter"] >= 100 and m["brighter"] >= .75 * m["matched_depth"],
          "legacy glint sampler did not brighten the material", "brighter", "matched_depth")

    for control in ("diamond-glint-white", "diamond-dark", "diamond-dark-glint", "diamond-hurt"):
        check(control, lambda m: m["matched_depth"] >= 100 and m["transfer_errors"] <= 4,
              "lightmap, damage or additive glint transfer did not match expected RGB",
              "transfer_errors", "matched_depth")
    for control in ("uv-half-width", "uv-half-height"):
        check(control, same_pixels, "asymmetric atlas did not preserve baked texel sampling", "rgb_delta", "depth_delta")
    adult_depth = measurements["diamond-stock"]["depth_writes"]
    check("diamond-baby", lambda m: 100 <= m["depth_writes"] < adult_depth / 2,
          "baby crystals were not submitted at the baby scale", "depth_writes")

    for control in ("diamond-opaque-base", "diamond-ordinary-wet"):
        check(control, lambda m: (m["added_depth"] >= 100 and m["matched_depth"] >= 100 and m["receded_depth"] <= 4
                                 and m["matched_rgb_delta"] <= 4),
              "full-model pass did not preserve the crystal material at matched depth",
              "added_depth", "matched_depth", "receded_depth", "matched_rgb_delta")
    check("diamond-rear-alone", lambda m: m["mask_delta"] <= 4 and m["receded_depth"] >= 100,
          "rear witness did not render behind the same silhouette", "mask_delta", "receded_depth")
    for control in ("diamond-alpha-zero", "diamond-alpha-zero-occludes", "custom-angry", "custom-flags-wet", "custom-flags-dry"):
        check(control, same_pixels, "expected invariant raster", "rgb_delta", "depth_delta", "mask_delta")
    check("diamond-alpha-zero-light", lambda m: m["matched_rgb_delta"] <= 4,
          "alpha-zero crystal transmitted a different clear color", "matched_rgb_delta")
    coal_depth = measurements["coal-before"]["depth_writes"]
    check("coal-immediate", lambda m: (m["added_depth"] >= 100 and m["matched_depth"] >= max(100, coal_depth - 4)
                                      and m["receded_depth"] <= 4 and m["matched_rgb_delta"] <= 4),
          "the normal bee drawn immediately after Diamond changed (or Diamond was absent)",
          "added_depth", "matched_depth", "receded_depth", "matched_rgb_delta")
    return {"observations": str(observations), "controls": measurements}, issues


def run(options):
    if options.layer_data and not options.colored_layer:
        raise ValueError("--layer-data requires --colored-layer")
    if sys.platform != "win32":
        raise ValueError("Requires the Win32 private-desktop launcher; no visible fallback")
    root = options.scratch.resolve()
    if options.layer_data and (root.name != "rb-active-instance" or root.parent.name != "run"):
        raise ValueError("Use the existing run/rb-active-instance slot for --layer-data")
    if root.exists() or any((p / ".git").exists() for p in root.parents):
        raise ValueError("Choose a fresh scratch directory outside Git")
    java, cache, installer, port, ffd, probe, private = (p.resolve(strict=True) for p in (
        options.java, options.gradle_home, options.installer, options.port_jar, options.ffd_jar,
        options.probe_jar, options.private_launcher))
    sha = STOCK["sha"]
    hashes = {str(p): sha(p, "sha256") for p in (installer, port, ffd, probe)}
    if hashes[str(installer)] != FORGE_SHA or hashes[str(ffd)] != STOCK["FFD_SHA256"]:
        raise ValueError(f"Expected the pinned Forge installer and unmodified FFD {STOCK['FFD_VERSION']} "
                         f"({STOCK['FFD_FILE_ID']})")
    verify_package(port, probe, options.dragon_glow, options.colored_layer, options.enchanted,
                   options.flower_moss, options.layer_data)
    profile, home, tmp = (root / p for p in ("client", "home", "tmp"))
    mods = profile / "mods"
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for name, path in (("resourcefulbees.jar", port), (STOCK["FFD_FILE"], ffd), ("bee-render-probe.jar", probe)):
        staged = STOCK["stage"](path, mods, name, reuse_input=name == STOCK["FFD_FILE"])
        if sha(staged, "sha256") != hashes[str(path)]:
            raise ValueError(f"Staged JAR changed: {name}")
    (profile / "options.txt").write_text("fullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\n"
                                         "renderDistance:3\nmaxFps:30\nclouds:false\nfboEnable:true\n", encoding="utf-8")
    if options.layer_data:
        for fixture in stage_layer_data(port, profile / "config/resourcefulbees/bees"):
            hashes[str(fixture)] = sha(fixture, "sha256")
    cp, natives, assets, index, forge = STOCK["organize"](cache, installer, profile)
    args = ["-Xmx2G"]
    if options.flower_moss:
        args.append("-Drb112.beeRenderProbe.flowerMoss=true")
    if options.dragon_glow:
        args.append("-Drb112.beeRenderProbe.dragonGlow=true")
    if options.colored_layer:
        args.append("-Drb112.beeRenderProbe.coloredLayer=true")
    if options.layer_data:
        args.append(f"-D{LAYER_DATA_PROPERTY}=true")
    if options.enchanted:
        args.append("-Drb112.beeRenderProbe.enchanted=true")
    args += [f"-Duser.home={home}", f"-Djava.io.tmpdir={tmp}", f"-Djava.library.path={natives}",
            f"-Dorg.lwjgl.librarypath={natives}", f"-Dnet.java.games.input.librarypath={natives}",
            "-Dfile.encoding=UTF-8", "-Dforge.logging.console.level=info", "-cp", ";".join(map(str, cp)),
            forge["mainClass"], "--username", "RBBeeRenderProbe", "--version", forge["id"], "--gameDir", str(profile),
            "--assetsDir", str(assets), "--assetIndex", index, "--uuid", "4ac22b95d1f041f2bcacccb5d5738b33",
            "--accessToken", "0", "--userType", "legacy", "--tweakClass", "net.minecraftforge.fml.common.launcher.FMLTweaker",
            "--versionType", "Forge", "--width", "640", "--height", "480"]
    spec, log, desktop = (root / name for name in ("spec.json", "client.log", "desktop.txt"))
    STOCK["write_json"](spec, {"executable": str(java), "cwd": str(profile), "args": args, "environment": {
        "TMP": str(tmp), "TEMP": str(tmp), "JAVA_TOOL_OPTIONS": "-Djava.net.useSystemProxies=false "
        "-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"}})
    STOCK["write_json"](root / "input-sha256.json", hashes)
    with desktop.open("wb") as out:
        exit_code = subprocess.run([sys.executable, "-B", str(private), str(spec), str(log)], stdin=subprocess.DEVNULL,
                                   stdout=out, stderr=subprocess.STDOUT, timeout=300).returncode
    result, observations = (profile / name for name in ("bee-render-result.txt", "bee-render-observations.tsv"))
    sentinel = result.read_text(encoding="utf-8").strip() if result.is_file() else ""
    frames = sorted((profile / "bee-render-frames").glob("*.png"))
    if (exit_code or not sentinel.startswith("CAPTURED RB112 BEE RENDER ") or len(frames) != 8
            or any(p.name.lower() in {"eula.txt", "server.properties"} for p in profile.rglob("*"))
            or any((profile / "crash-reports").glob("*.txt"))):
        raise ValueError(f"Bee renderer capture did not complete (exit={exit_code}, {sentinel}): {log}")
    data, issues = compare(observations, REFERENCE)
    receipt = {"jvm_exit": exit_code, "capture_sentinel": sentinel, "sha256": hashes,
               "reference": str(REFERENCE), "reference_sha256": sha(REFERENCE, "sha256"),
               "observations": str(observations), "frames": {str(p): sha(p, "sha256") for p in frames}, "species": data,
               "desktop": str(desktop), "log": str(log)}
    if options.flower_moss:
        moss_frames = sorted((profile / "flower-moss-frames").glob("*.png"))
        receipt["flower_moss"] = {path.stem: {"frame": str(path), "sha256": sha(path, "sha256")} for path in moss_frames}
        if (set(receipt["flower_moss"]) != set(FLOWER_MOSS)
                or len({entry["sha256"] for entry in receipt["flower_moss"].values()}) != len(FLOWER_MOSS)):
            issues.append("The renderer did not capture five distinct flower moss species")
    if options.dragon_glow:
        receipt["dragon_glow"], dragon_issues = compare_dragon(profile, sha)
        issues.extend(dragon_issues)
    if options.colored_layer:
        receipt["colored_layer"], colored_issues = compare_colored(profile, sha)
        issues.extend(colored_issues)
    if options.layer_data:
        receipt["layer_data"], layer_issues = compare_layer_data(profile, sha)
        issues.extend(layer_issues)
    if options.enchanted:
        receipt["enchanted"], enchanted_issues = compare_enchanted(profile, sha)
        issues.extend(enchanted_issues)
    receipt.update(status="FAIL" if issues else "PASS", validation_failures=issues)
    STOCK["write_json"](root / "verified-results.json", receipt)
    if issues:
        raise ValueError("; ".join(issues))
    print(f"PASS RB112 BEE RENDER: {root / 'verified-results.json'}")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for arg in ("java", "gradle-home", "installer", "port-jar", "ffd-jar", "probe-jar", "private-launcher", "scratch"):
        cli.add_argument("--" + arg, type=Path, required=True)
    cli.add_argument("--dragon-glow", action="store_true",
                     help="also compare the registered Dragon layer with black/white lightmaps and lit/unlit callers")
    cli.add_argument("--colored-layer", action="store_true",
                     help="also verify the ordinary color pass with nectar, hurt, anger and alpha threshold controls")
    cli.add_argument("--layer-data", action="store_true",
                     help="with --colored-layer, verify R79 fallback and R80 draw order using startup-registered bees")
    cli.add_argument("--enchanted", action="store_true",
                     help="also verify enchanted crystal replacement, fixed samplers, alpha-zero occlusion and caller state")
    cli.add_argument("--flower-moss", action="store_true",
                     help="capture the five mushroom/dungeon species through their registered world renderers")
    try:
        run(cli.parse_args())
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired) as error:
        cli.exit(1, f"{error or 'Invalid pinned client input'}\n")


if __name__ == "__main__":
    main()
