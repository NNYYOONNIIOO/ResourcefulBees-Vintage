package com.teamresourceful.resourcefulbees.loot;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** Server-only compiled form of the exported bee pollen pool, not a general modern loot interpreter. */
public final class BeeDeathLoot {
    public static final String DIRECTORY = "loot_table/entities";
    public static final BeeDeathLoot EMPTY = new BeeDeathLoot(Collections.emptyMap());
    private static final JsonPrimitive ENTITY_TYPE = new JsonPrimitive("minecraft:entity");
    private static final JsonPrimitive ENTITY_TYPE_ALIAS = new JsonPrimitive("entity");
    private static final int MAX_PROVIDER_DEPTH = 32;
    // After removing rolls, require the exact exported pool (no extra fields or entry behavior).
    private static final JsonObject POLLEN_POOL = new JsonParser().parse(
            "{\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"resourcefulbees:pollen\","
                    + "\"condition\":{\"type\":\"resourcefulbees:bee_has_nectar\"},"
                    + "\"modifier\":{\"type\":\"resourcefulbees:random_pollen_recipe\"}}]}").getAsJsonObject();

    private final Map<ResourceLocation, Rolls> pollenTables;

    private BeeDeathLoot(Map<ResourceLocation, Rolls> pollenTables) {
        this.pollenTables = Collections.unmodifiableMap(pollenTables);
    }

    /** The loader strips entities/ from the loot key; donor keys always use the RB namespace. */
    public static ResourceLocation resourceId(ResourceLocation bee) {
        return ResourcefulBees.MOD_ID.equals(bee.getResourceDomain()) ? bee
                : new ResourceLocation(ResourcefulBees.MOD_ID, bee.getResourcePath());
    }

    public static BeeDeathLoot prepare(Map<ResourceLocation, LegacyDataPacks.Resource> winners) throws IOException {
        Map<ResourceLocation, Rolls> active = new HashMap<>();
        for (Map.Entry<ResourceLocation, LegacyDataPacks.Resource> entry : winners.entrySet()) {
            Rolls rolls = prepareTable(entry.getValue());
            if (rolls != null) active.put(entry.getKey(), rolls);
        }
        return active.isEmpty() ? EMPTY : new BeeDeathLoot(active);
    }

    private static Rolls prepareTable(LegacyDataPacks.Resource resource) throws IOException {
        JsonObject table = resource.object();
        JsonElement type = table.remove("type");
        if (type != null && !ENTITY_TYPE.equals(type) && !ENTITY_TYPE_ALIAS.equals(type)) throw unsupported(resource);
        if (table.entrySet().isEmpty()) return null;
        JsonElement pools = table.get("pools");
        if (table.entrySet().size() != 1 || pools == null || !pools.isJsonArray()) throw unsupported(resource);
        JsonArray list = pools.getAsJsonArray();
        if (list.size() == 0) return null;
        if (list.size() != 1 || !list.get(0).isJsonObject()) throw unsupported(resource);

        JsonObject pool = list.get(0).getAsJsonObject();
        JsonElement spec = pool.remove("rolls");
        Rolls rolls = POLLEN_POOL.equals(pool) ? parseRolls(spec, MAX_PROVIDER_DEPTH) : null;
        if (rolls == null) throw unsupported(resource);
        return rolls;
    }

    private static IOException unsupported(LegacyDataPacks.Resource resource) {
        return new IOException("Unsupported bee death loot in " + resource.source()
                + "; expected the /resourcefulbees generate loot pool with inline integer rolls: literal, constant, uniform, binomial or weighted_list"
                + " (with inline float p: literal, constant, uniform or weighted_list), or an empty table"
                + ", optionally with \"type\":\"minecraft:entity\" (or \"entity\")");
    }

    private static Rolls parseRolls(JsonElement spec, int remainingDepth) {
        if (remainingDepth == 0 || spec == null) return null;
        if (!spec.isJsonObject()) return constantRolls(spec);
        JsonObject provider = spec.getAsJsonObject();
        switch (providerType(provider)) {
            case "constant":
            case "minecraft:constant":
                return provider.entrySet().size() == 2 ? constantRolls(provider.get("value")) : null;
            case "uniform":
            case "minecraft:uniform":
                if (provider.entrySet().size() != 3) return null;
                return uniformRolls(parseRolls(provider.get("min"), remainingDepth - 1),
                        parseRolls(provider.get("max"), remainingDepth - 1));
            case "binomial":
            case "minecraft:binomial":
                if (provider.entrySet().size() != 3) return null;
                Rolls n = parseRolls(provider.get("n"), remainingDepth - 1);
                Probability probability = parseProbability(provider.get("p"), remainingDepth - 1);
                return n == null || probability == null ? null : binomialRolls(n, probability);
            case "weighted_list":
            case "minecraft:weighted_list":
                return provider.entrySet().size() == 2
                        ? weightedRolls(provider.get("distribution"), remainingDepth - 1) : null;
            default:
                return null;
        }
    }

