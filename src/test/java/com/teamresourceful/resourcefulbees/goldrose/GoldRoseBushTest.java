package com.teamresourceful.resourcefulbees.goldrose;

import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.trade.BeekeeperProfession;
import net.minecraft.block.BlockTallGrass;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.statemap.DefaultStateMapper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemDye;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.terraingen.DecorateBiomeEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerCareer;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

import static net.minecraft.block.BlockDoublePlant.EnumBlockHalf.LOWER;
import static net.minecraft.block.BlockDoublePlant.EnumBlockHalf.UPPER;
import static net.minecraft.block.BlockDoublePlant.HALF;
import static org.junit.Assert.*;

public class GoldRoseBushTest {
    private static final ResourceLocation ROSE = new ResourceLocation("resourcefulbees:gold_rose_bush");
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees:beekeeper");
    private static final ResourceLocation WAX = new ResourceLocation("resourcefulbees:wax");
    private static final ResourceLocation BEE_JAR = new ResourceLocation("resourcefulbees:bee_jar");
    private static final BlockPos LOWER_POS = new BlockPos(5, 64, 6);
    private static BlockGoldRoseBush block;
    private static ItemBlock item;

    @BeforeClass
    public static void register() {
        Bootstrap.register();
        RegistryEvent.Register<VillagerProfession> professions = new RegistryEvent.Register<>(
                GameData.PROFESSIONS, ForgeRegistries.VILLAGER_PROFESSIONS);
        // The normal Forge order is block -> item -> profession. Check the same handlers with
        // real registries; JUnit does not run the LaunchWrapper event-class transformer.
        BeekeeperProfession.register(professions);
        assertNull(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BEEKEEPER));
        GoldRoseContent.registerBlock(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
        RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
        GoldRoseContent.registerItem(items);
        BeeContainers.registerItems(items);
        WaxTestRegistries.register();
        BeekeeperProfession.register(professions);
        block = (BlockGoldRoseBush) ForgeRegistries.BLOCKS.getValue(ROSE);
        item = (ItemBlock) ForgeRegistries.ITEMS.getValue(ROSE);
    }

