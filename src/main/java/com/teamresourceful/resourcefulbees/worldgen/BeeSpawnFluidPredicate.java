package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.Fluid;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Projects the fluid (not the containing block) at the candidate spawn cell. */
final class BeeSpawnFluidPredicate {
    private static final String FIELD = "spawnPredicate.fluid";
    private static final String FLUIDS = FIELD + ".fluids";
    private static final String STATE = FIELD + ".state";

    private BeeSpawnFluidPredicate() {}

    static BiPredicate<World, BlockPos> parse(@Nullable JsonElement value,
            Map<ResourceLocation, Set<ResourceLocation>> tags) {
        if (absent(value)) return (world, pos) -> true;
        JsonObject json = BeeSpawnRules.object(value, FIELD);
        JsonElement rawState = json.get("state");
        BeeSpawnStatePredicate state = BeeSpawnStatePredicate.parse(rawState, STATE);
        boolean testsState = !absent(rawState) && rawState.getAsJsonObject().size() != 0;
        Set<ResourceLocation> ids = holderIds(json.get("fluids"), tags);
        if (ids != null && ids.isEmpty()) return (world, pos) -> false;
        if (ids == null && !testsState) return BeeSpawnFluidPredicate::isReadable;

        EnumSet<Vanilla> vanilla = EnumSet.noneOf(Vanilla.class);
        List<Predicate<IBlockState>> other = new ArrayList<>();
        if (ids != null) {
            for (ResourceLocation id : ids) {
                Vanilla kind = Vanilla.byId(id);
                if (kind != null) {
                    vanilla.add(kind);
                } else {
                    if (testsState) throw new BeeSpawnRules.Unsupported(STATE + " is not projected for " + id);
                    other.add(legacyHolder(id));
                }
            }
        } else {
            for (Map.Entry<String, JsonElement> property : rawState.getAsJsonObject().entrySet()) {
                String name = property.getKey();
                if (!"level".equals(name) && !"falling".equals(name)) {
                    throw new BeeSpawnRules.Unsupported(STATE + "." + name + " has no fluid-state projection");
                }
            }
        }

        boolean unrestricted = ids == null;
        return (world, pos) -> {
            if (!isReadable(world, pos)) return false;
            // The position-aware API preserves sidecar fluid states and resolves fluidlogged blocks.
            IBlockState liquid = WaterloggedBlockApi.getFluidState(world, pos);
            Vanilla kind = Vanilla.at(liquid);
            if (kind != null) {
                return (unrestricted || vanilla.contains(kind)) && (!testsState
                        || state.matches(name -> kind.property(liquid, name), BeeSpawnFluidPredicate::parseProperty));
            }
            for (Predicate<IBlockState> holder : other) if (holder.test(liquid)) return true;
            return false;
        };
    }

    private static boolean isReadable(World world, BlockPos pos) {
        return world.isValid(pos) && world.isBlockLoaded(pos);
    }

    private static boolean absent(@Nullable JsonElement value) {
        return value == null || value.isJsonNull();
    }

    @Nullable
    private static Set<ResourceLocation> holderIds(@Nullable JsonElement value,
            Map<ResourceLocation, Set<ResourceLocation>> tags) {
        if (absent(value)) return null;
        if (value.isJsonArray()) {
            Set<ResourceLocation> ids = new LinkedHashSet<>();
            // RegistryCodecs.holderSet allows a direct list of IDs, not a list of tags.
            for (JsonElement element : value.getAsJsonArray()) ids.add(BeeSpawnRules.location(element, FLUIDS));
            return ids;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && value.getAsString().startsWith("#")) {
            ResourceLocation tag = BeeSpawnRules.location(new JsonPrimitive(value.getAsString().substring(1)), FLUIDS);
            Set<ResourceLocation> members = tags.get(tag);
            if (members == null) throw new BeeSpawnRules.Unsupported(FLUIDS + " has unmapped tag #" + tag);
            return members;
        }
        return Collections.singleton(BeeSpawnRules.location(value, FLUIDS));
    }

    private static Predicate<IBlockState> legacyHolder(ResourceLocation id) {
        Fluid fluid = LegacyFluidIds.resolve(id);
        if (fluid == null || !fluid.canBePlacedInWorld() || Vanilla.owns(fluid.getBlock())) {
            throw new BeeSpawnRules.Unsupported(FLUIDS + " has no placeable mapping for " + id);
        }
        Block block = fluid.getBlock();
        if (HoneyContent.fromUpstream(id) == fluid) {
            if (!(block instanceof BlockHoneyLiquid)) {
                throw new BeeSpawnRules.Unsupported(FLUIDS + " cannot distinguish source/flowing for " + id);
            }
            // Resourceful Bees' two registered modern honey IDs share its known legacy liquid block.
            boolean source = id.getResourcePath().endsWith("_fluid_source");
            return liquid -> liquid.getBlock() == block && (liquid.getValue(BlockFluidBase.LEVEL) == 0) == source;
        }
        return liquid -> liquid.getBlock() == block;
    }

    @Nullable
    private static Comparable<?> parseProperty(String name, String value) {
        if ("falling".equals(name)) {
            if ("true".equals(value)) return Boolean.TRUE;
            if ("false".equals(value)) return Boolean.FALSE;
        } else if ("level".equals(name)) {
            try {
                int level = Integer.parseInt(value);
                if (level >= 1 && level <= 8) return level;
            } catch (NumberFormatException invalid) {
                // A syntactically valid matcher with an invalid property value does not match.
            }
        }
        return null;
    }

    private enum Vanilla {
        EMPTY, WATER, FLOWING_WATER, LAVA, FLOWING_LAVA;

        @Nullable static Vanilla byId(ResourceLocation id) {
            switch (id.toString()) {
                case "minecraft:empty": return EMPTY;
                case "minecraft:water": return WATER;
                case "minecraft:flowing_water": return FLOWING_WATER;
                case "minecraft:lava": return LAVA;
                case "minecraft:flowing_lava": return FLOWING_LAVA;
                default: return null;
            }
        }

        static boolean owns(Block block) {
            return block == Blocks.AIR || block == Blocks.WATER || block == Blocks.FLOWING_WATER
                    || block == Blocks.LAVA || block == Blocks.FLOWING_LAVA;
        }

        @Nullable static Vanilla at(IBlockState state) {
            Block block = state.getBlock();
            if (block == Blocks.AIR) return EMPTY;
            // 1.12 static/dynamic is a tick implementation detail, not the modern fluid holder.
            if (block == Blocks.WATER || block == Blocks.FLOWING_WATER) {
                return state.getValue(BlockLiquid.LEVEL) == 0 ? WATER : FLOWING_WATER;
            }
            if (block == Blocks.LAVA || block == Blocks.FLOWING_LAVA) {
                return state.getValue(BlockLiquid.LEVEL) == 0 ? LAVA : FLOWING_LAVA;
            }
            return null;
        }

        @Nullable Comparable<?> property(IBlockState state, String name) {
            if (this == EMPTY) return null;
            int meta = state.getValue(BlockLiquid.LEVEL);
            if ("falling".equals(name)) return meta >= 8;
            if ("level".equals(name) && (this == FLOWING_WATER || this == FLOWING_LAVA)) {
                // 26.3 LiquidBlock#getFluidState saturates every falling block level at 8.
                return meta >= 8 ? 8 : 8 - meta;
            }
            return null;
        }
    }
}
