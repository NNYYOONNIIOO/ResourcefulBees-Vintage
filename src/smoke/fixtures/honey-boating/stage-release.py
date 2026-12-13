"""Prepare a private desktop launch spec for the stock 1.12.2 Forge client (Windows, no downloads)."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import stat
import zipfile

HERE = Path(__file__).resolve().parent
MINECRAFT = "1.12.2"
FORGE = "1.12.2-14.23.5.2859"
# The unmodified (SRG) release used by the Forge probes, not ForgeGradle's mapped JAR.
FFD_VERSION = "1.7.1"
FFD_FILE_ID = 9983436
FFD_FILE = f"farmers-future-delight-{FFD_FILE_ID}.jar"
FFD_SHA256 = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76"


def sha(path, algorithm):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, algorithm).hexdigest()


def pinned_ffd(path: Path) -> Path:
    actual = sha(path, "sha256")
    if actual != FFD_SHA256:
        raise ValueError(f"Expected the original unmapped FFD {FFD_VERSION} (Curse Maven {FFD_FILE_ID}); "
                         f"got SHA-256 {actual} for {path}")
    return path


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


def cached_jar(gradle, maven, name, digest=None):
    group, module, version = maven.split("/")
    repo_path = Path(*group.split("."), module, version)
    direct = gradle / "caches/forge_gradle/maven_downloader" / repo_path / name
    candidates = [direct, *(gradle / "caches/modules-2/files-2.1" / maven).glob("*/" + name)]
    for jar in candidates:
        if jar.is_file() and (not digest or sha(jar, "sha1") == digest):
            return jar.resolve()
    raise ValueError(f"Missing pinned local library {maven}/{name}")


def forge_coordinate(artifact):
    group, module, version = artifact["name"].split(":")
    return f"{group}/{module}/{version}", f"{module}-{version}.jar"


def stock_cached_jar(gradle, download):
    parts = Path(download["path"]).parts
    maven = "/".join((".".join(parts[:-3]), *parts[-3:-1]))
    return cached_jar(gradle, maven, parts[-1], download["sha1"])


def applies(rule):
    os = rule.get("os", {})
    # Fixed Minecraft manifest only checks the OS name on this profile.
    if set(os) - {"name"} or "features" in rule:
        raise ValueError(f"Unknown rule for the pinned Windows profile: {rule}")
    return os.get("name", "windows") == "windows"


def windows_entry(dependency):
    rules = dependency.get("rules", [])
    allow = not rules
    for rule in rules:
        if applies(rule):
            allow = rule["action"] == "allow"
    return allow


def organize(gradle, installer, client_run):
    cache = gradle / "caches/forge_gradle"
    mc = cache / "minecraft_repo/versions" / MINECRAFT
    stock = json.loads((mc / "version.json").read_text(encoding="utf-8"))
    assert stock["id"] == MINECRAFT
    client_jar = mc / "client.jar"
    assert sha(client_jar, "sha1") == stock["downloads"]["client"]["sha1"]
    with zipfile.ZipFile(installer) as installer_zip:
        forge = json.loads(installer_zip.read("version.json"))
    assert forge["inheritsFrom"] == MINECRAFT and forge["id"] == FORGE.replace("-", "-forge-", 1)
    assert forge["mainClass"] == "net.minecraft.launchwrapper.Launch"
    forge_libraries = []
    for dependency in forge["libraries"]:
        maven, jar_name = forge_coordinate(dependency)
        digest = dependency.get("downloads", {}).get("artifact", {}).get("sha1")
        if dependency["name"] == "net.minecraftforge:forge:" + FORGE:
            jar_name = jar_name.removesuffix(".jar") + "-universal.jar"
        forge_libraries.append(cached_jar(gradle, maven, jar_name, digest))
    overriding = {":".join(dep["name"].split(":")[:2]) for dep in forge["libraries"]}
    libraries, native_archives = [], []
    for dep in stock["libraries"]:
        if not windows_entry(dep) or ":".join(dep["name"].split(":")[:2]) in overriding:
            continue
        if "natives" in dep:
            classifier = dep["natives"]["windows"].replace("${arch}", "64")
            native = stock_cached_jar(gradle, dep["downloads"]["classifiers"][classifier])
            native_archives.append(native)
        if "artifact" in dep["downloads"]:
            libraries.append(stock_cached_jar(gradle, dep["downloads"]["artifact"]))
    natives = client_run.parent / "natives"
    natives.mkdir()
    for native in native_archives:
        with zipfile.ZipFile(native) as archive:
            for info in archive.infolist():
                if not re.fullmatch(r"[A-Za-z0-9_.-]+\.dll", info.filename, re.IGNORECASE):
                    continue
                p = natives / info.filename
                data = archive.read(info)
                if p.exists() and p.read_bytes() != data:
                    raise ValueError(f"Conflicting native library {p.name}")
                p.write_bytes(data)
    assert any(natives.glob("lwjgl*.dll"))
    asset_cache = cache / "assets"
    index = stock["assetIndex"]["id"]
    assert sha(asset_cache / "indexes" / (index + ".json"), "sha1") == stock["assetIndex"]["sha1"]
    entries = forge_libraries + libraries + [client_jar]
    return list(dict.fromkeys(entries)), natives, asset_cache, index, forge


def stage(jar, release_mods, name, *, reuse_input=False):
    """Stage a fresh mod name; opt in to hard links only for immutable inputs."""
    output = release_mods / name
    with zipfile.ZipFile(jar) as z:
        if z.testzip():
            raise ValueError(f"Bad ZIP entry in {jar}")
    if reuse_input and not (getattr(jar.stat(), "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_READONLY):
        try:
            output.hardlink_to(jar)
        except FileExistsError:
            raise
        except OSError:
            # Different volume or no hard-link support: copy only into the disposable instance.
            pass
        else:
            return output
    # Never overwrite a staged path, which could itself be a hard link to a pinned input.
    with jar.open("rb") as source, output.open("xb") as target:
        shutil.copyfileobj(source, target)
    return output


def main():
    args = argparse.ArgumentParser(description=__doc__)
    for path in ('java', 'gradle-home', 'installer', 'resourceful-jar', 'ffd-jar', 'probe-jar', 'scratch'):
        args.add_argument('--' + path, required=True, type=Path)
    opt = args.parse_args()
    scratch = opt.scratch.resolve()
    if scratch.exists() or any((parent / ".git").exists() for parent in scratch.parents):
        args.error('Use a new scratch folder outside Git')
    try:
        pinned_ffd(opt.ffd_jar)
    except (OSError, ValueError) as exc:
        args.error(str(exc))
    with zipfile.ZipFile(opt.resourceful_jar) as z:
        manifest = z.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
        if "FMLCorePluginContainsFMLMod: true" not in manifest or "HoneyBoatCorePlugin" not in manifest:
            args.error('Resourceful Bees JAR did not declare its release core plugin')
    run = scratch / 'client'
    mods = run / 'mods'
    mods.mkdir(parents=True)
    pinned_mods = [stage(opt.resourceful_jar, mods, "resourcefulbees-port.jar"),
                   stage(opt.ffd_jar, mods, FFD_FILE, reuse_input=True),
                   stage(opt.probe_jar, mods, "rb-honey-boating-release-probe.jar")]
    shutil.copytree(HERE / 'honey', run / 'config/resourcefulbees/honey')
    cp, native, asset_dir, asset_index, forge = organize(opt.gradle_home.resolve(strict=True), opt.installer, run)
    cmd = ['-Xmx2G', f'-Djava.library.path={native}', f'-Dorg.lwjgl.librarypath={native}',
           f'-Dnet.java.games.input.librarypath={native}', '-Dforge.logging.console.level=info', '-cp',
           ';'.join(map(str, cp)), forge['mainClass'], '--username', 'RBHoneyBoatTest', '--version', forge['id'],
           '--gameDir', str(run), '--assetsDir', str(asset_dir), '--assetIndex', asset_index,
           '--uuid', '4ac22b95d1f041f2bcacccb5d5738b33', '--accessToken', '0', '--userType', 'legacy',
           '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    for mode in ('write', 'read'):
        write_json(scratch / (mode + '-spec.json'), {'executable': str(opt.java.resolve(strict=True)),
                   'cwd': str(run), 'args': [f'-Dresourcefulbees.smoke.honeyBoat={mode}', *cmd],
                   'environment': {'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 '
                                   '-Dhttp.proxyPort=1 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1'}})
    write_json(scratch / 'inputs.json', {str(p): sha(p, 'sha256') for p in [*pinned_mods, *cp]})


if __name__ == '__main__':
    main()
