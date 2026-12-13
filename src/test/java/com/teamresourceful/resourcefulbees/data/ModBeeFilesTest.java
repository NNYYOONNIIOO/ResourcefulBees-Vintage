package com.teamresourceful.resourcefulbees.data;

import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class ModBeeFilesTest {
    @Rule public final TemporaryFolder fixture = new TemporaryFolder();

    @Test public void discoversDirectoryAndJarWithNestedNamesWithoutReplacingLocalFiles() throws IOException {
        Path config = fixture.newFolder("config").toPath();
        write(config, "bees/Coal.json", 700);
        Path dir = fixture.newFolder("dir-mod").toPath();
        write(dir, "data/pack_dir/resourcefulbees/bees/Nested/Alpha Bee.v2.json", 800);
        write(dir, "data/resourcefulbees/resourcefulbees/bees/Coal.json", 900);
        write(dir, "assets/pack_dir/resourcefulbees/bees/Ignored.json", 900);
        write(dir, "data/pack_dir/othermod/bees/Ignored.json", 900);
        Path jar = fixture.getRoot().toPath().resolve("jar-mod.jar");
        try (ZipOutputStream file = new ZipOutputStream(Files.newOutputStream(jar))) {
            write(file, "data/pack_zip/resourcefulbees/bees/Nested/Alpha Bee.v2.json", 1000);
            write(file, "data/pack_zip/resourcefulbees/traits/Ignored.json", 1100);
        }
        BundledDefaults definitions = BundledDefaults.loadStartup(config, false, false, false, Arrays.asList(dir, jar, jar));
        assertEquals(3, definitions.ids(BundledDefaults.Kind.BEE).size());
        assertTiming(700, definitions, "resourcefulbees", "coal_bee");
        assertTiming(800, definitions, "pack_dir", "nested/alpha_bee.v2_bee");
        assertTiming(1000, definitions, "pack_zip", "nested/alpha_bee.v2_bee");
    }

    @Test public void twoPhysicalSourcesWithDuplicateIdsAreReported() throws IOException {
        Path config = fixture.newFolder("config").toPath();
        Path one = fixture.newFolder("first-source").toPath();
        Path two = fixture.newFolder("second-source").toPath();
        write(one, "data/pack/resourcefulbees/bees/Some Bee.json", 700);
        write(two, "data/pack/resourcefulbees/bees/some_bee.json", 800);
        try {
            BundledDefaults.loadStartup(config, false, false, false, Arrays.asList(one, two));
            fail("expected normalized ID collision");
        } catch (IOException error) {
            String message = error.getMessage();
            assertTrue(message, message.contains("Duplicate external bee pack:some_bee_bee"));
            assertTrue(message, message.contains("first-source") && message.contains("second-source"));
        }
    }

    @Test public void warnsRatherThanRegisteringIdsThatVanillaWouldLoseOnReload() throws IOException {
        Path config = fixture.newFolder("config").toPath();
        Path dir = fixture.newFolder("dir-mod").toPath();
        write(dir, "data/a/resourcefulbees/bees/Alpha.json", 800);
        try {
            BundledDefaults.loadStartup(config, false, false, false, Collections.singletonList(dir));
            fail("expected one-letter namespace error");
        } catch (IOException error) {
            assertTrue(error.getMessage(), error.getMessage().contains("single-letter namespace"));
        }
    }

    private static void assertTiming(int time, BundledDefaults definitions, String namespace, String path) {
        assertEquals(time, BeeDefinition.load(definitions, new ResourceLocation(namespace, path)).hiveTime());
    }

    private static byte[] data(int time) {
        return ("{\"resourcefulbees:core/v1\":{\"maxTimeInHive\":" + time + "}}").getBytes(StandardCharsets.UTF_8);
    }

    private static void write(Path root, String entry, int time) throws IOException {
        Path file = root.resolve(entry);
        Files.createDirectories(file.getParent());
        Files.write(file, data(time));
    }

    private static void write(ZipOutputStream archive, String name, int time) throws IOException {
        archive.putNextEntry(new ZipEntry(name));
        archive.write(data(time));
        archive.closeEntry();
    }
}
