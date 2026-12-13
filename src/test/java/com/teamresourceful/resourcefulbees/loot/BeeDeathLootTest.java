package com.teamresourceful.resourcefulbees.loot;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.commands.ResourcefulBeesCommand;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandHandler;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.DamageSource;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class BeeDeathLootTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void exportedLootIsOptInAndUsesLiveNectarAndRecipesAtDeath() throws Throwable {
        verifyInIsolation("verify");
    }

    @Test public void authoredLiteralRollsUseTheSamePollenPool() throws Throwable {
        verifyInIsolation("verifyAuthoredRolls");
    }

    @Test public void typedConstantRollsUseNoCountDraws() throws Throwable {
        verifyInIsolation("verifyTypedConstants");
    }

    @Test public void nestedUniformRollsSampleBothBoundsBeforeAnInclusiveDraw() throws Throwable {
        verifyInIsolation("verifyNestedUniforms");
    }

    @Test public void binomialRollsSampleTrialsWithNativeFloatComparison() throws Throwable {
        verifyInIsolation("verifyBinomial");
    }

    @Test public void binomialSamplesNestedFloatUniformBeforeTrials() throws Throwable {
        verifyInIsolation("verifyFloatUniform");
    }

    @Test public void binomialSamplesOnlyTheSelectedWeightedFloatProvider() throws Throwable {
        verifyInIsolation("verifyWeightedProbability");
    }

    @Test public void nonFiniteFloatUniformAbandonsTheWholeRollCount() throws Throwable {
        verifyInIsolation("verifyFloatOverflow");
    }

    @Test public void weightedIntegerRollsUseOneTicketAndOnlyTheSelectedChild() throws Throwable {
        verifyInIsolation("verifyWeightedRolls");
    }

    @Test public void weightedIntegerRollsComposeWithUniformAndBinomial() throws Throwable {
        verifyInIsolation("verifyNestedWeightedRolls");
    }

    @Test public void weightedIntegerRollsKeepTheWidthDepthAndReloadGuards() throws Throwable {
        verifyInIsolation("verifyWeightedRollValidation");
    }

    private void verifyInIsolation(String check) throws Throwable {
        // Match Forge's registrations without leaking registries, events or reload state to other tests.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(check, Path.class).invoke(null, temp.getRoot().toPath());
            } catch (InvocationTargetException error) {
                throw error.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
        private static final String TABLE = "data/resourcefulbees/loot_table/entities/coal_bee.json";
        private static final String METADATA = "{\"pack\":{\"pack_format\":1,\"description\":\"bee death loot test\"}}";
        private static final String[] NO_DRAW = new String[0];

        public static void verify(Path root) throws Exception {
            bootstrap(Files.createDirectory(root.resolve("config")));
            UnstartedServer server = new UnstartedServer(root.toFile());
            Path save = Files.createDirectory(root.resolve("world"));
            MemoryWorld world = new MemoryWorld(server, save.toFile());
            world.init();
            ((CommandHandler) server.getCommandManager()).registerCommand(new ResourcefulBeesCommand());
            try {
                BeeTraitRuntime.start(server);
                assertTrue("An untouched world has no pollen death table", kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());

                assertEquals(1, server.getCommandManager().executeCommand(server, "resourcefulbees generate loot"));
                Path config = root.resolve("config/resourcefulbees/resources");
                Path exported = config.resolve(TABLE);
                String generated = new String(Files.readAllBytes(exported), StandardCharsets.UTF_8);
                assertTrue("Generating a file must not activate it", kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                // Only matching bee tables are read from config. These unrelated broken resources must be ignored.
                write(config.resolve("data/resourcefulbees/recipe/not_configurable.json"), "[");
                write(config.resolve("data/resourcefulbees/loot_table/entities/not_registered_bee.json"), "[");

                Path packs = Files.createDirectories(save.resolve("datapacks"));
                Path low = Files.createDirectories(packs.resolve("a_world"));
                write(low.resolve("pack.mcmeta"), METADATA);
                write(low.resolve("data/farmers_future_delight/loot_table/entities/bee.json"), "[");
                shadowBundledMutations(low);
                reload(server, true);
                assertTrue("World-pack replacements must clear the bundled mutation pool", MutationRecipes.all().isEmpty());
                List<ItemStack> minimum = kill(world, COAL, true, null, 0, "10:0");
                assertEquals("Normal /reload must activate the actual command output", 1, minimum.size());
                assertPollen(minimum.get(0), null, MutationRecipes.DEFAULT_BASE);
                assertTrue("Dry bees draw the roll count but no recipe", kill(world, COAL, false, null, 0, "10:9").isEmpty());
                assertTrue(kill(world, FFDEntities.BEE_ID, true, null, 0, NO_DRAW).isEmpty());

                ResourceLocation first = new ResourceLocation("loot_test", "mutations/a");
                ResourceLocation second = new ResourceLocation("loot_test", "mutations/b");
                write(recipeFile(low, first), mutation(0x123456));
                write(recipeFile(low, second), mutation(0xABCDEF));
                reload(server, true);
                List<ItemStack> maximum = kill(world, COAL, true, null, 3, "10:9",
                        "2:0", "2:1", "2:0", "2:1", "2:0", "2:1", "2:0", "2:1", "2:0", "2:1");
                assertEquals(11, maximum.size());
                for (int i = 0; i < 10; i++) {
                    assertPollen(maximum.get(i), i % 2 == 0 ? first : second, i % 2 == 0 ? 0x123456 : 0xABCDEF);
                }
                assertSame(Items.APPLE, maximum.get(10).getItem());
                assertEquals(3, maximum.get(10).getCount()); // Existing cargo follows the modern-table drops.

                Files.delete(recipeFile(low, second));
                write(recipeFile(low, first), mutation(0x112233));
                // A malformed config candidate can be shadowed. The world directory's replacement wins.
                write(exported, "[");
                write(low.resolve(TABLE), generated);
                reload(server, true);
                assertPollen(kill(world, COAL, true, null, 0, "10:0", "1:0").get(0), first, 0x112233);

                // A rejected winning schema keeps the published table and recipes, not a partially reloaded pair.
                write(low.resolve(TABLE), generated.replace("\"modifier\"", "\"functions\""));
                write(recipeFile(low, first), mutation(0xFF0000));
                reload(server, false);
                assertPollen(kill(world, COAL, true, null, 0, "10:0", "1:0").get(0), first, 0x112233);

                // Native loot paths still take precedence, even when a native key cannot be found.
                Path nativeTable = save.resolve("data/loot_tables/loot_test/explicit.json");
                write(nativeTable, "{\"pools\":[{\"rolls\":1,\"entries\":[{\"type\":\"item\",\"name\":\"minecraft:stick\"}]}]}");
                List<ItemStack> explicit = kill(world, COAL, true, "loot_test:explicit", 1, NO_DRAW);
                assertEquals(2, explicit.size());
                assertSame(Items.STICK, explicit.get(0).getItem());
                assertSame(Items.APPLE, explicit.get(1).getItem());
                assertTrue(kill(world, COAL, true, "loot_test:missing", 0, NO_DRAW).isEmpty());
                world.getGameRules().setOrCreateGameRule("doMobLoot", "false");
                assertTrue(kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                world.getGameRules().setOrCreateGameRule("doMobLoot", "true");

                Path high = packs.resolve("z_world.zip");
                writeWorldTable(high, "{\"pools\":[]}");
                reload(server, true); // An explicit empty high-priority table disables the invalid lower candidates.
                assertTrue(kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                Files.delete(high);
                write(low.resolve(TABLE), generated);
                reload(server, true);
                assertPollen(kill(world, COAL, true, null, 0, "10:0", "1:0").get(0), first, 0xFF0000);

                writeWorldTable(high, "{\"type\":\"minecraft:entity\",\"pools\":[]}");
                reload(server, true);
                assertTrue("Typed empty winner masks live lower pollen without any RNG draw",
                        kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                writeWorldTable(high, "{\"type\":\"entity\",\"pools\":[]}");
                reload(server, true);
                assertTrue("The unqualified entity alias also suppresses pollen and RNG",
                        kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                writeWorldTable(high, "{\"type\":\"minecraft:entity\"}");
                reload(server, true);
                assertTrue("Omitted pools are also empty", kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                Files.delete(high);
                assertTrue("Withdrawing the override is inert before reload", kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                reload(server, true);
                assertPollen(kill(world, COAL, true, null, 0, "10:0", "1:0").get(0), first, 0xFF0000);

                write(low.resolve(TABLE), "{}");
                JsonObject typedExport = new JsonParser().parse(generated).getAsJsonObject();
                for (String type : new String[]{"minecraft:entity", "entity"}) {
                    typedExport.addProperty("type", type);
                    writeWorldTable(high, typedExport.toString());
                    reload(server, true);
                    List<ItemStack> typedDrops = kill(world, COAL, true, null, 0, "10:0", "1:0");
                    assertEquals("The typed export wins over a lower empty table: " + type, 1, typedDrops.size());
                    assertPollen(typedDrops.get(0), first, 0xFF0000);
                }

                write(recipeFile(low, first), mutation(0x445566));
                for (String invalid : new String[]{
                        "{\"type\":\"minecraft:block\",\"pools\":[]}",
                        "{\"type\":\"loot_test:entity\",\"pools\":[]}",
                        "{\"type\":null,\"pools\":[]}",
                        "{\"type\":123,\"pools\":[]}",
                        "{\"type\":\"minecraft:entity\",\"pools\":[],\"random_sequence\":\"loot_test:unexpected\"}"
                }) {
                    writeWorldTable(high, invalid);
                    reload(server, false);
                    assertPollen(kill(world, COAL, true, null, 0, "10:0", "1:0").get(0), first, 0xFF0000);
                }

                Files.delete(high);
                Files.delete(low.resolve(TABLE));
                write(exported, generated);
                reload(server, true);
                assertPollen(kill(world, COAL, true, null, 0, "10:0", "1:0").get(0), first, 0x445566);
                Files.delete(exported);
                assertEquals("Deletion is also inert before reload", 1, kill(world, COAL, true, null, 0, "10:0", "1:0").size());
                reload(server, true);
                assertTrue(kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
            } finally {
                BeeTraitRuntime.stop();
                DimensionManager.setWorld(0, null, server);
            }
        }

        public static void verifyAuthoredRolls(Path root) throws Exception {
            bootstrap(Files.createDirectory(root.resolve("config")));
            UnstartedServer server = new UnstartedServer(root.toFile());
            Path save = Files.createDirectory(root.resolve("world"));
            MemoryWorld world = new MemoryWorld(server, save.toFile());
            world.init();
            ((CommandHandler) server.getCommandManager()).registerCommand(new ResourcefulBeesCommand());
            try {
                BeeTraitRuntime.start(server);
                assertEquals(1, server.getCommandManager().executeCommand(server, "resourcefulbees generate loot"));
                Path exported = root.resolve("config/resourcefulbees/resources").resolve(TABLE);
                byte[] original = Files.readAllBytes(exported);
                String generated = new String(original, StandardCharsets.UTF_8);

                Path packs = Files.createDirectories(save.resolve("datapacks"));
                Path low = packs.resolve("a_world");
                write(low.resolve("pack.mcmeta"), METADATA);
                shadowBundledMutations(low);
                ResourceLocation first = new ResourceLocation("loot_test", "mutations/a");
                ResourceLocation second = new ResourceLocation("loot_test", "mutations/b");
                write(recipeFile(low, first), mutation(0x123456));
                write(recipeFile(low, second), mutation(0xABCDEF));
                Path high = packs.resolve("z_world.zip");

                String constant = authoredRolls(generated, "3");
                writeWorldTable(high, constant);
                reload(server, true);
                List<ItemStack> exact = kill(world, COAL, true, null, 0, "2:0", "2:1", "2:0");
                assertEquals(3, exact.size());
                assertPollen(exact.get(0), first, 0x123456);
                assertPollen(exact.get(1), second, 0xABCDEF);
                assertPollen(exact.get(2), first, 0x123456);
                assertTrue(kill(world, COAL, false, null, 0, NO_DRAW).isEmpty());
                assertTrue("Even a missing native key takes precedence over authored rolls",
                        kill(world, COAL, true, "loot_test:missing", 0, NO_DRAW).isEmpty());

                loadRolls(high, generated, "{\"type\":\"minecraft:uniform\",\"min\":2,\"max\":4}", server);
                assertPollens(kill(world, COAL, true, null, 0, "3:0", "2:0", "2:0"), 2, first, 0x123456);
                assertPollens(kill(world, COAL, true, null, 0, "3:2", "2:0", "2:0", "2:0", "2:0"), 4, first, 0x123456);
                assertTrue(kill(world, COAL, false, null, 0, "3:2").isEmpty());

                loadRolls(high, generated, "{\"type\":\"uniform\",\"min\":-1,\"max\":1}", server);
                assertTrue(kill(world, COAL, true, null, 0, "3:0").isEmpty());
                assertPollens(kill(world, COAL, true, null, 0, "3:2", "2:1"), 1, second, 0xABCDEF);
                for (int max : new int[]{3, 2}) { // Mth.nextInt returns min without drawing when min >= max.
                    loadRolls(high, generated, "{\"type\":\"minecraft:uniform\",\"min\":3,\"max\":" + max + "}", server);
                    assertPollens(kill(world, COAL, true, null, 0, "2:0", "2:0", "2:0"), 3, first, 0x123456);
                }
                for (String noRolls : new String[]{"0", "-2", "-2147483648"}) {
                    loadRolls(high, generated, noRolls, server);
                    assertTrue(kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                }
                loadRolls(high, generated, "{\"type\":\"minecraft:uniform\",\"min\":-2147483646,\"max\":0}", server);
                assertTrue(kill(world, COAL, true, null, 0, "2147483647:2147483646").isEmpty());
                loadRolls(high, generated, "2147483647", server); // Parse only: do not run billions of rolls.

                writeWorldTable(high, constant);
                reload(server, true);
                write(recipeFile(low, first), mutation(0x445566));
                for (String invalid : new String[]{
                        "null", "true", "\"3\"", "3.9", "3.0", "3e0", "2147483648", "-2147483649",
                        "{\"type\":\"minecraft:constant\"}",
                        "{\"type\":\"constant\",\"value\":3.0}",
                        "{\"type\":\"constant\",\"value\":\"3\"}",
                        "{\"type\":\"constant\",\"value\":3,\"extra\":0}",
                        "{\"type\":\"loot_test:constant\",\"value\":3}",
                        "{\"type\":\"loot_test:uniform\",\"min\":2,\"max\":4}",
                        "{\"type\":\"minecraft:uniform\",\"min\":2}",
                        "{\"type\":\"minecraft:uniform\",\"min\":2,\"max\":4,\"extra\":0}",
                        "\"minecraft:brewing/uses_default\"",
                        uniform("3", "{\"type\":\"minecraft:score\",\"target\":\"this\",\"score\":\"rb_loot\"}"),
                        uniform("3", "\"minecraft:brewing/uses_default\""),
                        uniform("3", "{\"type\":\"constant\",\"value\":true}"),
                        uniform(uniform("-1", "0"), "2147483646"), // One possible sampled width is 2^31.
                        uniform("3", uniform("-2147483648", "0")), // A bad child is not skipped when the parent is reversed.
                        uniform("-1", binomial("2147483646", "0.5")),
                        uniform("-2147483648", uniform("0", "-1")), // A reversed child can return its min, not its max.
                        binomial("0", "\"0.5\""),
                        binomial("1", "1e100"),
                        binomial("1", "{\"type\":\"constant\",\"value\":0.5,\"extra\":0}"),
                        binomial("1", uniform("0.25", "\"0.75\"")),
                        binomial("1", uniform("0.25", "1e100")), // A nonfinite literal is still invalid at reload.
                        binomial("1", uniform("0.25", "{\"type\":\"minecraft:enchantment_level\",\"amount\":1}")),
                        binomial("1", uniform("0.25", "\"minecraft:brewing/speed_default\"")),
                        binomial("1", "{\"type\":\"uniform\",\"min\":0,\"max\":1,\"extra\":0}"),
                        binomial("1", "{\"type\":\"uniform\",\"min\":0}"),
                        binomial("1", "{\"type\":\"loot_test:uniform\",\"min\":0,\"max\":1}"),
                        binomial("1", "{\"type\":\"minecraft:clamped\",\"source\":0.5,\"min\":0,\"max\":1}"),
                        binomial("1", "{\"type\":\"minecraft:weighted\",\"distribution\":[{\"data\":0.5,\"weight\":1}]}"),
                        binomial("1", weighted()),
                        binomial("1", weighted(weightedEntry("0.5", "0"))),
                        binomial("1", weighted(weightedEntry("0.75", "2"), weightedEntry("0.5", "-1"))),
                        binomial("1", weighted(weightedEntry("0.5", "1.5"))),
                        binomial("1", weighted(weightedEntry("0.5", "\"1\""))),
                        binomial("1", weighted(weightedEntry("0.5", "2147483647"), weightedEntry("1", "1"))),
                        binomial("1", weighted("{\"data\":0.5}")),
                        binomial("1", weighted("{\"weight\":1}")),
                        binomial("1", weighted("{\"data\":0.5,\"weight\":1,\"extra\":0}")),
                        binomial("1", weighted(weightedEntry("{\"type\":\"storage\"}", "0"), weightedEntry("0.5", "1"))),
                        binomial("1.0", "0.5"),
                        "{\"type\":\"binomial\",\"n\":1}",
                        "{\"type\":\"binomial\",\"n\":1,\"p\":0.5,\"extra\":0}",
                        "{\"type\":\"minecraft:uniform\",\"min\":0,\"max\":2147483647}"
                }) {
                    writeWorldTable(high, authoredRolls(generated, invalid));
                    reload(server, false);
                    assertPollens(kill(world, COAL, true, null, 0, "2:0", "2:0", "2:0"), 3, first, 0x123456);
                }
                writeWorldTable(high, constant.replace("\"rolls\":3", "\"rolls\":3,\"bonus_rolls\":0"));
                reload(server, false);
                assertPollens(kill(world, COAL, true, null, 0, "2:0", "2:0", "2:0"), 3, first, 0x123456);

                writeWorldTable(high, "{\"type\":\"entity\",\"pools\":[]}");
                reload(server, true);
                assertTrue(kill(world, COAL, true, null, 0, NO_DRAW).isEmpty());
                Files.delete(high);
                reload(server, true);
                assertPollens(kill(world, COAL, true, null, 0, "10:0", "2:0"), 1, first, 0x445566);
                assertArrayEquals(original, Files.readAllBytes(exported));
            } finally {
                BeeTraitRuntime.stop();
                DimensionManager.setWorld(0, null, server);
            }
        }

        public static void verifyTypedConstants(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                fixture.load("{\"value\":3,\"type\":\"minecraft:constant\"}");
                fixture.expectDeath(true, 3);
                fixture.expectDeath(false, 0);
                fixture.load("{\"type\":\"constant\",\"value\":-2}");
                fixture.expectDeath(true, 0);
            }
        }

        public static void verifyNestedUniforms(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                fixture.load(uniform(uniform("1", "3"), uniform("4", "6")));
                fixture.expectDeath(true, 1, "3:0", "3:0", "4:0");
                fixture.expectDeath(true, 6, "3:1", "3:2", "5:4");
                fixture.expectDeath(false, 0, "3:1", "3:2", "5:4");

                fixture.load(uniform(uniform("4", "6"), uniform("1", "3")));
                fixture.expectDeath(true, 5, "3:1", "3:2"); // Reversed: no outer draw; both children still draw.
                fixture.load(uniform("1", uniform("-2147483648", "-2147483647")));
                fixture.expectDeath(true, 1, "2:1"); // Reversed even across the signed range.
                fixture.load(uniform(uniform("2", "4"), "{\"type\":\"constant\",\"value\":3}"));
                fixture.expectDeath(true, 3, "3:1"); // Equals that death's sampled min.
                fixture.load(uniform(uniform("-2147483646", "-2147483645"), "0"));
                fixture.expectDeath(true, 0, "2:0", "2147483647:2147483646");

                String chain = "1";
                for (int i = 0; i < 31; i++) chain = uniform(chain, "1");
                fixture.load(chain); // 32 providers on the longest path, counting the leaf.
                fixture.expectDeath(true, 1);
                fixture.setRolls(uniform(chain, "1"), false);
                fixture.expectDeath(true, 1);
            }
        }

        public static void verifyBinomial(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                fixture.load(binomial(uniform("2", "3"), "{\"type\":\"minecraft:constant\",\"value\":0.5}"));
                fixture.expectDeath(true, 1, "2:1", "f:0.25", "f:0.5", "f:0.75"); // Tie is not a success.
                fixture.expectDeath(false, 0, "2:0", "f:0.25", "f:0.125"); // Dry still draws all trials.
                fixture.load("{\"type\":\"binomial\",\"n\":2,\"p\":0}");
                fixture.expectDeath(true, 0, "f:0", "f:0.75");
                fixture.load(uniform("1", binomial("2", "0")));
                fixture.expectDeath(true, 1, "f:0", "f:0.75"); // A fixed child result still consumes its trials.
                fixture.load(binomial("{\"type\":\"constant\",\"value\":2}", "1"));
                fixture.expectDeath(true, 2, "f:0", "f:0.99999994");
                fixture.load(binomial("1", "2e0")); // Finite p outside [0,1] keeps the native comparison.
                fixture.expectDeath(true, 1, "f:0.75");
                fixture.load(binomial(uniform("-1", "0"), "0.5"));
                fixture.expectDeath(true, 0, "2:0");
                fixture.expectDeath(true, 0, "2:1");
                fixture.load(uniform(binomial("2", "0.5"), "3"));
                fixture.expectDeath(true, 3, "f:0.25", "f:0.75", "3:2");
            }
        }

        public static void verifyFloatUniform(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                String nested = "{\"type\":\"minecraft:uniform\",\"min\":"
                        + uniform("0", "{\"type\":\"minecraft:constant\",\"value\":0.5}")
                        + ",\"max\":" + uniform("0.5", "1") + "}";
                fixture.load(binomial(uniform("2", "3"), nested));
                // n=3, low=.25, high=.875, p=.40625; only the first of the three trials succeeds.
                String[] first = {"2:1", "f:0.5", "f:0.75", "f:0.25", "f:0.375", "f:0.40625", "f:0.5"};
                fixture.expectDeath(true, 1, first);
                fixture.expectDeath(false, 0, first);
                fixture.expectDeath(true, 3, "2:1", "f:0.25", "f:0.5", "f:0.75", "f:0.375", "f:0.40625", "f:0.5");
                fixture.expectNativeLoot(); // No provider draws, even with nested stochastic p active.

                fixture.load(binomial("2", uniform(uniform("0.25", "0.75"), uniform("0.375", "0.875"))));
                fixture.expectDeath(true, 1, "f:0.5", "f:0.25", "f:0.25", "f:0.5"); // Equal bounds; no parent draw.
                fixture.load(binomial("2", uniform(uniform("0.5", "1"), uniform("0", "0.5"))));
                fixture.expectDeath(true, 1, "f:0.5", "f:0.25", "f:0.5", "f:0.75"); // Reversed bounds; p=.75.
                fixture.load(binomial("1", uniform("0.99999994", "1")));
                fixture.expectDeath(true, 1, "f:0.75", "f:0.99999994"); // Actual float rounding can return high.
                fixture.load(binomial("1", uniform("1.25", "2.25")));
                fixture.expectDeath(true, 1, "f:0.5", "f:0.99999994");

                fixture.load(binomial("0", nested));
                fixture.expectDeath(true, 0, "f:0.5", "f:0.75", "f:0.25");
                fixture.load(binomial(uniform("-1", "0"), nested));
                fixture.expectDeath(true, 0, "2:0", "f:0.5", "f:0.75", "f:0.25");

                String chain = "0.5";
                for (int i = 0; i < 30; i++) chain = uniform(chain, "0");
                fixture.load(binomial("1", chain)); // 32 providers including binomial and the float leaf.
                fixture.expectDeath(true, 1, "f:0.25");
                fixture.setRolls(binomial("1", weighted(weightedEntry(chain, "1"))), false);
                fixture.setRolls(binomial("1", uniform(chain, "0")), false);
                fixture.setRolls(uniform("-1", binomial("2147483646", uniform("0", "0.75"))), false);
                fixture.expectDeath(true, 1, "f:0.25"); // Rejected winners do not replace the active tree.
            }
        }

        public static void verifyWeightedProbability(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                String mixed = weighted(weightedEntry(uniform("0", "1"), "0"),
                        weightedEntry(uniform("0.25", "0.75"), "2"), weightedEntry("0.875", "3"))
                        .replace("\"weighted_list\"", "\"minecraft:weighted_list\"");
                fixture.load(binomial(uniform("2", "3"), mixed));
                fixture.expectDeath(true, 1, "2:1", "5:1", "f:0.5", "f:0.25", "f:0.5", "f:0.75");
                fixture.expectDeath(true, 2, "2:1", "5:2", "f:0.25", "f:0.5", "f:0.875");
                fixture.expectDeath(false, 0, "2:1", "5:4", "f:0.25", "f:0.5", "f:0.875");
                fixture.load(binomial("0", mixed));
                fixture.expectDeath(true, 0, "5:1", "f:0.5");

                String single = weighted(weightedEntry("{\"type\":\"constant\",\"value\":0.5}", "1"));
                fixture.load(binomial("1", single));
                fixture.expectDeath(true, 1, "1:0", "f:0.25");
                fixture.load(binomial("2", uniform(single, "1")));
                fixture.expectDeath(true, 1, "1:0", "f:0.5", "f:0.5", "f:0.75");
                fixture.load(uniform("2", binomial("1", single)));
                fixture.expectDeath(true, 2, "1:0", "f:0.25"); // Reversed outer int Uniform still samples its max.
                fixture.load(binomial("1", weighted(weightedEntry("0", "2147483646"), weightedEntry("1", "1"))));
                fixture.expectDeath(true, 1, "2147483647:2147483646", "f:0.99999994");

                // Nonselected zero-weight p=1 cannot enlarge the enclosing integer interval.
                fixture.load(uniform("-2147483646", binomial("2147483646",
                        weighted(weightedEntry("1", "0"), weightedEntry("0", "1"))))); // Parse only: billions of trials.
            }
        }

        public static void verifyFloatOverflow(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                String huge = "3.4028235e38";
                String overflow = uniform("-" + huge, huge);
                fixture.load(binomial(uniform("2", "3"), overflow));
                fixture.expectDeath(true, 0, "2:1", "f:0.5"); // Infinity; no trials.
                fixture.expectDeath(true, 0, "2:1", "f:0"); // 0 * Infinity -> NaN; no trials either.
                fixture.load(uniform(binomial("2", overflow), uniform("2", "4")));
                fixture.expectDeath(true, 0, "f:0.5"); // Failure stops the enclosing integer uniform, not just its min.
                fixture.load(binomial("1", uniform(uniform("0", "1"), overflow)));
                fixture.expectDeath(false, 0, "f:0.25", "f:0", "f:0.5"); // NaN max still triggers outer interpolation.
                fixture.load(binomial("1", uniform(huge, "-" + huge)));
                fixture.expectDeath(true, 1, "f:0.99999994"); // Reversed: never compute the overflowing subtraction.
            }
        }

        public static void verifyWeightedRolls(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                String mixed = weighted(weightedEntry(uniform("7", "8"), "0"),
                        weightedEntry(uniform("1", "3"), "2"),
                        weightedEntry("{\"type\":\"constant\",\"value\":2}", "3"))
                        .replace("\"weighted_list\"", "\"minecraft:weighted_list\"");
                fixture.load(mixed);
                fixture.expectDeath(true, 1, "5:0", "3:0");
                fixture.expectDeath(true, 3, "5:1", "3:2");
                fixture.expectDeath(true, 2, "5:2");
                fixture.expectDeath(true, 2, "5:4");
                fixture.expectDeath(false, 0, "5:1", "3:2");
                fixture.expectNativeLoot(); // A native table or missing key must not draw a ticket.

                fixture.load(weighted(weightedEntry("-1", "2147483646"), weightedEntry("1", "1")));
                fixture.expectDeath(true, 0, "2147483647:2147483645"); // A selected negative count emits nothing.
                fixture.expectDeath(true, 1, "2147483647:2147483646");
            }
        }

        public static void verifyNestedWeightedRolls(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                String single = weighted(weightedEntry("2", "1"));
                String min = weighted(weightedEntry(single, "3"), weightedEntry("0", "1"));
                String max = weighted(weightedEntry("4", "2"), weightedEntry("1", "1"));
                fixture.load(uniform(min, max));
                fixture.expectDeath(true, 4, "4:2", "1:0", "3:1", "3:2");
                fixture.expectDeath(true, 2, "4:2", "1:0", "3:2"); // Reversed bounds, still sample both children.

                String n = weighted(weightedEntry("2", "1"), weightedEntry(uniform("3", "4"), "2"));
                String p = weighted(weightedEntry("0.5", "1"));
                fixture.load(binomial(n, p));
                fixture.expectDeath(true, 1, "3:1", "2:0", "1:0", "f:0.25", "f:0.5", "f:0.75");

                String invalidSample = binomial("2", uniform("-3.4028235e38", "3.4028235e38"));
                fixture.load(uniform(weighted(weightedEntry(invalidSample, "1"), weightedEntry("2", "1")),
                        uniform("3", "4")));
                fixture.expectDeath(true, 0, "2:0", "f:0.5"); // Fail the whole count, not just the selected child.
                fixture.expectDeath(true, 2, "2:1", "2:0", "2:0"); // No float draw for the unselected child.
            }
        }

        public static void verifyWeightedRollValidation(Path root) throws Exception {
            try (ProviderFixture fixture = new ProviderFixture(root)) {
                // Zero-weight children parse but must not widen either bound of the parent Uniform.
                String min = weighted(weightedEntry("-2147483648", "0"), weightedEntry("-2147483645", "1"));
                String max = weighted(weightedEntry("2147483647", "0"), weightedEntry("1", "1"));
                fixture.load(uniform(min, max));
                fixture.expectDeath(true, 1, "1:0", "1:0", "2147483647:2147483646");
                fixture.setRolls(uniform(min, weighted(weightedEntry("1", "1"), weightedEntry("2", "1"))), false);
                fixture.expectDeath(true, 1, "1:0", "1:0", "2147483647:2147483646");

                String chain = "1";
                String[] draws = new String[31];
                Arrays.fill(draws, "1:0");
                for (int i = 0; i < draws.length; i++) chain = weighted(weightedEntry(chain, "1"));
                fixture.load(chain); // 32 providers including the leaf, with one ticket at each list.
                fixture.expectDeath(true, 1, draws);
                fixture.changeRecipeColor(0x445566);
                for (String invalid : new String[]{
                        weighted(weightedEntry(chain, "1")),
                        weighted(weightedEntry(chain, "0"), weightedEntry("1", "1")),
                        "{\"type\":\"weighted_list\"}",
                        "{\"type\":\"weighted_list\",\"distribution\":{}}",
                        "{\"type\":\"weighted_list\",\"distribution\":[{\"data\":1,\"weight\":1}],\"extra\":0}",
                        "{\"type\":\"loot_test:weighted_list\",\"distribution\":[{\"data\":1,\"weight\":1}]}",
                        weighted(), weighted("1"), weighted(weightedEntry("1", "0")),
                        weighted(weightedEntry("1", "2"), weightedEntry("1", "-1")),
                        weighted(weightedEntry("1", "1.5")), weighted(weightedEntry("1", "1e0")),
                        weighted(weightedEntry("1", "\"1\"")), weighted(weightedEntry("1", "2147483648")),
                        weighted(weightedEntry("1", "2147483647"), weightedEntry("1", "1")),
                        weighted("{\"data\":1}"), weighted("{\"weight\":1}"),
                        weighted("{\"data\":1,\"weight\":1,\"extra\":0}"),
                        weighted(weightedEntry("{\"type\":\"score\"}", "0"), weightedEntry("1", "1")),
                        weighted(weightedEntry("\"minecraft:brewing/uses_default\"", "1"))
                }) {
                    fixture.setRolls(invalid, false);
                    fixture.expectDeath(true, 1, draws); // The prior count and recipe survive every rejected winner.
                }
            }
        }

        private static String weighted(String... entries) {
            return "{\"type\":\"weighted_list\",\"distribution\":[" + String.join(",", entries) + "]}";
        }

        private static String weightedEntry(String data, String weight) {
            return "{\"data\":" + data + ",\"weight\":" + weight + "}";
        }

        private static String uniform(String min, String max) {
            return "{\"type\":\"uniform\",\"min\":" + min + ",\"max\":" + max + "}";
        }

        private static String binomial(String n, String p) {
            return "{\"type\":\"minecraft:binomial\",\"n\":" + n + ",\"p\":" + p + "}";
        }

        private static final class ProviderFixture implements AutoCloseable {
            private static final ResourceLocation RECIPE = new ResourceLocation("loot_test", "mutations/one");
            private static final int COLOR = 0x123456;
            private final UnstartedServer server;
            private final MemoryWorld world;
            private final Path override;
            private final Path recipe;
            private final String generated;

            ProviderFixture(Path root) throws Exception {
                bootstrap(Files.createDirectory(root.resolve("config")));
                server = new UnstartedServer(root.toFile());
                Path save = Files.createDirectory(root.resolve("world"));
                world = new MemoryWorld(server, save.toFile());
                world.init();
                ((CommandHandler) server.getCommandManager()).registerCommand(new ResourcefulBeesCommand());
                BeeTraitRuntime.start(server);
                assertEquals(1, server.getCommandManager().executeCommand(server, "resourcefulbees generate loot"));
                generated = new String(Files.readAllBytes(root.resolve("config/resourcefulbees/resources").resolve(TABLE)),
                        StandardCharsets.UTF_8);
                Path packs = Files.createDirectories(save.resolve("datapacks"));
                Path recipes = packs.resolve("a_recipes");
                write(recipes.resolve("pack.mcmeta"), METADATA);
                shadowBundledMutations(recipes);
                recipe = recipeFile(recipes, RECIPE);
                changeRecipeColor(COLOR);
                override = packs.resolve("z_rolls.zip");
            }

            void load(String rolls) throws Exception { setRolls(rolls, true); }

            void setRolls(String rolls, boolean accepted) throws Exception {
                writeWorldTable(override, authoredRolls(generated, rolls));
                reload(server, accepted);
            }

            void changeRecipeColor(int color) throws Exception { write(recipe, mutation(color)); }

            void expectDeath(boolean wet, int count, String... countDraws) throws Exception {
                String[] draws = Arrays.copyOf(countDraws, countDraws.length + count);
                Arrays.fill(draws, countDraws.length, draws.length, "1:0"); // Each emitted pollen samples the recipe afterwards.
                assertPollens(kill(world, COAL, wet, null, 0, draws), count, RECIPE, COLOR);
            }

            void expectNativeLoot() throws Exception {
                write(world.getSaveHandler().getWorldDirectory().toPath().resolve("data/loot_tables/loot_test/explicit.json"),
                        "{\"pools\":[{\"rolls\":1,\"entries\":[{\"type\":\"item\",\"name\":\"minecraft:stick\"}]}]}");
                List<ItemStack> drops = kill(world, COAL, true, "loot_test:explicit", 0, NO_DRAW);
                assertEquals(1, drops.size());
                assertSame(Items.STICK, drops.get(0).getItem());
                assertTrue(kill(world, COAL, true, "loot_test:missing", 0, NO_DRAW).isEmpty());
            }

            @Override public void close() {
                BeeTraitRuntime.stop();
                DimensionManager.setWorld(0, null, server);
            }
        }

        private static String authoredRolls(String generated, String rolls) {
            JsonParser parser = new JsonParser();
            JsonObject table = parser.parse(generated).getAsJsonObject();
            table.addProperty("type", "entity");
            table.getAsJsonArray("pools").get(0).getAsJsonObject().add("rolls", parser.parse(rolls));
            return table.toString();
        }

        private static void loadRolls(Path pack, String generated, String rolls, UnstartedServer server) throws Exception {
            writeWorldTable(pack, authoredRolls(generated, rolls));
            reload(server, true);
        }

        private static void assertPollens(List<ItemStack> drops, int count, ResourceLocation recipe, int color) {
            assertEquals(count, drops.size());
            for (ItemStack drop : drops) assertPollen(drop, recipe, color);
        }

        private static void shadowBundledMutations(Path pack) throws Exception {
            assertFalse(MutationRecipes.all().isEmpty());
            for (ResourceLocation recipe : MutationRecipes.all().keySet()) {
                write(recipeFile(pack, recipe), "{\"type\":\"minecraft:crafting_special_armordye\"}");
            }
        }

        private static void bootstrap(Path config) throws Exception {
            Bootstrap.register();
            // The accepted resource snapshot also decodes the bundled calming brew.
            CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
            CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
            // Plain JUnit skips the Forge tweaker. FFD uses the literal SRG CreativeTabs field name.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            setField(FMLDeobfuscatingRemapper.class, remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setField(FMLDeobfuscatingRemapper.class, remapper, "fieldNameMaps",
                    ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setField(FMLDeobfuscatingRemapper.class, remapper, "methodNameMaps", ImmutableMap.of());
            setField(Loader.class, Loader.instance(), "namedMods", Collections.emptyMap());
            setField(Loader.class, Loader.instance(), "canonicalConfigDir", config.toFile());
            BundledDefaults defaults = BundledDefaults.load(false, false);
            setField(ResourcefulBees.class, null, "bundledDefaults", defaults);
            BeeContent.load(defaults);
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEYCOMB_BLOCK);
            ForgeRegistries.ITEMS.registerAll(FFDItems.HONEYCOMB, FFDItems.HONEYCOMB_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            ApiaryContent.items(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(FFDEntities.BEE_ID));
        }

        private static void reload(UnstartedServer server, boolean applied) throws Exception {
            // Plain JUnit skips FML's event transformer, including CommandEvent's @Cancelable override.
            // Invoke the real command handler and its vanilla continuation, with no direct snapshot writes.
            CommandReload command = new CommandReload();
            assertTrue(command.checkPermission(server, server));
            CommandEvent event = new CommandEvent(command, server, new String[0]) {
                @Override public boolean isCancelable() { return true; }
            };
            BeeTraitRuntime.reload(event);
            assertEquals(!applied, event.isCanceled());
            if (!event.isCanceled()) command.execute(server, server, event.getParameters());
        }

        private static List<ItemStack> kill(MemoryWorld world, ResourceLocation id, boolean wet,
                                            String nativeTable, int cargoCount, String... draws) throws Exception {
            EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(id, world);
            assertNotNull(id.toString(), bee);
            bee.setPosition(8D, 64D, 8D);
            if (nativeTable != null || cargoCount > 0) {
                NBTTagCompound data = bee.writeToNBT(new NBTTagCompound());
                if (nativeTable != null) data.setString("DeathLootTable", nativeTable);
                if (cargoCount > 0) {
                    NBTTagCompound cargo = new NBTTagCompound();
                    cargo.setTag("Item", new ItemStack(Items.APPLE).writeToNBT(new NBTTagCompound()));
                    cargo.setInteger("Amount", cargoCount);
                    NBTTagCompound courier = new NBTTagCompound();
                    courier.setString("CargoType", "ITEM");
                    courier.setTag("Cargo", cargo);
                    data.setTag("Courier", courier);
                }
                bee.readFromNBT(data);
            }
            bee.setHasNectar(!wet);
            bee.setHasNectar(wet);
            world.drops.clear();
            TraceRandom rng = new TraceRandom(draws);
            setField(World.class, world, "rand", rng);
            assertTrue(bee.attackEntityFrom(DamageSource.GENERIC, 100F));
            assertFalse(bee.isEntityAlive());
            assertEquals("Unexpected number of loot RNG draws for " + id, draws.length, rng.used);
            return new ArrayList<>(world.drops);
        }

        private static void assertPollen(ItemStack stack, ResourceLocation recipe, int color) {
            assertSame(ApiaryContent.POLLEN, stack.getItem());
            assertEquals(1, stack.getCount());
            assertEquals(recipe, ItemPollen.recipe(stack) == null ? null : ItemPollen.recipe(stack).id);
            assertEquals(color, ItemPollen.color(stack, 0));
            assertEquals(recipe == null, stack.getSubCompound("PollenRecipe") == null);
        }

        private static Path recipeFile(Path pack, ResourceLocation id) {
            return pack.resolve("data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath() + ".json");
        }

        private static String mutation(int color) {
            return "{\"type\":\"resourcefulbees:mutation\",\"pollenBaseColor\":" + color + ",\"mutations\":["
                    + "{\"input\":{\"type\":\"block\",\"block\":{\"id\":\"minecraft:stone\"}},\"outputs\":["
                    + "{\"type\":\"block\",\"block\":{\"id\":\"minecraft:snow\"}}]}]}";
        }

        private static void write(Path file, String value) throws Exception {
            Files.createDirectories(file.getParent());
            Files.write(file, value.getBytes(StandardCharsets.UTF_8));
        }

        private static void writeWorldTable(Path file, String value) throws Exception {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
                entry(zip, "pack.mcmeta", METADATA);
                entry(zip, TABLE, value);
            }
        }

        private static void entry(ZipOutputStream zip, String path, String value) throws Exception {
            zip.putNextEntry(new ZipEntry(path));
            zip.write(value.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        private static void setField(Class<?> owner, Object instance, String name, Object value) throws Exception {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(instance, value);
        }
    }

    private static final class TraceRandom extends Random {
        private final String[] draws;
        int used;

        TraceRandom(String[] draws) { this.draws = draws; }

        @Override public int nextInt(int bound) {
            String[] draw = nextDraw("nextInt(" + bound + ")");
            assertEquals(Integer.toString(bound), draw[0]);
            int value = Integer.parseInt(draw[1]);
            assertTrue(value >= 0 && value < bound);
            return value;
        }

        @Override public float nextFloat() {
            String[] draw = nextDraw("nextFloat()");
            assertEquals("f", draw[0]);
            float value = Float.parseFloat(draw[1]);
            assertTrue(value >= 0 && value < 1);
            return value;
        }

        private String[] nextDraw(String call) {
            assertTrue("Unexpected " + call + " after " + Arrays.toString(draws), used < draws.length);
            return draws[used++].split(":");
        }
    }

    /** Run the stock death path up to the spawn boundary, without chunks, ticking, or a network. */
    private static final class MemoryWorld extends WorldServer {
        final List<ItemStack> drops = new ArrayList<>();

        MemoryWorld(MinecraftServer server, File save) {
            super(server, new SaveHandlerMP() {
                @Override public File getWorldDirectory() { return save; }
            }, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "bee-loot"), 0, new Profiler());
        }

        @Override public boolean spawnEntity(Entity entity) {
            if (entity instanceof EntityItem) drops.add(((EntityItem) entity).getItem().copy());
            return true;
        }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class UnstartedServer extends MinecraftServer {
        UnstartedServer(File path) {
            super(path, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
            setPlayerList(new PlayerList(this) {});
        }
        @Override public boolean init() { throw new AssertionError("A unit test must not start Minecraft"); }
        @Override public boolean isCallingFromMinecraftThread() { return true; }
        @Override public boolean canStructuresSpawn() { return false; }
        @Override public GameType getGameType() { return GameType.SURVIVAL; }
        @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
        @Override public boolean isHardcore() { return false; }
        @Override public int getOpPermissionLevel() { return 0; }
        @Override public boolean shouldBroadcastRconToOps() { return false; }
        @Override public boolean shouldBroadcastConsoleToOps() { return false; }
        @Override public boolean isDedicatedServer() { return false; }
        @Override public boolean shouldUseNativeTransport() { return false; }
        @Override public boolean isCommandBlockEnabled() { return false; }
        @Override public String shareToLAN(GameType type, boolean cheats) { throw new UnsupportedOperationException(); }
    }
}
