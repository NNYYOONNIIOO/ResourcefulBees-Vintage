package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.smoke.openworldnether.launch.ProviderRequestAgent;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldProviderHell;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldServerMulti;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.terraingen.PopulateChunkEvent;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.api.biome.VerticalBiomeDefinition;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Bootstrap genuine Normal Nether; scout the attached source and never request a chunk. */
public final class NetherScoutProbe {
    private static final String WORLD = "open-world-nether-scout";
    private static final String PORT = "resourcefulbees-port.jar";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String PROTOCOL = "7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922";
    private static final String RAW = "nether-scout.raw.json";
    private static final String WITNESS = "nether-scout.witness.json";
    private static final String TAG = "[nether scout]";

    private NetherScoutProbe() {}

    public static void main(String[] unused) {
        new Thread(SidedThreadGroups.SERVER, NetherScoutProbe::run, "Server thread").start();
    }

    private static void run() {
        JsonObject proof = new JsonObject();
        proof.addProperty("schema", "rb-open-world-forge/nether-scout-witness-v1");
        proof.addProperty("scope", "scout_only_no_census");
        String status = "FAIL";
        try {
            String id = System.getProperty("rb.netherScout.id", "");
            require(UUID.fromString(id).toString().equals(id), "Use the shared-slot launcher");
            proof.addProperty("run_id", id);
            proof.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getName());
            byte[] protocol = Files.readAllBytes(Paths.get("nether-scout.protocol.json"));
            require(PROTOCOL.equals(sha(protocol)), "Frozen Nether protocol bytes changed");
            proof.addProperty("protocol_sha256", PROTOCOL);
            require(FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER
                            && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Expected the logical server thread");
            require(absent(WORLD) && absent("saves") && absent("eula.txt") && absent("server.properties"),
                    "Refusing an existing world or normal server profile");
            JsonObject declared = new JsonParser().parse(new String(protocol, StandardCharsets.UTF_8)).getAsJsonObject();
            proof.addProperty("world_seed", declared.get("world_seed").getAsLong());
            status = collect(id, declared, proof);
        } catch (Preloaded unavailable) {
            status = "UNAVAILABLE";
            proof.addProperty("reason", "preloaded_or_requested");
            proof.addProperty("error", unavailable.getMessage());
            FMLLog.log.error(TAG + " zero-load window unavailable", unavailable);
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error(TAG + " failed", failure);
        }
        try {
            proof.addProperty("status", status);
            writeNew(WITNESS, proof);
            FMLLog.log.info("{} COMPLETE {} {}", TAG, proof.has("run_id") ? proof.get("run_id").getAsString() : "unassigned", status);
        } catch (Exception failure) {
            status = "FAIL";
            FMLLog.log.error(TAG + " cannot write fresh witness", failure);
        }
        // FML's TerminalTransformer traps direct System.exit from LaunchWrapper classes.
        FMLCommonHandler.instance().exitJava("FAIL".equals(status) ? 1 : 0, false);
    }

