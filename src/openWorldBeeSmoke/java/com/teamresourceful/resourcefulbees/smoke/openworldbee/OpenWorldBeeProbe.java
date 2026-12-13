package com.teamresourceful.resourcefulbees.smoke.openworldbee;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.common.io.ByteStreams;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.smoke.openworldbee.launch.NativeNestAgent;
import com.teamresourceful.resourcefulbees.worldgen.NaturalBeeNests;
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
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.FFDConfig;

import java.io.File;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.JarURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** First native population on real Normal terrain, without players, world ticks, saves, or a network listener. */
public final class OpenWorldBeeProbe {
    private static final String WORLD = "open-world-plains";
    private static final String PORT = "resourcefulbees-port.jar";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String EXPECT_GENERATOR = "rb.openWorldBee.expectedRbClassSha";
    private static final String EXPECT_TERRAIN = "rb.openWorldBee.expectedTerrainClassSha";

    public static void main(String[] unused) {
        new Thread(SidedThreadGroups.SERVER, OpenWorldBeeProbe::probe, "Server thread").start();
    }

    private static void probe() {
        JsonObject proof = new JsonObject();
        String expectedGenerator = System.getProperty(EXPECT_GENERATOR), expectedTerrain = System.getProperty(EXPECT_TERRAIN);
        proof.addProperty("schema", expectedGenerator == null ? "rb-open-world-forge/plains-witness-v1"
                : "rb-open-world-forge/plains-witness-v2");
        String runId = System.getProperty("rb.openWorldBee.id", "");
        proof.addProperty("run_id", runId);
        String status = "FAIL";
        try {
            require(UUID.fromString(runId).toString().equals(runId), "Use the shared-slot runner");
            require(expectedGenerator == null ? expectedTerrain == null
                            : isSha(expectedGenerator) && isSha(expectedTerrain), "Incomplete current release class pins");
            SurveyPlan.Protocol protocol = SurveyPlan.bindProtocol(System.getProperty("rb.openWorldBee.seed"),
                    System.getProperty("rb.openWorldBee.protocolSha"), Files.readAllBytes(Paths.get("open-world.protocol.json")));
            proof.addProperty("protocol_sha256", protocol.digest);
            proof.addProperty("world", "forge-plains-" + runId);
            RuntimeMXBean jvm = ManagementFactory.getRuntimeMXBean();
            proof.addProperty("jvm", jvm.getName() + "@" + jvm.getStartTime());
            Side side = FMLCommonHandler.instance().getEffectiveSide();
            require(side == Side.SERVER && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Expected an actual logical SERVER thread group");
            proof.addProperty("effective_side", side.name());
            require(!Files.exists(Paths.get(WORLD)) && !Files.exists(Paths.get("server.properties"))
                    && !Files.exists(Paths.get("eula.txt")), "Refusing an existing world or server profile");
            status = collect(runId, protocol, proof, expectedGenerator, expectedTerrain);
            FMLLog.log.info("[open-world bee] COMPLETE {} {}", runId, status);
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[open-world bee] failed", failure);
        }
        try {
            proof.addProperty("status", status);
            SurveyPlan.writeNew(Paths.get("open-world.witness.json"), proof);
        } catch (Exception failure) {
            status = "FAIL";
            FMLLog.log.error("[open-world bee] cannot write a fresh witness", failure);
        }
        // Exit through FML: TerminalTransformer traps direct System.exit in launched probe classes.
        FMLCommonHandler.instance().exitJava("FAIL".equals(status) ? 1 : 0, false);
    }

    private static String collect(String runId, SurveyPlan.Protocol protocol, JsonObject proof,
                                  String expectedGenerator, String expectedTerrain) throws Exception {
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-open-world-bee");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "open-world-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "open-world-bootstrap.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(),
                "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        runtimeIdentity(proof);
        if (expectedGenerator != null) writeProvenance(runId, proof, expectedGenerator, expectedTerrain);
        require(fml.handleServerAboutToStart(server), "Forge rejected startup before world construction");
        require(!Files.exists(Paths.get(WORLD)), "A world appeared before the pilot");
        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, true, server.getDataFixer());
        WorldSettings settings = new WorldSettings(protocol.seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(settings, WORLD), 0, new Profiler()).init();
        try {
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
            require(fml.handleServerStarting(server), "Forge rejected startup with Normal Overworld");
            fml.handleServerStarted();
            return census(world, runId, protocol, proof);
        } finally {
            try {
                MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
                world.flush();  // Close region handles. Do not save level.dat, chunks or entities.
                DimensionManager.setWorld(0, null, server);
            } finally {
                fml.handleServerStopping();
                fml.handleServerStopped();
            }
        }
    }

