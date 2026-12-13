package rb26.r89survey;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.WorldStem;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.util.DirectoryLock;
import net.minecraft.util.Util;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelDataAndDimensions;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static rb26.r89survey.ReferenceSurvey.plainDirectory;
import static rb26.r89survey.ReferenceSurvey.writeNew;
import static rb26.r89survey.SurveyLane.require;

/** Opt-in 26.3 diagnostic mod. The external host, not this mod, owns the process and deadline. */
@Mod(value = ReferenceEntry.ID, dist = Dist.CLIENT)
public final class ReferenceEntry {
    public static final String ID = "rb_r89_reference";
    static final String CHECKPOINT = "createLevels.after_overworld_load.before_is_initialized";
    private static final String REQUEST = "rb.r89.reference.request", REQUEST_SHA = REQUEST + "Sha256";
    private static final String DESIGN = "/META-INF/rb-r89-design.json";
    private static final String START = "reference.start.json", STOP = "reference.stop.json";
    private final String requestPath = System.getProperty(REQUEST), requestSha = System.getProperty(REQUEST_SHA);
    private boolean attempted;

    public ReferenceEntry() {
        if (requestPath == null && requestSha == null) return;
        NeoForge.EVENT_BUS.addListener(this::onClientTick);
        NeoForge.EVENT_BUS.addListener(this::onLevelLoad);
    }

