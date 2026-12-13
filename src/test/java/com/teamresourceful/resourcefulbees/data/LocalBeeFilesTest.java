package com.teamresourceful.resourcefulbees.data;

import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class LocalBeeFilesTest {
    @Rule public final TemporaryFolder config = new TemporaryFolder();

    @Test public void copiesTheOriginalBytesAndHonorsTheReplaceToggle() throws IOException {
        Path root = config.getRoot().toPath();
        BundledDefaults generated = BundledDefaults.loadStartup(root, true, false, false);
        assertEquals(BundledDefaults.load().ids(BundledDefaults.Kind.BEE), generated.ids(BundledDefaults.Kind.BEE));
        assertFalse(Files.exists(root.resolve("bees/Kitten.json")));
        Path coal = root.resolve("bees/Coal.json");
        try (InputStream original = BundledDefaults.class.getResourceAsStream("/resourcefulbees-port/defaults/default_bees/Coal.json")) {
            assertNotNull(original);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] block = new byte[4096];
            for (int n; (n = original.read(block)) != -1;) buffer.write(block, 0, n);
            assertArrayEquals(buffer.toByteArray(), Files.readAllBytes(coal));
        }
        write(coal, 999);
        assertEquals(999, BeeDefinition.load(BundledDefaults.loadStartup(root, false, false, false), id("coal")).hiveTime());
        assertEquals(600, BeeDefinition.load(BundledDefaults.loadStartup(root, true, false, false), id("coal")).hiveTime());
        Files.delete(coal);
        assertFalse(BundledDefaults.loadStartup(root, false, false, false).ids(BundledDefaults.Kind.BEE).contains(id("coal")));
    }

    @Test public void readsNestedLooseAndZipFilesAndPreservesOptionalPriority() throws IOException {
        Path root = config.getRoot().toPath();
        Path bees = Files.createDirectories(root.resolve("bees"));
        Path nested = Files.createDirectories(bees.resolve("extra"));
        write(nested.resolve("Local Bee.v2.json"), 910);
        write(nested.resolve("Kitten.json"), 999);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(bees.resolve("test.zip")))) {
            zip(zip, "different/Local Bee.json", 1300);
            zip(zip, "more/Another Bee.json", 1400);
        }
        BundledDefaults local = BundledDefaults.loadStartup(root, false, false, false);
        Set<ResourceLocation> expected = new HashSet<>(Arrays.asList(id("local_bee"), id("another_bee"), id("kitten")));
        assertEquals(expected, local.ids(BundledDefaults.Kind.BEE));
        BeeDefinition minimal = BeeDefinition.load(local, id("local_bee"));
        assertEquals(910, minimal.hiveTime());
        assertEquals("missing_texture", minimal.texture());
        assertEquals(new ResourceLocation("resourcefulbees:base"), minimal.model());
        assertEquals(1400, BeeDefinition.load(local, id("another_bee")).hiveTime());
        assertEquals(999, BeeDefinition.load(local, id("kitten")).hiveTime());
        BundledDefaults optionalFirst = BundledDefaults.loadStartup(root, false, true, false);
        assertEquals(600, BeeDefinition.load(optionalFirst, id("kitten")).hiveTime());
        assertFalse(optionalFirst.ids(BundledDefaults.Kind.BEE).contains(id("coal")));
    }

    @Test public void diagnosesAFileThatIsNotAJsonObject() throws IOException {
        Path root = config.getRoot().toPath();
        Path bees = Files.createDirectories(root.resolve("bees"));
        Files.write(bees.resolve("Broken.json"), "[]".getBytes(StandardCharsets.UTF_8));
        try {
            BundledDefaults.loadStartup(root, false, false, false);
            fail("expected a useful profile load error");
        } catch (IOException error) { assertTrue(error.getMessage(), error.getMessage().contains("Broken.json")); }
    }

    private static ResourceLocation id(String filename) { return new ResourceLocation("resourcefulbees", filename + "_bee"); }
    private static byte[] definition(int timing) {
        return ("{\"resourcefulbees:core/v1\":{\"maxTimeInHive\":" + timing + "}}").getBytes(StandardCharsets.UTF_8);
    }
    private static void write(Path file, int timing) throws IOException { Files.write(file, definition(timing)); }
    private static void zip(ZipOutputStream zip, String name, int timing) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(definition(timing));
        zip.closeEntry();
    }
}
