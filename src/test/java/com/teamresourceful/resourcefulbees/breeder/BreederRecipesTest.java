package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.entity.CustomBeeTypes;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class BreederRecipesTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void setUp() throws Throwable {
        // Forge's global registries must not leak the fixture items/entities into other tests.
        isolated = new URLClassLoader(((URLClassLoader) BreederRecipesTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void tearDown() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void retainsBundledMachineRecipes() throws Throwable { run("bundled"); }
    @Test public void firstMatchUsesFullResourceFileOrder() throws Throwable { run("overlap"); }
    @Test public void readsActual26_3CommandJson() throws Throwable { run("upstream"); }
    @Test public void actualPortCommandJsonShadowsAndRestoresTheExactId() throws Throwable { run("replaceAndRestore"); }
    @Test public void readsExplicitParametersAndAnyCapturedBeeIngredient() throws Throwable { run("parameters"); }
    @Test public void matchesFlatItemIdsAndProjectsTheirLegacyStacks() throws Throwable { run("itemAliases"); }
    @Test public void bindsNativeBeeButNotItsVisualHintToFfd() throws Throwable { run("nativeBee"); }
    @Test public void importsTheActual26_3CapturedJarProjection() throws Throwable { run("capturedTemplate"); }
    @Test public void projectsComponentBearingChildrenAndReturns() throws Throwable { run("componentTemplates"); }
    @Test public void validatesKnownComponentCodecsAndPreservesJarData() throws Throwable { run("componentBoundaries"); }
    @Test public void preservesJarNameAndLongInsertionTime() throws Throwable { run("jarMetadata"); }
    @Test public void unknownParentIdentifierDoesNotInvalidateOtherRecipes() throws Throwable { run("unknownParent"); }
    @Test public void projectsVisualOverridesWithoutChangingGameplay() throws Throwable { run("visualHints"); }
    @Test public void preservesOneLetterRegistryNamespacesInCapturedJars() throws Throwable { run("oneLetterNamespace"); }
    @Test public void invalidBatchLeavesActiveGenerationUntouched() throws Throwable { run("rejectBatch"); }

    private static void run(String test) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(test).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation BEEPER = rb("beeper_bee");
        private static final ResourceLocation BEEPER_RECIPE = rb("breeder/beeper_bee_beeper_bee_beeper_bee");
        private static final ResourceLocation AMBER = new ResourceLocation("orchard:amber_bee");
        private static final ResourceLocation OTHER_AMBER = new ResourceLocation("wilds:amber_bee");
        private static final ResourceLocation REED = new ResourceLocation("gardens:reed_bee");
        private static final ResourceLocation SAFFRON = new ResourceLocation("orchard:saffron_bee");
        private static final ResourceLocation INDIGO = new ResourceLocation("wilds:indigo_bee");
        private static final ResourceLocation X_AMBER = new ResourceLocation("x", "amber_bee");
        private static final ResourceLocation CUSTOM_RECIPE = new ResourceLocation("p", "nested/custom/amber_mix");
        // Raw command output: 26.3 Brigadier capture with fixture families and the port's Forge command smoke.
        private static final String UPSTREAM = "upstream-26.3-amber.json";
        private static final String PORT = "port-1.12.2-beeper.json";

        public static void register() throws Exception {
            Bootstrap.register();
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.load(BundledDefaults.load());
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, FFDEntities.BEE_ID.toString())
                    .setRegistryName(FFDEntities.BEE_ID));
            CustomBeeTypes custom = new CustomBeeTypes();
            int discriminator = 200;
            for (ResourceLocation id : new ResourceLocation[]{AMBER, OTHER_AMBER, REED, SAFFRON, INDIGO, X_AMBER}) {
                ForgeRegistries.ENTITIES.register(new EntityEntry(custom.create(id, discriminator++), id.toString()).setRegistryName(id));
            }
        }

        public static void bundled() throws Exception {
            BreederRecipes.load();
            assertEquals(20, BreederRecipes.all().size());
            assertEquals(20, BreederRecipes.all().stream().map(recipe -> recipe.id).distinct().count());
            assertEquals(20, BreederRecipes.active().displays().size());
            BreederRecipes.all().forEach(recipe -> assertEquals(recipe.id.toString(), 2400, recipe.time));
            BreederRecipes.Recipe dragon = recipe(BreederRecipes.active(), rb("breeder/wither_bee_ender_bee_dragon_bee"));
            assertTrue(dragon.matches(captured(rb("wither_bee")), poppies(12), captured(rb("ender_bee")), poppies(12), emptyJar()));
            assertFalse(dragon.matches(captured(rb("wither_bee")), poppies(11), captured(rb("ender_bee")), poppies(12), emptyJar()));
            assertChild(dragon.choose(fixed(0.5)), rb("dragon_bee"), .25, 0x222222);
            BreederDisplay dragonRow = BreederRecipes.active().displays().stream().filter(row -> row.recipe.equals(dragon.id))
                    .findFirst().orElseThrow(AssertionError::new);
            assertEquals(rb("wither_bee"), dragonRow.first.displayEntity);
            assertEquals(rb("ender_bee"), dragonRow.second.displayEntity);
            assertEquals(rb("dragon_bee"), dragonRow.childDisplayEntity);
            BreederRecipes.Recipe diamond = recipe(BreederRecipes.active(), rb("breeder/diamond_bee_diamond_bee_diamond_bee"));
            assertSame(Items.BUCKET, diamond.first.returnItem.getItem());
            assertSame(Items.BUCKET, diamond.second.returnItem.getItem());
            assertTrue(diamond.matches(captured(rb("diamond_bee")), lava(), captured(rb("diamond_bee")), lava(), emptyJar()));
            assertChild(diamond.choose(fixed(0.9)), rb("diamond_bee"), 1, 0x00ffff);
        }

        public static void overlap() throws Exception {
            Map<ResourceLocation, JsonObject> indexed = new LinkedHashMap<>();
            try (InputStream stream = Checks.class.getResourceAsStream("/breeder/overlap-26.3/index.txt")) {
                assertNotNull(stream);
                try (BufferedReader index = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    for (String file; (file = index.readLine()) != null;) {
                        String[] fields = file.split("/", 3);
                        assertEquals("recipe", fields[1]);
                        ResourceLocation id = new ResourceLocation(fields[0], fields[2].substring(0, fields[2].length() - 5));
                        assertNull(indexed.put(id, fixture("overlap-26.3/" + file)));
                    }
                }
            }
            assertEquals(7, indexed.size());
            BreederRecipes.Snapshot next = BreederRecipes.prepare(indexed);
            ResourceLocation coalId = rb("breeder/coal_bee_coal_bee_coal_bee");
            ItemStack coalParent = captured(rb("coal_bee"));
            assertTrue(recipe(next, coalId).matches(coalParent, poppies(4), coalParent, poppies(4), emptyJar()));
            assertWinner(next, coalParent, poppies(4), "zz_order:a_coal", new ItemStack(Items.DIAMOND));
            assertWinner(next, emptyJar(), new ItemStack(Items.FLINT), "zz_order:prefix-extra", new ItemStack(Items.GOLD_INGOT));
            assertWinner(next, emptyJar(), new ItemStack(Items.STICK), "zz_order:ab_stick", new ItemStack(Items.COAL, 1, 1));
            assertWinner(next, emptyJar(), new ItemStack(Items.FEATHER), "aa_order:tie_feather", new ItemStack(Items.IRON_INGOT));

            // Conditions on the exact winning file suppress that ID, not the fallback with a different ID.
            indexed.put(new ResourceLocation("zz_order:prefix-extra"), new JsonParser().parse(
                    "{\"type\":\"resourcefulbees:breeder\",\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}").getAsJsonObject());
            assertWinner(BreederRecipes.prepare(indexed), emptyJar(), new ItemStack(Items.FLINT),
                    "aa_order:prefix", new ItemStack(Items.EMERALD));
            BreederRecipes.Snapshot restored = BreederRecipes.prepare(Collections.emptyMap());
            assertEquals(coalId, restored.find(coalParent, poppies(4), coalParent, poppies(4), emptyJar()).id);
            assertNull(restored.find(emptyJar(), new ItemStack(Items.FLINT), emptyJar(), new ItemStack(Items.FLINT), emptyJar()));
        }

        private static void assertWinner(BreederRecipes.Snapshot snapshot, ItemStack parent, ItemStack feed, String id, ItemStack output) {
            BreederRecipes.Recipe winner = snapshot.find(parent, feed, parent, feed, emptyJar());
            assertNotNull(id, winner);
            assertEquals(new ResourceLocation(id), winner.id);
            assertTrue(ItemStack.areItemStacksEqual(output, winner.choose(fixed(0)).stack));
        }

        public static void upstream() throws Exception {
            BreederRecipes.load();
            Map<ResourceLocation, JsonObject> tree = new LinkedHashMap<>();
            JsonObject unrelated = new JsonObject();
            unrelated.addProperty("type", "minecraft:crafting_shaped");
            tree.put(BEEPER_RECIPE, unrelated); // A winning file with a different type suppresses the bundled ID.
            tree.put(rb("breeder/no_type"), new JsonObject());
            tree.put(CUSTOM_RECIPE, fixture(UPSTREAM)); // A breeder type need not live under breeder/.
            BreederRecipes.Snapshot next = BreederRecipes.prepare(tree);
            assertEquals(20, BreederRecipes.all().size());
            assertEquals(20, next.all().size());
            assertTrue(next.all().stream().noneMatch(recipe -> recipe.id.equals(BEEPER_RECIPE)));
            BreederRecipes.Recipe rule = recipe(next, CUSTOM_RECIPE);
            assertEquals(2400, rule.time);
            assertEquals(3, rule.first.amount);
            assertEquals(1, rule.second.amount);
            assertTrue(rule.first.returnItem.isEmpty());
            assertSame(Items.BUCKET, rule.second.returnItem.getItem());
            assertEquals(1, rule.second.returnItem.getCount());
            assertSame(rule, next.find(captured(AMBER), poppies(3), captured(REED), lava(), emptyJar()));
            assertTrue(rule.normalOrder(captured(AMBER), poppies(3), captured(REED), lava()));
            assertTrue(rule.matches(captured(REED), lava(), captured(AMBER), new ItemStack(Blocks.RED_FLOWER, 3, 1), emptyJar()));
            assertFalse(rule.matches(captured(AMBER), new ItemStack(Blocks.RED_FLOWER, 3, 4), captured(REED), lava(), emptyJar()));
            assertFalse(rule.matches(captured(AMBER), poppies(2), captured(REED), lava(), emptyJar()));
            assertFalse(rule.matches(displayJar(AMBER), poppies(3), captured(REED), lava(), emptyJar()));
            assertFalse(rule.matches(emptyJar(), poppies(3), captured(REED), lava(), emptyJar()));
            assertFalse(rule.matches(captured(OTHER_AMBER), poppies(3), captured(REED), lava(), emptyJar()));
            assertFalse(rule.matches(captured(AMBER), poppies(3), captured(REED), lava(), ItemStack.EMPTY));
            assertChild(rule.choose(fixed(.19)), SAFFRON, .25, 0x00c0fe);
            BreederRecipes.Output rainbow = rule.choose(fixed(.20));
            assertEquals(INDIGO, ItemBeeJar.species(rainbow.stack));
            assertFalse(ItemBeeJar.hasCapturedBee(rainbow.stack));
            assertTrue(rainbow.stack.getTagCompound().getCompoundTag("JarBee").getBoolean("Rainbow"));
            assertEquals(.75, rainbow.chance, 0);
        }

        public static void replaceAndRestore() throws Exception {
            BreederRecipes.load();
            BreederRecipes.Snapshot before = BreederRecipes.active();
            List<ResourceLocation> originalOrder = ids(before);
            ItemStack parent = captured(BEEPER), feed = poppies(1), jar = emptyJar();
            BreederRecipes.Recipe original = before.find(parent, feed, parent, feed, jar);
            assertEquals(BEEPER_RECIPE, original.id);
            assertChild(original.choose(fixed(.75)), BEEPER, 1, 0x0c9f0a);

            JsonObject generated = fixture(PORT);
            Map<ResourceLocation, JsonObject> tree = new LinkedHashMap<>();
            tree.put(BEEPER_RECIPE, generated);
            BreederRecipes.Snapshot prepared = BreederRecipes.prepare(tree);
            assertSame(before, BreederRecipes.active());
            assertSame(original, BreederRecipes.find(parent, feed, parent, feed, jar));
            assertEquals(originalOrder, ids(prepared));
            assertThrows(UnsupportedOperationException.class, prepared.all()::clear);
            generated.remove("outputs");
            tree.clear();

            BreederRecipes.publish(prepared);
            assertSame(prepared, BreederRecipes.active());
            BreederRecipes.Recipe replacement = BreederRecipes.find(parent, feed, parent, feed, jar);
            assertNotSame(original, replacement);
            assertEquals(BEEPER_RECIPE, replacement.id);
            assertEquals(2400, replacement.time);
            assertChild(replacement.choose(fixed(.25)), BEEPER, 1, 0x0c9f0a);
            assertChild(replacement.choose(fixed(.75)), rb("courier_bee"), 1, 0x0c9f0a);
            assertSame(original, before.find(parent, feed, parent, feed, jar));

            BreederRecipes.Snapshot restored = BreederRecipes.prepare(tree);
            assertSame(prepared, BreederRecipes.active());
            assertEquals(originalOrder, ids(restored));
            BreederRecipes.publish(restored);
            assertSame(restored, BreederRecipes.active());
            assertChild(BreederRecipes.find(parent, feed, parent, feed, jar).choose(fixed(.75)), BEEPER, 1, 0x0c9f0a);
        }

        public static void parameters() throws Exception {
            JsonObject json = fixture(UPSTREAM);
            json.addProperty("time", 72000);
            json.addProperty("optional", "minecraft:bucket");
            JsonObject first = json.getAsJsonObject("parent1");
            first.getAsJsonObject("parent").remove("id");
            first.remove("feedAmount");
            first.addProperty("feedItems", "#minecraft:flowers");
            first.addProperty("returnItem", "minecraft:glass_bottle");
            output(json, 0).addProperty("weight", 0);
            output(json, 1).remove("weight");
            output(json, 1).remove("chance");
            output(json, 1).addProperty("entity", SAFFRON.toString()); // Only the jar component defines the child.
            output(json, 1).getAsJsonObject("child").addProperty("count", 2);
            BreederRecipes.Recipe decoded = BreederRecipeData.decode(CUSTOM_RECIPE, json);
            assertEquals(72000, decoded.time);
            assertEquals(1, decoded.first.amount);
            assertSame(Items.GLASS_BOTTLE, decoded.first.returnItem.getItem());
            ItemStack daisies = new ItemStack(Blocks.RED_FLOWER, 1, 8);
            assertTrue(decoded.matches(captured(OTHER_AMBER), daisies, captured(REED), lava(), new ItemStack(Items.BUCKET)));
            assertFalse(decoded.matches(captured(OTHER_AMBER), daisies, captured(REED), lava(), emptyJar()));
            BreederRecipes.Output only = decoded.choose(fixed(0));
            assertEquals(INDIGO, ItemBeeJar.species(only.stack));
            assertEquals(2, only.stack.getCount());
            assertEquals(1, only.chance, 0);
        }

        public static void itemAliases() throws Exception {
            JsonObject json = fixture(UPSTREAM);
            JsonObject first = json.getAsJsonObject("parent1"), second = json.getAsJsonObject("parent2");
            first.addProperty("feedItems", "minecraft:coal");
            second.add("feedItems", new JsonParser().parse("[\"minecraft:charcoal\",\"minecraft:blue_orchid\"]"));
            first.addProperty("returnItem", "minecraft:bone_meal");
            json.addProperty("optional", "minecraft:nether_quartz_ore");
            output(json, 0).addProperty("child", "minecraft:charcoal");
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, json));
            BreederRecipes.Recipe rule = recipe(snapshot, CUSTOM_RECIPE);
            BreederDisplay row = snapshot.displays().stream().filter(display -> CUSTOM_RECIPE.equals(display.recipe))
                    .findFirst().orElseThrow(AssertionError::new);
            ItemStack amber = captured(AMBER), reed = captured(REED);
            ItemStack coal = new ItemStack(Items.COAL, 3, 0), charcoal = new ItemStack(Items.COAL, 1, 1);
            ItemStack orchid = new ItemStack(Blocks.RED_FLOWER, 1, 1), quartz = new ItemStack(Blocks.QUARTZ_ORE);
            assertTrue(rule.matches(amber, coal, reed, charcoal, quartz));
            assertTrue(rule.matches(reed, orchid, amber, coal, quartz));
            assertFalse(rule.matches(amber, new ItemStack(Items.COAL, 3, 1), reed, charcoal, quartz));
            assertFalse(rule.matches(amber, coal, reed, new ItemStack(Items.COAL, 1, 0), quartz));
            assertFalse(rule.matches(amber, coal, reed, poppies(1), quartz));
            assertFalse(rule.matches(amber, coal, reed, charcoal, new ItemStack(Items.QUARTZ)));
            assertEquals(1, row.first.feed.stacks().size());
            assertTrue(ItemStack.areItemStacksEqual(coal, row.first.feed.stacks().get(0)));
            assertEquals(2, row.second.feed.stacks().size());
            assertTrue(row.second.feed.stacks().stream().anyMatch(stack -> ItemStack.areItemStacksEqual(charcoal, stack)));
            assertTrue(row.second.feed.stacks().stream().anyMatch(stack -> ItemStack.areItemStacksEqual(orchid, stack)));
            assertTrue(ItemStack.areItemStacksEqual(quartz, row.extra.stacks().get(0)));
            assertTrue(ItemStack.areItemStacksEqual(new ItemStack(Items.DYE, 3, 15), row.first.returnItem()));
            assertTrue(ItemStack.areItemStacksEqual(charcoal, rule.choose(fixed(0)).stack));
            assertTrue(ItemStack.areItemStacksEqual(charcoal, row.child()));

            first.addProperty("feedItems", "minecraft:wooden_sword");
            first.addProperty("feedAmount", 1);
            assertTrue(BreederRecipeData.decode(CUSTOM_RECIPE, json).matches(
                    amber, new ItemStack(Items.WOODEN_SWORD, 1, 3), reed, charcoal, quartz));
        }

        public static void nativeBee() throws Exception {
            ResourceLocation modern = new ResourceLocation("minecraft", "bee");
            JsonObject json = fixture(UPSTREAM);
            JsonObject first = json.getAsJsonObject("parent1");
            first.getAsJsonObject("parent").addProperty("id", modern.toString());
            first.addProperty("displayEntity", modern.toString());
            output(json, 0).addProperty("entity", modern.toString());
            output(json, 0).getAsJsonObject("child").getAsJsonObject("components").getAsJsonObject("resourcefulbees:jar_bee")
                    .addProperty("entity_type", modern.toString());
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, json));
            BreederRecipes.Recipe rule = recipe(snapshot, CUSTOM_RECIPE);
            ItemStack feed = poppies(3), reed = captured(REED), jar = emptyJar();
            assertTrue(rule.matches(captured(FFDEntities.BEE_ID), feed, reed, lava(), jar));
            assertFalse(rule.matches(displayJar(FFDEntities.BEE_ID), feed, reed, lava(), jar));
            assertFalse(rule.matches(captured(AMBER), feed, reed, lava(), jar));
            assertEquals(FFDEntities.BEE_ID, ItemBeeJar.species(rule.choose(fixed(0)).stack));
            BreederDisplay row = snapshot.displays().stream().filter(display -> CUSTOM_RECIPE.equals(display.recipe))
                    .findFirst().orElseThrow(AssertionError::new);
            assertEquals(Collections.singletonList(FFDEntities.BEE_ID), row.first.jar.capturedBees);
            assertEquals(FFDEntities.BEE_ID, row.childBee);
            assertEquals(modern, row.first.displayEntity);
            assertEquals(modern, row.childDisplayEntity);
        }

        public static void capturedTemplate() throws Exception {
            JsonObject json = fixture("upstream-26.3-captured-jar.json");
            ItemStack original = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack;
            ItemStack reopened = new ItemStack(original.writeToNBT(new NBTTagCompound()));
            assertTrue(ItemStack.areItemStacksEqual(original, reopened));
            assertTrue(ItemBeeJar.hasCapturedBee(reopened));
            ResourceLocation pig = new ResourceLocation("minecraft", "pig");
            assertEquals(pig, ItemBeeJar.species(reopened));
            assertTrue(new BeeJarIngredient(pig).apply(reopened));
            assertFalse(new BeeJarIngredient(FFDEntities.BEE_ID).apply(reopened));
            NBTTagCompound jar = reopened.getTagCompound().getCompoundTag("JarBee"), data = jar.getCompoundTag("EntityData");
            assertEquals(2530L, jar.getLong("InsertionTime"));
            assertEquals("Display label", ITextComponent.Serializer.jsonToComponent(jar.getString("DisplayName")).getUnformattedText());
            assertEquals(FFDEntities.BEE_ID.toString(), data.getString("id"));
            assertEquals(UUID.fromString("289faa39-5218-4b12-865f-fca9236a41fd"), data.getUniqueId("UUID"));
            assertTrue(data.getBoolean("HasNectar"));
            assertTrue(data.getBoolean("NoAI"));
            assertEquals(5F, data.getFloat("Health"), 0F);
            assertEquals(-86, data.getInteger("Age"));
            assertEquals("Real entity name", data.getString("CustomName"));
            assertEquals(71, data.getCompoundTag("FlowerPos").getInteger("X"));
            assertEquals(64, data.getCompoundTag("FlowerPos").getInteger("Y"));
            assertEquals(-39, data.getCompoundTag("FlowerPos").getInteger("Z"));

            occupant(json).add("color", new JsonParser().parse("{\"r\":237,\"g\":195,\"b\":67,\"a\":37}"));
            assertTrue(ItemStack.areItemStacksEqual(original, BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack));

            occupant(json).addProperty("entity_data", "{id:'minecraft:bee',Age:-3,HasNectar:1b,flower_pos:[I;1,2,3]}");
            ItemStack fromSnbt = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack;
            data = fromSnbt.getTagCompound().getCompoundTag("JarBee").getCompoundTag("EntityData");
            assertTrue(ItemBeeJar.hasCapturedBee(fromSnbt));
            assertEquals(-3, data.getInteger("Age"));
            assertEquals(3, data.getCompoundTag("FlowerPos").getInteger("Z"));
            assertTrue(data.getBoolean("HasNectar"));
            occupant(json).add("entity_data", new JsonParser().parse("{\"id\":\"minecraft:bee\"}"));
            assertTrue(ItemBeeJar.hasCapturedBee(BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack));
            occupant(json).add("entity_data", JsonNull.INSTANCE);
            ItemStack withoutSnapshot = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack;
            assertFalse(ItemBeeJar.hasCapturedBee(withoutSnapshot));
            assertEquals(pig, ItemBeeJar.species(withoutSnapshot));
        }

        public static void componentTemplates() throws Exception {
            JsonObject input = fixture("component-templates-26.3.json");
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, input));
            BreederRecipes.Recipe decoded = recipe(snapshot, CUSTOM_RECIPE);
            assertTrue(decoded.matches(emptyJar(), new ItemStack(Items.STICK, 2), emptyJar(), new ItemStack(Items.FLINT), emptyJar()));
            ItemStack product = decoded.choose(fixed(0)).stack;
            assertSame(Items.IRON_PICKAXE, product.getItem());
            assertEquals(37, product.getItemDamage());
            assertEquals(5, product.getRepairCost());
            assertFalse(product.isItemStackDamageable());
            NBTTagCompound custom = product.getSubCompound(BreederItemComponents.CUSTOM_DATA);
            assertNotNull(custom);
            assertFalse(custom.getBoolean("Unbreakable"));
            assertEquals("port-marker", custom.getCompoundTag("fixture").getString("label"));
            assertTrue(custom.getCompoundTag("fixture").hasKey("stage", NBT.TAG_BYTE));
            assertTrue(custom.hasKey("time", NBT.TAG_LONG));
            assertEquals(4_294_967_337L, custom.getLong("time"));
            assertTrue(custom.hasKey("float", NBT.TAG_FLOAT));
            assertTrue(custom.hasKey("double", NBT.TAG_DOUBLE));
            NBTTagList list = custom.getTagList("sample", NBT.TAG_COMPOUND);
            assertEquals(4, list.tagCount());
            assertEquals(new NBTTagByte((byte) 1), LegacyCompoundData.listElement(list, 0));
            assertEquals(new NBTTagShort((short) 300), LegacyCompoundData.listElement(list, 1));
            assertEquals(new NBTTagString("mixed"), LegacyCompoundData.listElement(list, 2));
            assertEquals(3, ((NBTTagCompound) LegacyCompoundData.listElement(list, 3)).getByte(""));

            ItemStack templateReturn = decoded.first.returnItem;
            assertEquals(7, templateReturn.getCount());
            assertEquals(15, templateReturn.getMetadata());
            assertEquals(23, templateReturn.getSubCompound(BreederItemComponents.CUSTOM_DATA).getByte("Damage"));
            BreederDisplay row = snapshot.displays().stream().filter(recipe -> CUSTOM_RECIPE.equals(recipe.recipe))
                    .findFirst().orElseThrow(AssertionError::new);
            assertTrue(ItemStack.areItemStacksEqual(product, row.child()));
            assertEquals(2, row.first.returnItem().getCount());
            assertEquals(15, row.first.returnItem().getMetadata());
            assertTrue(ItemStack.areItemStackTagsEqual(templateReturn, row.first.returnItem()));
            ItemStack packetCopy = row.child();
            packetCopy.getSubCompound(BreederItemComponents.CUSTOM_DATA).removeTag("fixture");
            assertTrue(row.child().getSubCompound(BreederItemComponents.CUSTOM_DATA).hasKey("fixture"));
            assertTrue(ItemStack.areItemStacksEqual(product, new ItemStack(product.writeToNBT(new NBTTagCompound()))));
        }

        public static void componentBoundaries() throws Exception {
            JsonObject json = fixture("component-templates-26.3.json");
            JsonObject child = output(json, 0).getAsJsonObject("child");
            JsonObject components = child.getAsJsonObject("components");
            components.remove("minecraft:damage");
            components.addProperty("damage", 900);
            components.addProperty("minecraft:repair_cost", 2.75);
            components.addProperty("minecraft:custom_data", "{'key': 'it\\'s \"quoted\"',longs:[L;17L,-4294967337L]}");
            ItemStack projected = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack;
            assertEquals(250, projected.getItemDamage());
            assertEquals(2, projected.getRepairCost());
            NBTTagCompound data = projected.getSubCompound(BreederItemComponents.CUSTOM_DATA);
            assertEquals("it's \"quoted\"", data.getString("key"));
            assertEquals(new NBTTagLongArray(new long[]{17L, -4_294_967_337L}), data.getTag("longs"));

            child.addProperty("id", "minecraft:bone_meal");
            projected = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack;
            assertSame(Items.DYE, projected.getItem());
            assertEquals(15, projected.getMetadata());
            assertEquals(900, projected.getSubCompound("resourcefulbees:template_components").getInteger("minecraft:damage"));
            child.add("components", JsonNull.INSTANCE);
            assertFalse(BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack.hasTagCompound());

            JsonObject captured = fixture("upstream-26.3-captured-jar.json");
            output(captured, 0).getAsJsonObject("child").getAsJsonObject("components")
                    .addProperty(BreederItemComponents.CUSTOM_DATA, "{JarBee: {EntityType: 'minecraft:cow'}}");
            ItemStack jar = BreederRecipeData.decode(CUSTOM_RECIPE, captured).choose(fixed(0)).stack;
            assertTrue(ItemBeeJar.hasCapturedBee(jar));
            assertEquals(new ResourceLocation("minecraft", "pig"), ItemBeeJar.species(jar));
            assertEquals("minecraft:cow", jar.getSubCompound(BreederItemComponents.CUSTOM_DATA).getCompoundTag("JarBee").getString("EntityType"));
        }

        public static void jarMetadata() throws Exception {
            JsonObject json = fixture(UPSTREAM);
            JsonObject jar = occupant(json);
            long time = 4_294_967_337L;
            jar.addProperty("insertion_game_time", time);
            jar.add("display_name", new JsonParser().parse("{\"text\":\"Patchwork\",\"extra\":[\" bee\"]}"));
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, json));
            ItemStack child = recipe(snapshot, CUSTOM_RECIPE).choose(fixed(0)).stack;
            ItemStack reopened = new ItemStack(child.writeToNBT(new NBTTagCompound()));
            assertTrue(ItemStack.areItemStacksEqual(child, reopened));
            assertFalse(ItemBeeJar.hasCapturedBee(reopened));
            NBTTagCompound saved = reopened.getTagCompound().getCompoundTag("JarBee");
            assertEquals(time, saved.getLong("InsertionTime"));
            assertEquals("Patchwork bee", ITextComponent.Serializer.jsonToComponent(saved.getString("DisplayName")).getUnformattedText());
            BreederDisplay display = snapshot.displays().stream().filter(row -> CUSTOM_RECIPE.equals(row.recipe)).findFirst().get();
            assertTrue(ItemStack.areItemStacksEqual(reopened, display.child()));

            // Map only canonical entity translation keys. A deliberate name for another translation stays verbatim.
            jar.addProperty("entity_type", "minecraft:bee");
            jar.add("display_name", new JsonParser().parse("{\"translate\":\"entity.minecraft.bee\"}"));
            jar.addProperty("insertion_game_time", Long.MIN_VALUE);
            ItemStack nativeJar = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack;
            saved = nativeJar.getTagCompound().getCompoundTag("JarBee");
            assertEquals(Long.MIN_VALUE, saved.getLong("InsertionTime"));
            assertEquals(FFDEntities.BEE_ID, ItemBeeJar.species(nativeJar));
            ITextComponent component = ITextComponent.Serializer.jsonToComponent(saved.getString("DisplayName"));
            assertEquals("entity.farmers_future_delight.bee.name", ((TextComponentTranslation) component).getKey());
            jar.add("display_name", new JsonParser().parse("{\"translate\":\"fixture.alternate_name\"}"));
            saved = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack.getTagCompound().getCompoundTag("JarBee");
            component = ITextComponent.Serializer.jsonToComponent(saved.getString("DisplayName"));
            assertEquals("fixture.alternate_name", ((TextComponentTranslation) component).getKey());
            jar.addProperty("display_name", "type-only name");
            jar.addProperty("insertion_game_time", Long.MAX_VALUE);
            saved = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack.getTagCompound().getCompoundTag("JarBee");
            assertEquals(Long.MAX_VALUE, saved.getLong("InsertionTime"));
            assertEquals("type-only name", ITextComponent.Serializer.jsonToComponent(saved.getString("DisplayName")).getUnformattedText());

            // These are the numeric coercions observed with Codec.LONG and the pinned JsonOps.
            jar.add("insertion_game_time", new JsonParser().parse("0.75"));
            saved = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack.getTagCompound().getCompoundTag("JarBee");
            assertEquals(0L, saved.getLong("InsertionTime"));
            jar.add("insertion_game_time", new JsonParser().parse("9223372036854775808"));
            saved = BreederRecipeData.decode(CUSTOM_RECIPE, json).choose(fixed(0)).stack.getTagCompound().getCompoundTag("JarBee");
            assertEquals(Long.MIN_VALUE, saved.getLong("InsertionTime"));
        }

        public static void unknownParent() throws Exception {
            JsonObject json = fixture(UPSTREAM);
            ResourceLocation unavailable = new ResourceLocation("orchard", "unavailable_bee");
            json.getAsJsonObject("parent1").getAsJsonObject("parent").addProperty("id", unavailable.toString());
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, json));
            assertEquals(21, snapshot.all().size());
            assertFalse(snapshot.displays().stream().anyMatch(display -> CUSTOM_RECIPE.equals(display.recipe)));
            assertFalse(recipe(snapshot, CUSTOM_RECIPE).matches(captured(unavailable), poppies(3), captured(REED), lava(), emptyJar()));
        }

        public static void visualHints() throws Exception {
            ResourceLocation rightHint = new ResourceLocation("v", "models/reed");
            ResourceLocation childHint = new ResourceLocation("v", "models/saffron");
            JsonObject json = fixture(UPSTREAM);
            JsonObject first = json.getAsJsonObject("parent1"), second = json.getAsJsonObject("parent2");
            first.addProperty("displayEntity", X_AMBER.toString()); // Registered, but not the captured AMBER.
            second.addProperty("displayEntity", rightHint.toString()); // An unregistered visual ID still survives.
            output(json, 0).addProperty("entity", childHint.toString());
            output(json, 0).getAsJsonObject("child").addProperty("count", 7);
            output(json, 1).remove("entity");
            BreederRecipes.Snapshot hinted = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, json));

            // Change only the visual fields, before either prepared snapshot has been projected.
            first.remove("displayEntity");
            second.remove("displayEntity");
            output(json, 0).remove("entity");
            BreederRecipes.Snapshot omitted = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, json));

            List<BreederDisplay> declared = assertVisualHintGameplay(hinted);
            for (BreederDisplay row : declared) {
                assertEquals(X_AMBER, row.first.displayEntity);
                assertEquals(rightHint, row.second.displayEntity);
            }
            assertEquals(childHint, declared.get(0).childDisplayEntity);
            assertNull(declared.get(1).childDisplayEntity);
            List<BreederDisplay> withoutHints = assertVisualHintGameplay(omitted);
            for (int i = 0; i < withoutHints.size(); i++) {
                BreederDisplay row = withoutHints.get(i);
                assertNull(row.first.displayEntity);
                assertNull(row.second.displayEntity);
                assertNull(row.childDisplayEntity);
                assertTrue(ItemStack.areItemStacksEqual(declared.get(i).child(), row.child()));
            }
        }

        private static List<BreederDisplay> assertVisualHintGameplay(BreederRecipes.Snapshot snapshot) {
            BreederRecipes.Recipe rule = recipe(snapshot, CUSTOM_RECIPE);
            ItemStack reed = captured(REED), flower = poppies(3), lavaFeed = lava(), extra = emptyJar();
            assertTrue(rule.matches(captured(AMBER), flower, reed, lavaFeed, extra));
            assertFalse(rule.matches(displayJar(AMBER), flower, reed, lavaFeed, extra));
            assertFalse(rule.matches(captured(X_AMBER), flower, reed, lavaFeed, extra));

            List<BreederDisplay> displays = snapshot.displays().stream().filter(row -> row.recipe.equals(CUSTOM_RECIPE))
                    .collect(Collectors.toList());
            assertEquals(2, displays.size());
            for (BreederDisplay row : displays) {
                assertEquals(ResolvedIngredient.JarMatch.EXACT_CAPTURE, row.first.jar.jarMatch);
                assertEquals(ResolvedIngredient.JarMatch.EXACT_CAPTURE, row.second.jar.jarMatch);
                assertEquals(Collections.singletonList(AMBER), row.first.jar.capturedBees);
                assertEquals(Collections.singletonList(REED), row.second.jar.capturedBees);
                assertEquals(AMBER, BeeJarIngredient.jarSpecies(row.first.jar.stacks().get(0)));
                assertEquals(REED, BeeJarIngredient.jarSpecies(row.second.jar.stacks().get(0)));
                assertEquals(10.0, row.totalWeight, 0);
            }
            assertProjectedChild(rule.choose(fixed(.19)), displays.get(0), SAFFRON, 7, 2.0, .25);
            assertProjectedChild(rule.choose(fixed(.20)), displays.get(1), INDIGO, 1, 8.0, .75);
            return displays;
        }

        private static void assertProjectedChild(BreederRecipes.Output chosen, BreederDisplay display,
                                                  ResourceLocation species, int templateCount, double weight, double chance) {
            assertSame(BeeContainers.jar(), chosen.stack.getItem());
            assertEquals(species, ItemBeeJar.species(chosen.stack));
            assertFalse(ItemBeeJar.hasCapturedBee(chosen.stack));
            assertEquals(templateCount, chosen.stack.getCount());
            assertEquals(chance, chosen.chance, 0);
            assertEquals(species, display.childBee);
            assertEquals(weight, display.weight, 0);
            assertEquals(chance, display.chance, 0);
            ItemStack oneChild = chosen.stack.copy();
            oneChild.setCount(1); // The breeder emits one item regardless of the template count.
            assertTrue(ItemStack.areItemStacksEqual(oneChild, display.child()));
        }

        public static void oneLetterNamespace() throws Exception {
            JsonObject json = fixture(UPSTREAM);
            json.getAsJsonObject("parent1").getAsJsonObject("parent").addProperty("id", X_AMBER.toString());
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(CUSTOM_RECIPE, json));
            BreederRecipes.Recipe decoded = recipe(snapshot, CUSTOM_RECIPE);
            assertTrue(decoded.matches(captured(X_AMBER), poppies(3), captured(REED), lava(), emptyJar()));
            assertFalse(decoded.matches(captured(AMBER), poppies(3), captured(REED), lava(), emptyJar()));
            BreederDisplay display = snapshot.displays().stream().filter(row -> row.recipe.equals(CUSTOM_RECIPE)).findFirst().get();
            assertEquals(Collections.singletonList(X_AMBER), display.first.jar.capturedBees);
            assertEquals(X_AMBER, ItemBeeJar.species(display.first.jar.stacks().get(0)));
            assertEquals(X_AMBER, BeeJarIngredient.jarSpecies(display.first.jar.stacks().get(0)));
            assertFalse(ItemBeeJar.hasCapturedBee(display.first.jar.stacks().get(0)));
        }

        public static void rejectBatch() throws Exception {
            BreederRecipes.load();
            BreederRecipes.Snapshot before = BreederRecipes.active();
            invalid(json -> json.addProperty("time", 99), "time");
            invalid(json -> json.addProperty("time", 100.5), "time");
            invalid(json -> json.getAsJsonObject("parent1").addProperty("feedItems", "minecraft:unknown_food"), "unknown_food");
            invalid(json -> json.getAsJsonObject("parent1").getAsJsonObject("parent").addProperty("id", "bad:invalid bee"),
                    "bee jar ingredient id");
            invalid(json -> json.getAsJsonObject("parent1").addProperty("displayEntity", "v:"), "displayEntity");
            invalid(json -> output(json, 0).addProperty("entity", "v:bad model"), "entity");
            invalid(json -> output(json, 1).addProperty("chance", 1.01), "chance");
            invalid(json -> output(json, 0).addProperty("weight", -1), "weight");
            invalid(json -> { output(json, 0).addProperty("weight", 0); output(json, 1).addProperty("weight", 0); }, "weight total");
            invalid(json -> { output(json, 0).addProperty("weight", Double.MAX_VALUE);
                output(json, 1).addProperty("weight", Double.MAX_VALUE); }, "weight total");
            invalid(json -> output(json, 0).getAsJsonObject("child").getAsJsonObject("components")
                    .addProperty("minecraft:damage", -1), "minecraft:damage");
            invalid(json -> output(json, 0).getAsJsonObject("child").getAsJsonObject("components")
                    .addProperty("minecraft:unbreakable", true), "minecraft:unbreakable");
            invalid(json -> output(json, 0).getAsJsonObject("child").getAsJsonObject("components")
                    .addProperty("minecraft:custom_data", 42), "minecraft:custom_data");
            invalid(json -> output(json, 0).getAsJsonObject("child").getAsJsonObject("components")
                    .add("minecraft:unknown_patch", new JsonObject()), "minecraft:unknown_patch");
            invalid(json -> occupant(json).add("entity_data", new JsonObject()), "entity_data");
            invalid(json -> occupant(json).addProperty("entity_data", "{id:\"orchard:missing_species\"}"), "missing_species");
            invalid(json -> occupant(json).add("entity_data", new JsonParser().parse("{\"id\":\"minecraft:bee\",\"UUID\":[1,2,3]}")),
                    "entity_data");
            invalid(json -> occupant(json).addProperty("insertion_game_time", "not a number"), "insertion_game_time");
            invalid(json -> occupant(json).remove("display_name"), "display_name");
            invalid(json -> occupant(json).add("display_name", new JsonObject()), "display_name");
            invalid(json -> occupant(json).addProperty("display_name", true), "display_name");
            invalid(json -> occupant(json).add("display_name", new JsonParser().parse("{\"text\":7}")), "display_name");
            invalid(json -> occupant(json).add("display_name", new JsonParser().parse("{\"text\":\"Name\",\"extra\":[]}")), "display_name");
            invalid(json -> occupant(json).addProperty("color", true), "color");
            assertSame(before, BreederRecipes.active());
        }

        private static void invalid(Consumer<JsonObject> mutate, String message) throws Exception {
            BreederRecipes.Snapshot before = BreederRecipes.active();
            JsonObject invalid = fixture(UPSTREAM);
            mutate.accept(invalid);
            Map<ResourceLocation, JsonObject> batch = new LinkedHashMap<>();
            batch.put(BEEPER_RECIPE, fixture(PORT));
            ResourceLocation invalidId = new ResourceLocation("zz", "zz/invalid_breeder");
            batch.put(invalidId, invalid);
            IOException failure = assertThrows(IOException.class, () -> BreederRecipes.prepare(batch));
            assertTrue(failure.getMessage(), failure.getMessage().contains(invalidId.toString()));
            assertTrue(failure.getMessage(), failure.getMessage().contains(message));
            assertSame(before, BreederRecipes.active());
            ItemStack parent = captured(BEEPER), poppy = poppies(1);
            assertChild(BreederRecipes.find(parent, poppy, parent, poppy, emptyJar()).choose(fixed(.75)), BEEPER, 1, 0x0c9f0a);
        }

        private static BreederRecipes.Recipe recipe(BreederRecipes.Snapshot snapshot, ResourceLocation id) {
            return snapshot.all().stream().filter(r -> id.equals(r.id)).findFirst().orElseThrow(AssertionError::new);
        }

        private static List<ResourceLocation> ids(BreederRecipes.Snapshot snapshot) {
            return snapshot.all().stream().map(r -> r.id).collect(Collectors.toList());
        }

        private static JsonObject fixture(String name) throws IOException {
            try (InputStream stream = Checks.class.getResourceAsStream("/breeder/" + name)) {
                assertNotNull(name, stream);
                return new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        }

        private static JsonObject output(JsonObject json, int index) { return json.getAsJsonArray("outputs").get(index).getAsJsonObject(); }
        private static JsonObject occupant(JsonObject json) {
            return output(json, 0).getAsJsonObject("child").getAsJsonObject("components").getAsJsonObject("resourcefulbees:jar_bee");
        }

        private static void assertChild(BreederRecipes.Output output, ResourceLocation species, double chance, int rgb) {
            assertSame(BeeContainers.jar(), output.stack.getItem());
            assertEquals(species, ItemBeeJar.species(output.stack));
            assertFalse(ItemBeeJar.hasCapturedBee(output.stack));
            assertEquals(0L, output.stack.getTagCompound().getCompoundTag("JarBee").getLong("InsertionTime"));
            assertEquals(rgb, ItemBeeJar.tint(output.stack));
            assertEquals(chance, output.chance, 0);
        }

        private static ItemStack captured(ResourceLocation bee) {
            ItemStack jar = displayJar(bee);
            NBTTagCompound entity = new NBTTagCompound();
            entity.setString("id", bee.toString());
            jar.getTagCompound().getCompoundTag("JarBee").setTag("EntityData", entity);
            return jar;
        }

        private static ItemStack displayJar(ResourceLocation bee) { return BeeContainers.jar().displayJar(bee, LegacyColor.WHITE); }
        private static ItemStack emptyJar() { return new ItemStack(BeeContainers.jar()); }
        private static ItemStack poppies(int count) { return new ItemStack(Blocks.RED_FLOWER, count, 0); }
        private static ItemStack lava() { return new ItemStack(Items.LAVA_BUCKET); }
        private static ResourceLocation rb(String path) { return new ResourceLocation("resourcefulbees", path); }
        private static Random fixed(double value) { return new Random() { @Override public double nextDouble() { return value; } }; }
    }
}
