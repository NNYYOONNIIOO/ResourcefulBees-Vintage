package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.item.ItemHoneycomb;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class CombVariationComponentsTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void setUp() throws Throwable {
        isolated = new URLClassLoader(((URLClassLoader) CombVariationComponentsTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void normalizesDefaultsAndChangesOnlyCountForEachApiaryTier() throws Throwable { run("defaults"); }
    @Test public void inheritsEntireLastStackFromTierOverrides() throws Throwable { run("overrides"); }
    @Test public void outputsDoNotMutateThePrototypeOrEachOther() throws Throwable { run("copies"); }
    @Test public void projectsTypedJarAndKeepsItsSnapshotSeparateFromCustomData() throws Throwable { run("jar"); }
    @Test public void customOutputsRoundTripThroughBothTileSavePaths() throws Throwable { run("tileSave"); }
    @Test public void rejectsUnsupportedPatchesEvenInAnUnusedDefaultOrOverride() throws Throwable { run("rejectsPatches"); }
    @Test public void reportsMissingComponentOutputAndMissingJarEntityRatherThanDroppingThePatch() throws Throwable { run("unmapped"); }
    @Test public void validatesAuthoredCountBeforeNormalization() throws Throwable { run("counts"); }
    @Test public void neverProducesAnOverLimitStack() throws Throwable { run("capacity"); }

    private static void run(String check) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(check).invoke(null);
        } catch (InvocationTargetException wrapped) {
            throw wrapped.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation VARIATION = new ResourceLocation("fixture", "r81");
        private static final ResourceLocation DEFINITION = PortContent.id("fixture");
        private static final String CUSTOM_DATA = "minecraft:custom_data";
        private static final String DEFAULT_BLOCK = ",\"defaultCombBlock\":\"minecraft:coal_block\"";
        private static final String NO_APIARY_FALLBACK = ",\"apiaryCombs\":{\"resourcefulbees:t1\":\"minecraft:coal\"}";
        private static Item ffdComb;

        public static void register() {
            Bootstrap.register();
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, FFDEntities.BEE_ID.toString())
                    .setRegistryName(FFDEntities.BEE_ID));
            ffdComb = new ItemHoneycomb().setRegistryName(new ResourceLocation("farmers_future_delight", "honeycomb"));
            ForgeRegistries.ITEMS.register(ffdComb);
            GameRegistry.registerTileEntity(TileResourcefulNest.class, PortContent.id("r81_test_nest"));
            GameRegistry.registerTileEntity(TileApiary.class, PortContent.id("r81_test_apiary"));
        }

        public static void defaults() throws IOException {
            load("\"defaultComb\":{" + "\"id\":\"minecraft:honeycomb\",\"count\":99,\"components\":{"
                    + "\"custom_data\":{\"label\":\"comb\",\"nested\":{\"n\":17}}}},"
                    + "\"defaultCombBlock\":{\"id\":\"minecraft:coal_block\",\"count\":45,\"components\":{"
                    + "\"minecraft:custom_data\":\"{label:'block',nested:{n:42}}\"}}", true);
            for (HiveTier tier : HiveTier.values()) {
                ItemStack result = PortContent.nestOutput(VARIATION, tier);
                assertSame(ffdComb, result.getItem());
                assertEquals(1, result.getCount());
                assertMark(result, "comb", 17);
            }
            for (ApiaryTier tier : ApiaryTier.values()) {
                ItemStack result = PortContent.apiaryOutput(VARIATION, tier);
                boolean block = tier.outputsBlock();
                assertSame(block ? ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "coal_block")) : ffdComb, result.getItem());
                assertEquals(tier.quantity(), result.getCount());
                assertMark(result, block ? "block" : "comb", block ? 42 : 17);
            }
        }

        public static void overrides() throws IOException {
            load("\"defaultComb\":{\"id\":\"coal\",\"count\":5,\"components\":{\"repair_cost\":6}},"
                    + "\"hiveCombs\":{\"resourcefulbees:t2\":{\"id\":\"iron_pickaxe\",\"components\":{"
                    + "\"damage\":15.9,\"minecraft:repair_cost\":7,\"unbreakable\":{\"ignored\":true}}},"
                    + "\"resourcefulbees:t4\":\"gold_ingot\"},"
                    + "\"apiaryCombs\":{\"resourcefulbees:t3\":{\"id\":\"iron_ingot\",\"count\":7,\"components\":{\"repair_cost\":8}}}", true);
            ItemStack one = PortContent.nestOutput(VARIATION, HiveTier.ONE);
            assertSame(Items.COAL, one.getItem());
            assertEquals(1, one.getCount());
            assertEquals(6, one.getRepairCost());
            for (HiveTier tier : new HiveTier[] {HiveTier.TWO, HiveTier.THREE}) {
                ItemStack pickaxe = PortContent.nestOutput(VARIATION, tier);
                assertSame(Items.IRON_PICKAXE, pickaxe.getItem());
                assertEquals(1, pickaxe.getCount());
                assertEquals(15, pickaxe.getItemDamage());
                assertEquals(7, pickaxe.getRepairCost());
                assertTrue(pickaxe.getTagCompound().getBoolean("Unbreakable"));
            }
            ItemStack four = PortContent.nestOutput(VARIATION, HiveTier.FOUR);
            assertSame(Items.GOLD_INGOT, four.getItem());
            assertFalse(four.hasTagCompound());
            // A non-empty map repeats its first fallback until it hits the actual override.
            for (ApiaryTier tier : new ApiaryTier[] {ApiaryTier.ONE, ApiaryTier.TWO}) {
                ItemStack coal = PortContent.apiaryOutput(VARIATION, tier);
                assertSame(Items.COAL, coal.getItem());
                assertEquals(ApiaryTier.ONE.quantity(), coal.getCount());
                assertEquals(6, coal.getRepairCost());
            }
            for (ApiaryTier tier : new ApiaryTier[] {ApiaryTier.THREE, ApiaryTier.FOUR}) {
                ItemStack iron = PortContent.apiaryOutput(VARIATION, tier);
                assertSame(Items.IRON_INGOT, iron.getItem());
                assertEquals(7, iron.getCount());
                assertEquals(8, iron.getRepairCost());
            }
        }

        public static void copies() throws IOException {
            CombVariation variation = load("\"defaultComb\":{\"id\":\"lapis_lazuli\",\"count\":18,\"components\":{"
                    + "\"minecraft:damage\":91,\"repair_cost\":0,\"minecraft:custom_data\":{\"label\":\"dye\",\"nested\":{\"n\":22}}}}"
                    + DEFAULT_BLOCK, false);
            ItemStack prototype = new ItemStack(Items.DYE, 3, 4);
            prototype.setRepairCost(19);
            prototype.getOrCreateSubCompound("Compat").setString("marker", "keep");
            ItemStack stack = variation.hive(HiveTier.ONE).create(id -> prototype);
            assertSame(Items.DYE, stack.getItem());
            assertEquals(4, stack.getMetadata());
            assertEquals(1, stack.getCount());
            assertEquals(91, stack.getSubCompound("resourcefulbees:template_components").getInteger("minecraft:damage"));
            assertEquals("keep", stack.getSubCompound("Compat").getString("marker"));
            assertFalse(stack.getTagCompound().hasKey("RepairCost"));
            assertMark(stack, "dye", 22);
            stack.setCount(53);
            stack.getSubCompound(CUSTOM_DATA).getCompoundTag("nested").setInteger("n", 23);
            stack.getSubCompound("Compat").setString("marker", "changed");
            assertEquals(3, prototype.getCount());
            assertEquals(19, prototype.getRepairCost());
            assertEquals("keep", prototype.getSubCompound("Compat").getString("marker"));
            assertNull(prototype.getSubCompound(CUSTOM_DATA));
            ItemStack next = variation.apiary(ApiaryTier.TWO).create(id -> prototype);
            assertEquals(ApiaryTier.TWO.quantity(), next.getCount());
            assertEquals("keep", next.getSubCompound("Compat").getString("marker"));
            assertMark(next, "dye", 22);
            assertEquals(4, variation.hive(HiveTier.TWO).create(PortContent::combOutputItem).getMetadata());
        }

        public static void jar() throws IOException {
            JsonObject jar;
            try (InputStream input = Checks.class.getResourceAsStream("/breeder/upstream-26.3-captured-jar.json")) {
                assertNotNull(input);
                jar = new JsonParser().parse(new InputStreamReader(input, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonArray("outputs").get(0).getAsJsonObject().getAsJsonObject("child");
            }
            JsonObject patch = jar.getAsJsonObject("components");
            patch.add(CUSTOM_DATA, new JsonParser().parse("{\"JarBee\":{\"fake\":9}}"));
            patch.addProperty("repair_cost", 4);
            CombVariation variation = load("\"defaultComb\":" + jar + NO_APIARY_FALLBACK, true);
            ItemStack filled = PortContent.nestOutput(VARIATION, HiveTier.ONE);
            assertNotNull(filled.getSubCompound("JarBee"));
            assertTrue(ItemBeeJar.hasCapturedBee(filled));
            assertEquals(new ResourceLocation("minecraft", "pig"), ItemBeeJar.species(filled));
            assertEquals(4, filled.getRepairCost());
            assertFalse(filled.getSubCompound("JarBee").hasKey("fake"));
            assertEquals(9, filled.getSubCompound(CUSTOM_DATA).getCompoundTag("JarBee").getInteger("fake"));
            NBTTagCompound entity = filled.getSubCompound("JarBee").getCompoundTag("EntityData");
            assertEquals(FFDEntities.BEE_ID.toString(), entity.getString("id"));
            assertEquals(-86, entity.getInteger("Age"));
            assertEquals(71, entity.getCompoundTag("FlowerPos").getInteger("X"));
            assertSameStack(filled, new ItemStack(binary(filled.writeToNBT(new NBTTagCompound()))));
            filled.getSubCompound("JarBee").getCompoundTag("EntityData").setInteger("Age", 5);
            assertEquals(-86, PortContent.nestOutput(VARIATION, HiveTier.FOUR).getSubCompound("JarBee")
                    .getCompoundTag("EntityData").getInteger("Age"));

            // The resolver can also return a reused stack. A type-only patch must replace,
            // not recursively merge with, its old occupant and mutate neither saved source.
            patch.getAsJsonObject("resourcefulbees:jar_bee").remove("entity_data");
            CombVariation typeOnly = load("\"defaultComb\":" + jar + NO_APIARY_FALLBACK, false);
            filled.getOrCreateSubCompound("Compat").setString("marker", "keep");
            ItemStack display = typeOnly.hive(HiveTier.ONE).create(id -> filled);
            assertTrue(ItemBeeJar.isFilled(display));
            assertFalse(ItemBeeJar.hasCapturedBee(display));
            assertTrue(ItemBeeJar.hasCapturedBee(filled));
            assertEquals("keep", display.getSubCompound("Compat").getString("marker"));
            assertSameStack(display, new ItemStack(binary(display.writeToNBT(new NBTTagCompound()))));
            assertNotNull(variation.hive(HiveTier.ONE));
        }

        public static void tileSave() throws IOException {
            load("\"defaultComb\":{\"id\":\"iron_pickaxe\",\"components\":{\"damage\":23,\"repair_cost\":8,\"unbreakable\":{},"
                    + "\"custom_data\":{\"label\":\"tool\",\"nested\":{\"n\":110}}}},"
                    + "\"apiaryCombs\":{\"resourcefulbees:t1\":{\"id\":\"lapis_lazuli\",\"count\":5,\"components\":{"
                    + "\"damage\":31,\"custom_data\":{\"label\":\"dye\",\"nested\":{\"n\":24}}}}}", true);
            ItemStack hiveOutput = PortContent.nestOutput(VARIATION, HiveTier.THREE);
            ItemStack apiaryOutput = PortContent.apiaryOutput(VARIATION, ApiaryTier.FOUR);
            assertEquals(23, hiveOutput.getItemDamage());
            assertMark(hiveOutput, "tool", 110);
            assertSame(Items.DYE, apiaryOutput.getItem());
            assertEquals(5, apiaryOutput.getCount());
            assertMark(apiaryOutput, "dye", 24);

            TileResourcefulNest hive = new TileResourcefulNest();
            NBTTagCompound seed = hive.writeToNBT(new NBTTagCompound());
            NBTTagList combs = new NBTTagList();
            combs.appendTag(hiveOutput.writeToNBT(new NBTTagCompound()));
            seed.setTag("Honeycombs", combs);
            hive.readFromNBT(seed);
            TileResourcefulNest reopenedHive = new TileResourcefulNest();
            reopenedHive.readFromNBT(binary(hive.writeToNBT(new NBTTagCompound())));
            NBTTagList restored = reopenedHive.writeToNBT(new NBTTagCompound()).getTagList("Honeycombs", 10);
            assertEquals(1, restored.tagCount());
            assertSameStack(hiveOutput, new ItemStack(restored.getCompoundTagAt(0)));

            TileApiary apiary = new TileApiary();
            apiary.items().setStackInSlot(1, apiaryOutput);
            TileApiary reopenedApiary = new TileApiary();
            reopenedApiary.readFromNBT(binary(apiary.writeToNBT(new NBTTagCompound())));
            assertSameStack(apiaryOutput, reopenedApiary.items().getStackInSlot(1));
        }

        public static void rejectsPatches() {
            // The default block is parsed, even though an apiary T1 override covers all tiers.
            unsupported("\"defaultComb\":\"coal\",\"defaultCombBlock\":{\"id\":\"coal_block\",\"components\":{\"minecraft:custom_name\":\"no\"}}"
                    + NO_APIARY_FALLBACK, "minecraft:custom_name");
            unsupported("\"defaultComb\":\"coal\",\"hiveCombs\":{\"resourcefulbees:t4\":{\"id\":\"coal\",\"components\":{\"!repair_cost\":{}}}}"
                    + DEFAULT_BLOCK, "removal");
            unsupported("\"defaultComb\":{\"id\":\"coal\",\"components\":{\"fixture:no_projection\":{}}}" + DEFAULT_BLOCK, "fixture:no_projection");
            unsupported("\"defaultComb\":{\"id\":\"coal\",\"components\":{\"resourcefulbees:jar_bee\":{}}}" + DEFAULT_BLOCK, "jar_bee");
            unsupported("\"defaultComb\":{\"id\":\"coal\",\"components\":{\"repair_cost\":2,\"minecraft:repair_cost\":4}}"
                    + DEFAULT_BLOCK, "Duplicate item component");
            unsupported("\"defaultComb\":{\"id\":\"coal\",\"components\":{\"unbreakable\":true}}" + DEFAULT_BLOCK, "unbreakable");
            unsupported("\"defaultComb\":{\"id\":\"coal\",\"components\":{\"custom_data\":{\"bad\":null}}}" + DEFAULT_BLOCK, "custom_data");
        }

        public static void unmapped() throws IOException {
            load("\"defaultComb\":{\"id\":\"fixture:absent\",\"components\":{\"repair_cost\":2}}" + DEFAULT_BLOCK, true);
            IllegalArgumentException item = assertThrows(IllegalArgumentException.class, () -> PortContent.nestOutput(VARIATION, HiveTier.ONE));
            assertTrue(item.getMessage(), item.getMessage().contains("fixture:absent"));
            load("\"defaultComb\":{\"id\":\"resourcefulbees:bee_jar\",\"components\":{\"resourcefulbees:jar_bee\":{"
                    + "\"entity_type\":\"fixture:absent_bee\",\"insertion_game_time\":3,\"display_name\":\"Missing\",\"color\":0}}}"
                    + NO_APIARY_FALLBACK, true);
            IllegalArgumentException entity = assertThrows(IllegalArgumentException.class, () -> PortContent.nestOutput(VARIATION, HiveTier.ONE));
            assertTrue(entity.getMessage(), entity.getMessage().contains("fixture:absent_bee"));
        }

        public static void counts() throws IOException {
            for (String count : new String[] {"0", "100", "\"7\""}) {
                unsupported("\"defaultComb\":{\"id\":\"coal\",\"count\":" + count + "}" + DEFAULT_BLOCK, "count");
            }
            CombVariation parsed = load("\"defaultComb\":{\"id\":\"coal\",\"count\":null,\"components\":null},"
                    + "\"hiveCombs\":{\"resourcefulbees:t3\":{\"id\":\"coal\",\"count\":3.9}}" + DEFAULT_BLOCK, false);
            assertEquals(1, parsed.hive(HiveTier.ONE).count);
            assertEquals(3, parsed.hive(HiveTier.FOUR).count);
        }

        public static void capacity() throws IOException {
            CombVariation parsed = load("\"defaultComb\":{\"id\":\"iron_pickaxe\",\"count\":99,\"components\":{\"damage\":95}},"
                    + "\"hiveCombs\":{\"resourcefulbees:t2\":{\"id\":\"coal\",\"count\":99,\"components\":{\"repair_cost\":8}}}"
                    + DEFAULT_BLOCK, true);
            assertEquals(1, PortContent.nestOutput(VARIATION, HiveTier.ONE).getCount());
            assertEquals(99, parsed.hive(HiveTier.TWO).count);
            assertTrue(PortContent.nestOutput(VARIATION, HiveTier.TWO).isEmpty());
            assertTrue(PortContent.apiaryOutput(VARIATION, ApiaryTier.ONE).isEmpty());
            assertFalse(PortContent.apiaryOutput(VARIATION, ApiaryTier.THREE).isEmpty());
        }

        private static CombVariation load(String fields, boolean publish) throws IOException {
            TemporaryFolder tmp = new TemporaryFolder();
            tmp.create();
            try {
                Path root = tmp.getRoot().toPath();
                Path file = Files.createDirectories(root.resolve("honeycombs")).resolve("Fixture.json");
                Files.write(file, ("{\"variations\":[{\"identifier\":\"fixture:r81\"," + fields + "}]}").getBytes(StandardCharsets.UTF_8));
                BundledDefaults defaults = BundledDefaults.loadStartup(root, false, false, false);
                CombVariation group = CombVariation.load(defaults, DEFINITION).get(0);
                if (publish) PortContent.loadCombVariations(defaults);
                return group;
            } finally {
                tmp.delete();
            }
        }

        private static void unsupported(String fields, String diagnosis) {
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> load(fields, false));
            assertNotNull(failure.getCause());
            assertTrue(failure.getCause().getMessage(), failure.getCause().getMessage().contains(diagnosis));
        }

        private static void assertMark(ItemStack stack, String label, int number) {
            NBTTagCompound custom = stack.getSubCompound(CUSTOM_DATA);
            assertNotNull(custom);
            assertEquals(label, custom.getString("label"));
            assertEquals(number, custom.getCompoundTag("nested").getInteger("n"));
        }

        private static NBTTagCompound binary(NBTTagCompound data) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            CompressedStreamTools.writeCompressed(data, bytes);
            return CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        }

        private static void assertSameStack(ItemStack expected, ItemStack actual) {
            assertTrue(expected + " should equal " + actual, ItemStack.areItemStacksEqual(expected, actual));
        }
    }
}
