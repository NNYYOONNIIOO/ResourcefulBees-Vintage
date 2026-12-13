package com.teamresourceful.resourcefulbees.smoke.nextforge;

import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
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
import net.minecraftforge.fml.common.LoaderState;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.FFDConfig;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static com.teamresourceful.resourcefulbees.smoke.nextforge.NextRequest.require;

/** Forge 2859 headless entry for a single unticked, never-saved Normal Overworld. */
public final class NextForgeScout {
    private static final String PROBE_JAR = "rb-r75-next-forge.jar";
    private static final String PORT_JAR = "resourcefulbees-port.jar";
    private static final String FFD_JAR = "farmers-future-delight-9983436.jar";
    private static final String BOOTSTRAP = "r75-next-bootstrap.properties";
    private static final String PROFILE_CACHE = "r75-next-usercache.json";
    private static final String TERRAIN = "terrain.json";
    private static final String SOURCE = "source.json";
    private static final String VANILLA_SHA = "fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e";
    // FML may route System.out through Log4j. The two markers go to the JVM's actual stdout fd.
    // Keep this wrapper alive and do not close the process standard descriptor.
    private static final FileOutputStream STDOUT = new FileOutputStream(FileDescriptor.out);

    public static void main(String[] unused) {
        new Thread(SidedThreadGroups.SERVER, NextForgeScout::scout, "Server thread").start();
    }

