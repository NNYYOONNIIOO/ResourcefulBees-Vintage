package com.teamresourceful.resourcefulbees.smoke.openworldend;

import net.minecraft.block.Block;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.WorldProviderEnd;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldServerMulti;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProviderSingle;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.gen.NoiseGeneratorSimplex;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

/** The attached native biome source and base-terrain seam; never constructs or requests a Chunk. */
final class EndScoutSource {
    static final String NATIVE_BIOME = "minecraft:sky";
    final WorldServer world;
    final ChunkProviderServer chunks;
    final ChunkGeneratorEnd generator;
    final BiomeProviderSingle biomes;

    static EndScoutSource attach(WorldServer world, long seed) {
        require(world.getClass() == WorldServerMulti.class && !world.isRemote
                        && world.provider.getClass() == WorldProviderEnd.class
                        && world.provider.getDimension() == 1 && world.provider.getDimensionType() == DimensionType.THE_END
                        && DimensionManager.getWorld(1) == world,
                "Not the registered native server End");
        require(world.getSeed() == seed && world.getWorldType() == WorldType.DEFAULT
                        && world.getWorldInfo().getGeneratorOptions().isEmpty() && world.getWorldInfo().isMapFeaturesEnabled(),
                "Not the pinned Normal End world settings");
        ChunkProviderServer chunks = world.getChunkProvider();
        require(chunks.getClass() == ChunkProviderServer.class && chunks.chunkGenerator.getClass() == ChunkGeneratorEnd.class
                        && world.getBiomeProvider().getClass() == BiomeProviderSingle.class,
                "Custom End chunk generator or biome source");
        return new EndScoutSource(world, chunks, (ChunkGeneratorEnd) chunks.chunkGenerator,
                (BiomeProviderSingle) world.getBiomeProvider());
    }

    private EndScoutSource(WorldServer world, ChunkProviderServer chunks, ChunkGeneratorEnd generator, BiomeProviderSingle biomes) {
        this.world = world;
        this.chunks = chunks;
        this.generator = generator;
        this.biomes = biomes;
        require(world == ReflectionHelper.getPrivateValue(ChunkProviderServer.class, chunks, "world", "field_73251_h")
                        && world == ReflectionHelper.getPrivateValue(ChunkGeneratorEnd.class, generator, "world", "field_73230_p")
                        && Boolean.TRUE.equals(ReflectionHelper.getPrivateValue(ChunkGeneratorEnd.class, generator,
                        "mapFeaturesEnabled", "field_73229_q")),
                "End provider/generator is not bound to this world and settings");
        checkNoiseType(NoiseGeneratorOctaves.class, "lperlinNoise1", "field_185969_i");
        checkNoiseType(NoiseGeneratorOctaves.class, "lperlinNoise2", "field_185970_j");
        checkNoiseType(NoiseGeneratorOctaves.class, "perlinNoise1", "field_185971_k");
        checkNoiseType(NoiseGeneratorSimplex.class, "islandNoise", "field_185973_o");
        checkAttachedAndEmpty();
    }

    private void checkNoiseType(Class<?> nativeType, String mcp, String srg) {
        Object noise = ReflectionHelper.getPrivateValue(ChunkGeneratorEnd.class, generator, mcp, srg);
        require(noise != null && noise.getClass() == nativeType, "Replaced native End noise source: " + mcp);
    }

    void checkAttachedAndEmpty() {
        require(DimensionManager.getWorld(1) == world && world.getChunkProvider() == chunks
                        && chunks.chunkGenerator == generator && chunks.getLoadedChunkCount() == 0
                        && world.getBiomeProvider() == biomes && world.provider.getBiomeProvider() == biomes
                        && biomes.isFixedBiome() && biomes.getFixedBiome() == Biomes.SKY && checkedBiome(Biomes.SKY).equals(NATIVE_BIOME),
                "End attachments changed, biome was not native SKY, or a chunk is loaded");
    }

    EndFrame.Column[] readBase(int cx, int cz) {
        ChunkPrimer scratch = new ChunkPrimer();
        generator.setBlocksInChunk(cx, cz, scratch);  // base terrain only; leaves native generator scratch buffers, not Chunks
        EndFrame.Column[] columns = new EndFrame.Column[EndFrame.POINTS];
        for (int i = 0; i < columns.length; i++) {
            int x = EndFrame.localX(i), z = EndFrame.localZ(i);
            String biome = checkedBiome(biomes.getBiome(new BlockPos((cx << 4) + x, EndFrame.BIOME_Y, (cz << 4) + z)));
            int top = EndFrame.VOID;
            for (int y = 255; y >= 0; y--) {
                Block block = scratch.getBlockState(x, y, z).getBlock();
                if (block == Blocks.AIR) continue;
                require(y <= EndFrame.MAX_BASE_Y && block == Blocks.END_STONE, "Unexpected top state in native End base primer");
                top = y;
                break;
            }
            columns[i] = new EndFrame.Column(biome, top);
        }
        return columns;
    }

    private static String checkedBiome(Biome biome) {
        require(biome == Biomes.SKY && biome.getRegistryName() != null && NATIVE_BIOME.equals(biome.getRegistryName().toString()),
                "Not the legacy native End biome");
        return biome.getRegistryName().toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
