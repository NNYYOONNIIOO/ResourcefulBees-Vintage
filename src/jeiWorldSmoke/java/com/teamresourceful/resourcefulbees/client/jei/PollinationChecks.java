package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.gui.recipes.RecipeLayout;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFlower;
import net.minecraft.block.BlockBed;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

final class PollinationChecks {
    private static final EntityIngredient KITTEN = bee("kitten");
    private static final EntityIngredient ABBEE = bee("abbee");
    private static final EntityIngredient PIGMAN = bee("pigman");
    private static final EntityIngredient ZOMBEE = bee("zombee");
    private static final EntityIngredient DUNGEON = bee("dungeon");
    private static final EntityIngredient SLIMY = bee("slimy");
    private static final EntityIngredient QUARTZ = bee("nether_quartz");
    private static final List<EntityIngredient> SUBSTRATE_BEES = Arrays.asList(
            bee("red_mushroom"), bee("crimson_fungus"), bee("warped_fungus"));
    private static final EnumDyeColor PACK_DYE = EnumDyeColor.SILVER;

    private PollinationChecks() {}

    static IFocus<ItemStack> bedFocus(IRecipeRegistry recipes) {
        return recipes.createFocus(IFocus.Mode.INPUT, new ItemStack(Items.BED, 1, PACK_DYE.getMetadata()));
    }

    @SuppressWarnings("unchecked")
    static void verifyClient(IRecipeRegistry recipes, boolean defaults, @Nullable BlockFlower.EnumFlowerType quartzOverride) {
        IRecipeCategory<FlowersRecipe> category = (IRecipeCategory<FlowersRecipe>) recipes.getRecipeCategory(FlowersCategory.UID);
        for (EntityIngredient entity : Arrays.asList(KITTEN, ABBEE)) {
            List<ItemStack> items = itemsFor(recipes, category, entity);
            require(items.size() == (defaults ? 16 : 1) && items.stream().allMatch(s -> s.getItem() == Items.BED),
                    "Beds became barriers, wrong variants or stale entries for " + entity.id + ": " + items);
            Set<Integer> colors = items.stream().map(ItemStack::getMetadata).collect(Collectors.toSet());
            for (EnumDyeColor color : EnumDyeColor.values()) {
                boolean matches = defaults || color == PACK_DYE;
                require(matches == colors.contains(color.getMetadata())
                                && matches == hasUse(recipes, category, new ItemStack(Items.BED, 1, color.getMetadata()), entity),
                        "Bed loop and JEI uses disagreed for " + entity.id + " and " + color);
            }
            require(!hasUse(recipes, category, new ItemStack(Blocks.BARRIER), entity), "Bed recipe was still indexed as a barrier");
        }
        require(itemsFor(recipes, category, PIGMAN).get(0).getItem() == Items.NETHER_WART
                        && hasUse(recipes, category, new ItemStack(Items.NETHER_WART), PIGMAN), "Nether wart should be a real indexed item");
        require(itemsFor(recipes, category, DUNGEON).get(0).getItem() == Item.getItemFromBlock(Blocks.MOB_SPAWNER),
                "Spawner stopped using its inventory item");
        List<ItemStack> plants = itemsFor(recipes, category, ZOMBEE);
        Set<Item> expected = new HashSet<>(Arrays.asList(Item.getItemFromBlock(Blocks.BARRIER), future("sweet_berries"), future("glow_berries")));
        if (defaults) expected.addAll(Arrays.asList(Items.WHEAT_SEEDS, Items.BEETROOT_SEEDS, Items.CARROT, Items.POTATO,
                Items.MELON_SEEDS, Items.PUMPKIN_SEEDS, future("torchflower_seeds"), future("pitcher_pod")));
        else expected.add(Items.NETHER_WART);
        require(expected.equals(plants.stream().map(ItemStack::getItem).collect(Collectors.toSet()))
                        && expected.size() == plants.size() && plants.stream().filter(s -> s.getItem() == Item.getItemFromBlock(Blocks.BARRIER))
                        .allMatch(ItemStack::hasDisplayName), "Growables lost their exact item projections or named plant-segment fallback: " + plants);
        require(hasUse(recipes, category, new ItemStack(Items.WHEAT_SEEDS), ZOMBEE) == defaults
                        && hasUse(recipes, category, new ItemStack(Items.NETHER_WART), ZOMBEE) != defaults
                        && !hasUse(recipes, category, new ItemStack(Items.WHEAT), ZOMBEE), "Crops tag did not refresh the exact JEI usage index");
        List<ItemStack> mushrooms = itemsFor(recipes, category, SLIMY);
        Item red = Item.getItemFromBlock(Blocks.RED_MUSHROOM), brown = Item.getItemFromBlock(Blocks.BROWN_MUSHROOM);
        Set<Item> expectedMushrooms = new HashSet<>(defaults ? Arrays.asList(red, brown) : Collections.singletonList(red));
        require(mushrooms.size() == expectedMushrooms.size()
                        && expectedMushrooms.equals(mushrooms.stream().map(ItemStack::getItem).collect(Collectors.toSet()))
                        && mushrooms.stream().allMatch(s -> s.getMetadata() == 0),
                "Slimy Bee's displayed mushroom variants were not exact: " + mushrooms);
        require(hasUse(recipes, category, new ItemStack(red), SLIMY)
                        && hasUse(recipes, category, new ItemStack(brown), SLIMY) == defaults,
                "Slimy Bee's exact mushroom uses did not track tag replacement");
        for (Block wrong : Arrays.asList(Blocks.BROWN_MUSHROOM_BLOCK, Blocks.RED_MUSHROOM_BLOCK, Blocks.RED_FLOWER, Blocks.BARRIER)) {
            require(!hasUse(recipes, category, new ItemStack(wrong), SLIMY), "Unexpected Slimy Bee usage for " + wrong.getRegistryName());
        }
        EntityIngredient beeper = bee("beeper");
        ItemStack poppy = new ItemStack(Blocks.RED_FLOWER, 1, BlockFlower.EnumFlowerType.POPPY.getMeta());
        ItemStack cornflower = new ItemStack(future("cornflower"));
        require(hasUse(recipes, category, poppy, beeper) && hasUse(recipes, category, cornflower, beeper),
                "Beeper must keep the existing vanilla and FFD flower entries in JEI");
        verifyRestoredFlowerUses(recipes, category, defaults, quartzOverride);
        FMLLog.log.info("[pollination smoke] JEI {}: {} bed colors per bee, {} Zombee sources, {} Slimy Bee mushrooms, exact use lookup",
                defaults ? "defaults" : "replacement tags", defaults ? 16 : 1, plants.size(), mushrooms.size());
    }

