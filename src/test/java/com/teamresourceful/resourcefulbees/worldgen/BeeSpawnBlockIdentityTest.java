package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonParser;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockQuartz;
import net.minecraft.block.BlockStem;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityFlowerPot;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The pinned modern IDs must not match sibling states of their shared 1.12 block. */
public class BeeSpawnBlockIdentityTest {
    private static final BlockPos AT = new BlockPos(8, 64, 8);

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void coarseDirtOnlyMatchesMetaOneAndNotDirtOrPodzol() {
        assertVariants(Blocks.DIRT, "dirt", "coarse_dirt", "podzol");
    }

    @Test public void stoneOnlyMatchesMetaZeroAndNotItsSixSiblingVariants() {
        assertVariants(Blocks.STONE, "stone", "granite", "polished_granite", "diorite",
                "polished_diorite", "andesite", "polished_andesite");
    }

    @Test public void sandAndSandstoneMaterialsDoNotMatchTheirSiblingVariants() {
        assertVariants(Blocks.SAND, "sand", "red_sand");
        assertVariants(Blocks.SANDSTONE, "sandstone", "chiseled_sandstone", "cut_sandstone");
        assertVariants(Blocks.RED_SANDSTONE, "red_sandstone", "chiseled_red_sandstone", "cut_red_sandstone");
    }

    @Test public void tagsAndIdListsKeepMetadataRatherThanUnioningLegacyBlockClasses() {
        Grid world = new Grid();
        Set<ResourceLocation> members = new HashSet<>(Arrays.asList(id("coarse_dirt"), id("stone")));
        for (BiPredicate<World, BlockPos> matcher : Arrays.asList(
                parse("\"#example:substrates\"", Collections.singletonMap(new ResourceLocation("example:substrates"), members)),
                parse("[\"minecraft:coarse_dirt\",\"minecraft:stone\"]", Collections.emptyMap()))) {
            assertTrue(world.test(matcher, Blocks.DIRT.getStateFromMeta(1)));
            assertTrue(world.test(matcher, Blocks.STONE.getStateFromMeta(0)));
            assertFalse(world.test(matcher, Blocks.DIRT.getStateFromMeta(0)));
            assertFalse(world.test(matcher, Blocks.DIRT.getStateFromMeta(2)));
            assertFalse(world.test(matcher, Blocks.STONE.getStateFromMeta(1)));
        }
    }

    @Test public void quartzPillarMatchesEveryAxisButNeitherOtherQuartzVariant() {
        assertVariants(Blocks.QUARTZ_BLOCK, "quartz_block", "chiseled_quartz_block", "quartz_pillar",
                "quartz_pillar", "quartz_pillar");
        assertEquals(BlockQuartz.EnumType.LINES_Z, Blocks.QUARTZ_BLOCK.getStateFromMeta(4).getValue(BlockQuartz.VARIANT));
    }

    @Test public void flowersFromOneLegacyBlockStayDistinctIncludingTheUpperHalf() {
        assertVariants(Blocks.RED_FLOWER, "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip",
                "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy");
        assertVariants(Blocks.DOUBLE_PLANT, "sunflower", "lilac", "tall_grass", "large_fern", "rose_bush", "peony");
        Grid world = new Grid();
        world.state(AT, Blocks.DOUBLE_PLANT.getDefaultState().withProperty(BlockDoublePlant.HALF, BlockDoublePlant.EnumBlockHalf.UPPER));
        world.state(AT.down(), Blocks.DOUBLE_PLANT.getStateFromMeta(4));
        assertTrue(selector("rose_bush").test(world, AT));
        assertFalse(selector("sunflower").test(world, AT));
        world.unloaded.add(AT.down());
        assertFalse(selector("rose_bush").test(world, AT));
    }

