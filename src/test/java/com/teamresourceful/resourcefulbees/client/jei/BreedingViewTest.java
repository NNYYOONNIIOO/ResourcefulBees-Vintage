package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.BeeJarIngredient;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

/** The common projection and client adapter both work without the compile-only JEI dependency. */
public class BreedingViewTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void setUp() throws Throwable {
        isolated = new URLClassLoader(((URLClassLoader) BreedingViewTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void tearDown() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void projectsBundledRecipesWithoutReadingTheLiveGeneration() throws Throwable { run("bundled"); }
    @Test public void projectsExactAndAnyCaptureAndBothRolls() throws Throwable { run("custom"); }
    @Test public void keepsEveryChildAndShowsMatchingAlternativesForZeroFeed() throws Throwable { run("zeroFeed"); }
    @Test public void adaptsDetachedServerRowsWithoutSharingAnyMutableStackState() throws Throwable { run("detached"); }

    private static void run(String test) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader old = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(test).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(old);
        }
    }

    public static final class Checks {
        private static final ResourceLocation BEEPER = id("beeper_bee");
        private static final ResourceLocation NETHERITE = id("breeder/wither_bee_diamond_bee_netherite_bee");
        private static final ResourceLocation CUSTOM = id("breeder/view_test");

        public static void register() throws Exception {
            Bootstrap.register();
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.load(BundledDefaults.load());
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "native_fixture").setRegistryName(FFDEntities.BEE_ID));
        }

        public static void bundled() throws Exception {
            JsonObject removal = new JsonParser().parse("{\"type\":\"test:other\"}").getAsJsonObject();
            BreederRecipes.publish(BreederRecipes.prepare(Collections.singletonMap(NETHERITE, removal)));
            assertFalse(BreederRecipes.active().displays().stream().anyMatch(row -> row.recipe.equals(NETHERITE)));
            BreederRecipes.Snapshot bundled = BreederRecipes.prepare(Collections.emptyMap());
            List<BreederDisplay> displays = bundled.displays();
            assertSame(displays, bundled.displays());
            assertThrows(UnsupportedOperationException.class, displays::clear);
            BreederDisplay display = displays.stream().filter(row -> row.recipe.equals(NETHERITE)).findFirst().get();
            assertEquals(ResolvedIngredient.JarMatch.EXACT_CAPTURE, display.first.jar.jarMatch);
            assertEquals(ResolvedIngredient.JarMatch.ANY_JAR, display.extra.jarMatch);
            assertEquals(1, display.extra.amount);
            BreedingView.Row netherite = BreedingView.rows(displays).stream()
                    .filter(row -> row.recipe.equals(NETHERITE)).findFirst().get();
            assertEquals(Collections.singletonList(id("wither_bee")), netherite.first.jar.capturedBees);
            assertEquals(Collections.singletonList(id("diamond_bee")), netherite.second.jar.capturedBees);
            assertEquals(12, netherite.first.feed.stacks.get(0).getCount());
            assertEquals(0, netherite.first.feed.stacks.get(0).getMetadata());
            assertSame(Items.LAVA_BUCKET, netherite.second.feed.stacks.get(0).getItem());
            assertSame(Items.BUCKET, netherite.second.returnItem.getItem());
            assertSame(BeeContainers.jar(), netherite.optional.stacks.get(0).getItem());
            assertFalse(ItemBeeJar.isFilled(netherite.optional.stacks.get(0)));
            assertTrue(netherite.optional.acceptsBothJars);
            assertEquals(id("netherite_bee"), netherite.childBee);
            assertEquals(netherite.childBee, netherite.childDisplayEntity);
            assertEquals(netherite.childBee, ItemBeeJar.species(netherite.child));
            assertEquals(0x654740, ItemBeeJar.tint(netherite.child));
            assertFalse(ItemBeeJar.hasCapturedBee(netherite.child));
            assertFalse(ItemBeeJar.hasCapturedBee(netherite.first.jar.stacks.get(0)));
            BreederRecipes.Recipe machine = bundled.all().stream().filter(recipe -> recipe.id.equals(NETHERITE)).findFirst().get();
            ItemStack first = netherite.first.jar.stacks.get(0), f1 = netherite.first.feed.stacks.get(0);
            ItemStack second = netherite.second.jar.stacks.get(0), f2 = netherite.second.feed.stacks.get(0);
            assertFalse(machine.matches(first, f1, second, f2, netherite.optional.stacks.get(0)));
            assertTrue(machine.matches(captured(first), f1, captured(second), f2, netherite.optional.stacks.get(0)));
            assertTrue(machine.matches(captured(first), f1, captured(second), f2, netherite.child));
            assertTrue(machine.matches(captured(first), f1, captured(second), f2, captured(netherite.child)));
            assertFalse(machine.matches(captured(first), f1, captured(second), f2, ItemStack.EMPTY));
            assertFalse(BreederRecipes.active().all().stream().anyMatch(recipe -> recipe.id.equals(NETHERITE)));
        }

        public static void custom() throws Exception {
            String exactJar = "{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\",\"id\":\"resourcefulbees:beeper_bee\"}";
            String anyJar = "{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\"}";
            JsonObject custom = new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\","
                    + "\"parent1\":{\"parent\":" + anyJar + ",\"feedItems\":\"#minecraft:flowers\",\"feedAmount\":3,"
                    + "\"returnItem\":{\"id\":\"minecraft:glass_bottle\",\"count\":9}},"
                    + "\"parent2\":{\"parent\":" + exactJar + ",\"displayEntity\":\"resourcefulbees:coal_bee\",\"feedItems\":\"minecraft:poppy\"},"
                    + "\"optional\":\"minecraft:bucket\",\"outputs\":["
                    + "{\"child\":\"minecraft:diamond\",\"weight\":0},"
                    + "{\"child\":{\"id\":\"minecraft:stick\",\"count\":8},\"entity\":\"resourcefulbees:coal_bee\",\"weight\":1,\"chance\":0.5},"
                    + "{\"child\":\"minecraft:lava_bucket\",\"weight\":3,\"chance\":0.25}]}").getAsJsonObject();
            BreederRecipes.Snapshot injected = BreederRecipes.prepare(Collections.singletonMap(CUSTOM, custom));
            List<BreederDisplay> resolved = injected.displays().stream().filter(row -> CUSTOM.equals(row.recipe)).collect(Collectors.toList());
            assertEquals(2, resolved.size());
            assertEquals(ResolvedIngredient.JarMatch.ANY_CAPTURE, resolved.get(0).first.jar.jarMatch);
            assertEquals(ResolvedIngredient.JarMatch.EXACT_CAPTURE, resolved.get(0).second.jar.jarMatch);
            assertEquals(ResolvedIngredient.JarMatch.NONE, resolved.get(0).extra.jarMatch);
            List<BreedingView.Row> rows = BreedingView.rows(resolved);
            BreedingView.Row stick = rows.get(0), lava = rows.get(1);
            assertEquals(new ArrayList<>(BeeJarIngredient.registeredBeeIds()), stick.first.jar.capturedBees);
            assertTrue(stick.first.jar.capturedBees.contains(FFDEntities.BEE_ID));
            assertEquals(Collections.singletonList(BEEPER), stick.second.jar.capturedBees);
            assertNull(stick.first.displayEntity);
            assertTrue(stick.first.displayJar.isEmpty());
            assertEquals(id("coal_bee"), stick.second.displayEntity);
            assertEquals(stick.second.displayEntity, ItemBeeJar.species(stick.second.displayJar));
            assertEquals(ItemBeeJar.tint(BeeContainers.jar().displayJar(id("coal_bee"), BeeContent.definition("coal_bee").jarColor())),
                    ItemBeeJar.tint(stick.second.displayJar));
            assertFalse(ItemBeeJar.hasCapturedBee(stick.second.displayJar));
            ItemStack wild = stick.first.jar.stacks.stream().filter(stack -> FFDEntities.BEE_ID.equals(BeeJarIngredient.jarSpecies(stack)))
                    .findFirst().get();
            assertEquals(15582019, ItemBeeJar.tint(wild));
            ItemStack daisy = stick.first.feed.stacks.stream().filter(stack -> stack.getItem() == Item.getItemFromBlock(Blocks.RED_FLOWER)
                    && stack.getMetadata() == 8).findFirst().get();
            assertEquals(3, daisy.getCount());
            assertSame(Items.GLASS_BOTTLE, stick.first.returnItem.getItem());
            assertEquals(3, stick.first.returnItem.getCount());
            assertSame(Items.BUCKET, stick.optional.stacks.get(0).getItem());
            assertFalse(stick.optional.acceptsBothJars);
            assertSame(Items.STICK, stick.child.getItem());
            assertEquals(1, stick.child.getCount());
            assertNull(stick.childBee);
            assertEquals(id("coal_bee"), stick.childDisplayEntity);
            assertNull(lava.childDisplayEntity);
            assertEquals(4, stick.totalWeight, 0);
            assertEquals(0.25, stick.selectionShare(), 0);
            assertEquals(0.5, stick.chance, 0);
            assertEquals(0.75, lava.selectionShare(), 0);
            assertEquals(0.25, lava.chance, 0);
            BreederRecipes.Recipe machine = injected.all().stream().filter(recipe -> recipe.id.equals(CUSTOM)).findFirst().get();
            ItemStack second = captured(stick.second.jar.stacks.get(0));
            ItemStack poppy = stick.second.feed.stacks.get(0), bucket = stick.optional.stacks.get(0);
            assertFalse(machine.matches(wild, daisy, second, poppy, bucket));
            assertTrue(machine.matches(captured(wild), daisy, second, poppy, bucket));
            assertTrue(machine.matches(second, poppy, captured(wild), daisy, bucket));
            assertFalse(machine.matches(captured(wild), daisy, captured(wild), poppy, bucket));
        }

        public static void zeroFeed() throws IOException {
            JsonObject json = new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\",\"optional\":\"minecraft:bucket\","
                    + "\"parent1\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedAmount\":0,"
                    + "\"feedItems\":[\"minecraft:charcoal\",\"minecraft:poppy\"]},"
                    + "\"parent2\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedAmount\":2,"
                    + "\"feedItems\":\"minecraft:flint\",\"returnItem\":\"minecraft:glass_bottle\"},"
                    + "\"outputs\":[{\"child\":{\"id\":\"minecraft:emerald\"},\"weight\":1},"
                    + "{\"child\":{\"id\":\"minecraft:diamond\"},\"weight\":3}]}").getAsJsonObject();
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(CUSTOM, json));
            BreederRecipes.Recipe machine = snapshot.all().stream().filter(rule -> CUSTOM.equals(rule.id)).findFirst().get();
            List<BreedingView.Row> rows = BreedingView.rows(snapshot.displays()).stream()
                    .filter(row -> CUSTOM.equals(row.recipe)).collect(Collectors.toList());
            assertEquals(2, rows.size());
            assertEquals(0.25, rows.get(0).selectionShare(), 0);
            assertEquals(0.75, rows.get(1).selectionShare(), 0);
            ItemStack jar = new ItemStack(BeeContainers.jar());
            ItemStack bucket = new ItemStack(Items.BUCKET);
            ItemStack flint = new ItemStack(Items.FLINT, 2);
            for (BreedingView.Row row : rows) {
                assertEquals(0, row.first.amount);
                assertTrue(row.first.returnItem.isEmpty());
                assertEquals(2, row.first.feed.stacks.size());
                assertTrue(row.first.feed.stacks.stream().anyMatch(stack -> stack.getItem() == Items.COAL && stack.getMetadata() == 1));
                assertTrue(row.first.feed.stacks.stream().anyMatch(stack -> stack.getItem() == Item.getItemFromBlock(Blocks.RED_FLOWER)
                        && stack.getMetadata() == 0));
                for (ItemStack feed : row.first.feed.stacks) {
                    assertEquals(1, feed.getCount());
                    assertTrue(machine.matches(jar, feed, jar, flint, bucket));
                    assertTrue(machine.matches(jar, flint, jar, feed, bucket));
                }
                assertEquals(2, row.second.amount);
                assertTrue(ItemStack.areItemStacksEqual(flint, row.second.feed.stacks.get(0)));
                assertTrue(ItemStack.areItemStacksEqual(new ItemStack(Items.GLASS_BOTTLE, 2), row.second.returnItem));
            }
            assertFalse(machine.matches(jar, ItemStack.EMPTY, jar, flint, bucket));
            assertFalse(machine.matches(jar, new ItemStack(Items.COAL), jar, flint, bucket));
        }

        public static void detached() {
            // A transport can reconstruct this from values alone, including a server-only species.
            ResourceLocation serverBee = new ResourceLocation("x", "bee");
            assertFalse(BeeJarIngredient.registeredBeeIds().contains(serverBee));
            List<ResourceLocation> species = new ArrayList<>(Collections.singletonList(serverBee));
            ItemStack preview = BeeContainers.jar().displayJar(serverBee, LegacyColor.WHITE);
            List<ItemStack> source = new ArrayList<>(Collections.singletonList(preview));
            ResolvedIngredient jar = new ResolvedIngredient(1, source, ResolvedIngredient.JarMatch.EXACT_CAPTURE, species);
            ItemStack feedStack = new ItemStack(Blocks.RED_FLOWER, 2, 8);
            ResolvedIngredient feed = new ResolvedIngredient(2, Collections.singletonList(feedStack),
                    ResolvedIngredient.JarMatch.NONE, Collections.emptyList());
            ItemStack returned = new ItemStack(Items.BUCKET, 2);
            // FFD has a real capturable and renderable bee, but no Resourceful Bees definition.
            BreederDisplay.Parent parent = new BreederDisplay.Parent(jar, feed, returned, FFDEntities.BEE_ID);
            ResolvedIngredient extra = new ResolvedIngredient(1, Collections.singletonList(new ItemStack(BeeContainers.jar())),
                    ResolvedIngredient.JarMatch.ANY_JAR, Collections.emptyList());
            ItemStack child = BeeContainers.jar().displayJar(serverBee, LegacyColor.RAINBOW);
            BreederDisplay display = new BreederDisplay(CUSTOM, parent, parent, extra, child, serverBee, 1, 4, 0.8, serverBee);
            source.clear();
            species.clear();
            preview.getTagCompound().getCompoundTag("JarBee").setString("EntityType", "lost:species");
            feedStack.setItemDamage(0);
            returned.setCount(1);
            child.setTagCompound(null);
            assertThrows(UnsupportedOperationException.class, jar.stacks()::clear);
            assertThrows(UnsupportedOperationException.class, jar.capturedBees::clear);
            jar.stacks().get(0).setTagCompound(null);
            display.child().setTagCompound(null);
            parent.returnItem().setCount(1);
            List<BreederDisplay> payload = Collections.singletonList(display);
            BreedingView.Row first = BreedingView.rows(payload).get(0);
            first.first.jar.stacks.get(0).setTagCompound(null);
            first.second.feed.stacks.get(0).setCount(1);
            first.child.setTagCompound(null);
            BreedingView.Row row = BreedingView.rows(payload).get(0);
            assertEquals(CUSTOM, row.recipe);
            assertEquals(serverBee, row.childBee);
            assertNull(row.childDisplayEntity);
            assertNull(row.first.displayEntity);
            assertTrue(row.first.displayJar.isEmpty());
            assertEquals(serverBee, BeeJarIngredient.jarSpecies(row.child));
            assertTrue(row.child.getTagCompound().getCompoundTag("JarBee").getBoolean("Rainbow"));
            assertEquals(Collections.singletonList(serverBee), row.first.jar.capturedBees);
            assertEquals(serverBee, BeeJarIngredient.jarSpecies(row.first.jar.stacks.get(0)));
            assertFalse(ItemBeeJar.hasCapturedBee(row.first.jar.stacks.get(0)));
            assertEquals(8, row.second.feed.stacks.get(0).getMetadata());
            assertEquals(2, row.second.feed.stacks.get(0).getCount());
            assertEquals(2, row.first.returnItem.getCount());
            assertEquals(0.25, row.selectionShare(), 0);
            assertEquals(0.8, row.chance, 0);
            assertTrue(BreedingView.rows(Collections.emptyList()).isEmpty());
        }

        private static ItemStack captured(ItemStack display) {
            ItemStack jar = display.copy();
            NBTTagCompound entity = new NBTTagCompound();
            entity.setString("id", BeeJarIngredient.jarSpecies(jar).toString());
            jar.getTagCompound().getCompoundTag("JarBee").setTag("EntityData", entity);
            return jar;
        }

        private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
    }
}
