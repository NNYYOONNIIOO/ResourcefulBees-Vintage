package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.BlockFluidClassic;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.api.IWaterloggableBlock;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.fluid.FFDStoredFluidStates;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

import static org.junit.Assert.*;

public class BeeSpawnFluidPredicateTest {
    private static final BlockPos AT = new BlockPos(3, 65, 4);
    private static final ResourceLocation SOURCES = id("test:sources");
    private static final ResourceLocation FALLING_LAVA_OR_EMPTY = id("test:flow_or_empty");

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void vanillaSourceAndFlowingUseAllFourLegacyBlocksAndAllMetadataValues() {
        Grid world = new Grid();
        for (Block block : Arrays.asList(Blocks.WATER, Blocks.FLOWING_WATER, Blocks.LAVA, Blocks.FLOWING_LAVA)) {
            boolean water = block == Blocks.WATER || block == Blocks.FLOWING_WATER;
            String fluid = water ? "water" : "lava";
            for (int meta = 0; meta < 16; meta++) {
                String description = block.getRegistryName() + " @ " + meta;
                world.state = block.getStateFromMeta(meta);
                for (String holder : Arrays.asList("water", "flowing_water", "lava", "flowing_lava", "empty")) {
                    String expected = meta == 0 ? fluid : "flowing_" + fluid;
                    assertEquals(description + " / " + holder, expected.equals(holder),
                            matches(world, "{\"fluids\":\"minecraft:" + holder + "\"}"));
                }
                assertEquals(description, meta >= 8, matches(world, "{\"state\":{\"falling\":\"true\"}}"));
                assertEquals(description, meta < 8, matches(world, "{\"state\":{\"falling\":\"false\"}}"));
                assertEquals(description, meta != 0, matches(world, "{\"state\":{\"level\":{}}}"));
                for (int level = 1; level <= 8; level++) {
                    assertEquals(description + " / level=" + level, meta != 0 && level == (meta >= 8 ? 8 : 8 - meta),
                            matches(world, "{\"state\":{\"level\":\"" + level + "\"}}"));
                }
            }
        }
    }

    @Test public void propertiesUseFluidDefinitionAndTypedInclusiveMatchers() {
        Grid world = new Grid();
        BiPredicate<World, BlockPos> range = parse("{\"fluids\":\"minecraft:flowing_water\","
                + "\"state\":{\"level\":{\"min\":\"3\",\"max\":\"5\"},\"falling\":\"false\"}}");
        for (int meta = 0; meta < 16; meta++) {
            world.state = Blocks.WATER.getStateFromMeta(meta);
            assertEquals(meta >= 3 && meta <= 5, range.test(world, AT));
        }
        world.state = Blocks.FLOWING_WATER.getStateFromMeta(4);
        assertTrue(matches(world, "{\"state\":{\"level\":{\"min\":\"4\"}}}"));
        assertTrue(matches(world, "{\"state\":{\"level\":{\"max\":\"4\"}}}"));
        assertFalse(matches(world, "{\"state\":{\"level\":{\"min\":\"5\",\"max\":\"3\"}}}"));
        assertFalse(matches(world, "{\"state\":{\"level\":{\"min\":\"0\"}}}"));
        assertFalse(matches(world, "{\"state\":{\"level\":\"9\"}}"));
        assertFalse(matches(world, "{\"state\":{\"level\":\"not_an_integer\"}}"));
        assertFalse(matches(world, "{\"state\":{\"falling\":\"FALSE\"}}"));
        assertTrue(matches(world, "{\"state\":{\"falling\":{\"min\":\"false\",\"max\":\"true\"}}}"));
        assertFalse(matches(world, "{\"fluids\":\"water\",\"state\":{\"falling\":\"false\"}}"));
        assertFalse(matches(world, "{\"fluids\":\"flowing_water\",\"state\":{\"waterlogged\":{}}}"));
        world.state = Blocks.FLOWING_WATER.getStateFromMeta(0);
        assertFalse(matches(world, "{\"fluids\":\"water\",\"state\":{\"level\":{}}}"));
        assertTrue(matches(world, "{\"fluids\":\"water\",\"state\":{\"falling\":\"false\"}}"));
        assertFalse(matches(world, "{\"fluids\":\"water\",\"state\":{\"falling\":\"true\"}}"));
    }

