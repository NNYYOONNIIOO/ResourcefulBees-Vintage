package com.teamresourceful.resourcefulbees.solidification;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/** A candidate machine recipe and its resolution context. Neither JSON nor tag collections enter live state. */
public final class MachineRecipeData {
    private static final String MOD = "resourcefulbees";
    private static final Pattern IDENTIFIER = Pattern.compile("(?:[a-z0-9_.-]*:)?[a-z0-9/._-]+");
    private static final ResourceLocation HONEY_TAG = identifier("c:honey", "fluid tag");

    public final ResourceLocation id;
    public final JsonObject json;
    public final boolean bundled;
    private final Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags;

    private MachineRecipeData(ResourceLocation id, JsonObject json, boolean bundled,
                              Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags) {
        this.id = id;
        this.json = json;
        this.bundled = bundled;
        this.fluidTags = fluidTags;
    }

    /** Decodes one type from the winning resources, with the port's existing defaults underneath. */
    public static <T> Map<ResourceLocation, T> read(String directory, String type, String[] defaults,
                                                    Map<ResourceLocation, JsonObject> resources,
                                                    Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags,
                                                    Function<MachineRecipeData, T> decode) throws IOException {
        return read(directory, type, defaults, resources, fluidTags, LegacyRecipeOrder.FILE_ORDER, decode);
    }

    public static <T> Map<ResourceLocation, T> read(String directory, String type, String[] defaults,
                                                    Map<ResourceLocation, JsonObject> resources,
                                                    Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags,
                                                    Comparator<ResourceLocation> order,
                                                    Function<MachineRecipeData, T> decode) throws IOException {
        return read(directory, type, defaults, resources, fluidTags, order, LegacyRecipeConditions.Context.withoutTags(), decode);
    }

    public static <T> Map<ResourceLocation, T> read(String directory, String type, String[] defaults,
                                                    Map<ResourceLocation, JsonObject> resources,
                                                    Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags,
                                                    Comparator<ResourceLocation> order,
                                                    LegacyRecipeConditions.Context conditions,
                                                    Function<MachineRecipeData, T> decode) throws IOException {
        Objects.requireNonNull(resources, "resources");
        Objects.requireNonNull(fluidTags, "fluidTags");
        Map<ResourceLocation, T> recipes = new TreeMap<>(order);
        for (String name : defaults) {
            ResourceLocation id = new ResourceLocation(MOD, directory + "/" + name);
            // A higher-priority file masks the old ID even if it changes type or its conditions fail.
            if (resources.containsKey(id)) continue;
            String path = "/resourcefulbees-port/" + id.getResourcePath() + ".json";
            try (InputStream stream = MachineRecipeData.class.getResourceAsStream(path)) {
                if (stream == null) throw new IOException("Missing " + path);
                JsonObject json = new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                if (!type.equals(identifier(json.get("type"), "type").toString())) throw new IllegalArgumentException("Wrong recipe type");
                T recipe = decode.apply(new MachineRecipeData(id, json, true, fluidTags));
                if (recipe != null) recipes.put(id, recipe);
            } catch (RuntimeException failure) {
                throw invalid(id, failure);
            }
        }
        for (Map.Entry<ResourceLocation, JsonObject> entry : resources.entrySet()) {
            ResourceLocation id = Objects.requireNonNull(entry.getKey(), "recipe id");
            try {
                JsonObject raw = entry.getValue();
                if (raw == null) throw new IllegalArgumentException("Missing recipe JSON");
                JsonObject json = LegacyRecipeConditions.select(raw, type, conditions);
                if (json == null || !type.equals(identifier(json.get("type"), "type").toString())) continue;
                T recipe = decode.apply(new MachineRecipeData(id, json, false, fluidTags));
                if (recipe != null) recipes.put(id, recipe);
            } catch (RuntimeException failure) {
                throw invalid(id, failure);
            }
        }
        return Collections.unmodifiableMap(recipes);
    }

    private static IOException invalid(ResourceLocation id, RuntimeException failure) {
        return new IOException("Invalid recipe data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath()
                + ".json: " + failure.getMessage(), failure);
    }

    /** Resolves the component-free part of NeoForge's FluidIngredient codec against this reload's tags. */
    public Set<Fluid> fluids(JsonElement value) {
        return Collections.unmodifiableSet(readFluids(value));
    }

