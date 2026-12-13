package com.teamresourceful.resourcefulbees.worldgen;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderHell;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import xy177.farmersfuturedelight.common.registry.FFDBiomes;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeData;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeManager;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;

/** Actual generator and tile NBT against old and restored palettes. No server start, chunk generation, or ticks. */
public final class CheckNestHabitat {
    private static final long SEED = 9963505L;
    private static final BlockPos ORIGIN = new BlockPos(-104, 0, 232);
    private static final BlockPos NEST = ORIGIN.up(112);
    private static final int CHUNK_X = ORIGIN.getX() >> 4, CHUNK_Z = ORIGIN.getZ() >> 4;

    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        // Mapped offline JVM has no Forge tweaker; supply only the FFD literal CreativeTabs SRG name.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        field(remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
        field(remapper, "fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
        field(remapper, "methodNameMaps", ImmutableMap.of());
        field(Loader.instance(), "namedMods", Collections.emptyMap());
        ForgeRegistries.BIOMES.registerAll(FFDBiomes.CRIMSON_FOREST, FFDBiomes.WARPED_FOREST,
                FFDBiomes.SOUL_SAND_VALLEY, FFDBiomes.BASALT_DELTAS);
        BundledDefaults defaults = BundledDefaults.load();
        Field bundledDefaults = ResourcefulBees.class.getDeclaredField("bundledDefaults");
        bundledDefaults.setAccessible(true);
        bundledDefaults.set(null, defaults);
        BeeContent.load(defaults);
        GameRegistry.registerTileEntity(TileResourcefulNest.class, new ResourceLocation("resourcefulbees:tiered_beehive"));
        PortContent.registerBlocks(new RegistryEvent.Register<Block>(new ResourceLocation("minecraft:blocks"), ForgeRegistries.BLOCKS));
        check(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2, "Expected default worldgen config");

        Field generator = NaturalBeeNests.class.getDeclaredField("GENERATOR");
        generator.setAccessible(true);
        NaturalBeeNests production = (NaturalBeeNests) generator.get(null);
        FixtureWorld world = new FixtureWorld(new File(args[0]));
        try {
            check(!NetherGeneration.isModern(world), "Legacy control has a modern source");
            run("legacy", production, world);
            NetherGeneration.create(world, false, SEED);
            NetherBiomeSource source = NetherGeneration.source(world);
            check(source != null, "FFD modern Nether is not active");
            check(source.get(ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ()) == FFDVerticalBiome.WARPED_FOREST
                            && source.get(NEST.getX(), NEST.getY(), NEST.getZ()) == FFDVerticalBiome.NETHER_WASTES,
                    "Fixed seed-only control changed: origin " + source.get(ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ()).registryName()
                            + ", nest " + source.get(NEST.getX(), NEST.getY(), NEST.getZ()).registryName());
            requireBiome(world, ORIGIN, FFDVerticalBiome.WARPED_FOREST);
            requireBiome(world, NEST, FFDVerticalBiome.NETHER_WASTES);
            run("uncached", production, world);

            // One engineered loaded column: origin at Y=0 is crimson, placement at Y=112 is warped.
            // FFD vertical data spans -64..319 in 4x4x4 cells; clip the split away from either zoom boundary.
            int[] cells = new int[FFDVerticalBiomeData.ENTRY_COUNT];
            int split = (64 + 64) / FFDVerticalBiomeData.CELL_SIZE * FFDVerticalBiomeData.CELLS_X * FFDVerticalBiomeData.CELLS_Z;
            Arrays.fill(cells, 0, split, FFDVerticalBiome.CRIMSON_FOREST.id());
            Arrays.fill(cells, split, cells.length, FFDVerticalBiome.WARPED_FOREST.id());
            FFDVerticalBiomeManager.put(world, CHUNK_X, CHUNK_Z, new FFDVerticalBiomeData(cells));
            NBTTagCompound nbt = new NBTTagCompound();
            FFDVerticalBiomeManager.saveChunkData(new ChunkDataEvent.Save(world.chunk, nbt));
            check(!nbt.hasNoTags(), "FFD save handler wrote no palette");
            FFDVerticalBiomeManager.unloadChunk(new ChunkEvent.Unload(world.chunk));
            requireBiome(world, NEST, FFDVerticalBiome.NETHER_WASTES);
            FFDVerticalBiomeManager.loadChunkData(new ChunkDataEvent.Load(world.chunk, nbt.copy()));
            requireBiome(world, ORIGIN, FFDVerticalBiome.CRIMSON_FOREST);
            requireBiome(world, NEST, FFDVerticalBiome.WARPED_FOREST);
            run("restored", production, world);
            FFDVerticalBiomeManager.unloadChunk(new ChunkEvent.Unload(world.chunk));
            requireBiome(world, ORIGIN, FFDVerticalBiome.WARPED_FOREST);
            requireBiome(world, NEST, FFDVerticalBiome.NETHER_WASTES);
            run("unloaded", production, world);
        } finally {
            FFDVerticalBiomeManager.unloadWorld(new WorldEvent.Unload(world));
        }
    }

