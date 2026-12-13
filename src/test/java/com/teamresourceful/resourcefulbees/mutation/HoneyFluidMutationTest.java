package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.MutationDisplayWire;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Test;
import sun.reflect.ReflectionFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class HoneyFluidMutationTest {
    @Test public void sourceAndFlowAreDistinctThroughConsumptionActivationAndDisplayWire() throws Throwable {
        // Forge and fluid registries are global. Avoid adding mod entries to other test fixtures.
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader forge = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            thread.setContextClassLoader(forge);
            forge.loadClass(Checks.class.getName()).getMethod("exercise").invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        public static void exercise() throws Exception {
            Bootstrap.register();
            HoneyContent.load(BundledDefaults.load(true, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            MutationAction source = fluid("resourcefulbees:rainbow_honey_fluid_source");
            MutationAction flowing = fluid("resourcefulbees:rainbow_honey_fluid_flowing");
            MutationAction different = fluid("resourcefulbees:honey_fluid_source");
            MutationAction lava = fluid("minecraft:lava");
            IBlockState still = source.view().state, flowingDefault = flowing.view().state;
            assertEquals(new ResourceLocation("resourcefulbees:rainbow_honey_fluid_block"), still.getBlock().getRegistryName());
            assertSame(still.getBlock(), flowingDefault.getBlock());
            assertNotSame(still.getBlock(), different.view().state.getBlock());
            assertEquals(0, still.getValue(BlockFluidBase.LEVEL).intValue());
            assertEquals(1, flowingDefault.getValue(BlockFluidBase.LEVEL).intValue());
            assertSame(Blocks.LAVA, lava.view().state.getBlock());
            assertThrows(MutationAction.MissingContent.class, () -> fluid("not_installed:rainbow_honey_fluid_source"));

            Constructor<?> constructor = ReflectionFactory.getReflectionFactory()
                    .newConstructorForSerialization(Pad.class, Object.class.getDeclaredConstructor());
            constructor.setAccessible(true);
            Pad world = (Pad) constructor.newInstance();
            world.cells = new HashMap<>();
            BlockPos bee = new BlockPos(4, 68, -3), near = bee.down(), far = bee.down(2);
            world.cells.put(near, flowingDefault.withProperty(BlockFluidBase.LEVEL, 4));
            world.cells.put(far, still);
            assertEquals(far, source.consume(world, bee));
            assertSame(Blocks.AIR, world.getBlockState(far).getBlock());
            assertEquals(4, world.getBlockState(near).getValue(BlockFluidBase.LEVEL).intValue());
            assertNull(different.consume(world, bee));
            assertNull(lava.consume(world, bee));
            assertEquals(near, flowing.consume(world, bee));
            assertTrue(flowing.activate(world, near));
            assertSame(flowingDefault, world.getBlockState(near));
            assertTrue(flowing.activate(world, near)); // Same replaceable state, no extra changed-block result needed.
            assertTrue(source.activate(world, far));
            assertSame(still, world.getBlockState(far));
            world.cells.put(near, Blocks.STONE.getDefaultState());
            assertFalse(flowing.activate(world, near));
            assertNull(flowing.consume(world, bee)); // The other candidate is a source, not flowing.

            ResourceLocation id = new ResourceLocation("rbtest", "rainbow_transition");
            RuleView rule = new RuleView(source.view(), Collections.singletonList(flowing.view()), 10D);
            RuleView decoded = MutationDisplayWire.decode(MutationDisplayWire.encode(
                    Collections.singletonMap(id, Collections.singletonList(rule)))).get(id).get(0);
            assertBound(rule.input, decoded.input, still);
            assertBound(rule.outputs.get(0), decoded.outputs.get(0), flowingDefault);
        }

        private static void assertBound(ActionView before, ActionView after, IBlockState expected) {
            assertEquals(before.id, after.id);
            assertEquals(expected.getBlock().getRegistryName(), after.registryId());
            assertSame(expected, after.state);
        }

        private static MutationAction fluid(String key) {
            JsonObject json = new JsonObject();
            json.addProperty("type", "fluid");
            json.addProperty("fluid", key);
            return MutationAction.read(json);
        }

        private static final class Pad extends WorldServer {
            Map<BlockPos, IBlockState> cells;
            private Pad() { super(null, null, null, 0, null); }
            @Override public boolean isBlockLoaded(BlockPos pos) { return true; }
            @Override public IBlockState getBlockState(BlockPos pos) { return cells.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
            @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                IBlockState before = getBlockState(pos);
                cells.put(pos, state);
                return before != state;
            }
        }
    }
}
