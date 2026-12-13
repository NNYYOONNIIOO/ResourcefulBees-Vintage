package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

public class NaturalBeeNestsTest {
    private static final BlockPos COLUMN = new BlockPos(7, 0, 7);

    @BeforeClass
    public static void bootstrap() { Bootstrap.register(); }

    @Test
    public void fixedPlacementDefaultsMatchArchive() throws IOException {
        assertTrue(WorldGenConfig.generateBeeNests);
        assertEquals(2, WorldGenConfig.hiveMaxBees);
        for (NaturalBeeNests.Placement placement : NaturalBeeNests.Placement.values()) {
            String placedFeature = placement.name().toLowerCase(java.util.Locale.ROOT) + "_nests";
            JsonObject modifier = DefaultBeeSpawnsTest.read(DefaultBeeSpawnsTest.UPSTREAM.resolve("neoforge/biome_modifier/" + placedFeature + ".json"));
            assertEquals("resourcefulbees:nests", modifier.get("type").getAsString());
            assertEquals("resourcefulbees:" + placedFeature, modifier.getAsJsonArray("features").get(0).getAsString());
            JsonArray steps = DefaultBeeSpawnsTest.read(DefaultBeeSpawnsTest.UPSTREAM.resolve("worldgen/placed_feature/" + placedFeature + ".json"))
                    .getAsJsonArray("placement");
            assertEquals(4, steps.size());
            assertEquals(placement.attempts, steps.get(0).getAsJsonObject().get("count").getAsInt());
            assertEquals(placement.chance, steps.get(1).getAsJsonObject().get("chance").getAsInt());
            assertEquals("minecraft:in_square", steps.get(2).getAsJsonObject().get("type").getAsString());
            assertEquals("minecraft:biome", steps.get(3).getAsJsonObject().get("type").getAsString());
        }
    }

