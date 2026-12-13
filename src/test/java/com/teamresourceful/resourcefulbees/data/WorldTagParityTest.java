package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public final class WorldTagParityTest {
    @Rule public final TemporaryFolder packs = new TemporaryFolder();

    @Test public void itemsRemoveInheritedMembersAndKeepSubtypeOrderAcrossLayers() throws Throwable { verify("items"); }
    @Test public void entityRequiredEdgeWinsOverOptionalBackEdgeAndEmptyReplacementIsAuthoritative() throws Throwable {
        verify("entities");
    }
    @Test public void blockSmallFlowersOverrideReachesFlowersWithoutReplacingTallFlowers() throws Throwable { verify("flowers"); }
    @Test public void mushroomCompatibilityTagFollowsModernSubstrateButCanBeReplacedIndependently() throws Throwable {
        verify("substrates");
    }
    @Test public void optionalityAndRemoveCannotHideInvalidDeclarations() throws Throwable { verify("invalid"); }

    private void verify(String method) throws Throwable {
        // Keep the pinned FFD and its Forge remapper away from other tests' registries.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                Class<?> checks = isolated.loadClass(Checks.class.getName());
                Object fixture = checks.getConstructor(Path.class).newInstance(packs.getRoot().toPath());
                checks.getMethod(method).invoke(fixture);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private final Path packs;

        public Checks(Path packs) throws ReflectiveOperationException {
            this.packs = packs;
            Bootstrap.register();
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            remapperField("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            remapperField("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            remapperField("methodNameMaps", ImmutableMap.of());
        }

        private static void remapperField(String name, Object value) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
        }

        public void items() throws IOException {
            ResourceLocation input = id("r67:input"), child = id("r67:fuel");
            tag("item", "10-low", "r67:fuel", "{\"values\":[\"minecraft:coal\",\"minecraft:charcoal\","
                    + "\"minecraft:slime_block\",\"minecraft:slime\"]}");
            tag("item", "10-low", "r67:cut", "{\"values\":[\"minecraft:stick\"]}");
            tag("item", "10-low", "r67:input", "{\"values\":[\"#r67:fuel\",\"minecraft:stick\"]}");
            RecipeItemTags low = RecipeItemTags.prepare(layers("item"));
            assertTrue(low.matches(input, new ItemStack(Items.COAL)));
            assertTrue(low.matches(input, new ItemStack(Blocks.SLIME_BLOCK)));
            tag("item", "20-cut", "r67:input", "{\"values\":[\"minecraft:apple\"],\"remove\":[\"minecraft:coal\","
                    + "\"minecraft:slime\",\"#r67:cut\",\"#r67:absent\",\"r67:missing_item\"]}");
            RecipeItemTags cut = RecipeItemTags.prepare(layers("item"));
            assertEquals(Arrays.asList("minecraft:coal@1", "minecraft:apple@0"), stackKeys(cut.displayStacks(input)));
            assertFalse(cut.matches(input, new ItemStack(Items.COAL)));
            assertFalse(cut.matches(input, new ItemStack(Blocks.SLIME_BLOCK)));
            assertFalse(cut.matches(input, new ItemStack(Items.STICK)));
            assertEquals(Arrays.asList("minecraft:coal@0", "minecraft:coal@1", "minecraft:slime@0"), stackKeys(low.displayStacks(child)));
            assertEquals(stackKeys(low.displayStacks(child)), stackKeys(cut.displayStacks(child)));
            tag("item", "30-readd", "r67:input", "{\"values\":[\"minecraft:coal\"]}");
            RecipeItemTags readded = RecipeItemTags.prepare(layers("item"));
            assertEquals(Arrays.asList("minecraft:coal@1", "minecraft:apple@0", "minecraft:coal@0"),
                    stackKeys(readded.displayStacks(input)));
            assertTrue(readded.matches(input, new ItemStack(Items.COAL, 3)));
            assertFalse(cut.matches(input, new ItemStack(Items.COAL)));
        }

        public void entities() throws IOException {
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(FFDEntities.BEE_ID));
            ResourceLocation base = id("r67:a_base"), child = id("r67:b_child");
            ResourceLocation pig = id("minecraft:pig"), cow = id("minecraft:cow"), sheep = id("minecraft:sheep");
            tag("entity_type", "10-low", "r67:a_base", "{\"values\":[\"minecraft:pig\","
                    + "{\"id\":\"#r67:b_child\",\"required\":false},{\"id\":\"#r67:absent\",\"required\":false},"
                    + "{\"id\":\"#r67:z_optional\",\"required\":false}]}");
            tag("entity_type", "10-low", "r67:z_optional", "{\"values\":[\"minecraft:sheep\"]}");
            tag("entity_type", "10-low", "r67:b_child", "{\"values\":[\"#r67:a_base\",\"minecraft:cow\",\"minecraft:bee\",\""
                    + FFDEntities.BEE_ID + "\"]}");
            Map<ResourceLocation, Set<ResourceLocation>> initial = RecipeEntityTags.prepare(layers("entity_type"));
            assertEquals(Arrays.asList(pig, sheep), new ArrayList<>(initial.get(base)));
            assertEquals(Arrays.asList(pig, sheep, cow, FFDEntities.BEE_ID), new ArrayList<>(initial.get(child)));
            assertEquals(Collections.singleton(FFDEntities.BEE_ID), initial.get(RecipeEntityTags.INHABITANTS));
            assertFalse(initial.containsKey(id("r67:absent")));
            tag("entity_type", "20-overlay", "r67:b_child", "{\"values\":[],\"remove\":[\"minecraft:pig\",\""
                    + FFDEntities.BEE_ID + "\"]}");
            assertEquals(Arrays.asList(sheep, cow), new ArrayList<>(RecipeEntityTags.prepare(layers("entity_type")).get(child)));
            tag("entity_type", "20-overlay", "r67:a_base", "{\"replace\":true,\"values\":[\"#r67:b_child\"]}");
            IOException cycle = assertThrows(IOException.class, () -> RecipeEntityTags.prepare(layers("entity_type")));
            assertTrue(cycle.getMessage(), cycle.getMessage().contains("#r67:a_base"));
            assertTrue(cycle.getMessage(), cycle.getMessage().contains("b_child.json"));
            tag("entity_type", "30-replace", "r67:a_base", "{\"replace\":true,\"values\":[]}");
            Map<ResourceLocation, Set<ResourceLocation>> replaced = RecipeEntityTags.prepare(layers("entity_type"));
            assertEquals(Collections.emptySet(), replaced.get(base));
            assertEquals(Collections.singleton(cow), replaced.get(child));
            assertTrue(initial.get(child).contains(pig));
        }

        public void flowers() throws IOException {
            ResourceLocation flowers = id("minecraft:flowers"), small = id("minecraft:small_flowers");
            ResourceLocation poppy = id("minecraft:poppy"), orchid = id("minecraft:blue_orchid"), peony = id("minecraft:peony");
            Map<ResourceLocation, Set<ResourceLocation>> initial = LegacyBeeIngredients.prepareBlockTags(layers("block")).flowers;
            assertTrue(initial.get(flowers).contains(poppy));
            assertTrue(initial.get(flowers).contains(peony));
            for (String unavailable : Arrays.asList("open_eyeblossom", "closed_eyeblossom", "wildflowers", "cactus_flower")) {
                assertFalse(initial.get(flowers).contains(id("minecraft:" + unavailable)));
            }
            tag("block", "10-subtag", "minecraft:small_flowers", "{\"replace\":true,\"values\":[\"minecraft:blue_orchid\"]}");
            Map<ResourceLocation, Set<ResourceLocation>> replaced = LegacyBeeIngredients.prepareBlockTags(layers("block")).flowers;
            assertEquals(Collections.singleton(orchid), replaced.get(small));
            assertTrue(replaced.get(flowers).contains(orchid));
            assertTrue(replaced.get(flowers).contains(peony));
            assertFalse(replaced.get(flowers).contains(poppy));
            tag("block", "20-parent", "minecraft:flowers", "{\"values\":[],\"remove\":[\"#minecraft:small_flowers\"]}");
            Map<ResourceLocation, Set<ResourceLocation>> cut = LegacyBeeIngredients.prepareBlockTags(layers("block")).flowers;
            assertEquals(Collections.singleton(orchid), cut.get(small));
            assertFalse(cut.get(flowers).contains(orchid));
            assertTrue(cut.get(flowers).contains(peony));
            assertTrue(initial.get(flowers).contains(poppy));
        }

        public void substrates() throws IOException {
            ForgeRegistries.BLOCKS.registerAll(FFDBlocks.CRIMSON_NYLIUM, FFDBlocks.WARPED_NYLIUM);
            ResourceLocation legacy = id("minecraft:mushroom_grow_block"), canonical = id("minecraft:overrides_mushroom_light_requirement");
            ResourceLocation podzol = id("minecraft:podzol"), mycelium = id("minecraft:mycelium");
            Map<ResourceLocation, Set<ResourceLocation>> initial = LegacyBeeIngredients.prepareBlockTags(layers("block")).flowers;
            assertEquals(Arrays.asList(mycelium, podzol, id("minecraft:crimson_nylium"), id("minecraft:warped_nylium")),
                    new ArrayList<>(initial.get(legacy)));
            assertFalse(initial.get(legacy).contains(id("minecraft:red_mushroom")));
            assertEquals(initial.get(legacy), initial.get(canonical));
            assertEquals(Collections.singleton(id("minecraft:quartz_block")), initial.get(id("c:storage_blocks/quartz")));
            tag("block", "10-canonical", canonical.toString(), "{\"replace\":true,\"values\":[\"minecraft:podzol\"]}");
            Map<ResourceLocation, Set<ResourceLocation>> replaced = LegacyBeeIngredients.prepareBlockTags(layers("block")).flowers;
            assertEquals(Collections.singleton(podzol), replaced.get(legacy));
            assertEquals(replaced.get(canonical), replaced.get(legacy));
            tag("block", "20-legacy", legacy.toString(), "{\"replace\":true,\"values\":[]}");
            Map<ResourceLocation, Set<ResourceLocation>> empty = LegacyBeeIngredients.prepareBlockTags(layers("block")).flowers;
            assertEquals(Collections.emptySet(), empty.get(legacy));
            assertEquals(Collections.singleton(podzol), empty.get(canonical));
            assertTrue(initial.get(legacy).contains(mycelium));
        }

        public void invalid() throws IOException {
            tag("item", "10-invalid", "r67:broken", "{\"values\":[\"r67:no_item\"],\"remove\":[\"r67:no_item\"]}");
            IOException unresolved = assertThrows(IOException.class, () -> RecipeItemTags.prepare(layers("item")));
            assertTrue(unresolved.getMessage(), unresolved.getMessage().contains("r67:no_item"));
            assertTrue(unresolved.getMessage(), unresolved.getMessage().contains("broken.json"));
            tag("item", "20-replace", "r67:broken", "{\"replace\":true,\"values\":[]}");
            assertTrue(RecipeItemTags.prepare(layers("item")).displayStacks(id("r67:broken")).isEmpty());
            tag("block", "10-invalid", "r67:broken", "{\"values\":[{\"id\":\"#r67:Invalid\",\"required\":false}]}");
            IOException malformed = assertThrows(IOException.class, () -> LegacyBeeIngredients.prepareBlockTags(layers("block")));
            assertTrue(malformed.getMessage(), malformed.getMessage().contains("Invalid tag r67:broken"));
            assertTrue(malformed.getMessage(), malformed.getMessage().contains("broken.json"));
            assertTrue(malformed.getMessage(), malformed.getMessage().contains("r67:Invalid"));
        }

        private Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers(String kind) throws IOException {
            String directory = "tags/" + kind;
            return LegacyDataPacks.scan(Collections.emptyList(), packs, Collections.singleton(directory)).layers(directory);
        }

        private void tag(String kind, String pack, String name, String json) throws IOException {
            ResourceLocation tag = id(name);
            Path root = packs.resolve(pack);
            Path file = root.resolve("data/" + tag.getResourceDomain() + "/tags/" + kind + "/" + tag.getResourcePath() + ".json");
            Files.createDirectories(file.getParent());
            Files.write(root.resolve("pack.mcmeta"), "{\"pack\":{}}".getBytes(StandardCharsets.UTF_8));
            Files.write(file, json.getBytes(StandardCharsets.UTF_8));
        }

        private static List<String> stackKeys(List<ItemStack> stacks) {
            return stacks.stream().map(stack -> stack.getItem().getRegistryName() + "@" + stack.getMetadata()).collect(Collectors.toList());
        }

        private static ResourceLocation id(String name) { return BeeTraits.modernId(name); }
    }
}