    private void onClientTick(ClientTickEvent.Post ignored) {
        if (attempted) return;
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof TitleScreen) || mc.gui.overlay() != null) return;
        attempted = true;
        long pid = ProcessHandle.current().pid();
        boolean stopCalled = false;
        try {
            var requestFile = Path.of(requestPath == null ? "" : requestPath);
            require(requestFile.isAbsolute() && requestFile.equals(requestFile.normalize())
                    && requestFile.getFileName().toString().equals("request.json"), "Expected absolute request.json");
            Path archive = requestFile.getParent();
            require(plainDirectory(archive) && Files.isRegularFile(requestFile, LinkOption.NOFOLLOW_LINKS)
                    && requestFile.equals(requestFile.toRealPath()), "Expected a private archive and an ordinary request.json");
            byte[] requestBytes;
            try (var input = Files.newInputStream(requestFile, LinkOption.NOFOLLOW_LINKS)) {
                requestBytes = input.readNBytes(ReferenceRequest.MAX_BYTES + 1);
            }
            ReferenceRequest request;
            try (var input = ReferenceEntry.class.getResourceAsStream(DESIGN)) {
                require(input != null, "Missing packaged frozen design");
                request = ReferenceRequest.bind(requestBytes, requestSha, input.readNBytes(57_296));
            }

            require(SharedConstants.getCurrentVersion().name().equals("26.3") && Runtime.version().feature() == 25,
                    "Expected the fixed Java 25/Minecraft 26.3 runtime");
            var mods = loadedVersions();
            require("26.3.0.46-beta".equals(mods.get("neoforge")) && "2.0.1-alpha.1".equals(mods.get("resourcefulbees"))
                    && "1.9.5".equals(mods.get("olympus")), "Wrong fixed reference mod versions");
            for (Class<?> target : List.of(MinecraftServer.class, ChunkMap.class, ServerChunkCache.class)) {
                require(PreInitFence.Installed.class.isAssignableFrom(target), "Missing required native fence: " + target.getName());
            }

            Path game = mc.gameDirectory.toPath().toAbsolutePath().normalize();
            require(mc.isSameThread() && mc.getSingleplayerServer() == null && mc.level == null && mc.player == null && !mc.isDemo()
                    && ServerLifecycleHooks.getCurrentServer() == null && plainDirectory(game) && game.equals(Path.of("").toRealPath())
                    && game.endsWith(Path.of("rb-active-instance", "game"))
                    && !archive.startsWith(game) && !game.startsWith(archive), "Expected the fresh reserved game root and a disjoint archive");
            Path saves = mc.getLevelSource().getBaseDir().toAbsolutePath().normalize();
            require(saves.equals(game.resolve("saves")) && plainDirectory(saves), "Wrong native saves directory");
            try (var entries = Files.list(saves)) {
                require(entries.findAny().isEmpty(), "Expected no previous saves");
            }
            for (String name : List.of(STOP, "terrain.json", request.lane().id + ".screen.json", request.lane().id + ".shortlist.json",
                    request.lane().id + ".exact.json")) {
                require(Files.notExists(archive.resolve(name), LinkOption.NOFOLLOW_LINKS), "Refusing to reuse " + name);
            }
            Path save = saves.resolve(request.saveId());
            var start = new TreeMap<>(request.identity("start", pid));
            start.put("loaded_versions", mods);
            start.put("runtime_version", Runtime.version().toString());
            start.put("code_sources", Map.of("entry", source(ReferenceEntry.class), "minecraft", source(MinecraftServer.class),
                    "neoforge", source(NeoForge.class)));
            String startSha = seal(archive.resolve(START), start); // CREATE_NEW also rejects a failed previous attempt.
            mark("START", request, pid, startSha);

            PreInitFence.arm();
            var server = runPreInit(mc, archive, save, request);
            require(server.isShutdown() && !server.isRunning() && !server.isReady()
                    && ServerLifecycleHooks.getCurrentServer() == null && mc.getSingleplayerServer() == null && mc.level == null,
                    "Server teardown or client isolation did not complete");
            require(Files.isRegularFile(save.resolve("session.lock"), LinkOption.NOFOLLOW_LINKS) && !DirectoryLock.isLocked(save),
                    "Real save lock was not released");
            PreInitFence.check();
            stopCalled = true;
            mc.stop(); // Normal client exit path; never Runtime.halt/System.exit, even for failed lanes.
            require(!mc.isRunning(), "Client stop request failed");
            PreInitFence.check();

            var stop = new TreeMap<>(request.identity("stop", pid));
            stop.put("status", "SERVER_STOPPED_CLIENT_STOP_REQUESTED");
            stop.put("checkpoint", CHECKPOINT);
            stop.put("trace", List.of("about_to_start", "overworld_load_event", CHECKPOINT, "create_levels_cut",
                    "server_stop_returned", "server_thread_joined", "save_unlocked", "client_stop_requested"));
            stop.put("before_stop", server.beforeStop.wire());
            stop.put("after_stop", server.afterStop.wire());
            stop.put("forbidden_attempts", 0); // No success object can exist if the sticky gate has seen an attempt.
            stop.put("start_sha256", startSha);
            stop.put("terrain_sha256", server.terrainSha);
            String stopSha = seal(archive.resolve(STOP), stop);
            PreInitFence.check();
            mark("STOP", request, pid, stopSha);
        } catch (Throwable error) {
            System.err.println("RB_R89_REFERENCE_REJECT pid=" + pid);
            error.printStackTrace(System.err);
            System.err.flush();
        } finally {
            if (!stopCalled) mc.stop();
            // If a third-party GameShuttingDownEvent listener threw, do not leave an armed client at the title.
            require(!mc.isRunning(), "Native client stop failed; rejecting the diagnostic process");
        }
    }

    private void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && level.getServer() instanceof ProbeServer server) {
            server.noteLoad(level);
        }
    }

    /** Called by the required mixin just before createLevels tests the initialization flag. */
    public static boolean atCheckpoint(MinecraftServer server) {
        if (!(server instanceof ProbeServer probe)) return false;
        probe.capture(); // Failure propagates out of createLevels before its initialization branch.
        return true; // Mixin cancels the remainder of vanilla createLevels, on the same server thread.
    }

    private static ProbeServer runPreInit(Minecraft mc, Path archive, Path save, ReferenceRequest request) throws Exception {
        var access = mc.getLevelSource().validateAndCreateAccess(request.saveId());
        WorldStem stem = null;
        boolean transferred = false;
        try {
            require(access.getLevelId().equals(request.saveId()) && access.getLevelPath(LevelResource.ROOT).toRealPath().equals(save)
                    && !access.hasWorldData(), "Expected newly created native storage without world data");
            var packs = ServerPacksSource.createPackRepository(access);
            stem = loadNormal(mc, packs, request);
            access.saveDataTag(stem.worldDataAndGenSettings().data()); // As in fixed doWorldLoad, before server construction.
            WorldStem world = stem;
            var adapter = new ReferenceSurvey(request.lane(), save, archive);
            var server = MinecraftServer.spin(thread -> new ProbeServer(thread, mc, access, packs, world, adapter, request));
            transferred = true; // As with normal singleplayer, the server now owns storage and the resource manager.
            mc.managedBlock(server::isShutdown); // Pump client tasks but never wait for isReady or connect a player.
            server.getRunningThread().join();
            if (server.failure != null) throw new IllegalStateException("Reference native probe failed", server.failure);
            require(server.terrainSha != null && server.beforeStop != null && server.afterStop != null, "Missing native completion");
            return server;
        } finally {
            if (!transferred) {
                try { if (stem != null) stem.close(); } finally { access.close(); }
            }
        }
    }

    /** Same Normal world data path as fixed WorldOpenFlows#createFreshLevel; no call to doWorldLoad. */
    private static WorldStem loadNormal(Minecraft mc, PackRepository packs, ReferenceRequest request) throws Exception {
        var config = new WorldLoader.PackConfig(packs, WorldDataConfiguration.DEFAULT, false, false);
        var init = new WorldLoader.InitConfig(config, Commands.CommandSelection.INTEGRATED, LevelBasedPermissionSet.GAMEMASTER);
        var settings = new LevelSettings(request.saveId(), GameType.SURVIVAL,
                new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT);
        var options = new WorldOptions(request.lane().seed, true, false);
        var future = WorldLoader.load(init, context -> {
            var dimensions = WorldPresets.createNormalWorldDimensions(context.datapackWorldRegistries());
            var baked = dimensions.bake(context.datapackDimensions().lookupOrThrow(Registries.LEVEL_STEM));
            return new WorldLoader.DataLoadOutput<>(new LevelDataAndDimensions.WorldDataAndGenSettings(
                    new PrimaryLevelData(settings, baked.specialWorldProperty(), baked.lifecycle()), new WorldGenSettings(options, dimensions)),
                    baked.dimensionsRegistryAccess());
        }, WorldStem::new, Util.backgroundExecutor(), mc);
        mc.managedBlock(future::isDone);
        return future.get();
    }

    private static final class ProbeServer extends IntegratedServer {
        private final LevelStorageAccess storage;
        private final WorldStem world;
        private final ReferenceSurvey reader;
        private final ReferenceRequest request;
        private ServerLevel loadEvent;
        private boolean creating;
        private Throwable failure;
        private String terrainSha;
        private ReferenceSurvey.Boundary beforeStop, afterStop;

        ProbeServer(Thread thread, Minecraft mc, LevelStorageAccess storage, PackRepository packs, WorldStem world,
                    ReferenceSurvey reader, ReferenceRequest request) {
            super(thread, mc, storage, packs, world, Optional.empty(), mc.services(), NO_PROGRESS);
            this.storage = storage;
            this.world = world;
            this.reader = reader;
            this.request = request;
        }

        @Override protected boolean initServer() { throw new IllegalStateException("The probe must never use the normal run loop"); }

        // MinecraftServer.spin dispatches directly to this override. Neither loadLevel nor runServer of the base class runs.
        @Override protected void runServer() {
            boolean neoStarted = false;
            try {
                PreInitFence.check();
                setUsesAuthentication(true);
                initializeKeyPair();
                neoStarted = true; // Pair even a partial AboutToStart with stopped/config teardown.
                ServerLifecycleHooks.handleServerAboutToStart(this);
                getWorldData().setModdedInfo(getServerModName(), getModdedStatus().shouldReportAsModified());
                creating = true;
                super.createLevels();
                require(terrainSha != null && loadEvent == overworld() && !isReady(), "Missing or misordered native checkpoint");
                var levels = getAllLevels().iterator();
                require(levels.hasNext() && levels.next() == loadEvent && !levels.hasNext(), "Vanilla creation continued past the cut");
                beforeStop = ReferenceSurvey.boundary(loadEvent);
            } catch (Throwable error) {
                fail(error);
            } finally {
                creating = false;
                try { super.halt(false); } catch (Throwable error) { fail(error); }
                try {
                    stopServer();
                } catch (Throwable error) {
                    fail(error);
                    // A failed stop (for example, forbidden drain tick) cannot publish a receipt. Release the input lock/resources.
                    try { world.close(); } catch (Throwable close) { fail(close); }
                    try { storage.close(); } catch (Throwable close) { fail(close); }
                } finally {
                    if (neoStarted) {
                        try { ServerLifecycleHooks.handleServerStopped(this); } catch (Throwable error) { fail(error); }
                    }
                }
                if (beforeStop != null && failure == null) {
                    try { afterStop = ReferenceSurvey.boundary(loadEvent); } catch (Throwable error) { fail(error); }
                }
            }
        }

        private void noteLoad(ServerLevel level) {
            require(creating && isSameThread() && loadEvent == null && level == overworld()
                    && level.dimension().equals(Level.OVERWORLD), "Unexpected native level load");
            loadEvent = level;
        }

        private void capture() {
            require(creating && isSameThread() && loadEvent != null && loadEvent == overworld() && terrainSha == null,
                    "No single native Overworld Load at the checkpoint");
            PreInitFence.check();
            mark("CHECKPOINT", request, ProcessHandle.current().pid(), request.sha());
            try {
                terrainSha = reader.capture(loadEvent);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }

        private void fail(Throwable error) {
            if (failure == null) failure = error;
            else if (failure != error) failure.addSuppressed(error);
        }
    }

    private static final LevelLoadListener NO_PROGRESS = new LevelLoadListener() {
        @Override public void start(Stage stage, int chunks) { PreInitFence.deny("level_load_start:" + stage); }
        @Override public void update(Stage stage, int current, int total) { PreInitFence.deny("level_load_update:" + stage); }
        @Override public void finish(Stage stage) { PreInitFence.deny("level_load_finish:" + stage); }
        @Override public void updateFocus(ResourceKey<Level> dimension, ChunkPos pos) { PreInitFence.deny("level_load_focus"); }
    };

    private static Map<String, String> loadedVersions() {
        var values = new TreeMap<String, String>();
        for (var mod : ModList.get().getMods()) {
            require(values.put(mod.getModId(), mod.getVersion().toString()) == null, "Duplicate loaded mod ID");
        }
        return values;
    }

    private static String source(Class<?> type) { return type.getProtectionDomain().getCodeSource().getLocation().toExternalForm(); }

    private static String seal(Path path, Object object) throws IOException {
        byte[] raw = SurveyLane.canonical(object);
        writeNew(path, raw);
        return SurveyLane.sha256(raw);
    }

    private static void mark(String phase, ReferenceRequest request, long pid, String sha) {
        System.out.println("RB_R89_REFERENCE_" + phase + " pid=" + pid + " lane=" + request.lane().id + " run=" + request.run() + " sha256=" + sha);
        System.out.flush();
    }
}