    @Test public void emptyIsEveryDryCellAndHasNoFluidProperties() {
        Grid world = new Grid();
        for (Block block : Arrays.asList(Blocks.AIR, Blocks.STONE, Blocks.REDSTONE_WIRE)) {
            world.state = block.getDefaultState();
            assertTrue(matches(world, "{\"fluids\":\"minecraft:empty\"}"));
            assertFalse(matches(world, "{\"fluids\":\"minecraft:water\"}"));
            assertFalse(matches(world, "{\"state\":{\"falling\":{}}}"));
            assertFalse(matches(world, "{\"state\":{\"level\":{}}}"));
            assertTrue(matches(world, "{\"state\":{}}"));
            assertTrue(matches(world, "{\"fluids\":\"empty\",\"state\":{}}"));
        }
        world.state = Blocks.WATER.getDefaultState();
        assertFalse(matches(world, "{\"fluids\":\"empty\"}"));
    }

    @Test public void holderSetsKeepSourceFlowingAndEmptySeparate() {
        Grid world = new Grid();
        Map<ResourceLocation, Set<ResourceLocation>> tags = new HashMap<>();
        Set<ResourceLocation> sources = new HashSet<>(Arrays.asList(id("water"), id("lava")));
        tags.put(SOURCES, sources);
        tags.put(FALLING_LAVA_OR_EMPTY, new HashSet<>(Arrays.asList(id("flowing_lava"), id("empty"))));
        tags.put(id("test:none"), Collections.emptySet());
        BiPredicate<World, BlockPos> sourceTag = parse("{\"fluids\":\"#test:sources\"}", tags);
        BiPredicate<World, BlockPos> flowOrEmpty = parse("{\"fluids\":\"#test:flow_or_empty\"}", tags);
        BiPredicate<World, BlockPos> explicit = parse("{\"fluids\":[\"minecraft:flowing_water\",\"minecraft:empty\"]}");
        BiPredicate<World, BlockPos> falling = parse("{\"fluids\":\"#test:flow_or_empty\",\"state\":{\"falling\":\"true\"}}", tags);
        BiPredicate<World, BlockPos> none = parse("{\"fluids\":\"#test:none\"}", tags);
        sources.clear(); // The compiled predicate captures the reload snapshot, not later tag mutations.
        world.state = Blocks.FLOWING_WATER.getStateFromMeta(0);
        assertTrue(sourceTag.test(world, AT));
        assertFalse(flowOrEmpty.test(world, AT));
        assertFalse(explicit.test(world, AT));
        world.state = Blocks.WATER.getStateFromMeta(2);
        assertFalse(sourceTag.test(world, AT));
        assertFalse(flowOrEmpty.test(world, AT));
        assertTrue(explicit.test(world, AT));
        world.state = Blocks.LAVA.getStateFromMeta(3);
        assertTrue(flowOrEmpty.test(world, AT));
        assertFalse(falling.test(world, AT));
        world.state = Blocks.LAVA.getStateFromMeta(12);
        assertTrue(flowOrEmpty.test(world, AT));
        assertTrue(falling.test(world, AT));
        assertFalse(sourceTag.test(world, AT));
        assertFalse(explicit.test(world, AT));
        world.state = Blocks.STONE.getDefaultState();
        assertTrue(flowOrEmpty.test(world, AT));
        assertTrue(explicit.test(world, AT));
        assertFalse(falling.test(world, AT));
        assertFalse(none.test(world, AT));
        assertFalse(matches(world, "{\"fluids\":[]}"));
    }

