package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.util.ResourceLocation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 26.3 loads ordinary JSON files and ZIPs by their basename, after both optional packs. */
final class LocalDefinitionFiles {
    private LocalDefinitionFiles() {}

    static void load(Path directory, BundledDefaults.Kind kind, Map<ResourceLocation, JsonObject> definitions) throws IOException {
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(directory)) {
            paths = walk.filter(Files::isRegularFile).sorted().collect(Collectors.toList());
        }
        // Resourceful Lib streams loose files first and archives second. Forge deliberately
        // orders each pass so that duplicate normalized basenames are reproducible on both sides.
        for (Path path : paths) {
            String name = path.getFileName().toString();
            if (name.endsWith(".json")) {
                try (BufferedReader input = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    loadEntry(definitions, kind, name, input, path.toString());
                }
            }
        }
        for (Path path : paths) {
            if (!path.getFileName().toString().endsWith(".zip")) continue;
            try (ZipFile zip = new ZipFile(path.toFile())) {
                List<? extends ZipEntry> entries = zip.stream().filter(e -> !e.isDirectory() && e.getName().endsWith(".json"))
                        .sorted(Comparator.comparing(ZipEntry::getName)).collect(Collectors.toList());
                for (ZipEntry entry : entries) {
                    String name = entry.getName().substring(entry.getName().lastIndexOf('/') + 1);
                    try (InputStream stream = zip.getInputStream(entry);
                         BufferedReader input = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                        loadEntry(definitions, kind, name, input, path + ":" + entry.getName());
                    }
                }
            }
        }
    }

    private static void loadEntry(Map<ResourceLocation, JsonObject> definitions, BundledDefaults.Kind kind,
                                  String filename, BufferedReader reader, String source) throws IOException {
        String stem = filename.substring(0, filename.indexOf('.')).toLowerCase(Locale.ROOT).replace(' ', '_');
        if (!stem.matches("[a-z0-9_-]+")) throw new IOException("Invalid " + kind.directory + " name in " + source);
        ResourceLocation id = new ResourceLocation(ResourcefulBees.MOD_ID, stem + kind.suffix);
        JsonObject raw = BundledDefaults.readObject(reader, source);
        JsonObject previous = definitions.putIfAbsent(id, raw);
        // Upstream TraitSetup.addTrait rejects a duplicate instead of retaining the first one.
        if (kind == BundledDefaults.Kind.TRAIT && previous != null) {
            throw new IOException("Duplicate trait definition: " + id + " in " + source);
        }
    }
}
