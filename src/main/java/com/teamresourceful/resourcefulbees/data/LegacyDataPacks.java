package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.loot.BeeDeathLoot;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLLog;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads only selected server resource directories; Forge 1.12 has no server ResourceManager for modern packs. */
public final class LegacyDataPacks {
    private static final Pattern SEGMENT = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern JSON = Pattern.compile("data/([a-z0-9_.-]+)/(.+)\\.json");
    private static final String METADATA = "pack.mcmeta";
    private static final int MAX_JSON_BYTES = 1024 * 1024;

    private LegacyDataPacks() {}

    /** Mod source order is low to high. World packs (by filename, last wins) override mod resources. */
    public static Map<String, Map<ResourceLocation, Resource>> load(Collection<Path> modSources, Path worldPacks,
                                                                    String... directories) throws IOException {
        return scan(modSources, worldPacks, Collections.emptySet(), directories).winners;
    }

    /** Select winners and ordered stacks in one pass over the same set of packs. */
    static Snapshot scan(Collection<Path> modSources, Path worldPacks, Set<String> layered,
                         String... replaceable) throws IOException {
        return scan(modSources, worldPacks, false, layered, replaceable);
    }

    static Snapshot scan(Collection<Path> modSources, Path worldPacks, boolean recipePriorities, Set<String> layered,
                         String... replaceable) throws IOException {
        return scan(modSources, worldPacks, recipePriorities, Collections.emptyMap(), layered, replaceable);
    }

    /** The exporter config root is a bottom layer only for registered resourceful-bee death tables. */
    static Snapshot scanWithBeeLoot(Collection<Path> modSources, Path worldPacks, Path configResources,
                                   Set<ResourceLocation> lootKeys, Set<String> layered, String... replaceable) throws IOException {
        Directory loot = new Directory(false, lootKeys::contains);
        Map<String, Directory> configIndex = Collections.singletonMap(BeeDeathLoot.DIRECTORY, loot);
        if (!lootKeys.isEmpty()) indexConfigBeeLoot(configResources, configIndex);
        return scan(modSources, worldPacks, true, configIndex, layered, replaceable);
    }

    private static Snapshot scan(Collection<Path> modSources, Path worldPacks, boolean recipePriorities,
                                 Map<String, Directory> initialIndex, Set<String> layered,
                                 String... replaceable) throws IOException {
        Map<String, Directory> index = new LinkedHashMap<>(initialIndex);
        List<Entry> priorityLayers = recipePriorities ? new ArrayList<>() : null;
        for (String directory : replaceable) addDirectory(index, directory, false);
        for (String directory : layered) addDirectory(index, directory, true);
        try (Archives archives = new Archives()) {
            Set<Path> seen = new HashSet<>();
            for (Path path : modSources) indexPack(path, seen, archives, index, priorityLayers);
            if (isDirectory(worldPacks)) {
                List<Path> packs = children(worldPacks);
                packs.sort(Comparator.comparing(Path::toString));
                for (Path path : packs) indexPack(path, null, archives, index, priorityLayers);
            }
            Map<String, Map<ResourceLocation, Resource>> winners = new LinkedHashMap<>();
            Map<String, Map<ResourceLocation, List<Resource>>> layers = new LinkedHashMap<>();
            for (Map.Entry<String, Directory> directory : index.entrySet()) {
                Map<ResourceLocation, Resource> resources = new LinkedHashMap<>();
                for (Map.Entry<ResourceLocation, Entry> item : directory.getValue().winners.entrySet()) {
                    resources.put(item.getKey(), item.getValue().materialize());
                }
                Map<ResourceLocation, List<Resource>> stacks = new LinkedHashMap<>();
                for (Map.Entry<ResourceLocation, List<Entry>> item : directory.getValue().layers.entrySet()) {
                    List<Resource> stack = new ArrayList<>();
                    for (Entry entry : item.getValue()) stack.add(entry.materialize());
                    stacks.put(item.getKey(), Collections.unmodifiableList(stack));
                }
                if (directory.getValue().layered) layers.put(directory.getKey(), Collections.unmodifiableMap(stacks));
                else winners.put(directory.getKey(), Collections.unmodifiableMap(resources));
            }
            List<Resource> priorities = new ArrayList<>();
            if (priorityLayers != null) for (Entry entry : priorityLayers) {
                try {
                    priorities.add(entry.materialize());
                } catch (IOException invalid) {
                    // Unlike machine recipes and tags, the upstream priority listener skips an unreadable layer.
                    FMLLog.log.warn("Cannot load recipe priorities in {}: {}", entry.source, invalid.getMessage());
                }
            }
            return new Snapshot(winners, layers, priorities);
        }
    }

