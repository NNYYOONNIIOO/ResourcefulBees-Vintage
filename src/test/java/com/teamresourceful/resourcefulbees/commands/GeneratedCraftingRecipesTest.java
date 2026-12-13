package com.teamresourceful.resourcefulbees.commands;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.command.CommandHandler;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCraftResult;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.Assert.*;

/** Offline cold starts share exported files, but never share Minecraft/Forge registry state. */
public class GeneratedCraftingRecipesTest {
    private static final String AMBER = "r73_amber";
    private static final String CRAFT = "data/resourcefulbees/recipe/crafting/";

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @Test public void coldStartsRoundTripAllEightRecipesAndRemovingThePackUndoesIt() throws Throwable {
        Path config = prepare();
        boot("write", config);
        boot("read", config);

        Path recipes = config.resolve("resourcefulbees/resources").resolve(CRAFT);
        try (DirectoryStream<Path> json = Files.newDirectoryStream(recipes, "*.json")) {
            for (Path file : json) Files.delete(file);
        }
        Files.delete(recipes);
        // Keep the same registered item definitions and config pack root. Only crafting data is removed.
        boot("withoutPack", config);
    }

    @Test public void startupUsesContentsAtExpectedPathsAndLeavesExistingRecipeIdsAlone() throws Throwable {
        Path config = prepare();
        boot("write", config);
        boot("editAndRead", config);
    }

    @Test public void malformedAndOutOfScopeFilesDoNotLeakIntoTheNativeRegistry() throws Throwable {
        Path config = prepare();
        boot("write", config);
        boot("rejectInvalid", config);
    }

    private Path prepare() throws IOException {
        Path config = scratch.newFolder("config").toPath();
        Path mod = config.resolve("resourcefulbees");
        writeFile(mod.resolve("honey/" + AMBER + ".json"), "{\"resourcefulbees:bottle/v1\":{},"
                + "\"resourcefulbees:block/v1\":{},\"resourcefulbees:fluid/v1\":{}}");
        writeFile(mod.resolve("honeycombs/" + AMBER + ".json"), "{\"honeycomb\":{\"block\":true,\"edible\":false}}");
        return config;
    }

