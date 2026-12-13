package com.teamresourceful.resourcefulbees.network;

import com.teamresourceful.resourcefulbees.apiary.ContainerApiary;
import com.teamresourceful.resourcefulbees.beecon.ContainerBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon.Setting;
import com.teamresourceful.resourcefulbees.data.WorldResourceView;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.Vec3d;
import java.util.UUID;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

public final class PortNetwork {
    private static final SimpleNetworkWrapper CHANNEL = NetworkRegistry.INSTANCE.newSimpleChannel(ResourcefulBees.MOD_ID);

    private PortNetwork() {}

    public static void register() {
        CHANNEL.registerMessage(SmokeHandler.class, Smoke.class, 0, Side.CLIENT);
        CHANNEL.registerMessage(ApiaryToggleHandler.class, ApiaryToggle.class, 1, Side.SERVER);
        CHANNEL.registerMessage(BeeconSettingHandler.class, BeeconSetting.class, 2, Side.SERVER);
        CHANNEL.registerMessage(TeleportTrailHandler.class, TeleportTrail.class, 3, Side.CLIENT);
        CHANNEL.registerMessage(DiscoveryViewHandler.class, DiscoveryView.class, 4, Side.CLIENT);
        CHANNEL.registerMessage(ResourceViewHandler.class, ResourceView.class, 5, Side.CLIENT);
        CHANNEL.registerMessage(HoneyContactHandler.class, HoneyContact.class, 6, Side.CLIENT);
    }

    public static void honeyContact(Entity entity, boolean landing) {
        if (!(entity.world instanceof WorldServer)) return;
        WorldServer world = (WorldServer) entity.world;
        // Match an entity status event: tracking clients plus the player itself, not a fixed radius.
        world.getEntityTracker().sendToTrackingAndSelf(entity,
                CHANNEL.getPacketFrom(new HoneyContact(entity.getEntityId(), landing)));
    }

    public static final class HoneyContact implements IMessage {
        private int entityId;
        private boolean landing;
        public HoneyContact() {}
        private HoneyContact(int entityId, boolean landing) {
            this.entityId = entityId;
            this.landing = landing;
        }
        @Override public void fromBytes(ByteBuf buf) {
            entityId = buf.readInt();
            landing = buf.readBoolean();
        }
        @Override public void toBytes(ByteBuf buf) { buf.writeInt(entityId).writeBoolean(landing); }
    }

    public static final class HoneyContactHandler implements IMessageHandler<HoneyContact, IMessage> {
        @Override public IMessage onMessage(HoneyContact message, MessageContext context) {
            ResourcefulBees.proxy.receiveHoneyContact(context.netHandler, message.entityId, message.landing);
            return null;
        }
    }

    public static void syncDiscoveries(EntityPlayerMP player, NBTTagCompound snapshot) {
        CHANNEL.sendTo(new DiscoveryView(snapshot), player);
    }

    public static final class DiscoveryView implements IMessage {
        private NBTTagCompound snapshot;
        public DiscoveryView() {}
        private DiscoveryView(NBTTagCompound snapshot) { this.snapshot = snapshot; }
        @Override public void fromBytes(ByteBuf buf) { snapshot = ByteBufUtils.readTag(buf); }
        @Override public void toBytes(ByteBuf buf) { ByteBufUtils.writeTag(buf, snapshot); }
    }

    public static final class DiscoveryViewHandler implements IMessageHandler<DiscoveryView, IMessage> {
        @Override public IMessage onMessage(DiscoveryView message, MessageContext context) {
            if (message.snapshot != null) ResourcefulBees.proxy.receiveDiscoveries(message.snapshot);
            return null;
        }
    }

    public static void smoker(WorldServer world, double x, double y, double z) {
        CHANNEL.sendToAllAround(new Smoke(x, y, z), new NetworkRegistry.TargetPoint(world.provider.getDimension(), x, y, z, 32.0D));
    }

    public static void teleportTrail(Entity entity, Vec3d origin) {
        CHANNEL.sendToAllAround(new TeleportTrail(origin, entity.getPositionVector(), entity.width, entity.height),
                new NetworkRegistry.TargetPoint(entity.dimension, entity.posX, entity.posY, entity.posZ, 64D));
    }