    private static void verifyRestoredFlowerUses(IRecipeRegistry recipes, IRecipeCategory<FlowersRecipe> category,
                                                 boolean defaults, @Nullable BlockFlower.EnumFlowerType quartzOverride) {
        List<ItemStack> substrates = Arrays.asList(new ItemStack(Blocks.DIRT, 1, 2), new ItemStack(Blocks.MYCELIUM),
                new ItemStack(future("crimson_nylium")), new ItemStack(future("warped_nylium")));
        for (EntityIngredient bee : SUBSTRATE_BEES) {
            assertItemUses(recipes, category, bee, defaults ? substrates : substrates.subList(0, 1));
            for (ItemStack wrong : Arrays.asList(new ItemStack(Blocks.DIRT), new ItemStack(Blocks.DIRT, 1, 1),
                    new ItemStack(Blocks.RED_MUSHROOM), new ItemStack(Blocks.NETHERRACK))) {
                require(!hasUse(recipes, category, wrong, bee), "Wrong mushroom substrate (including metadata) for " + bee.id + ": " + wrong);
            }
            require(hasUse(recipes, category, new ItemStack(Blocks.MYCELIUM), bee) == defaults,
                    "Mycelium use must track the world tag replacement for " + bee.id);
        }
        List<ItemStack> quartz = new ArrayList<>();
        if (defaults) quartz.add(new ItemStack(Blocks.QUARTZ_BLOCK));
        if (quartzOverride != null) quartz.add(new ItemStack(Blocks.RED_FLOWER, 1, quartzOverride.getMeta()));
        assertItemUses(recipes, category, QUARTZ, quartz);
        for (ItemStack wrong : Arrays.asList(new ItemStack(Blocks.QUARTZ_ORE), new ItemStack(Items.QUARTZ),
                new ItemStack(Blocks.QUARTZ_BLOCK, 1, 1), new ItemStack(Blocks.QUARTZ_BLOCK, 1, 2))) {
            require(!hasUse(recipes, category, wrong, QUARTZ), "Not a quartz storage flower: " + wrong);
        }
        require(hasUse(recipes, category, new ItemStack(Blocks.QUARTZ_BLOCK), QUARTZ) == defaults,
                "Quartz block use must track the world tag replacement");
        for (BlockFlower.EnumFlowerType variant : Arrays.asList(BlockFlower.EnumFlowerType.POPPY, BlockFlower.EnumFlowerType.BLUE_ORCHID)) {
            require(hasUse(recipes, category, new ItemStack(Blocks.RED_FLOWER, 1, variant.getMeta()), QUARTZ) == (variant == quartzOverride),
                    "Stale or missing quartz override: " + variant);
        }
        FMLLog.log.info("[pollination smoke] restored source uses: {} substrates / {} quartz sources ({})",
                defaults ? 4 : 1, quartz.size(), quartzOverride == null ? "disconnected" : defaults ? "login" : "reload");
    }

