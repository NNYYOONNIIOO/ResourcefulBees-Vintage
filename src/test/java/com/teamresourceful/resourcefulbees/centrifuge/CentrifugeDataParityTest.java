package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import static org.junit.Assert.*;

public class CentrifugeDataParityTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void setUp() throws Throwable {
        // Register the jar and FFD bee without changing the other suites' Forge registries.
        isolated = new URLClassLoader(((URLClassLoader) CentrifugeDataParityTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void tearDown() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void nestedEmptyPatchKeepsTheLegacySubtypeInMatchingAndJei() throws Throwable { run("nestedComponents"); }
    @Test public void finiteItemHolderSetsIncludeTagsWithoutWideningRawArrays() throws Throwable { run("holderSets"); }
    @Test public void compoundUsesItsLegacyAliasIfThePrimaryListHasAnInvalidShape() throws Throwable { run("compoundAlias"); }
    @Test public void capturedJarUsesTheLegacySpeciesAndDoesNotAdvertiseAFakeInput() throws Throwable { run("capturedJar"); }
    @Test public void unmappedPredicatesAndExplicitBadProbabilityStillRejectTheFile() throws Throwable { run("invalidInput"); }
    @Test public void customItemDisplayDoesNotReplaceTheBasePredicate() throws Throwable { run("customItemDisplay"); }
    @Test public void nonmatchingOrUnavailableItemDisplayHidesOnlyTheRow() throws Throwable { run("hiddenCustomItemDisplay"); }
    @Test public void customDisplayRejectsUnsupportedShapesAndBases() throws Throwable { run("invalidCustomDisplay"); }
    @Test public void omittedItemAndFluidOddsAgreeBetweenRollsAndTheJeiDeclaration() throws Throwable { run("defaultOdds"); }

    @Test public void literalOutputNameSurvivesBindingAndRolls() throws Throwable { run("namedOutput"); }
    @Test public void plainTextComponentObjectOutputNameSurvivesBindingAndRolls() throws Throwable { run("namedOutputTextObject"); }
    @Test public void outputRepairCostPreservesThePinnedCodecAndPlainName() throws Throwable { run("repairCostOutput"); }
    @Test public void damageAndUnbreakableReachWeightedRollsAndTheJeiDeclaration() throws Throwable { run("wearOutput"); }
    @Test public void opaqueCustomDataAndNonwearDamageDoNotOverwriteLegacyFields() throws Throwable { run("customDataOutput"); }
    @Test public void snbtOutputPreservesTypesAndOpaqueNestedData() throws Throwable { run("snbtOutput"); }
    @Test public void namedUnicodeSnbtMatchesLiteralOutputIdentity() throws Throwable { run("namedUnicodeSnbtOutput"); }
    @Test public void boundedSnbtOutputKeepsEmptyAndAbsentDistinct() throws Throwable { run("boundedSnbtOutput"); }
    @Test public void invalidSnbtDoesNotPublishAnyCandidate() throws Throwable { run("invalidSnbtOutput"); }
    @Test public void literalOutputLoreSurvivesRollsAndUsesTheNativeTooltip() throws Throwable { run("loreOutput"); }
    @Test public void outputLoreRejectsUnsupportedLinesAndPatchesBeforePublication() throws Throwable { run("invalidLoreOutput"); }
    @Test public void outputProjectionRejectsLossyOrUnsupportedPatchesBeforePublication() throws Throwable { run("invalidNewOutputComponents"); }
    @Test public void otherOutputComponentPatchesStillReject() throws Throwable { run("invalidOutputComponents"); }

    private static void run(String method) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(method).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation ID = new ResourceLocation("r67", "centrifuge/data_parity");
        private static final String COAL = "\"minecraft:coal\"", CHARCOAL = "\"minecraft:charcoal\"";
        private static final String STICK = "\"minecraft:stick\"", JAR = "\"resourcefulbees:bee_jar\"";
        private static final String ANY_CAPTURE = "{\"neoforge:ingredient_type\":" + JAR + "}";
        private static final String BEE_CAPTURE = "{\"neoforge:ingredient_type\":" + JAR + ",\"id\":\"minecraft:bee\"}";
        private static final String HYBRID = "r95:wear_subtype", LONG_WEAR = "r95:long_wear";
        private static final String ITEM_OUTPUT = "\"itemOutputs\":[{\"pool\":[{\"item\":\"minecraft:brick\"}]}]";

        public static void register() {
            Bootstrap.register();
            Item hybrid = new Item() {
                { setHasSubtypes(true); }
            };
            ForgeRegistries.ITEMS.register(hybrid.setMaxDamage(100).setRegistryName(HYBRID));
            ForgeRegistries.ITEMS.register(new Item().setMaxDamage(50000).setRegistryName(LONG_WEAR));
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, FFDEntities.BEE_ID.toString())
                    .setRegistryName(FFDEntities.BEE_ID));
        }