    private static String collect(String id, JsonObject protocol, JsonObject proof) throws Exception {
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-nether-scout");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "nether-scout-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "nether-scout-bootstrap.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        runtimeIdentity(proof);

        LoadWatch watch = new LoadWatch();
        JsonObject raw;
        MinecraftForge.EVENT_BUS.register(watch); // Before either provider is constructed or WorldEvent.Load fires.
        try {
            try (Worlds worlds = new Worlds(server, fml)) {
                require(fml.handleServerAboutToStart(server), "Forge rejected startup before world construction");
                require(absent(WORLD), "A save appeared before this probe");
                long seed = protocol.get("world_seed").getAsLong();
                AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, true, server.getDataFixer());
                WorldSettings options = new WorldSettings(seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
                require(!options.isBonusChestEnabled(), "Unexpected bonus chest");
                worlds.over = new WorldServer(server, save, new WorldInfo(options, WORLD), 0, new Profiler());
                load(worlds.over);
                // The stock AUTO choice occurs inside the Nether provider constructor, not in the scout.
                if (!absent(WORLD, "DIM-1") || !absent(WORLD, "data", "ffd_nether_generation.dat")) {
                    throw new Preloaded("Nether files appeared before native engine selection");
                }
                worlds.nether = new WorldServerMulti(server, save, -1, worlds.over, new Profiler());
                load(worlds.nether);
                require(fml.handleServerStarting(server), "Forge rejected the unticked Normal world");
                fml.handleServerStarted();

                require(ProviderRequestAgent.READY_VALUE.equals(System.getProperty(ProviderRequestAgent.READY))
                                && ProviderRequests.class.getClassLoader() == ChunkProviderServer.class.getClassLoader(),
                        "Native SRG provider observer did not attach");
                proof.addProperty("provider_observer", ProviderRequestAgent.READY_VALUE);
                observeEmpty(worlds, watch, proof, "before");
                ChunkProviderServer provider = worlds.nether.getChunkProvider();
                NetherBiomeSource source = attachedSource(worlds, seed, proof);
                require(Files.isRegularFile(Paths.get(WORLD, "data", "ffd_nether_generation.dat"), LinkOption.NOFOLLOW_LINKS),
                        "Native FFD startup did not leave its engine marker");
                raw = scout(source, id, protocol.getAsJsonObject("nests"));
                observeEmpty(worlds, watch, proof, "after");
                require(worlds.nether.getChunkProvider() == provider
                                && source == attachedSource(worlds, seed, proof),
                        "Nether provider or its attached source changed during scout");
            }
            snapshotCounts(watch, proof, "shutdown");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(watch);
        }
        int frameCount = raw.getAsJsonArray("frame").size();
        proof.addProperty("raw_sha256", writeNew(RAW, raw));
        proof.addProperty("frame_chunks", frameCount);
        proof.addProperty("xyz_queries", raw.get("xyz_queries").getAsInt());
        if (frameCount < protocol.getAsJsonObject("nests").get("draw_count").getAsInt()) {
            proof.addProperty("reason", "short_frame");
            return "UNAVAILABLE";
        }
        return "SCOUTED"; // Not OBSERVED, no target draw/request or census rows.
    }

