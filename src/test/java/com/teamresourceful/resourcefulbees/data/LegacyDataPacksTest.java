package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.loot.BeeDeathLoot;
import net.minecraft.util.ResourceLocation;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public final class LegacyDataPacksTest {
    private static final String TRAITS = "resourcefulbees/traits";
    private static final String ABILITIES = "resourcefulbees/abilities";
    private static final String META = "{\"pack\":{\"description\":\"fixture\",\"min_format\":101,\"max_format\":101}}";
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void worldZipOverridesDirectoryAndLoadedModBeforeJsonDecoding() throws IOException {
        Path mod = temporary.newFolder("mod").toPath();
        Path world = temporary.newFolder("packs").toPath();
        Path folder = world.resolve("a-folder");
        String trait = "data/orchard/" + TRAITS + "/nested/guard.json";
        write(mod.resolve(trait), "[ overwritten ]");
        write(mod.resolve("data/extra/" + TRAITS + "/nested/guard.json"), "{\"value\":1}");
        write(mod.resolve("data/orchard/" + ABILITIES + "/kick.json"), "{\"type\":\"resourcefulbees:slimy\"}");
        write(mod.resolve("data/orchard/unrequested/bad.json"), "not a JSON object");
        write(folder.resolve("pack.mcmeta"), META);
        write(folder.resolve(trait), "{\"value\":2}");
        write(world.resolve("zz-no-metadata").resolve(trait), "should not be loaded");
        Path archive = world.resolve("z-overlay.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "pack.mcmeta", META);
            entry(zip, trait, "{\"value\":3}");
            entry(zip, "data/orchard/" + TRAITS + "/../../escape.json", "should not be loaded");
            entry(zip, "data/orchard/" + TRAITS + "/Nested.json", "should not be loaded");
        }

        Map<String, Map<ResourceLocation, LegacyDataPacks.Resource>> data =
                LegacyDataPacks.load(Arrays.asList(mod, mod), world, TRAITS, ABILITIES);
        Map<ResourceLocation, LegacyDataPacks.Resource> traits = data.get(TRAITS);
        assertEquals(2, traits.size());
        LegacyDataPacks.Resource guard = traits.get(new ResourceLocation("orchard", "nested/guard"));
        assertEquals(3, guard.object().get("value").getAsInt());
        assertTrue(guard.source(), guard.source().contains("z-overlay.zip:" + trait));
        assertEquals(1, traits.get(new ResourceLocation("extra", "nested/guard")).object().get("value").getAsInt());
        guard.object().remove("value");
        assertTrue(guard.object().has("value"));
        assertEquals("resourcefulbees:slimy", data.get(ABILITIES).get(new ResourceLocation("orchard", "kick"))
                .object().get("type").getAsString());
        Files.delete(archive); // On Windows this also verifies the ZipFile was closed.
    }

    @Test public void onlyLiteralZipArchivesCanOverrideWorldResources() throws IOException {
        Path world = temporary.newFolder("archive-suffix").toPath();
        Path folder = world.resolve("10-directory.ZIP");
        String recipe = "data/orchard/recipe/shared.json";
        String tag = "data/orchard/tags/item/shared.json";
        write(folder.resolve("pack.mcmeta"), META);
        write(folder.resolve(recipe), "{}");
        write(folder.resolve(tag), "{\"values\":[]}");
        for (String name : Arrays.asList("20-lower.zip", "30-upper.ZIP", "40-mixed.Zip", "50-world.jar")) {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(world.resolve(name)))) {
                entry(zip, "pack.mcmeta", META);
                entry(zip, recipe, "{\"archive\":\"" + name + "\"}");
                entry(zip, tag, "{\"values\":[]}");
            }
        }

        LegacyDataPacks.Snapshot data = LegacyDataPacks.scan(Collections.emptyList(), world,
                Collections.singleton("tags/item"), "recipe");
        ResourceLocation id = new ResourceLocation("orchard", "shared");
        LegacyDataPacks.Resource winner = data.winners("recipe").get(id);
        assertEquals("20-lower.zip", winner.object().get("archive").getAsString());
        List<LegacyDataPacks.Resource> stack = data.layers("tags/item").get(id);
        assertEquals(2, stack.size());
        assertEquals(folder.resolve(tag).toString(), stack.get(0).source());
        assertEquals(world.resolve("20-lower.zip") + ":" + tag, stack.get(1).source());
    }

    @Test public void worldArchiveSuffixIsCheckedBeforeOpeningZip() throws IOException {
        Path world = temporary.newFolder("broken-archive-suffix").toPath();
        Path notAPack = world.resolve("broken.ZIP");
        write(notAPack, "not a zip archive");
        assertTrue(LegacyDataPacks.load(Collections.emptyList(), world, "recipe").get("recipe").isEmpty());

        Path brokenPack = world.resolve("broken-pack.zip");
        Files.move(notAPack, brokenPack);
        try {
            LegacyDataPacks.load(Collections.emptyList(), world, "recipe");
            fail("A corrupt archive with the exact world ZIP suffix must still fail the candidate");
        } catch (IOException invalid) {
            assertTrue(invalid.getMessage(), invalid.getMessage().contains(brokenPack.toString()));
        }
    }

    @Test public void modJarHasNoWorldMetadataRequirementAndCanBeOverlaidByLaterMod() throws IOException {
        Path mods = temporary.newFolder("mods").toPath();
        Path first = mods.resolve("z-first.jar");
        Path second = mods.resolve("a-second.JAR");
        String trait = "data/a/" + TRAITS + "/nested/guard.json";
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(first))) { entry(zip, trait, "{}"); }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(second))) { entry(zip, trait, "{\"value\":2}"); }
        LegacyDataPacks.Resource override = LegacyDataPacks.load(Arrays.asList(first, second, first),
                mods.resolve("absent"), TRAITS).get(TRAITS).get(new ResourceLocation("a", "nested/guard"));
        assertEquals(2, override.object().get("value").getAsInt());
        assertTrue(override.source().contains("a-second.JAR:"));
    }

    @Test public void reportsTheInvalidWinningDefinitionWithItsOrigin() throws IOException {
        Path world = temporary.newFolder("bad-packs").toPath();
        Path folder = world.resolve("broken");
        write(folder.resolve("pack.mcmeta"), META);
        write(folder.resolve("data/orchard/" + TRAITS + "/broken.json"), "[]");
        try {
            LegacyDataPacks.load(Collections.emptyList(), world, TRAITS);
            fail("Invalid visible definition was accepted");
        } catch (IOException invalid) {
            assertTrue(invalid.getMessage(), invalid.getMessage().contains("Expected JSON object"));
            assertTrue(invalid.getMessage(), invalid.getMessage().contains("broken.json"));
        }
    }

    @Test public void scansRecipeWinnersAndMergesTagsFromTheSameModAndWorldPacks() throws IOException {
        String fluids = "tags/fluid";
        Path mod = temporary.newFolder("tag-mod").toPath();
        Path world = temporary.newFolder("tag-packs").toPath();
        String recipe = "data/c/recipe/chambers/nested.json", tag = "data/c/tags/fluid/mixed.json";
        write(mod.resolve(recipe), "invalid lower-priority recipe");
        write(mod.resolve(tag), "{\"values\":[\"minecraft:water\",\"minecraft:lava\"]}");
        Path worldFolder = world.resolve("a-world");
        write(worldFolder.resolve("pack.mcmeta"), META);
        write(worldFolder.resolve(tag), "{\"values\":[\"#pack:extras\"],\"remove\":[\"minecraft:lava\"]}");
        write(worldFolder.resolve("data/pack/tags/fluid/extras.json"), "{\"values\":["
                + "{\"id\":\"#c:absent\",\"required\":false},{\"id\":\"pack:absent\",\"required\":false},\"pack:amber\"]}");
        Path archive = world.resolve("z-overlay.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "pack.mcmeta", META);
            entry(zip, recipe, "{\"type\":\"resourcefulbees:solidification\"}");
            entry(zip, "data/c/tags/fluid/honey.json", "{\"replace\":true,\"values\":[]}");
        }
        LegacyDataPacks.Snapshot data = LegacyDataPacks.scan(Collections.singletonList(mod), world,
                Collections.singleton(fluids), "recipe");
        LegacyDataPacks.Resource winning = data.winners("recipe").get(new ResourceLocation("c", "chambers/nested"));
        assertEquals("resourcefulbees:solidification", winning.object().get("type").getAsString());
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> tags = data.layers(fluids);
        ResourceLocation mixed = new ResourceLocation("c", "mixed");
        ResourceLocation honey = new ResourceLocation("c", "honey");
        assertEquals(2, tags.get(mixed).size());
        Map<ResourceLocation, Set<String>> resolved = LegacyTags.resolve(tags, Collections.singletonMap(honey,
                Collections.singletonList(new ResourceLocation("resourcefulbees", "honey_fluid_source"))),
                id -> id.getResourcePath().equals("absent") ? null : id.toString());
        assertEquals(Arrays.asList("minecraft:water", "pack:amber"), Arrays.asList(resolved.get(mixed).toArray()));
        assertTrue("An explicit empty replacement must not fall back to the built-in tag", resolved.get(honey).isEmpty());
        Files.delete(archive);
    }

    @Test public void requiredBrokenTagReferenceReportsItsSource() throws IOException {
        String fluids = "tags/fluid";
        Path world = temporary.newFolder("required").toPath();
        Path pack = world.resolve("names");
        write(pack.resolve("pack.mcmeta"), META);
        write(pack.resolve("data/c/tags/fluid/broken.json"), "{\"values\":[\"#c:missing\"]}");
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> tags = LegacyDataPacks.scan(Collections.emptyList(), world,
                Collections.singleton(fluids)).layers(fluids);
        try {
            LegacyTags.resolve(tags, Collections.emptyMap(), Function.identity());
            fail("Missing required tag was accepted");
        } catch (IOException invalid) {
            assertTrue(invalid.getMessage(), invalid.getMessage().contains("#c:missing"));
            assertTrue(invalid.getMessage(), invalid.getMessage().contains("broken.json"));
        }
    }

    @Test public void priorityRootKeepsLayersAndIgnoresUnrelatedFiles() throws IOException {
        ResourceLocation early = new ResourceLocation("c", "prefix-extra"), plain = new ResourceLocation("aa", "prefix"),
                samePath = new ResourceLocation("aa", "prefix-extra"), later = new ResourceLocation("zz", "zz");
        Path mod = temporary.newFolder("priority-mod").toPath();
        Path world = temporary.newFolder("priority-packs").toPath();
        Path folder = world.resolve("a-folder");
        write(mod.resolve(LegacyRecipeOrder.PRIORITY_FILE), "{\"entries\":{\"c:prefix-extra\":6,\"zz:zz\":-8}}");
        write(folder.resolve("pack.mcmeta"), META);
        write(folder.resolve(LegacyRecipeOrder.PRIORITY_FILE), "{\"entries\":{\"zz:zz\":6,\"aa:prefix-extra\":6}}");
        write(folder.resolve("data/other/recipe_priorities.json"), "invalid; never requested");
        write(folder.resolve("data/neoforge/nested/recipe_priorities.json"), "invalid; never requested");
        Path archive = world.resolve("z-overlay.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "pack.mcmeta", META);
            entry(zip, LegacyRecipeOrder.PRIORITY_FILE, "{\"entries\":{\"aa:prefix\": 100,\"aa:prefix-extra\":6}}");
        }
        List<ResourceLocation> values = new ArrayList<>(Arrays.asList(later, plain, early, samePath));
        List<LegacyDataPacks.Resource> layers = LegacyDataPacks.scan(Collections.singletonList(mod), world, true,
                Collections.emptySet()).recipePriorities();
        assertEquals(3, layers.size());
        values.sort(LegacyRecipeOrder.prepare(layers));
        assertEquals(Arrays.asList(plain, samePath, early, later), values);
        Files.delete(archive);
        layers = LegacyDataPacks.scan(Collections.singletonList(mod), world, true, Collections.emptySet()).recipePriorities();
        assertEquals(2, layers.size());
        values.sort(LegacyRecipeOrder.prepare(layers));
        assertEquals(Arrays.asList(samePath, early, later, plain), values);
    }

    @Test public void priorityReplaceAndMalformedLayersFollowUpstreamListenerBoundaries() throws IOException {
        ResourceLocation early = new ResourceLocation("aa", "a"), middle = new ResourceLocation("bb", "b"),
                later = new ResourceLocation("cc", "c");
        Path world = temporary.newFolder("priority-bad").toPath();
        for (String pack : Arrays.asList("a", "b", "c")) write(world.resolve(pack + "/pack.mcmeta"), META);
        write(world.resolve("a/" + LegacyRecipeOrder.PRIORITY_FILE), "{\"entries\":{\"aa:a\":99,\"bb:b\":100}}");
        write(world.resolve("b/" + LegacyRecipeOrder.PRIORITY_FILE),
                "{\"replace\":true,\"entries\":{\"cc:c\":\"7\",\"bad?key\":0,\"aa:a\":255}}");
        write(world.resolve("c/" + LegacyRecipeOrder.PRIORITY_FILE), "[broken layer again");
        List<LegacyDataPacks.Resource> layers = LegacyDataPacks.scan(Collections.emptyList(), world, true,
                Collections.emptySet()).recipePriorities();
        assertEquals(2, layers.size());
        List<ResourceLocation> values = new ArrayList<>(Arrays.asList(middle, early, later));
        values.sort(LegacyRecipeOrder.prepare(layers));
        assertEquals(Arrays.asList(later, early, middle), values);
    }

    @Test public void directoryPackNamesAreLiteralEvenOnCaseInsensitiveFileSystems() throws IOException {
        Path world = temporary.newFolder("exact-packs").toPath();
        Path wrongMeta = world.resolve("wrong-meta"), wrongData = world.resolve("wrong-data");
        write(wrongMeta.resolve("PACK.MCMETA"), META);
        write(wrongMeta.resolve("data/c/recipe/meta_alias.json"), "{}");
        write(wrongData.resolve("pack.mcmeta"), META);
        write(wrongData.resolve("DATA/c/recipe/data_alias.json"), "{}");
        Path actual = world.resolve("actual");
        write(actual.resolve("pack.mcmeta"), META);
        write(actual.resolve("data/c/recipe/nested/guard.json"), "{}");
        write(actual.resolve("data/C_/recipe/namespace_alias.json"), "not JSON");
        write(actual.resolve("data/c/Recipe_/wrong_prefix.json"), "not JSON");

        assertEquals(Collections.singleton(new ResourceLocation("c", "nested/guard")),
                LegacyDataPacks.load(Collections.singletonList(wrongData), world, "recipe").get("recipe").keySet());
        assertNull(LegacyDataPacks.readConfigFile(wrongData, "data/c/recipe/data_alias.json"));
    }

    @Test public void rejectedModLinkDoesNotHideLaterRealSourceOrAddStackEntries() throws IOException {
        Path root = temporary.newFolder("link-sources").toPath();
        Path real = root.resolve("real"), later = root.resolve("later"), alias = root.resolve("alias");
        String tagPath = "data/c/tags/item/nested/guard.json";
        write(real.resolve(tagPath), "{\"layer\":1}");
        write(later.resolve(tagPath), "{\"layer\":2}");
        try {
            Files.createSymbolicLink(alias, real);
        } catch (UnsupportedOperationException | IOException unavailable) {
            Assume.assumeNoException(unavailable);
        }
        try {
            Path inside = real.resolve("data/c/tags/item/outside");
            Files.createSymbolicLink(inside, later.resolve("data/c/tags/item"));
            try {
                LegacyDataPacks.Snapshot data = LegacyDataPacks.scan(Arrays.asList(alias, real, later, real),
                        root.resolve("no-world"), Collections.singleton("tags/item"));
                ResourceLocation id = new ResourceLocation("c", "nested/guard");
                assertEquals(Collections.singleton(id), data.layers("tags/item").keySet());
                List<LegacyDataPacks.Resource> layers = data.layers("tags/item").get(id);
                assertEquals(2, layers.size());
                assertEquals(1, layers.get(0).object().get("layer").getAsInt());
                assertEquals(2, layers.get(1).object().get("layer").getAsInt());
            } finally {
                Files.delete(inside);
            }
        } finally {
            Files.delete(alias);
        }
    }

    @Test public void literalBackslashInFolderPackDoesNotAliasANestedResource() throws IOException {
        Path world = temporary.newFolder("backslash-packs").toPath();
        Path pack = world.resolve("fixture");
        Path recipe = pack.resolve("data/c/recipe");
        Path alias = recipe.resolve("nested\\guard.json");
        Assume.assumeTrue("Only file systems that allow a literal backslash", alias.getParent().equals(recipe));
        write(pack.resolve("pack.mcmeta"), META);
        write(recipe.resolve("nested/guard.json"), "{\"value\":1}");
        write(alias, "not JSON");
        ResourceLocation id = new ResourceLocation("c", "nested/guard");
        Map<ResourceLocation, LegacyDataPacks.Resource> winners =
                LegacyDataPacks.load(Collections.emptyList(), world, "recipe").get("recipe");
        assertEquals(Collections.singleton(id), winners.keySet());
        assertEquals(1, winners.get(id).object().get("value").getAsInt());
    }

    @Test public void unsafeArchiveSpellingsDoNotBecomeRecipesOrLayerEntries() throws IOException {
        Path world = temporary.newFolder("unsafe-zip-packs").toPath();
        Path archive = world.resolve("fixture.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "pack.mcmeta", META);
            for (String directory : Arrays.asList("recipe", "tags/item")) {
                String prefix = "data/c/" + directory + "/";
                entry(zip, prefix + "nested/guard.v1.json", "{}");
                for (String path : Arrays.asList("nested/./guard.v1", "nested/../guard.v1", "nested//guard.v1",
                        "nested\\guard.v1", "nested/Guard.v1", "", "..", "nested/guard:other")) {
                    entry(zip, prefix + path + ".json", "not JSON");
                }
                entry(zip, "data/c/" + directory + "_other/guard.json", "not JSON");
                entry(zip, "data/../" + directory + "/guard.json", "not JSON");
            }
        }
        LegacyDataPacks.Snapshot data = LegacyDataPacks.scan(Collections.emptyList(), world,
                Collections.singleton("tags/item"), "recipe");
        Set<ResourceLocation> ids = Collections.singleton(new ResourceLocation("c", "nested/guard.v1"));
        assertEquals(ids, data.winners("recipe").keySet());
        assertEquals(ids, data.layers("tags/item").keySet());
        assertEquals(1, data.layers("tags/item").values().iterator().next().size());
    }

    @Test public void archiveRejectsDuplicateSelectedEntriesButNotUnrequestedDuplicates() throws IOException {
        Path world = temporary.newFolder("duplicate-zip-packs").toPath();
        Path archive = world.resolve("fixture.zip");
        String recipe = "data/c/recipe/nested/guard.json", tag = "data/c/tags/item/nested/guard.json";
        ResourceLocation id = new ResourceLocation("c", "nested/guard");
        for (String duplicate : Arrays.asList("pack.mcmeta", recipe, tag, LegacyRecipeOrder.PRIORITY_FILE)) {
            try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(Files.newOutputStream(archive))) {
                if (!duplicate.equals("pack.mcmeta")) entry(zip, "pack.mcmeta", META);
                String content = duplicate.equals("pack.mcmeta") ? META : "{}";
                entry(zip, duplicate, content);
                entry(zip, duplicate, content);
            }
            IOException failure = assertThrows(IOException.class, () -> LegacyDataPacks.scan(Collections.emptyList(), world,
                    true, Collections.singleton("tags/item"), "recipe"));
            assertTrue(failure.getMessage(), failure.getMessage().contains("Duplicate server resource " + duplicate));
            assertTrue(failure.getMessage(), failure.getMessage().contains(archive.toString()));
            Files.delete(archive); // The failure must release the archive, also on Windows.
        }
        try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "pack.mcmeta", META);
            entry(zip, recipe, "{}");
            entry(zip, "data/c/recipe/../ignored.json", "not JSON");
            entry(zip, "data/c/recipe/../ignored.json", "not JSON");
            entry(zip, "data/c/unrequested/ignored.json", "not JSON");
            entry(zip, "data/c/unrequested/ignored.json", "not JSON");
        }
        assertEquals(Collections.singleton(id), LegacyDataPacks.load(Collections.emptyList(), world, "recipe")
                .get("recipe").keySet());
    }

    @Test public void unreadableSelectedStackFailsWholeCandidateButShadowedRecipeIsNotRead() throws IOException {
        Path mod = temporary.newFolder("read-mod").toPath();
        Path world = temporary.newFolder("read-packs").toPath();
        Path archive = world.resolve("overlay.zip");
        String recipe = "data/c/recipe/nested/guard.json", tag = "data/c/tags/item/nested/guard.json";
        Set<String> layered = Collections.singleton("tags/item");
        ResourceLocation id = new ResourceLocation("c", "nested/guard");
        write(mod.resolve(recipe), "broken lower recipe");
        write(mod.resolve(tag), "{\"layer\":1}");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "pack.mcmeta", META);
            entry(zip, recipe, "{\"value\":2}");
            entry(zip, tag, "{\"layer\":2}");
        }
        LegacyDataPacks.Snapshot previous = LegacyDataPacks.scan(Collections.singletonList(mod), world, layered, "recipe");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "pack.mcmeta", META);
            entry(zip, recipe, "{\"value\":3}");
            zip.putNextEntry(new ZipEntry(tag));
            zip.write(new byte[1024 * 1024 + 1]);
            zip.closeEntry();
        }
        IOException failure = assertThrows(IOException.class,
                () -> LegacyDataPacks.scan(Collections.singletonList(mod), world, layered, "recipe"));
        assertTrue(failure.getMessage(), failure.getMessage().contains(archive + ":" + tag));
        assertTrue(failure.getMessage(), failure.getMessage().contains("too large"));
        Files.delete(archive);
        assertEquals(2, previous.winners("recipe").get(id).object().get("value").getAsInt());
        List<LegacyDataPacks.Resource> oldStack = previous.layers("tags/item").get(id);
        assertEquals(2, oldStack.size());
        assertEquals(1, oldStack.get(0).object().get("layer").getAsInt());
        assertEquals(2, oldStack.get(1).object().get("layer").getAsInt());
    }

    @Test public void configLootStaysBelowModAndWorldInputsWithoutAdmittingOtherConfigResources() throws IOException {
        Path config = temporary.newFolder("config-resources").toPath();
        Path mod = temporary.newFolder("loot-mod").toPath();
        Path world = temporary.newFolder("loot-world").toPath();
        Path folder = world.resolve("world-folder");
        String loot = BeeDeathLoot.DIRECTORY;
        String path = "data/resourcefulbees/" + loot + "/nested/bee.json";
        ResourceLocation id = new ResourceLocation("resourcefulbees", "nested/bee");
        write(config.resolve(path), "{\"value\":1}");
        write(config.resolve("data/resourcefulbees/" + loot + "/unregistered.json"), "not JSON");
        write(config.resolve("data/c/" + loot + "/nested/bee.json"), "not JSON");
        write(config.resolve("data/c/recipe/unrequested.json"), "not JSON");
        write(config.resolve("data/c/tags/item/unrequested.json"), "not JSON");
        write(config.resolve(LegacyRecipeOrder.PRIORITY_FILE), "{}");
        Set<String> layered = Collections.singleton("tags/item");
        Set<ResourceLocation> lootKeys = Collections.singleton(id);
        LegacyDataPacks.Snapshot bottom = LegacyDataPacks.scanWithBeeLoot(Collections.singletonList(mod), world,
                config, lootKeys, layered, "recipe");
        assertEquals(lootKeys, bottom.winners(loot).keySet());
        assertEquals(1, bottom.winners(loot).get(id).object().get("value").getAsInt());
        assertTrue(bottom.winners("recipe").isEmpty());
        assertTrue(bottom.layers("tags/item").isEmpty());
        assertTrue(bottom.recipePriorities().isEmpty());

        write(mod.resolve(path), "{\"value\":2}");
        write(config.resolve(path), "overwritten malformed config loot");
        LegacyDataPacks.Snapshot middle = LegacyDataPacks.scanWithBeeLoot(Collections.singletonList(mod), world,
                config, lootKeys, layered, "recipe");
        assertEquals(2, middle.winners(loot).get(id).object().get("value").getAsInt());
        write(folder.resolve("pack.mcmeta"), META);
        write(folder.resolve(path), "{\"value\":3}");
        LegacyDataPacks.Snapshot top = LegacyDataPacks.scanWithBeeLoot(Collections.singletonList(mod), world,
                config, lootKeys, layered, "recipe");
        assertEquals(3, top.winners(loot).get(id).object().get("value").getAsInt());
    }

    private static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void entry(ZipOutputStream output, String name, String text) throws IOException {
        output.putNextEntry(new ZipEntry(name));
        output.write(text.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }

    // JDK ZipOutputStream cannot build this malformed central directory for the fixture.
    private static void entry(ZipArchiveOutputStream output, String name, String text) throws IOException {
        output.putArchiveEntry(new ZipArchiveEntry(name));
        output.write(text.getBytes(StandardCharsets.UTF_8));
        output.closeArchiveEntry();
    }
}
