package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class WorkbenchTagProjectionTest {
    private static final String DIR = "tags/item";
    private static final ResourceLocation PLANKS = id("minecraft:planks");
    private static final ResourceLocation GLASS = id("c:glass_blocks");
    private static final ResourceLocation PANES = id("c:glass_panes");
    private static final ResourceLocation COLORLESS_PANES = id("c:glass_panes/colorless");
    private static final ResourceLocation T2 = id("resourcefulbees:t2_nests");
    private static final ResourceLocation T4 = id("resourcefulbees:t4_nests");
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void flatteningPreservesAllVanillaWoodAndGlassSubtypes() throws Throwable { run("woodAndGlass"); }
    @Test public void replacingColorlessChildrenResolvesBothParentsIndependently() throws Throwable { run("glassChildren"); }
    @Test public void chainIsNeverSubstitutedAndRequiredMissingReferenceFails() throws Throwable { run("chains"); }
    @Test public void installedFfdItemsResolveToTheirExactForgeRegistryIdentity() throws Throwable { run("ffdItems"); }
    @Test public void hangingSignKeepsItsPatternAndYieldWithTheReloadableFfdChainSlot() throws Throwable { run("hangingSign"); }

    private void run(String method) throws Throwable {
        // Emulate Forge's one SRG reflection binding for the pinned FFD without altering the shared test registry.
        URLClassLoader loader = (URLClassLoader) getClass().getClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(loader.getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                Class<?> fixture = isolated.loadClass(Fixture.class.getName());
                fixture.getMethod(method).invoke(fixture.getConstructor(Path.class).newInstance(temporary.getRoot().toPath()));
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Fixture {
        private final Path scratch;

        public Fixture(Path scratch) throws ReflectiveOperationException {
            this.scratch = scratch;
            Bootstrap.register();
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            remapper("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            remapper("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            remapper("methodNameMaps", ImmutableMap.of());
        }

        private static void remapper(String name, Object mapping) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, mapping);
        }

        public void woodAndGlass() throws IOException {
            RecipeItemTags baseline = RecipeItemTags.prepare(Collections.emptyMap());
            String[] wood = {"oak", "spruce", "birch", "jungle", "acacia", "dark_oak"};
            for (int i = 0; i < wood.length; ++i) {
                assertStack(Item.getItemFromBlock(Blocks.PLANKS), i, LegacyItemIds.resolveItem(id("minecraft:" + wood[i] + "_planks")));
                assertTrue(baseline.matches(PLANKS, new ItemStack(Blocks.PLANKS, 1, i)));
            }
            assertFalse(baseline.matches(PLANKS, new ItemStack(Blocks.PLANKS, 1, 6)));
            assertFalse(baseline.matches(PLANKS, new ItemStack(Blocks.PLANKS, 1, 32767)));
            String[] colors = {"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
                    "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"};
            for (int i = 0; i < colors.length; ++i) {
                ItemStack block = LegacyItemIds.resolveItem(id("minecraft:" + colors[i] + "_stained_glass"));
                ItemStack pane = LegacyItemIds.resolveItem(id("minecraft:" + colors[i] + "_stained_glass_pane"));
                assertStack(Item.getItemFromBlock(Blocks.STAINED_GLASS), i, block);
                assertStack(Item.getItemFromBlock(Blocks.STAINED_GLASS_PANE), i, pane);
                assertTrue(baseline.matches(GLASS, block));
                assertTrue(baseline.matches(PANES, pane));
                assertFalse(baseline.matches(GLASS, pane));
                assertFalse(baseline.matches(PANES, block));
                assertFalse(baseline.matches(COLORLESS_PANES, pane));
            }
            assertTrue(baseline.matches(COLORLESS_PANES, new ItemStack(Blocks.GLASS_PANE)));
            assertFalse(baseline.matches(GLASS, new ItemStack(Blocks.STAINED_GLASS, 1, 32767)));
            assertEquals(1, baseline.displayStacks(GLASS).stream().filter(s -> s.getItem() == Item.getItemFromBlock(Blocks.GLASS)).count());
        }

        public void glassChildren() throws IOException {
            Path packs = scratch.resolve("glass-packs");
            Path pack = packs.resolve("overlay");
            write(pack.resolve("pack.mcmeta"), "{\"pack\":{}}");
            write(pack.resolve("data/c/tags/item/glass_panes/colorless.json"), "{\"replace\":true,\"values\":[\"minecraft:charcoal\"]}");
            write(pack.resolve("data/c/tags/item/glass_blocks/colorless.json"), "{\"replace\":true,\"values\":[]}");
            RecipeItemTags tags = RecipeItemTags.prepare(layers(packs));
            ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
            assertFalse(tags.matches(PANES, new ItemStack(Blocks.GLASS_PANE)));
            assertTrue(tags.matches(PANES, new ItemStack(Blocks.STAINED_GLASS_PANE, 1, 14)));
            assertTrue(tags.matches(PANES, charcoal));
            assertFalse(tags.matches(PANES, new ItemStack(Items.COAL)));
            assertTrue(tags.matches(COLORLESS_PANES, charcoal));
            assertTrue(tags.matches(GLASS, new ItemStack(Blocks.GLASS))); // Included independently by #c:glass_blocks/cheap.
            assertFalse(tags.matches(GLASS, charcoal));
            assertFalse(tags.workbenchDisplays().containsKey(id("c:glass_blocks/cheap")));
            assertTrue(tags.workbenchDisplays().containsKey(T2));
            assertTrue(tags.workbenchDisplays().containsKey(T4));
            assertEquals(17, tags.workbenchDisplays().size());
        }

        public void chains() throws IOException {
            ResourceLocation chains = id("c:chains");
            RecipeItemTags baseline = RecipeItemTags.prepare(Collections.emptyMap());
            assertFalse(baseline.matches(chains, new ItemStack(Items.IRON_INGOT)));
            assertFalse(baseline.matches(chains, new ItemStack(Blocks.IRON_BARS)));
            assertTrue(LegacyItemIds.resolveItem(id("minecraft:oxidized_copper_chain")).isEmpty());
            assertTrue(baseline.displayStacks(chains).isEmpty());
            assertEquals("minecraft:iron_chain", bundled(chains).get(0).getAsString());
            Path pack = scratch.resolve("chain-packs").resolve("overlay");
            write(pack.resolve("pack.mcmeta"), "{\"pack\":{}}");
            write(pack.resolve("data/c/tags/item/chains.json"), "{\"replace\":true,\"values\":[\"minecraft:oxidized_copper_chain\"]}");
            IOException e = assertThrows(IOException.class, () -> RecipeItemTags.prepare(layers(pack.getParent())));
            assertTrue(e.getMessage(), e.getMessage().contains("minecraft:oxidized_copper_chain"));
        }

        public void hangingSign() throws Throwable {
            String name = "waxed_hanging_sign";
            JsonObject original;
            Path donor = Paths.get("upstream/26.3/generated/data/resourcefulbees/recipe", name + ".json");
            try (Reader json = Files.newBufferedReader(donor, StandardCharsets.UTF_8)) {
                original = new JsonParser().parse(json).getAsJsonObject();
            }
            JsonObject legacy = LegacyDataPacks.bundled("/assets/resourcefulbees/recipes/" + name + ".json").object();
            assertEquals(original.get("pattern"), legacy.get("pattern"));
            assertEquals(original.getAsJsonObject("result").get("count"), legacy.getAsJsonObject("result").get("count"));
            assertEquals("#c:chains", original.getAsJsonObject("key").get("C").getAsString());
            JsonObject projected = legacy.getAsJsonObject("key").getAsJsonObject("C");
            JsonObject factories = LegacyDataPacks.bundled("/assets/resourcefulbees/recipes/_factories.json").object();
            assertEquals("resourcefulbees:item_tag", projected.get("type").getAsString());
            assertEquals("c:chains", projected.get("tag").getAsString());
            assertEquals(CraftingItemTagIngredient.Factory.class.getName(),
                    factories.getAsJsonObject("ingredients").get("item_tag").getAsString());

            WaxTestRegistries.register();
            Item chain = FFDItems.IRON_CHAIN;
            ForgeRegistries.ITEMS.register(chain);
            CraftingHelper.register(id("resourcefulbees:item_tag"), new CraftingItemTagIngredient.Factory());
            IRecipe recipe = CraftingHelper.getRecipe(legacy, new JsonContext("resourcefulbees"));
            InventoryCrafting grid = new InventoryCrafting(new Container() {
                @Override public boolean canInteractWith(EntityPlayer player) { return true; }
            }, 3, 3);
            for (int slot = 3; slot < 9; slot++) grid.setInventorySlotContents(slot, new ItemStack(WaxContent.block("waxed_planks")));
            grid.setInventorySlotContents(0, new ItemStack(chain));
            grid.setInventorySlotContents(2, new ItemStack(chain));

            FutureTask<Void> craft = new FutureTask<>(() -> {
                RecipeItemTags previous = RecipeItemTags.active();
                try {
                    RecipeItemTags.publish(RecipeItemTags.prepare(Collections.emptyMap()));
                    assertTrue(recipe.matches(grid, null));
                    ItemStack output = recipe.getCraftingResult(grid);
                    assertSame(ForgeRegistries.ITEMS.getValue(id("resourcefulbees:" + name)), output.getItem());
                    assertEquals(6, output.getCount());
                    grid.setInventorySlotContents(2, new ItemStack(Items.IRON_INGOT));
                    assertFalse(recipe.matches(grid, null));
                    grid.setInventorySlotContents(2, new ItemStack(chain));

                    Path packs = scratch.resolve("sign-packs"), pack = packs.resolve("override");
                    write(pack.resolve("pack.mcmeta"), "{\"pack\":{}}");
                    write(pack.resolve("data/c/tags/item/chains.json"), "{\"replace\":true,\"values\":[\"minecraft:iron_bars\"]}");
                    RecipeItemTags.publish(RecipeItemTags.prepare(layers(packs)));
                    assertFalse("Old chain cannot still craft after replacement", recipe.matches(grid, null));
                    grid.setInventorySlotContents(0, new ItemStack(Blocks.IRON_BARS));
                    grid.setInventorySlotContents(2, new ItemStack(Blocks.IRON_BARS));
                    assertTrue("The same Forge recipe uses the new tag table", recipe.matches(grid, null));
                    assertEquals(6, recipe.getCraftingResult(grid).getCount());
                    return null;
                } finally {
                    RecipeItemTags.publish(previous);
                }
            });
            Thread server = new Thread(SidedThreadGroups.SERVER, craft, "hanging-sign crafting test");
            server.setDaemon(true);
            server.start();
            try {
                craft.get(10, TimeUnit.SECONDS);
            } catch (ExecutionException failure) {
                throw failure.getCause();
            }
        }

        public void ffdItems() throws IOException {
            Item[] ffd = {FFDItems.CRIMSON_PLANKS, FFDItems.WARPED_PLANKS, FFDItems.MANGROVE_PLANKS,
                    FFDItems.BAMBOO_PLANKS, FFDItems.CHERRY_PLANKS, FFDItems.BLACKSTONE, FFDItems.COBBLED_DEEPSLATE,
                    FFDItems.TINTED_GLASS, FFDItems.IRON_CHAIN};
            for (Item item : ffd) ForgeRegistries.ITEMS.register(item);
            RecipeItemTags tags = RecipeItemTags.prepare(Collections.emptyMap());
            for (Item item : ffd) {
                ResourceLocation key = item.getRegistryName();
                assertEquals("farmers_future_delight", key.getResourceDomain());
                assertStack(item, 0, LegacyItemIds.resolveItem(new ResourceLocation("minecraft", key.getResourcePath())));
            }
            assertEquals(11, tags.displayStacks(PLANKS).size());
            assertEquals(18, tags.displayStacks(GLASS).size());
            assertEquals(3, tags.displayStacks(id("minecraft:stone_tool_materials")).size());
            assertEquals(1, tags.displayStacks(id("c:chains")).size());
            assertTrue(tags.matches(id("c:chains"), new ItemStack(FFDItems.IRON_CHAIN)));
            assertFalse(tags.matches(GLASS, new ItemStack(Blocks.GLASS_PANE)));
        }
    }

    @Test public void builtInNestTagsRetainTheirActualPerTierRegistryPaths() throws IOException {
        JsonArray two = bundled(T2), four = bundled(T4);
        assertEquals(17, two.size());
        assertEquals(17, four.size());
        for (int i = 0; i < two.size(); ++i) {
            String lower = two.get(i).getAsString(), higher = four.get(i).getAsString();
            assertTrue(lower.matches("resourcefulbees:nest/[a-z_]+/2"));
            assertEquals(lower.substring(0, lower.length() - 1) + "4", higher);
        }
    }

    private static void assertStack(Item item, int meta, ItemStack stack) {
        assertSame(item, stack.getItem());
        assertEquals(meta, stack.getMetadata());
        assertEquals(1, stack.getCount());
    }

    private static JsonArray bundled(ResourceLocation tag) throws IOException {
        return LegacyDataPacks.bundled("/resourcefulbees-port/item-tags/" + tag.getResourceDomain()
                + "/tags/item/" + tag.getResourcePath() + ".json").object().getAsJsonArray("values");
    }

    private static Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers(Path packs) throws IOException {
        return LegacyDataPacks.scan(Collections.emptyList(), packs, Collections.singleton(DIR)).layers(DIR);
    }

    private static ResourceLocation id(String modern) { return BeeTraits.modernId(modern); }

    private static void write(Path file, String json) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }
}