    private static String providerType(JsonObject provider) {
        JsonElement type = provider.get("type");
        return type != null && type.isJsonPrimitive() && type.getAsJsonPrimitive().isString() ? type.getAsString() : "";
    }

    private static Rolls constantRolls(JsonElement spec) {
        Integer value = literalInt(spec);
        return value == null ? null : new Rolls(value, value, rng -> value);
    }

    private static Rolls uniformRolls(Rolls min, Rolls max) {
        // Check the widest possible varying pair in long arithmetic, before publishing the snapshot.
        if (min == null || max == null || (long) max.highest - min.lowest + 1 > Integer.MAX_VALUE) return null;
        return new Rolls(min.lowest, Math.max(min.highest, max.highest), rng -> {
            int low = min.sample(rng);
            int high = max.sample(rng);
            // 26.3 evaluates both children before Mth.nextInt, including when it returns low without drawing.
            return low >= high ? low : low + rng.nextInt(high - low + 1);
        });
    }

    private static Rolls weightedRolls(JsonElement spec, int remainingDepth) {
        List<WeightedEntry<Rolls>> choices = parseDistribution(spec, child -> parseRolls(child, remainingDepth));
        if (choices == null) return null;
        int lowest = Integer.MAX_VALUE;
        int highest = Integer.MIN_VALUE;
        for (WeightedEntry<Rolls> choice : choices) {
            lowest = Math.min(lowest, choice.data.lowest);
            highest = Math.max(highest, choice.data.highest);
        }
        return new Rolls(lowest, highest, rng -> pickWeighted(choices, rng).sample(rng));
    }

    private static Probability parseProbability(JsonElement spec, int remainingDepth) {
        // The inline distribution subset of 26.3's ContextFloatProviders.CODEC (not the integer codec).
        if (remainingDepth == 0 || spec == null) return null;
        if (!spec.isJsonObject()) return constantProbability(spec);
        JsonObject provider = spec.getAsJsonObject();
        switch (providerType(provider)) {
            case "constant":
            case "minecraft:constant":
                return provider.entrySet().size() == 2 ? constantProbability(provider.get("value")) : null;
            case "uniform":
            case "minecraft:uniform":
                if (provider.entrySet().size() != 3) return null;
                return uniformProbability(parseProbability(provider.get("min"), remainingDepth - 1),
                        parseProbability(provider.get("max"), remainingDepth - 1));
            case "weighted_list":
            case "minecraft:weighted_list":
                return provider.entrySet().size() == 2
                        ? weightedProbability(provider.get("distribution"), remainingDepth - 1) : null;
            default:
                return null;
        }
    }

    private static Probability constantProbability(JsonElement spec) {
        if (spec == null || !spec.isJsonPrimitive() || !spec.getAsJsonPrimitive().isNumber()) return null;
        float value = spec.getAsFloat();
        return Float.isFinite(value) ? new Probability(value, value, rng -> value) : null;
    }

    private static strictfp Probability uniformProbability(Probability min, Probability max) {
        if (min == null || max == null) return null;
        // Finite interpolation results stay between the bounds (nextFloat() is at most 1 - 2^-24).
        return new Probability(min.lowest, Math.max(min.highest, max.highest), rng -> {
            float low = min.sample(rng);
            float high = max.sample(rng);
            // Mth.nextFloat takes already evaluated bounds; only an ordered pair draws again.
            return low >= high ? low : rng.nextFloat() * (high - low) + low;
        });
    }

    private static Probability weightedProbability(JsonElement spec, int remainingDepth) {
        List<WeightedEntry<Probability>> choices = parseDistribution(spec, child -> parseProbability(child, remainingDepth));
        if (choices == null) return null;
        float lowest = Float.POSITIVE_INFINITY;
        float highest = Float.NEGATIVE_INFINITY;
        for (WeightedEntry<Probability> choice : choices) {
            lowest = Math.min(lowest, choice.data.lowest);
            highest = Math.max(highest, choice.data.highest);
        }
        return new Probability(lowest, highest, rng -> pickWeighted(choices, rng).sample(rng));
    }

