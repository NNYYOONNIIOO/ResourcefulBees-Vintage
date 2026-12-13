package com.teamresourceful.resourcefulbees.smoke.terrainforge;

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
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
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
import java.net.Proxy;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.terrainforge.BlindTerrain.require;

/** Headless Forge entry for one disposable, unticked terrain scout. */
public final class ForgeTerrainScout {
    static final String WORLD = "blind-plains-scout";
    private static final String PORT_JAR = "resourcefulbees-port.jar";
    private static final String FFD_JAR = "farmers-future-delight-9983436.jar";
    private static final String PROPERTY = "rb.forgeTerrain.";
    private static final Path PROTOCOL = Paths.get("blind-terrain.protocol.json");
    private static final Path OUTPUT = Paths.get("blind-terrain.terrain.json");

    public static void main(String[] unused) {
        new Thread(SidedThreadGroups.SERVER, ForgeTerrainScout::scout, "Server thread").start();
    }

    private static void scout() {
        String run = System.getProperty(PROPERTY + "id", "");
        int exit = 1;
        try {
            require(UUID.fromString(run).toString().equals(run), "Use the managed terrain runner");
            require(FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER
                            && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Expected the FML server-side thread");
            requireFresh();
            checkDigest(PROTOCOL, BlindTerrain.PROTOCOL);
            String forge = checkDigest(LocalJar.codeSource(ForgeVersion.class), BlindTerrain.FORGE);
            String probe = checkDigest(LocalJar.codeSource(ForgeTerrainScout.class), System.getProperty(PROPERTY + "probeSha", ""));
            Capture capture = collect(run, forge, probe);
            byte[] raw = (capture.terrain.toString() + "\n").getBytes(StandardCharsets.UTF_8);
            try (FileChannel file = FileChannel.open(OUTPUT, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(raw);
                while (buffer.hasRemaining()) file.write(buffer);
                file.force(true);
            }
            FMLLog.log.info("RB12_BLIND_TERRAIN COMPLETE {} {} {} {}", run,
                    hex(MessageDigest.getInstance("SHA-256").digest(raw)),
                    capture.terrain.getAsJsonArray("candidates").size(), capture.chunks);
            exit = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("RB12_BLIND_TERRAIN FAILED " + run, failure);
        }
        // Forge's TerminalTransformer traps a direct System.exit from a launched class.
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static Capture collect(String run, String forge, String probe) throws Exception {
        Bootstrap.register();
        File here = new File(".");
        // Same FML lifecycle as the headless Plains census. No listen, spawn preparation, or tick loop.
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-forge-terrain");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "blind-terrain-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("No dedicated server loop in a blind terrain scout"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "blind-terrain-bootstrap.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(),
                "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        try {
            require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Expected Forge 2859");
            Set<String> allowed = new HashSet<>(Arrays.asList(
                    "minecraft", "mcp", "FML", "forge", "resourcefulbees", "farmers_future_delight"));
            for (ModContainer mod : Loader.instance().getActiveModList()) {
                require(allowed.contains(mod.getModId()), "Unexpected active mod: " + mod.getModId());
            }
            ModContainer rb = loadedMod("resourcefulbees", PORT_JAR);
            ModContainer ffd = loadedMod("farmers_future_delight", FFD_JAR);
            require("1.7.1".equals(ffd.getVersion()), "Expected official FFD 1.7.1");
            String rbHash = checkDigest(rb.getSource().toPath(), System.getProperty(PROPERTY + "portSha", ""));
            String ffdHash = checkDigest(ffd.getSource().toPath(), BlindTerrain.FFD);
            require(fml.handleServerAboutToStart(server), "Forge rejected pre-world startup");
            requireFresh();
            AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, true, server.getDataFixer());
            WorldSettings settings = new WorldSettings(BlindTerrain.SEED, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
            require(!settings.isBonusChestEnabled() && !settings.areCommandsAllowed(), "Invalid scout world settings");
            WorldServer world = new WorldServer(server, save, new WorldInfo(settings, WORLD), 0, new Profiler());
            try {
                world.init();
                MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
                require(fml.handleServerStarting(server), "Forge rejected startup with the Normal Overworld");
                fml.handleServerStarted();
                checkWorld(world);
                NativeSurface terrain = new NativeSurface(world.getChunkProvider());
                FMLLog.log.info("RB12_BLIND_TERRAIN BEGIN {} {} {} {}", run, BlindTerrain.PROTOCOL, rbHash, probe);
                JsonObject data = BlindTerrain.collect(terrain, rbHash, forge, ffdHash);
                int chunks = terrain.confirmPrePopulation();
                checkWorld(world);
                return new Capture(data, chunks);
            } finally {
                try {
                    MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
                } finally {
                    try {
                        world.flush();
                    } finally {
                        DimensionManager.setWorld(0, null, server);
                    }
                }
            }
        } finally {
            try {
                fml.handleServerStopping();
            } finally {
                fml.handleServerStopped();
            }
        }
    }

    private static void requireFresh() {
        for (Path path : Arrays.asList(Paths.get(WORLD), Paths.get("saves"), Paths.get("server.properties"),
                Paths.get("eula.txt"), OUTPUT)) {
            require(Files.notExists(path, LinkOption.NOFOLLOW_LINKS), "Expected a fresh profile: " + path);
        }
    }

    private static void checkWorld(WorldServer world) {
        WorldInfo info = world.getWorldInfo();
        require(world.getClass() == WorldServer.class && !world.isRemote && world.provider.getDimension() == 0
                        && world.provider.getDimensionType() == DimensionType.OVERWORLD && info.getTerrainType() == WorldType.DEFAULT
                        && world.getChunkProvider().chunkGenerator.getClass() == ChunkGeneratorOverworld.class
                        && info.getSeed() == BlindTerrain.SEED && info.getGeneratorOptions().isEmpty()
                        && info.isMapFeaturesEnabled() && !info.isHardcoreModeEnabled() && !info.areCommandsAllowed()
                        && info.getDifficulty() == EnumDifficulty.NORMAL && info.getGameType() == GameType.SURVIVAL
                        && world.getActualHeight() == BlindTerrain.HEIGHT && world.getHeight() == BlindTerrain.HEIGHT
                        && FFDConfig.modernVillageGeneration, "World is not the fixed Normal Forge/FFD Overworld");
        require(world.playerEntities.isEmpty() && world.getTotalWorldTime() == 0 && world.getWorldTime() == 0,
                "Unexpected players or ticks in the terrain scout");
    }

    private static ModContainer loadedMod(String id, String jar) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && Loader.instance().getActiveModList().contains(mod)
                        && mod.getSource().getCanonicalFile().equals(new File("mods", jar).getCanonicalFile()),
                "Unexpected loaded source for " + id);
        return mod;
    }

    private static String checkDigest(Path path, String expected) throws Exception {
        require(expected.matches("[0-9a-f]{64}") && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS),
                "Missing pin or input file: " + path);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream source = Files.newInputStream(path)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = source.read(buffer)) != -1) sha.update(buffer, 0, n);
        }
        String actual = hex(sha.digest());
        require(expected.equals(actual), "Input digest changed: " + path);
        return actual;
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            text.append(Character.forDigit((value & 0xff) >> 4, 16));
            text.append(Character.forDigit(value & 15, 16));
        }
        return text.toString();
    }

    private static final class Capture {
        final JsonObject terrain;
        final int chunks;

        Capture(JsonObject terrain, int chunks) {
            this.terrain = terrain;
            this.chunks = chunks;
        }
    }

    private ForgeTerrainScout() {}
}
