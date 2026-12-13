package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.common.brewing.IBrewingRecipe;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class CalmingBrewingTagTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void standTransformsAllAwkwardPotionFormsAndOnlyReplacesPotionContents() throws Throwable {
        run("forms");
    }

    @Test public void sameForgeRecipeUsesOnlyAcceptedWorldTagAndIsolatesClientSlots() throws Throwable {
        run("worldLayers");
    }

    @Test public void packIdsConditionsAndOrderingUseTheCurrentCandidate() throws Throwable {
        run("recipePacks");
    }

    @Test public void codecUsesPotionTagsEffectsAndCompleteOutputReplacement() throws Throwable {
        run("codec");
    }

    @Test public void capturedJarTestsActualPayloadWithoutAdvertisingAnEmptyJar() throws Throwable {
        run("capturedJarReagent");
    }

    private void run(String method) throws Throwable {
        URLClassLoader original = (URLClassLoader) getClass().getClassLoader();
        // FFD's reflected creative-tab field and Forge's shared item/potion/brewing registries
        // must not be altered for any other test in the worker.
        try (URLClassLoader isolated = new URLClassLoader(original.getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader saved = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                Class<?> fixture = isolated.loadClass(Fixture.class.getName());
                fixture.getMethod(method).invoke(fixture.getConstructor(Path.class).newInstance(temporary.getRoot().toPath()));
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(saved);
            }
        }
    }

    public static final class Fixture {
        private static final ResourceLocation TAG = new ResourceLocation("c", "honey_bottles");
        private static final int[] SLOTS = {0, 1, 2};
        private final Path packs;
        private final ItemStack ffdHoney;
        private final ItemStack customHoney;
        private final IBrewingRecipe recipe;
        private final RecipeItemTags bundled;

        public Fixture(Path directory) throws Exception {
            packs = directory.resolve("datapacks");
            Launch.blackboard = new HashMap<>();
            Launch.blackboard.put("fml.deobfuscatedEnvironment", true);
            Bootstrap.register();
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            mappedFfdField("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            mappedFfdField("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            mappedFfdField("methodNameMaps", ImmutableMap.of());
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BOTTLE);
            ffdHoney = new ItemStack(FFDItems.HONEY_BOTTLE).setStackDisplayName("Normal honey");
            HoneyContent.load(BundledDefaults.load(false, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            Item variant = ForgeRegistries.ITEMS.getValue(new ResourceLocation("resourcefulbees", "rainbow_honey_bottle"));
            assertNotNull(variant);
            customHoney = new ItemStack(variant);
            CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
            CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
            int index = BrewingRecipeRegistry.getRecipes().size();
            CalmingContent.brewing();
            List<IBrewingRecipe> recipes = BrewingRecipeRegistry.getRecipes();
            assertEquals(index + 1, recipes.size());
            recipe = recipes.get(index);
            bundled = RecipeItemTags.prepare(Collections.emptyMap());
            BrewingRecipeRuntime.publish(defaults(bundled));
        }

        public void forms() throws Exception {
            server(() -> {
                Item[] forms = {Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION};
                ItemStack oreOnly = new ItemStack(Items.STICK);
                OreDictionary.registerOre("bottleHoney", oreOnly);
                assertFalse(recipe.isIngredient(oreOnly));
                assertTrue(BrewingRecipeRegistry.isValidIngredient(ffdHoney));
                assertTrue(BrewingRecipeRegistry.isValidIngredient(customHoney));

                for (ItemStack honey : Arrays.asList(ffdHoney, customHoney)) {
                    NonNullList<ItemStack> bottles = NonNullList.withSize(3, ItemStack.EMPTY);
                    for (int i = 0; i < forms.length; i++) {
                        ItemStack input = CalmingContent.potionStack(forms[i], PotionTypes.AWKWARD).setStackDisplayName("Name " + i);
                        input.getTagCompound().setString("rbtest_other_data", "Keep " + i);
                        input.getTagCompound().setInteger("CustomPotionColor", 34);
                        PotionUtils.appendEffects(input, Collections.singletonList(new PotionEffect(MobEffects.SPEED, 42)));
                        assertTrue(recipe.isInput(input));
                        bottles.set(i, input);
                    }
                    ItemStack[] old = bottles.toArray(new ItemStack[0]);
                    assertTrue(BrewingRecipeRegistry.canBrew(bottles, honey, SLOTS));
                    BrewingRecipeRegistry.brewPotions(bottles, honey, SLOTS);
                    for (int i = 0; i < forms.length; i++) {
                        ItemStack result = bottles.get(i);
                        assertNotSame(old[i], result);
                        assertSame(forms[i], result.getItem());
                        assertEquals(1, result.getCount());
                        assertSame(CalmingContent.NORMAL, PotionUtils.getPotionFromItem(result));
                        assertEquals("Name " + i, result.getDisplayName());
                        assertEquals("Keep " + i, result.getTagCompound().getString("rbtest_other_data"));
                        assertFalse(result.getTagCompound().hasKey("CustomPotionEffects"));
                        assertFalse(result.getTagCompound().hasKey("CustomPotionColor"));
                        assertSame(PotionTypes.AWKWARD, PotionUtils.getPotionFromItem(old[i]));
                        assertEquals(34, old[i].getTagCompound().getInteger("CustomPotionColor"));
                        assertTrue(old[i].getTagCompound().hasKey("CustomPotionEffects"));
                    }
                    assertFalse(BrewingRecipeRegistry.canBrew(bottles, honey, SLOTS));
                }
                ItemStack stacked = CalmingContent.potionStack(PotionTypes.AWKWARD);
                stacked.setCount(2);
                assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(stacked, ffdHoney));
                ItemStack water = CalmingContent.potionStack(Items.SPLASH_POTION, PotionTypes.WATER);
                assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(water, ffdHoney));
                assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(CalmingContent.potionStack(PotionTypes.AWKWARD), oreOnly));
                assertFalse(recipe.isInput(CalmingContent.potionStack(Items.STICK, PotionTypes.AWKWARD)));
                ItemStack decoratedGlass = CalmingContent.potionStack(Items.GLASS_BOTTLE, PotionTypes.AWKWARD);
                assertTrue(recipe.isInput(decoratedGlass));
                assertSame(Items.GLASS_BOTTLE, BrewingRecipeRegistry.getOutput(decoratedGlass, ffdHoney).getItem());
                return null;
            });
        }

        public void worldLayers() throws Exception {
            ItemStack charcoal = new ItemStack(Items.COAL, 5, 1);
            ItemStack coal = new ItemStack(Items.COAL);
            ItemStack awkward = CalmingContent.potionStack(PotionTypes.AWKWARD);
            assertTrue(BeeTraitRuntime.applyClient(packet(bundled)));
            assertTrue(BrewingRecipeRegistry.isValidIngredient(ffdHoney));
            Path pack = packs.resolve("override");
            write(pack.resolve("pack.mcmeta"), "{\"pack\":{}}");
            Path file = pack.resolve("data/c/tags/item/honey_bottles.json");
            write(file, "{\"replace\":true,\"values\":[\"minecraft:charcoal\"]}");
            RecipeItemTags replaced = candidate();
            BrewingRecipeRuntime.publish(defaults(replaced));
            server(() -> {
                assertFalse(BrewingRecipeRegistry.isValidIngredient(ffdHoney));
                assertFalse(recipe.isIngredient(customHoney));
                assertTrue(recipe.isIngredient(charcoal));
                // The slot sees an item-only index, but actual matching still projects charcoal metadata.
                assertTrue(recipe.isIngredient(coal));
                assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(awkward, coal));
                assertSame(CalmingContent.NORMAL, PotionUtils.getPotionFromItem(BrewingRecipeRegistry.getOutput(awkward, charcoal)));
                return null;
            });
            assertTrue(recipe.isIngredient(ffdHoney)); // accepted client packet still has the old tag
            assertTrue(recipe.isIngredient(customHoney));
            assertFalse(recipe.isIngredient(charcoal));
            assertTrue(BeeTraitRuntime.applyClient(packet(replaced)));
            assertFalse(BrewingRecipeRegistry.isValidIngredient(ffdHoney));
            assertTrue(BrewingRecipeRegistry.isValidIngredient(charcoal));
            List<ItemStack> display = RecipeItemTags.displayEffective(TAG);
            assertEquals(1, display.size());
            assertEquals(1, display.get(0).getMetadata());
            assertEquals(1, display.get(0).getCount());
            display.get(0).setCount(0);
            assertFalse(RecipeItemTags.displayEffective(TAG).get(0).isEmpty());

            write(file, "{\"replace\":true,\"values\":[\"rbtest:unknown\"]}");
            assertThrows(IOException.class, () -> BrewingRecipeRuntime.publish(defaults(candidate())));
            assertTrue(server(() -> recipe.isIngredient(charcoal)));
            write(file, "{\"replace\":true,\"values\":[]}");
            RecipeItemTags empty = candidate();
            BrewingRecipeRuntime.publish(defaults(empty));
            assertFalse(server(() -> recipe.isIngredient(charcoal)));
            assertTrue(BeeTraitRuntime.applyClient(packet(empty)));
            assertFalse(recipe.isIngredient(charcoal));
            assertTrue(RecipeItemTags.displayEffective(TAG).isEmpty());
            assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(awkward, charcoal));
        }

        private static final ResourceLocation BUNDLED = new ResourceLocation("resourcefulbees", "brewing/calming_potion");
        private static final String TYPE = "\"type\":\"resourcefulbees:potion_ingredient_brewing\"";

        public void recipePacks() throws IOException {
            RecipeItemTags absent = RecipeItemTags.fromDisplayStacks(Collections.emptyMap());
            assertSame(BrewingRecipeView.EMPTY, defaults(absent).view());
            JsonObject customHoney = new JsonParser().parse(brew("{}", "\"#c:honey_bottles\"", "{}")).getAsJsonObject();
            ResourceLocation customId = new ResourceLocation("lab", "custom_honey");
            assertThrows(IOException.class, () -> BrewingRecipeRuntime.prepare(Collections.singletonMap(customId, customHoney),
                    Collections.emptyMap(), absent, LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags()));
            RecipeItemTags keepEmpty = RecipeItemTags.fromDisplayStacks(Collections.singletonMap(TAG, Collections.emptyList()));
            assertTrue(keepEmpty.contains(TAG));
            assertSame(BrewingRecipeView.EMPTY, BrewingRecipeRuntime.prepare(Collections.singletonMap(customId, customHoney),
                    Collections.emptyMap(), keepEmpty, LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags()).view());

            Path low = packs.resolve("1-base"), high = packs.resolve("2-overrides");
            write(low.resolve("pack.mcmeta"), "{\"pack\":{}}");
            write(high.resolve("pack.mcmeta"), "{\"pack\":{}}");
            Path replace = high.resolve("data/resourcefulbees/recipe/brewing/calming_potion.json");
            Path moved = low.resolve("data/lab/recipe/elsewhere/potion.json");
            write(moved, brew("{\"potions\":\"minecraft:awkward\"}", "\"minecraft:stick\"", "\"minecraft:swiftness\""));
            BrewingRecipeRuntime.Snapshot old = readRecipes();
            assertEquals("relocated copy does not erase the previous ID", BUNDLED, old.lookup(potion(PotionTypes.AWKWARD), ffdHoney, null).id);
            ResourceLocation relocated = new ResourceLocation("lab", "elsewhere/potion");
            assertEquals(relocated, old.lookup(potion(PotionTypes.AWKWARD), new ItemStack(Items.STICK), null).id);

            write(replace, "{\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}],\"neoforge:value\":3}");
            BrewingRecipeRuntime.Snapshot masked = readRecipes();
            assertNull(masked.lookup(potion(PotionTypes.AWKWARD), ffdHoney, BUNDLED));
            assertFalse(masked.view().admits(ffdHoney));
            assertTrue(masked.view().admits(new ItemStack(Items.STICK)));
            write(replace, "{\"type\":\"minecraft:brewing\"}");
            assertFalse(readRecipes().view().admits(ffdHoney));

            write(replace, "{\"neoforge:conditions\":[{\"type\":\"neoforge:always\"}],\"neoforge:value\":"
                    + brew("{\"potions\":\"minecraft:water\"}", "\"minecraft:diamond\"", "\"minecraft:healing\"") + "}");
            BrewingRecipeRuntime.Snapshot replacement = readRecipes();
            BrewingRecipeRuntime.publish(replacement);
            assertEquals(BUNDLED, replacement.lookup(potion(PotionTypes.WATER), new ItemStack(Items.DIAMOND), BUNDLED).id);
            assertSame(PotionTypes.HEALING, PotionUtils.getPotionFromItem(replacement.lookup(potion(PotionTypes.WATER), new ItemStack(Items.DIAMOND), BUNDLED).output));
            assertFalse(replacement.view().admits(ffdHoney));
            write(replace, brew("{}", "\"#lab:missing\"", "{}"));
            IOException error = assertThrows(IOException.class, () -> BrewingRecipeRuntime.publish(readRecipes()));
            assertTrue(error.getMessage(), error.getMessage().contains("data/resourcefulbees/recipe/brewing/calming_potion.json"));
            assertSame(replacement, BrewingRecipeRuntime.server());

            write(replace, "{\"type\":\"minecraft:brewing\"}");
            write(low.resolve("data/z/recipe/tie.json"), brew("{}", "\"minecraft:diamond\"", "\"minecraft:water\""));
            write(high.resolve("data/a/recipe/tie.json"), brew("{}", "\"minecraft:diamond\"", "\"minecraft:healing\""));
            write(low.resolve("data/lab/recipe/tie-short.json"), brew("{}", "\"minecraft:diamond\"", "\"minecraft:strength\""));
            ItemStack input = potion(PotionTypes.WATER);
            ItemStack diamond = new ItemStack(Items.DIAMOND);
            ResourceLocation shortFile = new ResourceLocation("lab", "tie-short"), first = new ResourceLocation("a", "tie");
            ResourceLocation last = new ResourceLocation("z", "tie");
            assertEquals(shortFile, readRecipes().lookup(input, diamond, null).id);
            write(high.resolve("data/neoforge/recipe_priorities.json"), "{\"entries\":{\"z:tie\":2,\"a:tie\":2}}");
            assertEquals(first, readRecipes().lookup(input, diamond, null).id);
            assertEquals(last, readRecipes().lookup(input, diamond, last).id);
            write(low.resolve("data/neoforge/recipe_priorities.json"), "{\"entries\":{\"lab:tie-short\":5}}");
            assertEquals(shortFile, readRecipes().lookup(input, diamond, null).id);
            write(high.resolve("data/neoforge/recipe_priorities.json"), "{\"replace\":true,\"entries\":{\"z:tie\":2}}");
            assertEquals(last, readRecipes().lookup(input, diamond, null).id);
        }

        public void codec() throws IOException {
            Path pack = packs.resolve("effects");
            write(pack.resolve("pack.mcmeta"), "{\"pack\":{}}");
            write(pack.resolve("data/lab/tags/potion/base.json"), "{\"values\":[\"minecraft:swiftness\"]}");
            write(pack.resolve("data/lab/tags/potion/accepted.json"), "{\"values\":[\"#lab:base\",\"minecraft:water\"]}");
            write(pack.resolve("data/lab/tags/item/reagents.json"), "{\"values\":[\"minecraft:stick\",\"minecraft:diamond\"]}");
            Path recipe = pack.resolve("data/lab/recipe/nested/effect.json");
            String effects = "{\"potions\":\"#lab:accepted\",\"effects\":{"
                    + "\"contains\":[{\"minecraft:speed\":{\"amplifier\":0,\"duration\":{\"min\":1200},\"visible\":true}}],"
                    + "\"count\":[{\"test\":{\"minecraft:speed\":{}},\"count\":{\"min\":1}}],\"size\":{\"min\":1}}}";
            String reagent = "{\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":[\"#lab:reagents\","
                    + "{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":{\"neoforge:ingredient_type\":\"neoforge:compound\","
                    + "\"children\":[[\"minecraft:diamond\",\"minecraft:stick\"],\"minecraft:redstone\"]},\"subtracted\":\"minecraft:diamond\"}]}";
            String output = "{\"potion\":\"resourcefulbees:calming\",\"custom_color\":1234,\"custom_effects\":["
                    + "{\"id\":\"minecraft:strength\",\"duration\":42,\"amplifier\":1,\"ambient\":true,\"show_particles\":false,\"show_icon\":false}]}";
            write(recipe, brew(effects, reagent, output));
            BrewingRecipeRuntime.Snapshot current = readRecipes();
            ItemStack stick = new ItemStack(Items.STICK);
            assertTrue(current.view().admits(stick));
            assertFalse(current.view().admits(new ItemStack(Items.DIAMOND)));
            assertNull(current.lookup(potion(PotionTypes.WATER), stick, null));
            for (Item carrier : Arrays.asList(Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION, Items.GLASS_BOTTLE, Items.BOOK)) {
                ItemStack source = CalmingContent.potionStack(carrier, PotionTypes.SWIFTNESS).setStackDisplayName("Keep me");
                source.getTagCompound().setInteger("CustomPotionColor", 40);
                source.getTagCompound().setString("OtherTag", "keep");
                PotionUtils.appendEffects(source, Collections.singletonList(new PotionEffect(MobEffects.POISON, 14)));
                ItemStack result = current.lookup(source, stick, null).output;
                assertSame(carrier, result.getItem());
                assertSame(CalmingContent.NORMAL, PotionUtils.getPotionFromItem(result));
                assertEquals("Keep me", result.getDisplayName());
                assertEquals("keep", result.getTagCompound().getString("OtherTag"));
                assertEquals(1234, result.getTagCompound().getInteger("CustomPotionColor"));
                List<PotionEffect> custom = PotionUtils.getFullEffectsFromItem(result);
                assertEquals(1, custom.size());
                assertSame(MobEffects.STRENGTH, custom.get(0).getPotion());
                assertEquals(42, custom.get(0).getDuration());
                assertEquals(1, custom.get(0).getAmplifier());
                assertTrue(custom.get(0).getIsAmbient());
                assertFalse(custom.get(0).doesShowParticles());
                assertEquals(40, source.getTagCompound().getInteger("CustomPotionColor"));
            }
            ItemStack customOnly = potion(PotionTypes.WATER);
            PotionUtils.appendEffects(customOnly, Collections.singletonList(new PotionEffect(MobEffects.SPEED, 1200)));
            assertNotNull(current.lookup(customOnly, stick, null));
            ResourceLocation hint = new ResourceLocation("lab", "nested/effect");
            assertEquals(3, current.view().rows().stream().filter(row -> row.id.equals(hint)).count());
            assertThrows(IllegalArgumentException.class, () -> new BrewingRecipeView(Collections.emptyList(), current.view().rows()));

            write(pack.resolve("data/lab/tags/potion/base.json"), "{\"replace\":true,\"values\":[]}");
            assertNull(readRecipes().lookup(potion(PotionTypes.SWIFTNESS), stick, hint));
            write(recipe, brew("{\"potions\":[]}", "\"minecraft:stick\"", "{}"));
            assertTrue(readRecipes().view().admits(stick));
            assertNull(readRecipes().lookup(potion(PotionTypes.WATER), stick, hint));
            write(recipe, brew("{\"potions\":[\"minecraft:water\",\"minecraft:awkward\"]}", "\"minecraft:stick\"", "{}"));
            assertSame(PotionTypes.EMPTY, PotionUtils.getPotionFromItem(readRecipes().lookup(customOnly, stick, hint).output));
            write(recipe, brew("{}", "\"minecraft:stick\"", "\"minecraft:healing\""));
            assertNotNull(readRecipes().lookup(new ItemStack(Items.GLASS_BOTTLE), stick, hint));
            write(recipe, brew("{\"effects\":{\"contains\":[{\"minecraft:speed\":{\"amplifier\":5}}]}}", "\"minecraft:stick\"", "{}"));
            BrewingRecipeRuntime.Snapshot noExample = readRecipes();
            assertTrue(noExample.view().admits(stick));
            assertFalse(noExample.view().rows().stream().anyMatch(row -> row.id.equals(hint)));
            write(recipe, brew("{}", "\"minecraft:stick\"", "{\"custom_name\":\"not-portable\"}"));
            assertThrows(IOException.class, this::readRecipes);
            write(recipe, brew("{\"potions\":\"lab:unregistered\"}", "\"minecraft:stick\"", "{}"));
            assertThrows(IOException.class, this::readRecipes);
        }

        private static ItemStack potion(net.minecraft.potion.PotionType type) { return CalmingContent.potionStack(type); }

        private static String brew(String input, String reagent, String output) {
            return "{" + TYPE + ",\"input\":" + input + ",\"reagent\":" + reagent + ",\"output\":" + output + "}";
        }

        public void capturedJarReagent() throws Exception {
            String exactPig = "{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\",\"id\":\"minecraft:pig\"}";
            String anyCapture = "{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\"}";
            String awkward = "{\"potions\":\"minecraft:awkward\"}";
            String water = "{\"potions\":\"minecraft:water\"}";
            Path rules = packs.resolve("capture/data/lab/recipe"), target = rules.resolve("capture.json");
            write(packs.resolve("capture/pack.mcmeta"), "{\"pack\":{}}");
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            assertTrue(ForgeRegistries.ENTITIES.containsKey(new ResourceLocation("minecraft", "pig")));
            ItemStack pig = capturedJar("pig"), cow = capturedJar("cow"), empty = new ItemStack(BeeContainers.jar());
            ItemStack displayOnly = BeeContainers.jar().displayJar(new ResourceLocation("minecraft", "pig"), LegacyColor.WHITE);
            ItemStack base = potion(PotionTypes.AWKWARD);
            ResourceLocation captureId = new ResourceLocation("lab", "capture");
            write(target, brew(awkward, exactPig, "\"minecraft:healing\""));
            BrewingRecipeRuntime.Snapshot unlisted = readRecipes();
            assertFalse("a capture predicate enumerates no items", unlisted.view().admits(pig));
            assertNull("an unlisted reagent does not pass the stand's property set", unlisted.lookup(base, pig, null));

            Path admission = rules.resolve("jar_admission.json");
            write(admission, brew(water, "\"resourcefulbees:bee_jar\"", "\"minecraft:swiftness\""));
            BrewingRecipeRuntime.Snapshot accepted = readRecipes();
            BrewingRecipeRuntime.publish(accepted);
            server(() -> {
                assertTrue(BrewingRecipeRegistry.isValidIngredient(empty));
                assertSame(PotionTypes.HEALING, PotionUtils.getPotionFromItem(BrewingRecipeRegistry.getOutput(base, pig)));
                assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(base, cow));
                assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(base, displayOnly));
                assertSame(ItemStack.EMPTY, BrewingRecipeRegistry.getOutput(base, empty));
                return null;
            });
            assertTrue(BrewingRecipeView.decode(accepted.view().encode()).admits(empty));
            assertFalse("a capture-only predicate does not fabricate a JEI sample",
                    accepted.view().rows().stream().anyMatch(row -> row.id.equals(captureId)));

            String compound = "{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":[],\"ingredients\":["
                    + anyCapture + ",\"minecraft:stick\"]}";
            write(target, brew(awkward, compound, "\"minecraft:strength\""));
            BrewingRecipeRuntime.Snapshot alias = readRecipes();
            ItemStack stick = new ItemStack(Items.STICK);
            assertEquals(captureId, alias.lookup(base, cow, null).id);
            assertEquals(captureId, alias.lookup(base, stick, null).id);
            assertNull(alias.lookup(base, empty, null));
            Files.delete(admission);
            BrewingRecipeRuntime.Snapshot withdrawn = readRecipes();
            assertFalse(withdrawn.view().admits(pig));
            assertNull(withdrawn.lookup(base, pig, captureId));
            assertEquals(captureId, withdrawn.lookup(base, stick, captureId).id);
        }

        private static ItemStack capturedJar(String id) {
            NBTTagCompound captured = new NBTTagCompound();
            captured.setString("id", "minecraft:" + id);
            return BeeContainers.jar().filledJar(new ResourceLocation("minecraft", id), new TextComponentString(id),
                    LegacyColor.WHITE, 0L, captured);
        }

        private BrewingRecipeRuntime.Snapshot readRecipes() throws IOException {
            String items = "tags/item", potions = BrewingRecipeRuntime.POTION_TAGS;
            LegacyDataPacks.Snapshot packs = LegacyDataPacks.scan(Collections.emptyList(), this.packs, true,
                    new java.util.LinkedHashSet<>(Arrays.asList(items, potions)), "recipe");
            Map<ResourceLocation, JsonObject> recipes = new LinkedHashMap<>();
            packs.winners("recipe").forEach((id, resource) -> recipes.put(id, resource.object()));
            return BrewingRecipeRuntime.prepare(recipes, packs.layers(potions), RecipeItemTags.prepare(packs.layers(items)),
                    LegacyRecipeOrder.prepare(packs.recipePriorities()), LegacyRecipeConditions.Context.withoutTags());
        }

        private static BrewingRecipeRuntime.Snapshot defaults(RecipeItemTags tags) throws IOException {
            return BrewingRecipeRuntime.prepare(Collections.emptyMap(), Collections.emptyMap(), tags,
                    LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags());
        }

        private RecipeItemTags candidate() throws IOException {
            String dir = "tags/item";
            return RecipeItemTags.prepare(LegacyDataPacks.scan(Collections.emptyList(), packs, Collections.singleton(dir)).layers(dir));
        }

        private static byte[] packet(RecipeItemTags tags) throws IOException {
            BeeTraitData traits = BeeTraitData.fromPacket("{\"traits\":{},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
            return WorldResourceView.encode(traits, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                    Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap(), null, tags.workbenchDisplays(), defaults(tags).view());
        }

        private static void mappedFfdField(String name, Object mapping) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, mapping);
        }

        private static <T> T server(Callable<T> operation) throws Exception {
            FutureTask<T> task = new FutureTask<>(operation);
            Thread thread = new Thread(SidedThreadGroups.SERVER, task, "test brewing server");
            thread.setDaemon(true);
            thread.start();
            return task.get(10, TimeUnit.SECONDS);
        }

        private static void write(Path file, String json) throws IOException {
            Files.createDirectories(file.getParent());
            Files.write(file, json.getBytes(StandardCharsets.UTF_8));
        }
    }
}
