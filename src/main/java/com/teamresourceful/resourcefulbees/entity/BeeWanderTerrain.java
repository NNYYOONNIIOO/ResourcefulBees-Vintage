package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockFence;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockFire;
import net.minecraft.block.BlockRailBase;
import net.minecraft.block.BlockSnow;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.BlockWall;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.block.BlockCampfire;
import xy177.farmersfuturedelight.common.block.BlockModernWall;
import xy177.farmersfuturedelight.common.block.BlockPointedDripstone;
import xy177.farmersfuturedelight.common.block.BlockSweetBerryBush;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Selection predicates only: the subsequent flight still uses the flying evaluator. */
final class BeeWanderTerrain {
    private static final String MOTION_IDS = "/assets/resourcefulbees/compat/blocks_motion.json";
    private static final Set<ResourceLocation> MOTION = motionIds();

    private BeeWanderTerrain() {}

    static boolean blocksMotion(IBlockState state) { return MOTION.contains(state.getBlock().getRegistryName()); }

    static boolean isWater(World world, BlockPos pos) {
        return world.getBlockState(pos).getMaterial() == Material.WATER || WaterloggedBlockApi.containsWater(world, pos);
    }

    static float malus(EntityResourcefulBee bee, BlockPos pos, int minY) {
        Cell type = raw(bee, pos);
        if (type != Cell.OPEN || pos.getY() <= minY) return type.malus(bee);
        switch (raw(bee, pos.down())) {
            case OPEN: case WATER: case LAVA: return Cell.OPEN.malus(bee);
            case FIRE: return Cell.FIRE.malus(bee);
            case DAMAGING: return Cell.DAMAGING.malus(bee);
            case STICKY_HONEY: return Cell.STICKY_HONEY.malus(bee);
            case POWDER_SNOW: return Cell.ON_POWDER_SNOW.malus(bee);
            case CAUTIOUS: return Cell.CAUTIOUS.malus(bee);
            case TRAPDOOR: return 0.0F;
            default: break;
        }
        BlockPos.MutableBlockPos near = new BlockPos.MutableBlockPos();
        for (int x = -1; x <= 1; ++x) for (int y = -1; y <= 1; ++y) for (int z = -1; z <= 1; ++z) {
            if (x == 0 && z == 0) continue;
            near.setPos(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
            switch (raw(bee, near)) {
                case DAMAGING: return bee.getPathPriority(PathNodeType.DANGER_CACTUS);
                case FIRE: case LAVA: return PathNodeType.DANGER_FIRE.getPriority();
                case WATER: return 16.0F;
                case CAUTIOUS: return Cell.CAUTIOUS.malus(bee);
                default: break;
            }
        }
        return bee.getPathPriority(PathNodeType.WALKABLE);
    }

    private static Cell raw(EntityResourcefulBee bee, BlockPos pos) {
        World world = bee.world;
        IBlockState state = world.getBlockState(pos);
        Block block = state.getBlock();
        if (block.isAir(state, world, pos)) return Cell.OPEN;
        if (block instanceof BlockTrapDoor || block == Blocks.WATERLILY || ffd(block, "big_dripleaf", "big_dripleaf_waterlogged")) return Cell.TRAPDOOR;
        if (ffd(block, "powder_snow")) return Cell.POWDER_SNOW;
        if (block == Blocks.CACTUS || block instanceof BlockSweetBerryBush) return Cell.DAMAGING;
        if (ffd(block, "honey_block")) return Cell.STICKY_HONEY;
        if (block == Blocks.COCOA) return Cell.BLOCKED;
        if (block instanceof BlockPointedDripstone || ffd(block, "wither_rose")) return Cell.CAUTIOUS;
        Fluid fluid = WaterloggedBlockApi.getContainedFluid(world, pos);
        if (fluid == FluidRegistry.LAVA || state.getMaterial() == Material.LAVA) return Cell.LAVA;
        if (block instanceof BlockFire || block == Blocks.MAGMA || block instanceof BlockCampfire && BlockCampfire.isLit(state, world, pos)) return Cell.FIRE;
        if (block instanceof BlockDoor) {
            if (state.getActualState(world, pos).getValue(BlockDoor.OPEN)) return Cell.DOOR_OPEN;
            return Cell.BLOCKED;
        }
        if (block instanceof BlockRailBase) return Cell.RAIL;
        if (state.getMaterial() == Material.LEAVES) return Cell.BLOCKED;
        if (block instanceof BlockFence || block instanceof BlockWall || block instanceof BlockModernWall
                || block instanceof BlockFenceGate && !state.getValue(BlockFenceGate.OPEN)) return Cell.FENCE;
        if (block == Blocks.SNOW_LAYER && state.getValue(BlockSnow.LAYERS) >= 5) return Cell.BLOCKED;
        if (!(block instanceof BlockStairs) && Block.FULL_BLOCK_AABB.equals(state.getCollisionBoundingBox(world, pos))) return Cell.BLOCKED;
        return fluid == FluidRegistry.WATER || state.getMaterial() == Material.WATER ? Cell.WATER : Cell.OPEN;
    }

    private static boolean ffd(Block block, String path) {
        ResourceLocation id = block.getRegistryName();
        return id != null && ResourcefulBees.FFD_MOD_ID.equals(id.getResourceDomain()) && path.equals(id.getResourcePath());
    }

    private static boolean ffd(Block block, String first, String second) { return ffd(block, first) || ffd(block, second); }

    private static Set<ResourceLocation> motionIds() {
        Set<ResourceLocation> ids = new HashSet<>();
        InputStream source = Objects.requireNonNull(BeeWanderTerrain.class.getResourceAsStream(MOTION_IDS), MOTION_IDS);
        try (InputStreamReader reader = new InputStreamReader(source, StandardCharsets.UTF_8)) {
            JsonObject namespaces = new JsonParser().parse(reader).getAsJsonObject();
            for (Map.Entry<String, JsonElement> namespace : namespaces.entrySet()) {
                for (JsonElement member : namespace.getValue().getAsJsonArray()) ids.add(new ResourceLocation(namespace.getKey(), member.getAsString()));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read default wander block projection", ex);
        }
        return ids;
    }

    private enum Cell {
        OPEN(PathNodeType.OPEN), BLOCKED(PathNodeType.BLOCKED), TRAPDOOR(PathNodeType.TRAPDOOR),
        DAMAGING(PathNodeType.DAMAGE_CACTUS), FIRE(PathNodeType.DAMAGE_FIRE), LAVA(PathNodeType.LAVA),
        WATER(PathNodeType.WATER), DOOR_OPEN(PathNodeType.DOOR_OPEN), FENCE(PathNodeType.FENCE), RAIL(PathNodeType.RAIL),
        CAUTIOUS(0.0F), STICKY_HONEY(8.0F), POWDER_SNOW(-1.0F), ON_POWDER_SNOW(0.0F);

        private final PathNodeType legacy;
        private final float fixedMalus;

        Cell(PathNodeType legacy) { this.legacy = legacy; this.fixedMalus = 0.0F; }
        Cell(float fixedMalus) { this.legacy = null; this.fixedMalus = fixedMalus; }
        float malus(EntityResourcefulBee bee) { return legacy == null ? fixedMalus : bee.getPathPriority(legacy); }
    }
}
