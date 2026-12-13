package com.teamresourceful.resourcefulbees.smoke.r89forge;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** R85 native terrain predicates, with chunk admission owned by the R89 gate. */
final class NativeSurface implements TerrainLane.Source<Chunk> {
    private final ChunkProviderServer provider;
    private final Runnable phase;

    NativeSurface(ChunkProviderServer provider, Runnable phase) {
        this.provider = provider;
        this.phase = phase;
    }

    @SuppressWarnings("deprecation") // Retain the R85 native standing predicate on Minecraft 1.12.2.
    @Override public TerrainLane.Feet center(Chunk chunk, TerrainLane.Point pos) {
        int x = pos.x, z = pos.z;
        int y = surfaceY(chunk, x, z);
        require(y + 2 < TerrainLane.HEIGHT, "Cannot read native center feet and head inside the Normal world");
        BlockPos floor = new BlockPos(x, y, z);
        IBlockState support = chunk.getBlockState(floor);
        IBlockState feet = chunk.getBlockState(floor.up());
        IBlockState head = chunk.getBlockState(floor.up(2));
        Biome biome = nativeBiome(chunk, x, z);
        Material material = support.getMaterial();
        // No fallback or context outside the three already measured cells in this column.
        boolean dryClear = feet.getBlock() == Blocks.AIR && head.getBlock() == Blocks.AIR
                && material.blocksMovement() && !material.isLiquid() && support.isTopSolid()
                && support.getBlock() != Blocks.MAGMA
                && Block.FULL_BLOCK_AABB.equals(support.getCollisionBoundingBox(
                        new ColumnAccess(floor, support, feet, head, biome), floor));
        return new TerrainLane.Feet(y + 1, biome.getRegistryName().toString(), dryClear);
    }

    @Override public TerrainLane.Column surface(Chunk chunk, TerrainLane.Point pos) {
        return new TerrainLane.Column(surfaceY(chunk, pos.x, pos.z), nativeBiome(chunk, pos.x, pos.z).getRegistryName().toString());
    }

    @Override public void checkPhase() { phase.run(); }
    @Override public int loadedCount() { return provider.getLoadedChunkCount(); }
    @Override public Chunk loaded(int cx, int cz) { return provider.getLoadedChunk(cx, cz); }
    @Override public Chunk provide(int cx, int cz) { return provider.provideChunk(cx, cz); }
    @Override public boolean isNativeAt(Chunk chunk, int cx, int cz) {
        return chunk.getClass() == Chunk.class && chunk.x == cx && chunk.z == cz;
    }
    @Override public boolean isPopulated(Chunk chunk) { return chunk.isTerrainPopulated(); }

    private static int surfaceY(Chunk chunk, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        return TerrainLane.surfaceY(chunk.getTopFilledSegment(),
                y -> chunk.getBlockState(pos.setPos(x, y, z)).getBlock() == Blocks.AIR);
    }

    private static Biome nativeBiome(Chunk chunk, int x, int z) {
        // Chunk.getBiome can populate a missing value or default it to Plains. Read the saved native array.
        byte[] stored = chunk.getBiomeArray();
        require(stored.length == 256, "Expected the Normal native column biome array");
        int id = stored[((z & 15) << 4) | (x & 15)] & 255;
        Biome biome = id == 255 ? null : Biome.getBiome(id);
        require(biome != null && Biome.getIdForBiome(biome) == id && biome.getRegistryName() != null,
                "Missing native biome at " + x + "," + z);
        return biome;
    }

    private static final class ColumnAccess implements IBlockAccess {
        private final BlockPos floor;
        private final IBlockState[] states;
        private final Biome biome;

        ColumnAccess(BlockPos floor, IBlockState support, IBlockState feet, IBlockState head, Biome biome) {
            this.floor = floor;
            this.states = new IBlockState[] {support, feet, head};
            this.biome = biome;
        }

        private int index(BlockPos pos) {
            int i = pos.getY() - floor.getY();
            require(pos.getX() == floor.getX() && pos.getZ() == floor.getZ() && i >= 0 && i < states.length,
                    "Collision support needs context outside the measured column");
            return i;
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return states[index(pos)]; }
        @Override public boolean isAirBlock(BlockPos pos) { return getBlockState(pos).getBlock() == Blocks.AIR; }
        @Override public Biome getBiome(BlockPos pos) { index(pos); return biome; }
        @Override public WorldType getWorldType() { return WorldType.DEFAULT; }
        @Override public TileEntity getTileEntity(BlockPos pos) { throw unsupported(); }
        @Override public int getCombinedLight(BlockPos pos, int light) { throw unsupported(); }
        @Override public int getStrongPower(BlockPos pos, EnumFacing direction) { throw unsupported(); }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) { throw unsupported(); }

        private static IllegalStateException unsupported() {
            return new IllegalStateException("Collision support needs unsupported world context");
        }
    }
}
