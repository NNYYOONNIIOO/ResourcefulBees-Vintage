package com.teamresourceful.resourcefulbees.smoke.loosebeebudget;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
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
import xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.io.File;
import java.io.Reader;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Dedicated-side FML, two unticked worlds, no server listener, no world save. */
public final class BudgetMain {
    static final long SEED = 0x4e455354L;
    private static final String WORLD = "loose-bee-budget-fixture";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String PORT = "resourcefulbees-port.jar";

    public static void main(String[] args) {
        String id = System.getProperty("rb.looseBeeBudget.id", "");
        JsonObject proof = new JsonObject();
        proof.addProperty("run_id", id);
        int exit = 1;
        try {
            require(UUID.fromString(id).toString().equals(id) && Files.isRegularFile(Paths.get("budget-matrix.json")),
                    "Use the private runner");
            require(!Files.exists(Paths.get(WORLD)), "Refusing a pre-existing world");
            require(!BudgetTrace.NATIVE_CAP || BudgetTrace.PRODUCTION, "Native cap needs the production iterator hook");
            try (Reader source = Files.newBufferedReader(Paths.get("budget-matrix.json"), StandardCharsets.UTF_8)) {
                run(new Gson().fromJson(source, JsonArray.class), proof);
            }
            String transformed = System.getProperty("rb.looseBeeBudget.transformedInput", "");
            require(transformed.matches("[0-9a-f]{64}"), "Missing post-FFD class instrumentation");
            proof.addProperty("spawner_before_probe_sha256", transformed);
            if (BudgetTrace.NATIVE_CAP) proof.addProperty("mode", "native-cap");
            else if (BudgetTrace.PRODUCTION) proof.addProperty("mode", "production");
            exit = 0;
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[loose bee budget] failed", failure);
        }
        if (!id.isEmpty()) {
            try {
                proof.addProperty("status", exit == 0 ? "OBSERVED" : "FAIL");
                Files.write(Paths.get("loose-bee-budget.json"),
                        new GsonBuilder().setPrettyPrinting().create().toJson(proof).getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE_NEW);
            } catch (Exception failure) {
                FMLLog.log.error("[loose bee budget] failed to write fresh evidence", failure);
                exit = 1;
            }
        }
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static void run(JsonArray matrix, JsonObject proof) throws Exception {
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-loose-bee-budget");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "budget-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a real dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "budget-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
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
        proof.addProperty("seed", SEED);
        require(fml.handleServerAboutToStart(server), "Forge rejected headless setup");

        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        // Adventure disables the synthetic MP constructor's spawn fuzz; it is not a spectator.
        WorldSettings settings = new WorldSettings(SEED, GameType.ADVENTURE, false, false, WorldType.FLAT)
                .setGeneratorOptions("3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;");
        WorldInfo info = new WorldInfo(settings, WORLD);
        info.getGameRulesInstance().setOrCreateGameRule("doMobSpawning", "false");
        WorldServer over = load((WorldServer) new WorldServer(server, save, info, 0, new Profiler()).init());
        WorldServer nether = load((WorldServer) new WorldServerMulti(server, save, -1, over, new Profiler()).init());
        try {
            require(fml.handleServerStarting(server), "Forge rejected headless start");
            fml.handleServerStarted();
            require(NetherGeneration.source(nether) != null && nether.getChunkProvider().chunkGenerator instanceof ChunkGeneratorNether,
                    "Not FFD's modern Nether generator and biome source");
            proof.addProperty("nether_generator", nether.getChunkProvider().chunkGenerator.getClass().getName());
            proof.addProperty("map_features", nether.getWorldInfo().isMapFeaturesEnabled());
            new BudgetFixture().run(over, nether, matrix, proof);
            require(over.loadedEntityList.isEmpty() && nether.loadedEntityList.isEmpty(), "Fixture entities not removed");
            require(over.getTotalWorldTime() == 0 && nether.getTotalWorldTime() == 0, "Fixture world ticked");
            proof.addProperty("world_time", nether.getTotalWorldTime());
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

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
