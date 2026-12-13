package com.teamresourceful.resourcefulbees.smoke.loosebeespawn;

import com.google.gson.GsonBuilder;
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
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldServerMulti;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Boots only dedicated-side FML and private unticked worlds. Never calls MinecraftServer.main. */
public final class LooseBeeSpawnMain {
    private static final long SEED = 0x4e455354L;
    private static final String WORLD = "loose-bee-spawn-fixture";
    private static final String FLAT = "3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String PORT = "resourcefulbees-port.jar";

    private LooseBeeSpawnMain() {}

    public static void main(String[] args) {
        String mode = System.getProperty("rb.looseBeeSpawn.mode", "");
        String id = System.getProperty("rb.looseBeeSpawn.id", "");
        boolean configured = "candidate".equals(mode) || "baseline".equals(mode) || "fire-placement".equals(mode);
        RuntimeMXBean vm = ManagementFactory.getRuntimeMXBean();
        JsonObject proof = new JsonObject();
        proof.addProperty("mode", mode);
        proof.addProperty("run_id", id);
        proof.addProperty("jvm", vm.getName() + "@" + vm.getStartTime());
        int exit = 1;
        try {
            require(configured && UUID.fromString(id).toString().equals(id), "Use the private release runner");
            require(noServerFiles() && !Files.exists(Paths.get(WORLD)), "Refusing a pre-existing world/profile");
            run(mode, proof);
            require(noServerFiles(), "Normal server startup wrote forbidden files");
            exit = 0;
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[loose bee spawn] " + mode + " failed", failure);
        }
        if (configured) {
            try {
                proof.addProperty("status", exit == 0 ? "PASS" : "FAIL");
                Files.write(Paths.get("loose-bee-spawn.json"),
                        new GsonBuilder().setPrettyPrinting().create().toJson(proof).getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE_NEW);
            } catch (Exception failure) {
                FMLLog.log.error("[loose bee spawn] failed to write fresh evidence", failure);
                exit = 1;
            }
        }
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static void run(String mode, JsonObject proof) throws Exception {
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-loose-bee-spawn");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "loose-bee-spawn-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a real dedicated server"); }
        };
        // Match the established natural-nest headless lifecycle, without saving, ticking or generating terrain.
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "loose-bee-spawn-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(),
                "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        ModContainer rb = Loader.instance().getIndexedModList().get("resourcefulbees");
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Wrong Forge version");
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && FFD.equals(ffd.getSource().getName()), "Wrong loaded FFD");
        require(rb != null && PORT.equals(rb.getSource().getName()), "Wrong loaded release port");
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", ffd.getVersion() + ":9983436");
        proof.addProperty("port", rb.getSource().getName());
        require(fml.handleServerAboutToStart(server), "Forge rejected headless setup");

        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        WorldSettings settings = new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT)
                .setGeneratorOptions(FLAT);
        WorldInfo info = new WorldInfo(settings, WORLD);
        info.getGameRulesInstance().setOrCreateGameRule("doMobSpawning", "false");
        WorldServer over = load((WorldServer) new WorldServer(server, save, info, 0, new Profiler()).init());
        WorldServer nether = load((WorldServer) new WorldServerMulti(server, save, -1, over, new Profiler()).init());
        try {
            require(fml.handleServerStarting(server), "Forge rejected headless start");
            fml.handleServerStarted();
            if ("fire-placement".equals(mode)) {
                LooseBeeSpawnProbe.firePlacement(nether, proof);
            } else {
                LooseBeeSpawnProbe.run(nether, "candidate".equals(mode)).entrySet()
                        .forEach(row -> proof.add(row.getKey(), row.getValue()));
            }
            require(over.getTotalWorldTime() == 0 && nether.getTotalWorldTime() == 0, "Fixture world ticked");
            require(over.loadedEntityList.isEmpty() && nether.loadedEntityList.isEmpty(), "Unexpected fixture entities");
            proof.addProperty("world_time", nether.getTotalWorldTime());
            proof.addProperty("dimension", nether.provider.getDimension());
            proof.addProperty("map_features", nether.getWorldInfo().isMapFeaturesEnabled());
            proof.addProperty("no_entities", true);
        } finally {
            try {
                unload(server, nether);
                unload(server, over);
            } finally {
                fml.handleServerStopping();
                fml.handleServerStopped();
            }
        }
    }

    private static WorldServer load(WorldServer world) {
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        return world;
    }

    private static void unload(MinecraftServer server, WorldServer world) {
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
        world.flush();
        DimensionManager.setWorld(world.provider.getDimension(), null, server);
    }

    private static boolean noServerFiles() {
        return !Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties"));
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
