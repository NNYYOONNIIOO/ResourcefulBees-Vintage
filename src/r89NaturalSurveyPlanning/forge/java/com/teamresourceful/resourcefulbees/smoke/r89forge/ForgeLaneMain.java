package com.teamresourceful.resourcefulbees.smoke.r89forge;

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

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** One-shot LaunchWrapper target. The outer R89 host, not this class, owns the slot and deadline. */
public final class ForgeLaneMain {
    private static final String PORT = "resourcefulbees-port.jar", FFD = "farmers-future-delight-9983436.jar";
    private static final String FORGE_SHA = "bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d";
    private static final String VANILLA_SHA = "fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e";
    private static final String LAUNCH_SHA = "57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f";
    private static final String FFD_SHA = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    // FML may route System.out through Log4j; do not close the underlying process descriptor.
    private static final FileOutputStream STDOUT = new FileOutputStream(FileDescriptor.out);

    public static void main(String[] ignored) {
        new Thread(SidedThreadGroups.SERVER, ForgeLaneMain::scout, "Server thread").start();
    }

    private static void scout() {
        int exit = 1;
        try {
            require("1.8.0_202".equals(System.getProperty("java.version")), "Expected Java 8u202");
            require(Launch.classLoader == ForgeLaneMain.class.getClassLoader()
                            && FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER
                            && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Expected the LaunchWrapper/FML server-side thread");
            Path profile = Paths.get("").toAbsolutePath().normalize();
            LaneFiles.ordinaryDirectory(profile);
            require(Launch.minecraftHome != null && profile.equals(Launch.minecraftHome.toPath().toAbsolutePath().normalize()),
                    "Working profile and LaunchWrapper --gameDir must match");
            String vmName = ManagementFactory.getRuntimeMXBean().getName();
            int split = vmName.indexOf('@');
            require(split > 0, "Cannot identify JVM PID");
            LaneRun lane = new LaneRun(profile, LaneRequest.load(profile), Integer.parseInt(vmName.substring(0, split)));
            exit = lane.execute(ForgeLaneMain::collect, ForgeLaneMain::marker,
                    failure -> FMLLog.log.error("R89 Forge lane rejected during " + lane.phase, failure));
        } catch (Throwable failure) {
            // Do not write a lane receipt until the lane identity and ordinary fresh profile are proven.
            try { marker(LaneRun.MARKER + " ENTRY_REJECTED"); }
            catch (IOException cannotMark) { failure.addSuppressed(cannotMark); }
            FMLLog.log.error("R89 Forge entry rejected", failure);
        } finally {
            // Do not call System.exit: Forge's TerminalTransformer guards direct exits in launched classes.
            FMLCommonHandler.instance().exitJava(exit, false);
        }
    }

    private static void verifyEngine(LaneRun lane) throws Exception {
        Path forge = LaneFiles.codeSource(ForgeVersion.class);
        require("14.23.5.2859".equals(ForgeVersion.getVersion()) && forge.equals(LaneFiles.codeSource(FMLCommonHandler.class)),
                "Unexpected loaded Forge build or split FML source");
        lane.source("forge", LaneFiles.checkJar(forge, FORGE_SHA));
        Path vanilla = LaneFiles.codeSource(MinecraftServer.class);
        for (Class<?> type : Arrays.asList(WorldServer.class, Chunk.class, ChunkProviderServer.class,
                ChunkGeneratorOverworld.class, JsonObject.class, YggdrasilAuthenticationService.class)) {
            require(vanilla.equals(LaneFiles.codeSource(type)), "Unexpected stock server code source: " + type.getName());
        }
        lane.source("vanilla", LaneFiles.checkJar(vanilla, VANILLA_SHA));
        lane.source("launchwrapper", LaneFiles.checkJar(LaneFiles.codeSource(Launch.class), LAUNCH_SHA));
        Path sidecar = LaneFiles.codeSource(ForgeLaneMain.class);
        require(sidecar.equals(lane.profile.resolve(LaneRun.SIDECAR)) && sidecar.equals(LaneFiles.codeSource(ForgeTerrain.class)),
                "Wrong or split staged R89 sidecar");
        lane.source("sidecar", LaneFiles.checkJar(sidecar, lane.request.sidecarSha));
    }

    private static void verifyMods(LaneRun lane, Loader loader) throws Exception {
        List<String> allowed = Arrays.asList("minecraft", "mcp", "FML", "forge", "resourcefulbees", "farmers_future_delight");
        for (ModContainer mod : loader.getActiveModList()) {
            require(allowed.contains(mod.getModId()), "Unexpected active mod: " + mod.getModId());
        }
        ModContainer port = active(loader, "resourcefulbees"), ffd = active(loader, "farmers_future_delight");
        require("1.7.1".equals(ffd.getVersion()), "Expected official FFD 1.7.1");
        Path mods = lane.profile.resolve("mods");
        Path ffdPath = loadedAt(ffd, mods.resolve(FFD));
        require(ffdPath.equals(LaneFiles.codeSource(FFDConfig.class)), "Wrong FFD config class code source");
        lane.source("port", LaneFiles.checkJar(loadedAt(port, mods.resolve(PORT)), lane.request.portSha));
        lane.source("ffd", LaneFiles.checkJar(ffdPath, FFD_SHA));
    }

    private static ModContainer active(Loader loader, String id) {
        ModContainer mod = loader.getIndexedModList().get(id);
        require(mod != null && loader.getActiveModList().contains(mod) && mod.getMod() != null, "Missing active mod instance: " + id);
        return mod;
    }

    private static Path loadedAt(ModContainer mod, Path staged) throws Exception {
        Path loaded = LaneFiles.codeSource(mod.getMod().getClass());
        require(staged.equals(loaded) && staged.equals(mod.getSource().getCanonicalFile().toPath()),
                "Loaded class/container is not the staged JAR: " + mod.getModId());
        return loaded;
    }

    @SuppressWarnings("deprecation") // Keep the 2859/R85-compatible private-field bridge (MCP and SRG names).
    private static void collect(LaneRun lane) throws Exception {
        verifyEngine(lane);
        // Defense in depth before the native FML bootstrap; the host must pin before even LaunchWrapper.
        LaneFiles.checkJar(lane.profile.resolve("mods").resolve(PORT), lane.request.portSha);
        LaneFiles.checkJar(lane.profile.resolve("mods").resolve(FFD), FFD_SHA);
        lane.phase = LaneRun.Phase.BOOTSTRAP;
        Bootstrap.register();
        Path profile = lane.profile;
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-r89-forge");
        DedicatedServer server = new DedicatedServer(profile.toFile(), DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), profile.resolve(LaneRun.CACHE).toFile())) {
            @Override public boolean init() { throw new AssertionError("No ordinary dedicated server start in the terrain lane"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(profile.resolve(LaneRun.BOOTSTRAP).toFile()), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        Loader loader = Loader.instance();
        try (LaneLifecycle lifecycle = new LaneLifecycle(() -> loader.isInState(LoaderState.SERVER_STARTED),
                () -> loader.isInState(LoaderState.SERVER_STOPPING), fml::handleServerStopping, fml::handleServerStopped)) {
            lane.phase = LaneRun.Phase.MOD_SOURCES;
            verifyMods(lane, loader);
            lane.phase = LaneRun.Phase.ABOUT_TO_START;
            server.setFolderName(lane.request.save);
            require(fml.handleServerAboutToStart(server), "Forge rejected pre-world startup");
            lane.phase = LaneRun.Phase.WORLD_INIT;
            lane.needFreshWorld();
            require(DimensionManager.getWorlds().length == 0, "World present before fresh Overworld init");
            WorldSettings settings = new WorldSettings(lane.request.design.seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
            require(!settings.isBonusChestEnabled() && !settings.areCommandsAllowed(), "Invalid Normal world settings");
            AnvilSaveHandler save = new AnvilSaveHandler(profile.toFile(), lane.request.save, true, server.getDataFixer());
            WorldInfo info = new WorldInfo(settings, lane.request.save);
            info.setDifficulty(EnumDifficulty.NORMAL);
            WorldServer world = new WorldServer(server, save, info, 0, new Profiler());
            try (LaneLifecycle.Cleanup detach = () -> DimensionManager.setWorld(0, null, server);
                 LaneLifecycle.Cleanup flush = world::flush) {
                world.init();
                MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
                try (LaneLifecycle.Cleanup unload = () -> MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world))) {
                    lane.phase = LaneRun.Phase.STARTING;
                    require(fml.handleServerStarting(server), "Forge rejected startup with the Normal Overworld");
                    fml.handleServerStarted();
                    lifecycle.fullyStarted();
                    lane.phase = LaneRun.Phase.BEFORE_READ;
                    lane.begin(boundary(server, world));
                    ForgeTerrain.Capture result = ForgeTerrain.collect(new ForgeTerrain.Request(lane.request.design),
                            world, lane.request.save, (screen, shortlist) -> lane.seal(screen, shortlist, boundary(server, world)));
                    lane.captured(result.exactProjection(), result.readPrefix(), boundary(server, world));
                }
            }
        }
        require(DimensionManager.getWorlds().length == 0 && loader.isInState(LoaderState.AVAILABLE),
                "World or Forge lifecycle did not finish teardown");
    }

    private static LaneRun.Boundary boundary(DedicatedServer server, WorldServer world) {
        WorldServer[] worlds = DimensionManager.getWorlds();
        require(worlds.length == 1 && worlds[0] == world && DimensionManager.getWorld(0) == world
                        && server.isCallingFromMinecraftThread() && FFDConfig.modernVillageGeneration,
                "Native boundary is not the owner thread's single Normal Overworld with FFD modern villages");
        return new LaneRun.Boundary(server.getTickCounter(), world.getWorldTime(), world.getTotalWorldTime(),
                server.getPlayerList().getCurrentPlayerCount(), world.playerEntities.size(), world.getChunkProvider().getLoadedChunkCount());
    }

    private static void marker(String line) throws IOException {
        STDOUT.write((line + "\n").getBytes(StandardCharsets.US_ASCII));
        STDOUT.flush();
    }

    private ForgeLaneMain() {}
}
