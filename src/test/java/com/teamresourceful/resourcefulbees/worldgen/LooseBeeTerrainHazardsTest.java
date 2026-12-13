package com.teamresourceful.resourcefulbees.worldgen;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.entity.living.LivingSpawnEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.Event;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockFutureFlower;
import xy177.farmersfuturedelight.common.block.BlockPowderSnow;
import xy177.farmersfuturedelight.common.block.BlockSweetBerryBush;
import xy177.farmersfuturedelight.common.registry.FFDBiomes;

import java.lang.reflect.Field;
import java.util.Random;

import static org.junit.Assert.*;

public class LooseBeeTerrainHazardsTest {
    private static final BlockPos FEET = new BlockPos(8, 65, 8);
    private static final BlockPos HEAD = FEET.up();
    private static BeeDefinition coal;
    private static BeeDefinition icy;
    private static Biome snowySlopes;
    private static IBlockState powderSnow;
    private static IBlockState matureBerryBush;
    private static BlockFutureFlower witherRose;
    private static IBlockState cornflower;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
        icy = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "icy_bee"));
        // Plain JUnit does not run the Forge tweaker that normally maps FFD's literal SRG tab-index lookup.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        Field classes = accessibleField(FMLDeobfuscatingRemapper.class, "classNameBiMap");
        Field fields = accessibleField(FMLDeobfuscatingRemapper.class, "fieldNameMaps");
        Field methods = accessibleField(FMLDeobfuscatingRemapper.class, "methodNameMaps");
        Object oldClasses = classes.get(remapper), oldFields = fields.get(remapper), oldMethods = methods.get(remapper);
        try {
            classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            methods.set(remapper, ImmutableMap.of());
            snowySlopes = FFDBiomes.SNOWY_SLOPES;
            powderSnow = new BlockPowderSnow().getDefaultState();
            matureBerryBush = new BlockSweetBerryBush().getDefaultState().withProperty(BlockSweetBerryBush.AGE, 3);
            witherRose = new BlockFutureFlower("wither_rose", true);
            cornflower = new BlockFutureFlower("cornflower", false).getDefaultState();
        } finally {
            classes.set(remapper, oldClasses);
            fields.set(remapper, oldFields);
            methods.set(remapper, oldMethods);
        }
        assertEquals(new ResourceLocation("farmers_future_delight", "powder_snow"), powderSnow.getBlock().getRegistryName());
        assertEquals(new ResourceLocation("farmers_future_delight", "sweet_berry_bush"), matureBerryBush.getBlock().getRegistryName());
    }

    @Test public void rejectsTheMatureTaigaBerryBushAtTheFeet() throws Exception {
        TerrainCell world = taiga(matureBerryBush, FEET);
        assertTrue("the bush can stay on its native grass support",
                ((BlockSweetBerryBush) matureBerryBush.getBlock()).canBlockStay(world, FEET, matureBerryBush));
        assertEquals(Event.Result.DENY, check(candidate(world, coal), false, Event.Result.DEFAULT));
    }

    @Test public void rejectsPowderSnowAtTheFeetOnSnowySlopes() throws Exception {
        assertEquals(Event.Result.DENY, check(candidate(slopes(powderSnow, FEET), icy), false, Event.Result.DEFAULT));
    }

    @Test public void rejectsPowderSnowInTheHeadCellAboveTheBeeBox() throws Exception {
        EntityResourcefulBee bee = candidate(slopes(powderSnow, HEAD), icy);
        assertTrue(bee.getEntityBoundingBox().maxY < HEAD.getY());
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DEFAULT));
    }

    @Test public void allowsRegularThinSnowAndHazardsOutsideTheTwoCells() throws Exception {
        assertEquals(Event.Result.ALLOW,
                check(candidate(slopes(Blocks.SNOW_LAYER.getDefaultState(), FEET), icy), false, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW,
                check(candidate(slopes(powderSnow, FEET.east()), icy), false, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW,
                check(candidate(taiga(matureBerryBush, FEET.east()), coal), false, Event.Result.DEFAULT));
    }

    @Test public void preservesSpawnerAndPriorForgeDecisions() throws Exception {
        EntityResourcefulBee bee = candidate(slopes(powderSnow, FEET), icy);
        assertEquals(Event.Result.DEFAULT, check(bee, true, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(bee, false, Event.Result.ALLOW));
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DENY));
    }

    @Test public void stillUsesPowderSnowAsNaturalNestSupport() {
        TerrainCell world = slopes(powderSnow, FEET);
        NaturalBeeNests.Terrain readOnly = new NaturalBeeNests.Terrain() {
            @Override public IBlockState state(BlockPos pos) { return world.getBlockState(pos); }
            @Override public boolean set(BlockPos pos, IBlockState state) { throw new AssertionError("Search must not set blocks"); }
        };
        assertEquals(HEAD, NaturalBeeNests.surfaceSite(readOnly, new Random(0), FEET, 0, 80, 256));
    }

    @Test public void rejectsAWitherRoseOnGrassInADefaultCoalBeeHabitat() throws Exception {
        assertEquals(new ResourceLocation("farmers_future_delight", "wither_rose"), witherRose.getRegistryName());
        IBlockState rose = witherRose.getDefaultState();
        TerrainCell world = new TerrainCell(Biomes.PLAINS, Blocks.GRASS, rose, FEET);
        assertTrue("FFD's Wither-kill placement can leave a rose on this grass", witherRose.canBlockStay(world, FEET, rose));
        assertEquals(Event.Result.DENY, check(candidate(world, coal), false, Event.Result.DEFAULT));
    }

    @Test public void stillAllowsAnOrdinaryFfdFlowerAndAnAdjacentWitherRose() throws Exception {
        TerrainCell ordinary = new TerrainCell(Biomes.PLAINS, Blocks.GRASS, cornflower, FEET);
        TerrainCell beside = new TerrainCell(Biomes.PLAINS, Blocks.GRASS, witherRose.getDefaultState(), FEET.east());
        assertEquals(Event.Result.ALLOW, check(candidate(ordinary, coal), false, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(candidate(beside, coal), false, Event.Result.DEFAULT));
    }

    private static TerrainCell taiga(IBlockState state, BlockPos pos) {
        return new TerrainCell(Biomes.TAIGA, Blocks.GRASS, state, pos);
    }

    private static TerrainCell slopes(IBlockState state, BlockPos pos) {
        return new TerrainCell(snowySlopes, Blocks.STONE, state, pos);
    }

    private static EntityResourcefulBee candidate(TerrainCell world, BeeDefinition species) {
        Biome biome = LegacyBeeBiomes.biomeAt(world, FEET);
        assertNotNull("requires a default biome spawn row", BeeNaturalSpawns.ruleAt(LegacyBeeBiomes.find(biome.getRegistryName()), species.id()));
        assertSame(world.placedState, world.getBlockState(world.placedPos));
        assertTrue("native Forge ON_GROUND must reach CheckSpawn",
                WorldEntitySpawner.canCreatureTypeSpawnAtLocation(EntityLiving.SpawnPlacementType.ON_GROUND, world, FEET));
        EntityResourcefulBee bee = new EntityResourcefulBee(world, species) {};
        bee.setPosition(FEET.getX() + 0.5D, FEET.getY(), FEET.getZ() + 0.5D);
        assertTrue("native body collision must not mask the placement gap", bee.isNotColliding());
        return bee;
    }

    private static Event.Result check(EntityResourcefulBee bee, boolean spawner, Event.Result prior) throws Exception {
        Field category = accessibleField(BeeNaturalSpawns.class, "creatureType");
        Object previous = category.get(null);
        try {
            // Satisfy the startup guard only. No registry writes or event-bus dispatch.
            category.set(null, EnumCreatureType.CREATURE);
            LivingSpawnEvent.CheckSpawn event = new LivingSpawnEvent.CheckSpawn(bee, bee.world,
                    (float) bee.posX, (float) bee.posY, (float) bee.posZ, spawner);
            event.setResult(prior);
            BeeNaturalSpawns.checkSpawn(event);
            return event.getResult();
        } finally {
            category.set(null, previous);
        }
    }

    private static Field accessibleField(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class TerrainCell extends World {
        private final Biome biome;
        private final Chunk chunk;
        private final IBlockState placedState;
        private final BlockPos placedPos;

        TerrainCell(Biome biome, Block floor, IBlockState placedState, BlockPos placedPos) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "loose-terrain-hazards"),
                    new WorldProviderSurface(), new Profiler(), false);
            this.biome = biome;
            this.placedState = placedState;
            this.placedPos = placedPos;
            provider.setWorld(this);
            ChunkPrimer blocks = new ChunkPrimer();
            for (BlockPos pos : new BlockPos[]{FEET, FEET.east()}) {
                blocks.setBlockState(pos.getX(), pos.getY() - 1, pos.getZ(), floor.getDefaultState());
            }
            chunk = new Chunk(this, blocks, 0, 0);
            // Keep the real FFD state in this chunk's local palette, not a fake global registry entry.
            chunk.getBlockStorageArray()[placedPos.getY() >> 4].set(placedPos.getX(), placedPos.getY() & 15,
                    placedPos.getZ(), placedState);
            chunk.generateSkylightMap();
            chunkProvider = createChunkProvider();
        }

        @Override public Biome getBiome(BlockPos pos) { return biome; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }

        @Override protected IChunkProvider createChunkProvider() {
            return new IChunkProvider() {
                @Override public Chunk getLoadedChunk(int x, int z) { return isChunkLoaded(x, z, true) ? chunk : null; }
                @Override public Chunk provideChunk(int x, int z) {
                    Chunk loaded = getLoadedChunk(x, z);
                    if (loaded == null) throw new AssertionError("Unexpected chunk request at " + x + ", " + z);
                    return loaded;
                }
                @Override public boolean tick() { throw new AssertionError("No game or chunk ticking"); }
                @Override public String makeString() { return "single Overworld spawn cell"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
            };
        }
    }
}
