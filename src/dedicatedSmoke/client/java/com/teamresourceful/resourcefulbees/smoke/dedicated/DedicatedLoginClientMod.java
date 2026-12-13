package com.teamresourceful.resourcefulbees.smoke.dedicated;

import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.network.NetworkManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.teamresourceful.resourcefulbees.smoke.dedicated.DedicatedSmokeFixture.*;

/** A real game client follows the production login, resource view and disconnect handlers. */
@Mod(modid = "rbdedicated_client_smoke", name = "Resourceful Bees Dedicated Login Smoke (client)", version = "1",
        clientSideOnly = true, acceptableRemoteVersions = "*",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class DedicatedLoginClientMod {
    private long deadline;
    private int port;
    private boolean connecting, leaving;
    private volatile NetworkManager guestConnection;
    private volatile boolean disconnected;

    @Mod.EventHandler public void init(FMLInitializationEvent event) throws IOException {
        checkFfd();
        deadline = System.nanoTime() + TIMEOUT_NANOS;
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (event.getManager() == guestConnection) disconnected = true;
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            String phase = leaving ? "disconnect" : guestConnection == null ? "initial login" : "reload";
            require(System.nanoTime() - deadline < 0, "Timed out waiting for " + phase);
            Path serverResult = state().resolve(SERVER_RESULT);
            if (Files.isRegularFile(serverResult)) throw new IOException("Server finished before the guest: " + read(serverResult));
            require(!client.isIntegratedServerRunning() && BeeTraitRuntime.current(false) == null,
                    "Client unexpectedly has an in-process server");
            if (!connecting) {
                if (!(client.currentScreen instanceof GuiMainMenu)) return;
                checkOfflineGuest(client);
                String[] ready = read(state().resolve(READY)).split("\n", -1);
                require(ready.length == 2 && !ready[1].isEmpty() && !ready[1].equals(jvm()),
                        "Missing or non-independent server JVM identity");
                port = Integer.parseInt(ready[0]);
                require(port > 0 && port <= 65535, "Invalid dedicated loopback port");
                FMLLog.log.info("[dedicated smoke] Guest JVM {} dialing DedicatedServer JVM {} on {}:{}",
                        jvm(), ready[1], HOST, port);
                client.gameSettings.pauseOnLostFocus = false;
                client.gameSettings.renderDistanceChunks = 3;
                connecting = true;
                client.displayGuiScreen(new GuiConnecting(new GuiMainMenu(), client, HOST, port));
                return;
            }
            if (leaving) {
                if (disconnected && !guestConnection.isChannelOpen() && client.world == null
                        && BeeTraitRuntime.current(true) == null) {
                    checkOfflineGuest(client);
                    FMLLog.log.info("[dedicated smoke] PASS: received both snapshots; Forge disconnect restored bundled data");
                    finish(client, "PASS");
                }
                return;
            }
            require(!(client.currentScreen instanceof GuiDisconnected), "Disconnected before dedicated resource sync; see client log");
            if (client.world == null || client.player == null) return;
            if (client.currentScreen instanceof GuiIngameMenu) client.displayGuiScreen(null);
            require(client.getConnection() != null && GUEST.equals(client.player.getName()),
                    "Guest has no play connection or is using the wrong profile");
            NetworkManager net = client.getConnection().getNetworkManager();
            SocketAddress remote = net.getRemoteAddress();
            require(net.isChannelOpen() && !net.isLocalChannel() && remote instanceof InetSocketAddress
                            && ((InetSocketAddress) remote).getAddress().isLoopbackAddress()
                            && ((InetSocketAddress) remote).getPort() == port,
                    "Guest is not connected to the requested loopback port over TCP");
            BeeTraitData data = BeeTraitRuntime.current(true);
            require(guestConnection == null || guestConnection == net, "Guest changed connections during reload");
            if (guestConnection == null && hasPhase(data, false)) {
                NetworkDispatcher fml = NetworkDispatcher.get(net);
                require(fml != null && fml.getConnectionType() == NetworkDispatcher.ConnectionType.MODDED,
                        "Client did not complete the Forge modded handshake");
                checkClient(false);
                guestConnection = net;
                write(state().resolve(LOGIN), "PASS");
                FMLLog.log.info("[dedicated smoke] Applied server-only login trait, flower tag, 431 mB flow and 5 lapis apiary displays");
            } else if (guestConnection != null && hasPhase(data, true)) {
                checkClient(true);
                FMLLog.log.info("[dedicated smoke] Applied replacement trait, flower tag, 723 mB flow and 7 lapis apiary displays");
                leaving = true;
                client.world.sendQuittingDisconnectingPacket();
                client.loadWorld(null);
                client.displayGuiScreen(new GuiMainMenu());
            }
        } catch (Exception failure) {
            FMLLog.log.error("[dedicated smoke] client failed", failure);
            finish(client, "FAIL: " + failure.getMessage());
        }
    }

    private static void checkOfflineGuest(Minecraft client) throws IOException {
        Path gameDir = client.mcDataDir.getCanonicalFile().toPath();
        require(runDir().equals(gameDir) && GUEST.equals(client.getSession().getUsername()),
                "Wrong guest game directory or profile");
        require(Files.notExists(gameDir.resolve("datapacks")) && Files.notExists(pack(gameDir.resolve(WORLD)))
                        && Files.notExists(pack(gameDir.resolve("saves").resolve(WORLD))),
                "World pack is not isolated to the server");
        checkOfflineClient();
    }

    private void finish(Minecraft client, String result) {
        try { write(state().resolve(CLIENT_RESULT), result); }
        catch (IOException invalid) { FMLLog.log.error("[dedicated smoke] could not write client result", invalid); }
        MinecraftForge.EVENT_BUS.unregister(this);
        client.shutdown();
    }
}
