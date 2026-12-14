package com.teamresourceful.resourcefulbees.advancement;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.goldrose.GoldRoseContent;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyGlassContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.ShelfContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.registry.WaxedToolContent;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementList;
import net.minecraft.advancements.AdvancementManager;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.advancements.critereon.RecipeUnlockedTrigger;
import net.minecraft.block.Block;
import net.minecraft.client.gui.advancements.GuiAdvancementTab;
import net.minecraft.client.gui.advancements.GuiScreenAdvancements;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fml.common.LoadController;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.registries.ForgeRegistry;
import net.minecraftforge.registries.GameData;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.teamresourceful.resourcefulbees.advancement.LegacyAdvancementChecks.prepareItemTags;
import static com.teamresourceful.resourcefulbees.advancement.LegacyAdvancementChecks.publishItemTags;
import static com.teamresourceful.resourcefulbees.advancement.LegacyAdvancementChecks.replaceTag;
import static org.junit.Assert.*;

public final class LegacyRecipeBookChecks {
    private static final ResourceLocation ROOT = new ResourceLocation("minecraft:recipes/root");
    private static final ResourceLocation VANILLA_WAX = new ResourceLocation("minecraft:wax");
    private static final ResourceLocation WAX_UNLOCK = PortContent.id("recipes/upstream_minecraft/misc/wax");
    private static final ResourceLocation COPPER_RECIPE = new ResourceLocation("minecraft:waxed_copper_block_from_honeycomb");
    private static final ResourceLocation COPPER_UNLOCK = PortContent.id("recipes/upstream_minecraft/building_blocks/waxed_copper_block_from_honeycomb");
    private static final String HAS_RECIPE = "has_the_recipe";
    private static final String FFD = "farmers_future_delight:";
    private static final Map<String, Integer> R93_TAG_SIZES = ImmutableMap.<String, Integer>builder()
            .put("#c:buckets/honey", 2).put("#c:glass_panes/colorless", 1).put("#c:honey_blocks", 2)
            .put("#c:honeycombs", 18).put("#c:obsidians", 2).put("#c:storage_blocks/honeycombs", 18)
            .put("#minecraft:planks", 11).build();
    private static Map<ResourceLocation, Unlock> upstream;
    private static Set<ResourceLocation> registered;
    private static AdvancementList loaded;
    private static RecipeItemTags bundledTags;

    public static void loadRegisteredRecipes() throws Exception {
        BundledDefaults defaults = LegacyAdvancementChecks.registerBaseContent(false);
        upstream = readUpstream();
        // The actual 1.12 vanilla registry cannot satisfy the 26.3 recipe IDs.
        assertTrue(unlockBuilders().isEmpty());

        // Register the real pinned FFD items used by these recipes and advancement tags.
        ForgeRegistries.ITEMS.registerAll(FFDItems.CAMPFIRE, FFDItems.CRIMSON_NYLIUM, FFDItems.WARPED_NYLIUM,
                FFDItems.CRIMSON_PLANKS, FFDItems.WARPED_PLANKS, FFDItems.MANGROVE_PLANKS, FFDItems.BAMBOO_PLANKS,
                FFDItems.CHERRY_PLANKS, FFDItems.CRYING_OBSIDIAN, FFDItems.HONEY_BLOCK, FFDItems.HONEY_BOTTLE,
                FFDItems.HONEYCOMB, FFDItems.HONEYCOMB_BLOCK, FFDItems.STRIPPED_LOG_ITEMS[0]);
        RegistryEvent.Register<Block> blocks = new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS);
        RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
        BeeLocatorItem.register(items);
        HoneyContent.load(defaults);
        HoneyContent.registerBlocks(blocks);
        HoneyContent.registerItems(items);
        CentrifugeContent.registerBlocks(blocks);
        CentrifugeContent.registerItems(items);
        SolidificationContent.registerBlock(blocks);
        SolidificationContent.registerItem(items);
        FlowHiveContent.blocks(blocks);
        FlowHiveContent.items(items);
        BreederContent.blocks(blocks);
        BreederContent.items(items);
        HoneyGlassContent.blocks(blocks);
        HoneyGlassContent.items(items);
        GoldRoseContent.registerBlock(blocks);
        GoldRoseContent.registerItem(items);
        ShelfContent.blocks(blocks);
        ShelfContent.items(items);
        ColonyContent.blocks(blocks);
        ColonyContent.items(items);
        BeepediaContent.register(items);
        BeekeeperContent.items(items);
        WaxedToolContent.register(items);
        OreDictionary.registerOre("logWood", new ItemStack(Blocks.LOG, 1, OreDictionary.WILDCARD_VALUE));
        loadPortRecipeJson();
        bundledTags = resolveWaxTag(null);
        publishItemTags(bundledTags);

