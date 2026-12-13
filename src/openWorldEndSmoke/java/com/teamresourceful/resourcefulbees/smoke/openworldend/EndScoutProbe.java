package com.teamresourceful.resourcefulbees.smoke.openworldend;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.smoke.openworldend.launch.EndRequestAgent;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldProviderEnd;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldServerMulti;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.terraingen.ChunkGeneratorEvent.InitNoiseField;
import net.minecraftforge.event.terraingen.PopulateChunkEvent;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.Event.Result;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import java.io.File;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** The dedicated FML lifecycle and real native dimension, stopped before spawn preparation or ticks. */
public final class EndScoutProbe {
    private static final String WORLD = "open-world-end-scout";
    private static final String RAW = "end-scout.raw.json", WITNESS = "end-scout.witness.json";
    private static final String PLATFORM = "forge-2859-ffd171";
    private static final String TAG = "[end scout]";

    public static void main(String[] ignored) {
        new Thread(SidedThreadGroups.SERVER, EndScoutProbe::run, "Server thread").start();
    }

    private static void run() {
        JsonObject receipt = new JsonObject();
        receipt.addProperty("schema", "rb-forge-end-scout-witness/v1");
        String id = System.getProperty("rb.endScout.id", ""), status = "FAIL";
        try {
            require(UUID.fromString(id).toString().equals(id), "Use the shared-slot launcher");
            receipt.addProperty("run_id", id);
            EndScoutProtocol protocol = EndScoutProtocol.verify(Files.readAllBytes(Paths.get("end-scout.protocol.json")),
                    System.getProperty(EndScoutProtocol.SHA_PROPERTY));
            receipt.addProperty("protocol_sha256", protocol.sha256);
            require(FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER
                            && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Expected the logical server thread");
            for (String name : new String[]{WORLD, "saves", "eula.txt", "server.properties"}) {
                require(Files.notExists(Paths.get(name), LinkOption.NOFOLLOW_LINKS), "Refusing pre-existing " + name);
            }
            status = collect(id, receipt, protocol);
        } catch (Throwable failure) {
            receipt.addProperty("error", failure.toString());
            FMLLog.log.error(TAG + " failed", failure);
        }
        try {
            receipt.addProperty("status", status);
            writeNew(WITNESS, receipt);
            FMLLog.log.info("{} COMPLETE {} {}", TAG, id, status);
        } catch (Exception failure) {
            status = "FAIL";
            FMLLog.log.error(TAG + " could not publish the witness", failure);
        }
        FMLCommonHandler.instance().exitJava("FAIL".equals(status) ? 1 : 0, false);
    }

    private static String collect(String id, JsonObject receipt, EndScoutProtocol protocol) throws Exception {
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-end-scout");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "end-scout-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Unexpected dedicated server serve path"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "end-scout-bootstrap.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        checkLoadedMods(receipt);

        LoadWatch watch = new LoadWatch();
        int central;
        boolean census = Boolean.getBoolean("rb.endScout.census");
        MinecraftForge.EVENT_BUS.register(watch);
        try {
            try (Worlds worlds = new Worlds(server, fml)) {
                require(fml.handleServerAboutToStart(server), "Forge refused world construction");
                require(Files.notExists(Paths.get(WORLD), LinkOption.NOFOLLOW_LINKS), "Existing save after FML startup");
                AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, true, server.getDataFixer());
                WorldSettings settings = new WorldSettings(protocol.seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
                require(!settings.isBonusChestEnabled(), "Unexpected bonus chest setting");
                worlds.over = new WorldServer(server, save, new WorldInfo(settings, WORLD), 0, new Profiler());
                load(worlds.over);
                require(Files.notExists(Paths.get(WORLD, "DIM1"), LinkOption.NOFOLLOW_LINKS), "Existing End directory");
                worlds.end = new WorldServerMulti(server, save, 1, worlds.over, new Profiler());
                load(worlds.end);
                require(fml.handleServerStarting(server), "Forge refused the fresh world");
                fml.handleServerStarted();
                require(worlds.over.getSeed() == protocol.seed, "Overworld seed differs from the protocol");
                EndScoutSource source = EndScoutSource.attach(worlds.end, protocol.seed);
                checkAttached(worlds, source, receipt);
                receipt.add("before", worlds.empty(watch));
                require(watch.noiseCalls.get() == 0, "End noise work before scout");
                JsonObject raw = sample(id, source, watch, protocol.sha256);
                source.checkAttachedAndEmpty();
                receipt.add("after", worlds.empty(watch));
                int queried = raw.getAsJsonObject("central_end").getAsJsonArray("rows").size()
                        + raw.getAsJsonObject("outer_geometry").getAsJsonArray("rows").size();
                require(watch.noiseCalls.get() == queried, "Unexpected End noise calls outside the scout");
                receipt.addProperty("native_noise_calls", queried);
                String rawHash = writeNew(RAW, raw);
                receipt.addProperty("raw_sha256", rawHash);
                JsonArray frame = raw.getAsJsonObject("central_end").getAsJsonArray("frame");
                central = frame.size();
                receipt.addProperty("central_frame_chunks", central);
                if (census && central >= EndFrame.MIN_CENTRAL_FRAME) {
                    receipt.add("census", EndCensus.observe(worlds.end, frame, id, rawHash));
                    receipt.add("census_after", watch.snapshot());
                    Worlds.recordEmpty(new JsonObject(), "overworld", worlds.over);
                }
            }
            receipt.add("shutdown", receipt.has("census") ? watch.snapshot() : watch.unused());
            if (receipt.has("census")) {
                require(receipt.get("census_after").equals(receipt.get("shutdown")), "End work after the census");
                return "OBSERVED";
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(watch);
        }
        if (central >= EndFrame.MIN_CENTRAL_FRAME) return "SCOUTED";
        receipt.addProperty("reason", "short_central_frame");
        return "UNAVAILABLE";
    }

    private static void checkLoadedMods(JsonObject receipt) throws Exception {
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Wrong Forge version");
        Loader loader = Loader.instance();
        ModContainer rb = loader.getIndexedModList().get("resourcefulbees");
        ModContainer ffd = loader.getIndexedModList().get("farmers_future_delight");
        require(rb != null && rb.getSource().getCanonicalFile().equals(new File("mods/resourcefulbees-port.jar").getCanonicalFile())
                        && ffd != null && "1.7.1".equals(ffd.getVersion())
                        && ffd.getSource().getCanonicalFile().equals(new File("mods/farmers-future-delight-9983436.jar").getCanonicalFile()),
                "Expected the separately staged production port and official FFD mods");
        Set<String> mods = new TreeSet<>();
        for (ModContainer mod : loader.getActiveModList()) mods.add(mod.getModId());
        Set<String> allowed = new HashSet<>(Arrays.asList("minecraft", "mcp", "FML", "forge", "farmers_future_delight", "resourcefulbees"));
        require(allowed.containsAll(mods) && mods.containsAll(Arrays.asList("farmers_future_delight", "resourcefulbees")), "Unexpected active mods: " + mods);
        JsonArray active = new JsonArray();
        mods.forEach(active::add);
        receipt.add("active_mods", active);
        receipt.addProperty("forge", ForgeVersion.getVersion());
        receipt.addProperty("ffd", "1.7.1:9983436");
    }

    private static void checkAttached(Worlds worlds, EndScoutSource source, JsonObject receipt) {
        require("attached".equals(System.getProperty(EndRequestAgent.PROVIDER_READY))
                        && "attached".equals(System.getProperty(EndRequestAgent.GENERATOR_READY))
                        && EndRequests.class.getClassLoader() == ChunkProviderServer.class.getClassLoader()
                        && EndRequests.class.getClassLoader() == ChunkGeneratorEnd.class.getClassLoader(),
                "Passive SRG counters did not attach to the live classes");
        require(DimensionManager.getWorld(0) == worlds.over && source.world.getMinecraftServer() == worlds.server,
                "End not attached to this world's native server");
        for (WorldServer world : new WorldServer[]{worlds.over, worlds.end}) {
            WorldInfo info = world.getWorldInfo();
            require(info.getDifficulty() == EnumDifficulty.NORMAL && info.getGameType() == GameType.SURVIVAL
                            && !info.isHardcoreModeEnabled() && world.getGameRules().getBoolean("doMobSpawning"),
                    "Unexpected effective native rules");
        }
        // Inspect persisted state only. Fresh DragonFightManager booleans precede the native legacy scan.
        require(((WorldProviderEnd) worlds.end.provider).getDragonFightManager() != null
                        && !worlds.end.getWorldInfo().getDimensionData(1).hasKey("DragonFight"),
                "Unexpected persisted End fight state");
        receipt.addProperty("dimension", worlds.end.provider.getDimension());
        receipt.addProperty("preset", "normal");
        receipt.addProperty("difficulty", "normal");
        receipt.addProperty("game_mode", "survival");
        receipt.addProperty("mob_spawning", true);
        receipt.addProperty("world_seed", worlds.end.getSeed());
        receipt.addProperty("structures", worlds.end.getWorldInfo().isMapFeaturesEnabled());
        receipt.addProperty("provider", worlds.end.provider.getClass().getName());
        receipt.addProperty("generator", source.generator.getClass().getName());
        receipt.addProperty("biome_source", source.biomes.getClass().getName());
        receipt.addProperty("dragon", "manager_present_no_saved_fight_unknown_unticked");
        receipt.addProperty("counters", "provider_4_end_generator_2");
    }

    private static JsonObject sample(String id, EndScoutSource source, LoadWatch watch, String protocolSha) {
        JsonObject raw = new JsonObject();
        raw.addProperty("schema", "rb-end-blind-scout/v1");
        raw.addProperty("platform", PLATFORM);
        raw.addProperty("run_id", id);
        raw.addProperty("protocol_sha256", protocolSha);
        raw.addProperty("world_seed", source.world.getSeed());
        for (EndFrame.Layer layer : EndFrame.Layer.values()) {
            JsonArray rows = new JsonArray(), frame = new JsonArray();
            for (int cz = layer.min; cz <= layer.max; cz += layer.stride) {
                for (int cx = layer.min; cx <= layer.max; cx += layer.stride) {
                    if (!layer.contains(cx, cz)) continue;
                    int before = watch.noiseCalls.get();
                    EndFrame.Column[] columns = source.readBase(cx, cz);
                    watch.checkNoise(before, source, cx, cz);
                    JsonArray row = new JsonArray(), samples = new JsonArray();
                    row.add(cx);
                    row.add(cz);
                    row.add(samples);
                    for (EndFrame.Column column : columns) {
                        JsonArray value = new JsonArray();
                        value.add(column.biome);
                        value.add(column.top);
                        samples.add(value);
                    }
                    rows.add(row);
                    if (layer == EndFrame.Layer.CENTRAL && EndFrame.centralEligible(columns, EndScoutSource.NATIVE_BIOME)) {
                        JsonArray cell = new JsonArray();
                        cell.add(cx);
                        cell.add(cz);
                        frame.add(cell);
                    }
                }
            }
            JsonObject scan = new JsonObject();
            scan.add("rows", rows);
            if (layer == EndFrame.Layer.CENTRAL) scan.add("frame", frame);
            raw.add(layer.id, scan);
        }
        return raw;
    }

    public static final class LoadWatch {
        private final AtomicInteger chunks = new AtomicInteger(), disk = new AtomicInteger(), population = new AtomicInteger();
        private final AtomicInteger noiseCalls = new AtomicInteger();
        private volatile InitNoiseField lastNoise;

        @SubscribeEvent public void load(ChunkEvent.Load event) { chunks.incrementAndGet(); }
        @SubscribeEvent public void disk(ChunkDataEvent.Load event) { disk.incrementAndGet(); }
        @SubscribeEvent public void populate(PopulateChunkEvent.Pre event) { population.incrementAndGet(); }
        @SubscribeEvent public void noise(InitNoiseField event) {
            if (event.getGenerator() instanceof ChunkGeneratorEnd) {
                lastNoise = event;
                noiseCalls.incrementAndGet();
            }
        }

        private void checkNoise(int before, EndScoutSource source, int cx, int cz) {
            InitNoiseField event = lastNoise;
            require(noiseCalls.get() == before + 1 && event != null && event.getGenerator() == source.generator
                            && event.getResult() == Result.DEFAULT && event.getPosX() == cx * 2 && event.getPosY() == 0
                            && event.getPosZ() == cz * 2 && event.getSizeX() == 3 && event.getSizeY() == 33 && event.getSizeZ() == 3,
                    "Native End base noise was missing, redirected or overridden at " + cx + "," + cz);
        }

        private JsonObject snapshot() {
            JsonObject row = new JsonObject();
            row.addProperty("provider_entries", EndRequests.providerEntries());
            row.addProperty("end_generate_or_populate_entries", EndRequests.generatorEntries());
            row.addProperty("chunk_load_events", chunks.get());
            row.addProperty("disk_load_events", disk.get());
            row.addProperty("population_events", population.get());
            return row;
        }

        private JsonObject unused() {
            JsonObject row = snapshot();
            require(row.entrySet().stream().allMatch(e -> e.getValue().getAsInt() == 0), "Chunk work occurred: " + row);
            return row;
        }
    }

    private static final class Worlds implements AutoCloseable {
        private final DedicatedServer server;
        private final FMLCommonHandler fml;
        private WorldServer over, end;

        Worlds(DedicatedServer server, FMLCommonHandler fml) { this.server = server; this.fml = fml; }

        JsonObject empty(LoadWatch watch) {
            JsonObject row = watch.unused();
            recordEmpty(row, "overworld", over);
            recordEmpty(row, "end", end);
            return row;
        }

        private static void recordEmpty(JsonObject row, String label, WorldServer world) {
            int loaded = world.getChunkProvider().getLoadedChunkCount(), players = world.playerEntities.size();
            long time = world.getWorldTime(), total = world.getTotalWorldTime();
            require(loaded == 0 && players == 0 && time == 0 && total == 0, "Expected a fresh unticked " + label);
            row.addProperty(label + "_loaded", loaded);
            row.addProperty(label + "_players", players);
            row.addProperty(label + "_world_time", time);
            row.addProperty(label + "_total_time", total);
        }

        @Override public void close() {
            try {
                unload(end);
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
            world.flush();
            DimensionManager.setWorld(world.provider.getDimension(), null, server);
        }
    }

    private static void load(WorldServer world) {
        require(world.init() == world, "Unexpected replacement world");
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
    }

    private static String writeNew(String name, JsonObject value) throws Exception {
        byte[] bytes = (value + "\n").getBytes(StandardCharsets.UTF_8);
        Files.write(Paths.get(name), bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        return EndScoutProtocol.sha(bytes);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private EndScoutProbe() {}
}
