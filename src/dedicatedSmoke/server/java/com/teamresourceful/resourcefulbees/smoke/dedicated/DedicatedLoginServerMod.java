package com.teamresourceful.resourcefulbees.smoke.dedicated;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static com.teamresourceful.resourcefulbees.smoke.dedicated.DedicatedSmokeFixture.*;

/** Lives only on the standard authorized DedicatedServer launch, never on the client classpath. */
@Mod(modid = "rbdedicated_server_smoke", name = "Resourceful Bees Dedicated Login Smoke (server)", version = "1",
        serverSideOnly = true, acceptableRemoteVersions = "*",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class DedicatedLoginServerMod {
    private DedicatedServer server;
    private Path worldDir;
    private long deadline;
    private volatile EntityPlayerMP guest;
    private volatile boolean ready, loggedOut, finished;
    private boolean reloaded;

    @Mod.EventHandler public void aboutToStart(FMLServerAboutToStartEvent event) throws Exception {
        MinecraftServer started = event.getServer();
        require(started.getClass() == DedicatedServer.class && started.isDedicatedServer(), "Not the real DedicatedServer");
        server = (DedicatedServer) started;
        int port = Integer.parseInt(System.getProperty("rb.dedicatedSmoke.port"));
        require(HOST.equals(server.getServerHostname()) && server.getServerPort() == port
                        && !server.isServerInOnlineMode() && !server.getGuiEnabled(),
                "Fixture must be a nogui, offline-mode server on the requested loopback port only");
        Path eula = Paths.get(System.getProperty("rb.dedicatedSmoke.eula"));
        require(eula.equals(runDir().resolve("eula.txt"))
                        && eula.equals(server.getFile("eula.txt").getCanonicalFile().toPath()) && Files.isRegularFile(eula),
                "Wrong authorized EULA path");
        require(WORLD.equals(server.getFolderName()), "Not the dedicated smoke world");
        worldDir = server.getFile(WORLD).getCanonicalFile().toPath();
        require(worldDir.equals(runDir().resolve(WORLD)) && Files.notExists(worldDir),
                "Use a fresh world in the dedicated scratch directory");
        checkFfd();
        install(worldDir); // Before loadAllWorlds and Resourceful Bees' serverStarting event.
        MinecraftForge.EVENT_BUS.register(this);
    }

    @Mod.EventHandler public void started(FMLServerStartedEvent event) throws Exception {
        require(FMLCommonHandler.instance().getMinecraftServerInstance() == server && server.isCallingFromMinecraftThread(),
                "Wrong FML dedicated server instance or thread");
        WorldServer world = server.getWorld(0);
        require(world != null && worldDir.equals(world.getSaveHandler().getWorldDirectory().getCanonicalFile().toPath()),
                "Dedicated overworld not loaded from the fixture save");
        checkServer(false);
        checkDedicatedClasses();
        deadline = System.nanoTime() + TIMEOUT_NANOS;
        ready = true;
        write(state().resolve(READY), server.getServerPort() + "\n" + jvm());
        FMLLog.log.info("[dedicated smoke] DedicatedServer JVM {} ready on {}:{}, world-only data loaded with CommonProxy",
                jvm(), HOST, server.getServerPort());
    }

    @SubscribeEvent public void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!ready || finished || !(event.player instanceof EntityPlayerMP)) return;
        try {
            EntityPlayerMP player = (EntityPlayerMP) event.player;
            require(player.getServer() == server && GUEST.equals(player.getName()) && guest == null,
                    "Unexpected smoke login");
            NetworkManager net = player.connection.netManager;
            SocketAddress remote = net.getRemoteAddress();
            require(net.isChannelOpen() && !net.isLocalChannel() && remote instanceof InetSocketAddress
                            && ((InetSocketAddress) remote).getAddress().isLoopbackAddress(), "Guest is not a remote loopback TCP client");
            NetworkDispatcher fml = NetworkDispatcher.get(net);
            require(fml != null && fml.getConnectionType() == NetworkDispatcher.ConnectionType.MODDED,
                    "Guest did not complete the Forge modded handshake");
            checkDedicatedClasses();
            guest = player;
            FMLLog.log.info("[dedicated smoke] PlayerLoggedInEvent for {} over Forge TCP from {}", GUEST, remote);
        } catch (Exception failure) { fail(failure); }
    }

    @SubscribeEvent public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (ready && !finished && event.player == guest) {
            loggedOut = true;
            FMLLog.log.info("[dedicated smoke] PlayerLoggedOutEvent for the same TCP guest {}", GUEST);
        }
    }

    @SubscribeEvent public void tick(TickEvent.ServerTickEvent event) {
        if (!ready || finished || event.phase != TickEvent.Phase.END) return;
        try {
            String phase = reloaded ? "guest reload/disconnect" : "guest login";
            require(System.nanoTime() - deadline < 0, "Timed out waiting for " + phase);
            Path clientResult = state().resolve(CLIENT_RESULT);
            if (Files.isRegularFile(clientResult)) require(passed(clientResult), "Guest failed: " + read(clientResult));
            if (!reloaded && guest != null && passed(state().resolve(LOGIN))) {
                require(server.getPlayerList().getPlayerByUsername(GUEST) == guest && !loggedOut,
                        "Guest left before reload");
                replace(worldDir);
                require(server.getCommandManager().executeCommand(server, "reload") == 1, "Server console reload failed");
                checkServer(true);
                reloaded = true;
                FMLLog.log.info("[dedicated smoke] Console reload published the new server-only snapshot");
            }
            if (reloaded && loggedOut && server.getPlayerList().getPlayerByUsername(GUEST) == null && passed(clientResult)) {
                checkDedicatedClasses();
                write(state().resolve(SERVER_RESULT), "PASS");
                finished = true;
                FMLLog.log.info("[dedicated smoke] PASS: real DedicatedServer saw Forge TCP login, reload and logout; CommonProxy only");
                server.initiateShutdown();
            }
        } catch (Exception failure) { fail(failure); }
    }

    @Mod.EventHandler public void stopping(FMLServerStoppingEvent event) { MinecraftForge.EVENT_BUS.unregister(this); }

    private void fail(Exception failure) {
        if (finished) return;
        finished = true;
        FMLLog.log.error("[dedicated smoke] server failed", failure);
        try { write(state().resolve(SERVER_RESULT), "FAIL: " + failure.getMessage()); }
        catch (IOException error) { FMLLog.log.error("[dedicated smoke] could not write server result", error); }
        server.initiateShutdown();
    }
}
