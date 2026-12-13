"""Offline R95 proof against an existing R93 Forge/FFD cache; no game or Gradle."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from zipfile import ZipFile


REPO = Path(__file__).resolve().parents[2]
PACKAGE = Path("com/teamresourceful/resourcefulbees")
ADVANCEMENTS = "assets/resourcefulbees/advancements/"
PINS = {
    "forge_mapped": "7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38",
    "forge_srg": "c6fb88527165a8e050c230c6fbf81ae5de048606fce5baec08c9e7989ace5f91",
    "ffd_mapped": "ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7",
    "ffd_official": "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76",
    "r94": "41baf547a4f660e8f2b446613fb2b4a866daffd662e2edfe949b213674a04f43",
}


def sha(path):
    with path.open("rb") as file:
        result = hashlib.sha256()
        for block in iter(lambda: file.read(1024 * 1024), b""):
            result.update(block)
        return result.hexdigest()


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def assets(baseline, out):
    sys.path.insert(0, str(REPO / "tools"))
    import legacy_advancements as gen

    stock, gameplay, recipes = gen.render(changed_stack=False)
    woven, _, _ = gen.render(changed_stack=True)
    check((gameplay, recipes) == (22, 116) and stock.keys() == woven.keys(), "advancement set changed")
    delta = {path for path in stock if stock[path] != woven[path]}
    check(delta == {path for path, _ in gen.R95_CHANGED_STACK_CRITERIA}, "unexpected generator delta")
    check(sum(not path.startswith("recipes/") for path in delta) == 2 and len(delta) == 15, "not 2 + 13 criteria")
    for path, key in gen.R95_CHANGED_STACK_CRITERIA:
        changed = json.loads(woven[path])
        check(changed["criteria"][key]["trigger"] == gen.R95_CHANGED_STACK_TRIGGER, path)
        changed["criteria"][key]["trigger"] = "minecraft:inventory_changed"
        check(changed == json.loads(stock[path]), f"changed more than {path}/{key}'s trigger")
    check(sum(c["trigger"] == "minecraft:inventory_changed"
              for data in woven.values() for c in json.loads(data).get("criteria", {}).values()) == 123,
          "wrong native criterion count")
    for phase, files in (("shipped", gen.render()[0]), ("preview", woven)):
        jar = out / f"{phase}-assets.jar"
        with ZipFile(baseline) as base, ZipFile(jar, "w") as dest:
            for name in base.namelist():
                if not name.endswith((".class", "/")) and not name.startswith(ADVANCEMENTS):
                    dest.writestr(name, base.read(name))
            for name, text in files.items():
                dest.writestr(ADVANCEMENTS + name, text.encode("utf-8"))
    print("Generator preview: 15 trigger-only changes (2 gameplay + 13 recipe-book), 123 criteria still native", flush=True)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("invocation", type=Path, help="existing r93-advancement-tags/green-invocation.json under validation/tmp")
    cli.add_argument("--phase", choices=("all", "stock", "woven", "assets"), default="all")
    args = cli.parse_args()
    invocation = args.invocation.resolve(strict=True)
    scratch = invocation.parents[1] / "r95-inventory-change"
    scratch.mkdir(exist_ok=True)
    out = Path(tempfile.mkdtemp(prefix="audit-", dir=scratch))
    print(f"R95 audit outputs: {out}", flush=True)
    cached = json.loads(invocation.read_bytes())
    original_compile = cached["javac"]
    cp = original_compile[original_compile.index("-classpath") + 1]
    entries = [Path(entry) for entry in cp.split(os.pathsep)]
    forge = next(p for p in entries if p.name.startswith("forge-1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12.jar"))
    ffd = next(p for p in entries if "1637097-9983436_mapped_snapshot_20171003-1.12.jar" in p.name)
    forge_srg = forge.parents[1] / "1.12.2-14.23.5.2859/forge-1.12.2-14.23.5.2859-srg.jar"
    official = invocation.parents[2] / "inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
    baseline = REPO.parent / "ResourcefulBees-Vintage-Forge-1.12.2-r94.jar"
    pins = dict(forge_mapped=forge, forge_srg=forge_srg, ffd_mapped=ffd, ffd_official=official, r94=baseline)
    for key, path in pins.items():
        check(sha(path) == PINS[key], f"wrong {key}: {path}")
    check(all(p.exists() for p in entries), "cache no longer contains the R93 classpath")

    assets(baseline, out)
    classes = out / "classes"
    classes.mkdir()
    config = out / "log4j.xml"
    config.write_bytes(b'<Configuration status="OFF"><Appenders/><Loggers><Root level="off"/></Loggers></Configuration>\n')
    env = {**os.environ, "TEMP": str(out), "TMP": str(out), "TMPDIR": str(out)}
    main_java = REPO / "src/main/java" / PACKAGE
    sources = [main_java / file for file in (
        "advancement/AdvancementPredicates.java", "advancement/ChangedInventoryStackHooks.java",
        "advancement/ChangedInventoryStackTrigger.java", "core/R95InventoryChangeTransformer.java",
        "data/RecipeItemTags.java",
    )] + sorted((REPO / "src/test/java" / PACKAGE / "advancement").glob("Legacy*.java")) + [
        REPO / "src/test/java" / PACKAGE / "advancement/IsolatedForgeChecks.java",
    ] + sorted((Path(__file__).parent / "java" / PACKAGE / "advancement").glob("*.java"))
    commands = {}
    inputs = {str(p): sha(p) for p in (*sources, REPO / "tools/legacy_advancements.py", *pins.values())}

    def invoke(label, command, cwd=out):
        commands[label] = command
        (out / "invocation.json").write_text(json.dumps(dict(commands=commands, inputs=inputs), indent=2) + "\n", encoding="utf-8")
        run = subprocess.run(command, cwd=cwd, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        (out / f"{label}.log").write_bytes(run.stdout)
        text = run.stdout.decode("utf-8", errors="replace").replace("\r\r\n", "\n").replace("\r\n", "\n")
        print(text, end="", flush=True)
        return run.returncode, text

    rc, _ = invoke("javac", [original_compile[0], "-J-XX:-UsePerfData", "-J-Duser.language=en", "-J-Dfile.encoding=UTF-8", f"-J-Djava.io.tmpdir={out}",
                              f"-J-Duser.home={out}", "-encoding", "UTF-8", "-classpath", cp,
                              "-d", str(classes), *map(str, sources)])
    check(rc == 0, "javac failed")
    pkg = "com.teamresourceful.resourcefulbees.advancement."

    def launch(label, assets_name, *params, cwd=out):
        runtime_cp = os.pathsep.join((str(classes), str(out / (assets_name + "-assets.jar")), cp))
        return invoke(label, [cached["java"][0], "-XX:-UsePerfData", "-Xverify:all", f"-Djava.io.tmpdir={out}",
                              f"-Duser.home={out}", f"-Dlog4j.configurationFile={config.as_uri()}",
                              "-cp", runtime_cp, *params], cwd=cwd)

    if args.phase in ("stock", "woven", "all"):
        for phase in (("stock", "woven") if args.phase == "all" else (args.phase,)):
            rc, output = launch(phase, "preview", pkg + "R95InventoryChangeAudit", phase, str(forge), str(forge_srg))
            if phase == "stock":
                check(rc == 1 and "Verified func_75142_b" in output, "expected a native delivery red, not a launch failure")
                check(set(re.findall(r"^\d+\) (\w+)\(", output, re.M)) == STOCK_REDS, "unexpected stock failure(s)")
            else:
                check(rc == 0, "woven delivery fixture failed")
    if args.phase in ("assets", "all"):
        for phase in ("shipped", "preview"):
            rc, _ = launch(phase, phase, "org.junit.runner.JUnitCore", pkg + "LegacyAdvancementsTest", pkg + "LegacyRecipeBookTest", cwd=REPO)
            check(rc == 0, f"{phase} advancement/recipe-book regression failed")


STOCK_REDS = {
    "warmedInventoryDoesNotRescanAfterTagReplacement", "freshChestSeedsOwnedSlotsAndShiftClickSeesOnlyThePlayerSide",
    "closeCatchesTheChangeToWindowZerosAlreadyCachedStack", "fullStackChangeCanBeShareTagEqual",
    "ffdStacklessDiscoveryOnlyCallsNativeListeners", "insertionMergeAndPartialRemovalMatchTheAfterCount",
    "inactiveWindowZeroAndUnmappedSlotsWaitForAnActualObservation", "nestedNativeFailureDoesNotLeakOrEatTheEnclosingObservation",
    "independentPlayersAndNativeDisposeKeepListenersAndViewsSeparate", "actualFfdMenusDeliverOnlyThePlayerSlotsTheyExpose",
    "nativeCommandsObserveActiveSlotsAndIgnoreProbesAndOverflow", "lateClosePollDoesNotReseedAWarmedMenu",
}


if __name__ == "__main__":
    main()
