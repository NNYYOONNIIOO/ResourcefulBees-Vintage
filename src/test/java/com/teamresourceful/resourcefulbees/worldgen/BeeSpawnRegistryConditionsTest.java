package com.teamresourceful.resourcefulbees.worldgen;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.testing.WorldRecipeTestRegistries;
import net.minecraft.command.CommandReload;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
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
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent;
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
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public final class BeeSpawnRegistryConditionsTest {
    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @Test public void realAboutToStartHookUsesCompleteTagsBeforeWorldCreation() throws Throwable {
        check("aboutToStart");
    }

    @Test public void realReloadHookUsesTheNewCandidateAndRetainsTheOldRulesOnError() throws Throwable {
        check("reload");
    }

    private void check(String method) throws Throwable {
        // Run the real mapped Forge/FFD registries in isolation; no game, networking or chunk loading.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                Class<?> checks = isolated.loadClass(Checks.class.getName());
                checks.getMethod(method).invoke(checks.getConstructor(Path.class).newInstance(scratch.getRoot().toPath()));
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation PLAINS = new ResourceLocation("plains");
        private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees:coal_bee");
        private static final ResourceLocation IRON = new ResourceLocation("resourcefulbees:iron_bee");
        private static final String[] REGISTRIES = {"item", "block", "fluid", "entity_type"};
        private static final String[] MEMBERS = {"minecraft:charcoal", "minecraft:air", "minecraft:empty", "minecraft:bee"};
        private final UnstartedServer server;
        private final Path save, low, high;

        public Checks(Path root) throws Exception {
            Bootstrap.register();
            WorldRecipeTestRegistries.registerCalming();
            // JUnit has not installed Forge's tweaker; resolve the literal SRG lookup in FFD 1.7.1.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            field(FMLDeobfuscatingRemapper.class, remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            field(FMLDeobfuscatingRemapper.class, remapper, "fieldNameMaps",
                    ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            field(FMLDeobfuscatingRemapper.class, remapper, "methodNameMaps", ImmutableMap.of());
            field(Loader.class, Loader.instance(), "namedMods", Collections.emptyMap());
            field(Loader.class, Loader.instance(), "canonicalConfigDir", Files.createDirectory(root.resolve("config")).toFile());
            BundledDefaults defaults = BundledDefaults.load(false, false);
            field(ResourcefulBees.class, null, "bundledDefaults", defaults);
            BeeContent.load(defaults);
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ForgeRegistries.BLOCKS.registerAll(FFDBlocks.HONEYCOMB_BLOCK, FFDBlocks.SCULK_CATALYST);
            ForgeRegistries.ITEMS.registerAll(FFDItems.HONEYCOMB, FFDItems.HONEYCOMB_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(FFDEntities.BEE_ID));
            server = new UnstartedServer(root.toFile());
            save = Files.createDirectory(root.resolve(server.getFolderName()));
            low = save.resolve("datapacks/01-lower");
            high = save.resolve("datapacks/02-higher");
            for (Path pack : Arrays.asList(low, high)) {
                write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":3,\"description\":\"R81 fixture\"}}");
            }
        }

        public void aboutToStart() throws Exception {
            // Use known registrations in each projection, plus the default item registry and a missing modern item.
            modifier(high, "r81:a_registered", guarded(row(111, 81),
                    registered(null, "charcoal"), registered("block", "minecraft:sculk_catalyst"),
                    registered("minecraft:fluid", "minecraft:flowing_water"), registered("entity_type", "minecraft:bee"),
                    not(registered(null, "minecraft:cactus_flower")), not(registered(null, "minecraft:sculk_catalyst")),
                    "{\"type\":\"neoforge:registered\",\"registry\":null,\"value\":\":charcoal\"}"));
            writeTags("present", false);
            modifier(high, "r81:b_tagged", guarded(row(222, 82), guardsForTags("present", false)));
            modifier(high, "r81:c_missing_tags", guarded(row(333, 83), guardsForTags("absent", true)));
            modifier(low, "r81:masked", row(444, 90));
            modifier(high, "r81:masked", guarded("false", tagEmpty(null, "present")));
            // A disabled winner also suppresses an ID with no preceding file (the synthetic coal default).
            modifier(high, "resourcefulbees:coal", guarded("false", registered("item", "r81:no_such_item")));

            try {
                new ResourcefulBees().serverAboutToStart(new FMLServerAboutToStartEvent(server));
                assertNull("No overworld exists during the first resource load", server.world);
                server.world = new MemoryWorld(server, save.toFile());
                BeeSpawnRules first = active();
                assertFalse(first.pool(PLAINS).contains(COAL));
                assertEquals(Arrays.asList(111, 222, 333), fixtureWeights(first));
                matchesAtHeight(first, 83, 90);
            } finally {
                cleanup();
            }
        }

        public void reload() throws Exception {
            try {
                server.world = new MemoryWorld(server, save.toFile());
                BeeTraitRuntime.start(server);
                BeeSpawnRules initial = active();
                assertEquals(Collections.emptyList(), fixtureWeights(initial));
                assertTrue(initial.pool(PLAINS).contains(COAL));
                modifier(high, "resourcefulbees:coal", guarded("false", registered("item", "r81:no_such_item")));
                reloadCommand(true);
                BeeSpawnRules registered = active();
                assertNotSame(initial, registered);
                assertFalse(registered.pool(PLAINS).contains(COAL));
                modifier(low, "r81:turn_empty", row(444, 90));
                modifier(high, "r81:turn_empty", guarded(row(111, 81), guardsForTags("turn", true)));
                modifier(high, "r81:turn_full", guarded(row(222, 82), guardsForTags("turn", false)));
                writeTags("turn", false);
                reloadCommand(true);
                BeeSpawnRules full = active();
                assertNotSame(registered, full);
                assertEquals(Collections.singletonList(222), fixtureWeights(full));
                matchesAtHeight(full, 82, 90);

                // Replace all four lower lists with explicit empty lists in the higher pack.
                writeTags("turn", true);
                reloadCommand(true);
                BeeSpawnRules empty = active();
                assertNotSame(full, empty);
                assertEquals(Collections.singletonList(111), fixtureWeights(empty));
                matchesAtHeight(empty, 81, 82);

                // A would-be nonempty candidate must not be applied with a condition that can't be projected.
                writeTags("turn", false);
                Path bad = modifier(high, "r81:unsupported", guarded(row(666, 86),
                        "{\"type\":\"neoforge:or\",\"values\":[{\"type\":\"neoforge:always\"},"
                                + tagEmpty("minecraft:worldgen/biome", "anything") + "]}"));
                reloadCommand(false);
                assertTrue(server.lastMessage, server.lastMessage.contains("neoforge:conditions[0].values[1].registry"));
                assertTrue(server.lastMessage, server.lastMessage.contains("minecraft:worldgen/biome"));
                assertSame(empty, active());
                assertEquals(Collections.singletonList(111), fixtureWeights(active()));
                matchesAtHeight(active(), 81, 82);

                Files.delete(bad);
                reloadCommand(true);
                assertEquals(Collections.singletonList(222), fixtureWeights(active()));
                matchesAtHeight(active(), 82, 81);
            } finally {
                cleanup();
            }
        }

        private BeeSpawnRules active() {
            BeeSpawnRules result = BeeNaturalSpawns.rulesFor(server.world);
            assertNotNull(result);
            return result;
        }

        private static List<Integer> fixtureWeights(BeeSpawnRules rules) {
            return rules.pool(PLAINS).rows.stream().filter(row -> row.species.equals(IRON) && row.weight >= 100)
                    .map(row -> row.weight).collect(Collectors.toList());
        }

        private void matchesAtHeight(BeeSpawnRules rules, int allowed, int denied) {
            BeeSpawnPosition position = rules.position(IRON);
            assertNotNull(position);
            assertTrue(position.matches(server.world, new BlockPos(0, allowed, 0), ForgeRegistries.BIOMES.getValue(PLAINS)));
            assertFalse(position.matches(server.world, new BlockPos(0, denied, 0), ForgeRegistries.BIOMES.getValue(PLAINS)));
        }

        private void writeTags(String name, boolean empty) throws IOException {
            for (int i = 0; i < REGISTRIES.length; i++) {
                String dir = "data/r81/tags/" + REGISTRIES[i] + "/";
                // Resolve a nested tag from the lower pack, including literal air and empty fluid.
                write(low.resolve(dir + "member.json"), "{\"values\":[\"" + MEMBERS[i] + "\"]}");
                write(low.resolve(dir + name + ".json"), "{\"values\":[\"#r81:member\"]}");
                write(high.resolve(dir + name + ".json"), empty ? "{\"replace\":true,\"values\":[]}" : "{\"values\":[]}");
            }
        }

        private static String[] guardsForTags(String name, boolean empty) {
            return Arrays.stream(REGISTRIES).map(registry -> tagEmpty("item".equals(registry) ? null : registry, name))
                    .map(guard -> empty ? guard : not(guard)).toArray(String[]::new);
        }

        private void reloadCommand(boolean accepted) {
            server.lastMessage = "";
            CommandEvent event = new CommandEvent(new CommandReload(), server, new String[0]) {
                // Forge's event transformer normally supplies this override for @Cancelable.
                @Override public boolean isCancelable() { return true; }
            };
            BeeTraitRuntime.reload(event);
            assertEquals(server.lastMessage, !accepted, event.isCanceled());
        }

        private void cleanup() {
            BeeTraitRuntime.stop();
            if (server.world != null) DimensionManager.setWorld(0, null, server);
        }

        private static Path modifier(Path pack, String id, String json) throws IOException {
            ResourceLocation key = new ResourceLocation(id);
            Path path = pack.resolve("data/" + key.getResourceDomain() + "/" + BeeSpawnRules.MODIFIERS + "/"
                    + key.getResourcePath() + ".json");
            write(path, json);
            return path;
        }

        private static String row(int weight, int height) {
            return "{\"type\":\"resourcefulbees:spawns\",\"whitelist\":\"minecraft:plains\","
                    + "\"spawn\":{\"type\":\"" + IRON + "\",\"weight\":" + weight + ",\"count\":1},"
                    + "\"spawnPredicate\":{\"position\":{\"y\":" + height + "}}}";
        }

        private static String guarded(String value, String... guards) {
            return "{\"neoforge:conditions\":[" + String.join(",", guards) + "],\"neoforge:value\":" + value + "}";
        }

        private static String registered(String registry, String value) {
            return condition("registered", registry, "value", value);
        }

        private static String tagEmpty(String registry, String name) {
            return condition("tag_empty", registry, "tag", "r81:" + name);
        }

        private static String condition(String type, String registry, String key, String value) {
            return "{\"type\":\"neoforge:" + type + "\",\"" + key + "\":\"" + value + "\""
                    + (registry == null ? "" : ",\"registry\":\"" + registry + "\"") + "}";
        }

        private static String not(String guard) { return "{\"type\":\"neoforge:not\",\"value\":" + guard + "}"; }

        private static void write(Path path, String json) throws IOException {
            Files.createDirectories(path.getParent());
            Files.write(path, json.getBytes(UTF_8));
        }

        private static void field(Class<?> owner, Object instance, String name, Object value) throws Exception {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(instance, value);
        }
    }

    private static final class MemoryWorld extends WorldServer {
        MemoryWorld(MinecraftServer server, File save) {
            super(server, new SaveHandlerMP() {
                @Override public File getWorldDirectory() { return save; }
            }, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "r81-world"),
                    0, new Profiler());
        }

        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class UnstartedServer extends MinecraftServer {
        WorldServer world;
        String lastMessage = "";

        UnstartedServer(File path) {
            super(path, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
            setFolderName("r81-world");
            setPlayerList(new PlayerList(this) {});
        }

        @Override public WorldServer getWorld(int dimension) {
            if (world == null) throw new AssertionError("ABOUT_TO_START must not read any worlds");
            return dimension == 0 ? world : null;
        }
        @Override public void sendMessage(ITextComponent component) { lastMessage = component.getUnformattedText(); }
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
