package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** NeoForge 26.3 recipe conditions whose inputs also exist in this legacy runtime. */
public final class LegacyRecipeConditions {
    private static final String KEY = "neoforge:conditions";
    private static final String VALUE = "neoforge:value";
    private static final int MAX_DEPTH = 64;
    private static final ResourceLocation BIOME_REGISTRY = new ResourceLocation("minecraft", "worldgen/biome");

    private LegacyRecipeConditions() {}

    /** Selects this recipe type's payload without touching the caller's resource or its winning ID. */
    @Nullable
    public static JsonObject select(@Nullable JsonObject recipe, String expectedType) {
        return select(recipe, expectedType, Context.withoutTags());
    }

    @Nullable
    public static JsonObject select(@Nullable JsonObject recipe, String expectedType, Context context) {
        return select(recipe, expectedType, context, Loader::isModLoaded);
    }

    @Nullable
    static JsonObject select(@Nullable JsonObject recipe, String expectedType, Predicate<String> modLoaded) {
        return select(recipe, expectedType, Context.withoutTags(), modLoaded);
    }

    @Nullable
    private static JsonObject select(@Nullable JsonObject recipe, String expectedType, Context context,
                                     Predicate<String> modLoaded) {
        if (recipe == null) return null;
        JsonElement conditions = recipe.get(KEY);
        JsonElement carrier = present(conditions) ? recipe.get(VALUE) : null;
        JsonObject value = !present(carrier) ? recipe : carrier.isJsonObject() ? carrier.getAsJsonObject() : null;

        // All the RB readers share the resource table. Do not claim another serializer's conditions.
        JsonElement type = value == null ? null : value.get("type");
        if (otherValidType(type, expectedType)) return null;

        // The pinned registry loader tests the whole condition tree before decoding the carrier.
        // In particular, an inactive file can have an invalid or absent payload and still masks its ID.
        if (!enabled(recipe, context, modLoaded)) return null;
        if (value == null) throw invalid(VALUE + " must be a recipe object");
        if (!present(conditions) || present(carrier)) return value;
        JsonObject inline = new JsonObject();
        for (Map.Entry<String, JsonElement> property : value.entrySet()) {
            if (!KEY.equals(property.getKey())) inline.add(property.getKey(), property.getValue());
        }
        return inline;
    }

