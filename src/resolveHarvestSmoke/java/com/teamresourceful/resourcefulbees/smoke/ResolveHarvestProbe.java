package com.teamresourceful.resourcefulbees.smoke;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Bootstrap;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerInteractionManager;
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
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.File;
import java.io.IOException;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Run the shared Resolve cases on the actual registered hive in a headless Forge release world. */
public final class ResolveHarvestProbe {
    private static final String WORLD = "resolve-harvest-world";
    private static final BlockPos HIVE = new BlockPos(8, 64, 8);

    private ResolveHarvestProbe() {}

    public static void main(String[] args) {
        int code = 1;
        try {
            requireNoDedicatedBoot();
            run();
            requireNoDedicatedBoot();
            Files.write(Paths.get("resolve-harvest-result.txt"), "PASS\n".getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
            FMLLog.log.info("[resolve harvest] PASS: shears win/miss, scrape/NBT, null and no-effect controls, suppressed drops and RNG");
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[resolve harvest] FAIL", failure);
        }
        FMLCommonHandler.instance().exitJava(code, false);
    }

    private static void run() throws IOException {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, WORLD);
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "resolve-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "resolve-probe.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(),
                "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        checkSource("resourcefulbees", "resourcefulbees-port.jar", null);
        checkSource("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
        require(fml.handleServerAboutToStart(server), "Forge rejected Resolve world setup");

        WorldSettings flat = new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, false, server.getDataFixer());
        WorldServer world = new WorldServer(server, save, new WorldInfo(flat, WORLD), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected Resolve world start");
        fml.handleServerStarted();
        try {
            world.setSpawnPoint(HIVE);
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.getChunkProvider().provideChunk(x, z);
            EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0L, 1L), "RBResolveProbe"),
                    new PlayerInteractionManager(world));
            // Effect add/remove sends packets. A channel-less manager queues them, with no socket or login.
            new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player);
            player.setGameType(GameType.SURVIVAL);
            player.setPosition(HIVE.getX() + 0.5D, HIVE.getY(), HIVE.getZ() + 2.5D);
            ResolveHarvestChecks.verify(world, player, HIVE);
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
    }

    private static void checkSource(String modId, String jar, String version) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(modId);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().getCanonicalFile().equals(new File("mods", jar).getCanonicalFile()), "Wrong " + modId + " input");
    }

    private static void requireNoDedicatedBoot() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                "Probe must not invoke normal server init or use an EULA");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
