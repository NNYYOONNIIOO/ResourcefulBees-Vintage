package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class RecipeFluidTagDependencyTest {
    private static final ResourceLocation A = new ResourceLocation("test:a");
    private static final ResourceLocation B = new ResourceLocation("test:b");
    private static final ResourceLocation HONEY = new ResourceLocation("c", "honey");
    private static final ResourceLocation WATER = new ResourceLocation("minecraft:water");
    private static final ResourceLocation FLOWING_WATER = new ResourceLocation("minecraft:flowing_water");
    private static final ResourceLocation LAVA = new ResourceLocation("minecraft:lava");
    private static final ResourceLocation FLOWING_LAVA = new ResourceLocation("minecraft:flowing_lava");
    private static final ResourceLocation EMPTY = new ResourceLocation("minecraft:empty");
    private static final String OPTIONAL_BACK_EDGE = "{\"values\":[{\"id\":\"#test:b\",\"required\":false},\"minecraft:water\"]}";

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void resolvesMixedCycleWhenOptionalSourceIsInsertedFirst() throws IOException {
        assertOptionalCycle(A, B);
    }

    @Test public void resolvesMixedCycleWhenRequiredSourceIsInsertedFirst() throws IOException {
        assertOptionalCycle(B, A);
    }

    private void assertOptionalCycle(ResourceLocation first, ResourceLocation second) throws IOException {
        Path root = scratch.newFolder().toPath();
        List<LegacyDataPacks.Resource> a = layer(root, "a.json", OPTIONAL_BACK_EDGE);
        List<LegacyDataPacks.Resource> b = layer(root, "b.json", "{\"values\":[\"#test:a\"]}");
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new LinkedHashMap<>();
        layers.put(first, A.equals(first) ? a : b);
        layers.put(second, A.equals(second) ? a : b);

        Map<ResourceLocation, Set<ResourceLocation>> world = MachineRecipeRuntime.prepareSpawnFluidTagIds(layers);
        assertEquals(Collections.singleton(WATER), world.get(A));
        assertEquals(Collections.singleton(WATER), world.get(B));
        assertEquals(world, MachineRecipeRuntime.prepareFluidTagIds(layers));
    }

    @Test public void recipeGraphIsPlannedAfterLayerRemoval() throws IOException {
        Path root = scratch.newFolder().toPath();
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new LinkedHashMap<>();
        layers.put(A, layer(root, "a.json", OPTIONAL_BACK_EDGE));
        layers.put(B, Arrays.asList(
                resource(root, "b-low.json", "{\"values\":[\"#test:a\",\"minecraft:lava\"]}"),
                resource(root, "b-high.json", "{\"values\":[],\"remove\":[\"#test:a\"]}")));

        Map<ResourceLocation, Set<ResourceLocation>> recipe = MachineRecipeRuntime.prepareFluidTagIds(layers);
        assertEquals(Arrays.asList(LAVA, WATER), new ArrayList<>(recipe.get(A)));
        assertEquals(Collections.singleton(LAVA), recipe.get(B));
        // World removal subtracts resolved members and does not erase the required edge during merging.
        assertEquals(Collections.singleton(WATER), MachineRecipeRuntime.prepareSpawnFluidTagIds(layers).get(A));
    }

    @Test public void retainsAcyclicOptionalReferencesAndFoldsAliasesOnlyForRecipes() throws IOException {
        Path root = scratch.newFolder().toPath();
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new LinkedHashMap<>();
        layers.put(A, Arrays.asList(
                resource(root, "a-low.json", "{\"values\":[\"minecraft:water\",\"minecraft:flowing_lava\"]}"),
                resource(root, "a-high.json", "{\"values\":[{\"id\":\"#test:b\",\"required\":false},"
                        + "{\"id\":\"#test:missing\",\"required\":false}],\"remove\":[\"minecraft:water\"]}")));
        layers.put(B, layer(root, "b.json", "{\"values\":[\"minecraft:water\",\"minecraft:flowing_water\",\"minecraft:empty\"]}"));

        Map<ResourceLocation, Set<ResourceLocation>> recipe = MachineRecipeRuntime.prepareFluidTagIds(layers);
        assertEquals(Arrays.asList(FLOWING_LAVA, WATER, FLOWING_WATER, EMPTY), new ArrayList<>(recipe.get(A)));
        assertEquals(Arrays.asList(FluidRegistry.LAVA, FluidRegistry.WATER),
                new ArrayList<>(MachineRecipeRuntime.machineFluidTags(recipe).get(A)));
        Map<ResourceLocation, Set<ResourceLocation>> world = MachineRecipeRuntime.prepareSpawnFluidTagIds(layers);
        assertEquals(Arrays.asList(FLOWING_LAVA, FLOWING_WATER, EMPTY), new ArrayList<>(world.get(A)));
    }

    @Test public void invalidRequiredEntriesCannotReplacePublishedRecipes() throws Throwable {
        // The publication check uses the real recipe runtime, isolated from other tests' static state.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(PublishedRecipeChecks.class.getName()).getMethod("rejectInvalidCandidates", Path.class)
                        .invoke(null, scratch.newFolder().toPath());
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class PublishedRecipeChecks {
        public static void rejectInvalidCandidates(Path root) throws Exception {
            Bootstrap.register();
            CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
            CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
            // Plain JUnit has no Forge tweaker; supply the field mapping used by FFD during bundled recipe decoding.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            setMapping("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setMapping("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setMapping("methodNameMaps", ImmutableMap.of());
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEY_BLOCK);
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new LinkedHashMap<>();
            layers.put(HONEY, layer(root, "honey.json", "{\"replace\":true,\"values\":[\"minecraft:water\"]}"));
            prepareRecipes(layers).publish();
            Set<String> previousIntake = MachineRecipeRuntime.serverHoneyIntake();
            HoneyGeneratorRecipes.Prepared previousFuels = HoneyGeneratorRecipes.current();
            assertEquals(Collections.singleton(FluidRegistry.WATER.getName()), previousIntake);

            layers.put(HONEY, layer(root, "honey.json", "{\"replace\":true,\"values\":[\"minecraft:lava\"]}"));
            layers.put(A, layer(root, "a.json", "{\"values\":[\"#test:b\"]}"));
            assertRejected(layers, "#test:missing", "{\"values\":[\"#test:missing\"]}", root, previousIntake, previousFuels);
            assertRejected(layers, "test:missing_fluid", "{\"values\":[\"test:missing_fluid\"]}", root, previousIntake, previousFuels);
            assertRejected(layers, "#test:a", "{\"values\":[\"#test:a\"]}", root, previousIntake, previousFuels);

            // The preceding change to c:honey really takes effect when the last tag is repaired.
            layers.put(B, layer(root, "b.json", "{\"values\":[]}"));
            prepareRecipes(layers).publish();
            assertEquals(Collections.singleton(FluidRegistry.LAVA.getName()), MachineRecipeRuntime.serverHoneyIntake());
        }

        private static void setMapping(String name, Object value) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
        }

        private static void assertRejected(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                           String target, String json, Path root, Set<String> previousIntake,
                                           HoneyGeneratorRecipes.Prepared previousFuels) throws IOException {
            layers.put(B, layer(root, "b.json", json));
            IOException recipes = assertThrows(IOException.class, () -> prepareRecipes(layers).publish());
            IOException world = assertThrows(IOException.class, () -> MachineRecipeRuntime.prepareSpawnFluidTagIds(layers));
            for (IOException failure : Arrays.asList(recipes, world)) {
                assertTrue(failure.getMessage(), failure.getMessage().contains("reference " + target + " in #test:b"));
                assertTrue(failure.getMessage(), failure.getMessage().contains("b.json"));
            }
            assertSame(previousIntake, MachineRecipeRuntime.serverHoneyIntake());
            assertSame(previousFuels, HoneyGeneratorRecipes.current());
        }

        private static MachineRecipeRuntime.Snapshot prepareRecipes(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers)
                throws IOException {
            return MachineRecipeRuntime.prepare(Collections.emptyMap(), layers, RecipeItemTags.none(),
                    Collections.emptyMap(), LegacyRecipeOrder.FILE_ORDER);
        }
    }

    private static List<LegacyDataPacks.Resource> layer(Path root, String file, String json) throws IOException {
        return Collections.singletonList(resource(root, file, json));
    }

    private static LegacyDataPacks.Resource resource(Path root, String file, String json) throws IOException {
        Files.write(root.resolve(file), json.getBytes(UTF_8));
        return LegacyDataPacks.readConfigFile(root, file);
    }
}
