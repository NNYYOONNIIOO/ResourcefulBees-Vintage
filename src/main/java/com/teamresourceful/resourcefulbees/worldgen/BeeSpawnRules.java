package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions.Context;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.entity.EntityLiving;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static com.teamresourceful.resourcefulbees.worldgen.LegacyBeeBiomes.Region;
import static com.teamresourceful.resourcefulbees.worldgen.LegacyBeeBiomes.Tag;

/** A server's registered resource-bee rows and entity-wide ambient predicates. No mutable Forge rows are shared. */
public final class BeeSpawnRules {
    public static final String MODIFIERS = "neoforge/biome_modifier";
    public static final String BIOME_TAGS = "tags/worldgen/biome";
    public static final String STRUCTURE_TAGS = "tags/worldgen/structure";

    /** Already resolved, immutable tag views of the same server data candidate. */
    public static final class LocationTags {
        static final LocationTags NONE = new LocationTags(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
        final Map<ResourceLocation, Set<ResourceLocation>> blocks, fluids, structures;

        public LocationTags(Map<ResourceLocation, Set<ResourceLocation>> blocks,
                Map<ResourceLocation, Set<ResourceLocation>> fluids, Map<ResourceLocation, Set<ResourceLocation>> structures) {
            this.blocks = blocks;
            this.fluids = fluids;
            this.structures = structures;
        }
    }
    private static final Pattern ID = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final ResourceLocation OVERWORLD = mc("is_overworld"), NETHER = mc("is_nether"), END = mc("is_end");
    private static final ResourceLocation OCEAN = mc("is_ocean"), COLD = new ResourceLocation("c:is_cold/overworld"),
            RARE = new ResourceLocation("c:is_rare"), EMERALD = rb("emerald_spawn"), SPOOKY = rb("spooky_mushroom"),
            MUSHROOM = new ResourceLocation("c:is_mushroom"), DARK = new ResourceLocation("c:is_spooky");
    private static final Map<ResourceLocation, Predicate<LegacyBeeBiomes.Habitat>> PROJECTED_TAGS;
    private static final Map<ResourceLocation, List<ResourceLocation>> TAG_REFERENCES = Collections.singletonMap(SPOOKY,
            Collections.unmodifiableList(Arrays.asList(MUSHROOM, DARK)));

    static {
        Map<ResourceLocation, Predicate<LegacyBeeBiomes.Habitat>> tags = new LinkedHashMap<>();
        tags.put(OVERWORLD, h -> h.region == Region.OVERWORLD);
        tags.put(NETHER, h -> h.region == Region.NETHER);
        tags.put(END, h -> h.region == Region.END);
        tags.put(OCEAN, h -> h.has(Tag.OCEAN));
        tags.put(COLD, h -> h.has(Tag.COLD_OVERWORLD));
        tags.put(RARE, h -> h.has(Tag.RARE));
        tags.put(EMERALD, h -> h.has(Tag.EMERALD_SPAWN));
        tags.put(MUSHROOM, h -> h.has(Tag.MUSHROOM));
        tags.put(DARK, h -> h.has(Tag.SPOOKY_MUSHROOM) && !h.has(Tag.MUSHROOM));
        PROJECTED_TAGS = Collections.unmodifiableMap(tags);
    }

    private final Map<ResourceLocation, Pool> pools;
    private final Map<ResourceLocation, BeeSpawnPosition> positions;
    private final Map<Integer, Map<ResourceLocation, Pool>> dimensionPools = new HashMap<>();
    private final Map<ResourceLocation, Class<? extends EntityLiving>> types;
    private final Map<ResourceLocation, Set<ResourceLocation>> tags;
    final boolean changesPools;