    private static void run(String name, NaturalBeeNests production, FixtureWorld world) {
        world.tile = null;
        world.nestState = null;
        world.marked = 0;
        Rolls rolls = new Rolls();
        production.generate(rolls, CHUNK_X, CHUNK_Z, world, null, world.chunks);
        check(world.nestState != null && world.marked == 1, "Exactly one written nest and initialized tile: " + name);
        check(world.nestState.getValue(BlockResourcefulNest.FACING) == EnumFacing.NORTH && rolls.complete(),
                "Facing, scan, attempts or RNG ordering changed: " + name);
        BlockResourcefulNest block = (BlockResourcefulNest) world.nestState.getBlock();
        check(block.tier() == HiveTier.ONE, "Generated nest must be tier one");
        NBTTagList bees = world.tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        check(bees.tagCount() == 1, "Wrong occupant count: " + name);
        NBTTagCompound occupant = bees.getCompoundTagAt(0);
        NBTTagCompound bee = occupant.getCompoundTag("EntityData");
        String id = bee.getString("id");
        int duration = BeeContent.definition(new ResourceLocation(id)).hiveTime();
        check(rolls.duration == duration && occupant.getInteger("TicksInHive") == 7
                        && occupant.getInteger("MinOccupationTicks") == 2 * duration && !bee.getBoolean("HasNectar"),
                "Unexpected initialized occupant NBT: " + occupant);
        System.out.println("NEST " + name + " " + block.getRegistryName() + " " + id + " " + rolls.weight);
    }

    private static void requireBiome(World world, BlockPos pos, FFDVerticalBiome expected) {
        FFDVerticalBiome found = FFDVerticalBiomeManager.getBiome(world, pos);
        check(expected == found, "Native FFD biome at " + pos + ": " + found.registryName() + " vs " + expected.registryName());
    }

    private static void field(Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private static void check(boolean expected, String message) {
        if (!expected) throw new AssertionError(message);
    }

    private static final class Rolls extends Random {
        private int index, tries, choices;
        int weight, duration;
        @Override protected int next(int bits) { throw new AssertionError("Unexpected random bits: " + bits); }
        @Override public float nextFloat() {
            int attempt = tries++;
            check((attempt == 0 && index == 0) || (attempt > 0 && attempt < 3 && index == 7), "Unexpected attempt draw");
            return attempt == 0 ? 0.0F : 0.5F;
        }
        @Override public boolean nextBoolean() {
            check(tries == 1 && index == 4 && choices++ == 0, "Unexpected material draw");
            return true;
        }
        @Override public int nextInt(int bound) {
            check(tries == 1, "Unexpected candidate draw");
            switch (index++) {
                case 0: case 1: check(bound == 16, "Unexpected square bound"); return 8;
                case 2: check(bound == 235, "Unexpected ceiling range"); return 102;
                case 3: check(bound == 4, "Unexpected exit count"); return 0;
                case 4: check(bound == 2 && choices == 1, "Unexpected occupant count draw"); return 1;
                case 5: check(bound == 24 || bound == 32, "Unexpected weight total"); weight = bound; return bound - 1;
                case 6: check(bound > 7, "Unexpected duration bound"); duration = bound; return 7;
                default: throw new AssertionError("Unexpected nextInt(" + bound + ")");
            }
        }
        boolean complete() { return tries == 3 && index == 7 && choices == 1; }
    }

    private static final class FixtureWorld extends World {
        final Chunk chunk = new Chunk(this, CHUNK_X, CHUNK_Z);
        final IChunkProvider chunks = new IChunkProvider() {
            @Override public Chunk getLoadedChunk(int x, int z) { return isChunkGeneratedAt(x, z) ? chunk : null; }
            @Override public Chunk provideChunk(int x, int z) { throw new AssertionError("Unexpected chunk generation"); }
            @Override public boolean tick() { throw new AssertionError("Unexpected tick"); }
            @Override public String makeString() { return "one-chunk offline fixture"; }
            @Override public boolean isChunkGeneratedAt(int x, int z) { return x == CHUNK_X && z == CHUNK_Z; }
        };
        IBlockState nestState;
        TileResourcefulNest tile;
        int marked;

        FixtureWorld(File scratch) {
            super(new SaveHandlerMP() { @Override public File getWorldDirectory() { return scratch; } },
                    new WorldInfo(new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "nest-habitat"),
                    hell(), new Profiler(), false);
            provider.setWorld(this);
            check(provider.isNether(), "Fixture provider is not a native Nether provider");
        }
        private static WorldProviderHell hell() {
            WorldProviderHell provider = new WorldProviderHell();
            provider.setDimension(-1);
            return provider;
        }
        @Override public int getActualHeight() { return 256; }
        @Override protected IChunkProvider createChunkProvider() { return chunks; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return chunks.isChunkGeneratedAt(x, z); }
        @Override public Biome getBiome(BlockPos at) { return Biomes.HELL; }
        @Override public IBlockState getBlockState(BlockPos at) {
            check(isBlockLoaded(at), "Unexpected block read outside the test chunk: " + at);
            if (at.equals(NEST.down())) return Blocks.NETHERRACK.getDefaultState();
            if (at.equals(NEST) && nestState != null) return nestState;
            return Blocks.AIR.getDefaultState();
        }
        @Override public boolean setBlockState(BlockPos at, IBlockState state, int flags) {
            check(at.equals(NEST) && state.getBlock() instanceof BlockResourcefulNest && flags == 2 && nestState == null,
                    "Unexpected world write: " + at + " " + state);
            nestState = state;
            tile = new TileResourcefulNest();
            tile.setWorld(this);
            tile.setPos(at);
            return true;
        }
        @Override public TileEntity getTileEntity(BlockPos at) { return at.equals(NEST) ? tile : null; }
        @Override public void markChunkDirty(BlockPos at, TileEntity dirty) {
            check(at.equals(NEST) && dirty == tile, "Unexpected dirty mark: " + at);
            marked++;
        }
    }
}