    public static final class TeleportTrail implements IMessage {
        private Vec3d from, to;
        private float width, height;
        public TeleportTrail() {}
        private TeleportTrail(Vec3d from, Vec3d to, float width, float height) {
            this.from = from; this.to = to; this.width = width; this.height = height;
        }
        @Override public void fromBytes(ByteBuf buf) {
            from = new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble());
            to = new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble());
            width = buf.readFloat();
            height = buf.readFloat();
        }
        @Override public void toBytes(ByteBuf buf) {
            buf.writeDouble(from.x).writeDouble(from.y).writeDouble(from.z);
            buf.writeDouble(to.x).writeDouble(to.y).writeDouble(to.z).writeFloat(width).writeFloat(height);
        }
    }

    public static final class TeleportTrailHandler implements IMessageHandler<TeleportTrail, IMessage> {
        @Override public IMessage onMessage(TeleportTrail message, MessageContext context) {
            ResourcefulBees.proxy.teleportParticles(message.from, message.to, message.width, message.height);
            return null;
        }
    }

    public static void toggleApiaryBee(int windowId, UUID bee) { CHANNEL.sendToServer(new ApiaryToggle(windowId, bee)); }

    public static final class ApiaryToggle implements IMessage {
        private int windowId;
        private UUID bee;

        public ApiaryToggle() {}
        private ApiaryToggle(int windowId, UUID bee) { this.windowId = windowId; this.bee = bee; }
        @Override public void fromBytes(ByteBuf buf) { windowId = buf.readInt(); bee = new UUID(buf.readLong(), buf.readLong()); }
        @Override public void toBytes(ByteBuf buf) { buf.writeInt(windowId).writeLong(bee.getMostSignificantBits()).writeLong(bee.getLeastSignificantBits()); }
    }

    public static final class ApiaryToggleHandler implements IMessageHandler<ApiaryToggle, IMessage> {
        @Override public IMessage onMessage(ApiaryToggle message, MessageContext context) {
            EntityPlayerMP player = context.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (player.openContainer instanceof ContainerApiary && player.openContainer.windowId == message.windowId) {
                    ((ContainerApiary) player.openContainer).toggle(player, message.bee);
                }
            });
            return null;
        }
    }

    public static void configureBeecon(int window, Setting setting, int value, float cost) {
        CHANNEL.sendToServer(new BeeconSetting(window, setting.ordinal(), value, cost));
    }

    public static final class BeeconSetting implements IMessage {
        private int windowId, option, value;
        private float cost;
        public BeeconSetting() {}
        private BeeconSetting(int windowId, int option, int value, float cost) {
            this.windowId = windowId;
            this.option = option;
            this.value = value;
            this.cost = cost;
        }
        @Override public void fromBytes(ByteBuf buf) {
            windowId = buf.readInt();
            option = buf.readUnsignedByte();
            value = buf.readInt();
            cost = buf.readFloat();
        }
        @Override public void toBytes(ByteBuf buf) { buf.writeInt(windowId).writeByte(option).writeInt(value).writeFloat(cost); }
    }

    public static final class BeeconSettingHandler implements IMessageHandler<BeeconSetting, IMessage> {
        @Override public IMessage onMessage(BeeconSetting message, MessageContext context) {
            if (message.option >= Setting.values().length) return null;
            EntityPlayerMP player = context.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (player.openContainer instanceof ContainerBeecon && player.openContainer.windowId == message.windowId) {
                    ((ContainerBeecon) player.openContainer).change(player, Setting.values()[message.option], message.value, message.cost);
                }
            });
            return null;
        }
    }

    public static void worldResources(EntityPlayerMP player, byte[] snapshot) {
        CHANNEL.sendTo(new ResourceView(snapshot), player);
    }

    public static final class ResourceView implements IMessage {
        private byte[] bytes;

        public ResourceView() {}
        private ResourceView(byte[] bytes) { this.bytes = bytes; }

        @Override public void fromBytes(ByteBuf buffer) {
            int length = buffer.readableBytes();
            if (length <= 0 || length > WorldResourceView.MAX_PACKET_BYTES) {
                throw new IllegalArgumentException("Invalid Resourceful Bees world resource packet length " + length);
            }
            bytes = new byte[length];
            buffer.readBytes(bytes);
        }
        @Override public void toBytes(ByteBuf buffer) { buffer.writeBytes(bytes); }
    }

    public static final class ResourceViewHandler implements IMessageHandler<ResourceView, IMessage> {
        @Override public IMessage onMessage(ResourceView message, MessageContext context) {
            ResourcefulBees.proxy.receiveWorldResources(context.netHandler, message.bytes);
            return null;
        }
    }

    public static final class Smoke implements IMessage {
        private double x, y, z;

        public Smoke() {}

        private Smoke(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            x = buf.readDouble();
            y = buf.readDouble();
            z = buf.readDouble();
        }

        @Override
        public void toBytes(ByteBuf buf) { buf.writeDouble(x).writeDouble(y).writeDouble(z); }
    }

    public static final class SmokeHandler implements IMessageHandler<Smoke, IMessage> {
        @Override
        public IMessage onMessage(Smoke message, MessageContext context) {
            ResourcefulBees.proxy.smokerParticles(message.x, message.y, message.z);
            return null;
        }
    }
}