    private BeeSpawnRules(Map<ResourceLocation, Pool> pools, Map<ResourceLocation, BeeSpawnPosition> positions,
            Map<ResourceLocation, Class<? extends EntityLiving>> types, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        this.pools = Collections.unmodifiableMap(pools);
        this.positions = Collections.unmodifiableMap(positions);
        this.types = Collections.unmodifiableMap(new HashMap<>(types));
        this.tags = Collections.unmodifiableMap(new HashMap<>(tags));
        this.changesPools = pools.values().stream().anyMatch(pool -> pool.changesDefaults);
        // Only explicitly dimension-bound rows opt a modded dimension into surface nests.
        // Do not classify its biomes as overworld or import unrelated default species.
        pools.forEach((biome, pool) -> {
            Map<Integer, List<Row>> indexed = new HashMap<>();
            for (Row row : pool.rows) {
                BeeSpawnPosition predicate = positions.get(row.species);
                if (predicate != null && predicate.dimensionId != null) {
                    indexed.computeIfAbsent(predicate.dimensionId, ignored -> new ArrayList<>()).add(row);
                }
            }
            indexed.forEach((dimension, rows) -> dimensionPools.computeIfAbsent(dimension, ignored -> new HashMap<>())
                    .put(biome, new Pool(rows, true)));
        });
    }

    public static Map<ResourceLocation, List<ResourceLocation>> projectedTags(Set<ResourceLocation> registeredBiomes) {
        Map<ResourceLocation, List<ResourceLocation>> tags = new LinkedHashMap<>();
        PROJECTED_TAGS.forEach((tag, matcher) -> {
            List<ResourceLocation> values = new ArrayList<>();
            for (ResourceLocation id : registeredBiomes) {
                LegacyBeeBiomes.Habitat habitat = LegacyBeeBiomes.find(id);
                if (habitat != null && matcher.test(habitat)) values.add(id);
            }
            tags.put(tag, values);
        });
        return tags;
    }

    public static Map<ResourceLocation, List<ResourceLocation>> projectedTagReferences() { return TAG_REFERENCES; }

    public static ResourceLocation legacyBiomeId(ResourceLocation id, Set<ResourceLocation> registeredBiomes) {
        if (registeredBiomes.contains(id)) return id;
        ResourceLocation alias = LegacyBeeBiomes.alias(id);
        return alias != null && registeredBiomes.contains(alias) ? alias : id;
    }

    public static BeeSpawnRules prepare(Map<ResourceLocation, LegacyDataPacks.Resource> modifiers,
            Map<ResourceLocation, Set<ResourceLocation>> tags, Set<ResourceLocation> biomes) throws IOException {
        return prepare(modifiers, tags, biomes, LocationTags.NONE);
    }

    public static BeeSpawnRules prepare(Map<ResourceLocation, LegacyDataPacks.Resource> modifiers,
            Map<ResourceLocation, Set<ResourceLocation>> tags, Set<ResourceLocation> biomes, LocationTags locationTags) throws IOException {
        return prepare(modifiers, tags, biomes, locationTags, Context.withoutTags());
    }

    public static BeeSpawnRules prepare(Map<ResourceLocation, LegacyDataPacks.Resource> modifiers,
            Map<ResourceLocation, Set<ResourceLocation>> tags, Set<ResourceLocation> biomes, LocationTags locationTags,
            Context conditions) throws IOException {
        Map<ResourceLocation, Class<? extends EntityLiving>> types = new HashMap<>();
        BeeContent.forEachType((id, discriminator, type) -> {
            EntityEntry entry = ForgeRegistries.ENTITIES.getValue(id);
            if (entry != null && entry.getEntityClass() == type) types.put(id, type);
        });
        return prepare(modifiers, tags, biomes, types, BeeContent.devBeesEnabled(), BeeContent.supporterBeesEnabled(),
                locationTags, conditions);
    }

    static BeeSpawnRules prepare(Map<ResourceLocation, LegacyDataPacks.Resource> modifiers,
            Map<ResourceLocation, Set<ResourceLocation>> tags, Set<ResourceLocation> biomes,
            Map<ResourceLocation, Class<? extends EntityLiving>> types, boolean dev, boolean supporter) throws IOException {
        return prepare(modifiers, tags, biomes, types, dev, supporter, LocationTags.NONE);
    }