    private static void writeFile(Path file, String json) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }

    private static void boot(String mode, Path config) throws Throwable {
        URLClassLoader parent = (URLClassLoader) GeneratedCraftingRecipesTest.class.getClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(parent.getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(mode, Path.class).invoke(null, config);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final String BOTTLE = AMBER + "_honey_bottle";
        private static final String BUCKET = AMBER + "_honey_bucket";
        private static final String BLOCK = AMBER + "_honey_block";
        private static final String COMB = AMBER + "_honeycomb";
        private static final String COMB_BLOCK = COMB + "_block";
        private static final String BOTTLE_TO_BUCKET = AMBER + "_bottle_to_bucket";
        private static final String BUCKET_TO_BOTTLE = AMBER + "_bucket_to_bottle";
        private static final String BLOCK_TO_BUCKET = AMBER + "_block_to_bucket";
        private static final String BUCKET_TO_BLOCK = AMBER + "_bucket_to_block";
        private static final String[] IDS = {BLOCK, BOTTLE, BOTTLE_TO_BUCKET, BUCKET_TO_BOTTLE,
                BLOCK_TO_BUCKET, BUCKET_TO_BLOCK, COMB_BLOCK, COMB};
        private static final ResourceLocation COAL_BLOCK = recipeId("coal_honeycomb_block");
        private static final ResourceLocation RAINBOW_BLOCK = recipeId("rainbow_honey_block");
        private static final ResourceLocation RAINBOW_CONVERSION = recipeId("rainbow_bottle_to_bucket");
        private static Path resources;
        private static IRecipe stockCoal, stockRainbow, stockRainbowConversion;
        private static int stockCoalNumber, stockRainbowNumber, stockRainbowConversionNumber;

        private static void setup(Path config) throws Exception {
            Bootstrap.register();
            resources = config.resolve("resourcefulbees/resources");
            Path mod = resources.getParent();
            BundledDefaults defaults = BundledDefaults.loadStartup(mod, true, false, false);
            set(Loader.class, Loader.instance(), "canonicalConfigDir", config.toFile());
            set(ResourcefulBees.class, null, "bundledDefaults", defaults);
            HoneyContent.load(defaults);
            RegistryEvent.Register<Block> blocks = new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS);
            PortContent.registerBlocks(blocks);
            HoneyContent.registerBlocks(blocks);
            RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
            PortContent.registerItems(items);
            HoneyContent.registerItems(items);
            for (String path : new String[]{BLOCK, BOTTLE, BUCKET, COMB, COMB_BLOCK}) product(path);

            CraftingHelper.init();
            stockCoal = stock(COAL_BLOCK);
            stockRainbow = stock(RAINBOW_BLOCK);
            stockRainbowConversion = stock(RAINBOW_CONVERSION);
            stockCoalNumber = CraftingManager.getIDForRecipe(stockCoal);
            stockRainbowNumber = CraftingManager.getIDForRecipe(stockRainbow);
            stockRainbowConversionNumber = CraftingManager.getIDForRecipe(stockRainbowConversion);
        }

        public static void write(Path config) throws Exception {
            setup(config);
            ready();
            assertMissing();
            CommandHandler dispatcher = new CommandHandler() {
                @Override protected MinecraftServer getServer() { return null; }
            };
            dispatcher.registerCommand(new ResourcefulBeesCommand());
            assertEquals(1, dispatcher.executeCommand(new Operator(), "/resourcefulbees generate recipe honey"));
            assertEquals(1, dispatcher.executeCommand(new Operator(), "/resourcefulbees generate recipe honeycomb"));
            for (String id : IDS) assertTrue(id, Files.isRegularFile(file(id)));
            assertTrue(Files.isRegularFile(file("coal_honeycomb_block")));
            assertTrue(Files.isRegularFile(file("rainbow_bottle_to_bucket")));
            assertMissing(); // The command did not mutate the current recipe registry.
        }

        public static void read(Path config) throws Exception {
            setup(config);
            ready();
            Item bottle = product(BOTTLE), bucket = product(BUCKET), block = product(BLOCK);
            Item comb = product(COMB), combBlock = product(COMB_BLOCK);
            Item glass = Items.GLASS_BOTTLE, emptyBucket = Items.BUCKET;

            check(BLOCK, block, 1, glass, 4, true, bottle, bottle, bottle, bottle);
            check(BOTTLE, bottle, 4, null, 0, false, block, glass, glass, glass, glass);
            check(BOTTLE_TO_BUCKET, bucket, 1, glass, 4, false, emptyBucket, bottle, bottle, bottle, bottle);
            check(BUCKET_TO_BOTTLE, bottle, 4, null, 0, false, glass, glass, glass, glass, bucket);
            check(BLOCK_TO_BUCKET, bucket, 1, null, 0, false, block, emptyBucket);
            check(BUCKET_TO_BLOCK, block, 1, null, 0, false, bucket);
            check(COMB_BLOCK, combBlock, 1, null, 0, true, comb, comb, comb, comb);
            check(COMB, comb, 4, null, 0, false, combBlock);
            checkStackedBottles(bottle, block);
        }

        public static void withoutPack(Path config) throws Exception {
            setup(config);
            assertFalse(Files.exists(resources.resolve(CRAFT)));
            ready();
            assertMissing();
        }

        public static void editAndRead(Path config) throws Exception {
            setup(config);
            // Same allowed path/result, but deliberately change the count to show startup reads disk data.
            rewrite(COMB, "\"count\": 4", "\"count\": 2");
            rewrite("coal_honeycomb_block", "\"resourcefulbees:coal_honeycomb\"", "\"minecraft:stick\"");
            rewrite("rainbow_bottle_to_bucket", "minecraft:bucket", "minecraft:stick");
            // Already-registered IDs always win, even for a newly registered product.
            NonNullList<Ingredient> ingredients = NonNullList.from(Ingredient.EMPTY, Ingredient.fromStacks(new ItemStack(Items.BOOK)));
            IRecipe preexisting = new ShapelessRecipes("", new ItemStack(Items.STICK), ingredients);
            ForgeRegistries.RECIPES.register(preexisting.setRegistryName(recipeId(BLOCK_TO_BUCKET)));
            ready();
            check(COMB, product(COMB), 2, null, 0, false, product(COMB_BLOCK));
            assertSame(preexisting, find(BLOCK_TO_BUCKET));
            assertTrue(stockCoal.matches(grid(true, product("coal_honeycomb"), product("coal_honeycomb"),
                    product("coal_honeycomb"), product("coal_honeycomb")), null));
        }

        public static void rejectInvalid(Path config) throws Exception {
            setup(config);
            rewrite(BLOCK, "\"HH\"", "\"XX\"");
            rewrite(BOTTLE, "\"count\": 4", "\"count\": 4.5");
            rewrite(BOTTLE_TO_BUCKET, "minecraft:bucket", "unknown_pack:missing_item");
            rewrite(BUCKET_TO_BOTTLE, "resourcefulbees:" + BOTTLE, "minecraft:diamond");
            writeFile(file(BLOCK_TO_BUCKET), "[this is not a recipe");
            Path bait = file(BUCKET_TO_BLOCK);
            byte[] valid = Files.readAllBytes(bait);
            Files.delete(bait);
            Files.write(bait.resolveSibling("R73_AMBER_bucket_to_block.json"), valid);
            Files.write(file("not_generated_for_any_product"), valid);
            Path unrelated = resources.resolve("data/resourcefulbees/recipe/breeder/" + BUCKET_TO_BLOCK + ".json");
            Files.createDirectories(unrelated.getParent());
            Files.write(unrelated, valid);
            ready();
            for (int i = 0; i < 6; i++) assertNull(IDS[i], find(IDS[i]));
            assertNull(find("not_generated_for_any_product"));
            check(COMB, product(COMB), 4, null, 0, false, product(COMB_BLOCK)); // Bad neighbors do not poison good files.
            check(COMB_BLOCK, product(COMB_BLOCK), 1, null, 0, true, product(COMB), product(COMB), product(COMB), product(COMB));
        }

        private static void ready() {
            // Plain JUnit has no LaunchWrapper event transformer; invoke the subscriber with Forge's real event.
            GeneratedCraftingRecipes.register(new RegistryEvent.Register<>(GameData.RECIPES, ForgeRegistries.RECIPES));
            assertSame(stockCoal, CraftingManager.getRecipe(COAL_BLOCK));
            assertSame(stockRainbow, CraftingManager.getRecipe(RAINBOW_BLOCK));
            assertEquals(stockCoalNumber, CraftingManager.getIDForRecipe(stockCoal));
            assertEquals(stockRainbowNumber, CraftingManager.getIDForRecipe(stockRainbow));
            assertSame(stockRainbowConversion, CraftingManager.getRecipe(RAINBOW_CONVERSION));
            assertEquals(stockRainbowConversionNumber, CraftingManager.getIDForRecipe(stockRainbowConversion));
            Item rainbowBottle = product("rainbow_honey_bottle");
            assertTrue(stockRainbowConversion.matches(grid(false, Items.BUCKET,
                    rainbowBottle, rainbowBottle, rainbowBottle, rainbowBottle), null));
            assertFalse(stockRainbowConversion.matches(grid(false, Items.STICK,
                    rainbowBottle, rainbowBottle, rainbowBottle, rainbowBottle), null));
            assertNull("An export cannot add an omitted bundled fixture recipe", find("rainbow_block_to_bucket"));
            assertNull(find("coal_honeycomb")); // Not loaded in this fixture; an export cannot provide it.
        }

        private static void assertMissing() {
            for (String id : IDS) assertNull(id, find(id));
            assertNull(CraftingManager.findMatchingRecipe(grid(true, product(COMB), product(COMB), product(COMB), product(COMB)), null));
            assertNull(CraftingManager.findMatchingRecipe(grid(false, product(BUCKET), Items.GLASS_BOTTLE,
                    Items.GLASS_BOTTLE, Items.GLASS_BOTTLE, Items.GLASS_BOTTLE), null));
        }

        private static void check(String id, Item result, int count, Item remainder, int returned, boolean shaped, Item... inputs) {
            IRecipe recipe = find(id);
            assertNotNull(id, recipe);
            assertEquals(recipeId(id), recipe.getRegistryName());
            assertEquals(shaped ? ShapedRecipes.class : ShapelessRecipes.class, recipe.getClass());
            TestPlayer player = new TestPlayer();
            InventoryCrafting matrix = grid(shaped, inputs);
            assertSame(id, recipe, CraftingManager.findMatchingRecipe(matrix, player.world));
            checkStack(result, count, recipe.getCraftingResult(matrix));

            int first = shaped ? 1 : 8;
            ItemStack original = matrix.removeStackFromSlot(first);
            assertFalse("Missing ingredient for " + id, recipe.matches(matrix, player.world));
            matrix.setInventorySlotContents(first, original);
            matrix.setInventorySlotContents(3, new ItemStack(Items.STICK));
            assertFalse("Extra ingredient for " + id, recipe.matches(matrix, player.world));
            matrix.setInventorySlotContents(3, ItemStack.EMPTY);
            if (shaped) {
                ItemStack displaced = matrix.removeStackFromSlot(5);
                matrix.setInventorySlotContents(8, displaced);
                assertFalse("Four loose stacks are not a square", recipe.matches(matrix, player.world));
                matrix.setInventorySlotContents(8, ItemStack.EMPTY);
                matrix.setInventorySlotContents(5, displaced);
            }

            ItemStack[] before = new ItemStack[matrix.getSizeInventory()];
            for (int i = 0; i < before.length; i++) before[i] = matrix.getStackInSlot(i).copy();
            checkStack(result, count, take(recipe, player, matrix));
            int seen = 0;
            for (int i = 0; i < before.length; i++) {
                ItemStack stack = matrix.getStackInSlot(i);
                Item origin = before[i].getItem();
                if (origin == product(BOTTLE) && remainder == Items.GLASS_BOTTLE) {
                    checkStack(remainder, 1, stack);
                    seen++;
                } else assertTrue("Unconsumed material in slot " + i + " for " + id, stack.isEmpty());
            }
            assertEquals(id, returned, seen);
            assertTrue("One-count inputs must return containers to the grid", player.inventory.isEmpty());
        }

        private static void checkStackedBottles(Item bottle, Item block) {
            TestPlayer player = new TestPlayer();
            InventoryCrafting matrix = grid(true, bottle, bottle, bottle, bottle);
            int[] slots = {1, 2, 4, 5};
            for (int pos : slots) matrix.setInventorySlotContents(pos, new ItemStack(bottle, 2));
            IRecipe recipe = find(BLOCK);
            assertSame(recipe, CraftingManager.findMatchingRecipe(matrix, player.world));
            checkStack(block, 1, take(recipe, player, matrix));
            for (int pos : slots) checkStack(bottle, 1, matrix.getStackInSlot(pos));
            int returned = 0;
            for (ItemStack stack : player.inventory.mainInventory) {
                if (stack.isEmpty()) continue;
                assertSame(Items.GLASS_BOTTLE, stack.getItem());
                returned += stack.getCount();
            }
            assertEquals(4, returned);
        }

        private static ItemStack take(IRecipe recipe, TestPlayer player, InventoryCrafting matrix) {
            InventoryCraftResult output = new InventoryCraftResult();
            output.setRecipeUsed(recipe);
            ItemStack crafted = recipe.getCraftingResult(matrix);
            output.setInventorySlotContents(0, crafted);
            SlotCrafting slot = new SlotCrafting(player, matrix, output, 0, 0, 0);
            ItemStack taken = slot.onTake(player, slot.decrStackSize(crafted.getCount()));
            assertTrue(slot.getStack().isEmpty());
            return taken;
        }

        private static void checkStack(Item item, int count, ItemStack stack) {
            assertFalse(stack.isEmpty());
            assertSame(item, stack.getItem());
            assertEquals(count, stack.getCount());
        }

        private static InventoryCrafting grid(boolean shaped, Item... inputs) {
            InventoryCrafting matrix = new InventoryCrafting(new Container() {
                @Override public boolean canInteractWith(EntityPlayer player) { return true; }
            }, 3, 3);
            int[] slots = shaped ? new int[]{1, 2, 4, 5} : new int[]{8, 2, 4, 0, 6};
            for (int i = 0; i < inputs.length; i++) matrix.setInventorySlotContents(slots[i], new ItemStack(inputs[i]));
            return matrix;
        }

        private static IRecipe stock(ResourceLocation id) throws IOException {
            String asset = "/assets/resourcefulbees/recipes/" + id.getResourcePath() + ".json";
            try (Reader reader = new InputStreamReader(Checks.class.getResourceAsStream(asset), StandardCharsets.UTF_8)) {
                JsonContext context = new JsonContext("resourcefulbees");
                IRecipe recipe = CraftingHelper.getRecipe(new JsonParser().parse(reader).getAsJsonObject(), context);
                ForgeRegistries.RECIPES.register(recipe.setRegistryName(id));
                return recipe;
            }
        }

        private static void rewrite(String id, String oldValue, String newValue) throws IOException {
            Path file = file(id);
            String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            assertTrue(json, json.contains(oldValue));
            writeFile(file, json.replace(oldValue, newValue));
        }

        private static Path file(String id) { return resources.resolve(CRAFT + id + ".json"); }
        private static ResourceLocation recipeId(String path) { return PortContent.id("crafting/" + path); }
        private static IRecipe find(String path) { return CraftingManager.getRecipe(recipeId(path)); }
        private static Item product(String path) {
            Item item = ForgeRegistries.ITEMS.getValue(PortContent.id(path));
            assertNotNull(path, item);
            assertNotSame(path, Items.AIR, item);
            return item;
        }

        private static void set(Class<?> type, Object owner, String name, Object value) throws Exception {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(owner, value);
        }

        private static final class Operator implements ICommandSender {
            @Override public String getName() { return "R73Operator"; }
            @Override public void sendMessage(ITextComponent text) { }
            @Override public boolean canUseCommand(int level, String name) { return level <= 2; }
            @Override public World getEntityWorld() { return null; }
            @Override public MinecraftServer getServer() { return null; }
        }

        private static final class TestPlayer extends EntityPlayer {
            TestPlayer() {
                super(new MemoryWorld(), new GameProfile(UUID.fromString("ec337135-6c4f-4788-afd2-a5e56185da3a"), "R73Crafter"));
            }
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return false; }
        }

        private static final class MemoryWorld extends World {
            MemoryWorld() {
                super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "r73-crafting"),
                        new WorldProviderSurface(), new Profiler(), false);
            }
            @Override public BlockPos getSpawnPoint() { return BlockPos.ORIGIN; }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }
    }
}