    @Test
    public void surfaceCountsFoliageAndWaterAndDoesNotDigForAnotherSite() {
        Terrain world = new Terrain();
        BlockPos leaf = COLUMN.up(30);
        world.set(leaf, Blocks.LEAVES.getDefaultState());
        assertEquals(leaf.up(), NaturalBeeNests.surfaceSite(world, draw(9), COLUMN, -64, 64, 320));
        BlockPos surface = COLUMN.up(40);
        world.set(surface, Blocks.FLOWING_WATER.getDefaultState());
        assertNull(NaturalBeeNests.surfaceSite(world, draw(9), COLUMN, -64, 64, 320));
        assertEquals(surface.up(), NaturalBeeNests.surfaceSite(world, draw(0), COLUMN, -64, 64, 320));
        world.set(surface, Blocks.BEDROCK.getDefaultState());
        assertNull(NaturalBeeNests.surfaceSite(world, draw(0), COLUMN, -64, 64, 320));
        assertTrue(NestTerrain.supports(Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE)));
        assertFalse(NestTerrain.supports(Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE_SMOOTH)));
        Terrain extended = new Terrain();
        extended.set(COLUMN.down(35), Blocks.DIRT.getDefaultState());
        assertEquals(COLUMN.down(34), NaturalBeeNests.surfaceSite(extended, draw(0), COLUMN, -64, 0, 320));
        extended.set(COLUMN.up(319), Blocks.STONE.getDefaultState());
        assertNull(NaturalBeeNests.surfaceSite(extended, draw(0), COLUMN, -64, 320, 320));
    }

    @Test
    public void endEmptySurfaceDrawCanEnableTheSecondRarityGate() {
        checkEndSecondRoll(5324, true, 9);
    }

    @Test
    public void endEmptySurfaceDrawCanSuppressTheSecondRarityGate() {
        checkEndSecondRoll(5139, false, 0);
    }

    private static void checkEndSecondRoll(long seed, boolean hits, int followingDraw) {
        // Passing first rarity and taking X/Z leaves one real java.util.Random stream per case.
        // Omitting the water draw makes the second gate read the opposite result for both seeds.
        Random random = new Random(seed);
        NaturalBeeNests.Placement end = NaturalBeeNests.Placement.END;
        assertTrue("first rarity for seed " + seed, end.roll(random));
        BlockPos origin = new BlockPos(random.nextInt(16), 0, random.nextInt(16));
        assertNull(NaturalBeeNests.surfaceSite(new Terrain(), random, origin, 0, 64, 256));
        assertEquals("second rarity after a void column, seed " + seed, hits, end.roll(random));
        assertEquals("RNG after second rarity, seed " + seed, followingDraw, random.nextInt(16));
    }

    @Test
    public void ceilingSearchWrapsAndSkipsLavaUnlessTheRollPasses() {
        Terrain world = new Terrain();
        world.set(COLUMN.up(19), Blocks.SOUL_SAND.getDefaultState());
        world.set(COLUMN.up(59), Blocks.FLOWING_LAVA.getDefaultState());
        world.set(COLUMN.up(117), Blocks.NETHERRACK.getDefaultState()); // Air above this is outside the scan.
        assertEquals(COLUMN.up(60), NaturalBeeNests.ceilingSite(world, draw(0, 0), COLUMN, 0, 128));
        assertEquals(COLUMN.up(20), NaturalBeeNests.ceilingSite(world, draw(60, 9), COLUMN, 0, 128));
        assertNull(NaturalBeeNests.ceilingSite(world, draw(), COLUMN, 0, 21));
    }

    @Test
    public void platformOnlyReplacesMatchingFluidAndUnloadedIsNotAir() {
        Terrain world = new Terrain();
        for (EnumFacing face : EnumFacing.HORIZONTALS) world.set(COLUMN.offset(face), Blocks.STONE.getDefaultState());
        world.set(COLUMN.east(), null);
        assertNull(NaturalBeeNests.facing(world, draw(), COLUMN));
        world.set(COLUMN.west(), Blocks.AIR.getDefaultState());
        assertEquals(EnumFacing.WEST, NaturalBeeNests.facing(world, draw(0), COLUMN));
        BlockPos ground = COLUMN.down();
        world.set(ground, Blocks.FLOWING_WATER.getDefaultState());
        world.set(ground.west(), Blocks.WATER.getDefaultState());
        world.set(ground.east(), Blocks.SAND.getDefaultState());
        world.set(ground.north(), Blocks.WATER.getDefaultState());
        IBlockState ice = Blocks.PACKED_ICE.getDefaultState();
        NaturalBeeNests.platform(world, ground, EnumFacing.WEST, NestTerrain.Fluid.WATER, ice);
        assertSame(ice, world.state(ground));
        assertSame(ice, world.state(ground.west()));
        assertEquals(Blocks.SAND, world.state(ground.east()).getBlock());
        assertEquals(Blocks.WATER, world.state(ground.north()).getBlock());
    }

    @Test
    public void materialAndResidentCountUseUpstreamWeightsAndBounds() {
        LegacyBeeBiomes.Habitat plains = LegacyBeeBiomes.find(new ResourceLocation("minecraft:plains"));
        Map<NestMaterial, Integer> totals = new EnumMap<>(NestMaterial.class);
        for (int i = 0; i < 45; i++) totals.merge(NestTerrain.material(plains, false, draw(i)), 1, Integer::sum);
        assertEquals("{BIRCH=5, BROWN_MUSHROOM=3, DARK_OAK=7, GRASS=10, OAK=10, RED_MUSHROOM=3, SPRUCE=7}", totals.toString());
        assertSame(NestMaterial.PRISMARINE, NestTerrain.material(habitat("minecraft:cold_beach"), true, draw()));
        assertSame(NestMaterial.JUNGLE, NestTerrain.material(habitat("farmers_future_delight:bamboo_jungle"), false, draw()));
        assertSame(NestMaterial.CHORUS, NestTerrain.material(habitat("minecraft:sky"), false, draw()));
        assertSame(Blocks.OBSIDIAN, NestTerrain.platform(habitat("minecraft:hell"), false, EnumFacing.EAST).getBlock());
        assertSame(Blocks.PACKED_ICE, NestTerrain.platform(habitat("minecraft:cold_beach"), true, EnumFacing.EAST).getBlock());
        assertEquals(0, NaturalBeeNests.occupantCount(0, draw()));
        assertEquals(1, NaturalBeeNests.occupantCount(2, draw(1)));
        assertEquals(2, NaturalBeeNests.occupantCount(2, draw(0)));
    }

    @Test
    public void ffdTagProjectionUsesOnlyShippedAssetsInTheExpandedUpstreamTag() {
        for (String path : new String[]{"basalt", "crimson_stem", "deepslate", "acacia_wood", "jungle_wood",
                "oak_wood", "stripped_oak_wood", "stripped_spruce_wood",
                "cherry_leaves", "cherry_log", "cherry_planks", "cherry_wood", "stripped_cherry_log", "stripped_cherry_wood",
                "mangrove_leaves", "mangrove_log", "mangrove_planks", "mangrove_wood", "stripped_mangrove_log", "stripped_mangrove_wood",
                "bamboo_planks", "mud_bricks", "packed_mud", "suspicious_sand"}) {
            assertFfdAsset(path);
            assertTrue(path, NestTerrain.supportsFfd(new ResourceLocation("farmers_future_delight", path)));
        }
        for (String path : new String[]{"warped_nylium", "polished_deepslate", "sculk", "sculk_catalyst", "mangrove_roots", "bamboo_block", "mud"}) {
            assertFfdAsset(path);
            assertFalse(path, NestTerrain.supportsFfd(new ResourceLocation("farmers_future_delight", path)));
        }
    }

    @Test
    public void missingOrWrongNestTileDoesNotReadThePoolOrDrawResidents() {
        int old = WorldGenConfig.hiveMaxBees;
        WorldGenConfig.hiveMaxBees = 2;
        try {
            for (TileEntity tile : new TileEntity[]{null, new TileEntityFurnace()}) {
                ResidentWorld world = new ResidentWorld(Biomes.SKY, tile);
                NaturalBeeNests.seedOccupants(world, COLUMN, new ResidentRolls(world));
                assertEquals(0, world.biomeReads);
                assertEquals(0, world.dirtyMarks);
            }
        } finally {
            WorldGenConfig.hiveMaxBees = old;
        }
    }

    @Test
    public void zeroCapSkipsThePoolButAnEmptyPoolWithPositiveCapStillDrawsCount() {
        ResidentWorld world = new ResidentWorld(Biomes.OCEAN, new TileResourcefulNest());
        int old = WorldGenConfig.hiveMaxBees;
        try {
            WorldGenConfig.hiveMaxBees = 0;
            NaturalBeeNests.seedOccupants(world, COLUMN, new ResidentRolls(world));
            assertEquals(0, world.biomeReads);
            WorldGenConfig.hiveMaxBees = 2;
            ResidentRolls random = new ResidentRolls(world, 2, 0);
            NaturalBeeNests.seedOccupants(world, COLUMN, random);
            random.assertExhausted();
            assertEquals(1, world.biomeReads);
            assertEquals(0, world.dirtyMarks);
        } finally {
            WorldGenConfig.hiveMaxBees = old;
        }
    }

    @Test
    public void generatedEndResidentsRollCountThenWeightAndSpeciesTimeAndSurviveSave() throws IOException {
        BeeContent.load(BundledDefaults.load());
        ResourceLocation tileId = new ResourceLocation("resourcefulbees:tiered_beehive");
        if (TileEntity.getKey(TileResourcefulNest.class) == null) GameRegistry.registerTileEntity(TileResourcefulNest.class, tileId);
        TileResourcefulNest nest = new TileResourcefulNest();
        ResidentWorld world = new ResidentWorld(Biomes.SKY, nest);
        ResidentRolls random = new ResidentRolls(world, 2, 0, 8, 7, 1800, 1799, 8, 0, 1800, 0);
        int old = WorldGenConfig.hiveMaxBees;
        WorldGenConfig.hiveMaxBees = 2;
        try {
            NaturalBeeNests.seedOccupants(world, COLUMN, random);
        } finally {
            WorldGenConfig.hiveMaxBees = old;
        }
        random.assertExhausted();
        assertEquals(1, world.biomeReads);
        assertEquals(1, world.dirtyMarks);
        NBTTagCompound data = nest.writeToNBT(new NBTTagCompound());
        NBTTagList occupants = data.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        assertEquals(2, occupants.tagCount());
        assertEquals(1799, occupants.getCompoundTagAt(0).getInteger("TicksInHive"));
        assertEquals(0, occupants.getCompoundTagAt(1).getInteger("TicksInHive"));
        for (int i = 0; i < occupants.tagCount(); i++) {
            NBTTagCompound occupant = occupants.getCompoundTagAt(i);
            NBTTagCompound entity = occupant.getCompoundTag("EntityData");
            assertEquals("resourcefulbees:ender_bee", entity.getString("id"));
            assertFalse(entity.getBoolean("HasNectar"));
            assertEquals(3600, occupant.getInteger("MinOccupationTicks"));
        }
        assertTrue(data.getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND).hasNoTags());
        TileResourcefulNest reloaded = new TileResourcefulNest();
        reloaded.readFromNBT(data);
        assertEquals(data, reloaded.writeToNBT(new NBTTagCompound()));
    }

    private static void assertFfdAsset(String path) {
        assertNotNull(path, NaturalBeeNestsTest.class.getResource("/assets/farmers_future_delight/blockstates/" + path + ".json"));
    }

    private static LegacyBeeBiomes.Habitat habitat(String biome) { return LegacyBeeBiomes.find(new ResourceLocation(biome)); }

    private static Random draw(int... values) {
        return new Random(0) {
            private int index;
            @Override public int nextInt(int bound) {
                assertTrue("Unexpected RNG draw", index < values.length);
                int v = values[index++];
                assertTrue(v >= 0 && v < bound);
                return v;
            }
        };
    }

    private static final class ResidentRolls extends Random {
        private final ResidentWorld world;
        private final int[] script; // consecutive (bound, result) pairs
        private int index;

        ResidentRolls(ResidentWorld world, int... script) {
            super(0);
            this.world = world;
            this.script = script;
        }

        @Override protected int next(int bits) { throw new AssertionError("Unexpected RNG next(" + bits + ")"); }
        @Override public int nextInt(int bound) {
            assertTrue("Unexpected nextInt(" + bound + ")", index < script.length);
            assertEquals("resident pool lookup must precede the draw", 1, world.biomeReads);
            assertEquals("RNG bound at draw " + index / 2, script[index++], bound);
            return script[index++];
        }

        void assertExhausted() { assertEquals("unused scripted draws", script.length, index); }
    }

    /** In-memory endpoint for the real seeding method; never generates chunks or starts a server. */
    private static final class ResidentWorld extends World {
        private final Biome biome;
        private final TileEntity tile;
        private int biomeReads;
        private int dirtyMarks;

        ResidentWorld(Biome biome, TileEntity tile) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "nest-residents"),
                    new WorldProviderSurface(), new Profiler(), false);
            this.biome = biome;
            this.tile = tile;
            if (tile != null) {
                tile.setPos(COLUMN);
                tile.setWorld(this);
            }
        }

        @Override public TileEntity getTileEntity(BlockPos pos) { assertEquals(COLUMN, pos); return tile; }
        @Override public Biome getBiome(BlockPos pos) { assertEquals(COLUMN, pos); biomeReads++; return biome; }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) {
            assertEquals(COLUMN, pos);
            assertSame(this.tile, tile);
            dirtyMarks++;
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class Terrain implements NaturalBeeNests.Terrain {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();

        @Override public IBlockState state(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public boolean set(BlockPos pos, IBlockState state) { states.put(pos, state); return true; }
    }
}