        public static void nestedComponents() throws Exception {
            String coals = "[" + COAL + "," + CHARCOAL + "]";
            String intersection = "{\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":["
                    + components("[" + COAL + "," + CHARCOAL + "," + STICK + "]", ",\"components\":{}") + "," + coals + "]}";
            JsonObject recipe = recipe(difference(intersection, COAL), ITEM_OUTPUT);
            CentrifugeRecipes.Prepared active = CentrifugeRecipes.current();
            CentrifugeRecipes.Prepared prepared = prepare(recipe);
            assertSame(active, CentrifugeRecipes.current());
            assertEquals(ID, prepared.forManualInput(charcoal()).data.id);
            assertNull(prepared.forManualInput(new ItemStack(Items.COAL)));
            assertNull(prepared.forManualInput(new ItemStack(Items.STICK)));
            assertEquals(1, display(prepared).inputs().size());
            assertTrue(ItemStack.areItemStacksEqual(charcoal(), display(prepared).previewInput()));

            recipe.addProperty("inputAmount", 2);
            CentrifugeRecipes.Prepared multi = prepare(recipe);
            ItemStack two = charcoal();
            two.setCount(2);
            assertNull(multi.forManualInput(two));
            assertTrue(ItemStack.areItemStacksEqual(two, display(multi).previewInput()));
        }

        public static void holderSets() throws Exception {
            String either = "{\"type\":\"neoforge:or\",\"values\":[\"#c:r67_fuel\"," + STICK + "]}";
            String both = "{\"type\":\"neoforge:and\",\"values\":[" + either + ",[" + COAL + "," + CHARCOAL + "]]}";
            Predicate<ItemStack> matches = CentrifugeIngredient.read(new JsonParser().parse(components(both,
                    ",\"components\":{},\"strict\":false"))).bind(
                    id -> LegacyItemIds.inputMatch(LegacyItemIds.requireItem(id)),
                    id -> {
                        assertEquals(new ResourceLocation("c", "r67_fuel"), id);
                        return LegacyItemIds.inputMatch(charcoal());
                    });
            assertTrue(matches.test(charcoal()));
            assertFalse(matches.test(new ItemStack(Items.COAL)));
            assertFalse(matches.test(new ItemStack(Items.STICK)));

            String finite = both.replace("\"#c:r67_fuel\"", CHARCOAL);
            CentrifugeRecipes.Prepared prepared = prepare(recipe(finite, ITEM_OUTPUT));
            assertEquals(ID, prepared.forManualInput(charcoal()).data.id);
            assertEquals(1, display(prepared).inputs().size());
            assertTrue(ItemStack.areItemStacksEqual(charcoal(), display(prepared).previewInput()));

            CentrifugeRecipes.Prepared single = prepare(recipe(components(STICK, ",\"components\":{}"), ITEM_OUTPUT));
            assertNull(single.forManualInput(new ItemStack(Items.STICK)).data.ingredient);
            assertSame(Items.STICK, display(single).previewInput().getItem());
            CentrifugeRecipes.Prepared noItems = prepare(recipe(components("{\"type\":\"neoforge:and\",\"values\":[]}",
                    ",\"components\":{}"), ITEM_OUTPUT));
            assertTrue(noItems.ids().contains(ID));
            assertNull(noItems.forManualInput(new ItemStack(Items.STICK)));
            assertFalse(noItems.displayRecipes().stream().anyMatch(row -> ID.equals(row.id())));

            assertThrows(IOException.class, () -> prepare(recipe("[" + ANY_CAPTURE + "]", ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe("[\"#c:r67_fuel\"]", ITEM_OUTPUT)));
        }

        public static void compoundAlias() throws Exception {
            for (String badList : Arrays.asList("null", "[]", "{}")) {
                CentrifugeRecipes.Prepared prepared = prepare(recipe(compound(badList, "[" + STICK + "]"), ITEM_OUTPUT));
                assertEquals(ID, prepared.forManualInput(new ItemStack(Items.STICK)).data.id);
                assertSame(Items.STICK, display(prepared).previewInput().getItem());
            }
            CentrifugeRecipes.Prepared primary = prepare(recipe(compound("[" + COAL + "]", "[" + STICK + "]"), ITEM_OUTPUT));
            assertEquals(ID, primary.forManualInput(new ItemStack(Items.COAL)).data.id);
            assertNull(primary.forManualInput(new ItemStack(Items.STICK)));
            assertSame(Items.COAL, display(primary).previewInput().getItem());
        }

        public static void capturedJar() throws Exception {
            ItemBeeJar jar = BeeContainers.jar();
            ResourceLocation species = FFDEntities.BEE_ID;
            ItemStack empty = new ItemStack(jar);
            ItemStack displayOnly = jar.displayJar(species, LegacyColor.solid(0xE0C044));
            ItemStack captured = captured(jar, species);
            ItemStack other = captured(jar, new ResourceLocation("minecraft", "pig"));
            CentrifugeRecipes.Prepared exact = prepare(recipe(BEE_CAPTURE, ITEM_OUTPUT));
            assertTrue(exact.ids().contains(ID));
            assertEquals(ID, exact.forManualInput(captured).data.id);
            assertNull(exact.forManualInput(empty));
            assertNull(exact.forManualInput(displayOnly));
            assertNull(exact.forManualInput(other));
            assertFalse(exact.displayRecipes().stream().anyMatch(row -> ID.equals(row.id())));
            CentrifugeRecipes.Prepared unavailable = prepare(recipe(BEE_CAPTURE.replace("minecraft:bee", "r67:absent_bee"), ITEM_OUTPUT));
            assertTrue(unavailable.ids().contains(ID));
            assertNull(unavailable.forManualInput(captured(jar, new ResourceLocation("r67", "absent_bee"))));

            CentrifugeRecipes.Prepared wildcard = prepare(recipe(ANY_CAPTURE, ITEM_OUTPUT));
            assertEquals(ID, wildcard.forManualInput(other).data.id);
            CentrifugeRecipes.Prepared excluded = prepare(recipe(difference(JAR, ANY_CAPTURE), ITEM_OUTPUT));
            assertNull(excluded.forManualInput(captured));
            assertNull(excluded.forManualInput(other));
            assertEquals(ID, excluded.forManualInput(displayOnly).data.id);
            assertTrue(ItemStack.areItemStacksEqual(empty, display(excluded).previewInput()));
        }

        public static void invalidInput() {
            String strict = components(STICK, ",\"components\":{},\"strict\":true");
            assertThrows(IOException.class, () -> prepare(recipe(strict, ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(components(STICK, ""), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(components(STICK, ",\"components\":{},\"strict\":null"), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(components(STICK,
                    ",\"components\":{\"minecraft:damage\":0}"), ITEM_OUTPUT)));
            // A well-formed but unmappable or unresolved primary must not silently activate the alias.
            assertThrows(IOException.class, () -> prepare(recipe(compound("[" + strict + "]", "[" + STICK + "]"), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(compound("[\"r67:unavailable\"]", "[" + STICK + "]"), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(STICK, ITEM_OUTPUT.replace("\"pool\"", "\"chance\":1.1,\"pool\""))));
            assertThrows(IOException.class, () -> prepare(recipe(STICK, ITEM_OUTPUT.replace("\"item\"", "\"weight\":0,\"item\""))));
        }

        public static void customItemDisplay() throws Exception {
            String base = difference("[" + STICK + "," + COAL + "," + CHARCOAL + "]", COAL);
            CentrifugeRecipes.Prepared prepared = prepare(recipe(customDisplay(base, itemDisplay(CHARCOAL)), ITEM_OUTPUT));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(charcoal());
            assertNotNull(bound);
            assertEquals(ID, bound.data.id);
            assertSame(bound, prepared.forManualInput(new ItemStack(Items.STICK)));
            assertNull(prepared.forManualInput(new ItemStack(Items.COAL)));
            assertNull(prepared.forManualInput(new ItemStack(Items.PAPER)));
            CentrifugeDisplay row = display(prepared);
            assertEquals(1, row.inputs().size());
            assertTrue(ItemStack.areItemStacksEqual(charcoal(), row.previewInput()));
        }

        public static void hiddenCustomItemDisplay() throws Exception {
            // Coal and charcoal have the same legacy Item but distinct metadata.
            for (String display : Arrays.asList(COAL, "\"r69:unavailable\"")) {
                CentrifugeRecipes.Prepared prepared = prepare(recipe(customDisplay(CHARCOAL, itemDisplay(display)), ITEM_OUTPUT));
                assertEquals(ID, prepared.forManualInput(charcoal()).data.id);
                assertNull(prepared.forManualInput(new ItemStack(Items.COAL)));
                assertFalse(prepared.displayRecipes().stream().anyMatch(row -> ID.equals(row.id())));
            }
        }

        public static void invalidCustomDisplay() {
            String display = itemDisplay(STICK);
            String wrapper = customDisplay(STICK, display);
            assertThrows(IOException.class, () -> prepare(recipe(customDisplay(STICK, STICK), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(customDisplay(STICK, "{\"type\":\"minecraft:item\"}"), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(customDisplay(STICK,
                    "{\"type\":\"minecraft:item_stack\",\"item\":{\"id\":" + STICK + "}}"), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(customDisplay("null", display), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(customDisplay("\"r69:unavailable\"", display), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(customDisplay(
                    components(STICK, ",\"components\":{},\"strict\":true"), display), ITEM_OUTPUT)));
            assertThrows(IOException.class, () -> prepare(recipe(difference(wrapper, COAL), ITEM_OUTPUT)));
        }

        public static void defaultOdds() throws Exception {
            String outputs = "\"itemOutputs\":[{\"pool\":[{\"item\":\"minecraft:brick\"},"
                    + "{\"item\":{\"id\":\"minecraft:paper\",\"count\":2},\"weight\":3}]},"
                    + "{\"chance\":0,\"pool\":[{\"item\":\"minecraft:apple\"}]}],"
                    + "\"fluidOutputs\":[{\"pool\":[{\"fluid\":\"minecraft:water\"},"
                    + "{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":250},\"weight\":3}]}]";
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, outputs));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            CentrifugeDisplay row = display(prepared);
            CentrifugeDisplay.Pool<ItemStack> item = row.itemPools().get(0);
            CentrifugeDisplay.Pool<FluidStack> fluid = row.fluidPools().get(0);
            assertEquals(1, item.chance(), 0);
            assertEquals(1, fluid.chance(), 0);
            assertEquals(0, row.itemPools().get(1).chance(), 0);
            assertEquals(Arrays.asList(1d, 3d), item.weights());
            assertEquals(Arrays.asList(1d, 3d), fluid.weights());
            assertEquals(.25, item.weightOf(new ItemStack(Items.BRICK)), 0);
            assertEquals(.25, fluid.weightOf(new FluidStack(FluidRegistry.WATER, 1000)), 0);
            double almostOne = Math.nextDown(1d), belowQuarter = Math.nextDown(.25);
            assertTrue(ItemStack.areItemStacksEqual(item.stacks().get(0),
                    bound.item(bound.data.rollItems(sequence(almostOne, belowQuarter, 0)).get(0))));
            List<CentrifugeRecipe.Output> rolls = bound.data.rollItems(sequence(almostOne, .25, 0));
            assertEquals(1, rolls.size()); // Chance zero still cannot win with a draw of zero.
            assertTrue(ItemStack.areItemStacksEqual(item.stacks().get(1), bound.item(rolls.get(0))));
            assertTrue(fluid.stacks().get(0).isFluidStackIdentical(
                    bound.fluid(bound.data.rollFluids(sequence(almostOne, belowQuarter)).get(0))));
            assertTrue(fluid.stacks().get(1).isFluidStackIdentical(
                    bound.fluid(bound.data.rollFluids(sequence(almostOne, .25)).get(0))));
        }

        public static void namedOutput() throws Exception {
            String outputs = "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":" + CHARCOAL + ",\"count\":2,"
                    + "\"components\":{\"minecraft:custom_name\":\"Kiln Charcoal\"}}},"
                    + "{\"item\":{\"id\":" + CHARCOAL + ",\"count\":2}}]}]";
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, outputs));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            assertNotNull(bound);
            assertEquals(ID, bound.data.id);
            CentrifugeRecipe.Output roll = bound.data.rollItems(sequence(Math.nextDown(1d), 0)).get(0);
            ItemStack named = bound.item(roll);
            assertSame(Items.COAL, named.getItem());
            assertEquals(1, named.getMetadata());
            assertEquals(2, named.getCount());
            assertTrue(named.hasDisplayName());
            assertEquals("Kiln Charcoal", named.getDisplayName());
            assertEquals("Kiln Charcoal", named.getSubCompound("display").getString("Name"));

            ItemStack plain = bound.item(bound.data.rollItems(sequence(0, .5)).get(0));
            assertTrue(ItemStack.areItemStacksEqual(new ItemStack(Items.COAL, 2, 1), plain));
            CentrifugeDisplay.Pool<ItemStack> pool = display(prepared).itemPools().get(0);
            assertTrue(ItemStack.areItemStacksEqual(named, pool.stacks().get(0)));
            assertEquals(1, pool.chance(), 0);
            assertEquals(.5, pool.weightOf(named), 0);
            assertEquals(.5, pool.weightOf(plain), 0);

            named.setStackDisplayName("Changed copy");
            assertEquals("Kiln Charcoal", bound.item(roll).getDisplayName());
        }

        public static void namedOutputTextObject() throws Exception {
            String outputs = "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":" + CHARCOAL
                    + ",\"count\":2,\"components\":{\"minecraft:custom_name\":{\"text\":\"Kiln Charcoal\"}}}}]}]";
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, outputs));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            assertNotNull(bound);
            CentrifugeRecipe.Output roll = bound.data.rollItems(sequence(Math.nextDown(1d), 0)).get(0);
            ItemStack named = bound.item(roll);
            assertSame(Items.COAL, named.getItem());
            assertEquals(1, named.getMetadata());
            assertEquals(2, named.getCount());
            assertTrue(named.hasDisplayName());
            assertEquals("Kiln Charcoal", named.getDisplayName());
            assertEquals("Kiln Charcoal", named.getSubCompound("display").getString("Name"));

            CentrifugeDisplay.Pool<ItemStack> pool = display(prepared).itemPools().get(0);
            assertTrue(ItemStack.areItemStacksEqual(named, pool.stacks().get(0)));
        }

        public static void repairCostOutput() throws Exception {
            assertRepairCostOutput("minecraft:repair_cost", "5", 5);
            assertRepairCostOutput("repair_cost", "2.75", 2);
            assertRepairCostOutput(":repair_cost", "2147483647", Integer.MAX_VALUE);
            assertRepairCostOutput("minecraft:repair_cost", "4294967301", 5);
            assertRepairCostOutput("minecraft:repair_cost", "0", 0);
        }

        private static void assertRepairCostOutput(String key, String value, int expected) throws Exception {
            String outputs = "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":" + CHARCOAL + ",\"count\":2,"
                    + "\"components\":{\"" + key + "\":" + value + ",\"minecraft:custom_name\":{\"text\":\"Kiln Charcoal\"}}}}]}]";
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, outputs));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            assertNotNull(bound);
            ItemStack result = bound.item(bound.data.rollItems(sequence(0, 0)).get(0));
            assertSame(Items.COAL, result.getItem());
            assertEquals(1, result.getMetadata());
            assertEquals(2, result.getCount());
            assertEquals("Kiln Charcoal", result.getDisplayName());
            assertEquals(expected, result.getRepairCost());
            NBTTagCompound nbt = result.getTagCompound();
            assertNotNull(nbt);
            if (expected == 0) {
                assertFalse(nbt.hasKey("RepairCost"));
            } else {
                assertTrue(nbt.hasKey("RepairCost", 3)); // Legacy anvil requires TAG_Int, not any numeric NBT.
            }
            assertTrue(ItemStack.areItemStacksEqual(result, display(prepared).itemPools().get(0).stacks().get(0)));
        }

        public static void wearOutput() throws Exception {
            String outputs = "\"itemOutputs\":[{\"chance\":0.5,\"pool\":["
                    + "{\"item\":{\"id\":\"minecraft:iron_pickaxe\",\"components\":{\":damage\":2.75}}},"
                    + "{\"weight\":3,\"item\":{\"id\":\"minecraft:iron_pickaxe\",\"components\":{"
                    + "\"unbreakable\":{\"unused\":false},\"minecraft:damage\":4294967301,\"repair_cost\":3,"
                    + "\":custom_name\":{\"text\":\"Kiln tool\"}}}}]}]";
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, outputs));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            assertTrue(bound.data.rollItems(sequence(.5)).isEmpty());
            ItemStack worn = bound.item(bound.data.rollItems(sequence(.25, .1)).get(0));
            assertSame(Items.IRON_PICKAXE, worn.getItem());
            assertEquals(1, worn.getCount());
            assertEquals(2, worn.getItemDamage());
            assertTrue(worn.isItemDamaged());

            CentrifugeRecipe.Output roll = bound.data.rollItems(sequence(.25, .75)).get(0);
            ItemStack sealed = bound.item(roll);
            assertEquals(5, sealed.getItemDamage());
            assertFalse(sealed.isItemStackDamageable());
            assertTrue(sealed.getTagCompound().hasKey("Unbreakable", 1)); // TAG_Byte
            assertTrue(sealed.getTagCompound().getBoolean("Unbreakable"));
            assertEquals(3, sealed.getRepairCost());
            assertEquals("Kiln tool", sealed.getDisplayName());
            NBTTagCompound saved = sealed.writeToNBT(new NBTTagCompound());
            assertTrue(saved.hasKey("Damage", 2)); // TAG_Short
            assertTrue(ItemStack.areItemStacksEqual(sealed, new ItemStack(saved)));

            CentrifugeDisplay.Pool<ItemStack> pool = display(prepared).itemPools().get(0);
            assertEquals(.5, pool.chance(), 0);
            assertEquals(.25, pool.weightOf(worn), 0);
            assertEquals(.75, pool.weightOf(sealed), 0);
            assertTrue(ItemStack.areItemStacksEqual(sealed, pool.stacks().get(1)));
            sealed.getTagCompound().removeTag("Unbreakable");
            assertFalse(bound.item(roll).isItemStackDamageable());
        }

        public static void customDataOutput() throws Exception {
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, itemOutput(CHARCOAL,
                    "{\":custom_data\":{\"Damage\":9,\"Unbreakable\":true,\"RepairCost\":8,"
                    + "\"display\":{\"Name\":\"Not the item name\"},\"serial\":9007199254740993,\"mixed\":[1,\"one\",{\"\":3}]},"
                    + "\"damage\":0,\"custom_name\":\"Batch charcoal\"}")));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            CentrifugeRecipe.Output roll = bound.data.rollItems(sequence(0, 0)).get(0);
            ItemStack stack = bound.item(roll);
            assertSame(Items.COAL, stack.getItem());
            assertEquals(1, stack.getMetadata());
            assertEquals(2, stack.getCount());
            assertEquals("Batch charcoal", stack.getDisplayName());
            assertEquals(0, stack.getRepairCost());
            assertFalse(stack.getTagCompound().hasKey("Unbreakable"));
            assertFalse(stack.getTagCompound().hasKey("Damage"));
            assertTrue(stack.getSubCompound("resourcefulbees:template_components").hasKey("minecraft:damage", 3));
            NBTTagCompound data = stack.getSubCompound("minecraft:custom_data");
            assertEquals(9, data.getInteger("Damage"));
            assertTrue(data.getBoolean("Unbreakable"));
            assertEquals(8, data.getInteger("RepairCost"));
            assertEquals("Not the item name", data.getCompoundTag("display").getString("Name"));
            assertTrue(data.hasKey("serial", 4)); // TAG_Long, not a rounded double
            assertEquals(9007199254740993L, data.getLong("serial"));
            assertEquals(1, data.getTagList("mixed", 10).getCompoundTagAt(0).getByte(""));
            assertEquals("one", data.getTagList("mixed", 10).getCompoundTagAt(1).getString(""));
            assertEquals(3, data.getTagList("mixed", 10).getCompoundTagAt(2).getCompoundTag("").getByte(""));
            ItemStack displayed = display(prepared).itemPools().get(0).stacks().get(0);
            assertTrue(ItemStack.areItemStacksEqual(stack, displayed));
            assertTrue(ItemStack.areItemStacksEqual(stack, new ItemStack(stack.writeToNBT(new NBTTagCompound()))));
            data.setLong("serial", -1);
            assertEquals(9007199254740993L, bound.item(roll).getSubCompound("minecraft:custom_data").getLong("serial"));

