package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonObject;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import org.junit.BeforeClass;
import org.junit.Test;
import sun.reflect.ReflectionFactory;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.fluid.FFDStoredFluidStates;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

public class MutationWaterSourceTest {
    private static final BlockPos ORIGIN = new BlockPos(4, 68, 3);
    private static final BlockPos NEAR = ORIGIN.down();
    private static final BlockPos FAR = ORIGIN.down(2);
    private static MutationRecipes.Recipe icy;

    @BeforeClass public static void loadBundledIcyRecipe() throws ReflectiveOperationException, IOException {
        Bootstrap.register();
        ResourceLocation icyId = new ResourceLocation("resourcefulbees", "mutations/icy");
        Map<ResourceLocation, JsonObject> index = new HashMap<>();
        JsonObject otherType = new JsonObject();
        otherType.addProperty("type", "minecraft:smelting");
        // Only bind Icy; unrelated bundles may require FFD's full registry lifecycle.
        try (BufferedReader bundled = new BufferedReader(new InputStreamReader(
                MutationWaterSourceTest.class.getResourceAsStream("/resourcefulbees-port/mutations/index.txt"),
                StandardCharsets.UTF_8))) {
            for (String file; (file = bundled.readLine()) != null;) {
                if (file.isEmpty()) continue;
                ResourceLocation id = new ResourceLocation("resourcefulbees", "mutations/" + file.substring(0, file.length() - 5));
                if (!icyId.equals(id)) index.put(id, otherType);
            }
        }
        MutationRecipes.Snapshot prepared = MutationRecipes.prepare(index);
        // Inspect the prepared recipe without replacing the live snapshot of other tests.
        Field recipes = MutationRecipes.Snapshot.class.getDeclaredField("recipes");
        recipes.setAccessible(true);
        icy = (MutationRecipes.Recipe) ((Map<?, ?>) recipes.get(prepared))
                .get(icyId);
        assertNotNull(icy);
        assertTrue(icy.active());
    }

    @Test public void icyRejectsFfdStoredFlowingAndFallingWater() throws ReflectiveOperationException {
        for (int level : new int[] {3, 11}) {
            assertRejectsStored(Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level));
        }
    }

    @Test public void icyRejectsFfdStoredLava() throws ReflectiveOperationException {
        assertRejectsStored(Blocks.LAVA.getDefaultState());
    }

    @Test public void icySkipsNearStoredFlowAndFreezesFarSource() throws ReflectiveOperationException {
        Pad world = Pad.create();
        IBlockState flow = Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 3);
        world.store(NEAR, flow);
        world.cells.put(FAR, Blocks.WATER.getDefaultState());

        assertTrue(icy.apply(world, ORIGIN));
        assertSame(Blocks.OAK_FENCE, world.getBlockState(NEAR).getBlock());
        assertSame(flow, WaterloggedBlockApi.getFluidState(world, NEAR));
        assertIce(world, FAR);
    }

    @Test public void icyStillFreezesAnFfdStoredWaterSource() throws ReflectiveOperationException {
        Pad world = Pad.create();
        world.store(NEAR, Blocks.WATER.getDefaultState());
        assertTrue(icy.apply(world, ORIGIN));
        assertIce(world, NEAR);
    }

    @Test public void icyStillDistinguishesOrdinarySourcesAndFlows() throws ReflectiveOperationException {
        Pad source = Pad.create();
        source.cells.put(NEAR, Blocks.WATER.getDefaultState());
        assertTrue(icy.apply(source, ORIGIN));
        assertIce(source, NEAR);

        Pad flowing = Pad.create();
        IBlockState flow = Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 3);
        flowing.cells.put(NEAR, flow);
        assertFalse(icy.apply(flowing, ORIGIN));
        assertEquals(0, flowing.writes);
        assertSame(flow, flowing.getBlockState(NEAR));
    }

    private static void assertRejectsStored(IBlockState stored) throws ReflectiveOperationException {
        Pad world = Pad.create();
        world.store(NEAR, stored);
        assertFalse("Icy must reject FFD's actual stored state " + stored, icy.apply(world, ORIGIN));
        assertEquals(0, world.writes);
        assertSame(Blocks.OAK_FENCE, world.getBlockState(NEAR).getBlock());
        assertSame(stored, WaterloggedBlockApi.getFluidState(world, NEAR));
    }

    private static void assertIce(Pad world, BlockPos pos) {
        IBlockState output = world.getBlockState(pos);
        assertTrue("Expected a bundled Icy output, got " + output,
                output.getBlock() == Blocks.ICE || output.getBlock() == Blocks.PACKED_ICE);
        assertEquals(2, world.writes); // Actual consume-to-air followed by the block output.
    }

    private static final class Pad extends WorldServer {
        Map<BlockPos, IBlockState> cells;
        Chunk chunk;
        int writes;

        private Pad() { super(null, null, null, 0, null); }

        static Pad create() throws ReflectiveOperationException {
            // Construct only the world boundary; FFD reads its real stored-fluid state from a real Chunk.
            Constructor<?> factory = ReflectionFactory.getReflectionFactory()
                    .newConstructorForSerialization(Pad.class, Object.class.getDeclaredConstructor());
            factory.setAccessible(true);
            Pad world = (Pad) factory.newInstance();
            Field rand = World.class.getField("rand");
            rand.setAccessible(true);
            rand.set(world, new Random(4096L)); // The first roll passes the bundled 0.65 chance.
            world.cells = new HashMap<>();
            world.chunk = new Chunk(world, 0, 0) {
                @Override public IBlockState getBlockState(BlockPos pos) { return world.getBlockState(pos); }
            };
            return world;
        }

        void store(BlockPos pos, IBlockState fluid) {
            cells.put(pos, Blocks.OAK_FENCE.getDefaultState());
            FFDStoredFluidStates.put(chunk, pos, fluid);
            assertTrue("FFD treats a stored fluid as waterlogged regardless of the fluid type", WaterloggedBlockApi.isWaterlogged(this, pos));
            assertSame(fluid, WaterloggedBlockApi.getFluidState(this, pos));
        }

        @Override public boolean isBlockLoaded(BlockPos pos) { return true; }
        @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return true; }
        @Override public Chunk getChunkFromBlockCoords(BlockPos pos) { return chunk; }
        @Override public IBlockState getBlockState(BlockPos pos) { return cells.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            writes++;
            return cells.put(pos, state) != state;
        }
    }
}
