package com.teamresourceful.resourcefulbees.trade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.ToIntFunction;

/** Projects the five beekeeper ranks from bundled definitions and the world pack stack. */
final class BeekeeperTradeTable {
    static final int LEVELS = 5;
    private static final String ROOT = "/resourcefulbees-port/trades/";
    private static final String BEEKEEPER = "resourcefulbees:beekeeper/";
    private static final int MAX_TAG_DEPTH = 128;
    private static final int MAX_BINOMIAL_TRIALS = 64;
    static final int LEGACY_PACKET_LIMIT = 255;

    private final List<Level> levels;

    private BeekeeperTradeTable(List<Level> levels) {
        this.levels = levels;
    }

    static BeekeeperTradeTable load() {
        return load(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
    }

    static BeekeeperTradeTable load(Map<ResourceLocation, LegacyDataPacks.Resource> sets,
                                    Map<ResourceLocation, LegacyDataPacks.Resource> offers,
                                    Map<ResourceLocation, List<LegacyDataPacks.Resource>> tagLayers) {
        return load(sets, offers, tagLayers, BeekeeperExportedTrades.EMPTY);
    }

    static BeekeeperTradeTable load(Map<ResourceLocation, LegacyDataPacks.Resource> sets,
                                    Map<ResourceLocation, LegacyDataPacks.Resource> offers,
                                    Map<ResourceLocation, List<LegacyDataPacks.Resource>> tagLayers,
                                    BeekeeperExportedTrades exported) {
        Resources resources = new Resources(offers, tagLayers, exported);
        List<Level> levels = new ArrayList<>(LEVELS);
        int maxOffers = 0;
        for (int rank = 1; rank <= LEVELS; rank++) {
            ResourceLocation id = id(BEEKEEPER + "level_" + rank);
            try {
                JsonObject set = winner(BeekeeperProfession.TRADE_SETS, id, sets);
                if (set == null) {
                    // A missing rank must never refill from another rank.
                    levels.add(new Level(Count.fixed(0), null, false, Collections.emptyList()));
                    continue;
                }
                fields(set, "trades", "amount", "allow_duplicates", "random_sequence");
                if (!set.has("amount")) throw new IllegalArgumentException("Missing amount");
                Count amount = Count.read(set.get("amount"), 0);
                boolean duplicates = flag(set, "allow_duplicates", false);
                ResourceLocation sequence = set.has("random_sequence") ? id(string(set.get("random_sequence"))) : null;
                List<Trade> trades = resources.resolveSet(set.get("trades"));
                // The old merchant packet sends its offer count as one byte. Refuse to publish
                // a configuration that could overflow a master's list rather than truncating it.
                int potential = duplicates && !trades.isEmpty() ? amount.max : Math.min(amount.max, trades.size());
                if (potential > LEGACY_PACKET_LIMIT - maxOffers) {
                    throw new IllegalArgumentException("Maximum offers across all ranks exceeds " + LEGACY_PACKET_LIMIT);
                }
                maxOffers += potential;
                levels.add(new Level(amount, sequence == null ? null : sequence.toString(), duplicates, trades));
            } catch (RuntimeException e) {
                LegacyDataPacks.Resource override = sets.get(id);
                String source = override == null ? "bundled" : override.source();
                throw new IllegalArgumentException("Invalid beekeeper trade set " + id + " at " + source + ": " + e.getMessage(), e);
            }
        }
        return new BeekeeperTradeTable(levels);
    }

    private static Trade loadTrade(ResourceLocation id, JsonObject data, String source) {
        try {
            fields(data, "wants", "additional_wants", "gives", "max_uses", "xp", "reputation_discount",
                    "given_item_modifier", "given_item_modifiers");
            Stack wants = Stack.read(data.getAsJsonObject("wants"), false);
            Stack additional = data.has("additional_wants") ? Stack.read(data.getAsJsonObject("additional_wants"), false) : null;
            Stack gives = Stack.readResult(data.get("gives"));
            // The fixed 26.3 codec reads only the singular field. Some bundled JSON still has
            // the old plural field: preserve those resource bytes but do not execute their modifier.
            List<CountModifier> modifiers = data.has("given_item_modifier")
                    ? modifiers(data.get("given_item_modifier")) : Collections.emptyList();
            // VillagerTrade codec defaults, not the different TradeData authoring defaults.
            Count uses = Count.read(data.get("max_uses"), 4);
            Count xp = Count.read(data.get("xp"), 1);
            Discount discount = Discount.read(data.get("reputation_discount"));
            return new Trade(id.toString(), wants, additional, gives, modifiers, uses, xp, discount);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid beekeeper trade " + id + " at " + source + ": " + e.getMessage(), e);
        }
    }

    private static List<CountModifier> modifiers(JsonElement value) {
        if (!value.isJsonArray()) return Collections.singletonList(modifier(value.getAsJsonObject()));
        List<CountModifier> modifiers = new ArrayList<>();
        for (JsonElement entry : value.getAsJsonArray()) modifiers.add(modifier(entry.getAsJsonObject()));
        return Collections.unmodifiableList(modifiers);
    }

    private static CountModifier modifier(JsonObject data) {
        fields(data, "type", "count", "add");
        if (!"minecraft:set_count".equals(id(string(data.get("type"))).toString()) || !data.has("count")) {
            throw new IllegalArgumentException("Expected a set_count modifier with a count");
        }
        return new CountModifier(modifierCount(data.get("count")), flag(data, "add", false));
    }

    private static ToIntFunction<Random> modifierCount(JsonElement value) {
        // Binomial is local to set_count; its operands are literals or explicit constants.
        if (value.isJsonObject()) {
            JsonObject provider = value.getAsJsonObject();
            if ("minecraft:binomial".equals(id(string(provider.get("type"))).toString())) {
                fields(provider, "type", "n", "p");
                int trials = integer(binomialConstant(provider.get("n")), 0);
                if (trials > MAX_BINOMIAL_TRIALS) {
                    throw new IllegalArgumentException("Binomial n exceeds " + MAX_BINOMIAL_TRIALS);
                }
                BigDecimal p = numeric(binomialConstant(provider.get("p"))).getAsBigDecimal();
                if (p.signum() < 0 || p.compareTo(BigDecimal.ONE) > 0) {
                    throw new IllegalArgumentException("Binomial p must be in [0, 1]");
                }
                float chance = p.floatValue();
                return random -> {
                    int successes = 0;
                    // The fixed 26.3 consumer draws once per trial, even when p is zero or one.
                    for (int i = 0; i < trials; i++) {
                        if (random.nextFloat() < chance) successes++;
                    }
                    return successes;
                };
            }
        }
        return Count.read(value, 1)::roll;
    }

    private static JsonElement binomialConstant(JsonElement value) {
        if (value == null || !value.isJsonObject()) return value;
        JsonObject constant = value.getAsJsonObject();
        String type = id(string(constant.get("type"))).toString();
        if (!"minecraft:constant".equals(type)) {
            throw new IllegalArgumentException("Unsupported binomial operand provider " + type);
        }
        fields(constant, "type", "value");
        return constant.get("value"); // The caller still requires a number, never another provider.
    }

    Level level(int rank) {
        return levels.get(rank - 1);
    }

    /** A rejected candidate still leaves the pool; try another until enough offers exist or the pool is empty. */
    <T> List<T> select(int rank, Random random, BiFunction<Trade, Random, T> buildOffer) {
        if (rank < 1 || rank > levels.size()) return Collections.emptyList();
        Level level = level(rank);
        List<Trade> remaining = new ArrayList<>(level.trades);
        List<T> offers = new ArrayList<>();
        int amount = level.amount.roll(random);
        while (offers.size() < amount && !remaining.isEmpty()) {
            int draw = random.nextInt(remaining.size());
            T offer = buildOffer.apply(remaining.get(draw), random);
            if (offer != null) offers.add(offer);
            if (offer == null || !level.allowDuplicates) remaining.remove(draw);
        }
        return offers;
    }

    private static final class Resources {
        private final Map<ResourceLocation, LegacyDataPacks.Resource> offers;
        private final Map<ResourceLocation, List<LegacyDataPacks.Resource>> tagLayers;
        private final BeekeeperExportedTrades exported;
        private final Map<ResourceLocation, Trade> trades = new HashMap<>();
        private final Map<ResourceLocation, Set<Trade>> tags = new HashMap<>();

        private Resources(Map<ResourceLocation, LegacyDataPacks.Resource> offers,
                          Map<ResourceLocation, List<LegacyDataPacks.Resource>> tagLayers, BeekeeperExportedTrades exported) {
            this.offers = offers;
            this.tagLayers = tagLayers;
            this.exported = exported;
        }

        private List<Trade> resolveSet(JsonElement reference) {
            if (reference != null && reference.isJsonArray()) {
                List<Trade> trades = new ArrayList<>();
                for (JsonElement value : reference.getAsJsonArray()) trades.add(trade(id(string(value)), true));
                return trades;
            }
            String value = string(reference);
            if (value.startsWith("#")) return new ArrayList<>(tag(id(value.substring(1)), true, new LinkedHashSet<>()));
            return Collections.singletonList(trade(id(value), true));
        }

        private Trade trade(ResourceLocation id, boolean required) {
            if (!trades.containsKey(id)) {
                LegacyDataPacks.Resource override = offers.get(id);
                JsonObject entry = winner(BeekeeperProfession.TRADES, id, offers);
                String source = override == null ? "bundled" : override.source();
                if (entry == null) {
                    LegacyDataPacks.Resource fallback = exported.trade(id);
                    if (fallback != null) {
                        entry = fallback.object();
                        source = fallback.source();
                    }
                }
                trades.put(id, entry == null ? null : loadTrade(id, entry, source));
            }
            Trade trade = trades.get(id);
            if (required && trade == null) throw new IllegalArgumentException("Missing villager_trade " + id);
            return trade;
        }

        private Set<Trade> tag(ResourceLocation id, boolean required, Set<ResourceLocation> visiting) {
            if (tags.containsKey(id)) return tags.get(id);
            if (visiting.size() == MAX_TAG_DEPTH || !visiting.add(id)) {
                throw new IllegalArgumentException("Cyclic or too deeply nested villager_trade tag " + id);
            }
            try {
                List<TagEntry> entries = new ArrayList<>();
                JsonObject base = bundled(BeekeeperProfession.TRADE_TAGS, id);
                JsonObject generated = exported.tag(id);
                List<LegacyDataPacks.Resource> layers = tagLayers.getOrDefault(id, Collections.emptyList());
                if (generated == null && base == null && layers.isEmpty()) {
                    if (required) throw new IllegalArgumentException("Missing villager_trade tag " + id);
                    return Collections.emptySet();
                }
                if (generated != null) collectTag(entries, generated);
                if (base != null) collectTag(entries, base);
                for (LegacyDataPacks.Resource layer : layers) {
                    try { collectTag(entries, layer.object()); }
                    catch (RuntimeException invalid) {
                        throw new IllegalArgumentException("Invalid villager_trade tag " + id + " at " + layer.source(), invalid);
                    }
                }
                Set<Trade> resolved = new LinkedHashSet<>();
                for (TagEntry entry : entries) {
                    if (entry.tag) {
                        Set<Trade> members = tag(entry.id, entry.required, visiting);
                        if (entry.remove) resolved.removeAll(members);
                        else resolved.addAll(members);
                    } else {
                        Trade trade = trade(entry.id, entry.required);
                        if (trade != null) {
                            if (entry.remove) resolved.remove(trade);
                            else resolved.add(trade);
                        }
                    }
                }
                tags.put(id, resolved);
                return resolved;
            } finally {
                visiting.remove(id);
            }
        }
    }

    private static void collectTag(List<TagEntry> entries, JsonObject layer) {
        fields(layer, "values", "replace", "remove");
        if (flag(layer, "replace", false)) entries.clear();
        for (JsonElement value : layer.getAsJsonArray("values")) entries.add(new TagEntry(value, false));
        if (layer.has("remove")) {
            for (JsonElement value : layer.getAsJsonArray("remove")) entries.add(new TagEntry(value, true));
        }
    }

    private static final class TagEntry {
        final ResourceLocation id;
        final boolean tag, required, remove;

        TagEntry(JsonElement entry, boolean remove) {
            String value;
            boolean required = true;
            if (entry.isJsonObject()) {
                JsonObject object = entry.getAsJsonObject();
                fields(object, "id", "required");
                value = string(object.get("id"));
                required = flag(object, "required", true);
            } else {
                value = string(entry);
            }
            this.tag = value.startsWith("#");
            this.id = id(tag ? value.substring(1) : value);
            this.required = !remove && required; // NeoForge removals never require a missing entry.
            this.remove = remove;
        }
    }

    private static JsonObject winner(String directory, ResourceLocation id, Map<ResourceLocation, LegacyDataPacks.Resource> overrides) {
        LegacyDataPacks.Resource override = overrides.get(id);
        if (override == null) return bundled(directory, id);
        try { return override.object(); }
        catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid " + directory + " " + id + " at " + override.source(), invalid);
        }
    }