    private static void assertItemUses(IRecipeRegistry recipes, IRecipeCategory<FlowersRecipe> category,
                                       EntityIngredient bee, List<ItemStack> expected) {
        List<ItemStack> actual = itemsFor(recipes, category, bee);
        require(actual.size() == expected.size(), "Wrong flower item count for " + bee.id + ": " + actual);
        for (ItemStack stack : expected) {
            require(actual.stream().anyMatch(item -> ItemStack.areItemsEqual(item, stack)) && hasUse(recipes, category, stack, bee),
                    "Missing exact flower or reverse use for " + bee.id + ": " + stack);
        }
    }

    static boolean isBedPage(RecipeLayout layout) {
        if (!FlowersCategory.UID.equals(layout.getRecipeCategory().getUid())) return false;
        EntityIngredient preview = layout.getIngredientsGroup(JEICompat.ENTITY).getGuiIngredients().get(0).getDisplayedIngredient();
        ItemStack bed = layout.getItemStacks().getGuiIngredients().get(0).getDisplayedIngredient();
        return (KITTEN.equals(preview) || ABBEE.equals(preview)) && bed.getItem() == Items.BED && bed.getMetadata() == PACK_DYE.getMetadata();
    }

    static void verifyServer(WorldServer world, BlockPos center, boolean defaults) {
        List<BlockPos> placed = new ArrayList<>();
        try {
            BlockPos gray = center.add(0, 1, 5), red = gray.south(2), wool = gray.south(4), wheat = gray.south(6), wart = wheat.east();
            bed(world, placed, gray, PACK_DYE);
            bed(world, placed, red, EnumDyeColor.RED);
            place(world, placed, wool, Blocks.WOOL.getDefaultState());
            place(world, placed, wheat, Blocks.WHEAT.getDefaultState());
            place(world, placed, wart, Blocks.NETHER_WART.getDefaultState());
            for (EntityIngredient entity : Arrays.asList(KITTEN, ABBEE)) {
                require(matches(entity, world, gray) && matches(entity, world, gray.east())
                                && matches(entity, world, red) == defaults && matches(entity, world, red.east()) == defaults
                                && !matches(entity, world, wool), "Server bed tag did not match the correct dyes and both bed halves for " + entity.id);
            }
            require(matches(ZOMBEE, world, wheat) == defaults && matches(ZOMBEE, world, wart) != defaults
                            && matches(PIGMAN, world, wart), "Server did not apply nested crop tag replacement");
            verifyServerMushrooms(world, placed, gray.east(3), defaults);
            verifyServerRestoredFlowers(world, placed, gray.east(6), defaults);
            FMLLog.log.info("[pollination smoke] server {}: bed tile colors, both halves, nested crop tag and {} Slimy Bee mushrooms",
                    defaults ? "defaults" : "reloaded", defaults ? 2 : 1);
        } finally {
            for (BlockPos pos : placed) world.setBlockState(pos, Blocks.AIR.getDefaultState(), 2);
        }
    }

    private static void verifyServerMushrooms(WorldServer world, List<BlockPos> placed, BlockPos start, boolean defaults) {
        EntityResourcefulBee slimy = (EntityResourcefulBee) EntityList.createEntityByIDFromName(SLIMY.id, world);
        require(slimy != null, "Slimy Bee must be registered");
        List<Block> cases = Arrays.asList(Blocks.RED_MUSHROOM, Blocks.BROWN_MUSHROOM,
                Blocks.RED_MUSHROOM_BLOCK, Blocks.BROWN_MUSHROOM_BLOCK, Blocks.RED_FLOWER);
        for (int i = 0; i < cases.size(); i++) {
            Block block = cases.get(i);
            BlockPos pos = start.south(i);
            place(world, placed, pos, block.getDefaultState());
            require(slimy.isFlower(pos) == (i == 0 || (i == 1 && defaults)),
                    "Slimy Bee's server flower predicate was wrong for " + block.getRegistryName());
        }
    }