    private static void scout() {
        int exit = 1;
        Diagnostic diagnostic = new Diagnostic();
        try {
            require("1.8.0_202".equals(System.getProperty("java.version")), "Expected Java 8u202");
            require(FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER
                            && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Expected the FML server-side thread");
            Path profile = Paths.get("").toAbsolutePath().normalize();
            ScoutFiles.ordinaryDirectory(profile);
            require(Launch.minecraftHome != null && profile.equals(Launch.minecraftHome.toPath().toAbsolutePath().normalize()),
                    "Working profile and LaunchWrapper --gameDir must match");
            NextRequest request = NextRequest.load(profile);
            int pid = ScoutEvidence.currentPid();
            needFresh(profile, request);
            ScoutFiles.needAbsent(profile.resolve(BOOTSTRAP));
            ScoutFiles.needAbsent(profile.resolve(PROFILE_CACHE));
            diagnostic.phase = "loaded engine sources";
            JsonObject inputs = engineInputs(profile, request);
            Evidence result = collect(profile, request, inputs, pid, diagnostic);
            diagnostic.phase = "publish terrain and source";
            // Leave any partial evidence for the host on failure; never overwrite or emit COMPLETE early.
            ScoutFiles.writeNew(profile.resolve(TERRAIN), result.terrain.raw, ScoutEvidence.TERRAIN_LIMIT);
            ScoutFiles.writeNew(profile.resolve(SOURCE), result.source, ScoutEvidence.SOURCE_LIMIT);
            marker(ScoutEvidence.complete(request, pid, result.terrain, result.source));
            exit = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("R75 next Forge scout failed during " + diagnostic.phase, failure);
        }
        // The Forge TerminalTransformer traps direct System.exit from a launched class.
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static JsonObject engineInputs(Path profile, NextRequest request) throws Exception {
        JsonObject inputs = new JsonObject();
        Path forge = ScoutFiles.codeSource(ForgeVersion.class);
        require("14.23.5.2859".equals(ForgeVersion.getVersion()) && forge.equals(ScoutFiles.codeSource(FMLCommonHandler.class)),
                "Unexpected loaded Forge runtime");
        inputs.addProperty("forge", ScoutFiles.checkJar(forge, NextRequest.FORGE_SHA));
        Path probe = ScoutFiles.codeSource(NextForgeScout.class);
        require(probe.equals(profile.resolve(PROBE_JAR)), "Unexpected loaded probe location");
        inputs.addProperty("probe", ScoutFiles.checkJar(probe, request.probeSha));

        Path vanilla = ScoutFiles.codeSource(MinecraftServer.class);
        require(vanilla.equals(ScoutFiles.codeSource(WorldServer.class)) && vanilla.equals(ScoutFiles.codeSource(Chunk.class))
                        && vanilla.equals(ScoutFiles.codeSource(ChunkProviderServer.class))
                        && vanilla.equals(ScoutFiles.codeSource(ChunkGeneratorOverworld.class)),
                "World, chunk, provider and generator did not load from the stock server JAR");
        // Additional startup check; the frozen source schema does not include a vanilla input field.
        ScoutFiles.checkJar(vanilla, VANILLA_SHA);
        return inputs;
    }

    private static Evidence collect(Path profile, NextRequest request, JsonObject inputs, int pid,
                                    Diagnostic diagnostic) throws Exception {
        diagnostic.phase = "headless bootstrap";
        Bootstrap.register();
        File here = profile.toFile();
        // Preserve the reviewed terrainForge FML lifecycle, without a network/listener, tick loop or spawn preload.
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-r75-next-forge");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), profile.resolve(PROFILE_CACHE).toFile())) {
            @Override public boolean init() { throw new AssertionError("No dedicated server loop in the R75 terrain scout"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(profile.resolve(BOOTSTRAP).toFile()), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        diagnostic.phase = "FML mod loading";
        fml.onServerStart(server);
        fml.onServerStarted();
        Loader loader = Loader.instance();
        try (ScoutLifecycle lifecycle = new ScoutLifecycle(() -> loader.isInState(LoaderState.SERVER_STARTED),
                () -> loader.isInState(LoaderState.SERVER_STOPPING), fml::handleServerStopping, fml::handleServerStopped)) {
            diagnostic.phase = "loaded mod sources";
            verifyMods(loader, profile, request.rbSha, inputs);
            // The stock server sets its save folder before dispatching this event. RB's
            // pre-world data-pack scan uses it even before an AnvilSaveHandler exists.
            server.setFolderName(request.save);
            diagnostic.phase = "FML serverAboutToStart";
            require(fml.handleServerAboutToStart(server), "Forge rejected pre-world startup");
            diagnostic.phase = "fresh Anvil world";
            needFresh(profile, request);
            WorldSettings settings = new WorldSettings(request.seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
            require(!settings.isBonusChestEnabled() && !settings.areCommandsAllowed(), "Invalid scout world settings");
            AnvilSaveHandler save = new AnvilSaveHandler(here, request.save, true, server.getDataFixer());
            WorldInfo info = new WorldInfo(settings, request.save);
            info.setDifficulty(EnumDifficulty.NORMAL);
            WorldServer world = new WorldServer(server, save, info, 0, new Profiler());
            // Try-with-resources keeps the body failure primary and still attempts every independent world cleanup.
            try (ScoutLifecycle.Cleanup detach = () -> DimensionManager.setWorld(0, null, server);
                 ScoutLifecycle.Cleanup flush = world::flush) {
                world.init();
                MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
                try (ScoutLifecycle.Cleanup unload = () -> MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world))) {
                    diagnostic.phase = "FML serverStarting";
                    require(fml.handleServerStarting(server), "Forge rejected startup with the Normal Overworld");
                    diagnostic.phase = "FML serverStarted";
                    fml.handleServerStarted();
                    lifecycle.fullyStarted();
                    diagnostic.phase = "native pre-population boundary";
                    checkWorld(world, request);
                    NativeSurface nativeReader = new NativeSurface(request, world.getChunkProvider());
                    JsonObject before = boundary(server, world, 0);
                    marker(ScoutEvidence.begin(request, pid));
                    diagnostic.phase = "native terrain prefix";
                    ScoutEvidence.Capture capture = ScoutEvidence.read(request, nativeReader);
                    checkWorld(world, request);
                    JsonObject after = boundary(server, world, nativeReader.confirm(capture.candidates));
                    Evidence result = new Evidence(capture, ScoutEvidence.source(request, world.getSeed(),
                            world.getWorldInfo().getWorldName(), inputs, before, after, capture));
                    // Only replace the phase on a successful body; suppressed cleanup errors must not hide its phase.
                    diagnostic.phase = "world and FML teardown";
                    return result;
                }
            }
        }
    }

    private static void verifyMods(Loader loader, Path profile, String rbSha, JsonObject inputs) throws Exception {
        Set<String> allowed = new HashSet<>(Arrays.asList(
                "minecraft", "mcp", "FML", "forge", "resourcefulbees", "farmers_future_delight"));
        for (ModContainer mod : loader.getActiveModList()) {
            require(allowed.contains(mod.getModId()), "Unexpected active mod: " + mod.getModId());
        }
        ModContainer rb = loadedMod(loader, "resourcefulbees");
        ModContainer ffd = loadedMod(loader, "farmers_future_delight");
        String version = ffd.getVersion();
        require("1.7.1".equals(version), "Expected official FFD 1.7.1; active container version is " + version);
        Path rbPath = loadedModPath(rb, profile.resolve("mods").resolve(PORT_JAR));
        Path ffdPath = loadedModPath(ffd, profile.resolve("mods").resolve(FFD_JAR));
        Path configPath = ScoutFiles.codeSource(FFDConfig.class);
        require(ffdPath.equals(configPath), "FFD village config source " + configPath + " != staged FFD " + ffdPath);
        inputs.addProperty("rb", ScoutFiles.checkJar(rbPath, rbSha));
        inputs.addProperty("ffd", ScoutFiles.checkJar(ffdPath, NextRequest.FFD_SHA));
    }

    private static ModContainer loadedMod(Loader loader, String id) {
        ModContainer mod = loader.getIndexedModList().get(id);
        require(mod != null, "Missing indexed mod: " + id);
        require(loader.getActiveModList().contains(mod), "Indexed mod is not active: " + id);
        require(mod.getMod() != null, "Active mod has no instance: " + id);
        return mod;
    }

    private static Path loadedModPath(ModContainer mod, Path staged) throws Exception {
        Path loaded = ScoutFiles.codeSource(mod.getMod().getClass());
        require(staged.equals(loaded), mod.getModId() + " class code source " + loaded + " != staged " + staged);
        Path container = mod.getSource().getCanonicalFile().toPath();
        require(staged.equals(container), mod.getModId() + " FML container source " + container + " != staged " + staged);
        return loaded;
    }

    private static void needFresh(Path profile, NextRequest request) {
        for (String name : Arrays.asList(request.save, "saves", "server.properties", "eula.txt", TERRAIN, SOURCE)) {
            ScoutFiles.needAbsent(profile.resolve(name));
        }
    }

    private static void checkWorld(WorldServer world, NextRequest request) {
        WorldInfo info = world.getWorldInfo();
        require(world.getClass() == WorldServer.class && !world.isRemote && world.provider.getDimension() == 0
                        && world.provider.getDimensionType() == DimensionType.OVERWORLD && info.getTerrainType() == WorldType.DEFAULT
                        && world.getChunkProvider().chunkGenerator.getClass() == ChunkGeneratorOverworld.class
                        && world.getSeed() == request.seed && info.getSeed() == request.seed && request.save.equals(info.getWorldName())
                        && info.getGeneratorOptions().isEmpty() && info.isMapFeaturesEnabled() && !info.isHardcoreModeEnabled()
                        && !info.areCommandsAllowed() && info.getDifficulty() == EnumDifficulty.NORMAL && info.getGameType() == GameType.SURVIVAL
                        && world.getActualHeight() == NextRequest.HEIGHT && world.getHeight() == NextRequest.HEIGHT
                        && FFDConfig.modernVillageGeneration, "Changed fixed Normal Forge/FFD Overworld");
    }

    private static JsonObject boundary(DedicatedServer server, WorldServer world, int expectedChunks) {
        require(server.getPlayerList().getCurrentPlayerCount() == 0, "Unexpected server-side player list");
        return ScoutEvidence.boundary(world.getTotalWorldTime(), world.getWorldTime(), world.playerEntities.size(),
                world.getChunkProvider().getLoadedChunkCount(), expectedChunks);
    }

    private static void marker(String line) throws IOException {
        STDOUT.write((line + "\n").getBytes(StandardCharsets.US_ASCII));
        STDOUT.flush();
    }

    private static final class Diagnostic {
        String phase = "profile and request";
    }

    private static final class Evidence {
        final ScoutEvidence.Capture terrain;
        final byte[] source;
        Evidence(ScoutEvidence.Capture terrain, byte[] source) { this.terrain = terrain; this.source = source; }
    }

    private NextForgeScout() {}
}
