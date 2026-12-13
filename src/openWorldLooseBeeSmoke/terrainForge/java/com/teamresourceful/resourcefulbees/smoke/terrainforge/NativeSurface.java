package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

import java.util.HashMap;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.terrainforge.BlindTerrain.require;

/** Fresh, provider-owned Normal chunks; intentionally read the pre-decoration substrate. */
final class NativeSurface implements BlindTerrain.Source {
    private final ChunkProviderServer provider;
    private final Map<Long, Chunk> requested = new HashMap<>();

    NativeSurface(ChunkProviderServer provider) {
        this.provider = provider;
        require(provider.getLoadedChunkCount() == 0, "Unexpected preload before the blind scout");
    }

    @Override public BlindTerrain.Center center(int x, int z) {
        Chunk chunk = chunk(x, z);
        int y = surfaceY(chunk, x, z);
        require(y + 2 < BlindTerrain.HEIGHT, "Cannot read center feet and head inside the Normal world");
        BlockPos floor = new BlockPos(x, y, z);
        IBlockState support = chunk.getBlockState(floor);
        IBlockState feet = chunk.getBlockState(floor.up());
        IBlockState head = chunk.getBlockState(floor.up(2));
        Biome biome = nativeBiome(chunk, x, z);
        Material material = support.getMaterial();
        // Full, solid floor plus literal air in both body cells. The collision query cannot load
        // a neighbor (not even at this protocol's chunk corners), read tiles, or invoke the world.
        boolean dryClear = feet.getBlock() == Blocks.AIR && head.getBlock() == Blocks.AIR
                && material.blocksMovement() && !material.isLiquid() && support.isTopSolid()
                && support.getBlock() != Blocks.MAGMA
                && Block.FULL_BLOCK_AABB.equals(support.getCollisionBoundingBox(
                        new ColumnAccess(floor, support, feet, head, biome), floor));
        return new BlindTerrain.Center(y + 1, biome.getRegistryName().toString(), dryClear);
    }

    @Override public BlindTerrain.Column surface(int x, int z) {
        Chunk chunk = chunk(x, z);
        return new BlindTerrain.Column(surfaceY(chunk, x, z), nativeBiome(chunk, x, z).getRegistryName().toString());
    }

    private Chunk chunk(int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        // Centers are (0,0) mod 4 in chunk space; cells are (odd,odd). Every
        // cardinal neighbor has mixed parity, so Chunk.populate(provider,generator)
        // can never find the 2x2 it needs to decorate any requested chunk.
        require((x & 15) == 0 && (z & 15) == 0 && (cx & 1) == (cz & 1)
                        && Math.abs(cx) <= 23 && Math.abs(cz) <= 23, "Unexpected blind column geometry");
        long key = ChunkPos.asLong(cx, cz);
        Chunk result = requested.get(key);
        if (result == null) {
            require(provider.getLoadedChunkCount() == requested.size() && provider.getLoadedChunk(cx, cz) == null,
                    "Unexpected loaded terrain before request");
            result = provider.provideChunk(cx, cz);
            require(result != null && result.getClass() == Chunk.class && result.x == cx && result.z == cz,
                    "Missing/wrong native Normal chunk");
            requested.put(key, result);
            require(provider.getLoadedChunkCount() == requested.size() && requested.size() <= 645,
                    "Native chunk footprint exceeded the blind request set");
        }
        require(provider.getLoadedChunk(cx, cz) == result && !result.isTerrainPopulated(),
                "Missing/replaced chunk or unexpected population");
        return result;
    }

    int confirmPrePopulation() {
        require(provider.getLoadedChunkCount() == requested.size(), "Native chunk footprint changed while reading");
        for (Chunk chunk : requested.values()) {
            require(provider.getLoadedChunk(chunk.x, chunk.z) == chunk && !chunk.isTerrainPopulated(),
                    "Requested terrain no longer isolated and pre-population");
        }
        return requested.size();
    }

    private static int surfaceY(Chunk chunk, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        return BlindTerrain.surfaceY(chunk.getTopFilledSegment(),
                y -> chunk.getBlockState(pos.setPos(x, y, z)).getBlock() == Blocks.AIR);
    }

    private static Biome nativeBiome(Chunk chunk, int x, int z) {
        // Do not call Chunk.getBiome: a missing/unregistered entry can be filled or default to Plains.
        byte[] stored = chunk.getBiomeArray();
        require(stored.length == 256, "Expected the Normal native column biome array");
        int id = stored[((z & 15) << 4) | (x & 15)] & 255;
        Biome biome = id == 255 ? null : Biome.getBiome(id);
        require(biome != null && biome.getRegistryName() != null, "Missing native biome at " + x + "," + z);
        return biome;
    }

    /** Only supplies the three already-read same-column states to the floor collision method. */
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