    static BeeSpawnRules prepare(Map<ResourceLocation, LegacyDataPacks.Resource> modifiers,
            Map<ResourceLocation, Set<ResourceLocation>> tags, Set<ResourceLocation> biomes,
            Map<ResourceLocation, Class<? extends EntityLiving>> types, boolean dev, boolean supporter,
            LocationTags locationTags) throws IOException {
        return prepare(modifiers, tags, biomes, types, dev, supporter, locationTags, Context.withoutTags());
    }

    private static BeeSpawnRules prepare(Map<ResourceLocation, LegacyDataPacks.Resource> modifiers,
            Map<ResourceLocation, Set<ResourceLocation>> tags, Set<ResourceLocation> biomes,
            Map<ResourceLocation, Class<? extends EntityLiving>> types, boolean dev, boolean supporter,
            LocationTags locationTags, Context conditions) throws IOException {
        int rare = DefaultBeeSpawns.rareMask(id -> types.containsKey(id)
                && ("abbee_bee".equals(id.getResourcePath()) ? supporter : dev));
        // 26.3 registers by the resource file's Identifier (path including .json, then namespace).
        // ModSpawnData visits that order; the fixed defaults also retain their weighted RNG intervals.
        Map<ResourceLocation, Rule> rules = new TreeMap<>(Comparator
                .comparing((ResourceLocation id) -> id.getResourcePath() + ".json")
                .thenComparing(ResourceLocation::getResourceDomain));
        for (DefaultBeeSpawns.Rule row : DefaultBeeSpawns.activeRules(rare)) {
            if (!types.containsKey(row.species)) continue;
            rules.put(rb(row.modifier), new Rule(Row.fromDefault(row), defaultsMatcher(row.selector, tags),
                    row.maxLight < 15 ? BeeSpawnPosition.maximumLight(row.maxLight) : null, true));
        }
        for (Map.Entry<ResourceLocation, LegacyDataPacks.Resource> entry : modifiers.entrySet()) {
            LegacyDataPacks.Resource resource = entry.getValue();
            ResourceLocation modifier = entry.getKey();
            // The scanner has already chosen this ID's highest-priority resource. Even a disabled or
            // non-bee winner replaces the synthetic default, and does not restore a lower resource.
            rules.remove(modifier);
            try {
                JsonObject json = BeeSpawnModifierConditions.select(resource.object(), conditions);
                if (json == null) continue;
                String type = location(json.get("type"), "type").toString();
                boolean enabled;
                switch (type) {
                    case "resourcefulbees:spawns": enabled = true; break;
                    case "resourcefulbees:dev_spawns": enabled = dev; break;
                    case "resourcefulbees:supporter_spawns": enabled = supporter; break;
                    default: continue; // Not a Resourceful Bees spawn modifier.
                }
                JsonObject spawn = object(json.get("spawn"), "spawn");
                ResourceLocation species = location(spawn.get("type"), "spawn.type");
                if (!types.containsKey(species)) throw new Unsupported("unregistered Resourceful Bees entity " + species);

                BeeSpawnPosition position = null;
                if (json.has("spawnPredicate") && !json.get("spawnPredicate").isJsonNull()) {
                    try {
                        position = BeeSpawnPosition.parse(json.get("spawnPredicate"), tags, biomes, locationTags);
                    } catch (Unsupported unsupported) {
                        // In ModSpawnData this is a present predicate, not an absent one.
                        // Keep its species-wide contribution without admitting an unknown location.
                        FMLLog.log.warn("Denying {} spawn positions for unprojectable modifier {} at {}: {}",
                                species, modifier, resource.source(), unsupported.getMessage());
                        position = BeeSpawnPosition.never();
                    }
                }

                Row row = null;
                Predicate<ResourceLocation> matches = ignored -> false;
                try {
                    int weight = integer(spawn.get("weight"), "spawn.weight", 0, Integer.MAX_VALUE);
                    Count count = count(spawn.get("count"));
                    Set<ResourceLocation> allow = holderSet(json.get("whitelist"), "whitelist", tags, biomes);
                    Set<ResourceLocation> deny = json.has("blacklist")
                            ? holderSet(json.get("blacklist"), "blacklist", tags, biomes) : Collections.emptySet();
                    row = new Row(species, weight, count.min, count.max, count.uniform);
                    matches = id -> allow.contains(id) && !deny.contains(id);
                } catch (Unsupported unsupported) {
                    // A row projection failure must not erase the modifier's optional species predicate.
                    FMLLog.log.warn("Skipping unprojectable spawn row for {} in modifier {} at {}: {}",
                            species, modifier, resource.source(), unsupported.getMessage());
                }
                rules.put(modifier, new Rule(species, row, matches, position, enabled));
            } catch (Unsupported unsupported) {
                FMLLog.log.warn("Skipping unsupported Resourceful Bees spawn modifier {} at {}: {}",
                        modifier, resource.source(), unsupported.getMessage());
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Invalid bee spawn modifier " + modifier + " at " + resource.source()
                        + ": " + invalid.getMessage(), invalid);
            }
        }
        Map<ResourceLocation, BeeSpawnPosition> positions = new HashMap<>();
        for (Rule rule : rules.values()) {
            // The donor visits modifiers by entity type, not by biome or whether it enabled a row.
            if (rule.location != null) positions.put(rule.species, rule.location);
        }
        Map<ResourceLocation, Pool> pools = new HashMap<>();
        for (ResourceLocation biome : biomes) {
            List<Row> rows = new ArrayList<>();
            for (Rule rule : rules.values()) {
                // A 26.3 zero-weight row cannot be selected. Do not hand an all-zero list to Forge's WeightedRandom.
                if (rule.enabled && rule.row != null && rule.row.weight != 0 && rule.matches.test(biome)) rows.add(rule.row);
            }
            Pool baseline = defaultsAt(biome, rare, types::containsKey);
            boolean changed = !rows.equals(baseline.rows);
            if (changed || !rows.isEmpty()) {
                try {
                    pools.put(biome, new Pool(rows, changed));
                } catch (ArithmeticException overflow) {
                    throw new IOException("Resourceful Bees spawn pool weight exceeds the Forge integer limit in " + biome, overflow);
                }
            }
        }
        return new BeeSpawnRules(pools, positions, types, tags);
    }

