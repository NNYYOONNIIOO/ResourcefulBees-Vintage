package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import com.teamresourceful.resourcefulbees.testing.WorldRecipeTestRegistries;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public final class RecipeBiomeConditionsTest {
    private static final String BIOMES = "minecraft:worldgen/biome";
    private static final String TYPE = "resourcefulbees:solidification";
    private static final String PLAINS = "minecraft:plains";
    private static final String CHERRY_GROVE = "minecraft:cherry_grove";
    private static final String RECIPE = "data/resourcefulbees/recipe/solidification/honey_block.json";
    private static final String BROKEN = "data/r85/recipe/broken.json";
    private static final String HONEY = "resourcefulbees:honey_fluid_source";

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @Test public void registeredBiomeChangesActualOutputAndDisabledWinnerDoesNotFallBack() throws Throwable {
        check("output");
    }

    @Test public void malformedBiomeGuardCancelsReloadAfterAChangedRecipeWasPrepared() throws Throwable {
        check("rollback");
    }

    @Test public void biomeRegistrationDoesNotWidenTagOrModifierConditions() {
        String message = "Unsupported registry " + BIOMES;
        JsonObject recipe = json(guarded("{\"type\":\"neoforge:tag_empty\",\"registry\":\"" + BIOMES
                + "\",\"tag\":\"minecraft:is_overworld\"}", solidify("minecraft:gold_ingot")));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> LegacyRecipeConditions.select(recipe, TYPE))
                .getMessage().contains(message));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> LegacyRecipeConditions.Context.withoutTags()
                .registered(json(registered("\"" + PLAINS + "\"")), "neoforge:conditions[0]"))
                .getMessage().contains(message));
    }

    private void check(String method) throws Throwable {
        // Use the mapped Forge/FFD registries without mutating the rest of the JUnit suite.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(method, Path.class)
                        .invoke(null, scratch.getRoot().toPath());
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        public static void output(Path root) throws Exception {
            try (Fixture f = new Fixture(root)) {
                assertSame(Biomes.PLAINS, ForgeRegistries.BIOMES.getValue(new ResourceLocation(PLAINS)));
                assertFalse(ForgeRegistries.BIOMES.containsKey(new ResourceLocation(CHERRY_GROVE)));
                f.assertOutput(FFDItems.HONEY_BLOCK); // Bundled control.
                write(f.low.resolve(RECIPE), solidify("minecraft:iron_ingot"));
                f.reloadSuccessfully();
                f.assertOutput(Items.IRON_INGOT);

                write(f.high.resolve(RECIPE), guarded(registered("\"" + PLAINS + "\""), solidify("minecraft:gold_ingot")));
                f.reloadSuccessfully();
                f.assertOutput(Items.GOLD_INGOT);

                Path winner = f.high.resolve(RECIPE);
                // This would fail to decode if the missing biome incorrectly matched. It still masks both lower recipes.
                write(winner, guarded(registered("\"" + CHERRY_GROVE + "\""), "{\"type\":\"" + TYPE + "\"}"));
                f.reloadSuccessfully();
                f.assertOutput(null);
                Files.delete(winner);
                f.reloadSuccessfully();
                f.assertOutput(Items.IRON_INGOT);
            }
        }

        public static void rollback(Path root) throws Exception {
            try (Fixture f = new Fixture(root)) {
                write(f.low.resolve(RECIPE), solidify("minecraft:iron_ingot"));
                f.reloadSuccessfully();
                f.assertOutput(Items.IRON_INGOT);
                SolidificationRecipes.Prepared active = SolidificationRecipes.current();
                HoneyGeneratorRecipes.Prepared fuels = HoneyGeneratorRecipes.current();

                write(f.high.resolve(RECIPE), guarded(registered("\"" + PLAINS + "\""), solidify("minecraft:gold_ingot")));
                // Honey Generator prepares after Solidification; never cannot hide a malformed condition.
                Path broken = f.high.resolve(BROKEN);
                write(broken, guarded("{\"type\":\"neoforge:never\"}," + registered("42"),
                        "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":\"minecraft:water\"}"));
                assertTrue(f.reload().isCanceled());
                assertTrue(f.server.message, f.server.message.contains("Resourceful Bees kept the previous server resources:"));
                assertTrue(f.server.message, f.server.message.contains(
                        BROKEN + ": neoforge:conditions.value: Expected a string for value"));
                assertSame(active, SolidificationRecipes.current());
                assertSame(fuels, HoneyGeneratorRecipes.current());
                f.assertOutput(Items.IRON_INGOT);

                Files.delete(broken);
                f.reloadSuccessfully();
                f.assertOutput(Items.GOLD_INGOT);
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        final UnstartedServer server;
        final Path low, high;

        Fixture(Path root) throws Exception {
            Bootstrap.register();
            WorldRecipeTestRegistries.registerCalming();
            // Forge's tweaker is absent in this JVM: expose the mapped creative-tab field to actual FFD code.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            field(FMLDeobfuscatingRemapper.class, remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            field(FMLDeobfuscatingRemapper.class, remapper, "fieldNameMaps",
                    ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            field(FMLDeobfuscatingRemapper.class, remapper, "methodNameMaps", ImmutableMap.of());
            field(Loader.class, Loader.instance(), "canonicalConfigDir", Files.createDirectory(root.resolve("config")).toFile());
            BundledDefaults defaults = BundledDefaults.load(false, false);
            field(ResourcefulBees.class, null, "bundledDefaults", defaults);
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEY_BLOCK);
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));

            server = new UnstartedServer(root.toFile());
            Path save = Files.createDirectory(root.resolve(server.getFolderName()));
            server.world = new MemoryWorld(server, save.toFile());
            low = save.resolve("datapacks/01-lower");
            high = save.resolve("datapacks/02-higher");
            for (Path pack : Arrays.asList(low, high)) {
                write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":3,\"description\":\"R85 fixture\"}}");
            }
            BeeTraitRuntime.start(server);
        }

        CommandEvent reload() {
            server.message = "";
            CommandEvent event = new CommandEvent(new CommandReload(), server, new String[0]) {
                @Override public boolean isCancelable() { return true; } // Normally injected by Forge.
            };
            BeeTraitRuntime.reload(event);
            return event;
        }

        void reloadSuccessfully() {
            boolean canceled = reload().isCanceled();
            assertFalse(server.message, canceled);
        }

        void assertOutput(Item expected) {
            // A fresh tile has no cached recipe from before the reload. Do not bypass tank intake or insert outputs.
            TileSolidificationChamber chamber = new TileSolidificationChamber();
            chamber.setWorld(server.world);
            chamber.setPos(new BlockPos(0, 64, 0));
            Fluid honey = LegacyFluidIds.resolve(new ResourceLocation(HONEY));
            assertNotNull(honey);
            assertEquals(1000, chamber.tank().fill(new FluidStack(honey, 1000), true));
            for (int tick = 0; tick <= 200; tick++) chamber.update(); // Also enough time for the bundled recipe.
            ItemStack result = chamber.output().getStackInSlot(0);
            if (expected == null) {
                assertTrue(result.toString(), result.isEmpty());
                assertEquals(1000, chamber.tank().getFluidAmount());
            } else {
                assertSame(expected, result.getItem());
                assertEquals(1, result.getCount());
                assertEquals(0, chamber.tank().getFluidAmount());
            }
        }

        @Override public void close() {
            BeeTraitRuntime.stop();
            DimensionManager.setWorld(0, null, server);
        }
    }

    private static JsonObject json(String raw) { return new JsonParser().parse(raw).getAsJsonObject(); }

    private static String registered(String valueJson) {
        return "{\"type\":\"neoforge:registered\",\"registry\":\"" + BIOMES + "\",\"value\":" + valueJson + "}";
    }

    private static String solidify(String output) {
        return "{\"type\":\"" + TYPE + "\",\"fluid\":{\"ingredient\":\"" + HONEY
                + "\",\"amount\":1000},\"time\":0,\"result\":{\"id\":\"" + output + "\"}}";
    }

    private static String guarded(String conditions, String body) {
        return "{\"neoforge:conditions\":[" + conditions + "],\"neoforge:value\":" + body + "}";
    }

    private static void write(Path path, String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, json.getBytes(UTF_8));
    }

    private static void field(Class<?> owner, Object instance, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    private static final class MemoryWorld extends WorldServer {
        MemoryWorld(MinecraftServer server, File save) {
            super(server, new SaveHandlerMP() {
                @Override public File getWorldDirectory() { return save; }
            }, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "r85-world"),
                    0, new Profiler());
        }

        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class UnstartedServer extends MinecraftServer {
        WorldServer world;
        String message = "";

        UnstartedServer(File root) {
            super(root, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
            setFolderName("r85-world");
            setPlayerList(new PlayerList(this) {});
        }

        @Override public WorldServer getWorld(int dimension) { return dimension == 0 ? world : null; }
        @Override public void sendMessage(ITextComponent text) { message = text.getUnformattedText(); }
        @Override public boolean init() { throw new AssertionError("Do not start Minecraft"); }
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
