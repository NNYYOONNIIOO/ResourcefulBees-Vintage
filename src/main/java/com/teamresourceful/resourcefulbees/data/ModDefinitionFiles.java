package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Startup discovery of external {@code data/<namespace>/resourcefulbees/<kind>/<path>.json} in loaded mods. */
final class ModDefinitionFiles {
    private static final Pattern ENTRY = Pattern.compile("data/([a-z0-9_.-]+)/resourcefulbees/([^/]+)/(.+)\\.json");
    private static final Pattern PATH = Pattern.compile("[a-z0-9_.-]+(?:/[a-z0-9_.-]+)*");

    private ModDefinitionFiles() {}

    static void load(Collection<Path> sources, Set<BundledDefaults.Kind> kinds,
                     Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> definitions) throws IOException {
        if (sources.isEmpty()) return;
        // A file can declare multiple FML mods. Discover it once even if Loader exposes several containers.
        TreeSet<Path> roots = new TreeSet<>();
        for (Path source : sources) if (Files.exists(source)) roots.add(source.toRealPath());
        Map<BundledDefaults.Kind, Map<ResourceLocation, String>> discovered = new EnumMap<>(BundledDefaults.Kind.class);
        Map<String, BundledDefaults.Kind> directories = new HashMap<>();
        for (BundledDefaults.Kind kind : kinds) {
            directories.put(kind.directory, kind);
            discovered.put(kind, new HashMap<>());
        }
        for (Path root : roots) {
            if (Files.isDirectory(root)) loadDirectory(root, directories, definitions, discovered);
            else if (Files.isRegularFile(root) && root.getFileName().toString().matches("(?i).+\\.(jar|zip)")) {
                loadArchive(root, directories, definitions, discovered);
            }
        }
    }

    private static void loadDirectory(Path root, Map<String, BundledDefaults.Kind> directories,
                                      Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> definitions,
                                      Map<BundledDefaults.Kind, Map<ResourceLocation, String>> discovered) throws IOException {
        Path data = root.resolve("data");
        if (!Files.isDirectory(data)) return;
        List<Path> entries;
        try (Stream<Path> walk = Files.walk(data)) {
            entries = walk.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).sorted().collect(Collectors.toList());
        }
        for (Path entry : entries) {
            String name = root.relativize(entry).toString().replace('\\', '/');
            parse(name, root + ":" + name, () -> Files.newBufferedReader(entry, StandardCharsets.UTF_8), directories, definitions, discovered);
        }
    }

    private static void loadArchive(Path path, Map<String, BundledDefaults.Kind> directories,
                                    Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> definitions,
                                    Map<BundledDefaults.Kind, Map<ResourceLocation, String>> discovered) throws IOException {
        try (ZipFile file = new ZipFile(path.toFile())) {
            List<? extends ZipEntry> entries = file.stream().filter(entry -> !entry.isDirectory() && entry.getName().startsWith("data/"))
                    .sorted(Comparator.comparing(ZipEntry::getName)).collect(Collectors.toList());
            for (ZipEntry entry : entries) {
                String name = entry.getName();
                parse(name, path + ":" + name, () -> new InputStreamReader(file.getInputStream(entry), StandardCharsets.UTF_8), directories, definitions, discovered);
            }
        }
    }

    private static void parse(String name, String source, ReaderSource entry, Map<String, BundledDefaults.Kind> directories,
                              Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> definitions,
                              Map<BundledDefaults.Kind, Map<ResourceLocation, String>> discovered) throws IOException {
        Matcher match = ENTRY.matcher(name);
        if (!match.matches()) return;
        BundledDefaults.Kind kind = directories.get(match.group(2));
        if (kind == null) return;
        String path = match.group(3).toLowerCase(Locale.ROOT).replace(' ', '_');
        if (!PATH.matcher(path).matches()) throw new IOException("Invalid external " + kind.directory + " name: " + source);
        String namespace = match.group(1);
        // NBT reads entities and item stacks through 1.12's one-argument ResourceLocation,
        // which discards single-letter namespaces.
        if (namespace.length() == 1) throw new IOException("Forge 1.12 cannot restore NBT for a single-letter namespace: " + source);
        ResourceLocation id = new ResourceLocation(namespace, path + kind.suffix);
        String previous = discovered.get(kind).putIfAbsent(id, source);
        if (previous != null) throw new IOException("Duplicate external " + kind.name().toLowerCase(Locale.ROOT)
                + " " + id + " in " + previous + " and " + source);
        try (Reader json = entry.open()) {
            definitions.get(kind).putIfAbsent(id, BundledDefaults.readObject(json, source));
        }
    }

    @FunctionalInterface
    private interface ReaderSource { Reader open() throws IOException; }
}