    private static void addDirectory(Map<String, Directory> index, String directory, boolean layered) {
        if (!validPath(directory)) throw new IllegalArgumentException("Invalid server resource directory: " + directory);
        Directory previous = index.putIfAbsent(directory, new Directory(layered));
        if (previous != null && previous.layered != layered) {
            throw new IllegalArgumentException("Conflicting resource modes for " + directory);
        }
    }

    private static final class Directory {
        private final boolean layered;
        private final Predicate<ResourceLocation> filter;
        private final Map<ResourceLocation, Entry> winners = new LinkedHashMap<>();
        private final Map<ResourceLocation, List<Entry>> layers = new LinkedHashMap<>();

        private Directory(boolean layered) { this(layered, id -> true); }

        private Directory(boolean layered, Predicate<ResourceLocation> filter) {
            this.layered = layered;
            this.filter = filter;
        }

        private boolean accept(ResourceLocation id, Entry entry) {
            if (!filter.test(id)) return false;
            if (layered) layers.computeIfAbsent(id, key -> new ArrayList<>()).add(entry);
            else winners.put(id, entry); // Index before decoding: lower-priority replacements can be malformed.
            return true;
        }
    }

    static final class Snapshot {
        private final Map<String, Map<ResourceLocation, Resource>> winners;
        private final Map<String, Map<ResourceLocation, List<Resource>>> layers;
        private final List<Resource> recipePriorities;

        private Snapshot(Map<String, Map<ResourceLocation, Resource>> winners,
                         Map<String, Map<ResourceLocation, List<Resource>>> layers, List<Resource> recipePriorities) {
            this.winners = Collections.unmodifiableMap(winners);
            this.layers = Collections.unmodifiableMap(layers);
            this.recipePriorities = Collections.unmodifiableList(recipePriorities);
        }

        Map<ResourceLocation, Resource> winners(String directory) { return winners.get(directory); }
        Map<ResourceLocation, List<Resource>> layers(String directory) { return layers.get(directory); }
        List<Resource> recipePriorities() { return recipePriorities; }
    }

    private static void indexPack(Path path, @Nullable Set<Path> seenMods, Archives archives,
                                  Map<String, Directory> index, List<Entry> priorityLayers) throws IOException {
        boolean worldPack = seenMods == null;
        BasicFileAttributes attrs = ordinaryAttributes(path);
        if (attrs == null || !(attrs.isDirectory() || (attrs.isRegularFile() && isArchive(path, worldPack)))) return;
        // Do not let a rejected alias claim the real source's slot in the supplied mod order.
        if (seenMods != null && !seenMods.add(path.toRealPath())) return;
        if (attrs.isDirectory()) {
            List<Path> root = children(path);
            if (worldPack) {
                Path metadata = named(root, METADATA);
                if (!isRegularFile(metadata)) return;
                checkMetadata(fileEntry(metadata));
            }
            Path data = named(root, "data");
            if (isDirectory(data)) indexFiles(path, data, null, index, priorityLayers);
        } else {
            ZipFile zip = archives.open(path);
            ZipEntry metadata = worldPack ? zip.getEntry(METADATA) : null;
            if (worldPack && (metadata == null || metadata.isDirectory())) return;
            List<? extends ZipEntry> entries = zip.stream().filter(e -> !e.isDirectory())
                    .sorted(Comparator.comparing(ZipEntry::getName)).collect(Collectors.toList());
            if (metadata != null) {
                if (entries.stream().filter(entry -> METADATA.equals(entry.getName())).limit(2).count() > 1) {
                    throw duplicate(path, METADATA);
                }
                checkMetadata(zipEntry(path, zip, metadata));
            }
            Set<String> used = new HashSet<>();
            for (ZipEntry entry : entries) {
                String name = entry.getName();
                if (index(name, zipEntry(path, zip, entry), index, priorityLayers) && !used.add(name)) {
                    throw duplicate(path, name);
                }
            }
        }
    }

