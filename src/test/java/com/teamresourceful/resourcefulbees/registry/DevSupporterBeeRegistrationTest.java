package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.BundledBeeTypes;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.entity.EntityThrownPollen;
import com.teamresourceful.resourcefulbees.item.ItemBeeEgg;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.EntityRegistry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class DevSupporterBeeRegistrationTest {
    // Frozen c74b91b tracking order, intentionally not read from the generator input.
    private static final List<String> ORIGINAL = Arrays.asList(
            "coal_bee", "beeper_bee", "brown_mushroom_bee", "courier_bee", "crimson_fungus_bee",
            "diamond_bee", "dragon_bee", "dungeon_bee", "emerald_bee", "ender_bee", "gold_bee", "icy_bee",
            "iron_bee", "lapis_bee", "nether_quartz_bee", "netherite_bee", "pigman_bee", "red_mushroom_bee",
            "redstone_bee", "rgbee_bee", "skeleton_bee", "slimy_bee", "warped_fungus_bee", "wither_bee", "zombee_bee");

    @Test
    public void flagsSelectIndependentBundlesWithoutRenumberingAnyBee() throws Exception {
        assertTrue(PortConfig.enableDevBees);
        assertTrue(PortConfig.enableSupporterBees);
        checkSelection(false, false);
        checkSelection(true, false);
        checkSelection(false, true);
        checkSelection(true, true);
    }

    private static void checkSelection(boolean dev, boolean supporter) throws Exception {
        Map<ResourceLocation, Integer> wanted = new LinkedHashMap<>();
        for (int i = 0; i < ORIGINAL.size(); i++) wanted.put(id(ORIGINAL.get(i)), i);
        if (dev) {
            wanted.put(id("kitten_bee"), 25);
            wanted.put(id("oreo_bee"), 26);
            wanted.put(id("yeti_bee"), 27);
            wanted.put(id("starry_bee"), 29);
        }
        if (supporter) wanted.put(id("abbee_bee"), 28);
        BundledDefaults defaults = BundledDefaults.load(dev, supporter);
        assertEquals(wanted.keySet(), defaults.ids(BundledDefaults.Kind.BEE));
        Map<ResourceLocation, Integer> declared = new LinkedHashMap<>();
        HashSet<Class<?>> types = new HashSet<>();
        BundledBeeTypes.register(defaults.devBeesEnabled(), defaults.supporterBeesEnabled(), (path, discriminator, type) -> {
            assertNull(declared.put(id(path), discriminator));
            assertTrue("Duplicate entity class for " + path, types.add(type));
        });
        assertEquals(wanted, declared);
        assertEquals(dev, defaults.definition(BundledDefaults.Kind.TRAIT, id("kitten")).isPresent());
        assertEquals(dev, defaults.definition(BundledDefaults.Kind.TRAIT, id("oreo")).isPresent());
        assertEquals(dev, defaults.definition(BundledDefaults.Kind.TRAIT, id("starry")).isPresent());
        assertEquals(supporter, defaults.definition(BundledDefaults.Kind.TRAIT, id("clingy")).isPresent());
    }

    @Rule public final TemporaryFolder modSources = new TemporaryFolder();

    @Test
    public void forgeEntriesAndEggsUseTheExactEntityIdentities() throws Exception {
        Bootstrap.register();
        Path source = modSources.newFolder("source").toPath();
        for (String namespace : new String[] {"pack_a", "pack_b"}) {
            Path entry = source.resolve("data/" + namespace + "/resourcefulbees/bees/Nested/Coal.json");
            Files.createDirectories(entry.getParent());
            Files.write(entry, "{}".getBytes(StandardCharsets.UTF_8));
        }
        for (int i = 0; i < 72; i++) {
            Path entry = source.resolve(String.format(java.util.Locale.ROOT,
                    "data/pack_z/resourcefulbees/bees/species_%02d.json", i));
            Files.createDirectories(entry.getParent());
            Files.write(entry, "{}".getBytes(StandardCharsets.UTF_8));
        }
        BeeContent.load(BundledDefaults.loadStartup(modSources.newFolder("config").toPath(), true,
                PortConfig.enableDevBees, PortConfig.enableSupporterBees, Collections.singletonList(source)));
        RegistryEvent.Register<EntityEntry> event = new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES);
        ApiaryContent.entities(event);
        BeeContent.registerEntities(event);
        EntityEntry pollen = ForgeRegistries.ENTITIES.getValue(id("thrown_pollen"));
        assertNotNull(pollen);
        assertSame(EntityThrownPollen.class, pollen.getEntityClass());
        assertEquals(100, EntityRegistry.instance().lookupModSpawn(EntityThrownPollen.class, false).getModEntityId());
        BeeContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        Map<ResourceLocation, Class<? extends EntityResourcefulBee>> types = new LinkedHashMap<>();
        Map<Integer, ResourceLocation> trackers = new LinkedHashMap<>();
        trackers.put(100, id("thrown_pollen"));
        BeeContent.forEachType((bee, discriminator, type) -> {
            types.put(bee, type);
            assertNull("Duplicate tracker " + discriminator + " at " + bee, trackers.put(discriminator, bee));
            EntityEntry entity = ForgeRegistries.ENTITIES.getValue(bee);
            assertNotNull(bee.toString(), entity);
            assertSame(type, entity.getEntityClass());
            assertEquals(bee, EntityList.getKey(type));
            assertEquals(discriminator, EntityRegistry.instance().lookupModSpawn(type, false).getModEntityId());
            assertNull("No generic vanilla egg entry for " + bee, entity.getEgg());
            Item item = ForgeRegistries.ITEMS.getValue(BeeContent.eggId(bee));
            assertTrue(item instanceof ItemBeeEgg);
            assertSame(item, BeeContent.egg(bee));
            assertEquals(bee, ((ItemBeeEgg) item).beeId());
            assertEquals("item." + PortContent.translationPath(BeeContent.eggId(bee)), item.getUnlocalizedName());
        });
        assertEquals(104, types.size());
        assertEquals(new ResourceLocation("pack_z", "species_67_bee"), trackers.get(99));
        assertEquals(new ResourceLocation("pack_z", "species_68_bee"), trackers.get(101));
        assertNotNull(types.get(new ResourceLocation("pack_a", "nested/coal_bee")));
        assertNotNull(types.get(new ResourceLocation("pack_b", "nested/coal_bee")));
        assertNotSame(types.get(new ResourceLocation("pack_a", "nested/coal_bee")), types.get(new ResourceLocation("pack_b", "nested/coal_bee")));
        assertEquals("EntityKittenBee", types.get(id("kitten_bee")).getSimpleName());
        assertEquals("EntityOreoBee", types.get(id("oreo_bee")).getSimpleName());
        assertEquals("EntityYetiBee", types.get(id("yeti_bee")).getSimpleName());
        assertEquals("EntityAbbeeBee", types.get(id("abbee_bee")).getSimpleName());
        assertEquals("EntityStarryBee", types.get(id("starry_bee")).getSimpleName());
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
}
