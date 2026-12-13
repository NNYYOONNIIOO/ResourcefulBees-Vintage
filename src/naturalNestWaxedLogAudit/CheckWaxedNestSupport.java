package com.teamresourceful.resourcefulbees.worldgen;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedLog;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRotatedPillar;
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
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Random;

/** Exercises the mapped production generator at a fixed forest site. No server, tick or population thread. */
public final class CheckWaxedNestSupport {
    private static final BlockPos GROUND = new BlockPos(8, 64, 8);
    private static final BlockPos NEST = GROUND.up();
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation BIRCH_NEST = new ResourceLocation("resourcefulbees", "nest/birch/1");

    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        // The mapped fixture has no Forge tweaker. Supply FFD's literal tab-index reflection mapping only.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        set(remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
        set(remapper, "fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
        set(remapper, "methodNameMaps", ImmutableMap.of());
        set(Loader.instance(), "namedMods", Collections.emptyMap());

        BundledDefaults defaults = BundledDefaults.load();
        Field bundled = ResourcefulBees.class.getDeclaredField("bundledDefaults");
        bundled.setAccessible(true);
        bundled.set(null, defaults);
        BeeContent.load(defaults);
        ResourceLocation blocks = new ResourceLocation("minecraft:blocks");
        RegistryEvent.Register<Block> event = new RegistryEvent.Register<>(blocks, ForgeRegistries.BLOCKS);
        WaxContent.registerBlocks(event);
        PortContent.registerBlocks(event);
        GameRegistry.registerTileEntity(TileResourcefulNest.class, new ResourceLocation("resourcefulbees:tiered_beehive"));
        Block rooted = FFDBlocks.ROOTED_DIRT;
        ForgeRegistries.BLOCKS.register(rooted); // One real FFD block; no FFD mod lifecycle in the offline JVM.
        check(ForgeRegistries.BLOCKS.getValue(new ResourceLocation("farmers_future_delight", "rooted_dirt")) == rooted,
                "FFD positive control was not registered at its real ID");
        Block decoy = new BlockWaxedLog().setRegistryName(new ResourceLocation("audit_other", "waxed_log"));
        ForgeRegistries.BLOCKS.register(decoy);
        check(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2, "Expected default nest settings");
        Field generator = NaturalBeeNests.class.getDeclaredField("GENERATOR");
        generator.setAccessible(true);
        NaturalBeeNests production = (NaturalBeeNests) generator.get(null);
        File scratch = new File(args[0]);

        for (String name : new String[]{"waxed_log", "stripped_waxed_log"}) {
            IBlockState log = wax(name);
            for (EnumFacing.Axis axis : EnumFacing.Axis.values()) {
                run(name + "_" + axis.getName(), log.withProperty(BlockRotatedPillar.AXIS, axis), false, production, scratch);
            }
        }
        run("oak", Blocks.LOG.getDefaultState(), false, production, scratch);
        run("ffd_rooted_dirt", rooted.getDefaultState(), false, production, scratch);
        run("waxed_planks", wax("waxed_planks"), false, production, scratch);
        run("trimmed_waxed_planks", wax("trimmed_waxed_planks"), false, production, scratch);
        run("waxed_stairs", wax("waxed_stairs"), false, production, scratch);
        run("foreign_waxed_log", decoy.getDefaultState(), false, production, scratch);
        run("blocked_wax", wax("waxed_log"), true, production, scratch);
        run("blocked_oak", Blocks.LOG.getDefaultState(), true, production, scratch);
    }

