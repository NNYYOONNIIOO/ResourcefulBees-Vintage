package rb26.terrainreference;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import earth.terrarium.olympus.client.components.Widgets;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipFile;

import static rb26.terrainreference.NextFrameRequest.require;

/** Read actual class/mod origins, never infer an input's identity from its filename or metadata alone. */
record LoadedInputs(Map<String, String> versions, Map<String, String> paths, Map<String, String> hashes) {
    private static final String RB_ID = "resourcefulbees";
    private static final String RB_JAR = "resourcefulbees-2.0.1-alpha.1.jar";
    private static final Set<String> JAR_ONLY = Set.of("META-INF/MANIFEST.MF", "META-INF/jarjar/metadata.json",
            "META-INF/jarjar/olympus-neoforge-26.3-1.9.5.jar");
    private static final Map<String, String> MODS = Map.ofEntries(
            Map.entry("minecraft", "26.3"), Map.entry("neoforge", "26.3.0.46-beta"),
            Map.entry(RB_ID, "2.0.1-alpha.1"), Map.entry("olympus", "1.9.5"),
            Map.entry("resourcefullib", "6.0.1"), Map.entry("geckolib", "5.5.7"),
            Map.entry("resourcefulconfig", "6.0.1"), Map.entry("jade", "26.3.1+neoforge"),
            Map.entry("pipez", "1.2.33+26.3"), Map.entry("jei", "31.9.0.56"),
            Map.entry("mezz_config", "0.6.6"), Map.entry(NextReferenceScout.ID, "1.0.0"));
    private static final long MAX_JAR_BYTES = 256L * 1024 * 1024;

    static Path probe(Path game) throws IOException, URISyntaxException {
        Path probe = codeSource(NextReferenceScout.class);
        require(probe.equals(game.resolve("mods").resolve(NextReferenceScout.PROBE_JAR))
                && codeSource(NextFrameRequest.class).equals(probe), "Unexpected loaded next-frame diagnostic source");
        regular(probe);
        return probe;
    }

    static LoadedInputs audit(Path probe, Map<String, String> expected) throws IOException, URISyntaxException {
        var mods = ModList.get();
        var versions = new TreeMap<String, String>();
        for (var info : mods.getMods()) {
            require(versions.put(info.getModId(), info.getVersion().toString()) == null, "Duplicate active mod ID");
        }
        require(MODS.equals(versions), "Unexpected active mod versions: " + versions);
        require(codeSource(NativeTerrain.class).equals(probe) && codeSource(BlindTerrain.class).equals(probe)
                && codeSource(LoadedInputs.class).equals(probe), "Native reader did not come from the next-frame JAR");
        var paths = new TreeMap<String, Path>();
        paths.put("patched", codeSource(NoiseBasedChunkGenerator.class));
        paths.put("neoforge", codeSource(NeoForge.class));
        paths.put("olympus", codeSource(Widgets.class));
        paths.put("probe", probe);
        var hashes = new TreeMap<String, String>();
        for (var entry : paths.entrySet()) {
            hashes.put(entry.getKey(), measured(entry.getValue(), expected.get(entry.getKey())));
        }

        Path classes = codeSource(ResourcefulBees.class);
        Path build = classes.getParent().getParent().getParent();
        Path resources = build.resolve("resources/main");
        require(classes.equals(build.resolve("classes/java/main")) && plainDirectory(classes) && plainDirectory(resources),
                "Expected the active RB source-rebuild classes and resources");
        var rb = mods.getModFileById(RB_ID).getFile().getContents();
        var roots = rb.getContentRoots();
        var actualRoots = new HashSet<Path>();
        for (Path root : roots) actualRoots.add(root.toRealPath());
        require(roots.size() == 2 && actualRoots.equals(Set.of(classes, resources)), "Wrong active RB mod content roots");
        Path rbJar = build.resolve("libs").resolve(RB_JAR);
        hashes.put("rb", measured(rbJar, expected.get("rb")));
        exactSourceSets(rbJar, classes, resources);
        paths.put("rb_classes", classes);
        paths.put("rb_resources", resources);
        var physicalPaths = new TreeMap<String, String>();
        paths.forEach((name, path) -> physicalPaths.put(name, path.toString()));
        return new LoadedInputs(Map.copyOf(versions), Map.copyOf(physicalPaths), Map.copyOf(hashes));
    }

    /** Cross-check both actual FML roots; the host still reruns its independent full preflight. */
    private static void exactSourceSets(Path pinnedRb, Path classes, Path resources) throws IOException {
        try (var jar = new ZipFile(pinnedRb.toFile())) {
            var unseen = new HashSet<String>();
            for (var entries = jar.entries(); entries.hasMoreElements(); ) {
                var item = entries.nextElement();
                if (!item.isDirectory()) require(unseen.add(item.getName()), "Duplicate pinned RB JAR member");
            }
            for (var root : new Path[]{classes, resources}) {
                try (var walk = Files.walk(root)) {
                    var iterator = walk.iterator();
                    while (iterator.hasNext()) {
                        Path file = iterator.next();
                        if (plainDirectory(file)) continue;
                        regular(file);
                        String name = root.relativize(file).toString().replace('\\', '/');
                        require(unseen.remove(name) && !JAR_ONLY.contains(name), "Unexpected/duplicate RB source member: " + name);
                        var entry = jar.getEntry(name);
                        require(entry.getSize() == Files.size(file), "Wrong RB source member size: " + name);
                        try (var stream = jar.getInputStream(entry)) {
                            require(Arrays.equals(stream.readAllBytes(), Files.readAllBytes(file)), "RB source bytes differ: " + name);
                        }
                    }
                }
            }
            require(unseen.equals(JAR_ONLY), "Missing RB source members");
        }
    }

    static String measured(Path path, String pin) throws IOException {
        regular(path);
        long size = Files.size(path);
        require(size > 0 && size <= MAX_JAR_BYTES, "Loaded JAR outside size bounds: " + path);
        var hash = NextFrameRequest.digest();
        long total = 0;
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var chunk = new byte[65536];
            for (int n; (n = stream.read(chunk)) != -1; ) {
                total += n;
                require(total <= size, "Loaded JAR grew during hash: " + path);
                hash.update(chunk, 0, n);
            }
        }
        String actual = HexFormat.of().formatHex(hash.digest());
        require(total == size && actual.equals(pin), "Unexpected loaded JAR bytes: " + path);
        return actual;
    }

    static Path codeSource(Class<?> type) throws IOException, URISyntaxException {
        var source = type.getProtectionDomain().getCodeSource();
        require(source != null && source.getLocation() != null, "No protection-domain source for " + type.getName());
        Path path = Path.of(source.getLocation().toURI());
        require(path.isAbsolute() && path.equals(path.toRealPath()), "Noncanonical code source for " + type.getName());
        return path;
    }

    static void regular(Path path) throws IOException {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath()),
                "Expected a real unlinked file: " + path);
    }

    static boolean plainDirectory(Path path) throws IOException {
        return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath());
    }
}