    private static <T> List<WeightedEntry<T>> parseDistribution(JsonElement spec, Function<JsonElement, T> parseChild) {
        if (spec == null || !spec.isJsonArray()) return null;
        List<WeightedEntry<T>> choices = new ArrayList<>();
        int total = 0;
        for (JsonElement element : spec.getAsJsonArray()) {
            if (!element.isJsonObject()) return null;
            JsonObject entry = element.getAsJsonObject();
            if (entry.entrySet().size() != 2) return null;
            Integer weight = literalInt(entry.get("weight"));
            if (weight == null || weight < 0 || weight > Integer.MAX_VALUE - total) return null;
            T data = parseChild.apply(entry.get("data"));
            if (data == null) return null;
            if (weight == 0) continue; // Validate but never sample, or include in the output interval.
            total += weight;
            choices.add(new WeightedEntry<>(total, data));
        }
        return choices.isEmpty() ? null : choices;
    }

    private static <T> T pickWeighted(List<WeightedEntry<T>> choices, Random rng) {
        // The codec's list order defines the ticket ranges; even a singleton draws once.
        int ticket = rng.nextInt(choices.get(choices.size() - 1).endExclusive);
        for (WeightedEntry<T> choice : choices) {
            if (ticket < choice.endExclusive) return choice.data;
        }
        throw new AssertionError("Loot distribution ticket out of range");
    }

    private static Rolls binomialRolls(Rolls n, Probability p) {
        int lowest = p.lowest >= 1F ? Math.max(0, n.lowest) : 0;
        int highest = p.highest > 0F ? Math.max(0, n.highest) : 0;
        return new Rolls(lowest, highest, rng -> {
            int trials = n.sample(rng);
            float probability = p.sample(rng); // Once after n, even when there will be no trials.
            if (!Float.isFinite(probability)) throw new ArithmeticException("Nonfinite binomial p");
            int successes = 0;
            // Even p=0 or p=1 consumes one float per trial, with a strict comparison.
            for (int i = 0; i < trials; i++) {
                if (rng.nextFloat() < probability) successes++;
            }
            return successes;
        });
    }

    private static Integer literalInt(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return null;
        try {
            // Do not use getAsInt(), which can truncate fractions or wrap larger numbers.
            return Integer.valueOf(value.getAsString());
        } catch (NumberFormatException notAnIntLiteral) {
            return null;
        }
    }

    public void dropPollen(ResourceLocation bee, BooleanSupplier hasNectar, Random rng, Consumer<ItemStack> drop) {
        if (pollenTables.isEmpty()) return;
        Rolls provider = pollenTables.get(resourceId(bee));
        if (provider == null) return;
        // Roll the count before checking the sole entry; each wet roll samples current recipes independently.
        int rolls;
        try {
            rolls = provider.sample(rng);
        } catch (ArithmeticException invalidSample) {
            // Like ContextIntProvider.getInt at the pool boundary: abandon the whole roll count.
            return;
        }
        for (int i = 0; i < rolls; i++) {
            if (hasNectar.getAsBoolean()) drop.accept(ItemPollen.random(rng));
        }
    }

    @FunctionalInterface
    private interface FloatSampler {
        float sample(Random rng);
    }

    private static final class Probability {
        // Bounds apply to finite returns; the binomial propagates a nonfinite sample instead of returning a count.
        private final float lowest;
        private final float highest;
        private final FloatSampler sampler;

        private Probability(float lowest, float highest, FloatSampler sampler) {
            this.lowest = lowest;
            this.highest = highest;
            this.sampler = sampler;
        }

        private float sample(Random rng) { return sampler.sample(rng); }
    }

    private static final class WeightedEntry<T> {
        private final int endExclusive;
        private final T data;

        private WeightedEntry(int endExclusive, T data) {
            this.endExclusive = endExclusive;
            this.data = data;
        }
    }

    private static final class Rolls {
        // Output bounds are for reload validation only; a fixed result can still consume randomness.
        private final int lowest;
        private final int highest;
        private final ToIntFunction<Random> sampler;

        private Rolls(int lowest, int highest, ToIntFunction<Random> sampler) {
            this.lowest = lowest;
            this.highest = highest;
            this.sampler = sampler;
        }

        private int sample(Random rng) { return sampler.applyAsInt(rng); }
    }
}
