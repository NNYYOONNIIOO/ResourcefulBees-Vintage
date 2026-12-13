package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient.JarMatch;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class BreederDisplayWireTest {
    private static final ResourceLocation RECIPE = new ResourceLocation("r", "apiary/cross");
    private static final ResourceLocation AMBER = new ResourceLocation("a", "amber");
    private static final ResourceLocation BLUE = new ResourceLocation("b", "wild/blue");
    private static final ResourceLocation CHILD = new ResourceLocation("c", "child");
    private static final ResourceLocation PARENT_HINT = new ResourceLocation("v", "models/parent");
    private static final ResourceLocation CHILD_HINT = new ResourceLocation("v", "models/child");

    @BeforeClass public static void registerVanillaItems() {
        Bootstrap.register();
    }

    @Test public void roundTripsOrderedRowsAndResolvedSlots() throws IOException {
        List<BreederDisplay> expected = rows();
        JsonArray wire = new JsonParser().parse(BreederDisplayWire.encode(expected).toString()).getAsJsonArray();
        assertFalse(wire.get(0).getAsJsonObject().getAsJsonObject("second").has("display_entity"));
        assertFalse(wire.get(1).getAsJsonObject().has("child_display_entity"));
        List<BreederDisplay> actual = BreederDisplayWire.decode(wire);
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < actual.size(); ++i) assertRow(expected.get(i), actual.get(i));
        assertThrows(UnsupportedOperationException.class, actual::clear);
        assertTrue(BreederDisplayWire.decode(BreederDisplayWire.encode(Collections.emptyList())).isEmpty());
    }

    @Test public void missingAlternativeDoesNotHideRowOrRenormalizeSiblingWeights() throws IOException {
        List<BreederDisplay> expected = rows();
        JsonArray wire = BreederDisplayWire.encode(expected);
        JsonObject first = wire.get(0).getAsJsonObject(), second = wire.get(1).getAsJsonObject();
        JsonArray feed = first.getAsJsonObject("first").getAsJsonObject("feed").getAsJsonArray("items");
        feed.set(1, unavailableItem(expected.get(0).first.feed.amount));
        second.add("child", unavailableItem(1));

        List<BreederDisplay> actual = BreederDisplayWire.decode(wire);
        assertEquals(1, actual.size());
        BreederDisplay original = expected.get(0), retained = actual.get(0);
        List<ItemStack> originalFeed = original.first.feed.stacks();
        ResolvedIngredient filtered = new ResolvedIngredient(original.first.feed.amount,
                Arrays.asList(originalFeed.get(0), originalFeed.get(2)), JarMatch.NONE, Collections.emptyList());
        BreederDisplay.Parent parent = new BreederDisplay.Parent(original.first.jar, filtered, original.first.returnItem(),
                original.first.displayEntity);
        assertRow(new BreederDisplay(original.recipe, parent, original.second, original.extra, original.child(),
                original.childBee, original.weight, original.totalWeight, original.chance, original.childDisplayEntity), retained);
    }

    @Test public void unavailableReturnIsNotAnAbsentReturnAndRequiredSlotsCannotBeEmpty() throws IOException {
        List<BreederDisplay> expected = rows();
        JsonArray wire = BreederDisplayWire.encode(expected);
        wire.get(0).getAsJsonObject().getAsJsonObject("first").add("return", unavailableItem(expected.get(0).first.feed.amount));
        wire.get(1).getAsJsonObject().getAsJsonObject("first").remove("return");
        List<BreederDisplay> kept = BreederDisplayWire.decode(wire);
        assertEquals(1, kept.size());
        assertStack(expected.get(1).child(), kept.get(0).child());
        assertTrue(kept.get(0).first.returnItem().isEmpty());
        assertEquals(expected.get(1).totalWeight, kept.get(0).totalWeight, 0);

        JsonArray missingExtra = BreederDisplayWire.encode(expected);
        missingExtra.get(0).getAsJsonObject().getAsJsonObject("extra").getAsJsonArray("items").set(0, unavailableItem(1));
        List<BreederDisplay> rest = BreederDisplayWire.decode(missingExtra);
        assertEquals(1, rest.size());
        assertRow(expected.get(1), rest.get(0));
    }

    @Test public void rejectsInvalidSelectionDataEvenWhenAChildIsUnavailable() throws IOException {
        JsonArray wire = BreederDisplayWire.encode(rows());
        JsonObject row = wire.get(0).getAsJsonObject();
        row.add("child", unavailableItem(1));
        for (Number invalid : Arrays.<Number>asList(0, -1, 3, Double.NaN)) {
            row.addProperty("weight", invalid);
            assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        }
        row.addProperty("weight", "0.625");
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        row.addProperty("weight", 0.625);
        for (Number invalid : Arrays.<Number>asList(0.5, Double.POSITIVE_INFINITY)) {
            row.addProperty("total_weight", invalid);
            assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        }
        row.addProperty("total_weight", 2.5);
        for (double invalid : new double[] {-0.01, 1.01, Double.NEGATIVE_INFINITY}) {
            row.addProperty("chance", invalid);
            assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        }
    }

    @Test public void rejectsMalformedRecipeChildAndCaptureIds() throws IOException {
        JsonArray wire = BreederDisplayWire.encode(rows());
        JsonObject row = wire.get(0).getAsJsonObject();
        for (String invalid : Arrays.asList("no_namespace", "r:", "r:bad:separator", "r:MixedCase")) {
            row.addProperty("recipe", invalid);
            assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        }
        row.addProperty("recipe", RECIPE.toString());
        row.addProperty("child_bee", "c:bad child");
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        row.addProperty("child_bee", CHILD.toString());
        row.getAsJsonObject("first").add("return", unavailableItem(5));
        row.getAsJsonObject("second").getAsJsonObject("jar").getAsJsonArray("captured_bees")
                .set(0, new JsonPrimitive("#b:not_an_id"));
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
    }

    @Test public void visualHintAndActualChildBeeAreIndependentlyOptional() throws IOException {
        List<BreederDisplay> input = rows();
        BreederDisplay jar = input.get(0), ordinary = input.get(1);
        List<BreederDisplay> expected = Arrays.asList(
                new BreederDisplay(jar.recipe, jar.first, jar.second, jar.extra, jar.child(), jar.childBee,
                        jar.weight, jar.totalWeight, jar.chance),
                new BreederDisplay(ordinary.recipe, ordinary.first, ordinary.second, ordinary.extra, ordinary.child(), null,
                        ordinary.weight, ordinary.totalWeight, ordinary.chance, CHILD_HINT));
        List<BreederDisplay> decoded = BreederDisplayWire.decode(BreederDisplayWire.encode(expected));
        assertEquals(2, decoded.size());
        assertRow(expected.get(0), decoded.get(0));
        assertRow(expected.get(1), decoded.get(1));
    }

    @Test public void rejectsMalformedVisualHintsRatherThanTreatingThemAsAbsent() throws IOException {
        JsonArray wire = BreederDisplayWire.encode(rows());
        JsonObject row = wire.get(0).getAsJsonObject();
        row.addProperty("child_display_entity", "v:");
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        row.remove("child_display_entity");
        row.getAsJsonObject("second").addProperty("display_entity", "wrong:format:here");
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
    }

    @Test public void freeFeedRoundTripsAndLegacyReadersCanStillUseThePositiveRows() throws IOException {
        JsonArray wire = wireWithZeroFeed();
        List<BreederDisplay> actual = BreederDisplayWire.decode(new JsonParser().parse(wire.toString()).getAsJsonArray());
        // Even the unmodified v8 reader must keep the positive sibling, rather than reject the snapshot.
        assertRow(rows().get(1), actual.get(actual.size() - 1));
        assertEquals(2, actual.size());
        BreederDisplay.Parent zero = actual.get(0).first;
        assertEquals(0, zero.feed.amount);
        assertTrue(zero.returnItem().isEmpty());
        List<ItemStack> items = zero.feed.stacks();
        assertEquals(2, items.size());
        assertStack(dye(1, 12, "blue feed"), items.get(0));
        assertStack(dye(1, 9, "pink feed"), items.get(1));
        assertParent(rows().get(0).second, actual.get(0).second);
        assertEquals(wire, BreederDisplayWire.encode(actual));

        // v8 peers without the extension see an unavailable feed slot and skip only that row.
        wire.get(0).getAsJsonObject().getAsJsonObject("first").getAsJsonObject("feed").remove("zero_feed_items");
        List<BreederDisplay> legacy = BreederDisplayWire.decode(wire);
        assertEquals(1, legacy.size());
        assertRow(rows().get(1), legacy.get(0));
    }

    @Test public void dropsMissingFreeFeedAlternativesWithoutDroppingAnAvailableOne() throws IOException {
        JsonArray wire = wireWithZeroFeed();
        JsonArray items = wire.get(0).getAsJsonObject().getAsJsonObject("first").getAsJsonObject("feed")
                .getAsJsonArray("zero_feed_items");
        items.set(0, unavailableItem(1));
        List<BreederDisplay> actual = BreederDisplayWire.decode(wire);
        assertEquals(2, actual.size());
        assertEquals(0, actual.get(0).first.feed.amount);
        List<ItemStack> kept = actual.get(0).first.feed.stacks();
        assertEquals(1, kept.size());
        assertStack(dye(1, 9, "pink feed"), kept.get(0));
        items.set(1, unavailableItem(1));
        actual = BreederDisplayWire.decode(wire);
        assertEquals(1, actual.size());
        assertRow(rows().get(1), actual.get(0));
    }

    @Test public void rejectsFreeFeedWithMismatchedCountsSlotsOrReturn() throws IOException {
        JsonArray wire = wireWithZeroFeed();
        JsonObject row = wire.get(0).getAsJsonObject(), parent = row.getAsJsonObject("first");
        JsonObject feed = parent.getAsJsonObject("feed");
        JsonArray items = feed.getAsJsonArray("zero_feed_items");
        JsonElement item = items.get(0);
        items.set(0, new JsonPrimitive(WorldResourceView.writeItem(dye(2, 12, "bad count"))));
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        items.set(0, unavailableItem(0));
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        items.set(0, item);
        for (int amount : new int[]{0, -1, 2, 65}) {
            feed.addProperty("amount", amount);
            assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        }
        feed.addProperty("amount", 1);
        feed.getAsJsonArray("items").add(item);
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        feed.getAsJsonArray("items").remove(0);
        feed.addProperty("zero_feed_items", true);
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        feed.add("zero_feed_items", items);
        parent.add("return", unavailableItem(1));
        assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
        parent.remove("return");
        JsonObject jar = parent.getAsJsonObject("jar"), extra = row.getAsJsonObject("extra");
        for (JsonObject nonFeed : Arrays.asList(jar, extra)) {
            JsonElement legacyItems = nonFeed.get("items");
            nonFeed.add("items", new JsonArray());
            nonFeed.add("zero_feed_items", items);
            assertThrows(IOException.class, () -> BreederDisplayWire.decode(wire));
            nonFeed.remove("zero_feed_items");
            nonFeed.add("items", legacyItems);
        }
    }

    private static JsonArray wireWithZeroFeed() throws IOException {
        JsonArray wire = BreederDisplayWire.encode(rows());
        JsonObject parent = wire.get(0).getAsJsonObject().getAsJsonObject("first");
        JsonObject feed = parent.getAsJsonObject("feed");
        feed.addProperty("amount", 1);
        feed.add("items", new JsonArray());
        JsonArray items = new JsonArray();
        items.add(WorldResourceView.writeItem(dye(1, 12, "blue feed")));
        items.add(WorldResourceView.writeItem(dye(1, 9, "pink feed")));
        feed.add("zero_feed_items", items);
        parent.remove("return");
        return wire;
    }

    // Vanilla stand-ins keep the codec test independent of local bee registration, recipes and tags.
    private static List<BreederDisplay> rows() {
        ResolvedIngredient exact = new ResolvedIngredient(1, Collections.singletonList(new ItemStack(Items.GLASS_BOTTLE)),
                JarMatch.EXACT_CAPTURE, Collections.singletonList(AMBER));
        ResolvedIngredient any = new ResolvedIngredient(1, Collections.singletonList(new ItemStack(Items.GLASS_BOTTLE)),
                JarMatch.ANY_CAPTURE, Arrays.asList(BLUE, AMBER));
        ResolvedIngredient feed = new ResolvedIngredient(5, Arrays.asList(dye(5, 12, "blue feed"), dye(5, 2, "green feed"),
                dye(5, 9, "pink feed")), JarMatch.NONE, Collections.emptyList());
        BreederDisplay.Parent first = new BreederDisplay.Parent(exact, feed, dye(5, 4, "exact leftover"), PARENT_HINT);
        BreederDisplay.Parent second = new BreederDisplay.Parent(any, new ResolvedIngredient(2,
                Collections.singletonList(new ItemStack(Items.BREAD, 2)), JarMatch.NONE, Collections.emptyList()), ItemStack.EMPTY);
        ResolvedIngredient extra = new ResolvedIngredient(1, Collections.singletonList(new ItemStack(Items.GLASS_BOTTLE)),
                JarMatch.ANY_JAR, Collections.emptyList());
        return Arrays.asList(new BreederDisplay(RECIPE, first, second, extra, dye(1, 13, "server child"), CHILD,
                        0.625, 2.5, 0.8, CHILD_HINT),
                new BreederDisplay(RECIPE, first, second, extra, new ItemStack(Items.APPLE), null, 1.875, 2.5, 0.15));
    }

    private static ItemStack dye(int count, int meta, String marker) {
        ItemStack item = new ItemStack(Items.DYE, count, meta);
        NBTTagCompound data = new NBTTagCompound();
        data.setString("marker", marker);
        data.setIntArray("colors", new int[] { 0x804020, 0x204080 });
        item.setTagInfo("WireTest", data);
        return item;
    }

    private static JsonPrimitive unavailableItem(int count) throws IOException {
        NBTTagCompound tag = new ItemStack(Items.DYE).writeToNBT(new NBTTagCompound());
        tag.setString("id", "rb_wire_test:server_only_item");
        tag.setInteger("DisplayCount", count);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.write(tag, new DataOutputStream(bytes));
        return new JsonPrimitive(Base64.getEncoder().encodeToString(bytes.toByteArray()));
    }

    private static void assertRow(BreederDisplay expected, BreederDisplay actual) {
        assertEquals(expected.recipe, actual.recipe);
        assertParent(expected.first, actual.first);
        assertParent(expected.second, actual.second);
        assertIngredient(expected.extra, actual.extra);
        assertStack(expected.child(), actual.child());
        assertEquals(expected.childBee, actual.childBee);
        assertEquals(expected.childDisplayEntity, actual.childDisplayEntity);
        assertEquals(expected.weight, actual.weight, 0);
        assertEquals(expected.totalWeight, actual.totalWeight, 0);
        assertEquals(expected.selectionShare(), actual.selectionShare(), 0);
        assertEquals(expected.chance, actual.chance, 0);
    }

    private static void assertParent(BreederDisplay.Parent expected, BreederDisplay.Parent actual) {
        assertIngredient(expected.jar, actual.jar);
        assertIngredient(expected.feed, actual.feed);
        assertStack(expected.returnItem(), actual.returnItem());
        assertEquals(expected.displayEntity, actual.displayEntity);
    }

    private static void assertIngredient(ResolvedIngredient expected, ResolvedIngredient actual) {
        assertEquals(expected.amount, actual.amount);
        assertEquals(expected.jarMatch, actual.jarMatch);
        assertEquals(expected.capturedBees, actual.capturedBees);
        List<ItemStack> want = expected.stacks(), got = actual.stacks();
        assertEquals(want.size(), got.size());
        for (int i = 0; i < want.size(); ++i) assertStack(want.get(i), got.get(i));
    }

    private static void assertStack(ItemStack expected, ItemStack actual) {
        assertTrue("Expected " + expected + " with " + expected.getTagCompound() + ", got " + actual
                + " with " + actual.getTagCompound(), ItemStack.areItemStacksEqual(expected, actual));
    }
}
