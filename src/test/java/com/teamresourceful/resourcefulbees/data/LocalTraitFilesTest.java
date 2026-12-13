package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class LocalTraitFilesTest {
    @Rule public final TemporaryFolder configs = new TemporaryFolder();

    @Test
    public void defaultsUseTheOriginalConfigDirectoryAndFollowTheCopyFlag() throws IOException {
        Path config = configs.newFolder().toPath();
        BundledDefaults initial = BundledDefaults.loadStartup(config, true, false, false);
        Path sculkFile = config.resolve("bee_traits/sculk.json");
        byte[] original = Files.readAllBytes(sculkFile);
        try (InputStream packaged = BundledDefaults.class.getResourceAsStream("/resourcefulbees-port/defaults/default_traits/sculk.json")) {
            assertNotNull(packaged);
            for (byte value : original) assertEquals(value & 255, packaged.read());
            assertEquals(-1, packaged.read());
        }
        ResourceLocation sculk = id("sculk");
        assertEquals(BundledDefaults.load().ids(BundledDefaults.Kind.TRAIT), initial.ids(BundledDefaults.Kind.TRAIT));
        Files.write(sculkFile, "{\"displayItem\":\"minecraft:book\"}".getBytes(StandardCharsets.UTF_8));
        BundledDefaults edited = BundledDefaults.loadStartup(config, false, false, false);
        assertEquals("minecraft:book", edited.definition(BundledDefaults.Kind.TRAIT, sculk).get().get("displayItem").getAsString());
        Files.delete(sculkFile);
        assertFalse(BundledDefaults.loadStartup(config, false, false, false).ids(BundledDefaults.Kind.TRAIT).contains(sculk));
        BundledDefaults.loadStartup(config, true, false, false);
        assertArrayEquals(original, Files.readAllBytes(sculkFile));
        assertFalse(Files.exists(config.resolve("traits")));
    }

    @Test
    public void localLooseAndArchivedTraitsReachTheSameBeeProfile() throws IOException {
        Path config = configs.newFolder().toPath();
        Path directory = Files.createDirectories(config.resolve("bee_traits"));
        Files.write(directory.resolve("First Ward.extra.json"), "{\"potionImmunities\":[\"minecraft:poison\"]}".getBytes(StandardCharsets.UTF_8));
        zip(directory.resolve("traits.zip"), "nested/Second Ward.json", "{\"potionImmunities\":[\"minecraft:slowness\"]}");
        BundledDefaults data = BundledDefaults.loadStartup(config, false, false, false);
        JsonObject raw = new JsonParser().parse("{\"resourcefulbees:trait/v1\":{\"traits\":[\"resourcefulbees:first_ward\",\"resourcefulbees:second_ward\"]}}").getAsJsonObject();
        BeeTraits traits = BeeDefinition.decode(data, id("fixture_bee"), raw).traits();
        assertEquals(new HashSet<>(Arrays.asList(new ResourceLocation("minecraft:poison"), new ResourceLocation("minecraft:slowness"))),
                traits.potionImmunities);
    }

    @Test
    public void rebindsExistingBeeProfilesAndDoesNotCopyDefaultsAgain() throws IOException {
        Path config = configs.newFolder().toPath();
        BundledDefaults startup = BundledDefaults.loadStartup(config, true, true, true);
        ResourceLocation sculk = id("sculk");
        ResourceLocation change = id("guard");
        JsonObject raw = new JsonParser().parse("{\"resourcefulbees:trait/v1\":{"
                + "\"traits\":[\"resourcefulbees:guard\",\"resourcefulbees:sculk\"],\"auraRange\":11,\"sculkCharge\":100}}")
                .getAsJsonObject();
        BeeTraits original = BeeDefinition.decode(startup, id("fixture_bee"), raw).traits();
        assertTrue(original.abilities.contains(sculk));
        assertTrue(original.damageImmunities.isEmpty());

        Files.delete(config.resolve("bee_traits/sculk.json"));
        Files.write(config.resolve("bee_traits/Guard.json"), "{\"damageImmunities\":[\"cactus\"]}".getBytes(StandardCharsets.UTF_8));
        java.util.Map<ResourceLocation, JsonObject> traits = BundledDefaults.loadLocalTraits(config, true, true);
        assertTrue(traits.containsKey(id("clingy")));
        assertTrue(traits.containsKey(id("starry")));
        assertFalse(traits.containsKey(sculk));
        assertTrue(traits.containsKey(change));
        assertFalse(Files.exists(config.resolve("bee_traits/sculk.json")));
        BeeTraits rebound = original.resolve(traits);
        assertTrue(rebound.abilities.isEmpty());
        assertTrue(rebound.damageImmunities.contains("cactus"));
        assertEquals(original.ids, rebound.ids);
        assertEquals(11, rebound.auraRange);
        assertEquals(100, rebound.sculkCharge);
        assertTrue(original.abilities.contains(sculk));
        assertTrue(original.damageImmunities.isEmpty());
    }

    @Test
    public void duplicateTraitsNameTheConflictingDefinition() throws IOException {
        Path config = configs.newFolder().toPath();
        Path directory = Files.createDirectories(config.resolve("bee_traits"));
        Files.write(directory.resolve("Starry.json"), "{}".getBytes(StandardCharsets.UTF_8));
        IOException bundled = assertThrows(IOException.class, () -> BundledDefaults.loadStartup(config, false, true, false));
        assertTrue(bundled.getMessage(), bundled.getMessage().contains("Duplicate trait definition: resourcefulbees:starry"));
        assertTrue(BundledDefaults.loadStartup(config, false, false, false).ids(BundledDefaults.Kind.TRAIT).contains(id("starry")));
        zip(directory.resolve("traits.zip"), "another/Starry.json", "{}");
        IOException archived = assertThrows(IOException.class, () -> BundledDefaults.loadStartup(config, false, false, false));
        assertTrue(archived.getMessage(), archived.getMessage().contains("traits.zip:another/Starry.json"));
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }

    private static void zip(Path file, String entry, String body) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry(entry));
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }
}
