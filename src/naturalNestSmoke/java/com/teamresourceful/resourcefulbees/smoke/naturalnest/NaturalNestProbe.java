package com.teamresourceful.resourcefulbees.smoke.naturalnest;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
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
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

/** Private WorldServers, without the normal dedicated startup, network, player, or world ticks. */
public final class NaturalNestProbe {
    private static final String WORLD = "natural-nest-anvil-world";
    private static final String REPLAY = "natural-nest-replay";
    private static final String FLAT = "3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final long CHECKPOINT_TICK = 8921;
    private static final ResourceLocation RANGE_NEST = new ResourceLocation("resourcefulbees", "nest/netherrack/1");

    private NaturalNestProbe() {}

    public static void main(String[] args) {
        // Forge derives the effective side from this group. The LaunchWrapper main thread
        // would skip native saved-registry loading even with MinecraftServer.serverThread set.
        new Thread(SidedThreadGroups.SERVER, NaturalNestProbe::runProbe, "Server thread").start();
    }

    private static void runProbe() {
        String phase = System.getProperty("rb.naturalNest.phase", "");
        String id = System.getProperty("rb.naturalNest.id", "");
        int exit = 1;
        JsonObject proof = new JsonObject();
        proof.addProperty("phase", phase);
        proof.addProperty("run_id", id);
        RuntimeMXBean vm = ManagementFactory.getRuntimeMXBean();
        proof.addProperty("jvm", vm.getName() + "@" + vm.getStartTime());
        try {
            require("write".equals(phase) || "read".equals(phase), "Use private release runner");
            UUID.fromString(id);
            Side side = FMLCommonHandler.instance().getEffectiveSide();
            proof.addProperty("effective_side", side.name());
            require(side == Side.SERVER && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Anvil must use the real Forge SERVER thread group");
            require(noServerFiles(), "Refusing existing normal dedicated world/profile");
            String scope = System.getProperty("rb.naturalNest.scope", "");
            require(scope.isEmpty() || R60NativeNest.SCOPE.equals(scope), "Unknown natural nest scope " + scope);
            if (!scope.isEmpty()) proof.addProperty("scope", scope);
            run("write".equals(phase), proof, scope.isEmpty() ? null : new R60NativeNest(proof));
            require(noServerFiles(), "Normal server startup wrote forbidden files");
            FMLLog.log.info("[natural nest] {} COMPLETE", phase);
            exit = 0;
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[natural nest] " + phase + " failed", failure);
        }
        if ("write".equals(phase) || "read".equals(phase)) {
            try {
                proof.addProperty("status", exit == 0 ? "PASS" : "FAIL");
                Files.write(Paths.get("natural-nest-" + phase + ".json"),
                        new GsonBuilder().setPrettyPrinting().create().toJson(proof).getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE_NEW);
            } catch (Exception failure) {
                FMLLog.log.error("[natural nest] failed to write fresh phase evidence", failure);
                exit = 1;
            }
        }
        // Forge's Anvil executor can outlive the test. Every successful writer has flushed first.
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static void run(boolean write, JsonObject proof, R60NativeNest r60) throws Exception {
        Path level = Paths.get(WORLD, "level.dat");
        require(write ? !Files.exists(level.getParent()) : Files.isRegularFile(level), "Wrong Anvil checkpoint phase");
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-natural-nest");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "natural-nest-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a real dedicated server"); }
        };
        // Use the existing headless Anvil pattern. FFD/Forge must see this as the server thread.
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "natural-nest-fixture.properties")), "settings", "field_71340_o");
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
        require(rb != null && "resourcefulbees-port.jar".equals(rb.getSource().getName()), "Wrong loaded release port");
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", ffd.getVersion() + ":9983436");
        if (r60 != null) r60.bind(rb.getSource(), ffd.getSource(), proof);
        require(fml.handleServerAboutToStart(server), "Forge rejected headless setup");

        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        JsonObject registry = new JsonObject();
        proof.add("nether_range_registry", registry);
        registry.addProperty("block", RANGE_NEST.toString());
        registry.addProperty("before_level_id", rangeBlockId());
        WorldInfo info = write ? fresh(WORLD) : save.loadWorldInfo();
        registry.addProperty("after_level_id", rangeBlockId());
        FMLLog.log.info("[natural nest] {} registry around level.dat {}", write ? "write" : "read", registry);
        require(info != null && WORLD.equals(info.getWorldName()) && info.getSeed() == NestFixtures.SEED
                && info.getTerrainType() == WorldType.FLAT && FLAT.equals(info.getGeneratorOptions())
                && !info.isMapFeaturesEnabled() && info.getWorldTotalTime() == CHECKPOINT_TICK, "Wrong level.dat/settings");
        WorldServer over;
        WorldServer nether;
        WorldServer end;
        if (r60 == null) {
            over = load((WorldServer) new WorldServer(server, save, info, 0, new Profiler()).init());
            nether = load((WorldServer) new WorldServerMulti(server, save, -1, over, new Profiler()).init());
            end = load((WorldServer) new WorldServerMulti(server, save, 1, over, new Profiler()).init());
        } else {
            over = load((WorldServer) new WorldServer(server, save, info, 0, new Profiler()) {
                @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                    return r60.changed(this, pos, state, flags, super.setBlockState(pos, state, flags));
                }
            }.init());
            nether = load((WorldServer) new WorldServerMulti(server, save, -1, over, new Profiler()) {
                @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                    return r60.changed(this, pos, state, flags, super.setBlockState(pos, state, flags));
                }
            }.init());
            end = null;
        }
        require(fml.handleServerStarting(server), "Forge rejected headless start");
        fml.handleServerStarted();

        try {
            try {
                if (r60 == null) {
                    JsonObject observations = new JsonObject();
                    proof.add("fixtures", observations);
                    List<NestFixtures> surface = NestFixtures.overworld();
                    List<NestFixtures> under = NestFixtures.nether(nether, proof);
                    NestFixtures islands = NestFixtures.end();
                    for (NestFixtures fixture : under) observations.add(fixture.name, fixture.exercise(nether, write));
                    for (NestFixtures fixture : surface) observations.add(fixture.name, fixture.exercise(over, write));
                    observations.add(islands.name, islands.exercise(end, write));
                    if (write) SpawnWitness.lightGate(end, islands.spawnCell(), proof);
                    proof.add("spawn_tables", SpawnWitness.tables(over, surface, nether, under.get(1), end, islands));
                } else {
                    if (!write) r60.inspectAnvil(level.getParent(), false); // Before loading any target chunk.
                    r60.exercise(over, nether, write);
                }
                for (WorldServer world : end == null ? new WorldServer[]{nether, over} : new WorldServer[]{nether, end, over}) {
                    SpawnWitness.noLooseBees(world);
                    require(world.getTotalWorldTime() == CHECKPOINT_TICK, "The test world ticked");
                    if (write) world.saveAllChunks(true, null);
                }
                if (write) {
                    over.flush(); // Shared Anvil handler closes/flushed all dimension regions.
                    if (r60 != null) r60.inspectAnvil(level.getParent(), true);
                }
                proof.addProperty("checkpoint_tick", CHECKPOINT_TICK);
                proof.addProperty("disk_only", !write);
                proof.addProperty("no_loose_rb_bees", true);
            } finally {
                if (end != null) unload(server, end);
                unload(server, nether);
                unload(server, over);
            }
            if (!write && r60 == null) {
                // Independent new terrain, not a second call to populate the saved chunk.
                // Retest the unedited lane and the two-occupant/wet lane with the same coordinates/RNG.
                require(!Files.exists(Paths.get(REPLAY)), "Replay directory already exists");
                AnvilSaveHandler other = new AnvilSaveHandler(here, REPLAY, false, server.getDataFixer());
                WorldServer replay = load((WorldServer) new WorldServer(server, other, fresh(REPLAY), 0, new Profiler()).init());
                try {
                    JsonObject rows = new JsonObject();
                    for (NestFixtures fixture : NestFixtures.overworld().subList(0, 2)) {
                        rows.add(fixture.name, fixture.exercise(replay, true));
                    }
                    SpawnWitness.noLooseBees(replay);
                    proof.add("replay", rows);
                } finally {
                    unload(server, replay);
                }
            }
        } finally {
            fml.handleServerStopping();
            fml.handleServerStopped();
        }
        proof.addProperty("world_seed", info.getSeed());
    }

    private static int rangeBlockId() {
        Block block = ForgeRegistries.BLOCKS.getValue(RANGE_NEST);
        require(block != null && RANGE_NEST.equals(block.getRegistryName()), "Missing registry witness " + RANGE_NEST);
        int id = Block.getIdFromBlock(block);
        require(id > 0, "Missing numeric registry ID for " + RANGE_NEST);
        return id;
    }

    private static WorldInfo fresh(String name) {
        WorldSettings settings = new WorldSettings(NestFixtures.SEED, GameType.SURVIVAL, false, false, WorldType.FLAT)
                .setGeneratorOptions(FLAT);
        WorldInfo info = new WorldInfo(settings, name);
        info.setWorldTotalTime(CHECKPOINT_TICK);
        info.getGameRulesInstance().setOrCreateGameRule("doMobSpawning", "false");
        return info;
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

    static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
