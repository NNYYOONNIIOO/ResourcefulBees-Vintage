package com.teamresourceful.resourcefulbees.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Persistent definition files written by the optional CraftTweaker integration.
 *
 * <p>The files are deliberately independent of CraftTweaker itself. This keeps startup
 * registration deterministic: a ZS script writes its definition, and the next Minecraft
 * restart loads it through the same path as ordinary local JSON definitions.</p>
 */
public final class CraftTweakerDefinitionOverrides {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String ROOT = "crafttweaker";
    private static final Object LOCK = new Object();

    private CraftTweakerDefinitionOverrides() {}

    public static void add(Path modConfig, BundledDefaults.Kind kind, ResourceLocation id, JsonObject definition)
            throws IOException {
        synchronized (LOCK) {
            Map<ResourceLocation, JsonObject> entries = readDefinitions(definitionsFile(modConfig, kind));
            entries.put(id, copy(definition));
            writeDefinitions(definitionsFile(modConfig, kind), entries);
            Set<ResourceLocation> removed = readRemoved(removedFile(modConfig, kind));
            if (removed.remove(id)) writeRemoved(removedFile(modConfig, kind), removed);
        }
    }

    public static void remove(Path modConfig, BundledDefaults.Kind kind, ResourceLocation id)
            throws IOException {
        synchronized (LOCK) {
            Map<ResourceLocation, JsonObject> entries = readDefinitions(definitionsFile(modConfig, kind));
            if (entries.remove(id) != null) writeDefinitions(definitionsFile(modConfig, kind), entries);
            Set<ResourceLocation> removed = readRemoved(removedFile(modConfig, kind));
            if (removed.add(id)) writeRemoved(removedFile(modConfig, kind), removed);
        }
    }

    /** Applies persisted ZS additions first, then tombstones, after normal mod/config data. */
    public static void apply(Path modConfig, Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> definitions)
            throws IOException {
        synchronized (LOCK) {
            for (BundledDefaults.Kind kind : BundledDefaults.Kind.values()) {
                Map<ResourceLocation, JsonObject> entries = definitions.get(kind);
                if (entries == null) continue;
                entries.putAll(readDefinitions(definitionsFile(modConfig, kind)));
                for (ResourceLocation id : readRemoved(removedFile(modConfig, kind))) entries.remove(id);
            }
        }
    }

    private static Path definitionsFile(Path modConfig, BundledDefaults.Kind kind) {
        return modConfig.resolve(ROOT).resolve("definitions").resolve(kind.configDirectory + ".json");
    }

    private static Path removedFile(Path modConfig, BundledDefaults.Kind kind) {
        return modConfig.resolve(ROOT).resolve("removed").resolve(kind.configDirectory + ".json");
    }

    private static Map<ResourceLocation, JsonObject> readDefinitions(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement root = new JsonParser().parse(reader);
            if (!root.isJsonObject()) throw new IOException("Expected an object in " + file);
            Map<ResourceLocation, JsonObject> result = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
                ResourceLocation id = id(entry.getKey(), file);
                if (!entry.getValue().isJsonObject()) {
                    throw new IOException("Expected a definition object for " + id + " in " + file);
                }
                result.put(id, copy(entry.getValue().getAsJsonObject()));
            }
            return result;
        } catch (JsonParseException | IllegalStateException invalid) {
            throw new IOException("Invalid CraftTweaker definition file " + file + ": " + invalid.getMessage(), invalid);
        }
    }

    private static Set<ResourceLocation> readRemoved(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return new HashSet<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement root = new JsonParser().parse(reader);
            if (!root.isJsonArray()) throw new IOException("Expected an array in " + file);
            Set<ResourceLocation> result = new HashSet<>();
            for (JsonElement entry : root.getAsJsonArray()) {
                if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString()) {
                    throw new IOException("Expected a resource ID in " + file);
                }
                result.add(id(entry.getAsString(), file));
            }
            return result;
        } catch (JsonParseException | IllegalStateException invalid) {
            throw new IOException("Invalid CraftTweaker removal file " + file + ": " + invalid.getMessage(), invalid);
        }
    }

    private static void writeDefinitions(Path file, Map<ResourceLocation, JsonObject> entries) throws IOException {
        JsonObject root = new JsonObject();
        for (Map.Entry<ResourceLocation, JsonObject> entry : entries.entrySet()) {
            root.add(entry.getKey().toString(), copy(entry.getValue()));
        }
        write(file, JSON.toJson(root));
    }

    private static void writeRemoved(Path file, Set<ResourceLocation> ids) throws IOException {
        List<String> sorted = new ArrayList<>();
        for (ResourceLocation id : ids) sorted.add(id.toString());
        Collections.sort(sorted);
        write(file, JSON.toJson(sorted));
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            writer.write(text);
            writer.newLine();
        }
    }

    private static ResourceLocation id(String value, Path source) throws IOException {
        try {
            return new ResourceLocation(value);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid resource ID " + value + " in " + source, invalid);
        }
    }

    private static JsonObject copy(JsonObject object) {
        return new JsonParser().parse(object.toString()).getAsJsonObject();
    }
}
