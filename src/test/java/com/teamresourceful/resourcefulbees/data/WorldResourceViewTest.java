package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionUtils;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class WorldResourceViewTest {
    private static final ResourceLocation MARKER = new ResourceLocation("rbtest", "marker");
    private static final ResourceLocation TAG = new ResourceLocation("rbtest", "tag");
    private static final ResourceLocation CATALYST = new ResourceLocation("minecraft", "sculk_catalyst");
    private static final ResourceLocation BEE = new ResourceLocation("farmers_future_delight", "bee");

    @Test public void roundTripsAtomicReadOnlyViews() throws IOException {
        FluidStack output = new FluidStack(FluidRegistry.WATER, 431);
        FlowHiveDisplay input = new FlowHiveDisplay(MARKER, Collections.singleton(BEE), output);
        output.amount = 1;
        Bootstrap.register();
        ItemStack stack = new ItemStack(Items.DYE, 5, 4).setStackDisplayName("exact preview");
        HiveDisplay hive = new HiveDisplay(MARKER, BEE, true, 3, stack);
        stack.setCount(2);
        byte[] packet = WorldResourceView.encode(traits(), Collections.singletonMap(TAG, Collections.singleton(CATALYST)),
                Collections.singletonMap(TAG, Collections.singleton(BEE)), Collections.singletonList(input),
                Collections.singletonList(hive), MachineDisplays.EMPTY, Collections.emptyMap());
        WorldResourceView view = WorldResourceView.decode(packet);
        assertTrue(view.traits.traitIds().contains(MARKER));
        assertEquals(Collections.singleton(CATALYST), view.flowerTags.get(TAG));
        assertEquals(Collections.singleton(BEE), view.entityTags.get(TAG));
        FlowHiveDisplay flow = view.flowHives.get(0);
        assertEquals(MARKER, flow.id);
        assertEquals(Collections.singleton(BEE), flow.bees);
        assertSame(FluidRegistry.WATER, flow.output().getFluid());
        assertEquals(431, flow.output().amount);
        HiveDisplay projected = view.hives.get(0);
        assertEquals(MARKER, projected.recipe);
        assertEquals(BEE, projected.bee);
        assertEquals(3, projected.tier);
        assertTrue(projected.apiary);
        assertSame(Items.DYE, projected.output().getItem());
        assertEquals(4, projected.output().getMetadata());
        assertEquals(5, projected.output().getCount());
        assertEquals("exact preview", projected.output().getDisplayName());
        projected.output().setCount(1);
        assertEquals(5, projected.output().getCount());
        flow.output().amount = 2;
        assertEquals(431, flow.output().amount);
    }

    @Test public void flowHiveFluidTagPreservesExactTypedDataAndIsolation() throws IOException {
        NBTTagCompound custom = new NBTTagCompound();
        custom.setString("batch", "gold");
        custom.setLong("serial", 9007199254740993L);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("minecraft:custom_data", custom);
        FluidStack output = new FluidStack(FluidRegistry.WATER, 431, tag);
        FlowHiveDisplay display = new FlowHiveDisplay(MARKER, Collections.singleton(BEE), output);
        output.tag.getCompoundTag("minecraft:custom_data").setString("batch", "mutated source");
        byte[] packet = WorldResourceView.encode(traits(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.singletonList(display), Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap());
        FlowHiveDisplay received = WorldResourceView.decode(packet).flowHives.get(0);
        FluidStack first = received.output();
        assertSame(FluidRegistry.WATER, first.getFluid());
        assertEquals(431, first.amount);
        assertTrue(first.tag != null && first.tag.hasKey("minecraft:custom_data", 10));
        NBTTagCompound decoded = first.tag.getCompoundTag("minecraft:custom_data");
        assertEquals("gold", decoded.getString("batch"));
        assertTrue(decoded.hasKey("serial", 4));
        assertEquals(9007199254740993L, decoded.getLong("serial"));
        decoded.setLong("serial", 0);
        assertEquals(9007199254740993L, received.output().tag.getCompoundTag("minecraft:custom_data").getLong("serial"));
    }

    @Test public void olderFlowHiveRowsStayUntaggedAndMalformedNewTagsFail() throws IOException {
        String legacy = "{\"flower_tags\":{},\"entity_tags\":{},\"flow_hives\":[{\"id\":\"rbtest:marker\","
                + "\"bees\":[\"minecraft:bee\"],\"fluid\":\"water\",\"amount\":431}],\"hives\":[],"
                + "\"machines\":{\"solidifications\":[],\"honey_fuels\":[],\"centrifuges\":[],\"breeding\":[]},\"mutations\":[]}";
        assertNull(WorldResourceView.decode(framed(legacy)).flowHives.get(0).output().tag);
        String key = "\"amount\":431";
        reject(framed(legacy.replace(key, key + ",\"fluid_tag\":[]")));
        reject(framed(legacy.replace(key, key + ",\"fluid_tag\":\"%%%\"")));
    }

    @Test public void rejectsBadFramingAndNonIntegralOutput() throws IOException {
        byte[] empty = WorldResourceView.encode(traits(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyList(), Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap());
        reject(new byte[WorldResourceView.MAX_PACKET_BYTES + 1]);
        reject(Arrays.copyOf(empty, empty.length - 1));
        reject(ByteBuffer.wrap(empty.clone()).putInt(7).array());
        reject(ByteBuffer.wrap(empty.clone()).putInt(4, Integer.MAX_VALUE).array());
        reject(framed("{\"flower_tags\":{},\"entity_tags\":{},\"flow_hives\":[{\"id\":\"rbtest:marker\",\"bees\":[\"minecraft:bee\"],"
                + "\"fluid\":\"water\",\"amount\":1.5}]}"));
    }

    @Test public void absentClientFluidDoesNotInventRecipeOrInvalidateTraits() throws IOException {
        WorldResourceView view = WorldResourceView.decode(framed("{\"flower_tags\":{},\"entity_tags\":{},\"flow_hives\":[{\"id\":\"rbtest:marker\","
                + "\"bees\":[\"minecraft:bee\"],\"fluid\":\"rbtest:not_registered\",\"amount\":15}],\"hives\":[],\"machines\":{\"solidifications\":[],\"honey_fuels\":[],\"centrifuges\":[],\"breeding\":[]},\"mutations\":[]}"));
        assertTrue(view.flowHives.isEmpty());
        assertFalse(view.traits.traitIds().isEmpty());
    }

    @Test public void thermalRowsPreserveAllAlternativesExactOutputsAndFuelRates() throws IOException {
        Bootstrap.register();
        ItemStack preview = new ItemStack(Items.DYE, 247, 4).setStackDisplayName("decoded output");
        MachineDisplays.Solidification solid = new MachineDisplays.Solidification(MARKER,
                new LinkedHashSet<>(Arrays.asList(FluidRegistry.WATER, FluidRegistry.LAVA)), 723, preview);
        preview.setCount(1);
        MachineDisplays input = new MachineDisplays(Collections.singletonList(solid), Arrays.asList(
                new MachineDisplays.HoneyFuel(MARKER, Collections.singleton(FluidRegistry.LAVA), 40, 0),
                new MachineDisplays.HoneyFuel(TAG, Collections.singleton(FluidRegistry.LAVA), 79, 14)),
                Collections.emptyList(), Collections.emptyList());
        WorldResourceView r = WorldResourceView.decode(WorldResourceView.encode(traits(), Collections.emptyMap(),
                Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(), input, Collections.emptyMap()));
        MachineDisplays.Solidification decoded = r.machines.solidifications.get(0);
        assertEquals(723, decoded.amount);
        assertTrue(decoded.fluids.containsAll(Arrays.asList(FluidRegistry.WATER, FluidRegistry.LAVA)));
        ItemStack result = decoded.result();
        assertSame(Items.DYE, result.getItem());
        assertEquals(247, result.getCount());
        assertEquals(4, result.getMetadata());
        assertEquals("decoded output", result.getDisplayName());
        result.setCount(1);
        assertEquals(247, decoded.result().getCount());
        assertEquals(2, r.machines.honeyFuels.size());
        assertEquals(0, r.machines.honeyFuels.get(0).drain);
        assertEquals(79, r.machines.honeyFuels.get(1).energy);
        assertEquals(14, r.machines.honeyFuels.get(1).drain);
    }

    @Test public void machineViewRejectsInvalidNumbersButSkipsUnavailableFluidWithoutSubstitution() throws IOException {
        String unknown = "{\"id\":\"rbtest:marker\",\"fluids\":[\"not_loaded_9963505\"],\"energy\":19,\"drain\":3}";
        assertTrue(MachineDisplays.decode(new JsonParser().parse("{\"solidifications\":[],\"honey_fuels\":[" + unknown + "],\"centrifuges\":[],\"breeding\":[]}")
                .getAsJsonObject()).honeyFuels.isEmpty());
        reject(framed("{\"flower_tags\":{},\"entity_tags\":{},\"flow_hives\":[],\"hives\":[],\"machines\":{\"solidifications\":[],"
                + "\"honey_fuels\":[" + unknown.replace("\"drain\":3", "\"drain\":-1") + "],\"centrifuges\":[],\"breeding\":[]},\"mutations\":[]}"));
    }

    @Test public void centrifugeRoundTripKeepsOrderedPoolsExactStacksAndIndependentProbabilities() throws IOException {
        Bootstrap.register();
        CentrifugeDisplay row = centrifuge(MARKER);
        MachineDisplays machines = centrifuges(row);
        WorldResourceView view = WorldResourceView.decode(WorldResourceView.encode(traits(), Collections.emptyMap(),
                Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(), machines, Collections.emptyMap()));
        CentrifugeDisplay result = view.machines.centrifuges.get(0);
        assertEquals(MARKER, result.id());
        assertSame(Items.DYE, result.inputs().get(0).getItem());
        assertSame(Items.STICK, result.inputs().get(1).getItem());
        assertEquals(4, result.inputs().get(0).getMetadata());
        assertEquals(245, result.inputs().get(0).getCount());
        assertEquals("centrifuge input", result.inputs().get(0).getDisplayName());
        assertEquals(2, result.itemPools().size());
        CentrifugeDisplay.Pool<ItemStack> second = result.itemPools().get(1);
        assertEquals(.25, second.chance(), 0);
        assertEquals(Arrays.asList(1d, 3d), second.weights());
        assertEquals(3, second.stacks().get(1).getCount());
        assertEquals("processed", second.stacks().get(1).getDisplayName());
        assertEquals(.75, second.weightOf(second.stacks().get(1)), 0);
        assertEquals(0, result.itemPools().get(0).chance(), 0);
        CentrifugeDisplay.Pool<FluidStack> fluid = result.fluidPools().get(0);
        assertEquals(.6, fluid.chance(), 0);
        assertEquals(Arrays.asList(2d, 3d), fluid.weights());
        assertTrue(fluid.stacks().get(0).isFluidStackIdentical(row.fluidPools().get(0).stacks().get(0)));
        FluidStack displayed = fluid.stacks().get(1);
        assertSame(FluidRegistry.WATER, displayed.getFluid());
        assertEquals(243, displayed.amount);
        assertEquals("infusion", displayed.tag.getString("rbtest"));
        assertEquals(.6, fluid.weightOf(displayed), 0);
        displayed.tag.setString("rbtest", "changed the display copy");
        assertEquals("infusion", fluid.stacks().get(1).tag.getString("rbtest"));
    }

    @Test public void centrifugeUnknownOutcomesHideTheRowRatherThanChangingAnyPoolOdds() throws IOException {
        Bootstrap.register();
        CentrifugeDisplay recipe = centrifuge(MARKER), another = centrifuge(TAG);
        JsonObject machines = centrifuges(recipe, another).encode();
        JsonArray rows = machines.getAsJsonArray("centrifuges");
        JsonObject unknownFluid = firstEntry(rows.get(0).getAsJsonObject(), "fluids").getAsJsonObject("stack");
        unknownFluid.addProperty("fluid", "rbtest:not_registered");
        NBTTagCompound notInstalled = new ItemStack(Items.STICK).writeToNBT(new NBTTagCompound());
        notInstalled.setString("id", "rbtest:not_installed");
        notInstalled.setInteger("DisplayCount", 245);
        JsonArray inputs = rows.get(1).getAsJsonObject().getAsJsonArray("inputs");
        inputs.set(1, new JsonPrimitive(WorldResourceView.writeNbt(notInstalled)));
        WorldResourceView view = WorldResourceView.decode(framed(machineFrame(machines)));
        assertTrue(view.traits.traitIds().contains(MARKER));
        assertEquals(1, view.machines.centrifuges.size());
        assertEquals(TAG, view.machines.centrifuges.get(0).id());
        assertEquals(1, view.machines.centrifuges.get(0).inputs().size());
        assertEquals(.6, view.machines.centrifuges.get(0).fluidPools().get(0).chance(), 0);

        firstEntry(rows.get(1).getAsJsonObject(), "items").addProperty("stack", WorldResourceView.writeNbt(notInstalled));
        assertTrue(WorldResourceView.decode(framed(machineFrame(machines))).machines.centrifuges.isEmpty());
    }

    @Test public void centrifugeRejectsBrokenWeightedPoolsAndOversizedStackTags() throws IOException {
        Bootstrap.register();
        CentrifugeDisplay row = centrifuge(MARKER);
        JsonObject machines = centrifuges(row).encode();
        JsonObject recipe = machines.getAsJsonArray("centrifuges").get(0).getAsJsonObject();
        firstEntry(recipe, "items").addProperty("weight", 0);
        reject(framed(machineFrame(machines)));
        firstEntry(recipe, "items").addProperty("weight", 2);
        recipe.getAsJsonArray("fluids").get(0).getAsJsonObject().addProperty("chance", 1.2);
        reject(framed(machineFrame(machines)));
        recipe.getAsJsonArray("fluids").get(0).getAsJsonObject().addProperty("chance", 1);
        machines.getAsJsonArray("centrifuges").add(recipe);
        reject(framed(machineFrame(machines)));

        FluidStack longNbt = new FluidStack(FluidRegistry.WATER, 2, new NBTTagCompound());
        longNbt.tag.setByteArray("oversized", new byte[16384]);
        CentrifugeDisplay invalid = new CentrifugeDisplay(TAG, row.inputs(), Collections.emptyList(),
                Collections.singletonList(CentrifugeDisplay.Pool.fluids(1, Collections.singletonList(longNbt), Collections.singletonList(1d))));
        try {
            CentrifugeDisplayWire.encode(Collections.singletonList(invalid));
            fail("Oversized fluid NBT was serialized");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("too large"));
        }
    }

    @Test public void rejectedBreederSectionDoesNotPublishAPartialClientGeneration() throws IOException {
        Bootstrap.register();
        ResolvedIngredient input = new ResolvedIngredient(1, Collections.singletonList(new ItemStack(Items.STICK)),
                ResolvedIngredient.JarMatch.NONE, Collections.emptyList());
        BreederDisplay.Parent parent = new BreederDisplay.Parent(input, input, ItemStack.EMPTY);
        BreederDisplay child = new BreederDisplay(MARKER, parent, parent, input, new ItemStack(Items.EMERALD), null, 2, 5, .25);
        MachineDisplays machines = new MachineDisplays(Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.singletonList(child));
        byte[] valid = WorldResourceView.encode(traits(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyList(), Collections.emptyList(), machines, Collections.emptyMap());
        JsonObject malformed = machines.encode();
        malformed.getAsJsonArray("breeding").get(0).getAsJsonObject().addProperty("weight", 6);

        try {
            assertTrue(BeeTraitRuntime.applyClient(valid));
            BeeTraitData old = BeeTraitRuntime.current(true);
            assertFalse(BeeTraitRuntime.applyClient(framed(machineFrame(malformed))));
            assertSame(old, BeeTraitRuntime.current(true));
            BreederDisplay retained = BeeTraitRuntime.clientBreeding().get(0);
            assertEquals(MARKER, retained.recipe);
            assertEquals(.4, retained.selectionShare(), 0);
            assertEquals(.25, retained.chance, 0);
        } finally {
            BeeTraitRuntime.clearClient();
        }
        assertFalse(BeeTraitRuntime.clientBreeding().stream().anyMatch(row -> MARKER.equals(row.recipe)));
    }

    @Test public void mutationsUseTheOriginalServerBindingsAndWeightsInTheSharedFrame() throws IOException {
        Bootstrap.register();
        ActionView input = new ActionView(ActionType.BLOCK, new ResourceLocation("minecraft", "diorite"), .8, 1,
                Blocks.STONE.getStateFromMeta(3), true, null, null, -1, null, false, null);
        ActionView first = new ActionView(ActionType.ITEM, new ResourceLocation("minecraft", "emerald"), .25, 2,
                null, false, null, Items.EMERALD, 4, null, false, null);
        ActionView second = new ActionView(ActionType.ITEM, new ResourceLocation("minecraft", "paper"), 1, 3,
                null, false, null, Items.PAPER, -1, null, false, null);
        RuleView rule = new RuleView(input, Arrays.asList(first, second), 5);
        byte[] valid = WorldResourceView.encode(traits(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyList(), Collections.emptyList(), MachineDisplays.EMPTY,
                Collections.singletonMap(TAG, Collections.singletonList(rule)));
        try {
            assertTrue(BeeTraitRuntime.applyClient(valid));
            assertTrue(BeeTraitRuntime.current(true).traitIds().contains(MARKER));
            RuleView view = BeeTraitRuntime.clientMutations().get(TAG).get(0);
            assertEquals(new ResourceLocation("minecraft", "diorite"), view.input.id);
            assertEquals(Blocks.STONE.getRegistryName(), view.input.registryId());
            assertSame(Blocks.STONE.getStateFromMeta(3), view.input.state);
            assertEquals(.8, view.input.chance, 0);
            assertEquals(5, view.totalWeight, 0);
            assertSame(Items.EMERALD, view.outputs.get(0).item);
            assertEquals(4, view.outputs.get(0).itemPredicateCount);
            assertEquals(.25, view.outputs.get(0).chance, 0);
            assertSame(Items.PAPER, view.outputs.get(1).item);
        } finally {
            BeeTraitRuntime.clearClient();
        }
        assertFalse(BeeTraitRuntime.clientMutations().containsKey(TAG));
    }

    @Test public void beeFoodRoundTripKeepsOrderSubtypeAndSpeciesIdentityOnTheClientOnly() throws IOException {
        Bootstrap.register();
        ResourceLocation flowers = new ResourceLocation("minecraft", "flowers");
        BeeSelector selector = BeeSelector.read(new JsonPrimitive("#minecraft:flowers"), null);
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1), orchid = new ItemStack(Blocks.RED_FLOWER, 1, 1);
        ItemStack cow = new ItemStack(Items.SPAWN_EGG);
        ResourceLocation cowId = new ResourceLocation("minecraft", "cow");
        ItemMonsterPlacer.applyEntityIdToItemStack(cow, cowId);
        ItemStack pig = new ItemStack(Items.SPAWN_EGG);
        ItemMonsterPlacer.applyEntityIdToItemStack(pig, new ResourceLocation("minecraft", "pig"));
        ItemStack dandelion = new ItemStack(Blocks.YELLOW_FLOWER);
        try {
            assertTrue(BeeTraitRuntime.applyClient(foodFrame(Collections.singletonMap(flowers, Arrays.asList(charcoal, cow, orchid)))));
            List<ItemStack> display = LegacyBeeIngredients.feedDisplayItems(selector);
            assertEquals(3, display.size());
            assertTrue(ItemStack.areItemStacksEqual(charcoal, display.get(0)));
            assertTrue(ItemStack.areItemStacksEqual(cow, display.get(1)));
            assertTrue(ItemStack.areItemStacksEqual(orchid, display.get(2)));
            assertTrue(LegacyBeeIngredients.isFeed(selector, new ItemStack(Items.COAL, 9, 1), true));
            assertFalse(LegacyBeeIngredients.isFeed(selector, new ItemStack(Items.COAL), true));
            assertTrue(LegacyBeeIngredients.isFeed(selector, cow, true));
            assertFalse(LegacyBeeIngredients.isFeed(selector, pig, true));
            assertFalse(LegacyBeeIngredients.isFeed(selector, dandelion, true));
            assertTrue(LegacyBeeIngredients.isFeed(selector, dandelion, false));
            assertFalse(LegacyBeeIngredients.isFeed(selector, cow, false));
            assertFalse(LegacyBeeIngredients.isFeed(selector, charcoal, false));
            display.get(0).setCount(7);
            display.get(1).setTagCompound(pig.getTagCompound());
            List<ItemStack> retained = LegacyBeeIngredients.feedDisplayItems(selector);
            assertEquals(1, retained.get(0).getCount());
            assertEquals(cowId, ItemMonsterPlacer.getNamedIdFrom(retained.get(1)));
        } finally {
            BeeTraitRuntime.clearClient();
        }
        assertTrue(LegacyBeeIngredients.isFeed(selector, dandelion, true));
        assertFalse(LegacyBeeIngredients.isFeed(selector, charcoal, true));
        assertTrue(ItemStack.areItemStacksEqual(dandelion, LegacyBeeIngredients.feedDisplayItems(selector).get(0)));
    }

    @Test public void absentExtensionIsDifferentFromAuthoritativeEmptyMissingOrUnavailableFood() throws IOException {
        Bootstrap.register();
        ResourceLocation flowers = new ResourceLocation("minecraft", "flowers");
        BeeSelector selector = BeeSelector.read(new JsonPrimitive("#minecraft:flowers"), null);
        NBTTagCompound absentItem = new NBTTagCompound();
        absentItem.setString("id", "rbtest:unavailable");
        absentItem.setInteger("DisplayCount", 1);
        JsonObject unavailable = new JsonObject();
        JsonArray entries = new JsonArray();
        entries.add(new JsonPrimitive(WorldResourceView.writeNbt(absentItem)));
        unavailable.add(flowers.toString(), entries);
        byte[] oldServer = foodFrame(null);
        assertNull(WorldResourceView.decode(oldServer).foodTags);
        ItemStack dandelion = new ItemStack(Blocks.YELLOW_FLOWER);
        try {
            for (byte[] frame : Arrays.asList(foodFrame(Collections.emptyMap()),
                    foodFrame(Collections.singletonMap(flowers, Collections.emptyList())), framed(foodTail(unavailable.toString())))) {
                assertTrue(BeeTraitRuntime.applyClient(frame));
                assertFalse(LegacyBeeIngredients.isFeed(selector, dandelion, true));
                assertTrue(LegacyBeeIngredients.feedDisplayItems(selector).isEmpty());
            }
            assertTrue(BeeTraitRuntime.applyClient(oldServer));
            assertTrue(LegacyBeeIngredients.isFeed(selector, dandelion, true));
        } finally {
            BeeTraitRuntime.clearClient();
        }
    }

    @Test public void malformedFoodExtensionRejectsTheWholeGeneration() throws IOException {
        Bootstrap.register();
        ResourceLocation flowers = new ResourceLocation("minecraft", "flowers");
        BeeSelector selector = BeeSelector.read(new JsonPrimitive("#minecraft:flowers"), null);
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        JsonArray invalidCount = new JsonArray();
        invalidCount.add(new JsonPrimitive(WorldResourceView.writeItem(new ItemStack(Items.COAL, 2, 1))));
        JsonObject excessive = new JsonObject();
        excessive.add(flowers.toString(), invalidCount);
        try {
            assertTrue(BeeTraitRuntime.applyClient(foodFrame(Collections.singletonMap(flowers, Collections.singletonList(charcoal)))));
            BeeTraitData current = BeeTraitRuntime.current(true);
            for (String bad : Arrays.asList("[]", "null", "{\"flowers\":[]}", "{\"minecraft:flowers\":[3]}",
                    "{\"minecraft:flowers\":[\"bad base64!\"]}", excessive.toString())) {
                assertFalse(bad, BeeTraitRuntime.applyClient(framed(foodTail(bad))));
                assertSame(current, BeeTraitRuntime.current(true));
                assertTrue(LegacyBeeIngredients.isFeed(selector, charcoal, true));
                assertEquals(1, LegacyBeeIngredients.feedDisplayItems(selector).size());
            }
        } finally {
            BeeTraitRuntime.clearClient();
        }
    }

    @Test public void brewingProjectionReplacesTheClientIndexAlongWithItsProjectedRows() throws IOException {
        Bootstrap.register();
        BeeTraitRuntime.clearClient();
        BrewingRecipeView bundled = BeeTraitRuntime.clientBrewing();
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        ItemStack stick = new ItemStack(Items.STICK);
        ItemStack input = PotionUtils.addPotionToItemStack(new ItemStack(Items.LINGERING_POTION), PotionTypes.AWKWARD);
        ItemStack output = PotionUtils.addPotionToItemStack(new ItemStack(Items.LINGERING_POTION), PotionTypes.SWIFTNESS)
                .setStackDisplayName("Measured infusion");
        BrewingRecipeView first = new BrewingRecipeView(Collections.singletonList(charcoal), Collections.singletonList(
                new BrewingRecipeView.Row(MARKER, input, output, Collections.singletonList(charcoal))));
        BrewingRecipeView next = new BrewingRecipeView(Collections.singletonList(stick), Collections.emptyList());
        byte[] absent = brewingFrame(null);
        assertNull(WorldResourceView.decode(absent).brewing);
        try {
            assertTrue(BeeTraitRuntime.applyClient(brewingFrame(first)));
            BrewingRecipeView decoded = BeeTraitRuntime.clientBrewing();
            assertTrue(decoded.admits(charcoal));
            assertTrue("slot index is an item-holder set", decoded.admits(new ItemStack(Items.COAL)));
            assertFalse(decoded.admits(stick));
            BrewingRecipeView.Row row = decoded.rows().get(0);
            assertEquals(MARKER, row.id);
            assertEquals(1, row.reagents().get(0).getMetadata());
            assertSame(Items.LINGERING_POTION, row.output().getItem());
            assertSame(PotionTypes.AWKWARD, PotionUtils.getPotionFromItem(row.input()));
            assertSame(PotionTypes.SWIFTNESS, PotionUtils.getPotionFromItem(row.output()));
            row.output().setStackDisplayName("modified client copy");
            assertEquals("Measured infusion", row.output().getDisplayName());

            assertTrue(BeeTraitRuntime.applyClient(brewingFrame(next)));
            assertFalse(BeeTraitRuntime.clientBrewing().admits(charcoal));
            assertTrue(BeeTraitRuntime.clientBrewing().admits(stick));
            assertTrue(BeeTraitRuntime.clientBrewing().rows().isEmpty());
            assertTrue(BeeTraitRuntime.applyClient(brewingFrame(BrewingRecipeView.EMPTY)));
            assertSame(BrewingRecipeView.EMPTY, BeeTraitRuntime.clientBrewing());
            assertTrue(BeeTraitRuntime.applyClient(absent));
            assertSame(bundled, BeeTraitRuntime.clientBrewing());
            assertTrue(BeeTraitRuntime.applyClient(brewingFrame(first)));
        } finally {
            BeeTraitRuntime.clearClient();
        }
        assertSame(bundled, BeeTraitRuntime.clientBrewing());
    }

    @Test public void aMalformedBrewingSectionCannotPartiallyPublishTheFrame() throws IOException {
        Bootstrap.register();
        ItemStack stick = new ItemStack(Items.STICK);
        ItemStack input = PotionUtils.addPotionToItemStack(new ItemStack(Items.POTIONITEM), PotionTypes.AWKWARD);
        ItemStack output = PotionUtils.addPotionToItemStack(new ItemStack(Items.POTIONITEM), PotionTypes.SWIFTNESS);
        BrewingRecipeView view = new BrewingRecipeView(Collections.singletonList(stick), Collections.singletonList(
                new BrewingRecipeView.Row(MARKER, input, output, Collections.singletonList(stick))));
        JsonObject unindexed = view.encode();
        unindexed.add("reagents", new JsonArray());
        JsonObject badCount = view.encode();
        badCount.getAsJsonArray("rows").get(0).getAsJsonObject().addProperty("input",
                WorldResourceView.writeItem(new ItemStack(Items.POTIONITEM, 2)));
        String base = machineFrame(MachineDisplays.EMPTY.encode());
        try {
            assertTrue(BeeTraitRuntime.applyClient(brewingFrame(view)));
            BeeTraitData oldTraits = BeeTraitRuntime.current(true);
            BrewingRecipeView oldBrewing = BeeTraitRuntime.clientBrewing();
            for (String bad : Arrays.asList("null", "{}", "[]", unindexed.toString(), badCount.toString())) {
                assertFalse(bad, BeeTraitRuntime.applyClient(framed(base.substring(0, base.length() - 1)
                        + ",\"brewing\":" + bad + "}")));
                assertSame(oldTraits, BeeTraitRuntime.current(true));
                assertSame(oldBrewing, BeeTraitRuntime.clientBrewing());
            }
        } finally {
            BeeTraitRuntime.clearClient();
        }
    }

    private static byte[] brewingFrame(BrewingRecipeView brewing) throws IOException {
        return WorldResourceView.encode(traits(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap(), null, null, brewing);
    }

    private static byte[] foodFrame(Map<ResourceLocation, List<ItemStack>> foodTags) throws IOException {
        return WorldResourceView.encode(traits(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap(), foodTags);
    }

    private static String foodTail(String field) throws IOException {
        String base = machineFrame(MachineDisplays.EMPTY.encode());
        return base.substring(0, base.length() - 1) + ",\"bee_food_tags\":" + field + "}";
    }

    private static CentrifugeDisplay centrifuge(ResourceLocation id) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("rbtest", "infusion");
        List<CentrifugeDisplay.Pool<ItemStack>> items = Arrays.asList(
                CentrifugeDisplay.Pool.items(0, Collections.singletonList(new ItemStack(Items.EMERALD)), Collections.singletonList(2d)),
                CentrifugeDisplay.Pool.items(.25, Arrays.asList(new ItemStack(Items.COAL), new ItemStack(Items.COAL, 3).setStackDisplayName("processed")),
                        Arrays.asList(1d, 3d)));
        return new CentrifugeDisplay(id, Arrays.asList(new ItemStack(Items.DYE, 245, 4).setStackDisplayName("centrifuge input"),
                new ItemStack(Items.STICK, 245)), items, Collections.singletonList(CentrifugeDisplay.Pool.fluids(.6,
                Arrays.asList(new FluidStack(FluidRegistry.WATER, 110), new FluidStack(FluidRegistry.WATER, 243, tag)), Arrays.asList(2d, 3d))));
    }

    private static String machineFrame(JsonObject machines) {
        return "{\"flower_tags\":{},\"entity_tags\":{},\"flow_hives\":[],\"hives\":[],\"mutations\":[],\"machines\":" + machines + "}";
    }

    private static MachineDisplays centrifuges(CentrifugeDisplay... displays) {
        return new MachineDisplays(Collections.emptyList(), Collections.emptyList(), Arrays.asList(displays), Collections.emptyList());
    }

    private static JsonObject firstEntry(JsonObject row, String pools) {
        return row.getAsJsonArray(pools).get(0).getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject();
    }

    private static byte[] framed(String json) throws IOException {
        byte[] traits = traits().packet(), tail = json.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(8 + traits.length + tail.length).putInt(8).putInt(traits.length).put(traits).put(tail).array();
    }

    private static BeeTraitData traits() throws IOException {
        return BeeTraitData.fromPacket("{\"traits\":{\"rbtest:marker\":{}},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
    }

    private static void reject(byte[] packet) {
        try {
            WorldResourceView.decode(packet);
            fail("Invalid view was accepted");
        } catch (IOException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }
}
