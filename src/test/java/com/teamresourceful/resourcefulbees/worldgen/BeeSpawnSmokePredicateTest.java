package com.teamresourceful.resourcefulbees.worldgen;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.block.BlockSnow;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockBamboo;
import xy177.farmersfuturedelight.common.block.BlockCampfire;
import xy177.farmersfuturedelight.common.block.BlockPowderSnow;
import xy177.farmersfuturedelight.common.block.BlockScaffolding;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

import static org.junit.Assert.*;

public class BeeSpawnSmokePredicateTest {
    private static final BlockPos POS = new BlockPos(10, 64, 10);
    private static final BiPredicate<World, BlockPos> SMOKE = BeeSpawnSmokePredicate.parse(new JsonPrimitive(true));
    private static final BiPredicate<World, BlockPos> CLEAR = BeeSpawnSmokePredicate.parse(new JsonPrimitive(false));
    private static BlockCampfire campfire;
    private static BlockCampfire soulCampfire;
    private static IBlockState lit;
    private static IBlockState unlit;
    private static IBlockState bamboo;
    private static IBlockState powderSnow;
    private static IBlockState scaffolding;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        // Plain mapped JUnit needs the same SRG creative-tab lookup as NestEnvironmentTest.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        Field classes = field(FMLDeobfuscatingRemapper.class, "classNameBiMap");
        Field fields = field(FMLDeobfuscatingRemapper.class, "fieldNameMaps");
        Field methods = field(FMLDeobfuscatingRemapper.class, "methodNameMaps");
        Object oldClasses = classes.get(remapper), oldFields = fields.get(remapper), oldMethods = methods.get(remapper);
        try {
            classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            methods.set(remapper, ImmutableMap.of());
            campfire = new BlockCampfire();
            soulCampfire = new BlockCampfire(true);
            lit = campfire.getStateFromMeta(4);
            unlit = campfire.getStateFromMeta(0);
            bamboo = new BlockBamboo().getDefaultState();
            powderSnow = new BlockPowderSnow().getDefaultState();
            scaffolding = new BlockScaffolding().getDefaultState();
        } finally {
            classes.set(remapper, oldClasses);
            fields.set(remapper, oldFields);
            methods.set(remapper, oldMethods);
        }
        assertEquals(new ResourceLocation("farmers_future_delight", "campfire"), campfire.getRegistryName());
        assertEquals(new ResourceLocation("farmers_future_delight", "soul_campfire"), soulCampfire.getRegistryName());
        // Initialize FFD's stock optional-fluid lookup without a real mod loader or server.
        Loader loader = Loader.instance();
        Field mods = field(Loader.class, "namedMods");
        Object previous = mods.get(loader);
        try {
            if (previous == null) mods.set(loader, Collections.emptyMap());
            Column world = new Column();
            world.put(1, lit);
            assertTrue(BlockCampfire.isLit(lit, world, POS.down()));
        } finally {
            if (previous == null) mods.set(loader, previous);
        }
    }

    @Test public void requiresJsonBooleanWithoutCoercion() {
        for (JsonElement value : new JsonElement[]{null, JsonNull.INSTANCE, new JsonPrimitive("true"),
                new JsonPrimitive("false"), new JsonPrimitive(0), new JsonPrimitive(1), new JsonArray(), new JsonObject()}) {
            try {
                BeeSpawnSmokePredicate.parse(value);
                fail("accepted malformed smokey: " + value);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("spawnPredicate.smokey"));
            }
        }
    }

    @Test public void bothNativeCampfireVariantsUseTheirRealLitAndWaterloggedStates() {
        for (BlockCampfire fire : new BlockCampfire[]{campfire, soulCampfire}) {
            for (int meta = 0; meta < 16; meta++) {
                Column world = new Column();
                IBlockState state = fire.getStateFromMeta(meta);
                world.put(3, state);
                boolean expected = (meta & 4) != 0 && (meta & 8) == 0;
                assertEquals(expected, BlockCampfire.isLit(state, world, POS.down(3)));
                assertSmoke(world, expected);
            }
        }
    }

    @Test public void scansOnlyOneThroughFiveCellsBelowTheCandidate() {
        for (int distance = -1; distance <= 7; distance++) {
            Column world = new Column();
            world.put(distance, lit);
            assertSmoke(world, distance >= 1 && distance <= 5);
        }
        Column world = new Column();
        world.states.put(POS.down().east(), lit);
        assertSmoke(world, false);
    }

    @Test public void signalFireDoesNotExtendTheFiveCellScan() {
        Column world = new Column();
        world.put(6, lit.withProperty(BlockCampfire.SIGNAL_FIRE, true));
        world.put(7, Blocks.HAY_BLOCK.getDefaultState());
        assertSmoke(world, false);
    }

    @Test public void firstObstructionChecksExactlyOneCellBelowIncludingTheSixthCell() {
        for (int distance = 1; distance <= 5; distance++) {
            Column world = new Column();
            world.put(distance, Blocks.STONE.getDefaultState());
            world.put(distance + 1, lit);
            assertSmoke(world, true);
            world.put(distance + 1, unlit);
            world.put(distance + 2, lit);
            assertSmoke(world, false);
        }
        Column world = new Column();
        world.put(2, Blocks.STONE.getDefaultState());
        world.put(4, Blocks.STONE.getDefaultState());
        world.put(5, lit);
        assertSmoke(world, false);
    }

    @Test public void unlitCampfireIsItselfAnObstruction() {
        Column world = new Column();
        world.put(2, unlit);
        world.put(4, lit);
        assertSmoke(world, false);
        world.put(3, lit);
        assertSmoke(world, true);
    }

    @Test public void ordinaryFireAndOtherHeatSourcesDoNotCountAsCampfires() {
        for (IBlockState other : new IBlockState[]{Blocks.FIRE.getDefaultState(), Blocks.LIT_FURNACE.getDefaultState(),
                Blocks.LAVA.getDefaultState(), Blocks.MAGMA.getDefaultState(), Blocks.TORCH.getDefaultState()}) {
            Column world = new Column();
            world.put(1, other);
            assertSmoke(world, false);
        }
    }

    @Test public void onlyNonemptyCollisionInTheCentralColumnIsAnObstruction() {
        Column world = new Column();
        world.put(4, lit);
        // The open trapdoor is a vertical board at the block edge, not through the smoke column.
        world.put(2, Blocks.TRAPDOOR.getDefaultState().withProperty(BlockTrapDoor.OPEN, true)
                .withProperty(BlockTrapDoor.FACING, EnumFacing.NORTH));
        assertSmoke(world, true);
        world.put(2, Blocks.TRAPDOOR.getDefaultState().withProperty(BlockTrapDoor.OPEN, false));
        assertSmoke(world, false);
        world.put(2, Blocks.SNOW_LAYER.getDefaultState().withProperty(BlockSnow.LAYERS, 1));
        assertSmoke(world, true);
        world.put(2, Blocks.SNOW_LAYER.getDefaultState().withProperty(BlockSnow.LAYERS, 2));
        assertSmoke(world, false);
    }

    @Test public void narrowNativeBambooCanMissOrIntersectTheSmokeColumn() {
        // At (0,0) the stock coordinate offset is (-1/4,-1/4) on X/Z. Its 3/16 collision
        // stalk misses the 4/16 column although even its small outline overlaps it.
        Column offset = new Column(new BlockPos(0, 64, 0));
        offset.put(2, bamboo);
        offset.put(5, lit);
        AxisAlignedBB post = new AxisAlignedBB(0.375, 0, 0.375, 0.625, 1, 0.625);
        assertTrue(bamboo.getBoundingBox(offset, offset.pos.down(2)).intersects(post));
        assertFalse(bamboo.getCollisionBoundingBox(offset, offset.pos.down(2)).intersects(post));
        assertSmoke(offset, true);
        Column overlap = new Column();
        overlap.put(2, bamboo);
        overlap.put(5, lit);
        assertTrue(bamboo.getCollisionBoundingBox(overlap, POS.down(2)).intersects(post));
        assertSmoke(overlap, false);
    }

    @Test public void usesEmptyEntityContextForExistingFfdCollisionShapes() {
        Column world = new Column();
        world.put(5, lit);
        // 26.3 powder snow is noncolliding without an entity; scaffolding's empty context
        // returns its top platform. FFD represents these through the entity-null collision list.
        world.put(2, powderSnow);
        assertSmoke(world, true);
        world.put(2, scaffolding);
        assertSmoke(world, false);
    }

    @Test public void collisionShapeUsesCandidatePositionNotTheScannedCellPosition() throws Exception {
        Column world = new Column();
        BlockPos movingPos = POS.down(2);
        IBlockState moving = Blocks.PISTON_EXTENSION.getDefaultState();
        world.put(2, moving);
        world.put(5, lit);
        TileEntityPiston piston = new TileEntityPiston(Blocks.STONE.getDefaultState(), EnumFacing.UP, true, false);
        field(TileEntityPiston.class, "progress").setFloat(piston, 0.5F);
        field(TileEntityPiston.class, "lastProgress").setFloat(piston, 0.5F);
        piston.setWorld(world);
        piston.setPos(movingPos);
        world.tiles.put(movingPos, piston);
        List<AxisAlignedBB> atScannedCell = new ArrayList<>();
        moving.addCollisionBoxToList(world, movingPos,
                new AxisAlignedBB(0.375, 0, 0.375, 0.625, 1, 0.625).offset(movingPos), atScannedCell, null, false);
        assertFalse("the actual moving block would obstruct at the lower cell", atScannedCell.isEmpty());
        // But native CampfireBlock asks for the shape using POS, where there is no moving piston tile.
        assertSmoke(world, true);
    }

    @Test public void unloadedOrInvalidCandidateDoesNotMatchEitherBoolean() {
        Column unloaded = new Column();
        unloaded.loaded = false;
        unloaded.put(1, lit);
        assertFalse(SMOKE.test(unloaded, POS));
        assertFalse(CLEAR.test(unloaded, POS));
        assertEquals(0, unloaded.reads);
        for (int y : new int[]{-1, 256}) {
            Column invalid = new Column(new BlockPos(10, y, 10));
            assertFalse(SMOKE.test(invalid, invalid.pos));
            assertFalse(CLEAR.test(invalid, invalid.pos));
            assertEquals(0, invalid.reads);
        }
    }

    private static void assertSmoke(Column world, boolean expected) {
        assertEquals("smokey:true", expected, SMOKE.test(world, world.pos));
        assertEquals("smokey:false", !expected, CLEAR.test(world, world.pos));
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Column extends World {
        final BlockPos pos;
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        final Map<BlockPos, TileEntity> tiles = new HashMap<>();
        boolean loaded = true;
        int reads;

        Column() { this(POS); }

        Column(BlockPos pos) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "spawn-smoke"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            this.pos = pos;
        }

        void put(int distance, IBlockState state) { states.put(pos.down(distance), state); }

        @Override public IBlockState getBlockState(BlockPos pos) {
            reads++;
            return isValid(pos) ? states.getOrDefault(pos, Blocks.AIR.getDefaultState()) : Blocks.AIR.getDefaultState();
        }
        @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return loaded; }
    }
}
