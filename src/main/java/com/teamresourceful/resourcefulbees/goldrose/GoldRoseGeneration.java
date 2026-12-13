package com.teamresourceful.resourcefulbees.goldrose;

import com.google.common.collect.ImmutableSet;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import java.util.Random;
import java.util.Set;

/** 1.12 decoration adapter for the pinned allows_gold_flower tag and placed feature. */
final class GoldRoseGeneration {
    // Exact 1.12 and FFD biome IDs, not broad Forge biome dictionary categories.
    private static final Set<ResourceLocation> BIOMES = ImmutableSet.<ResourceLocation>builder()
            .add(vanilla("plains"), vanilla("mutated_plains"), vanilla("ice_flats"), vanilla("swampland"),
                 vanilla("forest"), vanilla("mutated_forest"), vanilla("birch_forest"), vanilla("roofed_forest"),
                 vanilla("mutated_birch_forest"), vanilla("redwood_taiga"), vanilla("mutated_redwood_taiga"),
                 vanilla("taiga"), vanilla("taiga_cold"), vanilla("savanna"), vanilla("savanna_rock"),
                 vanilla("extreme_hills"), vanilla("extreme_hills_with_trees"), vanilla("jungle"),
                 new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "meadow"),
                 new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "grove"),
                 new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "mangrove_swamp"), vanilla("mutated_savanna"))
            .build();

    private GoldRoseGeneration() {}

    private static ResourceLocation vanilla(String path) {
        return new ResourceLocation("minecraft", path);
    }

    static Random randomFor(long seed, ChunkPos chunk) {
        // Do not consume the shared decoration Random. This is not the 26.3 seed/feature-index stream.
        return new Random(seed + chunk.x * 341873128712L + chunk.z * 132897987541L + GoldRoseContent.ID.hashCode());
    }

    static void generate(World world, ChunkPos chunk, Random random) {
        if (random.nextFloat() >= 1F / 8) return;
        Chunk terrain = world.getChunkFromChunkCoords(chunk.x, chunk.z);
        BlockGoldRoseBush block = GoldRoseContent.BLOCK;
        BlockPos.MutableBlockPos surface = new BlockPos.MutableBlockPos();
        for (int attempt = 0; attempt < 4; attempt++) {
            int x = chunk.getXStart() + random.nextInt(16);
            int z = chunk.getZStart() + random.nextInt(16);
            // WORLD_SURFACE_WG counts every non-air block, unlike legacy World#getHeight (light opacity).
            surface.setPos(x, terrain.getTopFilledSegment() + 15, z);
            while (!world.isOutsideBuildHeight(surface) && world.isAirBlock(surface)) surface.move(EnumFacing.DOWN);
            if (world.isOutsideBuildHeight(surface)) continue;

            BlockPos pos = surface.up();
            if (world.isOutsideBuildHeight(pos.up()) || world.getBlockState(pos).getBlock() != Blocks.AIR
                    || !BIOMES.contains(world.getBiome(pos).getRegistryName()) || !block.canPlaceBlockAt(world, pos)) continue;
            if (world.setBlockState(pos, block.getDefaultState(), 2)) world.setBlockState(pos.up(), block.upperState(), 2);
        }
    }
}
