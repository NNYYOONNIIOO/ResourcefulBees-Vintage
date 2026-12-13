package com.teamresourceful.resourcefulbees.smoke.beekeepersave;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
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
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/** Two invocations; the reader uses the writer's world and never saves it. */
public final class BeekeeperSaveProbe {
    private static final String WORLD = "beekeeper-anvil-world";
    private static final long SEED = 0L;
    private static final String FLAT = "3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;village";
    private static final Path EXPECTED = Paths.get("beekeeper-save-expected.nbt");
    private static final String FFD_JAR = "farmers-future-delight-9983436.jar";
    private static final String FORGE = "14.23.5.2859";

    private BeekeeperSaveProbe() {}

    public static void main(String[] args) {
        // Forge's effective side comes from the thread group, not MinecraftServer.serverThread.
        // SaveFormatOld otherwise silently skips FML's saved registry injection on LaunchWrapper's main.
        new Thread(SidedThreadGroups.SERVER, BeekeeperSaveProbe::runProbe, "Server thread").start();
    }

    private static void runProbe() {
        String phase = System.getProperty("rb.beekeeperSave.phase", "");
        String runId = System.getProperty("rb.beekeeperSave.id", "");
        boolean queenBanner = Boolean.getBoolean("rb.beekeeperSave.queenBanner");
        boolean workCooldown = Boolean.getBoolean("rb.beekeeperSave.workCooldown");
        int exit = 1;
        try {
            require("1.8".equals(System.getProperty("java.specification.version")), "Expected Java 8");
            require(FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER, "No logical server thread group");
            require("write".equals(phase) || "read".equals(phase), "Expected write/read phase");
            require(!queenBanner || !workCooldown, "Select only one optional save witness");
            require(runId.matches("[0-9a-f]{32}"), "Missing launcher run identity");
            require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                    "Do not use a real server directory");
            RuntimeMXBean runtime = ManagementFactory.getRuntimeMXBean();
            JsonObject proof = new JsonObject();
            proof.addProperty("phase", phase);
            proof.addProperty("run_id", runId);
            proof.addProperty("jvm", runtime.getName());
            proof.addProperty("jvm_started_ms", runtime.getStartTime());
            run("write".equals(phase), queenBanner, workCooldown, runId, proof);
            require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                    "Normal dedicated startup is not allowed");
            Files.write(Paths.get("beekeeper-save-" + phase + ".json"),
                    (new Gson().toJson(proof) + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            FMLLog.log.info("[beekeeper save] completed {} witness in {}", phase, runtime.getName());
            exit = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[beekeeper save] " + phase + " failed", failure);
        }
        // The Anvil I/O thread outlives this main. Success is written only after the world was closed/flushed.
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static void run(boolean write, boolean queenBanner, boolean workCooldown, String runId, JsonObject proof) throws Exception {
        Path level = Paths.get(WORLD, "level.dat");
        require(write ? !Files.exists(Paths.get(WORLD)) && !Files.exists(EXPECTED)
                : Files.isRegularFile(level) && Files.isRegularFile(EXPECTED), "Wrong saved-world phase");
        NBTTagCompound expected;
        if (write) {
            expected = new NBTTagCompound();
            expected.setString("RunId", runId);
            if (queenBanner) expected.setBoolean("QueenBanner", true);
        } else {
            expected = readCompressed(EXPECTED);
            require(runId.equals(expected.getString("RunId")) && queenBanner == expected.getBoolean("QueenBanner")
                    && workCooldown == expected.hasKey("WorkCooldown", 10),
                    "Checkpoint is from another run or mode");
        }

        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-beekeeper-save");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "beekeeper-save-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Cannot start a normal dedicated server"); }
        };
        // Same headless setup as the existing Sculk Anvil witness, including server-thread ownership.
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "beekeeper-save-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(),
                "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        server.setCanSpawnAnimals(true);
        // DedicatedServer.init() would apply spawn-npcs=true. This headless fixture never calls init().
        // Without this flag WorldServer kills INpc entities before their regular update (R7).
        server.setCanSpawnNPCs(true);
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        ModContainer rb = Loader.instance().getIndexedModList().get("resourcefulbees");
        require(FORGE.equals(ForgeVersion.getVersion()), "Wrong Forge version");
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && FFD_JAR.equals(ffd.getSource().getName()),
                "Wrong loaded FFD");
        require(rb != null && "resourcefulbees-port.jar".equals(rb.getSource().getName()), "Wrong loaded port");
        require(fml.handleServerAboutToStart(server), "Forge rejected setup");
        proof.addProperty("forge", FORGE);
        proof.addProperty("ffd", "1.7.1:9983436");
        proof.addProperty("world", WORLD);
        proof.addProperty("world_seed", SEED);

        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, false, server.getDataFixer());
        int startupNestId = workCooldown ? 0 : VillageSaveWitness.nestBlockId();
        WorldInfo info = write ? new WorldInfo(new WorldSettings(SEED, GameType.SURVIVAL, true, false, WorldType.FLAT)
                .setGeneratorOptions(FLAT), WORLD) : save.loadWorldInfo();
        require(info != null && info.getSeed() == SEED && WORLD.equals(info.getWorldName())
                && info.getTerrainType() == WorldType.FLAT && info.isMapFeaturesEnabled()
                && FLAT.equals(info.getGeneratorOptions()), "Wrong level.dat or fixture settings");
        WorldServer world = (WorldServer) new WorldServer(server, save, info, 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected server start");
        fml.handleServerStarted();
        try {
            require(FFDConfig.modernVillagerSystem && FFDConfig.modernVillageGeneration, "Modern FFD settings are disabled");
            if (write) {
                world.setSpawnPoint(LegacyStationWitness.FLOOR);
                world.setWorldTime(4000L);
                for (String rule : new String[]{"doDaylightCycle", "doWeatherCycle", "doMobSpawning"}) {
                    world.getGameRules().setOrCreateGameRule(rule, "false");
                }
                if (workCooldown) {
                    expected.setTag("WorkCooldown", WorkCooldownWitness.write(world, proof));
                } else {
                    VillageSaveWitness.Generated village = VillageSaveWitness.generate(world, proof);
                    FMLLog.log.info("[beekeeper save] write: natural village placed at {}; exercising old station", village.key());
                    expected.setTag("Legacy", LegacyStationWitness.write(world, proof));
                    FMLLog.log.info("[beekeeper save] write: old chest work and trade observed at tick {}", world.getTotalWorldTime());
                    VillageSaveWitness.ordinarySupportLoss(world, proof);
                    if (queenBanner) QueenBeeBannerWitness.write(world, proof);
                    expected.setTag("Village", village.checkpoint(world, proof));
                }
                expected.setLong("CheckpointTick", world.getTotalWorldTime());
                world.saveAllChunks(true, null);
                world.flush();
                if (workCooldown) {
                    WorkCooldownWitness.checkDiskTicket(world, expected.getCompoundTag("WorkCooldown"));
                } else {
                    VillageSaveWitness.checkSaved(world, expected.getCompoundTag("Village"), startupNestId, proof);
                    LegacyStationWitness.checkDiskTicket(world, expected.getCompoundTag("Legacy"));
                }
                try (OutputStream output = Files.newOutputStream(EXPECTED, StandardOpenOption.CREATE_NEW)) {
                    CompressedStreamTools.writeCompressed(expected, output);
                }
            } else if (workCooldown) {
                require(world.getTotalWorldTime() == expected.getLong("CheckpointTick"), "Wrong saved total time");
                WorkCooldownWitness.reopen(world, expected.getCompoundTag("WorkCooldown"), proof);
            } else {
                require(world.getTotalWorldTime() == expected.getLong("CheckpointTick"), "Wrong saved total time");
                // Both disk observations precede any entity ticking. This file supplies expectations, not input entities.
                VillageSaveWitness.reopen(world, expected.getCompoundTag("Village"), startupNestId, proof);
                FMLLog.log.info("[beekeeper save] read: saved village restored; loading old station before its first tick");
                LegacyStationWitness.reopen(world, expected.getCompoundTag("Legacy"), proof);
                // Constructing the detached harvest player consults spawn chunks. Keep it after the
                // legacy room's cold observation; the separate banner chunk has not loaded yet.
                if (queenBanner) QueenBeeBannerWitness.reopen(world, proof);
            }
            proof.addProperty("checkpoint_tick", expected.getLong("CheckpointTick"));
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
        require(Files.isRegularFile(level), "Missing flushed level.dat");
    }

    static void step(WorldServer world, EntityVillager villager) {
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onPreWorldTick(world);
        world.tick();
        if (villager != null) {
            // With no players, automatic updateEntities() eventually stops. Update the *real* entity through World.
            int before = villager.ticksExisted;
            world.updateEntity(villager);
            if (!villager.isEntityAlive() || villager.ticksExisted != before + 1 || villager.updateBlocked) {
                BlockPos pos = villager.getPosition();
                throw new AssertionError("Native villager tick failed at worldTick=" + world.getTotalWorldTime()
                        + ", uuid=" + villager.getUniqueID() + ", pos=" + pos + ", ticks=" + before + "->" + villager.ticksExisted
                        + ", alive=" + villager.isEntityAlive() + ", spawnNPCs=" + world.getMinecraftServer().getCanSpawnNPCs()
                        + ", addedToChunk=" + villager.addedToChunk + ", loadedRadius32=" + world.isAreaLoaded(pos, 32, true)
                        + ", updateBlocked=" + villager.updateBlocked);
            }
        }
        fml.onPostWorldTick(world);
    }

    static void registerLoadWitness(Object witness) {
        // This code runs after FML's lifecycle callbacks, outside an active mod constructor.
        Loader loader = Loader.instance();
        ModContainer owner = loader.getIndexedModList().get("resourcefulbees");
        require(owner != null, "Cannot register the cold-load witness without the loaded port");
        ModContainer previous = loader.activeModContainer();
        loader.setActiveModContainer(owner);
        try {
            MinecraftForge.EVENT_BUS.register(witness);
        } finally {
            loader.setActiveModContainer(previous);
        }
    }

    static JsonArray position(BlockPos pos) {
        JsonArray xyz = new JsonArray();
        xyz.add(pos.getX());
        xyz.add(pos.getY());
        xyz.add(pos.getZ());
        return xyz;
    }

    static NBTTagCompound readCompressed(Path path) throws Exception {
        try (InputStream input = Files.newInputStream(path)) {
            return CompressedStreamTools.readCompressed(input);
        }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
