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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** CraftTweaker recipe additions and tombstones, kept outside the optional CRT API package. */
public final class CraftTweakerRecipeOverrides {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Object LOCK = new Object();
    private static final Map<ResourceLocation, JsonObject> ADDITIONS = new LinkedHashMap<>();
    private static final Set<ResourceLocation> REMOVALS = new HashSet<>();
    private static Path root;
    private static boolean loaded;

    private CraftTweakerRecipeOverrides() {}

    public static void configure(Path modConfig) throws IOException {
        synchronized (LOCK) {
            Path next = modConfig.resolve("crafttweaker");
            if (loaded && next.equals(root)) return;
            root = next;
            ADDITIONS.clear();
            REMOVALS.clear();
            ADDITIONS.putAll(readDefinitions(definitionsFile()));
            REMOVALS.addAll(readRemoved(removedFile()));
            loaded = true;
        }
    }

    public static void add(ResourceLocation id, JsonObject recipe) throws IOException {
        synchronized (LOCK) {
            requireConfigured();
            ADDITIONS.put(id, copy(recipe));
            REMOVALS.remove(id);
            writeDefinitions();
            writeRemoved();
        }
    }

    public static void remove(ResourceLocation id) throws IOException {
        synchronized (LOCK) {
            requireConfigured();
            ADDITIONS.remove(id);
            REMOVALS.add(id);
            writeDefinitions();
            writeRemoved();
        }
    }

    /** Returns a recipe map with CRT additions overriding normal resources and tombstones removing IDs. */
    public static Map<ResourceLocation, LegacyDataPacks.Resource> apply(
            Map<ResourceLocation, LegacyDataPacks.Resource> recipes) {
        synchronized (LOCK) {
            if (!loaded) return recipes;
            Map<ResourceLocation, LegacyDataPacks.Resource> result = new LinkedHashMap<>(recipes);
            for (ResourceLocation id : REMOVALS) result.remove(id);
            for (Map.Entry<ResourceLocation, JsonObject> entry : ADDITIONS.entrySet()) {
                result.put(entry.getKey(), LegacyDataPacks.generated("CraftTweaker recipe " + entry.getKey(), entry.getValue()));
            }
            return result;
        }
    }

    private static Path definitionsFile() { return root.resolve("definitions").resolve("recipes.json"); }
    private static Path removedFile() { return root.resolve("removed").resolve("recipes.json"); }

    private static Map<ResourceLocation, JsonObject> readDefinitions(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement value = new JsonParser().parse(reader);
            if (!value.isJsonObject()) throw new IOException("Expected an object in " + file);
            Map<ResourceLocation, JsonObject> result = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : value.getAsJsonObject().entrySet()) {
                ResourceLocation id = id(entry.getKey(), file);
                if (!entry.getValue().isJsonObject()) throw new IOException("Expected a recipe object for " + id + " in " + file);
                result.put(id, copy(entry.getValue().getAsJsonObject()));
            }
            return result;
        } catch (JsonParseException | IllegalStateException invalid) {
            throw new IOException("Invalid CraftTweaker recipe file " + file + ": " + invalid.getMessage(), invalid);
        }
    }

    private static Set<ResourceLocation> readRemoved(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return new HashSet<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement value = new JsonParser().parse(reader);
            if (!value.isJsonArray()) throw new IOException("Expected an array in " + file);
            Set<ResourceLocation> result = new HashSet<>();
            for (JsonElement entry : value.getAsJsonArray()) {
                if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString()) throw new IOException("Expected a recipe ID in " + file);
                result.add(id(entry.getAsString(), file));
            }
            return result;
        } catch (JsonParseException | IllegalStateException invalid) {
            throw new IOException("Invalid CraftTweaker recipe removal file " + file + ": " + invalid.getMessage(), invalid);
        }
    }

    private static void writeDefinitions() throws IOException {
        JsonObject value = new JsonObject();
        for (Map.Entry<ResourceLocation, JsonObject> entry : ADDITIONS.entrySet()) value.add(entry.getKey().toString(), copy(entry.getValue()));
        write(definitionsFile(), JSON.toJson(value));
    }

    private static void writeRemoved() throws IOException {
        List<String> ids = new ArrayList<>();
        for (ResourceLocation id : REMOVALS) ids.add(id.toString());
        Collections.sort(ids);
        write(removedFile(), JSON.toJson(ids));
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

    private static JsonObject copy(JsonObject object) { return new JsonParser().parse(object.toString()).getAsJsonObject(); }

    private static void requireConfigured() {
        if (!loaded || root == null) throw new IllegalStateException("CraftTweaker recipe storage is not configured yet");
    }
}