    private static IOException duplicate(Path archive, String name) {
        return new IOException("Duplicate server resource " + name + " in " + archive);
    }

    private static Entry zipEntry(Path path, ZipFile zip, ZipEntry entry) {
        return new Entry(path + ":" + entry.getName(), () -> zip.getInputStream(entry));
    }

    private static Entry fileEntry(Path path) {
        return new Entry(path.toString(), () -> Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS));
    }

    private static void indexConfigBeeLoot(Path root, Map<String, Directory> index) throws IOException {
        Path data = findPath(root, "data");
        if (isDirectory(data)) indexFiles(root, data, ResourcefulBees.MOD_ID, index, null);
    }

    private static void indexFiles(Path pack, Path data, @Nullable String onlyNamespace, Map<String, Directory> index,
                                   List<Entry> priorityLayers) throws IOException {
        Set<Path> files = new HashSet<>();
        if (!index.isEmpty()) for (Path namespace : children(data)) {
            String name = namespace.getFileName().toString();
            if (!validSegment(name) || (onlyNamespace != null && !onlyNamespace.equals(name))) continue;
            // Unrequested and invalid branches must not affect discovery (including errors during descent).
            for (String directory : index.keySet()) {
                Path root = findPath(namespace, directory);
                if (isDirectory(root)) collectJson(root, files);
            }
        }
        if (priorityLayers != null) {
            Path priorities = findPath(pack, LegacyRecipeOrder.PRIORITY_FILE);
            if (isRegularFile(priorities)) files.add(priorities);
        }
        // Preserve the previous directory-pack enumeration order, including across namespaces.
        List<Path> sorted = new ArrayList<>(files);
        sorted.sort(Comparator.comparing(Path::toString));
        for (Path file : sorted) {
            StringJoiner name = new StringJoiner("/");
            for (Path part : pack.relativize(file)) name.add(part.toString());
            index(name.toString(), fileEntry(file), index, priorityLayers);
        }
    }

    private static void collectJson(Path root, Set<Path> files) throws IOException {
        Deque<Path> pending = new ArrayDeque<>();
        pending.push(root);
        while (!pending.isEmpty()) {
            for (Path child : children(pending.pop())) {
                String name = child.getFileName().toString();
                if (!validSegment(name)) continue;
                BasicFileAttributes attrs = ordinaryAttributes(child);
                if (attrs == null) continue;
                if (attrs.isDirectory()) pending.push(child);
                else if (attrs.isRegularFile() && name.endsWith(".json")) files.add(child);
            }
        }
    }

    private static boolean index(String name, Entry entry, Map<String, Directory> index, List<Entry> priorityLayers) {
        if (priorityLayers != null && LegacyRecipeOrder.PRIORITY_FILE.equals(name)) {
            priorityLayers.add(entry);
            return true;
        }
        Matcher match = JSON.matcher(name);
        if (!match.matches() || !validPath(match.group(1)) || !validPath(match.group(2))) return false;
        boolean used = false;
        for (Map.Entry<String, Directory> directory : index.entrySet()) {
            String prefix = directory.getKey() + "/";
            if (!match.group(2).startsWith(prefix)) continue;
            ResourceLocation id = new ResourceLocation(match.group(1), match.group(2).substring(prefix.length()));
            if (directory.getValue().accept(id, entry)) used = true;
        }
        return used;
    }

    private static boolean validPath(String path) {
        for (String segment : path.split("/", -1)) {
            if (!validSegment(segment)) return false;
        }
        return true;
    }

    private static boolean validSegment(String segment) {
        return SEGMENT.matcher(segment).matches() && !".".equals(segment) && !"..".equals(segment);
    }

    private static void checkMetadata(Entry metadata) throws IOException {
        JsonObject raw = metadata.read();
        if (!raw.has("pack") || !raw.get("pack").isJsonObject()) throw new IOException("Missing pack object in " + metadata.source);
    }

    private static List<Path> children(Path root) throws IOException {
        try (Stream<Path> files = Files.list(root)) {
            return files.collect(Collectors.toList());
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    @Nullable
    private static Path named(List<Path> children, String literal) {
        for (Path child : children) if (literal.equals(child.getFileName().toString())) return child;
        return null;
    }

    @Nullable
    private static Path findPath(Path root, String relative) throws IOException {
        Path path = root;
        for (String segment : relative.split("/")) {
            if (!isDirectory(path)) return null;
            // Resolve by the listed spelling, not by the host file system's case or alias rules.
            path = named(children(path), segment);
        }
        return path;
    }

    @Nullable
    private static BasicFileAttributes ordinaryAttributes(@Nullable Path path) throws IOException {
        if (path == null) return null;
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            // Windows junctions report both isDirectory and isOther, not isSymbolicLink.
            return attrs.isSymbolicLink() || attrs.isOther() ? null : attrs;
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    private static boolean isDirectory(@Nullable Path path) throws IOException {
        BasicFileAttributes attrs = ordinaryAttributes(path);
        return attrs != null && attrs.isDirectory();
    }

    private static boolean isRegularFile(@Nullable Path path) throws IOException {
        BasicFileAttributes attrs = ordinaryAttributes(path);
        return attrs != null && attrs.isRegularFile();
    }

    private static boolean isArchive(Path file, boolean worldPack) {
        String name = file.getFileName().toString();
        // The 26.3 world PackDetector tests the literal suffix before opening the archive.
        if (worldPack) return name.endsWith(".zip");
        String normalized = name.toLowerCase(Locale.ROOT);
        return normalized.endsWith(".zip") || normalized.endsWith(".jar");
    }

    /** Read one selected config file, without indexing adjacent domains or following links under its root. */
    @Nullable
    public static Resource readConfigFile(Path root, String relative) throws IOException {
        if (!validPath(relative)) throw new IllegalArgumentException("Invalid config resource path: " + relative);
        Path file = findPath(root, relative);
        return isRegularFile(file) ? fileEntry(file).materialize() : null;
    }

    static Resource bundled(String path) throws IOException {
        return new Entry("bundled " + path, () -> {
            InputStream stream = LegacyDataPacks.class.getResourceAsStream(path);
            if (stream == null) throw new IOException("Missing " + path);
            return stream;
        }).materialize();
    }

    static Resource generatedTag(ResourceLocation id, List<ResourceLocation> members) {
        JsonArray values = new JsonArray();
        members.forEach(member -> values.add(member.toString()));
        JsonObject raw = new JsonObject();
        raw.add("values", values);
        return new Resource("generated item tag " + id, raw);
    }

    static Resource generated(String source, JsonObject raw) {
        return new Resource(source, new JsonParser().parse(raw.toString()).getAsJsonObject());
    }

    public static final class Resource {
        private final String source;
        private final JsonObject raw;

        private Resource(String source, JsonObject raw) {
            this.source = source;
            this.raw = raw;
        }

        public String source() { return source; }
        public JsonObject object() { return new JsonParser().parse(raw.toString()).getAsJsonObject(); }
    }

    @FunctionalInterface
    private interface StreamOpener { InputStream open() throws IOException; }

    private static final class Entry {
        private final String source;
        private final StreamOpener stream;

        private Entry(String source, StreamOpener stream) {
            this.source = source;
            this.stream = stream;
        }

        private Resource materialize() throws IOException { return new Resource(source, read()); }

        private JsonObject read() throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = stream.open()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (bytes.size() + count > MAX_JSON_BYTES) throw new IOException("Server resource is too large: " + source);
                    bytes.write(buffer, 0, count);
                }
            } catch (IOException failure) {
                throw new IOException("Cannot read server resource " + source + ": " + failure.getMessage(), failure);
            }
            try (Reader reader = new InputStreamReader(new ByteArrayInputStream(bytes.toByteArray()), StandardCharsets.UTF_8.newDecoder())) {
                return BundledDefaults.readObject(reader, source);
            }
        }
    }

    private static final class Archives implements AutoCloseable {
        private final List<ZipFile> opened = new ArrayList<>();

        private ZipFile open(Path path) throws IOException {
            try {
                ZipFile zip = new ZipFile(path.toFile());
                opened.add(zip);
                return zip;
            } catch (IOException failure) {
                throw new IOException("Cannot open server resource pack " + path, failure);
            }
        }

        @Override public void close() throws IOException {
            IOException first = null;
            for (ZipFile zip : opened) {
                try { zip.close(); }
                catch (IOException failure) {
                    if (first == null) first = failure;
                    else first.addSuppressed(failure);
                }
            }
            if (first != null) throw first;
        }
    }
}
