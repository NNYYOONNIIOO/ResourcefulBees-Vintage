package com.teamresourceful.resourcefulbees.locator;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.worldgen.LocatorHabitats;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class BeeLocatorNetwork {
    static final String NAME = "rb_bee_locator";
    private static final class Channel {
        static final SimpleNetworkWrapper INSTANCE = NetworkRegistry.INSTANCE.newSimpleChannel(NAME);
    }
    private static final int MAX_CANDIDATES = 128, MAX_ID = 255;

    private BeeLocatorNetwork() {}

    public static void register() {
        Channel.INSTANCE.registerMessage(OpenHandler.class, Open.class, 0, Side.CLIENT);
        Channel.INSTANCE.registerMessage(RequestHandler.class, Request.class, 1, Side.SERVER);
        Channel.INSTANCE.registerMessage(StatusHandler.class, Status.class, 2, Side.CLIENT);
    }

    static void open(EntityPlayerMP player, int slot) {
        if (!BeeLocatorSearch.connected(player) || BeeLocatorItem.inSlot(player, slot).isEmpty()) return;
        List<ResourceLocation> candidates = LocatorHabitats.candidates(player.getServerWorld());
        Channel.INSTANCE.sendTo(new Open(player.dimension, slot, candidates), player);
    }

    static void status(EntityPlayerMP player, int slot, boolean active) {
        // Unlike the finished result, the searching indicator never becomes part of the stack's saved NBT.
        Channel.INSTANCE.sendTo(new Status(slot, active), player);
    }

    public static void request(int slot, ResourceLocation bee) {
        Channel.INSTANCE.sendToServer(new Request(slot, bee));
    }

    public static final class Open implements IMessage {
        int dimension, slot;
        @Nullable List<ResourceLocation> candidates;
        public Open() {}
        Open(int dimension, int slot, List<ResourceLocation> candidates) {
            this.dimension = dimension;
            this.slot = slot;
            // Preserve the habitat order, without letting unrepresentable IDs consume choice slots.
            List<ResourceLocation> offered = new ArrayList<>(Math.min(candidates.size(), MAX_CANDIDATES));
            for (ResourceLocation id : candidates) {
                if (id == null || !isWireId(id.toString())) continue;
                offered.add(id);
                if (offered.size() == MAX_CANDIDATES) break;
            }
            this.candidates = Collections.unmodifiableList(offered);
        }
        @Override public void toBytes(ByteBuf buf) {
            if (candidates == null || candidates.size() > MAX_CANDIDATES) throw new IllegalStateException("Invalid Bee Locator choices");
            buf.writeInt(dimension).writeByte(slot).writeByte(candidates.size());
            for (ResourceLocation id : candidates) writeId(buf, id);
        }
        @Override public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() < 6) return;
            dimension = buf.readInt();
            slot = buf.readUnsignedByte();
            int count = buf.readUnsignedByte();
            if (count > MAX_CANDIDATES) return;
            List<ResourceLocation> data = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                ResourceLocation id = readId(buf);
                if (id == null) return;
                data.add(id);
            }
            if (!buf.isReadable()) candidates = Collections.unmodifiableList(data);
        }
    }

    public static final class Request implements IMessage {
        int slot;
        @Nullable ResourceLocation bee;
        public Request() {}
        Request(int slot, ResourceLocation bee) { this.slot = slot; this.bee = bee; }
        @Override public void toBytes(ByteBuf buf) {
            buf.writeByte(slot);
            if (bee == null) throw new IllegalStateException("Missing Bee Locator choice");
            writeId(buf, bee);
        }
        @Override public void fromBytes(ByteBuf buf) {
            if (!buf.isReadable()) return;
            slot = buf.readUnsignedByte();
            ResourceLocation value = readId(buf);
            if (!buf.isReadable()) bee = value;
        }
    }

    public static final class Status implements IMessage {
        int slot = -1;
        boolean active;
        public Status() {}
        Status(int slot, boolean active) { this.slot = slot; this.active = active; }
        @Override public void toBytes(ByteBuf buf) { buf.writeByte(slot).writeBoolean(active); }
        @Override public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() != 2) return;
            int index = buf.readUnsignedByte(), value = buf.readUnsignedByte();
            if (value > 1) return;
            slot = index;
            active = value == 1;
        }
    }

    public static final class OpenHandler implements IMessageHandler<Open, IMessage> {
        @Override public IMessage onMessage(Open msg, MessageContext context) {
            if (msg.candidates != null) ResourcefulBees.proxy.openBeeLocator(msg.dimension, msg.slot, msg.candidates);
            return null;
        }
    }

    public static final class RequestHandler implements IMessageHandler<Request, IMessage> {
        @Override public IMessage onMessage(Request msg, MessageContext context) {
            if (msg.bee != null) {
                EntityPlayerMP player = context.getServerHandler().player;
                player.getServerWorld().addScheduledTask(() -> BeeLocatorSearch.start(player, msg.slot, msg.bee));
            }
            return null;
        }
    }

    public static final class StatusHandler implements IMessageHandler<Status, IMessage> {
        @Override public IMessage onMessage(Status msg, MessageContext context) {
            if (msg.slot >= 0) ResourcefulBees.proxy.receiveLocatorStatus(msg.slot, msg.active);
            return null;
        }
    }

    private static boolean isWireId(String value) {
        // The canonical ID grammar is ASCII-only, so accepted characters encode to one byte.
        return value.length() <= MAX_ID && LocatorBinding.id(value) != null;
    }

    private static void writeId(ByteBuf buf, ResourceLocation id) {
        String value = id.toString();
        if (!isWireId(value)) throw new IllegalArgumentException("Invalid bee ID: " + id);
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        buf.writeByte(bytes.length).writeBytes(bytes);
    }

    @Nullable private static ResourceLocation readId(ByteBuf buf) {
        if (!buf.isReadable()) return null;
        int size = buf.readUnsignedByte();
        if (size < 3 || buf.readableBytes() < size) return null;
        String value = buf.toString(buf.readerIndex(), size, StandardCharsets.US_ASCII);
        buf.skipBytes(size);
        return LocatorBinding.id(value);
    }
}
