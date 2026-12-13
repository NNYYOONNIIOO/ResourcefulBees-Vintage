package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.util.ResourceLocation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** The archived built-in definitions and selected optional bundles, before Forge registry resolution. */
public final class BundledDefaults {
    private static final String ROOT = "/resourcefulbees-port/defaults/";
    private static final Set<Kind> MOD_STARTUP_KINDS = Collections.unmodifiableSet(EnumSet.of(Kind.BEE, Kind.HONEY, Kind.HONEYCOMB));
    private static final Pattern PATH_SEGMENT = Pattern.compile("[A-Za-z0-9_. -]+");

    public enum Kind {
        BEE("bees", "_bee"),
        HONEY("honey", ""),
        HONEYCOMB("honeycombs", ""),
        TRAIT("traits", "", "bee_traits");

        final String directory;
        final String configDirectory;
        final String suffix;

        Kind(String directory, String suffix) {
            this(directory, suffix, directory);
        }

        Kind(String directory, String suffix, String configDirectory) {
            this.directory = directory;
            this.suffix = suffix;
            this.configDirectory = configDirectory;
        }
    }

    @FunctionalInterface
    interface Resources {
        InputStream open(String absolutePath) throws IOException;
    }

    private final Map<Kind, Map<ResourceLocation, JsonObject>> definitions;
    private final Map<Kind, Set<ResourceLocation>> bundledIds;
    private final boolean devBeesEnabled;
    private final boolean supporterBeesEnabled;

    private BundledDefaults(Map<Kind, Map<ResourceLocation, JsonObject>> definitions,
                            Map<Kind, Set<ResourceLocation>> bundledIds, boolean devBeesEnabled, boolean supporterBeesEnabled) {
        this.definitions = definitions;
        this.bundledIds = bundledIds;
        this.devBeesEnabled = devBeesEnabled;
        this.supporterBeesEnabled = supporterBeesEnabled;
    }

    /** Reads only the default_* directories; the game passes the startup config explicitly. */
    public static BundledDefaults load() throws IOException {
        return load(BundledDefaults.class::getResourceAsStream);
    }

    public static BundledDefaults load(boolean dev, boolean supporter) throws IOException {
        return load(BundledDefaults.class::getResourceAsStream, dev, supporter);
    }

    static BundledDefaults load(Resources resources) throws IOException {
        return load(resources, false, false);
    }

    public static BundledDefaults loadStartup(Path modConfig, boolean generate, boolean dev, boolean supporter) throws IOException {
        return loadStartup(modConfig, generate, dev, supporter, Collections.emptyList());
    }

    public static BundledDefaults loadStartup(Path modConfig, boolean generate, boolean dev, boolean supporter,
                                                  Collection<Path> modSources) throws IOException {
        return load(BundledDefaults.class::getResourceAsStream, dev, supporter, modConfig, generate, modSources);
    }

    private static BundledDefaults load(Resources resources, boolean dev, boolean supporter) throws IOException {
        return load(resources, dev, supporter, null, false, Collections.emptyList());
    }