    private static void runtimeIdentity(JsonObject proof) throws Exception {
        Loader loader = Loader.instance();
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Wrong Forge build");
        ModContainer ffd = loader.getIndexedModList().get("farmers_future_delight");
        ModContainer rb = loader.getIndexedModList().get("resourcefulbees");
        File expectedFfd = new File("mods", FFD).getCanonicalFile();
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && ffd.getSource().getCanonicalFile().equals(expectedFfd)
                        && rb != null && rb.getSource().getCanonicalFile().equals(new File("mods", PORT).getCanonicalFile()),
                "Expected only the staged FFD and production port jars");
        for (Class<?> type : new Class<?>[]{ChunkGeneratorNether.class, NetherGeneration.class, NetherBiomeSource.class}) {
            CodeSource origin = type.getProtectionDomain().getCodeSource();
            URL location = origin == null ? null : origin.getLocation();
            require(StagedJarOrigin.matches(location, type.getName(), expectedFfd),
                    "Wrong FFD runtime class origin: " + type.getName() + " from " + location);
        }
        Set<String> mods = new TreeSet<>();
        for (ModContainer mod : loader.getActiveModList()) mods.add(mod.getModId());
        Set<String> allowed = new HashSet<>(Arrays.asList("minecraft", "mcp", "FML", "forge", "farmers_future_delight", "resourcefulbees"));
        require(allowed.containsAll(mods) && mods.containsAll(Arrays.asList("farmers_future_delight", "resourcefulbees"))
                        && !Loader.isModLoaded("nether_api"), "Unexpected active mods/Nether API: " + mods);
        JsonArray actualMods = new JsonArray();
        mods.forEach(actualMods::add);
        proof.add("active_mods", actualMods);
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", ffd.getVersion() + ":9983436");
    }

    private static NetherBiomeSource attachedSource(Worlds worlds, long seed, JsonObject proof) throws Exception {
        WorldServer over = worlds.over, nether = worlds.nether;
        require(!over.isRemote && !nether.isRemote && over.provider.getDimension() == 0
                        && over.getChunkProvider().chunkGenerator.getClass() == ChunkGeneratorOverworld.class
                        && nether.getClass() == WorldServerMulti.class && nether.provider.getClass() == WorldProviderHell.class
                        && nether.provider.getDimension() == -1 && nether.provider.getDimensionType() == DimensionType.NETHER
                        && DimensionManager.getWorld(-1) == nether,
                "Not the actual Normal world pair and stock Nether provider");
        for (WorldServer world : new WorldServer[]{over, nether}) {
            WorldInfo info = world.getWorldInfo();
            require(world.getSeed() == seed && info.getTerrainType() == WorldType.DEFAULT && info.getGeneratorOptions().isEmpty()
                            && info.isMapFeaturesEnabled() && !info.isHardcoreModeEnabled()
                            && info.getGameType() == GameType.SURVIVAL && info.getDifficulty() == EnumDifficulty.NORMAL
                            && world.getGameRules().getBoolean("doMobSpawning"), "World settings differ from the frozen protocol");
        }
        require(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2
                        && BeeContent.devBeesEnabled() && BeeContent.supporterBeesEnabled(), "Wrong effective RB worldgen config");
        Object generator = nether.getChunkProvider().chunkGenerator;
        proof.addProperty("generator", generator.getClass().getName());
        require(FFDConfig.modernNetherGenerationMode == FFDConfig.FeatureMode.AUTO && NetherGeneration.isModern(nether)
                        && generator.getClass() == ChunkGeneratorNether.class, "Native FFD AUTO did not select modern Nether");
        NetherBiomeSource source = NetherGeneration.source(nether);
        require(source != null && source.getClass() == NetherBiomeSource.class
                        && field(generator, "biomes") == source && field(generator, "world") == nether
                        && (Long) field(generator, "seed") == seed && (Boolean) field(generator, "structures")
                        && field(source, "apiWorld") == null && (Long) field(source, "seed") == seed,
                "Not the same live seeded XYZ source used by the actual generator, or Nether API fallback");
        int minY = FFDHeightHooks.minY(nether), build = nether.getActualHeight(), terrain = nether.provider.getActualHeight();
        require(minY == 0 && build == 256 && terrain == 128 && NetherGeneration.GENERATION_HEIGHT == 128,
                "Unexpected Nether native height split");
        JsonObject settings = new JsonObject();
        settings.addProperty("dimension", -1);
        settings.addProperty("preset", "normal");
        settings.addProperty("game_mode", "survival");
        settings.addProperty("difficulty", "normal");
        settings.addProperty("structures", true);
        settings.addProperty("bonus_chest", false);
        settings.addProperty("fresh", true);
        settings.addProperty("natural_nests", WorldGenConfig.generateBeeNests);
        settings.addProperty("natural_nest_occupant_cap", WorldGenConfig.hiveMaxBees);
        settings.addProperty("optional_dev_bees", BeeContent.devBeesEnabled());
        settings.addProperty("optional_supporter_bees", BeeContent.supporterBeesEnabled());
        settings.addProperty("do_mob_spawning", true);
        settings.addProperty("ffd_mode", FFDConfig.modernNetherGenerationMode.name());
        settings.addProperty("attached_xyz_source", source.getClass().getName());
        settings.addProperty("same_as_generator_source", true);
        settings.addProperty("api_world_is_null", true);
        settings.addProperty("min_y", minY);
        settings.addProperty("provider_terrain_height", terrain);
        settings.addProperty("world_build_height", build);
        proof.add("effective_settings", settings);
        return source;
    }

    private static JsonObject scout(NetherBiomeSource source, String id, JsonObject survey) {
        FFDVerticalBiome[] biomes = {FFDVerticalBiome.NETHER_WASTES, FFDVerticalBiome.SOUL_SAND_VALLEY,
                FFDVerticalBiome.CRIMSON_FOREST, FFDVerticalBiome.WARPED_FOREST, FFDVerticalBiome.BASALT_DELTAS};
        Map<FFDVerticalBiome, Integer> index = new IdentityHashMap<>();
        JsonArray palette = new JsonArray();
        for (int i = 0; i < biomes.length; i++) {
            FFDVerticalBiome biome = biomes[i];
            index.put(biome, i);
            Biome legacy = NetherBiomeSource.legacy(biome);
            require(biome.registryName() != null && legacy.getRegistryName() != null, "Unknown FFD biome registration");
            if (i == 0) require(legacy == Biomes.HELL, "Unexpected Wastes registry projection");
            JsonObject key = new JsonObject();
            key.addProperty("ffd_id", biome.registryName().toString());
            key.addProperty("legacy", legacy.getRegistryName().toString());
            palette.add(key);
        }
        int registered = 0;
        for (FFDVerticalBiome biome : FFDVerticalBiome.samplingEntries()) {
            if (biome.definition().getCategory() != VerticalBiomeDefinition.Category.NETHER) continue;
            require(index.containsKey(biome), "Unexpected Nether biome sampling rule: " + biome.registryName());
            registered++;
        }
        require(registered == index.size(), "Missing native Nether biome sampling rules");

        JsonArray bounds = survey.getAsJsonArray("scout_chunk_bounds_inclusive");
        int min = bounds.get(0).getAsInt(), max = bounds.get(1).getAsInt();
        JsonArray ys = survey.getAsJsonArray("scout_y"), offsets = survey.getAsJsonArray("scout_offsets_xz");
        int threshold = survey.get("scout_min_wastes_of_48").getAsInt(), queries = 0;
        JsonArray rows = new JsonArray(), frame = new JsonArray();
        for (int cz = min; cz <= max; cz++) {
            for (int cx = min; cx <= max; cx++) {
                JsonArray layerMasks = new JsonArray(), layers = new JsonArray();
                int wastes = 0;
                for (int y = 0; y < ys.size(); y++) {
                    int mask = 0, bit = 0;
                    JsonArray layer = new JsonArray();
                    for (int dz = 0; dz < offsets.size(); dz++) {
                        for (int dx = 0; dx < offsets.size(); dx++) {
                            Integer value = index.get(source.get((cx << 4) + offsets.get(dx).getAsInt(), ys.get(y).getAsInt(),
                                    (cz << 4) + offsets.get(dz).getAsInt()));
                            queries++;
                            require(value != null, "Unexpected FFD XYZ result");
                            layer.add(value);
                            if (value == 0) mask |= 1 << bit;
                            bit++;
                        }
                    }
                    layerMasks.add(mask);
                    layers.add(layer);
                    wastes += Integer.bitCount(mask);
                }
                JsonArray cell = new JsonArray();
                cell.add(cx);
                cell.add(cz);
                JsonObject row = new JsonObject();
                row.add("chunk", cell);
                row.add("layers", layers);
                row.add("wastes_masks", layerMasks);
                rows.add(row);
                if (wastes >= threshold) frame.add(cell);
            }
        }
        JsonObject raw = new JsonObject();
        raw.addProperty("schema", "rb-open-world-forge/nether-scout-raw-v1");
        raw.addProperty("run_id", id);
        raw.addProperty("protocol_sha256", PROTOCOL);
        raw.addProperty("xyz_queries", queries);
        raw.add("palette", palette);
        raw.add("rows", rows);
        raw.add("frame", frame);
        return raw;
    }

    public static final class LoadWatch {
        private final AtomicInteger loads = new AtomicInteger(), diskLoads = new AtomicInteger(), populations = new AtomicInteger();

        @SubscribeEvent public void load(ChunkEvent.Load event) { loads.incrementAndGet(); }
        @SubscribeEvent public void diskLoad(ChunkDataEvent.Load event) { diskLoads.incrementAndGet(); }
        @SubscribeEvent public void populate(PopulateChunkEvent.Pre event) { populations.incrementAndGet(); }
    }

    private static JsonObject snapshot(LoadWatch watch) {
        JsonObject row = new JsonObject();
        row.addProperty("provider_entries", ProviderRequests.count());
        row.addProperty("chunk_load_events", watch.loads.get());
        row.addProperty("disk_load_events", watch.diskLoads.get());
        row.addProperty("population_events", watch.populations.get());
        return row;
    }

    private static void zero(JsonObject row, String when) {
        for (Map.Entry<String, com.google.gson.JsonElement> item : row.entrySet()) {
            if (item.getValue().getAsLong() != 0) throw new Preloaded(when + ": " + row);
        }
    }

    private static void observeEmpty(Worlds worlds, LoadWatch watch, JsonObject proof, String when) {
        JsonObject row = snapshot(watch);
        row.addProperty("overworld_loaded", worlds.over.getChunkProvider().getLoadedChunkCount());
        row.addProperty("nether_loaded", worlds.nether.getChunkProvider().getLoadedChunkCount());
        row.addProperty("overworld_world_time", worlds.over.getWorldTime());
        row.addProperty("nether_world_time", worlds.nether.getWorldTime());
        row.addProperty("overworld_total_time", worlds.over.getTotalWorldTime());
        row.addProperty("nether_total_time", worlds.nether.getTotalWorldTime());
        row.addProperty("overworld_players", worlds.over.playerEntities.size());
        row.addProperty("nether_players", worlds.nether.playerEntities.size());
        proof.add(when, row);
        zero(row, when);
    }

    private static void snapshotCounts(LoadWatch watch, JsonObject proof, String when) {
        JsonObject row = snapshot(watch);
        proof.add(when, row);
        zero(row, when);
    }

    private static final class Preloaded extends IllegalStateException {
        Preloaded(String message) { super(message); }
    }

    private static final class Worlds implements AutoCloseable {
        private final MinecraftServer server;
        private final FMLCommonHandler fml;
        private WorldServer over, nether;

        Worlds(MinecraftServer server, FMLCommonHandler fml) { this.server = server; this.fml = fml; }

        @Override public void close() {
            try {
                unload(nether);
            } finally {
                try {
                    unload(over);
                } finally {
                    fml.handleServerStopping();
                    fml.handleServerStopped();
                }
            }
        }

        private void unload(WorldServer world) {
            if (world == null) return;
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush(); // Close region handles. Never save chunks, players or level.dat.
            DimensionManager.setWorld(world.provider.getDimension(), null, server);
        }
    }

    private static void load(WorldServer world) {
        require(world.init() == world, "Unexpected replacement world");
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name); // FFD-owned names, checked against pinned 9983436.
        field.setAccessible(true);
        return field.get(owner);
    }

    private static boolean absent(String first, String... rest) {
        return Files.notExists(Paths.get(first, rest), LinkOption.NOFOLLOW_LINKS);
    }

    private static String writeNew(String name, JsonObject value) throws Exception {
        Path path = Paths.get(name);
        byte[] bytes = (new GsonBuilder().serializeNulls().create().toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
        try (FileChannel out = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer data = ByteBuffer.wrap(bytes);
            while (data.hasRemaining()) out.write(data);
            out.force(true);
        }
        return sha(bytes);
    }

    private static String sha(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
            out.append(Character.forDigit((b >>> 4) & 15, 16));
            out.append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
