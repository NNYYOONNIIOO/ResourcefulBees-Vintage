package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class CentrifugeDisplayTagsTest {
    private static final ResourceLocation ID = new ResourceLocation("test", "pool");
    private static final ResourceLocation TAG = new ResourceLocation("test", "fuel");

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void displayUsesTheResolvedTagAndTheRealIntersectionAndDifferencePredicate() throws Exception {
        RecipeItemTags tags = tags("coal", "charcoal", "stick");
        JsonObject recipe = recipe("{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":{"
                + "\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":[\"#test:fuel\",[\"minecraft:coal\",\"minecraft:charcoal\"]]},"
                + "\"subtracted\":\"minecraft:coal\"}");
        CentrifugeRecipes.Prepared active = CentrifugeRecipes.current();
        CentrifugeRecipes.Prepared prepared = CentrifugeRecipes.prepare(Collections.singletonMap(ID, recipe), tags);
        assertSame(active, CentrifugeRecipes.current());
        List<ItemStack> tagStacks = tags.displayStacks(TAG);
        assertEquals(3, tagStacks.size());
        tagStacks.get(1).setCount(0);
        assertTrue(tags.ingredient(TAG).test(new ItemStack(Items.COAL, 1, 1)));
        CentrifugeDisplay row = display(prepared);
        assertEquals(1, row.inputs().size());
        assertSame(Items.COAL, row.inputs().get(0).getItem());
        assertEquals(1, row.inputs().get(0).getMetadata());
        assertEquals(2, row.inputs().get(0).getCount());
        row.inputs().get(0).setCount(0);
        assertEquals(2, row.inputs().get(0).getCount());

        CentrifugeRecipes.Prepared emptied = CentrifugeRecipes.prepare(Collections.singletonMap(ID, recipe), tags("coal"));
        assertTrue(emptied.ids().contains(ID));
        assertFalse(emptied.displayRecipes().stream().anyMatch(r -> r.id().equals(ID)));
        assertEquals(1, display(prepared).inputs().get(0).getMetadata());
    }

    @Test public void displayKeepsFirstThreePoolsAndWeightsByExactOutcome() throws Exception {
        JsonObject recipe = recipe("{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":[\"#test:fuel\",\"minecraft:charcoal\"]}");
        CentrifugeDisplay row = display(CentrifugeRecipes.prepare(Collections.singletonMap(ID, recipe), tags("charcoal", "coal")));
        assertEquals(2, row.inputs().size()); // Keep tag order, without the repeated charcoal alternative.
        assertEquals(1, row.inputs().get(0).getMetadata());
        assertEquals(0, row.inputs().get(1).getMetadata());
        assertEquals(3, row.itemPools().size());
        CentrifugeDisplay.Pool<ItemStack> items = row.itemPools().get(0);
        assertEquals(.5, items.chance(), 0);
        assertEquals(.5, items.weightOf(new ItemStack(Items.BRICK, 3)), 0); // two indistinguishable entries add
        assertEquals(.5, items.weightOf(new ItemStack(Items.BRICK, 1)), 0); // count distinguishes outcomes
        assertEquals(0, items.weightOf(new ItemStack(Items.BRICK, 2)), 0);
        items.stacks().get(0).setCount(0);
        assertEquals(3, items.stacks().get(0).getCount());
        CentrifugeDisplay.Pool<FluidStack> fluids = row.fluidPools().get(0);
        assertEquals(0, fluids.chance(), 0);
        assertEquals(25, fluids.stacks().get(0).amount);
        assertEquals(.75, fluids.weightOf(new FluidStack(FluidRegistry.WATER, 75)), 0);
        fluids.stacks().get(0).amount = 0;
        assertEquals(25, fluids.stacks().get(0).amount);
        assertThrows(UnsupportedOperationException.class, () -> fluids.weights().clear());
    }

    @Test public void customItemDisplayUsesThePreparedTagAndSurvivesTheExistingWire() throws Exception {
        JsonObject recipe = recipe("{\"neoforge:ingredient_type\":\"neoforge:custom_display\",\"base\":\"#test:fuel\","
                + "\"display\":{\"type\":\"minecraft:item\",\"item\":\"minecraft:charcoal\"}}");
        Map<ResourceLocation, JsonObject> resources = Collections.singletonMap(ID, recipe);
        CentrifugeDisplay row = display(CentrifugeRecipes.prepare(resources, tags("coal", "charcoal")));
        List<CentrifugeDisplay> decoded = CentrifugeDisplayWire.decode(CentrifugeDisplayWire.encode(Collections.singletonList(row)));
        assertEquals(1, decoded.size());
        CentrifugeDisplay result = decoded.get(0);
        assertEquals(ID, result.id());
        assertEquals(1, result.inputs().size());
        assertTrue(ItemStack.areItemStacksEqual(new ItemStack(Items.COAL, 2, 1), result.previewInput()));
        assertEquals(row.itemPools().get(0).weights(), result.itemPools().get(0).weights());
        assertEquals(row.fluidPools().get(0).chance(), result.fluidPools().get(0).chance(), 0);

        CentrifugeRecipes.Prepared changed = CentrifugeRecipes.prepare(resources, tags("coal"));
        assertTrue(changed.ids().contains(ID));
        assertFalse(changed.displayRecipes().stream().anyMatch(r -> ID.equals(r.id())));
    }

    @Test public void literalOutputNameRoundTripsAsStackNbt() throws Exception {
        // Check a regular name and worst-case modified UTF-8 at the supported length limit.
        for (String name : Arrays.asList("Kiln Charcoal \u2605 \ud83d\udc1d", String.join("", Collections.nCopies(4096, "\u2605")))) {
            JsonObject recipe = new JsonParser().parse("{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"minecraft:stick\","
                    + "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":\"minecraft:charcoal\",\"count\":2,"
                    + "\"components\":{\"minecraft:custom_name\":\"" + name + "\"}}}]}]}").getAsJsonObject();
            CentrifugeDisplay row = display(CentrifugeRecipes.prepare(Collections.singletonMap(ID, recipe)));
            List<CentrifugeDisplay> decoded = CentrifugeDisplayWire.decode(CentrifugeDisplayWire.encode(Collections.singletonList(row)));
            assertEquals(1, decoded.size());
            assertEquals(ID, decoded.get(0).id());
            ItemStack expected = new ItemStack(Items.COAL, 2, 1).setStackDisplayName(name);
            assertTrue(ItemStack.areItemStacksEqual(expected, row.itemPools().get(0).stacks().get(0)));
            CentrifugeDisplay.Pool<ItemStack> roundTripped = decoded.get(0).itemPools().get(0);
            assertTrue(ItemStack.areItemStacksEqual(expected, roundTripped.stacks().get(0)));
            assertEquals(1, roundTripped.weightOf(expected), 0);
        }
    }

    @Test public void boundedOutputLoreRoundTripsAsStackNbtWithMaxNameAndCustomData() throws Exception {
        String name = String.join("", Collections.nCopies(4096, "\u2605")); // 12 KiB in modified UTF-8
        String data = String.join("", Collections.nCopies(2038, "x")); // 2048-byte NBT compound with key a
        String line = String.join("", Collections.nCopies(505, "\u754c"));
        String start = "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"minecraft:stick\","
                + "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":\"minecraft:charcoal\",\"count\":2,"
                + "\"components\":{\"custom_name\":\"" + name + "\",\"custom_data\":{\"a\":\"" + data + "\"},"
                + "\"minecraft:lore\":[\"" + line + "\",\"";
        String end = "\"]}}}]}]}";
        // Standalone lore compound: 16 bytes of framing, 2 per string, and 505*3+1 bytes of text.
        CentrifugeDisplay row = display(CentrifugeRecipes.prepare(Collections.singletonMap(ID,
                new JsonParser().parse(start + "a" + end).getAsJsonObject())));
        CentrifugeDisplay decoded = CentrifugeDisplayWire.decode(CentrifugeDisplayWire.encode(Collections.singletonList(row))).get(0);
        ItemStack expected = row.itemPools().get(0).stacks().get(0);
        ItemStack actual = decoded.itemPools().get(0).stacks().get(0);
        assertTrue(ItemStack.areItemStacksEqual(expected, actual));
        assertEquals(name, actual.getDisplayName());
        assertEquals(data, actual.getSubCompound("minecraft:custom_data").getString("a"));
        NBTTagList lines = actual.getSubCompound("display").getTagList("Lore", 8);
        assertEquals(2, lines.tagCount());
        assertEquals(line, lines.getStringTagAt(0));
        assertEquals("a", lines.getStringTagAt(1));
        assertThrows(IOException.class, () -> CentrifugeRecipes.prepare(Collections.singletonMap(ID,
                new JsonParser().parse(start + "ab" + end).getAsJsonObject())));
    }

    private static CentrifugeDisplay display(CentrifugeRecipes.Prepared prepared) {
        return prepared.displayRecipes().stream().filter(r -> r.id().equals(ID)).findFirst().get();
    }

    private static RecipeItemTags tags(String... names) throws Exception {
        List<ResourceLocation> items = Arrays.stream(names).map(ResourceLocation::new).collect(java.util.stream.Collectors.toList());
        Map<ResourceLocation, List<ResourceLocation>> builtin = Collections.singletonMap(TAG, items);
        return RecipeItemTags.projected(Collections.emptyMap(), builtin, LegacyItemIds::resolveItem, file -> false);
    }

    private static JsonObject recipe(String ingredient) {
        return new JsonParser().parse("{\"type\":\"resourcefulbees:centrifuge\",\"inputAmount\":2,\"ingredient\":" + ingredient
                + ",\"itemOutputs\":[{\"chance\":0.5,\"pool\":[{\"item\":{\"id\":\"minecraft:brick\",\"count\":3},\"weight\":1},"
                + "{\"item\":{\"id\":\"minecraft:brick\",\"count\":3},\"weight\":2},{\"item\":\"minecraft:brick\",\"weight\":3}]},"
                + "{\"pool\":[{\"item\":\"minecraft:apple\"}]},{\"pool\":[{\"item\":\"minecraft:stick\"}]},"
                + "{\"pool\":[{\"item\":\"minecraft:paper\"}]}],\"fluidOutputs\":[{\"chance\":0,\"pool\":["
                + "{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":25}},"
                + "{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":75},\"weight\":3}]}]}").getAsJsonObject();
    }
}
