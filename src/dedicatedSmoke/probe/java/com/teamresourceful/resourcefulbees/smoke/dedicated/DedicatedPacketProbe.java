package com.teamresourceful.resourcefulbees.smoke.dedicated;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Bootstrap;
import net.minecraft.network.EnumConnectionState;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketCustomPayload;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.datafix.DataFixesManager;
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
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;

import java.io.File;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.dedicated.DedicatedSmokeFixture.*;

/** No socket: observe the real login-event subscriber's outbound Forge play payload. */
public final class DedicatedPacketProbe {
    private DedicatedPacketProbe() {}

    public static void main(String[] args) {
        int code = 1;
        try {
            require(!Files.exists(Paths.get("eula.txt")), "Packet probe does not use eula.txt");
            run();
            require(!Files.exists(Paths.get("eula.txt")), "Packet probe must not create eula.txt");
            write(state().resolve(PROBE_RESULT), "PASS");
            FMLLog.log.info("[dedicated smoke] PASS: dedicated-side FML/CommonProxy and login event payload; no socket, full server init or real login");
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[dedicated smoke] packet probe failed", failure);
        }
        FMLCommonHandler.instance().exitJava(code, false);
    }

    private static void run() throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-dedicated-packet-probe");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "packet-usercache.json")));
        field(DedicatedServer.class, server, "settings", new PropertyManager(new File(dir, "packet-server.properties")));
        field(MinecraftServer.class, server, "serverThread", Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        checkFfd();
        checkDedicatedClasses();
        require(fml.handleServerAboutToStart(server), "Forge rejected probe setup");

        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, false, server.getDataFixer());
        install(save.getWorldDirectory().toPath());
        WorldSettings flat = new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(flat, WORLD), 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected probe startup");
        fml.handleServerStarted();
        try {
            checkServer(false);
            checkLoginEvent(server, world);
            checkDedicatedClasses();
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
    }

    private static void checkLoginEvent(DedicatedServer server, WorldServer world) throws Exception {
        NetworkManager net = new NetworkManager(EnumPacketDirection.SERVERBOUND);
        EmbeddedChannel channel = new EmbeddedChannel(net);
        try {
            net.setConnectionState(EnumConnectionState.PLAY);
            NetworkDispatcher dispatcher = NetworkDispatcher.allocAndSet(net, server.getPlayerList());
            channel.pipeline().addBefore(channel.pipeline().context(net).name(), "forge:packet_handler", dispatcher);
            EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0, 1), GUEST),
                    new PlayerInteractionManager(world));
            new NetHandlerPlayServer(server, net, player);
            require(channel.readOutbound() == null, "Unexpected payload before login event");
            // Call Forge's event entry only. Resourceful Bees itself must select the player,
            // encode the snapshot through the real registered channel, and route it to Netty.
            FMLCommonHandler.instance().firePlayerLoggedIn(player);
            channel.runPendingTasks();
            channel.checkException();
            // Client getters are stripped by SideTransformer. Use the real server serializer;
            // reflect only for releasing the packet's now-consumed backing buffer.
            Field payload = SPacketCustomPayload.class.getDeclaredField("data");
            payload.setAccessible(true);
            Set<String> otherChannels = new TreeSet<>();
            int views = 0;
            Object outbound;
            while ((outbound = channel.readOutbound()) != null) {
                require(outbound instanceof SPacketCustomPayload, "Unexpected outbound login payload: " + outbound);
                SPacketCustomPayload packet = (SPacketCustomPayload) outbound;
                PacketBuffer data = new PacketBuffer(Unpooled.buffer());
                try {
                    packet.writePacketData(data);
                    String packetChannel = data.readString(20);
                    if (!ResourcefulBees.MOD_ID.equals(packetChannel)) {
                        // Other installed mods (including FFD) may also subscribe to login.
                        otherChannels.add(packetChannel);
                        continue;
                    }
                    require(data.isReadable(), "Empty Resourceful Bees login payload");
                    int id = data.readUnsignedByte();
                    if (id == 4) continue; // Production Beepedia login packet is outside this fixture.
                    require(id == 5, "Wrong Forge ResourceView discriminator: " + id);
                    int size = data.readableBytes();
                    byte[] wire = new byte[size];
                    data.getBytes(data.readerIndex(), wire);
                    new PortNetwork.ResourceView().fromBytes(data);
                    require(!data.isReadable(), "ResourceView reader left trailing payload");
                    checkPacket(wire, false);
                    FMLLog.log.info("[dedicated smoke] PlayerLoggedInEvent emitted {} bytes on {} discriminator {}: trait, flower tag, 431 mB flow and 5 lapis apiary displays",
                            size, packetChannel, id);
                    views++;
                } finally {
                    data.release();
                    ((PacketBuffer) payload.get(packet)).release();
                }
            }
            require(views == 1, "Expected exactly one server resource view at login, observed " + views
                    + "; other mod channels: " + otherChannels);
            FMLLog.log.info("[dedicated smoke] Ignored unrelated login channels: {}", otherChannels);
        } finally { channel.finishAndReleaseAll(); }
    }

    private static void field(Class<?> type, Object instance, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }
}