    @Test public void emptyFlowerPotDoesNotMatchPottedVariantsOfTheSameBlock() {
        Grid world = new Grid();
        world.state(AT, Blocks.FLOWER_POT.getDefaultState());
        BiPredicate<World, BlockPos> empty = selector("flower_pot"), poppy = selector("potted_poppy"),
                bluet = selector("potted_azure_bluet");
        world.tile = new TileEntityFlowerPot();
        assertTrue(empty.test(world, AT));
        assertFalse(poppy.test(world, AT));
        world.tile = new TileEntityFlowerPot(Item.getItemFromBlock(Blocks.RED_FLOWER), 0);
        assertFalse(empty.test(world, AT));
        assertTrue(poppy.test(world, AT));
        assertFalse(bluet.test(world, AT));
        world.tile = new TileEntityFlowerPot(Item.getItemFromBlock(Blocks.RED_FLOWER), 3);
        assertTrue(bluet.test(world, AT));
        assertFalse(poppy.test(world, AT));
        world.tile = null;
        assertFalse(empty.test(world, AT));
        assertFalse(poppy.test(world, AT));
    }

    @Test public void unattachedAndAttachedGourdStemIdsDependOnMaturityAndLoadedFruit() {
        for (String name : Arrays.asList("melon", "pumpkin")) {
            boolean melon = "melon".equals(name);
            Block stem = melon ? Blocks.MELON_STEM : Blocks.PUMPKIN_STEM;
            Block fruit = melon ? Blocks.MELON_BLOCK : Blocks.PUMPKIN;
            Grid world = new Grid();
            BiPredicate<World, BlockPos> bare = selector(name + "_stem"), attached = selector("attached_" + name + "_stem");
            IBlockState mature = stem.getDefaultState().withProperty(BlockStem.AGE, 7);
            world.state(AT.east(), (melon ? Blocks.PUMPKIN : Blocks.MELON_BLOCK).getDefaultState());
            assertTrue(world.test(bare, mature));
            assertFalse(world.test(attached, mature));
            world.state(AT.east(), fruit.getDefaultState());
            assertTrue(world.test(bare, stem.getDefaultState()));
            assertFalse(world.test(attached, stem.getDefaultState()));
            assertFalse(world.test(bare, mature));
            assertTrue(world.test(attached, mature));
            world.unloaded.add(AT.east());
            assertFalse(world.test(bare, mature));
            assertFalse(world.test(attached, mature));
        }
    }

    private static void assertVariants(Block block, String... namesByMeta) {
        Grid world = new Grid();
        for (String name : new HashSet<>(Arrays.asList(namesByMeta))) {
            BiPredicate<World, BlockPos> predicate = selector(name);
            for (int meta = 0; meta < namesByMeta.length; meta++) {
                assertEquals(name + " against " + block.getRegistryName() + " meta " + meta,
                        name.equals(namesByMeta[meta]), world.test(predicate, block.getStateFromMeta(meta)));
            }
        }
    }

    private static BiPredicate<World, BlockPos> selector(String name) {
        return parse("\"" + id(name) + "\"", Collections.emptyMap());
    }

    private static BiPredicate<World, BlockPos> parse(String blocks, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        return BeeSpawnBlockPredicate.parse(new JsonParser().parse("{\"blocks\":" + blocks + "}"), tags);
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("minecraft", path); }

    private static final class Grid extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        final Set<BlockPos> unloaded = new HashSet<>();
        TileEntity tile;

        Grid() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "spawn-block-identity-test"), new WorldProviderSurface(), new Profiler(), true);
        }

        void state(BlockPos pos, IBlockState value) { states.put(pos, value); }

        boolean test(BiPredicate<World, BlockPos> matcher, IBlockState value) {
            state(AT, value);
            return matcher.test(this, AT);
        }

        @Override public boolean isBlockLoaded(BlockPos pos) { return !unloaded.contains(pos); }
        @Override public IBlockState getBlockState(BlockPos pos) {
            assertTrue("Must not read unloaded " + pos, isBlockLoaded(pos));
            return states.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }
        @Override public TileEntity getTileEntity(BlockPos pos) {
            assertEquals(AT, pos);
            assertTrue("Must not read an unloaded tile", isBlockLoaded(pos));
            return tile;
        }
        @Override protected IChunkProvider createChunkProvider() {
            throw new AssertionError("Predicate must not create a chunk provider");
        }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            throw new AssertionError("Use the loaded-cell check");
        }
    }
}