    private static IBlockState wax(String path) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", path);
        Block block = WaxContent.block(path);
        check(block != null && id.equals(block.getRegistryName()) && ForgeRegistries.BLOCKS.getValue(id) == block,
                "Expected actual registered RB block: " + id);
        return block.getDefaultState();
    }

    private static void run(String name, IBlockState ground, boolean covered, NaturalBeeNests production, File scratch) {
        FixtureWorld world = new FixtureWorld(scratch, ground, covered);
        int duration = BeeContent.definition(COAL).hiveTime();
        Rolls rolls = new Rolls(duration);
        production.generate(rolls, 0, 0, world, null, world.chunks);
        check(rolls.attempts == 1, "Expected one fixed candidate attempt");
        if (world.writes == 0) {
            check(world.tile == null && world.changed == 0 && rolls.index == 3 && !rolls.material,
                    "Rejected site got partial writes or later random draws: " + name);
            System.out.println("WAX_NEST " + name + " none exits=" + world.exits);
            return;
        }
        IBlockState state = world.getBlockState(NEST);
        check(world.writes == 1 && world.changed == 1 && rolls.index == 7 && rolls.material && world.exits == 4,
                "Successful site did not take the normal path: " + name);
        check(BIRCH_NEST.equals(state.getBlock().getRegistryName()) && ((BlockResourcefulNest) state.getBlock()).tier() == HiveTier.ONE
                && state.getValue(BlockResourcefulNest.FACING) == EnumFacing.EAST, "Wrong nest: " + state);
        NBTTagList bees = world.tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        check(bees.tagCount() == 1, "Expected exactly one initialized occupant");
        NBTTagCompound first = bees.getCompoundTagAt(0);
        NBTTagCompound bee = first.getCompoundTag("EntityData");
        check(COAL.toString().equals(bee.getString("id")) && !bee.getBoolean("HasNectar") && first.getInteger("TicksInHive") == 7
                && first.getInteger("MinOccupationTicks") == 2 * duration, "Unexpected occupant: " + first);
        System.out.println("WAX_NEST " + name + " " + state.getBlock().getRegistryName() + " east " + COAL + " exits=" + world.exits);
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    private static void set(Object instance, String name, Object value) throws ReflectiveOperationException {
        Field field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    private static final class Rolls extends Random {
        private final int duration;
        int attempts, index;
        boolean material;
        Rolls(int duration) { this.duration = duration; }
        @Override protected int next(int bits) { throw new AssertionError("Unscripted RNG: " + bits); }
        @Override public float nextFloat() {
            check(attempts++ == 0 && index == 0, "Unexpected rarity roll");
            return 0F;
        }
        @Override public boolean nextBoolean() {
            check(index == 4 && !material, "Unexpected material roll");
            material = true; // birch in the fixed forest palette
            return true;
        }
        @Override public int nextInt(int bound) {
            check(attempts == 1, "Draw outside fixed attempt");
            int[] bounds = {16, 16, 10, 4, 2, 80, duration};
            int[] values = {8, 8, 9, 1, 1, 0, 7};
            check(index < bounds.length && bound == bounds[index], "Wrong draw bound at " + index + ": " + bound);
            check(index < 4 || material, "Occupant draws preceded nest selection");
            return values[index++];
        }
    }

    private static final class FixtureWorld extends World {
        final IChunkProvider chunks = new IChunkProvider() {
            @Override public Chunk getLoadedChunk(int x, int z) { return isChunkGeneratedAt(x, z) ? chunk : null; }
            @Override public Chunk provideChunk(int x, int z) { throw new AssertionError("Unexpected chunk generation"); }
            @Override public boolean tick() { throw new AssertionError("Unexpected provider tick"); }
            @Override public String makeString() { return "one-chunk offline substrate fixture"; }
            @Override public boolean isChunkGeneratedAt(int x, int z) { return (x | z) == 0; }
        };
        final Chunk chunk;
        final IBlockState ground;
        final boolean covered;
        IBlockState nest;
        TileEntity tile;
        int writes, changed, exits;

        FixtureWorld(File scratch, IBlockState ground, boolean covered) {
            super(new SaveHandlerMP() { @Override public File getWorldDirectory() { return scratch; } },
                    new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "nest-substrate"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            this.ground = ground;
            this.covered = covered;
            // A vanilla marker in the same section yields the real Chunk surface-scan ceiling without population.
            ChunkPrimer primer = new ChunkPrimer();
            primer.setBlockState(12, GROUND.getY(), 12, Blocks.STONE.getDefaultState());
            chunk = new Chunk(this, primer, 0, 0);
            check(chunk.getTopFilledSegment() == GROUND.getY(), "Unexpected scan ceiling");
        }
        @Override protected IChunkProvider createChunkProvider() { return chunks; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return chunks.isChunkGeneratedAt(x, z); }
        @Override public Chunk getChunkFromChunkCoords(int x, int z) {
            check(chunks.isChunkGeneratedAt(x, z), "Tried to access unloaded chunk");
            return chunk;
        }
        @Override public Biome getBiome(BlockPos pos) { return Biomes.FOREST; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            check(isBlockLoaded(pos), "Read outside test chunk at " + pos);
            if (GROUND.equals(pos)) return ground;
            if (GROUND.down().equals(pos)) return Blocks.STONE.getDefaultState();
            if (NEST.equals(pos) && nest != null) return nest;
            if (pos.getY() == NEST.getY() && Math.abs(pos.getX() - NEST.getX()) + Math.abs(pos.getZ() - NEST.getZ()) == 1) {
                exits++;
                if (covered) return Blocks.STONE.getDefaultState();
            }
            return Blocks.AIR.getDefaultState();
        }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            check(writes++ == 0 && !covered && pos.equals(NEST) && flags == 2 && state.getBlock() instanceof BlockResourcefulNest,
                    "Unexpected world write: " + pos + " " + state);
            nest = state;
            tile = state.getBlock().createTileEntity(this, state);
            check(tile instanceof TileResourcefulNest, "Production nest did not create its tile");
            tile.setWorld(this);
            tile.setPos(pos);
            return true;
        }
        @Override public TileEntity getTileEntity(BlockPos pos) { return NEST.equals(pos) ? tile : null; }
        @Override public void markChunkDirty(BlockPos pos, TileEntity saved) {
            check(NEST.equals(pos) && tile == saved, "Unexpected dirty mark at " + pos);
            changed++;
        }
    }
}