    private static Predicate<ResourceLocation> defaultsMatcher(DefaultBeeSpawns.Selector selector,
            Map<ResourceLocation, Set<ResourceLocation>> tags) {
        switch (selector) {
            case LAND: return id -> tags.get(OVERWORLD).contains(id) && !tags.get(OCEAN).contains(id);
            case COLD: return id -> tags.get(COLD).contains(id) && !tags.get(OCEAN).contains(id);
            case NETHER: return tags.get(NETHER)::contains;
            case END: return tags.get(END)::contains;
            case RARE: return tags.get(RARE)::contains;
            case SPOOKY_MUSHROOM: return tags.get(SPOOKY)::contains;
            case EMERALD: return tags.get(EMERALD)::contains;
            case CRIMSON: return new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "crimson_forest")::equals;
            case WARPED: return new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "warped_forest")::equals;
            default: throw new AssertionError(selector);
        }
    }

    static Pool defaultsAt(@Nullable ResourceLocation biome, int rare, Predicate<ResourceLocation> present) {
        List<Row> rows = new ArrayList<>();
        for (DefaultBeeSpawns.Rule rule : DefaultBeeSpawns.pool(LegacyBeeBiomes.find(biome), rare)) {
            if (present.test(rule.species)) rows.add(Row.fromDefault(rule));
        }
        return rows.isEmpty() ? Pool.EMPTY : new Pool(rows, false);
    }

    Pool pool(@Nullable ResourceLocation biome) { return pools.getOrDefault(biome, Pool.EMPTY); }
    boolean hasDimension(int dimension) { return dimensionPools.containsKey(dimension); }

    Pool boundPool(@Nullable ResourceLocation biome, int dimension) {
        return dimensionPools.getOrDefault(dimension, Collections.emptyMap()).getOrDefault(biome, Pool.EMPTY);
    }

    boolean allowsDimension(ResourceLocation species, int dimension) {
        BeeSpawnPosition predicate = positions.get(species);
        return predicate == null || predicate.dimensionId == null || predicate.dimensionId == dimension;
    }

    Pool nestPool(@Nullable ResourceLocation biome, int dimension) {
        Pool pool = pool(biome);
        if (dimensionPools.isEmpty()) return pool;
        for (Row row : pool.rows) {
            if (!allowsDimension(row.species, dimension)) {
                List<Row> rows = new ArrayList<>(pool.rows);
                rows.removeIf(r -> !allowsDimension(r.species, dimension));
                return rows.isEmpty() ? Pool.EMPTY : new Pool(rows, pool.changesDefaults);
            }
        }
        return pool;
    }
    @Nullable BeeSpawnPosition position(ResourceLocation species) { return positions.get(species); }
    Class<? extends EntityLiving> type(ResourceLocation species) { return types.get(species); }

    @Nullable LegacyBeeBiomes.Habitat nestHabitat(@Nullable ResourceLocation biome, Region region) {
        ResourceLocation tag = region == Region.OVERWORLD ? OVERWORLD : region == Region.NETHER ? NETHER : END;
        if (!tags.get(tag).contains(biome)) return null;
        LegacyBeeBiomes.Habitat habitat = LegacyBeeBiomes.find(biome);
        // An explicitly tagged registered biome gets the existing generic materials for that dimension.
        return habitat != null && habitat.region == region ? habitat : new LegacyBeeBiomes.Habitat(region);
    }

    static Set<ResourceLocation> holderSet(@Nullable JsonElement value, String field,
            Map<ResourceLocation, Set<ResourceLocation>> tags, Set<ResourceLocation> biomes) {
        if (value != null && value.isJsonPrimitive()) {
            String text = string(value, field);
            if (text.endsWith(":*")) {
                String namespace = text.substring(0, text.length() - 2);
                Set<ResourceLocation> selected = new HashSet<>();
                for (ResourceLocation biome : biomes) if (namespace.equals(biome.getResourceDomain())) selected.add(biome);
                return selected;
            }
            if (text.startsWith("#")) {
                ResourceLocation tag = id(text.substring(1), field);
                Set<ResourceLocation> resolved = tags.get(tag);
                if (resolved == null) throw new Unsupported("unmapped biome tag #" + tag);
                return resolved;
            }
            return Collections.singleton(legacyBiomeId(id(text, field), biomes));
        }
        if (value == null || !value.isJsonArray()) throw new IllegalArgumentException(field + " must be an ID, #tag or ID list");
        Set<ResourceLocation> values = new HashSet<>();
        for (JsonElement element : value.getAsJsonArray()) values.add(legacyBiomeId(location(element, field), biomes));
        return Collections.unmodifiableSet(values);
    }

    private static Count count(@Nullable JsonElement count) {
        if (count != null && count.isJsonPrimitive()) {
            int fixed = integer(count, "spawn.count", 1, Integer.MAX_VALUE);
            return new Count(fixed, fixed, false);
        }
        JsonObject provider = object(count, "spawn.count");
        switch (location(provider.get("type"), "spawn.count.type").toString()) {
            case "minecraft:constant":
                int fixed = integer(provider.get("value"), "spawn.count.value", 1, Integer.MAX_VALUE);
                return new Count(fixed, fixed, false);
            case "minecraft:uniform":
                int min = integer(provider.get("min_inclusive"), "spawn.count.min_inclusive", 1, Integer.MAX_VALUE);
                int max = integer(provider.get("max_inclusive"), "spawn.count.max_inclusive", min, Integer.MAX_VALUE);
                return new Count(min, max, true);
            default: throw new Unsupported("group counts must be constant or uniform on Forge 1.12.2");
        }
    }

    private static final class Count {
        final int min, max;
        final boolean uniform;

        Count(int min, int max, boolean uniform) { this.min = min; this.max = max; this.uniform = uniform; }
    }

    static JsonObject object(@Nullable JsonElement raw, String key) {
        if (raw == null || !raw.isJsonObject()) throw new IllegalArgumentException(key + " must be an object");
        return raw.getAsJsonObject();
    }

    static int integer(@Nullable JsonElement raw, String key, int min, int max) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        try {
            int value = raw.getAsBigDecimal().intValueExact();
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException | ArithmeticException invalid) {
            // Reject coercions, fractions and overflow.
        }
        throw new IllegalArgumentException(key + " must be an integer in [" + min + ", " + max + "]");
    }

    static ResourceLocation location(@Nullable JsonElement raw, String key) { return id(string(raw, key), key); }

    static String string(@Nullable JsonElement raw, String key) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return raw.getAsString();
    }

    private static ResourceLocation id(String text, String key) {
        if (!ID.matcher(text).matches()) throw new IllegalArgumentException(key + " contains invalid ID " + text);
        return new ResourceLocation(text);
    }

    private static ResourceLocation mc(String path) { return new ResourceLocation("minecraft", path); }
    private static ResourceLocation rb(String path) { return new ResourceLocation(ResourcefulBees.MOD_ID, path); }

    private static final class Rule {
        final ResourceLocation species;
        @Nullable final Row row;
        final Predicate<ResourceLocation> matches;
        @Nullable final BeeSpawnPosition location;
        final boolean enabled;

        Rule(Row row, Predicate<ResourceLocation> matches, @Nullable BeeSpawnPosition location, boolean enabled) {
            this(row.species, row, matches, location, enabled);
        }

        Rule(ResourceLocation species, @Nullable Row row, Predicate<ResourceLocation> matches,
                @Nullable BeeSpawnPosition location, boolean enabled) {
            this.species = species;
            this.row = row;
            this.matches = matches;
            this.location = location;
            this.enabled = enabled;
        }
    }

    static final class Row {
        final ResourceLocation species;
        final int weight, min, max;
        final boolean uniform;

        Row(ResourceLocation species, int weight, int min, int max, boolean uniform) {
            this.species = species;
            this.weight = weight;
            this.min = min;
            this.max = max;
            this.uniform = uniform;
        }

        static Row fromDefault(DefaultBeeSpawns.Rule rule) {
            return new Row(rule.species, rule.weight, rule.minCount, rule.maxCount, rule.minCount != rule.maxCount);
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Row)) return false;
            Row row = (Row) other;
            return weight == row.weight && min == row.min && max == row.max && uniform == row.uniform
                    && species.equals(row.species);
        }

        @Override public int hashCode() { return (((species.hashCode() * 31 + weight) * 31 + min) * 31 + max) * 31 + (uniform ? 1 : 0); }
    }

    static final class Pool {
        static final Pool EMPTY = new Pool(Collections.emptyList(), false);
        final List<Row> rows;
        final boolean changesDefaults;
        private final Set<ResourceLocation> species;
        private final int weight;

        Pool(List<Row> rows, boolean changesDefaults) {
            this.rows = Collections.unmodifiableList(rows);
            this.changesDefaults = changesDefaults;
            Set<ResourceLocation> ids = new HashSet<>();
            int total = 0;
            for (Row row : rows) {
                total = Math.addExact(total, row.weight);
                ids.add(row.species);
            }
            weight = total;
            species = Collections.unmodifiableSet(ids);
        }

        boolean isEmpty() { return rows.isEmpty(); }
        boolean contains(ResourceLocation id) { return species.contains(id); }

        ResourceLocation choose(Random random) {
            int draw = random.nextInt(weight);
            for (Row row : rows) {
                draw -= row.weight;
                if (draw < 0) return row.species;
            }
            throw new AssertionError("Invalid bee weight");
        }
    }

    static final class Unsupported extends RuntimeException {
        Unsupported(String message) { super(message); }
    }
}
