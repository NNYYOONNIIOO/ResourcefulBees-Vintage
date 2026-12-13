package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Exercises the real layered tag binder without asking the display DTO or client to read tags. */
public final class BreederDisplayTagTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void resolvesLayeredItemsWithMetadataAndNbtAheadOfTransport() throws Throwable {
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader old = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod("verify", Path.class).invoke(null, temporary.getRoot().toPath());
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(old);
            }
        }
    }

    public static final class Checks {
        private static final String DIR = "tags/item";
        private static final ResourceLocation RECIPE = new ResourceLocation("p", "tag_breeding");
        private static final ResourceLocation PIG_ALIAS = new ResourceLocation("p", "pig_egg");
        private static final ResourceLocation PIG = new ResourceLocation("minecraft", "pig");

        public static void verify(Path root) throws Exception {
            Bootstrap.register();
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.load(BundledDefaults.load());
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));

            Path base = root.resolve("mod"), packs = root.resolve("packs"), overlay = packs.resolve("layer");
            write(base.resolve("data/p/tags/item/food.json"), "{\"values\":[\"#p:members\"]}");
            write(base.resolve("data/p/tags/item/members.json"), "{\"values\":[\"minecraft:coal\",\"minecraft:charcoal\",\"p:pig_egg\",\"minecraft:stick\"]}");
            write(overlay.resolve("pack.mcmeta"), "{\"pack\":{}}");
            Path override = overlay.resolve("data/p/tags/item/members.json");
            write(override, "{\"remove\":[\"minecraft:coal\"],\"values\":[]}");

            JsonObject json = new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\","
                    + "\"parent1\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedItems\":\"#p:food\",\"feedAmount\":2},"
                    + "\"parent2\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedItems\":\"minecraft:coal\"},"
                    + "\"optional\":\"minecraft:potion\","
                    + "\"outputs\":[{\"child\":{\"id\":\"minecraft:blue_orchid\",\"count\":7}}]}").getAsJsonObject();
            Map<ResourceLocation, JsonObject> tree = Collections.singletonMap(RECIPE, json);
            BreederRecipes.Snapshot chosen = BreederRecipes.prepare(tree, load(base, packs));
            // Changing files before the first projection must not change the already-bound snapshot.
            write(override, "{\"replace\":true,\"values\":[]}");
            BreederRecipes.Snapshot empty = BreederRecipes.prepare(tree, load(base, packs));
            assertTrue(empty.all().stream().anyMatch(recipe -> RECIPE.equals(recipe.id)));
            assertFalse(empty.displays().stream().anyMatch(display -> RECIPE.equals(display.recipe)));

            BreederDisplay display = chosen.displays().stream().filter(row -> RECIPE.equals(row.recipe)).findFirst().get();
            BreederRecipes.Recipe recipe = chosen.all().stream().filter(rule -> RECIPE.equals(rule.id)).findFirst().get();
            assertEquals(ResolvedIngredient.JarMatch.ANY_JAR, display.first.jar.jarMatch);
            assertTrue(display.first.jar.capturedBees.isEmpty());
            ItemStack jar = new ItemStack(BeeContainers.jar());
            List<ItemStack> food = display.first.feed.stacks();
            ItemStack water = display.extra.stacks().stream().filter(item -> PotionUtils.getPotionFromItem(item) == PotionTypes.WATER)
                    .findFirst().get();
            assertEquals(1, water.getCount());
            assertEquals(3, food.size());
            assertEquals(2, display.first.feed.amount);
            assertTrue(food.stream().anyMatch(item -> item.getItem() == Items.COAL && item.getMetadata() == 1));
            assertTrue(food.stream().anyMatch(item -> item.getItem() == Items.STICK));
            ItemStack egg = food.stream().filter(item -> item.getItem() == Items.SPAWN_EGG).findFirst().get();
            assertEquals(PIG, ItemMonsterPlacer.getNamedIdFrom(egg));
            assertFalse(recipe.matches(jar, new ItemStack(Items.COAL, 2, 0), jar, new ItemStack(Items.COAL), water));
            assertFalse(recipe.matches(jar, egg(new ResourceLocation("minecraft", "cow"), 2), jar, new ItemStack(Items.COAL), water));
            for (ItemStack item : food) {
                assertEquals(2, item.getCount());
                assertTrue(recipe.matches(jar, item, jar, new ItemStack(Items.COAL), water));
            }
            assertFalse(recipe.matches(jar, new ItemStack(Items.STICK, 2), jar, new ItemStack(Items.COAL, 1, 1), water));
            assertEquals(1, display.second.feed.stacks().size());
            assertEquals(0, display.second.feed.stacks().get(0).getMetadata());
            assertEquals(1, display.child().getCount());
            assertSame(Item.getItemFromBlock(Blocks.RED_FLOWER), display.child().getItem());
            assertEquals(1, display.child().getMetadata());
        }

        private static RecipeItemTags load(Path base, Path packs) throws IOException {
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = LegacyDataPacks.scan(
                    Collections.singleton(base), packs, Collections.singleton(DIR)).layers(DIR);
            return RecipeItemTags.projected(layers, Collections.emptyMap(),
                    id -> id.equals(PIG_ALIAS) ? egg(PIG, 1) : LegacyItemIds.resolveItem(id), file -> false);
        }

        private static ItemStack egg(ResourceLocation species, int count) {
            ItemStack egg = new ItemStack(Items.SPAWN_EGG, count);
            ItemMonsterPlacer.applyEntityIdToItemStack(egg, species);
            return egg;
        }

        private static void write(Path file, String json) throws IOException {
            Files.createDirectories(file.getParent());
            Files.write(file, json.getBytes(StandardCharsets.UTF_8));
        }
    }
}