        registered = new HashSet<>(ForgeRegistries.RECIPES.getKeys());
        registered.removeIf(id -> CraftingManager.getRecipe(id).isDynamic());
        loaded = assemble(unlockBuilders());
    }

    private static void loadPortRecipeJson() throws Exception {
        ModContainer mod = LegacyAdvancementChecks.testMod();
        CraftingHelper.init();
        CraftingHelper.loadFactories(mod, "assets/resourcefulbees/recipes", CraftingHelper.INGREDIENTS,
                CraftingHelper.RECIPES, CraftingHelper.CONDITIONS);
        // The per-mod Forge loader sets the active namespace; give it an otherwise empty controller.
        Loader loader = Loader.instance();
        Field controller = Loader.class.getDeclaredField("modController");
        controller.setAccessible(true);
        Object previous = controller.get(loader);
        controller.set(loader, new LoadController(loader));
        try {
            Method load = CraftingHelper.class.getDeclaredMethod("loadRecipes", ModContainer.class);
            load.setAccessible(true);
            assertTrue("Forge reported a recipe load error", (Boolean) load.invoke(null, mod));
        } finally {
            controller.set(loader, previous);
        }
    }

    private static Map<ResourceLocation, Unlock> readUpstream() throws Exception {
        Map<ResourceLocation, Unlock> result = new HashMap<>();
        for (String namespace : Arrays.asList("resourcefulbees", "minecraft")) {
            Path root = Paths.get("upstream/26.3/generated/data", namespace, "advancement/recipes");
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.filter(p -> p.toString().endsWith(".json")).collect(Collectors.toList())) {
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    String prefix = "minecraft".equals(namespace) ? "recipes/upstream_minecraft/" : "recipes/";
                    ResourceLocation id = PortContent.id(prefix + relative.substring(0, relative.length() - 5));
                    try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                        JsonObject json = new JsonParser().parse(reader).getAsJsonObject();
                        ResourceLocation recipe = new ResourceLocation(json.getAsJsonObject("rewards")
                                .getAsJsonArray("recipes").get(0).getAsString());
                        JsonArray orGroup = json.getAsJsonArray("requirements").get(0).getAsJsonArray();
                        assertEquals(namespace, recipe.getResourceDomain());
                        String[] criteria = {orGroup.get(0).getAsString(), orGroup.get(1).getAsString()};
                        String inventoryKey = HAS_RECIPE.equals(criteria[0]) ? criteria[1] : criteria[0];
                        String selector = json.getAsJsonObject("criteria").getAsJsonObject(inventoryKey)
                                .getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject()
                                .get("items").getAsString();
                        assertNull(path.toString(), result.put(id, new Unlock(recipe, criteria, inventoryKey, selector)));
                    }
                }
            }
        }
        return result;
    }

    public static void onlyLoadsEligibleRecipeIdsFromBothUpstreamNamespaces() throws Exception {
        assertEquals(116, upstream.size());
        assertEquals(53, upstream.values().stream().filter(unlock ->
                "resourcefulbees".equals(unlock.sourceRecipe.getResourceDomain())).count());
        assertEquals(63, upstream.values().stream().filter(unlock ->
                "minecraft".equals(unlock.sourceRecipe.getResourceDomain())).count());
        Set<ResourceLocation> active = upstream.entrySet().stream().filter(entry -> registered.contains(entry.getValue().recipe))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        assertTrue("The 53 original mod recipe IDs and the three renamed recipes are book-eligible", active.size() >= 56);
        assertEquals(active, recipeEntries(loaded));
        verifyLoadedBindings(loaded);
        System.out.println("Hidden recipe-book unlocks: " + active.size() + " registered, "
                + (upstream.size() - active.size()) + " waiting (" + upstream.size() + " definitions)");
    }

    public static void waitsForExactIdsAndResolvesEveryDeferredDefinition() throws Exception {
        IRecipe portWax = CraftingManager.getRecipe(PortContent.id("wax"));
        assertNotNull(portWax);
        if (!registered.contains(COPPER_RECIPE)) assertNull(loaded.getAdvancement(COPPER_UNLOCK));
        ResourceLocation alias = PortContent.id("test/hidden_unlock_alias");
        Method addAlias = ForgeRegistry.class.getDeclaredMethod("addAlias", ResourceLocation.class, ResourceLocation.class);
        addAlias.setAccessible(true);
        addAlias.invoke(ForgeRegistries.RECIPES, alias, portWax.getRegistryName());
        assertSame(portWax, CraftingManager.getRecipe(alias));
        assertFalse("An alias is not the requested registry entry", recipeExists(alias));

        ResourceLocation dynamic = PortContent.id("test/hidden_unlock_dynamic");
        registerRecipeFixture(dynamic, true);
        assertFalse("A dynamic recipe has no book entry", recipeExists(dynamic));

        // Supply only the missing exact IDs, without installing any new source items. These
        // recipes are test fixtures; this checks future activation, not recipe gameplay parity.
        for (Unlock unlock : upstream.values()) {
            if (!registered.contains(unlock.recipe)) registerRecipeFixture(unlock.recipe, false);
        }
        // A third party registering the old name must not retarget the port's wax entry.
        if (!registered.contains(VANILLA_WAX)) registerRecipeFixture(VANILLA_WAX, false);
        AdvancementList all = assemble(unlockBuilders());
        assertEquals(upstream.keySet(), recipeEntries(all));
        verifyLoadedBindings(all);
        assertTrue(recipeTrigger(all.getAdvancement(WAX_UNLOCK)).test(portWax));
        assertFalse(recipeTrigger(all.getAdvancement(WAX_UNLOCK)).test(CraftingManager.getRecipe(VANILLA_WAX)));
        // Even after the exact recipe appears, a missing flattened copper item is not a wildcard.
        assertFalse(inventoryMatches(all.getAdvancement(COPPER_UNLOCK), "has_copper_block", new ItemStack(Blocks.IRON_BLOCK)));
    }

    private static boolean recipeExists(ResourceLocation id) {
        JsonObject json = new JsonObject();
        json.addProperty("recipe", id.toString());
        return new RecipeBookRecipeExists().parse(new JsonContext("resourcefulbees"), json).getAsBoolean();
    }

    private static void registerRecipeFixture(ResourceLocation id, boolean dynamic) {
        IRecipe recipe = new ShapelessRecipes("", new ItemStack(Items.STICK),
                NonNullList.from(Ingredient.EMPTY, Ingredient.fromItem(Items.STICK))) {
            @Override public boolean isDynamic() { return dynamic; }
        };
        ForgeRegistries.RECIPES.register(recipe.setRegistryName(id));
    }

    public static void inventoryOrRecipeUnlockCompletesTheEntry() {
        Advancement box = entry("tools/bee_box");
        AdvancementProgress fromInventory = progress(box);
        if (inventoryMatches(box, "has_iron", new ItemStack(Items.GOLD_INGOT))) fromInventory.grantCriterion("has_iron");
        assertFalse(fromInventory.isDone());
        if (inventoryMatches(box, "has_iron", new ItemStack(Items.IRON_INGOT))) fromInventory.grantCriterion("has_iron");
        assertTrue(fromInventory.isDone());
        assertFalse(fromInventory.getCriterionProgress(HAS_RECIPE).isObtained());
        AdvancementProgress fromRecipe = progress(box);
        if (recipeTrigger(box).test(CraftingManager.getRecipe(PortContent.id("bee_jar")))) fromRecipe.grantCriterion(HAS_RECIPE);
        assertFalse(fromRecipe.isDone());
        if (recipeTrigger(box).test(CraftingManager.getRecipe(PortContent.id("bee_box")))) fromRecipe.grantCriterion(HAS_RECIPE);
        assertTrue(fromRecipe.isDone());
        assertFalse(fromRecipe.getCriterionProgress("has_iron").isObtained());
    }

    public static void waxBlockUnpacksThroughEitherCriterion() {
        checkBothUnlockArms("upstream_minecraft/misc/wax", "has_wax_block", stack("resourcefulbees:wax_block"),
                stack("resourcefulbees:wax"), "wax", "wax_block");
    }

    public static void waxPacksThroughEitherCriterion() {
        checkBothUnlockArms("upstream_minecraft/building_blocks/wax_block", "has_wax", stack("resourcefulbees:wax"),
                stack(FFD + "honeycomb"), "wax_block", "wax");
    }

    public static void honeyBucketUnbottlesThroughEitherCriterion() {
        checkBothUnlockArms("upstream_minecraft/misc/honey_bottle", "has_honey_bucket", stack("resourcefulbees:honey_bucket"),
                stack("resourcefulbees:rainbow_honey_bucket"), "honey_bucket_to_bottles", "honey_bucket");
    }

    private static void checkBothUnlockArms(String path, String inventoryCriterion, ItemStack ingredient,
                                            ItemStack wrongIngredient, String recipeId, String wrongRecipeId) {
        Advancement unlock = entry(path);
        AdvancementProgress fromInventory = progress(unlock);
        assertFalse(path, inventoryMatches(unlock, inventoryCriterion, wrongIngredient));
        assertTrue(path, inventoryMatches(unlock, inventoryCriterion, ingredient));
        assertFalse(path, fromInventory.isDone());
        assertTrue(path, fromInventory.grantCriterion(inventoryCriterion));
        assertTrue(path, fromInventory.isDone());
        assertFalse(path, fromInventory.getCriterionProgress(HAS_RECIPE).isObtained());

        IRecipe recipe = CraftingManager.getRecipe(PortContent.id(recipeId));
        IRecipe wrongRecipe = CraftingManager.getRecipe(PortContent.id(wrongRecipeId));
        assertNotNull(recipeId, recipe);
        assertNotNull(wrongRecipeId, wrongRecipe);
        AdvancementProgress fromRecipe = progress(unlock);
        assertFalse(path, recipeTrigger(unlock).test(wrongRecipe));
        assertTrue(path, recipeTrigger(unlock).test(recipe));
        assertFalse(path, fromRecipe.isDone());
        assertTrue(path, fromRecipe.grantCriterion(HAS_RECIPE));
        assertTrue(path, fromRecipe.isDone());
        assertFalse(path, fromRecipe.getCriterionProgress(inventoryCriterion).isObtained());
    }

    public static void adaptsTagsAndBackportsWithoutBroadeningThemToCraftingOres() {
        matches("tools/bee_jar", "has_glass_panes", new ItemStack(Blocks.GLASS_PANE), new ItemStack(Blocks.STAINED_GLASS_PANE));
        matches("building_blocks/waxed_planks", "has_wax", stack("resourcefulbees:wax"), stack(FFD + "honeycomb"));
        assertTrue(registered.contains(BeeLocatorItem.ID));
        assertNotNull(CraftingManager.getRecipe(PortContent.id("crafting/bee_locator")));
        matches("misc/bee_locator", "has_end_rod", new ItemStack(Blocks.END_ROD), new ItemStack(Items.COMPASS));
        matches("misc/honey_pot", "has_honeycomb", stack(FFD + "honeycomb"), stack(FFD + "honeycomb_block"));
        matches("misc/honey_pot", "has_honeycomb", stack("resourcefulbees:coal_honeycomb"), stack("resourcefulbees:wax"));
        matches("misc/apiary/1", "has_honeycomb_block", stack(FFD + "honeycomb_block"), stack(FFD + "honeycomb"));
        matches("misc/apiary/1", "has_honeycomb_block", stack("resourcefulbees:coal_honeycomb_block"),
                stack("resourcefulbees:coal_honeycomb"));
        matches("misc/honey_bucket", "has_honey_bottle", stack(FFD + "honey_bottle"), new ItemStack(Items.GLASS_BOTTLE));
        matches("building_blocks/honey_glass", "has_honey_block", stack(FFD + "honey_block"), new ItemStack(Blocks.SLIME_BLOCK));
        matches("building_blocks/honey_glass", "has_honey_block", stack("resourcefulbees:rainbow_honey_block"),
                stack(FFD + "honeycomb_block"));
        for (String id : Arrays.asList("honey_glass_player", "honey_glass_inverse")) {
            matches("building_blocks/" + id, "has_honey_glass", stack("resourcefulbees:honey_glass"),
                    stack("resourcefulbees:honey_glass_player"));
        }
        matches("misc/honey_generator", "has_honey_bucket", stack("resourcefulbees:honey_bucket"), new ItemStack(Items.BUCKET));
        matches("misc/honey_generator", "has_honey_bucket", stack("resourcefulbees:rainbow_honey_bucket"),
                stack("resourcefulbees:rainbow_honey_bottle"));
        matches("misc/nest/oak/1", "has_waxed_planks", stack("resourcefulbees:waxed_planks"), new ItemStack(Blocks.PLANKS));
        matches("misc/ender_beecon", "has_obsidian", new ItemStack(Blocks.OBSIDIAN), new ItemStack(Blocks.PURPUR_BLOCK));
        assertTrue(inventoryMatches(entry("misc/ender_beecon"), "has_obsidian", stack(FFD + "crying_obsidian")));
        Advancement upgrade = entry("misc/t2_nest_upgrade");
        for (int meta = 0; meta < 6; meta++) {
            assertTrue(inventoryMatches(upgrade, "has_planks", new ItemStack(Blocks.PLANKS, 1, meta)));
        }
        for (String wood : Arrays.asList("crimson", "warped", "mangrove", "bamboo", "cherry")) {
            assertTrue(wood, inventoryMatches(upgrade, "has_planks", stack(FFD + wood + "_planks")));
        }
        assertFalse(inventoryMatches(upgrade, "has_planks", stack("resourcefulbees:waxed_planks")));
        assertFalse(inventoryMatches(upgrade, "has_planks", new ItemStack(Blocks.PLANKS, 1, 6)));
    }

    public static void taggedUnlocksFollowReplacementEmptyAndRestore() throws Exception {
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        ItemStack coal = new ItemStack(Items.COAL, 1, 0);
        int tested = 0;
        try {
            for (Map.Entry<String, Integer> family : R93_TAG_SIZES.entrySet()) {
                String selector = family.getKey();
                String[] key = selector.substring(1).split(":", 2);
                // The legacy one-argument ResourceLocation would rewrite namespace "c".
                ResourceLocation tag = new ResourceLocation(key[0], key[1]);
                List<ItemStack> defaults = bundledTags.displayStacks(tag);
                assertEquals(selector, family.getValue().intValue(), defaults.size());
                List<ResourceLocation> affected = upstream.entrySet().stream()
                        .filter(e -> selector.equals(e.getValue().inventorySelector))
                        .map(Map.Entry::getKey).sorted().collect(Collectors.toList());
                assertFalse(selector, affected.isEmpty());
                tested += affected.size();
                checkTagUnlocks(affected, defaults, charcoal, coal, true, false);

                Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new HashMap<>();
                replaceTag(layers, tag, "minecraft:charcoal");
                publishItemTags(prepareItemTags(layers));
                checkTagUnlocks(affected, defaults, charcoal, coal, false, true);

                replaceTag(layers, tag);
                publishItemTags(prepareItemTags(layers));
                checkTagUnlocks(affected, defaults, charcoal, coal, false, false);
                for (ResourceLocation id : affected) {
                    Unlock expected = upstream.get(id);
                    Advancement unlock = loaded.getAdvancement(id);
                    assertTrue(id.toString(), recipeTrigger(unlock).test(CraftingManager.getRecipe(expected.recipe)));
                    assertFalse(id.toString(), recipeTrigger(unlock).test(CraftingManager.getRecipe(PortContent.id("wax"))));
                    AdvancementProgress fromRecipe = progress(unlock);
                    assertTrue(fromRecipe.grantCriterion(HAS_RECIPE));
                    assertTrue(id.toString(), fromRecipe.isDone());
                    assertFalse(fromRecipe.getCriterionProgress(expected.inventoryKey).isObtained());
                }
                // The same-named honey-bottle unlock criterion names the ordinary bucket, not its tag.
                matches("upstream_minecraft/misc/honey_bottle", "has_honey_bucket", stack("resourcefulbees:honey_bucket"), charcoal);

                publishItemTags(prepareItemTags(Collections.emptyMap()));
                checkTagUnlocks(affected, defaults, charcoal, coal, true, false);
            }
            assertEquals(13, tested);
        } finally {
            publishItemTags(bundledTags);
        }
    }

    private static void checkTagUnlocks(List<ResourceLocation> ids, List<ItemStack> defaults, ItemStack charcoal,
                                        ItemStack coal, boolean defaultsMatch, boolean charcoalMatches) {
        for (ResourceLocation id : ids) {
            Advancement unlock = loaded.getAdvancement(id);
            assertNotNull(id.toString(), unlock);
            String criterion = upstream.get(id).inventoryKey;
            for (ItemStack stack : defaults) {
                assertEquals(id + " / " + stack, defaultsMatch, inventoryMatches(unlock, criterion, stack));
            }
            assertEquals(id + " charcoal", charcoalMatches, inventoryMatches(unlock, criterion, charcoal));
            assertFalse(id + " coal is not charcoal", inventoryMatches(unlock, criterion, coal));
            assertFalse(id + " empty", inventoryMatches(unlock, criterion, ItemStack.EMPTY));
        }
    }

    public static void obsidianChildReplacementsStayLive() throws Exception {
        String path = "misc/ender_beecon", criterion = "has_obsidian";
        ResourceLocation crying = new ResourceLocation("c", "obsidians/crying");
        ResourceLocation normal = new ResourceLocation("c", "obsidians/normal");
        ItemStack obsidian = new ItemStack(Blocks.OBSIDIAN);
        ItemStack ffd = new ItemStack(FFDItems.CRYING_OBSIDIAN);
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new HashMap<>();
        try {
            replaceTag(layers, crying, "minecraft:charcoal");
            publishItemTags(prepareItemTags(layers));
            matches(path, criterion, charcoal, ffd);
            assertTrue(inventoryMatches(entry(path), criterion, obsidian));

            replaceTag(layers, normal);
            replaceTag(layers, crying, "minecraft:crying_obsidian");
            publishItemTags(prepareItemTags(layers));
            matches(path, criterion, ffd, obsidian);
            assertFalse(inventoryMatches(entry(path), criterion, charcoal));
        } finally {
            publishItemTags(bundledTags);
        }
    }

    public static void waxUnlocksFollowAPublishedTagReplacement() throws Exception {
        verifyWaxTagOverride(true);
    }

    public static void waxUnlocksHonorAnExplicitlyEmptyTag() throws Exception {
        verifyWaxTagOverride(false);
    }

    private static void verifyWaxTagOverride(boolean charcoalMatches) throws Exception {
        List<ResourceLocation> affected = upstream.entrySet().stream().filter(e -> "#c:wax".equals(e.getValue().inventorySelector))
                .map(Map.Entry::getKey).sorted().collect(Collectors.toList());
        assertEquals("The fixed upstream wax family", 13, affected.size());
        ItemStack wax = stack("resourcefulbees:wax");
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        ItemStack coal = new ItemStack(Items.COAL, 1, 0);
        ItemStack honeycomb = stack(FFD + "honeycomb");
        ItemStack wrongNamespace = new ItemStack(Items.STICK);
        for (ResourceLocation id : affected) {
            Advancement unlock = loaded.getAdvancement(id);
            assertNotNull(id.toString(), unlock);
            assertTrue(id.toString(), inventoryMatches(unlock, "has_wax", wax));
            assertFalse(id.toString(), inventoryMatches(unlock, "has_wax", charcoal));
            assertFalse(id + " minecraft:wax is not c:wax", inventoryMatches(unlock, "has_wax", wrongNamespace));
        }

        // Run the actual tag projection and publication with an in-memory world layer. The
        // same Forge-loaded criteria must consult the accepted snapshot, not cache on parse.
        RecipeItemTags candidate = resolveWaxTag(charcoalMatches);
        publishItemTags(candidate);
        try {
            for (ResourceLocation id : affected) {
                Advancement unlock = loaded.getAdvancement(id);
                assertEquals(id + " charcoal", charcoalMatches, inventoryMatches(unlock, "has_wax", charcoal));
                assertFalse(id + " original wax", inventoryMatches(unlock, "has_wax", wax));
                assertFalse(id + " coal is not charcoal", inventoryMatches(unlock, "has_wax", coal));
                assertFalse(id + " FFD honeycomb", inventoryMatches(unlock, "has_wax", honeycomb));
                assertFalse(id + " minecraft:wax is not c:wax", inventoryMatches(unlock, "has_wax", wrongNamespace));
            }
            // The criterion with the same name for packing wax blocks names an exact item, not the tag.
            matches("upstream_minecraft/building_blocks/wax_block", "has_wax", wax, charcoal);
        } finally {
            publishItemTags(bundledTags);
        }
    }

    private static RecipeItemTags resolveWaxTag(Boolean charcoalMatches) throws Exception {
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> tags = new HashMap<>();
        if (charcoalMatches != null) replaceTag(tags, new ResourceLocation("c", "wax"),
                charcoalMatches ? new String[]{"minecraft:charcoal"} : new String[0]);
        // Keep the #minecraft:wax decoy from the R68 single-character-namespace regression.
        replaceTag(tags, VANILLA_WAX, "minecraft:stick");
        return prepareItemTags(tags);
    }

    public static void showsNoAdvancementTabOrWidget() {
        Advancement root = loaded.getAdvancement(ROOT);
        assertEquals(ROOT, loaded.getRoots().iterator().next().getId());
        assertNull(root.getDisplay());
        // Exercise the real client screen's listener without creating a Minecraft client or window.
        GuiScreenAdvancements screen = new GuiScreenAdvancements(null);
        assertNull(GuiAdvancementTab.create(null, screen, 0, root));
        loaded.setListener(screen);
        try {
            for (Advancement advancement : loaded.getAdvancements()) {
                assertNull(advancement.getId().toString(), advancement.getDisplay());
                assertNull(screen.getAdvancementGui(advancement));
                if (advancement == root) continue;
                assertSame(root, advancement.getParent());
                AdvancementProgress completed = progress(advancement);
                assertTrue(completed.grantCriterion(HAS_RECIPE));
                assertTrue(completed.isDone());
                screen.onUpdateAdvancementProgress(advancement, completed);
                assertNull(screen.getAdvancementGui(advancement));
            }
        } finally {
            loaded.setListener(null);
        }
    }

    private static void verifyLoadedBindings(AdvancementList tree) throws Exception {
        Field recipes = AdvancementRewards.class.getDeclaredField("recipes");
        recipes.setAccessible(true);
        for (Advancement advancement : tree.getAdvancements()) {
            if (advancement.getId().equals(ROOT)) continue;
            String id = advancement.getId().toString();
            Unlock expected = upstream.get(advancement.getId());
            assertNotNull(id, expected);
            assertSame(tree.getAdvancement(ROOT), advancement.getParent());
            assertNull(id, advancement.getDisplay());
            assertEquals(id, new HashSet<>(Arrays.asList(expected.criteria)), advancement.getCriteria().keySet());
            assertEquals(id, 1, advancement.getRequirements().length);
            assertArrayEquals(id, expected.criteria, advancement.getRequirements()[0]);
            assertArrayEquals(id, new ResourceLocation[]{expected.recipe}, (ResourceLocation[]) recipes.get(advancement.getRewards()));
            IRecipe recipe = CraftingManager.getRecipe(expected.recipe);
            assertEquals(id, expected.recipe, recipe.getRegistryName());
            assertTrue(id, recipeTrigger(advancement).test(recipe));
        }
    }

    private static Map<ResourceLocation, Advancement.Builder> unlockBuilders() throws Exception {
        Map<ResourceLocation, Advancement.Builder> builders = LegacyAdvancementChecks.loadBuilders();
        builders.keySet().removeIf(id -> !id.getResourcePath().startsWith("recipes/"));
        return builders;
    }

    private static AdvancementList assemble(Map<ResourceLocation, Advancement.Builder> builders) throws Exception {
        // Read the actual 1.12 built-in parent from the game's assets, not a replacement root.
        try (InputStream stream = CraftingManager.class.getResourceAsStream("/assets/minecraft/advancements/recipes/root.json")) {
            assertNotNull(stream);
            builders.put(ROOT, JsonUtils.fromJson(AdvancementManager.GSON,
                    new InputStreamReader(stream, StandardCharsets.UTF_8), Advancement.Builder.class));
        }
        AdvancementList tree = new AdvancementList();
        tree.loadAdvancements(builders);
        assertTrue("All recipe entries linked to the vanilla root", builders.isEmpty());
        return tree;
    }

    private static Set<ResourceLocation> recipeEntries(AdvancementList tree) {
        Set<ResourceLocation> ids = new HashSet<>();
        for (Advancement advancement : tree.getAdvancements()) ids.add(advancement.getId());
        assertTrue(ids.remove(ROOT));
        return ids;
    }

    private static Advancement entry(String path) {
        Advancement advancement = loaded.getAdvancement(PortContent.id("recipes/" + path));
        assertNotNull(path, advancement);
        return advancement;
    }

    public static void apiaryProducesOnlyPollenWithAMutation() throws IOException {
        Random random = new Random(42);
        assertTrue(ItemPollen.apiaryOutput(random).isEmpty());
        MutationRecipes.load();
        ItemStack pollen = ItemPollen.apiaryOutput(random);
        assertFalse(pollen.isEmpty());
        assertNotNull(ItemPollen.recipe(pollen));
        ItemStack reloaded = new ItemStack(pollen.serializeNBT());
        assertEquals(ItemPollen.recipe(pollen).id, ItemPollen.recipe(reloaded).id);
    }

    public static void survivalRecipesCraftAtTheWorkbench() {
        for (String path : Arrays.asList("beepedia", "gold_rose_bush", "wax_from_honeycomb", "colony_radius_upgrade",
                "colony_route_upgrade", "colony_bee_upgrade", "beekeeper_helmet", "beekeeper_chestplate",
                "beekeeper_leggings", "beekeeper_boots", "honey_cap_upgrade", "energy_cap_upgrade", "energy_xfer_upgrade",
                "energy_fill_upgrade", "apiary_pollen_upgrade", "waxed_pickaxe", "waxed_axe", "waxed_hoe", "waxed_shovel",
                "waxed_sword", "waxed_log", "stripped_waxed_log", "waxed_shelf")) {
            ResourceLocation id = PortContent.id(path);
            IRecipe recipe = CraftingManager.getRecipe(id);
            assertNotNull(path, recipe);
            NonNullList<Ingredient> ingredients = recipe.getIngredients();
            int width = recipe instanceof IShapedRecipe ? ((IShapedRecipe) recipe).getRecipeWidth() : 3;
            InventoryCrafting grid = honeyGrid();
            for (int i = 0; i < ingredients.size(); i++) {
                Ingredient ingredient = ingredients.get(i);
                if (ingredient == Ingredient.EMPTY) continue;
                ItemStack[] choices = ingredient.getMatchingStacks();
                assertTrue(path + " ingredient " + i, choices.length > 0);
                ItemStack input = choices[0].copy();
                if (input.getMetadata() == OreDictionary.WILDCARD_VALUE) input.setItemDamage(0);
                grid.setInventorySlotContents(i / width * 3 + i % width, input);
            }
            assertSame(path, recipe, CraftingManager.findMatchingRecipe(grid, null));
            ItemStack result = recipe.getCraftingResult(grid);
            assertSame(path, stack("resourcefulbees:" + ("wax_from_honeycomb".equals(path) ? "wax" : path)).getItem(), result.getItem());
            assertEquals(path, "waxed_shelf".equals(path) ? 6 : 1, result.getCount());
        }
    }

    public static void rainbowHoneyBlocksAndBucketsConvertBothWays() {
        ItemStack rainbowBlock = stack("resourcefulbees:rainbow_honey_block");
        ItemStack rainbowBucket = stack("resourcefulbees:rainbow_honey_bucket");
        ItemStack plainBucket = stack("resourcefulbees:honey_bucket");
        assertHoneyCraft("rainbow_block_to_bucket", rainbowBucket, new Item[0],
                ItemStack.EMPTY, rainbowBlock, ItemStack.EMPTY, new ItemStack(Items.BUCKET));
        assertHoneyCraft("rainbow_bucket_to_block", rainbowBlock, new Item[0], rainbowBucket);
        assertHoneyCraftRejects("rainbow_block_to_bucket", new ItemStack(Items.BUCKET), stack(FFD + "honey_block"));
        assertHoneyCraftRejects("rainbow_block_to_bucket", rainbowBlock);
        assertHoneyCraftRejects("rainbow_bucket_to_block", plainBucket);
    }

    public static void rainbowHoneyBottlesPreserveNativeCraftingRemainders() {
        ItemStack rainbowBucket = stack("resourcefulbees:rainbow_honey_bucket");
        ItemStack rainbowBottle = stack("resourcefulbees:rainbow_honey_bottle");
        ItemStack glass = new ItemStack(Items.GLASS_BOTTLE);
        ItemStack fourBottles = rainbowBottle.copy();
        fourBottles.setCount(4);
        assertHoneyCraft("rainbow_bottle_to_bucket", rainbowBucket,
                new Item[]{Items.GLASS_BOTTLE, null, Items.GLASS_BOTTLE, Items.GLASS_BOTTLE, Items.GLASS_BOTTLE},
                rainbowBottle, new ItemStack(Items.BUCKET), rainbowBottle, rainbowBottle, rainbowBottle);
        assertHoneyCraft("rainbow_bucket_to_bottle", fourBottles, new Item[0], glass, rainbowBucket, glass, glass, glass);
        assertHoneyCraftRejects("rainbow_bottle_to_bucket", new ItemStack(Items.BUCKET),
                rainbowBottle, rainbowBottle, rainbowBottle, stack(FFD + "honey_bottle"));
        assertHoneyCraftRejects("rainbow_bucket_to_bottle", rainbowBucket, glass, glass, glass);
    }

    public static void plainHoneyBucketCompactsToFfdHoneyBlockOnly() {
        ItemStack plainBucket = stack("resourcefulbees:honey_bucket");
        assertHoneyCraft("honey_bucket_to_block", stack(FFD + "honey_block"),
                new Item[0], ItemStack.EMPTY, plainBucket);
        assertHoneyCraftRejects("honey_bucket_to_block", stack("resourcefulbees:rainbow_honey_bucket"));
        assertHoneyCraftRejects("honey_bucket_to_block", new ItemStack(Items.BUCKET));
    }

    public static void honeyBucketFluidDrainIsNotACraftingRemainder() {
        for (String name : Arrays.asList("honey", "rainbow_honey")) {
            ItemStack bucket = stack("resourcefulbees:" + name + "_bucket");
            assertTrue(bucket.getItem().getContainerItem(bucket).isEmpty());
            IFluidHandlerItem fluid = (IFluidHandlerItem) bucket.getItem().initCapabilities(bucket, null);
            assertNotNull(fluid);
            FluidStack drained = fluid.drain(1000, true);
            assertNotNull(drained);
            assertEquals("honey".equals(name) ? name : "resourcefulbees_" + name, drained.getFluid().getName());
            assertEquals(1000, drained.amount);
            assertSame(Items.BUCKET, fluid.getContainer().getItem());
            assertEquals(1, fluid.getContainer().getCount());
        }
    }

    private static IRecipe honeyCraft(String path) {
        ResourceLocation id = PortContent.id("crafting/" + path);
        IRecipe recipe = CraftingManager.getRecipe(id);
        assertNotNull(id.toString(), recipe);
        assertEquals(id, recipe.getRegistryName());
        return recipe;
    }

    private static InventoryCrafting honeyGrid(ItemStack... inputs) {
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return true; }
        }, 3, 3);
        for (int i = 0; i < inputs.length; ++i) grid.setInventorySlotContents(i, inputs[i].copy());
        return grid;
    }

    private static void assertHoneyCraft(String path, ItemStack expected, Item[] remaining, ItemStack... inputs) {
        InventoryCrafting grid = honeyGrid(inputs);
        IRecipe recipe = honeyCraft(path);
        assertTrue(path, recipe.matches(grid, null));
        assertSame(path, recipe, CraftingManager.findMatchingRecipe(grid, null));
        ItemStack result = recipe.getCraftingResult(grid);
        assertSame(path, expected.getItem(), result.getItem());
        assertEquals(path, expected.getCount(), result.getCount());
        assertEquals(path, expected.getMetadata(), result.getMetadata());
        NonNullList<ItemStack> actual = recipe.getRemainingItems(grid);
        assertEquals(path, grid.getSizeInventory(), actual.size());
        for (int i = 0; i < actual.size(); ++i) {
            String slot = path + " remainder slot " + i;
            Item container = i < remaining.length ? remaining[i] : null;
            if (container == null) {
                assertTrue(slot, actual.get(i).isEmpty());
            } else {
                assertSame(slot, container, actual.get(i).getItem());
                assertEquals(slot, 1, actual.get(i).getCount());
            }
        }
    }

    private static void assertHoneyCraftRejects(String path, ItemStack... inputs) {
        assertFalse(path, honeyCraft(path).matches(honeyGrid(inputs), null));
    }

    private static ItemStack stack(String item) {
        ResourceLocation id = new ResourceLocation(item);
        assertTrue(item, ForgeRegistries.ITEMS.getKeys().contains(id));
        return new ItemStack(ForgeRegistries.ITEMS.getValue(id));
    }

    private static AdvancementProgress progress(Advancement advancement) {
        AdvancementProgress progress = new AdvancementProgress();
        progress.update(advancement.getCriteria(), advancement.getRequirements());
        return progress;
    }

    private static RecipeUnlockedTrigger.Instance recipeTrigger(Advancement advancement) {
        return (RecipeUnlockedTrigger.Instance) advancement.getCriteria().get(HAS_RECIPE).getCriterionInstance();
    }

    private static boolean inventoryMatches(Advancement advancement, String criterion, ItemStack stack) {
        return LegacyAdvancementChecks.inventoryMatches(advancement.getCriteria().get(criterion).getCriterionInstance(), stack);
    }

    private static void matches(String path, String criterion, ItemStack yes, ItemStack no) {
        assertTrue(path, inventoryMatches(entry(path), criterion, yes));
        assertFalse(path, inventoryMatches(entry(path), criterion, no));
    }

    private static final class Unlock {
        private final ResourceLocation sourceRecipe;
        private final ResourceLocation recipe;
        private final String[] criteria;
        private final String inventoryKey;
        private final String inventorySelector;

        private Unlock(ResourceLocation sourceRecipe, String[] criteria, String inventoryKey, String inventorySelector) {
            this.sourceRecipe = sourceRecipe;
            this.recipe = portRecipeId(sourceRecipe);
            this.criteria = criteria;
            this.inventoryKey = inventoryKey;
            this.inventorySelector = inventorySelector;
        }

        private static ResourceLocation portRecipeId(ResourceLocation sourceRecipe) {
            switch (sourceRecipe.toString()) {
                case "minecraft:wax": return PortContent.id("wax");
                case "minecraft:wax_block": return PortContent.id("wax_block");
                case "minecraft:honey_bottle": return PortContent.id("honey_bucket_to_bottles");
                default: return sourceRecipe;
            }
        }
    }
}
