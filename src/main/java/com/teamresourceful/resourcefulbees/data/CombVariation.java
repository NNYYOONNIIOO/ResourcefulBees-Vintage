package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/** The four hive and apiary fallback rules from 26.3 OutputVariation. */
public final class CombVariation {
    private static final Pattern IDENTIFIER = Pattern.compile("(?:[a-z0-9_.-]*:)?[a-z0-9/._-]*");

    private final ResourceLocation id;
    private final Map<HiveTier, Output> hives = new EnumMap<>(HiveTier.class);
    private final Map<ApiaryTier, Output> apiaries = new EnumMap<>(ApiaryTier.class);

    private CombVariation(ResourceLocation id, @Nullable Output comb, @Nullable Output block,
                          Map<HiveTier, Output> hiveOverrides, Map<ApiaryTier, Output> apiaryOverrides) {
        this.id = id;
        Output last = comb;
        if (last == null && hiveOverrides.isEmpty()) throw new IllegalArgumentException("No default comb or hive output for " + id);
        for (HiveTier tier : HiveTier.values()) {
            last = hiveOverrides.getOrDefault(tier, last);
            if (last != null) hives.put(tier, last);
        }
        last = null;
        for (ApiaryTier tier : ApiaryTier.values()) {
            if (apiaryOverrides.containsKey(tier)) last = apiaryOverrides.get(tier);
            else if (last == null || apiaryOverrides.isEmpty()) {
                Output fallback = tier.outputsBlock() ? block : comb;
                if (fallback == null) throw new IllegalArgumentException("Missing default output for apiary tier " + tier.number() + " of " + id);
                last = new Output(fallback.template.withCount(tier.quantity()));
            }
            apiaries.put(tier, last);
        }
    }

    public static List<CombVariation> load(BundledDefaults defaults, ResourceLocation definition) {
        JsonObject raw = defaults.definition(BundledDefaults.Kind.HONEYCOMB, definition)
                .orElseThrow(() -> new IllegalArgumentException("Unknown honeycomb definition " + definition));
        JsonElement variations = raw.get("variations");
        if (variations == null || !variations.isJsonArray()) return Collections.emptyList();
        List<CombVariation> result = new ArrayList<>();
        boolean malformed = false;
        for (JsonElement entry : variations.getAsJsonArray()) {
            try {
                CombVariation variation = entry.isJsonObject() ? decode(entry.getAsJsonObject()) : null;
                if (variation == null) malformed = true;
                else result.add(variation);
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("Invalid variation in " + definition + ": " + entry, invalid);
            }
        }
        // The 26.3 list codec defaults the whole field, not just the malformed row.
        return malformed ? Collections.emptyList() : Collections.unmodifiableList(result);
    }

    @Nullable private static CombVariation decode(JsonObject json) {
        // Validate every declared output even when a row cannot participate: do not silently discard a bad component patch.
        Output comb = readDefault(json.get("defaultComb"));
        Output block = readDefault(json.get("defaultCombBlock"));
        Map<HiveTier, Output> hiveOverrides = readMap(json.get("hiveCombs"), HiveTier.class);
        Map<ApiaryTier, Output> apiaryOverrides = readMap(json.get("apiaryCombs"), ApiaryTier.class);
        JsonElement key = json.get("identifier");
        // Identifier.CODEC requires a string with valid characters; 1.12 ResourceLocation would lowercase it.
        if (key == null || !key.isJsonPrimitive() || !key.getAsJsonPrimitive().isString()) return null;
        String name = key.getAsString();
        return IDENTIFIER.matcher(name).matches()
                ? new CombVariation(BeeSelector.parseId(name), comb, block, hiveOverrides, apiaryOverrides) : null;
    }

    private static <T extends Enum<T>> Map<T, Output> readMap(@Nullable JsonElement object, Class<T> type) {
        Map<T, Output> entries = new EnumMap<>(type);
        if (object == null || object.isJsonNull()) return entries;
        for (Map.Entry<String, JsonElement> entry : object.getAsJsonObject().entrySet()) {
            String tierName = entry.getKey();
            ResourceLocation tier = tierName.contains(":") ? BeeSelector.parseId(tierName) : new ResourceLocation(ResourcefulBees.MOD_ID, tierName);
            if (!tier.getResourceDomain().equals(ResourcefulBees.MOD_ID) || !tier.getResourcePath().matches("t[1-4]")) {
                throw new IllegalArgumentException("Unsupported tier " + tier);
            }
            T key = type.getEnumConstants()[tier.getResourcePath().charAt(1) - '1'];
            if (entries.put(key, new Output(LegacyStackTemplate.readOutput(entry.getValue()))) != null) throw new IllegalArgumentException("Duplicate tier " + tier);
        }
        return entries;
    }

    @Nullable private static Output readDefault(@Nullable JsonElement entry) {
        if (entry == null || entry.isJsonNull()) return null;
        return new Output(LegacyStackTemplate.readOutput(entry).withCount(1));
    }

    public ResourceLocation id() { return id; }
    @Nullable public Output hive(HiveTier tier) { return hives.get(tier); }
    public Output apiary(ApiaryTier tier) { return apiaries.get(tier); }

    public static final class Output {
        public final ResourceLocation item;
        public final int count;

        private final LegacyStackTemplate template;

        private Output(LegacyStackTemplate template) {
            this.template = template;
            this.item = template.itemId();
            this.count = template.count();
        }

        public ItemStack create(Function<ResourceLocation, ItemStack> lookup) {
            return template.createOutput(lookup);
        }
    }
}
