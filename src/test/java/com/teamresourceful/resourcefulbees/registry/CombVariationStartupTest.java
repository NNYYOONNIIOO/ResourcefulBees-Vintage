package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.CombVariation;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public class CombVariationStartupTest {
    private static final String COMB = "\"honeycomb\":{\"color\":\"#123456\",\"block\":true}";
    private static final String DEFAULTS = "\"defaultComb\":\"coal\",\"defaultCombBlock\":\"coal_block\"";
    private static final String FIRST = "{\"identifier\":\"fixture:r83_first\"," + DEFAULTS + "}";
    private static final String LAST = "{\"identifier\":\"fixture:r83_last\"," + DEFAULTS + "}";
    private static final String PATCH = "\"defaultComb\":{\"id\":\"coal\",\"components\":{\"minecraft:custom_name\":\"unprojectable\"}},"
            + "\"defaultCombBlock\":\"coal_block\"";
    private static final ResourceLocation GROUP = PortContent.id("r83_group");

    @Rule public final TemporaryFolder files = new TemporaryFolder();

    @Test public void omittedNullAndNonArrayListsAllDefaultToEmpty() throws IOException {
        for (String input : new String[]{null, "null", "[]", FIRST, "\"wrong\"", "true", "18"}) {
            assertTrue(input, CombVariation.load(catalog(input), GROUP).isEmpty());
        }
    }

    @Test public void aBadRowOrIdentifierDiscardsBothValidSiblings() throws IOException {
        for (String bad : new String[]{"null", "[]", "false", "18", "\"entry\"", "{}", "{" + DEFAULTS + "}",
                row("null"), row("42"), row("[\"fixture:coercion\"]"), row("\"Fixture:uppercase\""), row("\"fixture:two:colons\"")}) {
            assertTrue(bad, CombVariation.load(catalog("[" + FIRST + "," + bad + "," + LAST + "]"), GROUP).isEmpty());
        }
        for (String input : new String[]{"[null," + FIRST + "," + LAST + "]", "[" + FIRST + "," + LAST + ",null]"}) {
            assertTrue(input, CombVariation.load(catalog(input), GROUP).isEmpty());
        }
    }

    @Test public void validRowsKeepTheirOrderAndIdentifierRules() throws IOException {
        String input = "[" + row("\":first\"") + "," + row("\"x:second\"") + "," + row("\"fixture:\"") + "]";
        List<CombVariation> rows = CombVariation.load(catalog(input), GROUP);
        assertEquals(3, rows.size());
        assertEquals("minecraft:first", rows.get(0).id().toString());
        assertEquals("x:second", rows.get(1).id().toString());
        assertEquals("fixture:", rows.get(2).id().toString());
        assertThrows(UnsupportedOperationException.class, rows::clear);
    }

    @Test public void listFallbackDoesNotHideUnprojectableStackComponents() throws IOException {
        for (String input : new String[]{"[null,{\"identifier\":\"fixture:r83_patch\"," + PATCH + "}]", "[{" + PATCH + "}]"}) {
            BundledDefaults defaults = catalog(input);
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> CombVariation.load(defaults, GROUP));
            assertTrue(failure.getMessage(), failure.getMessage().contains(GROUP.toString()));
            assertTrue(failure.getCause().getMessage(), failure.getCause().getMessage().contains("minecraft:custom_name"));
        }
    }

    @Test public void startupRegistersOrdinaryCombsAcrossMissingAndBrokenVariationGroups() throws Throwable {
        Path root = files.newFolder().toPath();
        write(root, "r83_omitted", null);
        write(root, "r83_null", "null");
        write(root, "r83_object", FIRST);
        write(root, "r83_mixed", "[" + FIRST + ",null," + LAST + "]");
        write(root, "r83_valid", "[{\"identifier\":\"fixture:r83_live\",\"defaultComb\":{\"id\":\"coal\","
                + "\"components\":{\"repair_cost\":3}},\"defaultCombBlock\":\"coal_block\"}]");
        // The real Forge registries and PortContent statics stay isolated from other tests.
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            thread.setContextClassLoader(loader);
            loader.loadClass(Registration.class.getName()).getMethod("check", Path.class).invoke(null, root);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Registration {
        public static void check(Path root) throws IOException {
            Bootstrap.register();
            BundledDefaults defaults = BundledDefaults.loadStartup(root, false, false, false);
            PortContent.registerCombBlocks(defaults, ForgeRegistries.BLOCKS);
            PortContent.combs().forEach(comb -> comb.registerItem(ForgeRegistries.ITEMS));
            for (String name : new String[]{"r83_omitted", "r83_null", "r83_object", "r83_mixed", "r83_valid"}) {
                assertTrue(name, ForgeRegistries.ITEMS.containsKey(PortContent.id(name + "_honeycomb")));
                assertTrue(name, ForgeRegistries.BLOCKS.containsKey(PortContent.id(name + "_honeycomb_block")));
                assertTrue(name, ForgeRegistries.ITEMS.containsKey(PortContent.id(name + "_honeycomb_block")));
            }
            PortContent.loadCombVariations(defaults);
            assertFalse(PortContent.hasCombVariation(new ResourceLocation("fixture", "r83_first")));
            assertFalse(PortContent.hasCombVariation(new ResourceLocation("fixture", "r83_last")));
            ItemStack stack = PortContent.nestOutput(new ResourceLocation("fixture", "r83_live"), HiveTier.ONE);
            assertSame(ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "coal")), stack.getItem());
            assertEquals(1, stack.getCount());
            assertEquals(3, stack.getRepairCost());
            System.out.println("R83_FORGE_STARTUP ordinary items, blocks and block items registered; bad list omitted; control repair_cost=3");
        }
    }

    private static String row(String id) { return "{\"identifier\":" + id + "," + DEFAULTS + "}"; }

    private BundledDefaults catalog(String input) throws IOException {
        Path root = files.newFolder().toPath();
        write(root, "r83_group", input);
        return BundledDefaults.loadStartup(root, false, false, false);
    }

    private static void write(Path root, String name, String variations) throws IOException {
        Path file = Files.createDirectories(root.resolve("honeycombs")).resolve(name + ".json");
        String raw = "{" + COMB + (variations == null ? "" : ",\"variations\":" + variations) + "}";
        Files.write(file, raw.getBytes(StandardCharsets.UTF_8));
    }
}
