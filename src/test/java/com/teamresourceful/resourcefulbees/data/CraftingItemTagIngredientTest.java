package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import net.minecraft.client.util.RecipeItemHelper;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public final class CraftingItemTagIngredientTest {
    private static final ResourceLocation WAX = new ResourceLocation("c", "wax");
    private static final ResourceLocation COMBS = new ResourceLocation("c", "honeycombs");
    private static ItemStack BASE, COAL, CHARCOAL;
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        BASE = new ItemStack(Items.CLAY_BALL);
        COAL = new ItemStack(Items.COAL);
        CHARCOAL = new ItemStack(Items.COAL, 27, 1);
    }

    @Test public void oneNativeShapedAndShapelessRecipeFollowAcceptedWorldLayers() throws Exception {
        Ingredient wax = tagged("c:wax");
        assertFalse(wax.isSimple());
        assertThrows(JsonSyntaxException.class, () -> tagged("#c:wax"));
        assertThrows(JsonSyntaxException.class, () -> tagged("c:not_synchronized"));
        Ingredient stick = Ingredient.fromStacks(new ItemStack(Items.STICK));
        NonNullList<Ingredient> inputs = NonNullList.from(Ingredient.EMPTY, wax, stick);
        IRecipe shaped = new ShapedRecipes("", 2, 1, inputs, new ItemStack(Items.BOWL));
        IRecipe shapeless = new ShapelessRecipes("", new ItemStack(Items.BOWL), inputs);
        Path packs = temporary.newFolder("world-packs").toPath();
        Path overlay = packs.resolve("overlay");
        write(overlay.resolve("pack.mcmeta"), "{\"pack\":{}}");
        Path file = overlay.resolve("data/c/tags/item/wax.json");
        RecipeItemTags previous = RecipeItemTags.active();
        try {
            RecipeItemTags.publish(candidate(packs));
            server(() -> {
                assertMatches(shaped, shapeless, BASE, true);
                assertMatches(shaped, shapeless, CHARCOAL, false);
                assertTrue(wax.getValidItemStacksPacked().contains(RecipeItemHelper.pack(BASE)));
                return null;
            });

            write(file, "{\"replace\":true,\"values\":[\"minecraft:charcoal\"]}");
            RecipeItemTags.publish(candidate(packs));
            server(() -> {
                assertMatches(shaped, shapeless, CHARCOAL, true);
                assertFalse(shaped.matches(grid(CHARCOAL, 8), null));
                assertTrue(shapeless.matches(grid(CHARCOAL, 8), null));
                assertMatches(shaped, shapeless, COAL, false);
                assertMatches(shaped, shapeless, BASE, false);
                assertEquals(1, wax.getMatchingStacks()[0].getCount());
                assertTrue(wax.getValidItemStacksPacked().contains(RecipeItemHelper.pack(CHARCOAL)));
                assertFalse(wax.getValidItemStacksPacked().contains(RecipeItemHelper.pack(COAL)));
                return null;
            });

            write(file, "{\"replace\":true,\"values\":[\"rbtest:required_missing\"]}");
            IOException error = assertThrows(IOException.class, () -> RecipeItemTags.publish(candidate(packs)));
            assertTrue(error.getMessage(), error.getMessage().contains("rbtest:required_missing"));
            server(() -> { assertMatches(shaped, shapeless, CHARCOAL, true); return null; });

            write(file, "{\"replace\":true,\"values\":[]}");
            RecipeItemTags cleared = candidate(packs);
            RecipeItemTags.publish(cleared);
            assertTrue(cleared.workbenchDisplays().containsKey(WAX));
            server(() -> {
                assertMatches(shaped, shapeless, CHARCOAL, false);
                assertEquals(0, wax.getMatchingStacks().length);
                assertTrue(wax.getValidItemStacksPacked().isEmpty());
                return null;
            });
        } finally {
            RecipeItemTags.publish(previous);
        }
    }

    @Test public void sameJvmClientOnlyUsesTheLastAcceptedWireView() throws Exception {
        Ingredient wax = tagged("c:wax");
        RecipeItemTags original = RecipeItemTags.active();
        BeeTraitRuntime.clearClient();
        RecipeItemTags clientFallback = BeeTraitRuntime.clientCraftingTags();
        try {
            RecipeItemTags.publish(RecipeItemTags.fromDisplayStacks(Collections.singletonMap(WAX, Collections.singletonList(BASE))));
            assertSame(clientFallback, BeeTraitRuntime.clientCraftingTags());
            ItemStack charcoalExample = CHARCOAL.copy();
            charcoalExample.setCount(1);
            byte[] available = packet(Collections.singletonMap(WAX, Collections.singletonList(charcoalExample)));
            assertTrue(BeeTraitRuntime.applyClient(available));
            assertTrue(wax.apply(CHARCOAL));
            assertFalse(wax.apply(COAL));
            assertFalse(wax.apply(BASE));
            assertFalse(wax.apply(null));
            assertFalse(wax.apply(ItemStack.EMPTY));
            assertTrue(server(() -> wax.apply(BASE)));
            assertFalse(server(() -> wax.apply(CHARCOAL)));
            assertEquals(1, wax.getMatchingStacks().length);
            wax.getMatchingStacks()[0].setItemDamage(0);
            assertEquals(1, wax.getMatchingStacks()[0].getMetadata());
            assertTrue(wax.getValidItemStacksPacked().contains(RecipeItemHelper.pack(CHARCOAL)));
            assertFalse(BeeTraitRuntime.applyClient(Arrays.copyOf(available, available.length - 1)));
            assertTrue(wax.apply(CHARCOAL));

            assertTrue(BeeTraitRuntime.applyClient(packet(Collections.singletonMap(WAX, Collections.emptyList()))));
            assertTrue(BeeTraitRuntime.clientCraftingTags().contains(WAX));
            assertEquals(0, wax.getMatchingStacks().length);
            assertFalse(wax.apply(CHARCOAL));
            assertTrue(wax.getValidItemStacksPacked().isEmpty());
            assertTrue(server(() -> wax.apply(BASE)));
            assertTrue(BeeTraitRuntime.applyClient(packet(null))); // v8 server without the optional field
            assertSame(clientFallback, BeeTraitRuntime.clientCraftingTags());
            BeeTraitRuntime.clearClient();
            assertSame(clientFallback, BeeTraitRuntime.clientCraftingTags());
        } finally {
            RecipeItemTags.publish(original);
            BeeTraitRuntime.clearClient();
        }
    }

    @Test public void generatedVariantLayerIsOrdinaryDataAndCanBeReplaced() throws IOException {
        LegacyDataPacks.Resource generated = LegacyDataPacks.generatedTag(COMBS,
                Arrays.asList(new ResourceLocation("minecraft", "clay_ball"), new ResourceLocation("minecraft", "charcoal")));
        Path overlay = temporary.newFolder("variant-resources").toPath();
        String relative = "data/c/tags/item/honeycombs.json";
        write(overlay.resolve(relative), "{\"replace\":true,\"values\":[\"minecraft:coal\"]}");
        LegacyDataPacks.Resource replacement = LegacyDataPacks.readConfigFile(overlay, relative);
        RecipeItemTags old = RecipeItemTags.projected(Collections.singletonMap(COMBS, Collections.singletonList(generated)),
                Collections.emptyMap(), LegacyItemIds::resolveItem, file -> false);
        RecipeItemTags next = RecipeItemTags.projected(Collections.singletonMap(COMBS, Arrays.asList(generated, replacement)),
                Collections.emptyMap(), LegacyItemIds::resolveItem, file -> false);
        assertTrue(old.matches(COMBS, CHARCOAL));
        assertTrue(old.matches(COMBS, BASE));
        assertFalse(next.matches(COMBS, CHARCOAL));
        assertFalse(next.matches(COMBS, BASE));
        assertTrue(next.matches(COMBS, COAL));
    }

    @Test public void reloadRefreshesBothVanillaMatricesAndLeavesUnrelatedContainersAlone() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        AtomicInteger workbenchRefreshes = new AtomicInteger(), playerRefreshes = new AtomicInteger();
        ContainerWorkbench workbench = new ContainerWorkbench(inventory, null, BlockPos.ORIGIN) {
            @Override public void onCraftMatrixChanged(IInventory changed) {
                assertSame(craftMatrix, changed);
                assertEquals(9, changed.getSizeInventory());
                workbenchRefreshes.incrementAndGet();
            }
        };
        ContainerPlayer player = new ContainerPlayer(inventory, false, null) {
            @Override public void onCraftMatrixChanged(IInventory changed) {
                assertSame(craftMatrix, changed);
                assertEquals(4, changed.getSizeInventory());
                playerRefreshes.incrementAndGet();
            }
        };
        Container unrelated = new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return false; }
            @Override public void onCraftMatrixChanged(IInventory changed) { fail("Refreshed an unrelated container"); }
        };
        BeeTraitRuntime.refreshOpenCrafting(workbench);
        BeeTraitRuntime.refreshOpenCrafting(player);
        BeeTraitRuntime.refreshOpenCrafting(unrelated);
        assertEquals(1, workbenchRefreshes.get());
        assertEquals(1, playerRefreshes.get());
    }

    private static Ingredient tagged(String name) {
        JsonObject json = new JsonObject();
        json.addProperty("tag", name);
        return new CraftingItemTagIngredient.Factory().parse(new JsonContext("resourcefulbees"), json);
    }

    private static void assertMatches(IRecipe shaped, IRecipe shapeless, ItemStack stack, boolean expected) {
        assertEquals(expected, shaped.matches(grid(stack, 1), null));
        assertEquals(expected, shapeless.matches(grid(stack, 1), null));
    }

    private static InventoryCrafting grid(ItemStack tagged, int stickSlot) {
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return false; }
        }, 3, 3);
        grid.setInventorySlotContents(0, tagged.copy());
        grid.setInventorySlotContents(stickSlot, new ItemStack(Items.STICK));
        return grid;
    }

    private static RecipeItemTags candidate(Path packs) throws IOException {
        String dir = "tags/item";
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = LegacyDataPacks.scan(
                Collections.emptyList(), packs, Collections.singleton(dir)).layers(dir);
        return RecipeItemTags.projected(layers, Collections.singletonMap(WAX,
                Collections.singletonList(new ResourceLocation("minecraft", "clay_ball"))), LegacyItemIds::resolveItem, file -> false);
    }

    private static byte[] packet(Map<ResourceLocation, List<ItemStack>> crafting) throws IOException {
        BeeTraitData traits = BeeTraitData.fromPacket("{\"traits\":{},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
        return WorldResourceView.encode(traits, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap(), null, crafting);
    }

    private static <T> T server(Callable<T> operation) throws Exception {
        FutureTask<T> task = new FutureTask<>(operation);
        Thread thread = new Thread(SidedThreadGroups.SERVER, task, "test crafting server");
        thread.setDaemon(true);
        thread.start();
        return task.get(10, TimeUnit.SECONDS);
    }

    private static void write(Path file, String json) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }
}
