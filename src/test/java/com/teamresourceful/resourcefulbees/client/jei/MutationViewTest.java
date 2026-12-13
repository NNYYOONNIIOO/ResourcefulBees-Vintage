package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class MutationViewTest {
    @Test public void displaysPinnedRuleInputsOutputsAndConditions() throws Throwable { check("pinned"); }
    @Test public void projectsAnInjectedGenerationWithoutReadingOrChangingServerLive() throws Throwable { check("injected"); }

    private void check(String method) throws Throwable {
        // Restore neither the Forge registries nor the live snapshot by poking production state.
        try (URLClassLoader loader = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader old = thread.getContextClassLoader();
            thread.setContextClassLoader(loader);
            try {
                loader.loadClass(Checks.class.getName()).getMethod(method).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(old);
            }
        }
    }

    public static final class Checks {
        public static void pinned() throws Exception {
            bootstrap();
            MutationRecipes.Snapshot snapshot = MutationRecipes.prepare(shadowExcept("coal", "beeper", "brown_mushroom", "dungeon", "yeti"));
            List<MutationView.Row> rows = MutationView.rows(snapshot.effectiveRules(), BeeContent.definitions());
            List<MutationView.Row> coal = bee(rows, "coal");
            assertEquals(2, coal.size());
            for (MutationView.Row row : coal) {
                assertTrue(row.input.decoded.exactState);
                assertSame(Blocks.STONE.getDefaultState(), row.input.decoded.state);
                assertEquals(0, row.input.itemStack().getMetadata());
                assertEquals(.75D, row.input.decoded.chance, 0D);
                assertEquals(100D, row.totalWeight, 0D);
                assertEquals(50D, row.output.decoded.weight, 0D);
                assertEquals(1D, row.output.decoded.chance, 0D);
                assertEquals(.5D, row.selectionShare(), 0D);
                assertEquals(.5D, row.afterInput(), 0D);
            }
            assertSame(Item.getItemFromBlock(Blocks.COAL_ORE), coal.get(0).output.itemStack().getItem());
            assertSame(Item.getItemFromBlock(Blocks.COBBLESTONE), coal.get(1).output.itemStack().getItem());
            assertFalse(rows.stream().anyMatch(row -> row.recipe.equals(recipe("iron"))));

            List<MutationView.Row> beeper = bee(rows, "beeper");
            assertEquals(2, beeper.size());
            MutationView.Row lava = beeper.get(0);
            assertSame(FluidRegistry.LAVA, lava.input.fluidStack().getFluid());
            assertEquals(Fluid.BUCKET_VOLUME, lava.input.fluidStack().amount);
            assertTrue(lava.input.itemStack().isEmpty());
            assertSame(Item.getItemFromBlock(Blocks.MOSSY_COBBLESTONE), lava.output.itemStack().getItem());
            assertEquals(.25D, beeper.get(1).input.decoded.chance, 0D);
            assertSame(Item.getItemFromBlock(Blocks.TNT), beeper.get(1).output.itemStack().getItem());

            List<MutationView.Row> brown = bee(rows, "brown_mushroom");
            assertEquals(1, brown.size());
            assertEquals(new ResourceLocation("minecraft:cow"), brown.get(0).input.entity.id);
            assertEquals(new ResourceLocation("minecraft:mooshroom"), brown.get(0).output.entity.id);
            assertTrue(brown.get(0).output.decoded.brownMooshroom);
            assertTrue(brown.get(0).output.itemStack().isEmpty());
            assertTrue(brown.get(0).input.itemStack().isEmpty());

            List<MutationView.Row> dungeon = bee(rows, "dungeon");
            assertEquals(2, dungeon.size());
            assertSame(Item.getItemFromBlock(Blocks.CHEST), dungeon.get(1).output.itemStack().getItem());
            assertEquals(new ResourceLocation("minecraft:chests/simple_dungeon"), dungeon.get(1).output.decoded.lootTable);
            assertEquals(.01D, dungeon.get(1).afterInput(), 0D);

            List<MutationView.Row> yeti = bee(rows, "yeti");
            assertEquals(4, yeti.size());
            assertSame(FluidRegistry.WATER, yeti.get(0).input.fluidStack().getFluid());
            assertSame(Blocks.SNOW, yeti.get(0).output.decoded.state.getBlock());
            assertSame(Blocks.SNOW_LAYER, yeti.get(2).input.decoded.state.getBlock());
            assertSame(Items.SNOWBALL, yeti.get(2).output.itemStack().getItem());
            assertEquals(1, yeti.get(2).output.itemStack().getCount()); // Activation ignores the output-side count = 2.
        }

        public static void injected() throws Exception {
            BundledDefaults defaults = bootstrap();
            ResourceLocation custom = new ResourceLocation("testpack:mutations/precise");
            ResourceLocation pollenOnly = new ResourceLocation("testpack:mutations/pollen_only");
            Map<ResourceLocation, JsonObject> index = shadowExcept();
            index.put(custom, json("{\"type\":\"resourcefulbees:mutation\",\"mutations\":[{"
                    + "\"input\":{\"type\":\"item\",\"item\":{\"id\":\"minecraft:paper\",\"count\":{\"min\":3,\"max\":3}},\"chance\":0.4},"
                    + "\"outputs\":[{\"type\":\"fluid\",\"fluid\":\"minecraft:water\",\"weight\":3,\"chance\":0.25},"
                    + "{\"type\":\"entity\",\"entity\":{\"type\":\"minecraft:minecart\"},\"weight\":1,\"chance\":0},"
                    + "{\"type\":\"item\",\"item\":{\"id\":\"minecraft:stick\"},\"weight\":0}]}]}"));
            index.put(pollenOnly, index.get(custom));
            MutationRecipes.Snapshot local = MutationRecipes.prepare(index);
            index.put(custom, json("{\"type\":\"resourcefulbees:mutation\",\"mutations\":[]}"));
            MutationRecipes.publish(MutationRecipes.prepare(index)); // Test-only world shadow; isolated classloader.
            Map<ResourceLocation, MutationRecipes.Recipe> live = MutationRecipes.all();
            assertFalse(live.get(custom).active());
            assertTrue(live.get(pollenOnly).active());

            List<MutationView.Row> rows = MutationView.rows(local.effectiveRules(), Arrays.asList(
                    withRule(defaults, "coal", custom), withRule(defaults, "beeper", custom), withRule(defaults, "unregistered", custom)));
            assertSame(live, MutationRecipes.all());
            assertEquals(4, rows.size()); // Two active bees x two positive-weight rows; no pollen-only or unregistered row.
            for (MutationView.Row row : rows) {
                assertEquals(custom, row.recipe);
                assertEquals(4, row.limit);
                assertEquals(3, row.input.decoded.itemPredicateCount);
                assertEquals(.4D, row.input.decoded.chance, 0D);
                assertEquals(4D, row.totalWeight, 0D);
                ItemStack display = row.input.itemStack();
                assertSame(Items.PAPER, display.getItem());
                display.setCount(60);
                assertEquals(1, row.input.itemStack().getCount());
                if (row.output.decoded.type == ActionType.FLUID) {
                    FluidStack fluid = row.output.fluidStack();
                    assertSame(FluidRegistry.WATER, fluid.getFluid());
                    fluid.amount = 0;
                    assertEquals(Fluid.BUCKET_VOLUME, row.output.fluidStack().amount);
                    assertEquals(.75D, row.selectionShare(), 0D);
                    assertEquals(.1875D, row.afterInput(), 0D);
                } else {
                    assertEquals(new ResourceLocation("minecraft:minecart"), row.output.decoded.id);
                    assertNull(row.output.entity);
                    assertFalse(row.output.hasIngredient()); // No spawn egg, barrier, or artificial model.
                    assertEquals(.25D, row.selectionShare(), 0D);
                    assertEquals(0D, row.afterInput(), 0D);
                }
            }
            assertThrows(UnsupportedOperationException.class, () -> rows.clear());
        }

        private static BundledDefaults bootstrap() throws IOException {
            Bootstrap.register();
            BundledDefaults defaults = BundledDefaults.load(true, false);
            BeeContent.load(defaults);
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            return defaults;
        }

        private static List<MutationView.Row> bee(List<MutationView.Row> rows, String name) {
            ResourceLocation id = PortContent.id(name + "_bee");
            return rows.stream().filter(row -> row.bee.equals(id)).collect(Collectors.toList());
        }

        private static BeeDefinition withRule(BundledDefaults defaults, String bee, ResourceLocation rule) {
            return BeeDefinition.decode(defaults, PortContent.id(bee + "_bee"),
                    json("{\"resourcefulbees:mutation/v1\":{\"mutation\":\"" + rule + "\",\"count\":4}}"));
        }

        private static ResourceLocation recipe(String name) { return PortContent.id("mutations/" + name); }
        private static JsonObject json(String value) { return new JsonParser().parse(value).getAsJsonObject(); }

        private static Map<ResourceLocation, JsonObject> shadowExcept(String... names) throws IOException {
            // Bare JUnit has no FFD registry lifecycle. Leave selected pinned inputs to the real decoder.
            Map<ResourceLocation, JsonObject> index = new HashMap<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    Checks.class.getResourceAsStream("/resourcefulbees-port/mutations/index.txt"), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    if (line.isEmpty()) continue;
                    String name = line.substring(0, line.length() - 5);
                    if (!Arrays.asList(names).contains(name)) index.put(recipe(name), json("{\"type\":\"minecraft:crafting_shaped\"}"));
                }
            }
            return index;
        }
    }
}
