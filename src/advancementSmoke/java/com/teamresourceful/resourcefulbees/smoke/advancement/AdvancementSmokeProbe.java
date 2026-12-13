package com.teamresourceful.resourcefulbees.smoke.advancement;

import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/** The second invocation loads the same world with fresh FML, PlayerList and advancement listeners. */
public final class AdvancementSmokeProbe {
    private static final String WORLD = "rb-advancement-smoke-world";
    private static final long SEED = 9983436L;
    static final BlockPos SPAWN = new BlockPos(8, 65, 8);

    private AdvancementSmokeProbe() {}

    public static void main(String[] args) {
        // Forge selects the saved-registry load path using the thread group, not serverThread.
        new Thread(SidedThreadGroups.SERVER, AdvancementSmokeProbe::runProbe, "Server thread").start();
    }

    private static void runProbe() {
        String phase = System.getProperty("resourcefulbees.advancementSmoke", "");
        int code = 1;
        try {
            require("write".equals(phase) || "read".equals(phase), "Expected write/read phase");
            Side side = FMLCommonHandler.instance().getEffectiveSide();
            require(side == Side.SERVER && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Advancement smoke must use the real Forge SERVER thread group");
            requireNoDedicatedBoot();
            boolean write = "write".equals(phase);
            JsonObject proof = run(write);
            requireNoDedicatedBoot();
            RuntimeMXBean jvm = ManagementFactory.getRuntimeMXBean();
            proof.addProperty("phase", phase);
            proof.addProperty("effective_side", side.name());
            proof.addProperty("jvm", jvm.getName());
            proof.addProperty("jvm_started_ms", jvm.getStartTime());
            Files.write(Paths.get("advancement-" + phase + ".json"), (proof + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
            FMLLog.log.info("[advancement smoke] {} complete", phase);
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[advancement smoke] " + phase + " failed", failure);
        }
        FMLCommonHandler.instance().exitJava(code, false);
    }

    private static JsonObject run(boolean write) throws Exception {
        Path level = Paths.get(WORLD, "level.dat");
        require(write ? !Files.exists(Paths.get(WORLD)) : Files.isRegularFile(level), "Wrong saved-world phase");
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, WORLD);
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "advancement-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "advancement-probe.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        checkSource("resourcefulbees", "resourcefulbees-port.jar", null);
        checkSource("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
        require(fml.handleServerAboutToStart(server), "Forge rejected advancement world setup");

        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, true, server.getDataFixer());
        WorldSettings flat = new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldInfo info = write ? new WorldInfo(flat, WORLD) : save.loadWorldInfo();
        require(info != null && WORLD.equals(info.getWorldName()) && info.getSeed() == SEED
                && info.getGameType() == GameType.SURVIVAL && info.getTerrainType() == WorldType.FLAT, "Wrong fixture world");
        WorldServer world = (WorldServer) new WorldServer(server, save, info, 0, new Profiler()).init();
        server.getPlayerList().setPlayerManager(server.worlds);
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected advancement world start");
        fml.handleServerStarted();
        try {
            if (write) world.setSpawnPoint(SPAWN);
            require(SPAWN.equals(world.getSpawnPoint()), "Unexpected fixture spawn");
            world.getChunkProvider().provideChunk(0, 0);
            JsonObject proof = new AdvancementChecks(server.getAdvancementManager()).exercise(world, write);
            if (write) {
                world.saveAllChunks(true, null);
                require(Files.isRegularFile(level), "Missing saved level.dat");
            }
            return proof;
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
    }

    private static void checkSource(String id, String jar, String version) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().getCanonicalFile().equals(new File("mods", jar).getCanonicalFile()), "Wrong " + id + " input");
    }

    private static void requireNoDedicatedBoot() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                "Probe must not invoke normal dedicated server init or use an EULA");
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