    @Test public void noConstraintsStillRequireLoadedValidCellWhenFluidObjectIsPresent() {
        Grid world = new Grid();
        assertTrue(matches(world, "{}"));
        assertTrue(matches(world, "{\"fluids\":null,\"state\":null}"));
        // Unknown record fields are ignored by the donor codec.
        assertTrue(matches(world, "{\"fluid\":\"water\",\"unknown\":123}"));
        world.loaded = false;
        world.reads = 0;
        assertFalse(matches(world, "{}"));
        assertFalse(matches(world, "{\"fluids\":\"empty\"}"));
        assertEquals(0, world.reads);
        assertTrue(parse("null").test(world, AT)); // Optional fluid field is absent.
        world.loaded = true;
        assertFalse(parse("{}").test(world, new BlockPos(3, -1, 4)));
        assertFalse(parse("{\"fluids\":\"empty\"}").test(world, new BlockPos(3, 256, 4)));
        assertFalse(parse("{}").test(world, new BlockPos(30000000, 65, 4)));
        assertEquals(0, world.reads);
    }

    @Test public void unsupportedMappingsAreNotMalformedJsonOrSilentlyIgnored() {
        for (String bad : Arrays.asList("false", "[]", "\"water\"", "{\"fluids\":12}",
                "{\"fluids\":{}}", "{\"fluids\":\"#\"}", "{\"fluids\":\"Minecraft:Water\"}",
                "{\"fluids\":[\"unknown:fluid\",\"#test:tag\"]}", "{\"fluids\":[null]}",
                "{\"state\":[]}", "{\"state\":{\"falling\":true}}", "{\"state\":{\"level\":1}}",
                "{\"state\":{\"level\":{\"min\":1}}}", "{\"state\":{\"level\":null}}",
                "{\"fluids\":\"unknown:fluid\",\"state\":\"bad\"}")) {
            assertThrows(bad, IllegalArgumentException.class, () -> parse(bad));
        }
        for (String unsupported : Arrays.asList("{\"fluids\":\"unknown:fluid\"}",
                "{\"fluids\":\"unknown:water\"}", "{\"fluids\":\"#test:missing\"}",
                "{\"fluids\":[\"water\",\"unknown:fluid\"]}", "{\"state\":{\"arbitrary_mod_property\":\"value\"}}")) {
            assertThrows(unsupported, BeeSpawnRules.Unsupported.class, () -> parse(unsupported));
        }
        Map<ResourceLocation, Set<ResourceLocation>> tags = Collections.singletonMap(id("test:partial"),
                new HashSet<>(Arrays.asList(id("water"), id("unknown:fluid"))));
        assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"fluids\":\"#test:partial\"}", tags));
    }

    @Test public void positionalFfdApiReadsWaterloggedSourceAndRecordedNonWaterFluid() {
        Grid world = new Grid();
        IBlockState dry = new WetBlock().getDefaultState();
        world.state = dry;
        assertTrue(matches(world, "{\"fluids\":\"empty\"}"));
        world.state = WaterloggedBlockApi.withWaterlogged(dry, true);
        assertNotNull(world.state);
        assertSame(FluidRegistry.WATER, WaterloggedBlockApi.getContainedFluid(world, AT));
        assertTrue(matches(world, "{\"fluids\":\"water\",\"state\":{\"falling\":\"false\"}}"));
        assertFalse(matches(world, "{\"fluids\":\"flowing_water\"}"));
        assertFalse(matches(world, "{\"fluids\":\"empty\"}"));
        assertFalse(matches(world, "{\"state\":{\"level\":{}}}"));
        try {
            WaterloggedBlockApi.recordContainedFluid(world, AT, FluidRegistry.LAVA);
            assertSame(FluidRegistry.LAVA, WaterloggedBlockApi.getContainedFluid(world, AT));
            assertTrue(matches(world, "{\"fluids\":\"lava\",\"state\":{\"falling\":\"false\"}}"));
            assertFalse(matches(world, "{\"fluids\":\"flowing_lava\"}"));
            assertFalse(matches(world, "{\"fluids\":\"water\"}"));
            assertFalse(matches(world, "{\"fluids\":\"empty\"}"));
        } finally {
            WaterloggedBlockApi.recordContainedFluid(world, AT, FluidRegistry.WATER);
        }
        world.state = dry;
        assertTrue(matches(world, "{\"fluids\":\"empty\"}"));
    }

    @Test public void universalFfdWaterloggingIsNotGuessedFromPropertyNames() {
        Grid world = new Grid();
        Block wettable = new Block(Material.ROCK) {
            @Override protected BlockStateContainer createBlockState() {
                return new BlockStateContainer(this, WaterloggedBlockApi.UNIVERSAL_WATERLOGGED);
            }
        };
        IBlockState dry = wettable.getDefaultState().withProperty(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED, false);
        world.state = dry;
        assertTrue(matches(world, "{\"fluids\":\"empty\"}"));
        world.state = WaterloggedBlockApi.withWaterlogged(dry, true);
        assertNotNull(world.state);
        assertTrue(matches(world, "{\"fluids\":\"water\"}"));
        assertFalse(matches(world, "{\"fluids\":\"flowing_water\"}"));
        PropertyBool unrelated = PropertyBool.create("waterlogged");
        Block unrelatedBlock = new Block(Material.ROCK) {
            @Override protected BlockStateContainer createBlockState() {
                return new BlockStateContainer(this, unrelated);
            }
        };
        world.state = unrelatedBlock.getDefaultState().withProperty(unrelated, true);
        assertFalse(WaterloggedBlockApi.isWaterlogged(world.state));
        assertTrue(matches(world, "{\"fluids\":\"empty\"}"));
        assertFalse(matches(world, "{\"fluids\":\"water\"}"));
    }
    @Test public void ffdStoredFluidRetainsFlowingMetadataAtDryHostBlock() {
        Grid world = new Grid();
        world.state = Blocks.STONE.getDefaultState();
        // Seed FFD 1.7.1's sidecar as the fixture's saved chunk would; production uses only WaterloggedBlockApi.
        try {
            for (int meta : new int[]{0, 2, 13}) {
                FFDStoredFluidStates.put(world.chunk, AT, Blocks.WATER.getStateFromMeta(meta));
                assertSame(Blocks.WATER, WaterloggedBlockApi.getFluidState(world, AT).getBlock());
                assertEquals(meta, WaterloggedBlockApi.getFluidState(world, AT).getValue(BlockLiquid.LEVEL).intValue());
                assertEquals(meta == 0, matches(world, "{\"fluids\":\"water\"}"));
                assertEquals(meta != 0, matches(world, "{\"fluids\":\"flowing_water\"}"));
                assertEquals(meta >= 8, matches(world, "{\"state\":{\"falling\":\"true\"}}"));
                assertEquals(meta == 2, matches(world, "{\"state\":{\"level\":\"6\"}}"));
                assertEquals(meta >= 8, matches(world, "{\"state\":{\"level\":\"8\"}}"));
                assertFalse(matches(world, "{\"fluids\":\"empty\"}"));
            }
        } finally {
            FFDStoredFluidStates.remove(world, AT);
        }
        assertTrue(matches(world, "{\"fluids\":\"empty\"}"));
    }

    @Test public void registeredHoneyAndGenericFluidMappingsWorkWithoutGuessingTheirProperties() throws Throwable {
        // Forge registries are global; use the same classloader isolation as HoneyFluidMutationTest.
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader forge = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            thread.setContextClassLoader(forge);
            forge.loadClass(RegistryChecks.class.getName()).getMethod("exercise").invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class RegistryChecks {
        public static void exercise() throws Exception {
            Bootstrap.register();
            HoneyContent.load(BundledDefaults.load(true, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ResourceLocation sourceId = id("resourcefulbees:honey_fluid_source");
            ResourceLocation flowId = id("resourcefulbees:honey_fluid_flowing");
            Fluid honey = LegacyFluidIds.resolve(sourceId);
            assertNotNull(honey);
            assertSame(honey, LegacyFluidIds.resolve(flowId));
            ResourceLocation icon = id("test:fluid");
            Fluid generic = new Fluid("test:location_fluid", icon, icon);
            assertTrue(FluidRegistry.registerFluid(generic));
            Block genericBlock = new BlockFluidClassic(generic, Material.WATER);
            Fluid bucketOnly = new Fluid("test:unplaced_fluid", icon, icon);
            assertTrue(FluidRegistry.registerFluid(bucketOnly));
            Grid world = new Grid();
            Map<ResourceLocation, Set<ResourceLocation>> tags = Collections.singletonMap(id("test:honey_flow"),
                    Collections.singleton(flowId));
            world.state = honey.getBlock().getDefaultState().withProperty(BlockFluidBase.LEVEL, 0);
            assertTrue(matches(world, "{\"fluids\":\"" + sourceId + "\"}"));
            assertFalse(matches(world, "{\"fluids\":\"" + flowId + "\"}"));
            assertFalse(parse("{\"fluids\":\"#test:honey_flow\"}", tags).test(world, AT));
            assertFalse(matches(world, "{\"fluids\":\"empty\"}"));
            world.state = world.state.withProperty(BlockFluidBase.LEVEL, 4);
            assertFalse(matches(world, "{\"fluids\":\"" + sourceId + "\"}"));
            assertTrue(matches(world, "{\"fluids\":\"" + flowId + "\"}"));
            assertTrue(parse("{\"fluids\":\"#test:honey_flow\"}", tags).test(world, AT));
            assertFalse(matches(world, "{\"state\":{\"falling\":\"false\"}}"));
            assertFalse(matches(world, "{\"state\":{\"level\":\"4\"}}"));
            assertThrows(BeeSpawnRules.Unsupported.class,
                    () -> parse("{\"fluids\":\"" + flowId + "\",\"state\":{\"level\":\"4\"}}"));
            world.state = genericBlock.getDefaultState().withProperty(BlockFluidBase.LEVEL, 3);
            assertTrue(matches(world, "{\"fluids\":\"test:location_fluid\",\"state\":{}}"));
            assertFalse(matches(world, "{\"fluids\":\"water\"}"));
            assertFalse(matches(world, "{\"fluids\":\"empty\"}"));
            assertFalse(matches(world, "{\"state\":{\"level\":{}}}"));
            assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"fluids\":[\"water\",\"test:location_fluid\"],\"state\":{\"level\":\"5\"}}"));
            assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"fluids\":\"test:unplaced_fluid\"}"));
        }
    }

    private static ResourceLocation id(String text) { return new ResourceLocation(text); }

    private static BiPredicate<World, BlockPos> parse(String json) { return parse(json, Collections.emptyMap()); }

    private static BiPredicate<World, BlockPos> parse(String json, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        return BeeSpawnFluidPredicate.parse(new JsonParser().parse(json), tags);
    }

    private static boolean matches(Grid world, String json) { return parse(json).test(world, AT); }

    private static final class WetBlock extends Block implements IWaterloggableBlock {
        private static final PropertyBool WET = PropertyBool.create("test_wet");

        WetBlock() {
            super(Material.ROCK);
            setDefaultState(blockState.getBaseState().withProperty(WET, false));
        }

        @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, WET); }
        @Override public boolean isWaterloggedState(IBlockState state) { return state.getValue(WET); }
        @Override public IBlockState setWaterloggedState(IBlockState state, boolean wet) { return state.withProperty(WET, wet); }
    }

    private static final class Grid extends World {
        IBlockState state = Blocks.AIR.getDefaultState();
        boolean loaded = true;
        int reads;
        final Chunk chunk = new Chunk(this, 0, 0) {
            @Override public IBlockState getBlockState(BlockPos pos) { return Grid.this.getBlockState(pos); }
        };

        Grid() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "r74-fluid-unit"), new WorldProviderSurface(), new Profiler(), true);
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            assertEquals(AT, pos);
            assertTrue("Must not query an unloaded cell", loaded);
            reads++;
            return state;
        }
        @Override public Chunk getChunkFromBlockCoords(BlockPos pos) { assertEquals(AT, pos); return chunk; }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("Must not create a chunk provider"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return loaded; }
    }
}