            ItemStack marked = display(prepare(recipe(STICK, itemOutput(CHARCOAL, "{\"custom_data\":{}}"))))
                    .itemPools().get(0).stacks().get(0);
            assertTrue(marked.getSubCompound("minecraft:custom_data").hasNoTags());
            assertFalse(ItemStack.areItemStacksEqual(marked, new ItemStack(Items.COAL, 2, 1)));
        }

        public static void snbtOutput() throws Exception {
            String snbt = " {hex:0x10,bin:0b1010,byte:255uB,short:65_535us,int:1I,long:9007199254740993L,"
                    + "float:1.25f,double:1 e - 2D,zero:-0.0d,truth:TrUE,escaped:' A\\n\\x42\\u4E2D\\U0001F41D ',"
                    + "nested:{Damage:7,Unbreakable:true,RepairCost:9,display:{Name:'Opaque'}},"
                    + "mixed:[1b,'one',{k:2},[I;2,3],],homogeneous:[1,2],"
                    + "b:[B;-128,0xFF,0b11],i:[I;-2147483648,255ub,65535us],"
                    + "l:[L;1,0xFFFF_FFFF_FFFF_FFFF,9007199254740993L],emptyArray:[L;],"
                    + "bool:bool(-1,),uid:uuid('123e4567-e89b-12d3-a456-426614174000'),"
                    + "shortUid:uuid('\u0de7-\ua9f2-3-4-5'),dup:1,dup:2s,} ";
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, itemOutput(CHARCOAL,
                    "{\":custom_data\":" + new JsonPrimitive(snbt) + ",\"custom_name\":\"Batch charcoal\"}")));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            CentrifugeRecipe.Output roll = bound.data.rollItems(sequence(0, 0)).get(0);
            ItemStack stack = bound.item(roll);
            assertEquals(1, stack.getMetadata());
            assertEquals(2, stack.getCount());
            assertEquals("Batch charcoal", stack.getDisplayName());
            assertEquals(0, stack.getRepairCost());
            assertFalse(stack.getTagCompound().hasKey("Unbreakable"));
            NBTTagCompound data = stack.getSubCompound("minecraft:custom_data");
            assertTrue(data.hasKey("hex", 3));
            assertEquals(16, data.getInteger("hex"));
            assertEquals(10, data.getInteger("bin"));
            assertTrue(data.hasKey("byte", 1));
            assertEquals(-1, data.getByte("byte"));
            assertTrue(data.hasKey("short", 2));
            assertEquals(-1, data.getShort("short"));
            assertTrue(data.hasKey("int", 3));
            assertTrue(data.hasKey("long", 4));
            assertEquals(9007199254740993L, data.getLong("long"));
            assertTrue(data.hasKey("float", 5));
            assertEquals(1.25f, data.getFloat("float"), 0);
            assertTrue(data.hasKey("double", 6));
            assertEquals(.01, data.getDouble("double"), 0);
            assertEquals(0L, Double.doubleToRawLongBits(data.getDouble("zero")));
            assertEquals(1, data.getByte("truth"));
            assertEquals(" A\nB\u4e2d\ud83d\udc1d ", data.getString("escaped"));
            assertEquals("Opaque", data.getCompoundTag("nested").getCompoundTag("display").getString("Name"));
            NBTTagList mixed = data.getTagList("mixed", 10);
            assertEquals(4, mixed.tagCount());
            assertTrue(mixed.getCompoundTagAt(0).hasKey("", 1));
            assertEquals("one", mixed.getCompoundTagAt(1).getString(""));
            assertEquals(2, mixed.getCompoundTagAt(2).getInteger("k"));
            assertArrayEquals(new int[]{2, 3}, mixed.getCompoundTagAt(3).getIntArray(""));
            assertEquals(2, data.getTagList("homogeneous", 3).tagCount());
            assertArrayEquals(new byte[]{-128, -1, 3}, data.getByteArray("b"));
            assertArrayEquals(new int[]{Integer.MIN_VALUE, -1, -1}, data.getIntArray("i"));
            assertEquals(new NBTTagLongArray(new long[]{1L, -1L, 9007199254740993L}), data.getTag("l"));
            assertEquals(new NBTTagLongArray(new long[0]), data.getTag("emptyArray"));
            assertEquals(1, data.getByte("bool"));
            assertArrayEquals(new int[]{306070887, -392490285, -1537850778, 337068032}, data.getIntArray("uid"));
            assertArrayEquals(new int[]{1, 131075, 262144, 5}, data.getIntArray("shortUid"));
            assertEquals(2, data.getShort("dup"));
            CentrifugeDisplay.Pool<ItemStack> pool = display(prepared).itemPools().get(0);
            assertTrue(ItemStack.areItemStacksEqual(stack, pool.stacks().get(0)));
            data.getCompoundTag("nested").removeTag("display");
            pool.stacks().get(0).getSubCompound("minecraft:custom_data").removeTag("mixed");
            assertTrue(bound.item(roll).getSubCompound("minecraft:custom_data").getCompoundTag("nested").hasKey("display"));
            assertTrue(pool.stacks().get(0).getSubCompound("minecraft:custom_data").hasKey("mixed"));
        }

        public static void namedUnicodeSnbtOutput() throws Exception {
            String snbt = "{'\\N{  lAtIn CAPITAL letter A  }':\"\\N{MELTING FACE}\\N{FACE WITH BAGS UNDER EYES}\\N{UP-POINTING GO-KART}\","
                    + "blocks:'\\N{HANGUL SYLLABLES AC00}\\N{CJK UNIFIED IDEOGRAPHS EXTENSION I 2EBF0}',"
                    + "spacing:'\\\t N\t{ Latin small letter i \t } stay',literal:'\\\\N{MELTING FACE}',"
                    + "'\\N{LATIN SMALL LETTER X}':1,x:7,nul:'\\N{NULL}',surrogate:'\\N{HIGH SURROGATES D800}'}";
            CentrifugeRecipes.Prepared prepared = prepare(snbtRecipe(snbt));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            assertNotNull(bound);
            CentrifugeRecipe.Output roll = bound.data.rollItems(sequence(0, 0)).get(0);
            ItemStack named = bound.item(roll);
            ItemStack expected = display(prepare(snbtRecipe("{A:'\\U0001FAE0\\U0001FAE9\\U0001CC00',"
                    + "blocks:'\uac00\\U0002EBF0',spacing:'i stay',literal:'\\\\N{MELTING FACE}',x:7,nul:'\\x00',surrogate:'\\ud800'}")))
                    .itemPools().get(0).stacks().get(0);
            assertTrue(ItemStack.areItemStacksEqual(expected, named));
            assertTrue(ItemStack.areItemStacksEqual(expected, display(prepared).itemPools().get(0).stacks().get(0)));
            assertEquals(1, named.getMetadata()); // charcoal remains the coal subtype

            // A supplementary character occupies six bytes in the legacy modified UTF-8 payload.
            String atByteCap = String.join("", Collections.nCopies(339, "\\N{MELTING FACE}")) + "abcd";
            ItemStack largest = display(prepare(snbtRecipe("{s:'" + atByteCap + "'}"))).itemPools().get(0).stacks().get(0);
            String value = largest.getSubCompound("minecraft:custom_data").getString("s");
            assertEquals(0x1fae0, value.codePointAt(0));
            assertEquals(339 * 2 + 4, value.length());
        }

        public static void boundedSnbtOutput() throws Exception {
            ItemStack empty = display(prepare(snbtRecipe("{}"))).itemPools().get(0).stacks().get(0);
            ItemStack absent = display(prepare(recipe(STICK, itemOutput(CHARCOAL, "{}")))).itemPools().get(0).stacks().get(0);
            assertTrue(empty.getSubCompound("minecraft:custom_data").hasNoTags());
            assertFalse(ItemStack.areItemStackTagsEqual(empty, absent));
            String atByteCap = String.join("", Collections.nCopies(2038, "\\U00000061"));
            ItemStack largest = display(prepare(snbtRecipe("{s:'" + atByteCap + "'}"))).itemPools().get(0).stacks().get(0);
            assertEquals(2038, largest.getSubCompound("minecraft:custom_data").getString("s").length());
            assertNotNull(prepare(snbtRecipe(nestedSnbtList(31)))); // root to scalar: 32 levels
        }

        public static void invalidSnbtOutput() throws Exception {
            CentrifugeRecipes.Prepared previous = CentrifugeRecipes.current();
            CentrifugeRecipes.Prepared active = prepare(recipe(STICK, ITEM_OUTPUT));
            CentrifugeRecipes.publish(active);
            try {
                for (String snbt : Arrays.asList("[]", "{ok:1} trailing", "{'':2}", "{ok:12ticks}", "{ok:01}",
                        "{ok:2147483648}", "{ok:128b}", "{ok:-1ub}", "{ok:1e400}", "{ok:0x}", "{ok:1_}",
                        "{ok:[B;1s]}", "{ok:[I;4L]}", "{ok:[I;true]}", "{ok:bool('true')}", "{ok:unknown(1)}",
                        "{ok:uuid('no')}", "{ok:\u180e1}", "{ok:'\\q'}", "{ok:'\\U00110000'}",
                        "{ok:'\\N{}'}", "{ok:'\\N{NOT AN ASSIGNED NAME}'}", "{ok:'\\N{MELTING FACE'}",
                        "{ok:'\\N{MELTING_FACE}'}", "{ok:'\\N{\tMELTING FACE}'}", "{ok:'\\N{MELTING FACE\u180e}'}",
                        "{ok:'\\N{MELTING  FACE}'}", "{ok:'\\N{LINE FEED}'}", "{ok:'\\N{CJK UNIFIED IDEOGRAPH-4E00}'}",
                        "{ok:'\\N{CJK UNIFIED IDEOGRAPHS 04E00}'}", "{ok:'\\N{CJK UNIFIED IDEOGRAPHS 2EBF0}'}",
                        "{s:'" + String.join("", Collections.nCopies(339, "\\N{MELTING FACE}")) + "abcde'}",
                        nestedSnbtList(32), "{s:'" + String.join("", Collections.nCopies(2039, "s")) + "'}",
                        "{}" + String.join("", Collections.nCopies(64 * 1024, " ")))) {
                    IOException failure = assertThrows(IOException.class, () -> prepare(snbtRecipe(snbt)));
                    assertTrue(failure.toString(), failure.getMessage().contains("centrifuge/data_parity.json"));
                    assertTrue(failure.getCause().getMessage(), failure.getCause().getMessage().contains("minecraft:custom_data"));
                    assertSame(active, CentrifugeRecipes.current());
                }
            } finally {
                CentrifugeRecipes.publish(previous);
            }
        }

        private static String nestedSnbtList(int depth) {
            return "{x:" + String.join("", Collections.nCopies(depth, "[")) + "0"
                    + String.join("", Collections.nCopies(depth, "]")) + "}";
        }

        private static JsonObject snbtRecipe(String snbt) {
            return recipe(STICK, itemOutput(CHARCOAL, "{\"minecraft:custom_data\":" + new JsonPrimitive(snbt) + "}"));
        }

        public static void loreOutput() throws Exception {
            String lot = "Lot \u8702 \ud83d\udc1d";
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, itemOutput(CHARCOAL,
                    "{\":lore\":[\"First batch\",{\"text\":\"" + lot + "\"},\"First batch\"],"
                    + "\"custom_name\":\"Kiln charcoal\",\"custom_data\":{\"display\":{\"Lore\":[\"Not a tooltip\"]}}}")));
            CentrifugeRecipes.Bound bound = prepared.forManualInput(new ItemStack(Items.STICK));
            assertNotNull(bound);
            CentrifugeRecipe.Output roll = bound.data.rollItems(sequence(0, 0)).get(0);
            ItemStack stack = bound.item(roll);
            assertSame(Items.COAL, stack.getItem());
            assertEquals(1, stack.getMetadata());
            assertEquals(2, stack.getCount());
            assertEquals("Kiln charcoal", stack.getDisplayName());
            NBTTagList lines = stack.getSubCompound("display").getTagList("Lore", 8);
            assertEquals(3, lines.tagCount());
            assertEquals("First batch", lines.getStringTagAt(0));
            assertEquals(lot, lines.getStringTagAt(1));
            assertEquals("First batch", lines.getStringTagAt(2));
            String style = TextFormatting.DARK_PURPLE.toString() + TextFormatting.ITALIC;
            assertEquals(Arrays.asList(TextFormatting.ITALIC + "Kiln charcoal" + TextFormatting.RESET,
                    style + "First batch", style + lot, style + "First batch"),
                    stack.getTooltip(null, ITooltipFlag.TooltipFlags.NORMAL));

            CentrifugeDisplay.Pool<ItemStack> pool = display(prepared).itemPools().get(0);
            ItemStack displayed = pool.stacks().get(0);
            assertTrue(ItemStack.areItemStacksEqual(stack, displayed));
            assertEquals(1, pool.weightOf(stack), 0);
            displayed.getSubCompound("display").getTagList("Lore", 8).set(0, new NBTTagString("Changed copy"));
            assertEquals(0, pool.weightOf(displayed), 0);
            lines.set(1, new NBTTagString("Changed roll"));
            assertEquals(lot, bound.item(roll).getSubCompound("display").getTagList("Lore", 8).getStringTagAt(1));
            assertEquals("First batch", pool.stacks().get(0).getSubCompound("display").getTagList("Lore", 8).getStringTagAt(0));
        }

        public static void invalidLoreOutput() throws Exception {
            // Keep below the byte cap so this tests the line count independently.
            String maxLines = String.join(",", Collections.nCopies(256, "\"x\""));
            CentrifugeRecipes.Prepared prepared = prepare(recipe(STICK, itemOutput(CHARCOAL, "{\"lore\":[" + maxLines + "]}")));
            ItemStack stack = display(prepared).itemPools().get(0).stacks().get(0);
            assertEquals(256, stack.getSubCompound("display").getTagList("Lore", 8).tagCount());
            assertFalse(stack.hasDisplayName());

            CentrifugeRecipes.Prepared previous = CentrifugeRecipes.current();
            CentrifugeRecipes.publish(prepared);
            try {
                for (String patch : Arrays.asList(
                        "{\"lore\":null}", "{\"lore\":\"Line\"}", "{\"lore\":{\"text\":\"Line\"}}", "{\"lore\":[]}",
                        "{\"lore\":[\"\"]}", "{\"lore\":[1]}", "{\"lore\":[true]}", "{\"lore\":[null]}", "{\"lore\":[[\"Line\"]]}",
                        "{\"lore\":[{\"text\":\"Line\",\"color\":\"dark_purple\"}]}",
                        "{\"lore\":[{\"text\":\"Line\",\"extra\":[\"More\"]}]}", "{\"lore\":[{\"translate\":\"item.dyed\"}]}",
                        "{\"lore\":[\"\\u00a7oLine\"]}", "{\"lore\":[\"Line\\nTwo\"]}", "{\"lore\":[\"\\ud800\"]}",
                        "{\"lore\":[" + maxLines + ",\"x\"]}", "{\"!minecraft:lore\":{}}",
                        "{\"lore\":[\"Line\"],\"minecraft:lore\":[\"Other\"]}", "{\"test:lore\":[\"Line\"]}",
                        "{\"custom_name\":{\"translate\":\"item.dyed\"}}", "{\"item_name\":{\"translate\":\"item.dyed\"}}")) {
                    assertThrows(patch, IOException.class, () -> prepare(recipe(STICK, itemOutput(CHARCOAL, patch))));
                    assertSame(prepared, CentrifugeRecipes.current());
                }
                assertThrows(IOException.class, () -> prepare(recipe(STICK, "\"fluidOutputs\":[{\"pool\":["
                        + "{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":1000,\"components\":{\"lore\":[\"Line\"]}}}]}]")));
                assertSame(prepared, CentrifugeRecipes.current());
            } finally {
                CentrifugeRecipes.publish(previous);
            }
        }

        public static void invalidNewOutputComponents() throws Exception {
            CentrifugeRecipes.Prepared previous = CentrifugeRecipes.current();
            CentrifugeRecipes.Prepared active = prepare(recipe(STICK, ITEM_OUTPUT));
            CentrifugeRecipes.publish(active);
            try {
                String pickaxe = "\"minecraft:iron_pickaxe\"";
                for (String patch : Arrays.asList(
                        "{\"damage\":-1}", "{\"damage\":2147483648}", "{\"damage\":251}", "{\"damage\":\"5\"}",
                        "{\"damage\":true}", "{\"damage\":null}", "{\"unbreakable\":true}", "{\"unbreakable\":[]}",
                        "{\"unbreakable\":null}", "{\"damage\":1,\":damage\":2}", "{\"unbreakable\":{},\":unbreakable\":{}}",
                        "{\"custom_name\":\"Kiln\",\":custom_name\":\"Duplicate\"}", "{\"custom_data\":{},\"minecraft:custom_data\":{}}",
                        "{\"!minecraft:damage\":{}}", "{\"!unbreakable\":{}}", "{\"!custom_data\":{}}",
                        "{\"damage\":1,\"d:damage\":2}", "{\"damage\":1,\"max_damage\":500}", "{\"!repair_cost\":{}}",
                        "{\"max_stack_size\":16}", "{\"tooltip_display\":{\"hide_tooltip\":true}}", "{\"rarity\":\"epic\"}",
                        "{\"item_name\":{\"translate\":\"item.dyed\"}}", "{\"custom_model_data\":{\"floats\":[1.5],\"strings\":[\"kiln\"]}}",
                        "{\"resourcefulbees:jar_bee\":{}}",
                        "{\"custom_data\":[]}", "{\"custom_data\":{\"missing\":null}}",
                        "{\"custom_data\":{\"huge\":\"" + String.join("", Collections.nCopies(2048, "x")) + "\"}}",
                        "{\"custom_data\":{\"deep\":" + String.join("", Collections.nCopies(40, "[")) + "0"
                                + String.join("", Collections.nCopies(40, "]")) + "}}")) {
                    assertThrows(patch, IOException.class, () -> prepare(recipe(STICK, itemOutput(pickaxe, patch))));
                    assertSame(active, CentrifugeRecipes.current());
                }
                assertThrows(IOException.class, () -> prepare(recipe(STICK, itemOutput('"' + HYBRID + '"', "{\"damage\":1}"))));
                assertThrows(IOException.class, () -> prepare(recipe(STICK, itemOutput('"' + LONG_WEAR + '"', "{\"damage\":32768}"))));
                assertThrows(IOException.class, () -> prepare(recipe(STICK, itemOutput("\"minecraft:mace\"", "{\"unbreakable\":{}}"))));
                assertThrows(IOException.class, () -> prepare(recipe(STICK,
                        itemOutput("\"minecraft:leather_helmet\"", "{\"dyed_color\":1193046}"))));
                String water = "\"fluidOutputs\":[{\"pool\":["
                        + "{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":125,\"components\":{\"custom_data\":\"{batch:1}\"}}}]}]";
                assertThrows(IOException.class, () -> prepare(recipe(STICK, ITEM_OUTPUT + "," + water)));
                assertSame(active, CentrifugeRecipes.current());
            } finally {
                CentrifugeRecipes.publish(previous);
            }
        }

        private static String itemOutput(String item, String components) {
            return "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":" + item
                    + ",\"count\":2,\"components\":" + components + "}}]}]";
        }

        public static void invalidOutputComponents() {
            for (String components : Arrays.asList(
                    "{\"!minecraft:custom_name\":{}}",
                    "{\"!minecraft:repair_cost\":{}}",
                    "{\"minecraft:repair_cost\":0,\"repair_cost\":3}",
                    "{\"minecraft:repair_cost\":-1}",
                    "{\"minecraft:repair_cost\":2147483648}",
                    "{\"minecraft:repair_cost\":\"2\"}",
                    "{\"minecraft:repair_cost\":true}",
                    "{\"minecraft:repair_cost\":null}",
                    "{\"minecraft:repair_cost\":{}}",
                    "{\"minecraft:repair_cost\":2,\"minecraft:lore\":[]}",
                    "{\"minecraft:custom_name\":{\"text\":\"Name\",\"color\":\"red\"}}",
                    "{\"minecraft:custom_name\":[\"Name\"]}",
                    "{\"minecraft:custom_name\":42}",
                    "{\"minecraft:custom_name\":null}",
                    "{\"minecraft:custom_name\":\"\"}",
                    "{\"minecraft:custom_name\":\"\\u00a7cName\"}",
                    "{\"minecraft:custom_name\":\"Name\\nTwo\"}",
                    "{\"minecraft:custom_name\":\"\\ud800\"}",
                    "{\"minecraft:custom_name\":\"" + String.join("", Collections.nCopies(4097, "a")) + "\"}")) {
                String outputs = "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":" + CHARCOAL
                        + ",\"components\":" + components + "}}]}]";
                assertThrows(components, IOException.class, () -> prepare(recipe(STICK, outputs)));
            }
            for (String components : Arrays.asList("{\"minecraft:custom_name\":\"Name\"}", "{\"minecraft:repair_cost\":2}")) {
                String fluids = "\"fluidOutputs\":[{\"pool\":[{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":1000,"
                        + "\"components\":" + components + "}}]}]";
                assertThrows(components, IOException.class, () -> prepare(recipe(STICK, fluids)));
            }
        }

        private static ItemStack charcoal() { return new ItemStack(Items.COAL, 1, 1); }

        private static ItemStack captured(ItemBeeJar jar, ResourceLocation species) {
            NBTTagCompound snapshot = new NBTTagCompound();
            snapshot.setString("id", species.toString());
            return jar.filledJar(species, new TextComponentString("Captured"), LegacyColor.solid(0xE0C044), 0, snapshot);
        }

        private static String components(String items, String fields) {
            return "{\"neoforge:ingredient_type\":\"neoforge:components\",\"items\":" + items + fields + "}";
        }

        private static String compound(String children, String ingredients) {
            return "{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":" + children + ",\"ingredients\":" + ingredients + "}";
        }

        private static String difference(String base, String subtracted) {
            return "{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":" + base + ",\"subtracted\":" + subtracted + "}";
        }

        private static String customDisplay(String base, String display) {
            return "{\"neoforge:ingredient_type\":\"neoforge:custom_display\",\"base\":" + base + ",\"display\":" + display + "}";
        }

        private static String itemDisplay(String item) {
            return "{\"type\":\"minecraft:item\",\"item\":" + item + "}";
        }

        private static JsonObject recipe(String input, String outputs) {
            return new JsonParser().parse("{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":" + input + "," + outputs + "}").getAsJsonObject();
        }

        private static CentrifugeRecipes.Prepared prepare(JsonObject recipe) throws IOException {
            return CentrifugeRecipes.prepare(Collections.singletonMap(ID, recipe));
        }

        private static CentrifugeDisplay display(CentrifugeRecipes.Prepared recipes) {
            return recipes.displayRecipes().stream().filter(row -> ID.equals(row.id())).findFirst().get();
        }

        private static Random sequence(double... samples) {
            return new Random() {
                private int i;
                @Override public double nextDouble() { return samples[i++]; }
            };
        }
    }
}