    private static BundledDefaults load(Resources resources, boolean dev, boolean supporter, Path modConfig, boolean generate,
                                        Collection<Path> modSources) throws IOException {
        Map<Kind, Map<ResourceLocation, JsonObject>> definitions = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) {
            definitions.put(kind, new LinkedHashMap<>());
        }
        Map<Kind, Map<ResourceLocation, String>> origins = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) {
            origins.put(kind, new LinkedHashMap<>());
        }
        loadIndex(resources, "", "default_", definitions, origins);
        Map<Kind, Set<ResourceLocation>> bundledIds = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) {
            bundledIds.put(kind, new LinkedHashSet<>(definitions.get(kind).keySet()));
            if (definitions.get(kind).isEmpty()) {
                throw new IOException("No bundled definitions for default_" + kind.directory);
            }
        }
        if (modConfig != null) {
            for (Kind kind : Kind.values()) {
                Path directory = modConfig.resolve(kind.configDirectory);
                Files.createDirectories(directory);
                if (generate) copyDefaultFiles(resources, directory, origins.get(kind));
                definitions.get(kind).clear();
                origins.get(kind).clear();
            }
        }
        if (dev) loadIndex(resources, "dev/", "dev_", definitions, origins);
        if (supporter) loadIndex(resources, "supporter/", "", definitions, origins);
        for (Kind kind : Kind.values()) {
            Set<ResourceLocation> ids = bundledIds.get(kind);
            ids.addAll(definitions.get(kind).keySet()); // fixed defaults + enabled optional definitions, before user data
            bundledIds.put(kind, Collections.unmodifiableSet(ids));
        }
        if (modConfig != null) {
            for (Kind kind : Kind.values()) {
                LocalDefinitionFiles.load(modConfig.resolve(kind.configDirectory), kind, definitions.get(kind));
            }
        }
        // In 26.3 mod-provided traits are server resource packs, not ModDataDiscovery's startup definitions.
        ModDefinitionFiles.load(modSources, MOD_STARTUP_KINDS, definitions);
        if (modConfig != null) CraftTweakerDefinitionOverrides.apply(modConfig, definitions);
        for (Kind kind : Kind.values()) {
            definitions.put(kind, Collections.unmodifiableMap(definitions.get(kind)));
        }
        return new BundledDefaults(Collections.unmodifiableMap(definitions), Collections.unmodifiableMap(bundledIds),
                dev, supporter);
    }

    /** Re-read the fixed optional bundles and editable traits without rewriting any config or opening the startup registries. */
    static Map<ResourceLocation, JsonObject> loadLocalTraits(Path modConfig, boolean dev, boolean supporter) throws IOException {
        Map<ResourceLocation, JsonObject> traits = new LinkedHashMap<>();
        Map<Kind, Map<ResourceLocation, JsonObject>> definitions = Collections.singletonMap(Kind.TRAIT, traits);
        Map<Kind, Map<ResourceLocation, String>> origins = Collections.singletonMap(Kind.TRAIT, new LinkedHashMap<>());
        Resources resources = BundledDefaults.class::getResourceAsStream;
        if (dev) loadIndex(resources, "dev/", "dev_", definitions, origins);
        if (supporter) loadIndex(resources, "supporter/", "", definitions, origins);
        Path directory = modConfig.resolve(Kind.TRAIT.configDirectory);
        if (Files.isDirectory(directory)) LocalDefinitionFiles.load(directory, Kind.TRAIT, traits);
        return traits;
    }

    private static void copyDefaultFiles(Resources resources, Path directory, Map<ResourceLocation, String> sources) throws IOException {
        for (String path : sources.values()) {
            String filename = path.substring(path.lastIndexOf('/') + 1);
            try (InputStream stream = resources.open(ROOT + path)) {
                if (stream == null) throw new IOException("Missing bundled definition: " + path);
                Files.copy(stream, directory.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void loadIndex(Resources resources, String group, String prefix,
                                  Map<Kind, Map<ResourceLocation, JsonObject>> definitions,
                                  Map<Kind, Map<ResourceLocation, String>> origins) throws IOException {
        try (BufferedReader index = reader(resources, ROOT + group + "defaults.index")) {
            String path;
            while ((path = index.readLine()) != null) {
                String[] parts = path.split("/", -1);
                for (String part : parts) {
                    if (!PATH_SEGMENT.matcher(part).matches() || ".".equals(part) || "..".equals(part)) {
                        throw new IOException("Invalid bundled default path: " + path);
                    }
                }
                String name = parts[parts.length - 1];
                if (parts.length < 2 || name.length() <= 5 || !name.endsWith(".json")) {
                    throw new IOException("Invalid bundled default path: " + path);
                }
                Kind kind = kind(parts[0], prefix, group + path);
                if (!definitions.containsKey(kind)) continue;
                String stem = name.substring(0, name.length() - 5).toLowerCase(Locale.ROOT).replace(' ', '_');
                ResourceLocation id = new ResourceLocation(ResourcefulBees.MOD_ID, stem + kind.suffix);
                path = group + path;
                String existing = origins.get(kind).putIfAbsent(id, path);
                if (existing != null) {
                    throw new IOException("Duplicate bundled " + kind + " ID " + id + ": " + existing + " and " + path);
                }
                definitions.get(kind).put(id, readObject(resources, ROOT + path));
            }
        }
    }

    public boolean devBeesEnabled() { return devBeesEnabled; }
    public boolean supporterBeesEnabled() { return supporterBeesEnabled; }

    /** Fixed default IDs and enabled optional IDs, even when their copies are loaded from config. */
    public boolean isBundled(Kind kind, ResourceLocation id) { return bundledIds.get(kind).contains(id); }

    public Set<ResourceLocation> ids(Kind kind) {
        return definitions.get(kind).keySet();
    }

    /** Gives callers a detached object so decoders cannot modify the catalog or drop sections. */
    public Optional<JsonObject> definition(Kind kind, ResourceLocation id) {
        JsonObject raw = definitions.get(kind).get(id);
        return raw == null ? Optional.empty() : Optional.of(new JsonParser().parse(raw.toString()).getAsJsonObject());
    }

    private static Kind kind(String directory, String prefix, String path) throws IOException {
        for (Kind kind : Kind.values()) {
            if ((prefix + kind.directory).equals(directory)) {
                return kind;
            }
        }
        throw new IOException("Unknown bundled default category: " + path);
    }

    private static JsonObject readObject(Resources resources, String path) throws IOException {
        try (BufferedReader input = reader(resources, path)) {
            return readObject(input, path);
        }
    }

    static JsonObject readObject(Reader input, String source) throws IOException {
        try {
            JsonElement json = new JsonParser().parse(input);
            if (!json.isJsonObject()) throw new IOException("Expected JSON object in " + source);
            return json.getAsJsonObject();
        } catch (JsonParseException invalid) {
            throw new IOException("Invalid bee catalog JSON in " + source + ": " + invalid.getMessage(), invalid);
        }
    }

    private static BufferedReader reader(Resources resources, String path) throws IOException {
        InputStream stream = resources.open(path);
        if (stream == null) {
            throw new IOException("Missing bundled resource: " + path);
        }
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }
}