    private static JsonObject bundled(String directory, ResourceLocation id) {
        if (!id.toString().startsWith(BEEKEEPER)) return null;
        // The archived main and generated trees do not overlap in these directories.
        String path = directory + "/" + id.getResourcePath() + ".json";
        try (InputStream main = BeekeeperTradeTable.class.getResourceAsStream(ROOT + "main/" + path);
             InputStream generated = BeekeeperTradeTable.class.getResourceAsStream(ROOT + "generated/" + path)) {
            if (main != null && generated != null) throw new IllegalArgumentException("Duplicate bundled trade resource " + path);
            InputStream input = main != null ? main : generated;
            if (input == null) return null;
            Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
            return new JsonParser().parse(reader).getAsJsonObject();
        } catch (IOException | JsonParseException e) {
            throw new IllegalArgumentException("Cannot read bundled trade resource " + path, e);
        }
    }

    private static ResourceLocation id(String input) {
        if (!input.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+")) throw new IllegalArgumentException("Invalid trade ID " + input);
        ResourceLocation id = new ResourceLocation(input);
        for (String segment : id.getResourcePath().split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("Invalid trade ID " + input);
            }
        }
        return id;
    }

    private static String string(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a trade identifier");
        }
        return value.getAsString();
    }

    private static boolean flag(JsonObject object, String name, boolean fallback) {
        if (!object.has(name)) return fallback;
        JsonElement value = object.get(name);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Expected a boolean for " + name);
        }
        return value.getAsBoolean();
    }

    static void fields(JsonObject object, String... allowed) {
        for (java.util.Map.Entry<String, JsonElement> field : object.entrySet()) {
            boolean known = false;
            for (String key : allowed) known |= key.equals(field.getKey());
            if (!known) throw new IllegalArgumentException("Unsupported trade field " + field.getKey());
        }
    }

    private static JsonElement numeric(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number");
        }
        return value;
    }

    private static int integer(JsonElement value, int minimum) {
        int number = numeric(value).getAsBigDecimal().intValueExact(); // Upstream also encodes whole values as 3.0, etc.
        if (number < minimum) throw new IllegalArgumentException("Count below " + minimum + ": " + number);
        return number;
    }

    static final class Level {
        final Count amount;
        final String randomSequence;
        final boolean allowDuplicates;
        final List<Trade> trades;

        private Level(Count amount, String randomSequence, boolean allowDuplicates, List<Trade> trades) {
            this.amount = amount;
            this.randomSequence = randomSequence;
            this.allowDuplicates = allowDuplicates;
            this.trades = Collections.unmodifiableList(trades);
        }
    }

    static final class Trade {
        final String id;
        final Stack wants, additional, gives;
        final Count uses, xp;
        private final Discount discount;
        private final List<CountModifier> modifiers;

        private Trade(String id, Stack wants, Stack additional, Stack gives, List<CountModifier> modifiers,
                      Count uses, Count xp, Discount discount) {
            this.id = id;
            this.wants = wants;
            this.additional = additional;
            this.gives = gives;
            this.modifiers = modifiers;
            this.uses = uses;
            this.xp = xp;
            this.discount = discount;
        }

        float rollDiscount(Random random) {
            return discount.roll(random);
        }

        int resultCount(Random random) {
            int count = gives.count.roll(random);
            for (CountModifier modifier : modifiers) {
                long base = modifier.add ? count : 0;
                count = (int) Math.min(Integer.MAX_VALUE, base + modifier.count.applyAsInt(random));
            }
            return count;
        }
    }

    private static final class CountModifier {
        final ToIntFunction<Random> count;
        final boolean add;

        CountModifier(ToIntFunction<Random> count, boolean add) {
            this.count = count;
            this.add = add;
        }
    }

    static final class Stack {
        final String item;
        final Count count;
        final JsonObject components;

        private Stack(String item, Count count, JsonObject components) {
            this.item = item;
            this.count = count;
            this.components = components;
        }

        private static Stack readResult(JsonElement value) {
            if (value != null && value.isJsonObject()) return read(value.getAsJsonObject(), true);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                // ItemStackTemplate.CODEC also accepts a bare item ID: one item, no component patch.
                return new Stack(id(value.getAsString()).toString(), Count.fixed(1), null);
            }
            throw new IllegalArgumentException("Expected an item ID or stack object for gives");
        }

        private static Stack read(JsonObject data, boolean result) {
            if (result) fields(data, "id", "count", "components");
            else fields(data, "id", "count");
            String item = id(string(data.get("id"))).toString();
            return new Stack(item, Count.read(data.get("count"), 1), data.getAsJsonObject("components"));
        }
    }

    /** The context-free, non-negative subset of the published reputation_discount float provider. */
    @FunctionalInterface
    private interface Discount {
        float roll(Random random);

        static Discount read(JsonElement value) {
            if (value == null) return random -> 0F;
            try {
                return readProvider(value, true);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("Invalid reputation_discount: " + invalid.getMessage(), invalid);
            }
        }

        static Discount readProvider(JsonElement value, boolean allowWeighted) {
            if (value == null || !value.isJsonObject()) {
                float constant = literal(value);
                return random -> constant;
            }
            JsonObject provider = value.getAsJsonObject();
            String type = id(string(provider.get("type"))).toString();
            if ("minecraft:uniform".equals(type)) {
                fields(provider, "type", "min", "max");
                // Normalize signed zero as VillagerTrade does when it passes the roll to MerchantOffer.
                float min = Math.max(0F, literal(provider.get("min")));
                float max = Math.max(0F, literal(provider.get("max")));
                // Fixed 26.3 Mth.nextFloat returns min without a draw when min >= max.
                return random -> min >= max ? min : random.nextFloat() * (max - min) + min;
            }
            if (allowWeighted && "minecraft:weighted_list".equals(type)) return weighted(provider);
            throw new IllegalArgumentException("Unsupported float provider " + type);
        }

        static Discount weighted(JsonObject provider) {
            fields(provider, "type", "distribution");
            JsonElement distribution = provider.get("distribution");
            if (distribution == null || !distribution.isJsonArray()) {
                throw new IllegalArgumentException("Expected a distribution array");
            }
            List<DiscountChoice> choices = new ArrayList<>();
            int totalWeight = 0;
            for (JsonElement element : distribution.getAsJsonArray()) {
                try {
                    if (!element.isJsonObject()) throw new IllegalArgumentException("Expected a weighted entry object");
                    JsonObject entry = element.getAsJsonObject();
                    fields(entry, "weight", "data");
                    int weight = integer(entry.get("weight"), 0);
                    if (weight > Integer.MAX_VALUE - totalWeight) {
                        throw new IllegalArgumentException("Sum of weights exceeds " + Integer.MAX_VALUE);
                    }
                    // Even unreachable, zero-weight entries are decoded. The chosen entry alone is rolled.
                    choices.add(new DiscountChoice(weight, readProvider(entry.get("data"), false)));
                    totalWeight += weight;
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    throw new IllegalArgumentException("Invalid distribution[" + choices.size() + "]: " + invalid.getMessage(), invalid);
                }
            }
            if (totalWeight == 0) throw new IllegalArgumentException("Weighted list requires a non-zero total weight");
            int bound = totalWeight;
            return random -> {
                int ticket = random.nextInt(bound); // Always draw, even with just one selectable choice.
                for (DiscountChoice choice : choices) {
                    ticket -= choice.weight;
                    if (ticket < 0) return Math.max(0F, choice.discount.roll(random));
                }
                throw new IllegalStateException("Weighted discount roll outside its distribution");
            };
        }

        static float literal(JsonElement value) {
            float number = numeric(value).getAsFloat();
            if (!Float.isFinite(number) || number < 0) throw new IllegalArgumentException("Expected a finite non-negative number");
            return number;
        }
    }

    private static final class DiscountChoice {
        final int weight;
        final Discount discount;

        DiscountChoice(int weight, Discount discount) {
            this.weight = weight;
            this.discount = discount;
        }
    }

    static final class Count {
        final int min, max;

        private Count(int min, int max) {
            if (max < min || (long) max - min >= Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid uniform range");
            this.min = min;
            this.max = max;
        }

        private static Count fixed(int value) {
            return new Count(value, value);
        }

        private static Count read(JsonElement value, int fallback) {
            if (value == null) return fixed(fallback);
            if (value.isJsonPrimitive()) {
                return fixed(integer(value, 0));
            }
            JsonObject range = value.getAsJsonObject();
            String type = id(string(range.get("type"))).toString();
            if ("minecraft:constant".equals(type)) {
                fields(range, "type", "value");
                return fixed(integer(range.get("value"), 0));
            }
            if ("minecraft:uniform".equals(type)) {
                fields(range, "type", "min", "max");
                return new Count(integer(range.get("min"), 0), integer(range.get("max"), 0));
            }
            throw new IllegalArgumentException("Unknown count provider " + type);
        }

        int roll(Random random) {
            return min == max ? min : min + random.nextInt(max - min + 1);
        }
    }
}
