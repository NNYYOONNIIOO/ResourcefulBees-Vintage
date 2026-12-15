package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/** The location-codec projection used only after Forge selects an ambient spawn candidate. */
final class BeeSpawnPosition {
    @FunctionalInterface
    private interface Condition {
        boolean test(World world, BlockPos pos, Biome biome);
    }

    private final List<Condition> conditions;
    @Nullable final Integer dimensionId;

    private BeeSpawnPosition(List<Condition> conditions) {
        this(conditions, null);
    }

    private BeeSpawnPosition(List<Condition> conditions, @Nullable Integer dimensionId) {
        this.conditions = Collections.unmodifiableList(conditions);
        this.dimensionId = dimensionId;
    }

    static BeeSpawnPosition maximumLight(int max) {
        return new BeeSpawnPosition(Collections.singletonList((world, pos, biome) -> lightAt(world, pos) <= max));
    }

    static BeeSpawnPosition never() {
        return new BeeSpawnPosition(Collections.singletonList((world, pos, biome) -> false));
    }

    static BeeSpawnPosition parse(JsonElement value, Map<ResourceLocation, Set<ResourceLocation>> tags,
            Set<ResourceLocation> biomes, BeeSpawnRules.LocationTags locationTags) {
        JsonObject json = BeeSpawnRules.object(value, "spawnPredicate");
        // Unknown JSON keys are ignored by the donor codec (e.g. dungeon.json's legacy top-level y).
        List<Condition> conditions = new ArrayList<>();
        if (present(json, "position")) {
            JsonObject where = BeeSpawnRules.object(json.get("position"), "spawnPredicate.position");
            Range x = Range.read(where.get("x"), "position.x", false);
            Range y = Range.read(where.get("y"), "position.y", false);
            Range z = Range.read(where.get("z"), "position.z", false);
            conditions.add((world, pos, biome) -> x.contains(pos.getX()) && y.contains(pos.getY()) && z.contains(pos.getZ()));
        }
        if (present(json, "biomes")) {
            Set<ResourceLocation> allowed = BeeSpawnRules.holderSet(json.get("biomes"), "spawnPredicate.biomes", tags, biomes);
            conditions.add((world, pos, biome) -> allowed.contains(biome.getRegistryName()));
        }
        if (present(json, "structures")) add(conditions,
                BeeSpawnStructurePredicate.parse(json.get("structures"), locationTags.structures));
        Integer dimensionId = present(json, "dimensionId")
                ? BeeSpawnRules.integer(json.get("dimensionId"), "dimensionId", Integer.MIN_VALUE, Integer.MAX_VALUE) : null;
        if (present(json, "dimension")) {
            int dimension = dimension(BeeSpawnRules.location(json.get("dimension"), "spawnPredicate.dimension"));
            conditions.add((world, pos, biome) -> dimension == world.provider.getDimension());
        }
        if (present(json, "smokey")) add(conditions, BeeSpawnSmokePredicate.parse(json.get("smokey")));
        if (present(json, "light")) {
            JsonObject light = BeeSpawnRules.object(json.get("light"), "spawnPredicate.light");
            Range range = Range.read(light.get("light"), "light.light", true);
            if (!range.isUnbounded()) conditions.add((world, pos, biome) -> range.contains(lightAt(world, pos)));
        }
        if (present(json, "block")) add(conditions, BeeSpawnBlockPredicate.parse(json.get("block"), locationTags.blocks));
        if (present(json, "fluid")) add(conditions, BeeSpawnFluidPredicate.parse(json.get("fluid"), locationTags.fluids));
        if (present(json, "can_see_sky")) {
            JsonElement raw = json.get("can_see_sky");
            if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isBoolean()) {
                throw new IllegalArgumentException("spawnPredicate.can_see_sky must be a boolean");
            }
            boolean sky = raw.getAsBoolean();
            conditions.add((world, pos, biome) -> sky == (world.provider.hasSkyLight() ? world.canSeeSky(pos)
                    : BeeNaturalSpawns.hasDirectNativeEndSky(world, pos)));
        }
        return new BeeSpawnPosition(conditions, dimensionId);
    }

    private static boolean present(JsonObject json, String field) {
        return json.has(field) && !json.get(field).isJsonNull();
    }

    private static void add(List<Condition> conditions, BiPredicate<World, BlockPos> condition) {
        // This also handles unconstrained block/fluid objects: these optional predicates require a loaded cell.
        conditions.add((world, pos, biome) -> world.isBlockLoaded(pos) && condition.test(world, pos));
    }

    boolean matches(World world, BlockPos pos, Biome biome) {
        if (dimensionId != null && dimensionId != world.provider.getDimension()) return false;
        for (Condition condition : conditions) if (!condition.test(world, pos, biome)) return false;
        return true;
    }

    private static int dimension(ResourceLocation id) {
        switch (id.toString()) {
            case "minecraft:overworld": return 0;
            case "minecraft:the_nether": return -1;
            case "minecraft:the_end": return 1;
            default: throw new BeeSpawnRules.Unsupported("unmapped spawnPredicate.dimension " + id);
        }
    }

    private static int lightAt(World world, BlockPos pos) {
        return BeeNaturalSpawns.hasDirectNativeEndSky(world, pos) ? 15 : world.getLight(pos, false);
    }

    private static final class Range {
        private static final Range ANY = new Range(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
        final double min, max;

        Range(double min, double max) { this.min = min; this.max = max; }

        boolean contains(double v) { return v >= min && v <= max; }
        boolean isUnbounded() { return min == ANY.min && max == ANY.max; }

        static Range read(@Nullable JsonElement value, String key, boolean light) {
            if (value == null || value.isJsonNull()) return ANY;
            if (value.isJsonPrimitive()) {
                double point = number(value, key, light);
                return new Range(point, point);
            }
            JsonObject bounds = BeeSpawnRules.object(value, key);
            double min = present(bounds, "min") ? number(bounds.get("min"), key + ".min", light) : ANY.min;
            double max = present(bounds, "max") ? number(bounds.get("max"), key + ".max", light) : ANY.max;
            if (min > max) throw new IllegalArgumentException(key + " has min > max");
            return new Range(min, max);
        }

        private static double number(JsonElement value, String key, boolean light) {
            if (light) return BeeSpawnRules.integer(value, key, Integer.MIN_VALUE, Integer.MAX_VALUE);
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())) {
                throw new IllegalArgumentException(key + " must be a finite number");
            }
            return value.getAsDouble();
        }
    }
}
