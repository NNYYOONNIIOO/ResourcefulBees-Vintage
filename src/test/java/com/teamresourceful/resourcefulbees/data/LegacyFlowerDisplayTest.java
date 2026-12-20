package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonParser;
import net.minecraft.block.Block;
import net.minecraft.block.BlockBed;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class LegacyFlowerDisplayTest {
    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void metadataSelectorsMatchExactBlocksAndKeepTheSameJeiAndProductVariant() {
        BeeSelector selector = selector("[\"minecraft:wool/meta/3\",\"minecraft:wool/meta/12\"]");
        for (int i = 0; i < 16; i++) {
            IBlockState state = Blocks.WOOL.getStateFromMeta(i);
            assertEquals(i == 3 || i == 12, LegacyBeeIngredients.isFlower(selector, blockAccess(state, null), BlockPos.ORIGIN));
        }
        assertFalse(LegacyBeeIngredients.isFlower(selector, blockAccess(Blocks.STONE.getStateFromMeta(3), null), BlockPos.ORIGIN));
        ResourceLocation id = new ResourceLocation("minecraft:wool/meta/3");
        IBlockState state = LegacyBeeIngredients.flowerDisplayState(id);
        assertSame(Blocks.WOOL.getStateFromMeta(3), state);
        ItemStack product = LegacyItemIds.requireItem(id);
        assertEquals(3, product.getMetadata());
        assertTrue(ItemStack.areItemStacksEqual(product, LegacyBeeIngredients.flowerDisplayItems(id, state).get(0)));
    }

    @Test
    public void resolvesPinnedTagsWithoutInventingMissingMembers() {
        Set<ResourceLocation> flowers = LegacyBeeIngredients.flowerBlockIds(selector("\"#minecraft:flowers\""));
        assertTrue(flowers.contains(new ResourceLocation("minecraft", "poppy")));
        assertTrue(flowers.contains(new ResourceLocation("minecraft", "peony")));
        assertTrue(flowers.contains(new ResourceLocation("minecraft", "wither_rose")));
        assertEquals(1, LegacyBeeIngredients.flowerBlockIds(selector("\"#c:storage_blocks/diamond\"")).size());
        assertTrue(LegacyBeeIngredients.flowerBlockIds(selector("\"#example:not_registered\"")).isEmpty());
        assertTrue(LegacyBeeIngredients.flowerBlockIds(selector("[]")).isEmpty());
    }

    @Test
    public void flowerFoodTagKeepsTheOrderOfTheRepresentablePinnedEntries() {
        String[] ordered = {"dandelion", "open_eyeblossom", "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip",
                "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley",
                "wither_rose", "torchflower", "closed_eyeblossom", "golden_dandelion", "sunflower", "lilac", "peony", "rose_bush",
                "pitcher_plant", "flowering_azalea_leaves", "flowering_azalea", "mangrove_propagule", "cherry_leaves",
                "pink_petals", "chorus_flower", "spore_blossom", "cactus_flower"};
        List<ResourceLocation> expected = Arrays.stream(ordered).map(path -> new ResourceLocation("minecraft", path))
                .collect(Collectors.toList());
        assertEquals(expected, new ArrayList<>(LegacyBeeIngredients.flowerItemIds()));
        List<ResourceLocation> small = expected.subList(0, expected.indexOf(new ResourceLocation("minecraft:sunflower")));
        assertEquals(small, new ArrayList<>(LegacyBeeIngredients.smallFlowerItemIds()));
        assertEquals(new HashSet<>(small), LegacyBeeIngredients.flowerBlockIds(selector("\"#minecraft:small_flowers\"")));
        assertEquals(new HashSet<>(expected), LegacyBeeIngredients.flowerBlockIds(selector("\"#minecraft:flowers\"")));
    }

    @Test
    public void mushroomGrowthTagMatchesTheSubstrateNotTheMushroomOrOrdinaryDirt() {
        BeeSelector substrate = selector("\"#minecraft:mushroom_grow_block\"");
        assertEquals(new HashSet<>(Arrays.asList(new ResourceLocation("minecraft", "mycelium"),
                new ResourceLocation("minecraft", "podzol"), new ResourceLocation("minecraft", "crimson_nylium"),
                new ResourceLocation("minecraft", "warped_nylium"))), LegacyBeeIngredients.flowerBlockIds(substrate));
        assertTrue(LegacyBeeIngredients.isFlower(substrate, blockAccess(Blocks.MYCELIUM.getDefaultState(), null), BlockPos.ORIGIN));
        for (int meta = 0; meta < 3; meta++) {
            assertEquals(meta == 2, LegacyBeeIngredients.isFlower(substrate,
                    blockAccess(Blocks.DIRT.getStateFromMeta(meta), null), BlockPos.ORIGIN));
        }
        for (Block wrong : Arrays.asList(Blocks.RED_MUSHROOM, Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM_BLOCK, Blocks.NETHERRACK)) {
            assertFalse(LegacyBeeIngredients.isFlower(substrate, blockAccess(wrong.getDefaultState(), null), BlockPos.ORIGIN));
        }
        assertState("podzol", Blocks.DIRT, 2);
        assertProjection("podzol", Item.getItemFromBlock(Blocks.DIRT), 2);
        assertProjection("mycelium", Item.getItemFromBlock(Blocks.MYCELIUM));
    }

    @Test
    public void quartzStorageTagMatchesOnlyThePlainQuartzBlock() {
        BeeSelector storage = selector("\"#c:storage_blocks/quartz\"");
        assertEquals(Collections.singleton(new ResourceLocation("minecraft", "quartz_block")),
                LegacyBeeIngredients.flowerBlockIds(storage));
        for (int meta = 0; meta < 5; meta++) {
            assertEquals(meta == 0, LegacyBeeIngredients.isFlower(storage,
                    blockAccess(Blocks.QUARTZ_BLOCK.getStateFromMeta(meta), null), BlockPos.ORIGIN));
        }
        assertFalse(LegacyBeeIngredients.isFlower(storage, blockAccess(Blocks.QUARTZ_ORE.getDefaultState(), null), BlockPos.ORIGIN));
        assertState("chiseled_quartz_block", Blocks.QUARTZ_BLOCK, 1);
        assertState("quartz_pillar", Blocks.QUARTZ_BLOCK, 2);
        assertProjection("quartz_block", Item.getItemFromBlock(Blocks.QUARTZ_BLOCK));
    }

    @Test
    public void resolvesOnlyTheTwoSmallMushroomsForTheCommonBlockTag() {
        BeeSelector mushrooms = selector("\"#c:mushrooms\"");
        assertEquals(new HashSet<>(Arrays.asList(new ResourceLocation("minecraft", "brown_mushroom"),
                new ResourceLocation("minecraft", "red_mushroom"))), LegacyBeeIngredients.flowerBlockIds(mushrooms));
        for (Block block : Arrays.asList(Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM)) {
            assertTrue(LegacyBeeIngredients.isFlower(mushrooms, blockAccess(block.getDefaultState(), null), BlockPos.ORIGIN));
            assertProjection(block.getRegistryName().getResourcePath(), Item.getItemFromBlock(block));
        }
        for (Block block : Arrays.asList(Blocks.BROWN_MUSHROOM_BLOCK, Blocks.RED_MUSHROOM_BLOCK, Blocks.RED_FLOWER)) {
            assertFalse(LegacyBeeIngredients.isFlower(mushrooms, blockAccess(block.getDefaultState(), null), BlockPos.ORIGIN));
        }
    }

    @Test
    public void convertsFlattenedIdsToTheRealLegacyVariants() {
        assertState("dandelion", Blocks.YELLOW_FLOWER, 0);
        assertState("poppy", Blocks.RED_FLOWER, 0);
        assertState("blue_orchid", Blocks.RED_FLOWER, 1);
        assertState("oxeye_daisy", Blocks.RED_FLOWER, 8);
        assertState("rose_bush", Blocks.DOUBLE_PLANT, 4);
        assertState("peony", Blocks.DOUBLE_PLANT, 5);
        assertState("spawner", Blocks.MOB_SPAWNER, 0);
        assertState("water", Blocks.WATER, 0);
        assertState("coal_block", Blocks.COAL_BLOCK, 0);
        assertNull(LegacyBeeIngredients.flowerDisplayState(new ResourceLocation("minecraft", "red_flower")));
        assertNull(LegacyBeeIngredients.flowerDisplayState(new ResourceLocation("minecraft", "flowing_water")));
        assertNull(LegacyBeeIngredients.flowerDisplayState(new ResourceLocation("example", "not_registered")));
    }

    @Test
    public void projectsDefaultBedTagToAllSixteenRealInventoryVariants() {
        Set<ResourceLocation> beds = LegacyBeeIngredients.flowerBlockIds(selector("\"#minecraft:beds\""));
        assertEquals(16, beds.size());
        Set<Integer> metadata = new HashSet<>();
        for (ResourceLocation id : beds) {
            IBlockState state = LegacyBeeIngredients.flowerDisplayState(id);
            assertNotNull(id.toString(), state);
            assertSame(id.toString(), Blocks.BED, state.getBlock());
            List<ItemStack> items = LegacyBeeIngredients.flowerDisplayItems(id, state);
            assertEquals(id.toString(), 1, items.size());
            assertSame(id.toString(), Items.BED, items.get(0).getItem());
            assertTrue(id.toString(), metadata.add(items.get(0).getMetadata()));
        }
        ResourceLocation lightGray = new ResourceLocation("minecraft", "light_gray_bed");
        assertEquals(EnumDyeColor.SILVER.getMetadata(), LegacyBeeIngredients.flowerDisplayItems(lightGray,
                LegacyBeeIngredients.flowerDisplayState(lightGray)).get(0).getMetadata());
        assertEquals(16, LegacyBeeIngredients.flowerDisplayItems(new ResourceLocation("minecraft", "bed"),
                Blocks.BED.getDefaultState()).size());
        assertTrue(LegacyBeeIngredients.flowerBlockIds(selector("\"#minecraft:flowers\"")).stream().noneMatch(beds::contains));
    }

    @Test
    public void modernBedSelectorsReadTheTileDyeOnEitherHalfAndLegacySelectorsAcceptAnyDye() {
        BeeSelector all = selector("\"#minecraft:beds\"");
        BeeSelector legacy = selector("\"minecraft:bed\"");
        BeeSelector lightGray = selector("\"minecraft:light_gray_bed\"");
        for (EnumDyeColor color : EnumDyeColor.values()) {
            for (BlockBed.EnumPartType part : BlockBed.EnumPartType.values()) {
                TileEntityBed tile = new TileEntityBed();
                tile.setColor(color);
                IBlockAccess space = blockAccess(Blocks.BED.getDefaultState().withProperty(BlockBed.PART, part), tile);
                assertTrue(LegacyBeeIngredients.isFlower(all, space, BlockPos.ORIGIN));
                assertTrue(LegacyBeeIngredients.isFlower(legacy, space, BlockPos.ORIGIN));
                assertEquals(color == EnumDyeColor.SILVER, LegacyBeeIngredients.isFlower(lightGray, space, BlockPos.ORIGIN));
            }
        }
        assertFalse(LegacyBeeIngredients.isFlower(all, blockAccess(Blocks.WOOL.getDefaultState(), null), BlockPos.ORIGIN));
        assertFalse(LegacyBeeIngredients.isFeed(all, new ItemStack(Items.BED)));
    }

    @Test
    public void usesSeparatelyRegisteredSeedsAndProduceNotTheMatureWheatItem() {
        assertProjection("nether_wart", Items.NETHER_WART);
        assertProjection("beetroots", Items.BEETROOT_SEEDS);
        assertProjection("carrots", Items.CARROT);
        assertProjection("potatoes", Items.POTATO);
        assertProjection("wheat", Items.WHEAT_SEEDS);
        assertProjection("melon_stem", Items.MELON_SEEDS);
        assertProjection("pumpkin_stem", Items.PUMPKIN_SEEDS);
        ResourceLocation portal = new ResourceLocation("minecraft", "portal");
        assertTrue(LegacyBeeIngredients.flowerDisplayItems(portal, Blocks.PORTAL.getDefaultState()).isEmpty());
    }

    private static void assertProjection(String name, Item item) {
        assertProjection(name, item, 0);
    }

    private static void assertProjection(String name, Item item, int meta) {
        ResourceLocation id = new ResourceLocation("minecraft", name);
        List<ItemStack> items = LegacyBeeIngredients.flowerDisplayItems(id, LegacyBeeIngredients.flowerDisplayState(id));
        assertEquals(1, items.size());
        assertSame(item, items.get(0).getItem());
        assertEquals(meta, items.get(0).getMetadata());
    }

    private static IBlockAccess blockAccess(IBlockState state, TileEntityBed tile) {
        return (IBlockAccess) Proxy.newProxyInstance(IBlockAccess.class.getClassLoader(),
                new Class<?>[] { IBlockAccess.class }, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getBlockState": return state;
                        case "getTileEntity": return tile;
                        default: throw new AssertionError(method.getName());
                    }
                });
    }

    @Test public void explicitFoodMatchesLegacySubtypesRatherThanSiblingVariants() {
        ItemStack coal = new ItemStack(Items.COAL), charcoal = new ItemStack(Items.COAL, 13, 1);
        assertTrue(LegacyBeeIngredients.isFeed(selector("\"minecraft:coal\""), coal));
        assertFalse(LegacyBeeIngredients.isFeed(selector("\"minecraft:coal\""), charcoal));
        assertTrue(LegacyBeeIngredients.isFeed(selector("\"minecraft:charcoal\""), charcoal));
        assertFalse(LegacyBeeIngredients.isFeed(selector("\"minecraft:charcoal\""), coal));
        BeeSelector peony = selector("\"minecraft:peony\"");
        assertTrue(LegacyBeeIngredients.isFeed(peony, new ItemStack(Blocks.DOUBLE_PLANT, 3, 5)));
        assertFalse(LegacyBeeIngredients.isFeed(peony, new ItemStack(Blocks.DOUBLE_PLANT, 3, 4)));
        assertEquals(5, LegacyBeeIngredients.feedDisplayItems(peony).get(0).getMetadata());
        assertTrue(LegacyBeeIngredients.feedDisplayItems(selector("\"minecraft:cactus_flower\"")).isEmpty());
        assertTrue(LegacyBeeIngredients.feedDisplayItems(selector("\"minecraft:open_eyeblossom\"")).isEmpty());
    }

    private static BeeSelector selector(String json) {
        return BeeSelector.read(new JsonParser().parse(json), null);
    }

    private static void assertState(String id, Block expected, int metadata) {
        IBlockState state = LegacyBeeIngredients.flowerDisplayState(new ResourceLocation("minecraft", id));
        assertNotNull(id, state);
        assertSame(id, expected, state.getBlock());
        assertEquals(id, metadata, expected.getMetaFromState(state));
    }
}