    @Test
    public void registersTheRealBlockItemAndUnlocksTheUnmodifiedCareer() {
        assertEquals(ROSE, block.getRegistryName());
        assertEquals(ROSE, item.getRegistryName());
        assertSame(block, item.getBlock());
        assertSame(item, Item.getItemFromBlock(block));
        assertEquals(64, item.getItemStackLimit());
        ItemStack restored = new ItemStack(new ItemStack(item).serializeNBT());
        assertSame(item, restored.getItem());

        VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BEEKEEPER);
        assertNotNull(profession);
        VillagerCareer career = profession.getCareer(1);
        assertEquals("beekeeper", career.getName());
        boolean previous = FFDConfig.modernVillagerSystem;
        try {
            for (boolean modern : new boolean[]{false, true}) {
                FFDConfig.modernVillagerSystem = modern;
                MerchantRecipeList recipes = new MerchantRecipeList();
                career.getTrades(0).forEach(trade -> trade.addMerchantRecipe(null, recipes, new Random(12)));
                assertEquals(2, recipes.size());
                Set<ResourceLocation> sold = new HashSet<>();
                for (MerchantRecipe recipe : recipes) {
                    assertSame(item, recipe.getItemToBuy().getItem());
                    assertEquals(modern, recipe instanceof FFDModernMerchantRecipe);
                    assertFalse(recipe.hasSecondItemToBuy());
                    sold.add(recipe.getItemToSell().getItem().getRegistryName());
                }
                assertTrue(sold.contains(WAX));
                assertTrue(sold.contains(BEE_JAR));
            }
        } finally {
            FFDConfig.modernVillagerSystem = previous;
        }
    }

    @Test
    public void itemPlacesTwoHalvesAndStatesRoundTripThroughMetadata() {
        TestWorld world = new TestWorld();
        world.setBlockState(LOWER_POS.down(), Blocks.MYCELIUM.getDefaultState());
        // An actually replaceable upper (not necessarily air) is valid for manual placement.
        world.setBlockState(LOWER_POS.up(), Blocks.TALLGRASS.getDefaultState().withProperty(BlockTallGrass.TYPE, BlockTallGrass.EnumType.GRASS), 2);
        assertEquals(EnumActionResult.SUCCESS, place(world, LOWER_POS));
        assertBush(world, LOWER_POS);
        assertEquals(2, block.getBlockState().getValidStates().size());
        for (IBlockState state : block.getBlockState().getValidStates()) {
            assertSame(state, block.getStateFromMeta(block.getMetaFromState(state)));
        }
        assertFalse(block.getTickRandomly());
    }

    @Test
    public void itemRejectsObstructionBadSoilAndCeiling() {
        TestWorld world = new TestWorld();
        world.setBlockState(LOWER_POS.down(), Blocks.STONE.getDefaultState());
        assertEquals(EnumActionResult.FAIL, place(world, LOWER_POS));
        world.setBlockState(LOWER_POS.down(), Blocks.GRASS.getDefaultState());
        world.setBlockState(LOWER_POS.up(), Blocks.STONE.getDefaultState());
        assertEquals(EnumActionResult.FAIL, place(world, LOWER_POS));
        assertTrue(world.isAirBlock(LOWER_POS));
        assertSame(Blocks.STONE, world.getBlockState(LOWER_POS.up()).getBlock());
        BlockPos ceiling = new BlockPos(5, 255, 6);
        world.setBlockState(ceiling.down(), Blocks.DIRT.getDefaultState());
        assertEquals(EnumActionResult.FAIL, place(world, ceiling));
        assertTrue(world.isAirBlock(ceiling));
    }

    @Test
    public void harvestingEitherHalfDropsExactlyOneInSurvivalAndNoneInCreative() {
        for (boolean upper : new boolean[]{false, true}) {
            for (boolean creative : new boolean[]{false, true}) {
                TestWorld world = planted();
                BlockPos target = upper ? LOWER_POS.up() : LOWER_POS;
                EntityPlayer player = world.player(creative);
                IBlockState state = world.getBlockState(target);
                assertTrue(block.removedByPlayer(state, world, target, player, !creative));
                if (!creative) block.harvestBlock(world, player, target, state, null, ItemStack.EMPTY);
                assertTrue(world.isAirBlock(LOWER_POS));
                assertTrue(world.isAirBlock(LOWER_POS.up()));
                if (creative) assertTrue(world.drops.isEmpty());
                else assertSingleDrop(world, LOWER_POS);
            }
        }
    }

    @Test
    public void losingSupportRemovesBothHalvesAndDropsOnlyTheLower() {
        TestWorld world = planted();
        assertTrue(world.setBlockToAir(LOWER_POS.down()));
        assertTrue(world.isAirBlock(LOWER_POS));
        assertTrue(world.isAirBlock(LOWER_POS.up()));
        assertSingleDrop(world, LOWER_POS);
    }

    @Test
    public void boneMealOnEitherHalfProducesTheCurrencyWithoutChangingTheBush() {
        TestWorld world = planted();
        EntityPlayer player = world.player(false);
        ItemStack boneMeal = new ItemStack(Items.DYE, 2, EnumDyeColor.WHITE.getDyeDamage());
        for (BlockPos target : new BlockPos[]{LOWER_POS, LOWER_POS.up()}) {
            assertTrue(ItemDye.applyBonemeal(boneMeal, world, target, player, EnumHand.MAIN_HAND));
            assertSingleDrop(world, target);
            assertBush(world, LOWER_POS);
            world.drops.clear();
        }
        assertTrue(boneMeal.isEmpty());
    }

    @Test
    public void placementFilterRollsOnceAndTriesFourSurfaceColumnsInTheChunk() {
        TestWorld world = new TestWorld();
        ChunkPos chunk = new ChunkPos(-2, 3);
        BlockPos plains = chunk.getBlock(0, 64, 0);
        BlockPos desert = chunk.getBlock(3, 64, 5);
        BlockPos covered = chunk.getBlock(4, 64, 6);
        BlockPos hills = chunk.getBlock(13, 64, 15);
        BlockPos meadow = chunk.getBlock(15, 64, 15);
        for (BlockPos pos : new BlockPos[]{plains, desert, covered, hills, meadow}) {
            world.setBlockState(pos.down(), Blocks.GRASS.getDefaultState());
        }
        // This fixture checks the registry-name filter without starting FFD's transformed game classes.
        Biome meadowBiome = namedBiome("meadow");
        Biome groveBiome = namedBiome("grove");
        world.biomes = pos -> pos.equals(desert) ? Biomes.DESERT : pos.equals(meadow) ? meadowBiome : Biomes.PLAINS;
        world.setBlockState(covered, Blocks.TALLGRASS.getDefaultState().withProperty(BlockTallGrass.TYPE, BlockTallGrass.EnumType.GRASS), 2);

        GoldRoseGeneration.generate(world, chunk, new PlacementRandom(0.125F));
        assertTrue(world.isAirBlock(plains));
        assertTrue(world.isAirBlock(meadow));
        PlacementRandom succeeds = new PlacementRandom(Math.nextDown(0.125F), 0, 0, 3, 5, 4, 6, 15, 15);
        GoldRoseGeneration.generate(world, chunk, succeeds);
        assertEquals(8, succeeds.coordinatesRead);
        assertBush(world, plains);
        assertBush(world, meadow);
        assertTrue(world.isAirBlock(desert));
        assertSame(Blocks.TALLGRASS, world.getBlockState(covered).getBlock());
        assertTrue(world.isAirBlock(covered.up()));

        // Grove is independently supported; related legacy hills are not implicitly included.
        world.biomes = pos -> pos.equals(desert) ? groveBiome : Biomes.JUNGLE_HILLS;
        GoldRoseGeneration.generate(world, chunk, new PlacementRandom(0, 3, 5, 13, 15, 13, 15, 13, 15));
        assertBush(world, desert);
        assertTrue(world.isAirBlock(hills));
    }

    @Test
    public void acceptsNativeMangroveButNotTheUnrelatedCherryGrove() {
        TestWorld world = new TestWorld();
        ChunkPos chunk = new ChunkPos(1, 1);
        BlockPos mangrove = chunk.getBlock(0, 64, 0);
        BlockPos cherry = chunk.getBlock(1, 64, 1);
        world.setBlockState(mangrove.down(), Blocks.GRASS.getDefaultState());
        world.setBlockState(cherry.down(), Blocks.GRASS.getDefaultState());
        Biome mangroveBiome = namedBiome("mangrove_swamp");
        Biome cherryBiome = namedBiome("cherry_grove");
        world.biomes = pos -> pos.equals(mangrove) ? mangroveBiome : cherryBiome;
        GoldRoseGeneration.generate(world, chunk, new PlacementRandom(0, 0, 0, 1, 1, 1, 1, 1, 1));
        assertBush(world, mangrove);
        assertTrue(world.isAirBlock(cherry));
    }

    private static Biome namedBiome(String path) {
        return new Biome(new Biome.BiomeProperties(path)) {}.setRegistryName("farmers_future_delight", path);
    }

    @Test
    public void decorationHandlerPlacesHarvestableBushWithoutConsumingDecorationRandom() {
        TestWorld world = new TestWorld();
        int x = IntStream.range(0, 256)
                .filter(i -> GoldRoseGeneration.randomFor(world.getSeed(), new ChunkPos(i, 0)).nextFloat() < 0.125F)
                .findFirst().getAsInt();
        ChunkPos chunk = new ChunkPos(x, 0);
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) world.setBlockState(chunk.getBlock(dx, 63, dz), Blocks.GRASS.getDefaultState(), 2);
        }
        Random shared = new Random(17);
        GoldRoseContent.decorate(new DecorateBiomeEvent.Post(world, shared, chunk));
        assertEquals(new Random(17).nextLong(), shared.nextLong());
        int found = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                BlockPos pos = chunk.getBlock(dx, 64, dz);
                if (world.getBlockState(pos).getBlock() == block) {
                    assertBush(world, pos);
                    assertTrue(world.destroyBlock(pos, true));
                    assertSingleDrop(world, pos);
                    world.drops.clear();
                    ++found;
                }
            }
        }
        assertTrue(found >= 1 && found <= 4);
    }

    @Test
    public void legacyModelParsersResolveBothHalvesAndTheOriginalItemTexture() throws Exception {
        try (Reader reader = resource("blockstates/gold_rose_bush.json")) {
            ModelBlockDefinition states = ModelBlockDefinition.parseFromReader(reader, ROSE);
            for (Map.Entry<IBlockState, ModelResourceLocation> entry : new DefaultStateMapper().putStateModelLocations(block).entrySet()) {
                String suffix = entry.getKey().getValue(HALF) == LOWER ? "bottom" : "top";
                String path = "block/gold_rose_bush_" + suffix;
                assertEquals(new ResourceLocation("resourcefulbees", path),
                        states.getVariant(entry.getValue().getVariant()).getVariantList().get(0).getModelLocation());
                try (Reader model = resource("models/" + path + ".json")) {
                    ModelBlock flower = ModelBlock.deserialize(model);
                    assertEquals(new ResourceLocation("minecraft:block/cross"), flower.getParentLocation());
                    assertEquals("resourcefulbees:" + path, flower.resolveTextureName("cross"));
                }
            }
        }
        try (Reader reader = resource("models/item/gold_rose_bush.json")) {
            ModelBlock model = ModelBlock.deserialize(reader);
            assertEquals(new ResourceLocation("minecraft:item/generated"), model.getParentLocation());
            assertEquals("resourcefulbees:block/gold_rose_bush_top", model.resolveTextureName("layer0"));
        }
        Map<String, String> translations = new HashMap<>();
        try (InputStream lang = GoldRoseBushTest.class.getResourceAsStream("/assets/resourcefulbees/lang/en_us.lang")) {
            assertNotNull(lang);
            assertNull(FMLCommonHandler.instance().loadLanguage(translations, lang));
        }
        assertEquals("Golden Rose Bush", translations.get(item.getUnlocalizedName() + ".name"));
    }

    private static Reader resource(String path) {
        InputStream stream = GoldRoseBushTest.class.getResourceAsStream("/assets/resourcefulbees/" + path);
        assertNotNull(path, stream);
        return new InputStreamReader(stream, StandardCharsets.UTF_8);
    }

    private static void assertBush(TestWorld world, BlockPos pos) {
        assertSame(block.getDefaultState().withProperty(HALF, LOWER), world.getBlockState(pos));
        assertSame(block.getDefaultState().withProperty(HALF, UPPER), world.getBlockState(pos.up()));
    }

    private static void assertSingleDrop(TestWorld world, BlockPos pos) {
        assertEquals(1, world.drops.size());
        EntityItem drop = world.drops.get(0);
        assertEquals(pos, new BlockPos(drop.getPositionVector()));
        assertSame(item, drop.getItem().getItem());
        assertEquals(1, drop.getItem().getCount());
    }

    private static EnumActionResult place(TestWorld world, BlockPos pos) {
        EntityPlayer player = world.player(false);
        ItemStack stack = new ItemStack(item);
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        EnumActionResult result = item.onItemUse(player, world, pos.down(), EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1, 0.5F);
        assertEquals(result == EnumActionResult.SUCCESS, stack.isEmpty());
        return result;
    }

    private static TestWorld planted() {
        TestWorld world = new TestWorld();
        world.setBlockState(LOWER_POS.down(), Blocks.GRASS.getDefaultState());
        assertEquals(EnumActionResult.SUCCESS, place(world, LOWER_POS));
        return world;
    }

    private static final class PlacementRandom extends Random {
        final float chanceRoll;
        final int[] coordinates;
        int coordinatesRead;

        PlacementRandom(float chanceRoll, int... coordinates) {
            this.chanceRoll = chanceRoll;
            this.coordinates = coordinates;
        }

        @Override public float nextFloat() { return chanceRoll; }

        @Override public int nextInt(int bound) {
            assertEquals(16, bound);
            return coordinates[coordinatesRead++];
        }
    }

    /** Real World/Chunk block storage and neighbor updates without a game launch, lighting or entity tracking. */
    private static final class TestWorld extends World {
        final List<EntityItem> drops = new ArrayList<>();
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        Function<BlockPos, Biome> biomes = pos -> Biomes.PLAINS;

        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(15L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "gold-rose-test"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        EntityPlayer player(boolean creative) {
            EntityPlayer player = new EntityPlayer(this, new GameProfile(new UUID(0, 1), "Test")) {
                @Override public boolean isCreative() { return creative; }
                @Override public boolean isSpectator() { return false; }
            };
            player.capabilities.isCreativeMode = creative;
            return player;
        }

        @Override public Chunk getChunkFromChunkCoords(int x, int z) {
            return chunks.computeIfAbsent(new ChunkPos(x, z), pos -> new Chunk(this, pos.x, pos.z));
        }

        @Override public Biome getBiome(BlockPos pos) { return biomes.apply(pos); }
        @Override public boolean checkLight(BlockPos pos) { return true; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return chunks.containsKey(new ChunkPos(x, z)); }
        @Override public boolean spawnEntity(Entity entity) { return drops.add((EntityItem) entity); }
    }
}