    private static boolean otherValidType(@Nullable JsonElement type, String expectedType) {
        if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()) return false;
        try {
            return !expectedType.equals(BeeTraits.modernId(type.getAsString()).toString());
        } catch (IllegalArgumentException invalidType) {
            // Do not throw before conditions are checked; the recipe decoder owns this error.
            return false;
        }
    }

    private static boolean present(@Nullable JsonElement value) {
        return value != null && !value.isJsonNull();
    }

    static boolean enabled(JsonObject recipe, Predicate<String> modLoaded) {
        return enabled(recipe, Context.withoutTags(), modLoaded);
    }

    private static boolean enabled(JsonObject recipe, Context context, Predicate<String> modLoaded) {
        JsonElement conditions = recipe.get(KEY);
        return !present(conditions) || group(conditions, context, modLoaded, true, 0);
    }

    private static boolean group(JsonElement conditions, Context context, Predicate<String> modLoaded,
                                 boolean requireAll, int depth) {
        if (conditions == null || !conditions.isJsonArray()) throw invalid("Expected a list of conditions");
        boolean result = requireAll;
        for (JsonElement child : conditions.getAsJsonArray()) {
            // Decode every child even if an earlier child already decided the outcome.
            boolean match = test(child, context, modLoaded, depth);
            result = requireAll ? result && match : result || match;
        }
        return result;
    }

    private static boolean test(JsonElement element, Context context, Predicate<String> modLoaded, int depth) {
        if (depth >= MAX_DEPTH) throw invalid("Nested conditions are too deep");
        if (element == null || !element.isJsonObject()) throw invalid("Expected a condition object");
        JsonObject condition = element.getAsJsonObject();
        String type = BeeTraits.modernId(string(condition, "type")).toString();
        switch (type) {
            case "neoforge:always": return true;
            case "neoforge:never": return false;
            case "neoforge:mod_loaded": return modLoaded.test(string(condition, "modid"));
            case "neoforge:registered": return recipeRegistered(condition);
            case "neoforge:tag_empty": return context.recipeTagEmpty(condition, KEY);
            case "neoforge:not": return !test(condition.get("value"), context, modLoaded, depth + 1);
            case "neoforge:and": return group(condition.get("values"), context, modLoaded, true, depth + 1);
            case "neoforge:or": return group(condition.get("values"), context, modLoaded, false, depth + 1);
            default: throw invalid("Unsupported condition " + type);
        }
    }

    private static boolean recipeRegistered(JsonObject condition) {
        ResourceLocation registryId = registryId(condition, KEY);
        if (BIOME_REGISTRY.equals(registryId)) {
            // Require a bound key, not a Forge remap alias or a biome tag.
            ResourceLocation biome = id(condition, "value", KEY);
            return ForgeRegistries.BIOMES.getKeys().contains(biome);
        }
        return projectedRegistered(registryId, condition, KEY);
    }

    private static ResourceLocation registryId(JsonObject condition, String path) {
        return present(condition.get("registry")) ? id(condition, "registry", path) : Registry.ITEM.id;
    }

    private static boolean projectedRegistered(ResourceLocation registryId, JsonObject condition, String path) {
        return registry(registryId, path).registered.test(id(condition, "value", path));
    }

    private static Registry registry(ResourceLocation id, String path) {
        for (Registry registry : Registry.values()) {
            if (registry.id.equals(id)) return registry;
        }
        throw new IllegalArgumentException(path + ".registry: Unsupported registry " + id);
    }

    private static ResourceLocation id(JsonObject condition, String key, String path) {
        String value = string(condition, key, path);
        // The pinned Identifier treats a leading colon as the default namespace.
        try {
            if (value.startsWith("..:")) throw new IllegalArgumentException("Invalid modern ID: " + value);
            return BeeTraits.modernId(value.startsWith(":") ? value.substring(1) : value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(path + "." + key + ": " + invalid.getMessage(), invalid);
        }
    }

    private static String string(JsonObject condition, String key) {
        return string(condition, key, KEY);
    }

    private static String string(JsonObject condition, String key, String path) {
        JsonElement value = condition.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(path + "." + key + ": Expected a string for " + key);
        }
        return value.getAsString();
    }

    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(KEY + ": " + message); }

    /** Only registry types with both a legacy identity and a candidate tag projection. */
    private enum Registry {
        ITEM("item", LegacyItemIds::isRegistered),
        BLOCK("block", id -> LegacyBeeIngredients.spawnBlockIdentity(id) != null),
        FLUID("fluid", LegacyFluidIds::isRegistered),
        ENTITY_TYPE("entity_type", id -> ForgeRegistries.ENTITIES.containsKey(RecipeEntityTags.legacyId(id)));

        final ResourceLocation id;
        final Predicate<ResourceLocation> registered;

        Registry(String name, Predicate<ResourceLocation> registered) {
            this.id = new ResourceLocation("minecraft", name);
            this.registered = registered;
        }
    }

    /** One preparation's resolved tag views; it never reads a published tag or ingredient lookup. */
    public static final class Context {
        private static final Context WITHOUT_TAGS = new Context(Collections.emptyMap(), null);
        private final Map<Registry, Predicate<ResourceLocation>> emptyTags;
        @Nullable private final Predicate<ResourceLocation> emptyBiomeTag;

        private Context(Map<Registry, Predicate<ResourceLocation>> emptyTags,
                        @Nullable Predicate<ResourceLocation> emptyBiomeTag) {
            this.emptyTags = emptyTags;
            this.emptyBiomeTag = emptyBiomeTag;
        }

        /** Standalone readers with no complete tag candidate may still use registration conditions. */
        public static Context withoutTags() { return WITHOUT_TAGS; }

        static Context candidate(RecipeItemTags items, Map<ResourceLocation, Set<ResourceLocation>> blocks,
                                 Map<ResourceLocation, Set<ResourceLocation>> fluids,
                                 Map<ResourceLocation, Set<ResourceLocation>> entities) {
            Map<Registry, Predicate<ResourceLocation>> views = new EnumMap<>(Registry.class);
            views.put(Registry.ITEM, items::isEmpty);
            views.put(Registry.BLOCK, id -> emptyTag(blocks, id));
            views.put(Registry.FLUID, id -> emptyTag(fluids, id));
            views.put(Registry.ENTITY_TYPE, id -> emptyTag(entities, id));
            return new Context(Collections.unmodifiableMap(views), null);
        }

        /** Bind requested tags to actual registry keys, not spawn habitats or aliases. */
        Context withBiomeLayers(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers) {
            Set<ResourceLocation> registered = ForgeRegistries.BIOMES.getKeys();
            Map<ResourceLocation, Boolean> resolvedEmpty = new HashMap<>();
            // A spawn-only tag can reference a projected habitat unavailable to recipes. Unrelated tags must
            // not veto recipe preparation. Resolve only queried roots against this immutable pack snapshot.
            return new Context(emptyTags, id -> !layers.containsKey(id) || resolvedEmpty.computeIfAbsent(id, tag -> {
                try {
                    return LegacyTags.resolveMembership(tag, layers, Collections.emptyMap(), Collections.emptyMap(),
                            member -> registered.contains(member) ? member : null).isEmpty();
                } catch (IOException invalid) {
                    throw new IllegalArgumentException(KEY + ".tag: " + invalid.getMessage(), invalid);
                }
            }));
        }

        private static boolean emptyTag(Map<ResourceLocation, Set<ResourceLocation>> tags, ResourceLocation id) {
            return tags.getOrDefault(id, Collections.emptySet()).isEmpty();
        }

        /** Shared registration projection, without the recipe-only biome lookup. */
        public boolean registered(JsonObject condition, String path) {
            return projectedRegistered(registryId(condition, path), condition, path);
        }

        /** A supported but absent tag is empty; a missing candidate or projection is an error. */
        public boolean tagEmpty(JsonObject condition, String path) {
            return projectedTagEmpty(registryId(condition, path), condition, path);
        }

        private boolean recipeTagEmpty(JsonObject condition, String path) {
            ResourceLocation registry = registryId(condition, path);
            if (BIOME_REGISTRY.equals(registry) && emptyBiomeTag != null) {
                return emptyBiomeTag.test(id(condition, "tag", path));
            }
            return projectedTagEmpty(registry, condition, path);
        }

        private boolean projectedTagEmpty(ResourceLocation registryId, JsonObject condition, String path) {
            Registry registry = registry(registryId, path);
            ResourceLocation tag = id(condition, "tag", path);
            Predicate<ResourceLocation> empty = emptyTags.get(registry);
            if (empty == null) throw new IllegalArgumentException(path + ".registry: No candidate tags for registry " + registry.id);
            return empty.test(tag);
        }
    }
}