    private static void verifyServerRestoredFlowers(WorldServer world, List<BlockPos> placed, BlockPos start, boolean defaults) {
        List<IBlockState> substrates = Arrays.asList(Blocks.DIRT.getStateFromMeta(2), Blocks.MYCELIUM.getDefaultState(),
                futureBlock("crimson_nylium").getDefaultState(), futureBlock("warped_nylium").getDefaultState(), Blocks.DIRT.getDefaultState());
        for (int i = 0; i < substrates.size(); i++) {
            BlockPos pos = start.south(i);
            place(world, placed, pos, substrates.get(i));
            for (EntityIngredient bee : SUBSTRATE_BEES) {
                require(matches(bee, world, pos) == (i == 0 || (defaults && i < 4)),
                        "Wrong server substrate match for " + bee.id + ": " + substrates.get(i));
            }
        }
        place(world, placed, start.east(), Blocks.QUARTZ_BLOCK.getDefaultState());
        place(world, placed, start.east().south(), Blocks.QUARTZ_BLOCK.getStateFromMeta(2));
        place(world, placed, start.east().south(2), Blocks.QUARTZ_ORE.getDefaultState());
        require(matches(QUARTZ, world, start.east()) == defaults && !matches(QUARTZ, world, start.east().south())
                && !matches(QUARTZ, world, start.east().south(2)), "Wrong server quartz tag predicate");
    }

    private static void bed(WorldServer world, List<BlockPos> placed, BlockPos foot, EnumDyeColor color) {
        IBlockState state = Blocks.BED.getDefaultState().withProperty(BlockBed.FACING, EnumFacing.EAST);
        place(world, placed, foot, state.withProperty(BlockBed.PART, BlockBed.EnumPartType.FOOT));
        place(world, placed, foot.east(), state.withProperty(BlockBed.PART, BlockBed.EnumPartType.HEAD));
        ((TileEntityBed) world.getTileEntity(foot)).setColor(color);
        ((TileEntityBed) world.getTileEntity(foot.east())).setColor(color);
    }

    private static void place(WorldServer world, List<BlockPos> placed, BlockPos pos, IBlockState state) {
        require(world.isBlockLoaded(pos) && world.isAirBlock(pos) && world.setBlockState(pos, state, 2), "Cannot place test block at " + pos);
        placed.add(pos);
    }

    private static boolean matches(EntityIngredient entity, WorldServer world, BlockPos pos) {
        return LegacyBeeIngredients.isFlower(BeeContent.definition(entity.id).flowers(), world, pos);
    }

    private static List<ItemStack> itemsFor(IRecipeRegistry recipes, IRecipeCategory<FlowersRecipe> category, EntityIngredient bee) {
        List<FlowersRecipe> rows = recipes.getRecipeWrappers(category, recipes.createFocus(IFocus.Mode.INPUT, bee));
        require(rows.size() == 1, "Expected a single item flower recipe for " + bee.id + ": " + rows.size());
        return slots(rows.get(0)).getInputs(VanillaTypes.ITEM).get(0);
    }

    private static boolean hasUse(IRecipeRegistry recipes, IRecipeCategory<FlowersRecipe> category, ItemStack query, EntityIngredient bee) {
        return recipes.getRecipeWrappers(category, recipes.createFocus(IFocus.Mode.INPUT, query)).stream()
                .map(PollinationChecks::slots).anyMatch(row -> row.getInputs(JEICompat.ENTITY).get(0).contains(bee));
    }

    private static WorldJeiRecipes.Slots slots(FlowersRecipe recipe) {
        WorldJeiRecipes.Slots slots = new WorldJeiRecipes.Slots();
        recipe.getIngredients(slots);
        return slots;
    }

    private static EntityIngredient bee(String name) { return new EntityIngredient(PortContent.id(name + "_bee")); }

    private static Block futureBlock(String name) {
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
        require(block != null && block != Blocks.AIR, "Missing FFD block: " + name);
        return block;
    }

    private static Item future(String name) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
        require(item != null && item != Items.AIR, "Missing FFD item: " + name);
        return item;
    }

    private static void require(boolean valid, String problem) {
        if (!valid) throw new AssertionError(problem);
    }
}