    private Set<Fluid> readFluids(JsonElement value) {
        Set<Fluid> result = Collections.newSetFromMap(new IdentityHashMap<>());
        if (value != null && value.isJsonArray()) {
            // A compact holder set list contains fluid IDs, not nested predicates or tags.
            if (value.getAsJsonArray().size() == 0) throw new IllegalArgumentException("Empty fluid list");
            for (JsonElement child : value.getAsJsonArray()) addFluid(result, identifier(child, "fluid"));
        } else if (value != null && value.isJsonObject()) {
            JsonObject data = value.getAsJsonObject();
            ResourceLocation type = identifier(data.get("neoforge:ingredient_type"), "neoforge:ingredient_type");
            switch (type.toString()) {
                case "neoforge:compound":
                    try {
                        return combineFluids(data.get("children"), false);
                    } catch (IllegalArgumentException badChildren) {
                        if (absent(data.get("ingredients"))) throw badChildren;
                        return combineFluids(data.get("ingredients"), false);
                    }
                case "neoforge:intersection":
                    return combineFluids(data.get("children"), true);
                case "neoforge:difference":
                    result.addAll(readFluids(data.get("base")));
                    result.removeAll(readFluids(data.get("subtracted")));
                    break;
                default: throw new IllegalArgumentException("Unsupported fluid ingredient " + type);
            }
        } else {
            String reference = string(value, "fluid ingredient");
            if (reference.startsWith("#")) {
                ResourceLocation tag = identifier(reference.substring(1), "fluid tag");
                if (fluidTags.containsKey(tag)) {
                    for (Fluid fluid : fluidTags.get(tag)) result.add(Objects.requireNonNull(fluid, "fluid in #" + tag));
                } else if (tag.equals(HONEY_TAG)) {
                    // The port's #c:honey baseline is the set it can actually accept in its tanks.
                    for (HoneyContent.Variant honey : HoneyContent.variants()) {
                        if (honey.fluid() != null) result.add(honey.fluid());
                    }
                } else throw new IllegalArgumentException("Unknown fluid tag #" + tag);
            } else addFluid(result, identifier(reference, "fluid"));
        }
        return result;
    }

    private Set<Fluid> combineFluids(JsonElement children, boolean all) {
        if (children == null || !children.isJsonArray() || children.getAsJsonArray().size() == 0) {
            throw new IllegalArgumentException("Expected a non-empty list of fluid ingredients");
        }
        Set<Fluid> result = null;
        for (JsonElement child : children.getAsJsonArray()) {
            Set<Fluid> matches = readFluids(child);
            if (result == null) result = matches;
            else if (all) result.retainAll(matches);
            else result.addAll(matches);
        }
        return result;
    }

    private void addFluid(Set<Fluid> result, ResourceLocation id) {
        Fluid fluid = LegacyFluidIds.resolve(id);
        if (fluid != null) result.add(fluid);
        else if (!bundled) throw new IllegalArgumentException("Unavailable fluid " + id);
        // Bundled custom honey (or just its fluid section) may be disabled in the port.
    }

    public static ResourceLocation identifier(JsonElement value, String field) {
        return identifier(string(value, field), field);
    }

    private static ResourceLocation identifier(String value, String field) {
        if (!IDENTIFIER.matcher(value).matches()) throw new IllegalArgumentException("Invalid " + field + " ID " + value);
        int colon = value.indexOf(':');
        // ResourceLocation(String) in 1.12 treats a one-letter namespace such as c: as minecraft:.
        return new ResourceLocation(colon <= 0 ? "minecraft" : value.substring(0, colon), value.substring(colon + 1));
    }

    private static String string(JsonElement value, String field) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a string for " + field);
        }
        return value.getAsString();
    }

    public static JsonObject object(JsonElement value, String field) {
        if (value == null || !value.isJsonObject()) throw new IllegalArgumentException("Expected an object for " + field);
        return value.getAsJsonObject();
    }

    public static boolean absent(@Nullable JsonElement value) { return value == null || value.isJsonNull(); }

    public static int optionalInt(JsonObject json, String field, int min, int max, int fallback) {
        JsonElement value = json.get(field);
        if (absent(value)) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number for " + field);
        }
        // DFU's INT reads a JSON Number via intValue, then applies its codec's bounds.
        int number = value.getAsNumber().intValue();
        if (number < min || number > max) throw new IllegalArgumentException("Out of range " + field + ": " + number);
        return number;
    }
}