    private static void runtimeIdentity(JsonObject proof) throws Exception {
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        ModContainer rb = Loader.instance().getIndexedModList().get("resourcefulbees");
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Expected Forge 2859");
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && sourceIs(ffd, FFD), "Wrong loaded FFD");
        require(rb != null && sourceIs(rb, PORT), "Wrong loaded release port");
        TreeSet<String> mods = new TreeSet<>();
        for (ModContainer mod : Loader.instance().getActiveModList()) mods.add(mod.getModId());
        // Some built-ins are injected rather than independently active. No external extras are allowed.
        TreeSet<String> allowed = new TreeSet<>(Arrays.asList("minecraft", "mcp", "FML", "forge", "farmers_future_delight", "resourcefulbees"));
        require(allowed.containsAll(mods) && mods.containsAll(Arrays.asList("farmers_future_delight", "resourcefulbees")),
                "Unexpected active mod list: " + mods);
        JsonArray active = new JsonArray();
        for (String mod : mods) active.add(mod);
        proof.add("active_mods", active);
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", ffd.getVersion() + ":9983436");
        proof.addProperty("ffd_jar", ffd.getSource().getName());
        proof.addProperty("rb_jar", rb.getSource().getName());
        String transformed = System.getProperty(NativeNestAgent.INPUT_PROPERTY, "");
        require(isSha(transformed), "Natural generator was not instrumented by the opt-in passive observer");
        proof.addProperty("trace_input_sha256", transformed);
    }

    private static boolean isSha(String value) { return value != null && value.matches("[0-9a-f]{64}"); }

    private static void writeProvenance(String runId, JsonObject proof, String expectedGenerator, String expectedTerrain)
            throws Exception {
        Class<?> generator = NaturalBeeNests.class;
        // Define (do not initialize) the adapter before scouting, even if every rarity roll misses.
        Class<?> terrain = Class.forName(generator.getName() + "$WorldTerrain", false, generator.getClassLoader());
        File staged = new File("mods", PORT).getCanonicalFile();
        String generatorEntry, terrainEntry;
        try (ZipFile jar = new ZipFile(staged)) {
            generatorEntry = stagedEntry(generator, staged, jar);
            terrainEntry = stagedEntry(terrain, staged, jar);
        }
        require(generatorEntry.equals(expectedGenerator) && terrainEntry.equals(expectedTerrain),
                "Wrong staged generator/write adapter entry hashes: " + generatorEntry + ", " + terrainEntry);
        String generatorInput = proof.get("trace_input_sha256").getAsString();
        require(generator.getDeclaredField(NativeNestAgent.ATTACHMENT_PREFIX + generatorInput).isSynthetic(),
                "Native write observer is not attached to the actual registered generator class");
        String terrainInput = System.getProperty(NativeNestAgent.TERRAIN_INPUT_PROPERTY);
        require(isSha(terrainInput), "Did not verify the actual WorldTerrain native write adapter");
        JsonObject trace = new JsonObject();
        trace.addProperty("rb_jar_entry_sha256", generatorEntry);
        trace.addProperty("terrain_jar_entry_sha256", terrainEntry);
        trace.addProperty("terrain_trace_input_sha256", terrainInput);
        proof.add("write_provenance", trace);
        FMLLog.log.info("[open-world bee] RB_TRACE {} input_sha256={} jar_entry_sha256={} terrain_input_sha256={} terrain_entry_sha256={}",
                runId, generatorInput, generatorEntry, terrainInput, terrainEntry);
    }

    private static String stagedEntry(Class<?> type, File staged, ZipFile jar) throws Exception {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        require(type.getClassLoader() == NestTrace.class.getClassLoader()
                        && stagedOriginMatches(source == null ? null : source.getLocation(), type.getName(), staged),
                "Native nest class is not from the staged release in the FML loader: " + type.getName());
        ZipEntry entry = jar.getEntry(type.getName().replace('.', '/') + ".class");
        require(entry != null && !entry.isDirectory(), "Missing staged native nest class entry: " + type.getName());
        try (InputStream stream = jar.getInputStream(entry)) {
            return SurveyPlan.sha(ByteStreams.toByteArray(stream));
        }
    }

    // Same exact file/entry check as the Nether witness: LaunchWrapper can expose a jar: resource URL.
    static boolean stagedOriginMatches(URL location, String binaryName, File staged) throws Exception {
        if (location == null || location.getQuery() != null || location.getRef() != null) return false;
        URL backing = location;
        if ("jar".equals(location.getProtocol())) {
            JarURLConnection resource = (JarURLConnection) location.openConnection();
            String entry = resource.getEntryName();
            if (entry != null && !entry.equals(binaryName.replace('.', '/') + ".class")) return false;
            backing = resource.getJarFileURL(); // Parse only; does not connect to or open the archive.
        }
        if (!"file".equals(backing.getProtocol())) return false;
        URI path = backing.toURI();
        return !path.isOpaque() && path.getAuthority() == null && path.getQuery() == null && path.getFragment() == null
                && staged.equals(new File(path).getCanonicalFile());
    }

    private static boolean sourceIs(ModContainer mod, String basename) throws Exception {
        return mod.getSource().getCanonicalFile().equals(new File("mods", basename).getCanonicalFile());
    }

    private static String census(WorldServer world, String runId, SurveyPlan.Protocol protocol, JsonObject proof) throws Exception {
        ChunkProviderServer chunks = world.getChunkProvider();
        JsonObject start = settings(world, protocol.seed);
        proof.addProperty("world_seed", ((World) world).getSeed());
        proof.add("settings", start);
        int before = chunks.getLoadedChunkCount();
        require(before == 0, "A chunk was loaded before the biome-only scout");
        SurveyPlan plan = new SurveyPlan(world.getBiomeProvider());
        int after = chunks.getLoadedChunkCount();
        require(after == 0, "Biome-only scout loaded chunks");
        proof.addProperty("scout_loaded_before", before);
        proof.addProperty("scout_loaded_after", after);
        String planHash = SurveyPlan.writeNew(Paths.get("open-world.plan.json"), plan.json(runId, protocol));
        proof.addProperty("plan_sha256", planHash);
        FMLLog.log.info("[open-world bee] PLAN_FROZEN {} {} frame={} draw={} requests={} loaded={}",
                runId, planHash, plan.frame.size(), plan.selected.size(), plan.requests.size(), after);

        JsonArray rows = new JsonArray();
        proof.add("chunks", rows);
        int events = 0, requests = 0;
        if (!plan.selected.isEmpty()) {
            FMLLog.log.info("[open-world bee] PROVIDER_BEGIN {} {}", runId, planHash);
            try (NestTrace trace = new NestTrace(world, plan.selected)) {
                for (SurveyPlan.Cell cell : plan.requests) {
                    // The only generation request. The real ChunkProviderServer owns generation,
                    // neighboring population, WorldGenSpawning and the Forge generator dispatch.
                    Chunk chunk = chunks.provideChunk(cell.x, cell.z);
                    require(chunk.x == cell.x && chunk.z == cell.z, "Provider returned another chunk at " + cell);
                    requests++;
                    require(chunks.getLoadedChunkCount() <= SurveyPlan.MAX_LOADED, "Native cascade exceeded the chunk budget");
                }
                Map<Long, Chunk> loaded = new HashMap<>();
                for (Chunk chunk : chunks.getLoadedChunks()) loaded.put(SurveyPlan.Cell.key(chunk.x, chunk.z), chunk);
                require(loaded.size() == chunks.getLoadedChunkCount(), "Loaded chunk index mismatch");
                for (SurveyPlan.Cell cell : plan.selected) {
                    Chunk chunk = loaded.get(cell.key());
                    require(chunk != null, "Missing selected chunk " + cell);
                    rows.add(trace.census(cell, chunk, plan.eligibleMasks.get(cell.key())));
                }
                require(loaded.size() == chunks.getLoadedChunkCount(), "Read-only census changed loaded chunk count");
                events = trace.eventCount();
            }
        }
        List<SurveyPlan.Cell> loaded = new ArrayList<>();
        for (Chunk chunk : chunks.getLoadedChunks()) loaded.add(new SurveyPlan.Cell(chunk.x, chunk.z));
        loaded.sort(SurveyPlan.PROVIDER_ORDER);
        proof.add("loaded_chunks", SurveyPlan.cells(loaded));
        proof.addProperty("provider_requests_completed", requests);
        proof.addProperty("trace_event_count", events);
        require(start.equals(settings(world, protocol.seed)), "World/settings changed during the unticked pilot");
        return plan.selected.isEmpty() ? "UNAVAILABLE" : "OBSERVED";
    }

    private static JsonObject settings(WorldServer world, long seed) {
        WorldInfo info = world.getWorldInfo();
        require(world.getClass() == WorldServer.class && !world.isRemote && world.provider.getDimension() == 0
                        && world.provider.getDimensionType() == DimensionType.OVERWORLD && WorldType.DEFAULT == info.getTerrainType()
                        && world.getChunkProvider().chunkGenerator.getClass() == ChunkGeneratorOverworld.class
                        && info.getGeneratorOptions().isEmpty() && info.isMapFeaturesEnabled() && !info.isHardcoreModeEnabled()
                        && info.getDifficulty() == EnumDifficulty.NORMAL && info.getGameType() == GameType.SURVIVAL
                        && world.getActualHeight() == NestTrace.HEIGHT && info.getSeed() == seed && ((World) world).getSeed() == seed,
                "World is not stock Normal/Overworld with structures");
        require(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2 && FFDConfig.modernVillageGeneration
                        && BeeContent.devBeesEnabled() && BeeContent.supporterBeesEnabled() && world.getGameRules().getBoolean("doMobSpawning"),
                "World/gen config differs from the fixed protocol");
        require(world.playerEntities.isEmpty() && world.getTotalWorldTime() == 0 && world.getWorldTime() == 0
                        && !info.isRaining() && !info.isThundering(), "Unexpected play/ticks/weather in the new world");
        JsonObject result = new JsonObject();
        result.addProperty("dimension", world.provider.getDimension());
        result.addProperty("world_type", info.getTerrainType().getName());
        result.addProperty("generator", world.getChunkProvider().chunkGenerator.getClass().getName());
        result.addProperty("generator_options", info.getGeneratorOptions());
        result.addProperty("difficulty", info.getDifficulty().getDifficultyId());
        result.addProperty("structures", info.isMapFeaturesEnabled());
        result.addProperty("modern_villages", FFDConfig.modernVillageGeneration);
        result.addProperty("generate_nests", WorldGenConfig.generateBeeNests);
        result.addProperty("nest_occupant_cap", WorldGenConfig.hiveMaxBees);
        result.addProperty("dev_bees", BeeContent.devBeesEnabled());
        result.addProperty("supporter_bees", BeeContent.supporterBeesEnabled());
        result.addProperty("height", world.getActualHeight());
        result.addProperty("players", world.playerEntities.size());
        result.addProperty("world_tick", world.getTotalWorldTime());
        result.addProperty("do_mob_spawning", world.getGameRules().getBoolean("doMobSpawning"));
        return result;
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private OpenWorldBeeProbe() {}
}
