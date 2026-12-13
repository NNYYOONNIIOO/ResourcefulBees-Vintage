package com.teamresourceful.resourcefulbees.network;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.logistics.DipperLogistics;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot.Location;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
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
import java.util.UUID;

public final class ColonyNetwork {
    private static final SimpleNetworkWrapper CHANNEL = NetworkRegistry.INSTANCE.newSimpleChannel("rb_colony");
    private static final UUID NO_ID = new UUID(0L, 0L);
    private ColonyNetwork() {}

    public static void register() {
        CHANNEL.registerMessage(ChoiceHandler.class, Choice.class, 0, Side.CLIENT);
        CHANNEL.registerMessage(ConfirmationHandler.class, Confirmation.class, 1, Side.SERVER);
        CHANNEL.registerMessage(ActionHandler.class, ActionRequest.class, 2, Side.SERVER);
        CHANNEL.registerMessage(ViewHandler.class, WindowView.class, 3, Side.CLIENT);
        CHANNEL.registerMessage(ScheduleHandler.class, ScheduleRequest.class, 4, Side.SERVER);
    }

    public static void chooseType(EntityPlayerMP player, EnumHand hand, UUID token, int mask) {
        CHANNEL.sendTo(new Choice(hand, token, mask), player);
    }
    public static void confirmType(EnumHand hand, UUID token, Resource type) {
        CHANNEL.sendToServer(new Confirmation(hand, token, type.ordinal()));
    }

    public static class Selection implements IMessage {
        UUID token;
        int hand, value;
        public Selection() {}
        Selection(EnumHand hand, UUID token, int value) { this.hand = hand.ordinal(); this.token = token; this.value = value; }
        @Override public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() != 18) return;
            hand = buf.readUnsignedByte();
            value = buf.readUnsignedByte();
            token = new UUID(buf.readLong(), buf.readLong());
        }
        @Override public void toBytes(ByteBuf buf) { buf.writeByte(hand).writeByte(value).writeLong(token.getMostSignificantBits()).writeLong(token.getLeastSignificantBits()); }
        boolean valid() { return token != null && hand < EnumHand.values().length; }
    }

    public static final class Choice extends Selection {
        public Choice() {}
        Choice(EnumHand hand, UUID token, int mask) { super(hand, token, mask); }
    }
    public static final class Confirmation extends Selection {
        public Confirmation() {}
        Confirmation(EnumHand hand, UUID token, int type) { super(hand, token, type); }
    }
    public static final class ChoiceHandler implements IMessageHandler<Choice, IMessage> {
        @Override public IMessage onMessage(Choice message, MessageContext context) {
            if (message.valid() && Integer.bitCount(message.value) > 1 && message.value < 1 << Resource.values().length) {
                ResourcefulBees.proxy.showRouteChoice(EnumHand.values()[message.hand], message.token, message.value);
            }
            return null;
        }
    }
    public static final class ConfirmationHandler implements IMessageHandler<Confirmation, IMessage> {
        @Override public IMessage onMessage(Confirmation message, MessageContext context) {
            if (message.valid() && message.value < Resource.values().length) {
                EntityPlayerMP player = context.getServerHandler().player;
                player.getServerWorld().addScheduledTask(() -> DipperLogistics.confirm(player, EnumHand.values()[message.hand], message.token,
                        Resource.values()[message.value]));
            }
            return null;
        }
    }

    public enum Action { TAB, ENABLED, PRIORITY, DELETE, EDIT_SOURCE, EDIT_DESTINATION }

    public static void action(int window, Action action, @Nullable UUID route, int value) {
        CHANNEL.sendToServer(new ActionRequest(window, action, route, value));
    }

    public static void schedule(int window, UUID courier, boolean manual, @Nullable UUID preferred) {
        CHANNEL.sendToServer(new ScheduleRequest(window, courier, manual, preferred));
    }

    public static void syncView(EntityPlayerMP player, int window, TileColonyController controller, List<CourierSnapshot> couriers) {
        List<RouteView> routes = new ArrayList<>();
        for (CourierRoute route : controller.routes().values()) {
            routes.add(new RouteView(route.id, route.resource, route.source, route.destination, route.enabled,
                    controller.isPending(route.id), route.execution == CourierRoute.Execution.COURIER, controller.couriers().isActive(route.id), route.priority));
        }
        int locks = 0;
        for (int slot = 0; slot < TileColonyController.SLOT_COUNT; ++slot) locks |= controller.requiredUpgrades(slot) << (slot * 3);
        CHANNEL.sendTo(new WindowView(window, new View(controller.radius(), controller.maxRoutes(), controller.maxBees(), controller.couriers().storedCount(), locks, routes, couriers)), player);
    }

    public static final class View {
        public final int radius, maxRoutes, maxBees, stored;
        private final int locks;
        public final List<RouteView> routes;
        public final List<CourierSnapshot> couriers;
        public View(int radius, int maxRoutes, int maxBees, int stored, int locks, List<RouteView> routes, List<CourierSnapshot> couriers) {
            this.radius = radius;
            this.maxRoutes = maxRoutes;
            this.maxBees = maxBees;
            this.couriers = Collections.unmodifiableList(new ArrayList<>(couriers));
            this.stored = stored;
            this.locks = locks;
            this.routes = Collections.unmodifiableList(new ArrayList<>(routes));
        }
        public int requiredUpgrades(int slot) { return (locks >>> (slot * 3)) & 7; }
    }

    public static final class RouteView {
        public final UUID id;
        public final Resource resource;
        public final Endpoint source, destination;
        public final boolean enabled, pending, courier, active;
        public final int priority;

        private RouteView(UUID id, Resource resource, Endpoint source, Endpoint destination, boolean enabled, boolean pending, boolean courier, boolean active, int priority) {
            this.id = id;
            this.resource = resource;
            this.source = source;
            this.destination = destination;
            this.enabled = enabled;
            this.pending = pending;
            this.courier = courier;
            this.active = active;
            this.priority = priority;
        }
    }

    public static final class ActionRequest implements IMessage {
        private int window, action = -1, value;
        @Nullable private UUID route;
        public ActionRequest() {}
        private ActionRequest(int window, Action action, @Nullable UUID route, int value) {
            this.window = window; this.action = action.ordinal(); this.route = route; this.value = value;
        }
        @Override public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() != 25) return;
            window = buf.readInt();
            action = buf.readUnsignedByte();
            value = buf.readInt();
            route = new UUID(buf.readLong(), buf.readLong());
        }
        @Override public void toBytes(ByteBuf buf) {
            buf.writeInt(window).writeByte(action).writeInt(value)
                    .writeLong(route == null ? 0 : route.getMostSignificantBits()).writeLong(route == null ? 0 : route.getLeastSignificantBits());
        }
    }

    public static final class ActionHandler implements IMessageHandler<ActionRequest, IMessage> {
        @Override public IMessage onMessage(ActionRequest message, MessageContext context) {
            if (message.action < 0 || message.action >= Action.values().length) return null;
            EntityPlayerMP player = context.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (player.openContainer instanceof ContainerColonyController && player.openContainer.windowId == message.window) {
                    ((ContainerColonyController) player.openContainer).action(player, Action.values()[message.action], message.route, message.value);
                }
            });
            return null;
        }
    }

    public static final class ScheduleRequest implements IMessage {
        private int window;
        @Nullable private UUID courier, preferred;
        private boolean manual;
        public ScheduleRequest() {}
        private ScheduleRequest(int window, UUID courier, boolean manual, @Nullable UUID preferred) {
            this.window = window; this.courier = courier; this.manual = manual; this.preferred = preferred;
        }
        @Override public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() != 37) return;
            window = buf.readInt();
            UUID bee = readId(buf);
            int mode = buf.readUnsignedByte();
            preferred = readId(buf);
            if (mode > 1 || (mode == 0 && preferred != null)) return;
            courier = bee;
            manual = mode == 1;
        }
        @Override public void toBytes(ByteBuf buf) {
            buf.writeInt(window);
            writeId(buf, courier);
            buf.writeBoolean(manual);
            writeId(buf, preferred);
        }
    }

    public static final class ScheduleHandler implements IMessageHandler<ScheduleRequest, IMessage> {
        @Override public IMessage onMessage(ScheduleRequest message, MessageContext context) {
            if (message.courier == null) return null;
            EntityPlayerMP player = context.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (player.openContainer instanceof ContainerColonyController && player.openContainer.windowId == message.window) {
                    ((ContainerColonyController) player.openContainer).schedule(player, message.courier, message.manual, message.preferred);
                }
            });
            return null;
        }
    }

    private static void writeId(ByteBuf buf, @Nullable UUID id) {
        UUID value = id == null ? NO_ID : id;
        buf.writeLong(value.getMostSignificantBits()).writeLong(value.getLeastSignificantBits());
    }

    @Nullable private static UUID readId(ByteBuf buf) {
        UUID value = new UUID(buf.readLong(), buf.readLong());
        return NO_ID.equals(value) ? null : value;
    }

    public static final class WindowView implements IMessage {
        private static final int ROUTE_BYTES = 45, MAX_ROWS = 16, COURIER_BYTES = 59, MAX_TEXT = 300;
        private int window;
        @Nullable private View view;
        public WindowView() {}
        private WindowView(int window, View view) { this.window = window; this.view = view; }
        @Override public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() < 12) return;
            window = buf.readInt();
            int radius = buf.readUnsignedByte(), maxRoutes = buf.readUnsignedByte(), maxBees = buf.readUnsignedByte(), count = buf.readUnsignedByte();
            int couriers = buf.readUnsignedByte(), stored = buf.readUnsignedByte(), locks = buf.readUnsignedShort();
            if (couriers > MAX_ROWS || stored > couriers) return;
            if (locks > 0x1ff) return;
            for (int slot = 0; slot < TileColonyController.SLOT_COUNT; ++slot) {
                if (((locks >>> (slot * 3)) & 7) > TileColonyController.MAX_UPGRADES) return;
            }
            if (radius > 64 || maxRoutes > MAX_ROWS || maxBees > MAX_ROWS || count > MAX_ROWS || buf.readableBytes() < count * ROUTE_BYTES + couriers * COURIER_BYTES) return;
            List<RouteView> routes = new ArrayList<>(count);
            for (int i = 0; i < count; ++i) {
                UUID id = new UUID(buf.readLong(), buf.readLong());
                int type = buf.readUnsignedByte(), flags = buf.readUnsignedByte(), priority = buf.readUnsignedByte();
                Endpoint source = readEndpoint(buf), dest = readEndpoint(buf);
                if (type >= Resource.values().length || flags > 15 || priority > 100 || source == null || dest == null) return;
                routes.add(new RouteView(id, Resource.values()[type], source, dest, (flags & 1) != 0, (flags & 2) != 0,
                        (flags & 4) != 0, (flags & 8) != 0, priority));
            }
            List<CourierSnapshot> snapshots = new ArrayList<>(couriers);
            for (int i = 0; i < couriers; ++i) {
                if (buf.readableBytes() < COURIER_BYTES) return;
                UUID id = readId(buf), assigned = readId(buf), preferred = readId(buf);
                int location = buf.readUnsignedByte(), state = buf.readUnsignedByte(), flags = buf.readUnsignedByte(), amount = buf.readInt();
                String name = readText(buf), cargo = readText(buf);
                if (id == null || name == null || cargo == null || location >= Location.values().length
                        || state > State.values().length || flags > 1 || amount < -1 || (flags == 0 && preferred != null)) return;
                snapshots.add(new CourierSnapshot(id, name, Location.values()[location], assigned,
                        state == 0 ? null : State.values()[state - 1], cargo, amount, flags == 1, preferred));
            }
            if (buf.isReadable()) return;
            view = new View(radius, maxRoutes, maxBees, stored, locks, routes, snapshots);
        }
        @Override public void toBytes(ByteBuf buf) {
            if (view == null) return;
            buf.writeInt(window).writeByte(view.radius).writeByte(view.maxRoutes).writeByte(view.maxBees).writeByte(view.routes.size())
                    .writeByte(view.couriers.size()).writeByte(view.stored).writeShort(view.locks);
            for (RouteView route : view.routes) {
                buf.writeLong(route.id.getMostSignificantBits()).writeLong(route.id.getLeastSignificantBits()).writeByte(route.resource.ordinal())
                        .writeByte((route.enabled ? 1 : 0) | (route.pending ? 2 : 0) | (route.courier ? 4 : 0) | (route.active ? 8 : 0)).writeByte(route.priority);
                writeEndpoint(buf, route.source);
                writeEndpoint(buf, route.destination);
            }
            for (CourierSnapshot bee : view.couriers) {
                writeId(buf, bee.id);
                writeId(buf, bee.route);
                writeId(buf, bee.preferred);
                buf.writeByte(bee.location.ordinal()).writeByte(bee.state == null ? 0 : bee.state.ordinal() + 1)
                        .writeBoolean(bee.manual).writeInt(bee.cargoAmount);
                writeText(buf, bee.name);
                writeText(buf, bee.cargoName);
            }
        }
        private static void writeText(ByteBuf buf, String text) {
            // At most 3 UTF-8 bytes per UTF-16 code unit; supplementary characters consume two units.
            byte[] encoded = text.substring(0, Math.min(text.length(), MAX_TEXT / 3)).getBytes(StandardCharsets.UTF_8);
            buf.writeShort(encoded.length).writeBytes(encoded);
        }
        @Nullable private static String readText(ByteBuf buf) {
            if (buf.readableBytes() < 2) return null;
            int length = buf.readUnsignedShort();
            if (length > MAX_TEXT || buf.readableBytes() < length) return null;
            byte[] encoded = new byte[length];
            buf.readBytes(encoded);
            return new String(encoded, StandardCharsets.UTF_8);
        }
        private static void writeEndpoint(ByteBuf buf, Endpoint endpoint) {
            buf.writeInt(endpoint.pos.getX()).writeInt(endpoint.pos.getY()).writeInt(endpoint.pos.getZ()).writeByte(endpoint.side.ordinal());
        }
        @Nullable private static Endpoint readEndpoint(ByteBuf buf) {
            BlockPos pos = new BlockPos(buf.readInt(), buf.readInt(), buf.readInt());
            int side = buf.readUnsignedByte();
            return side < EnumFacing.values().length ? new Endpoint(pos, EnumFacing.values()[side]) : null;
        }
    }

    public static final class ViewHandler implements IMessageHandler<WindowView, IMessage> {
        @Override public IMessage onMessage(WindowView message, MessageContext context) {
            if (message.view != null) ResourcefulBees.proxy.syncColonyView(message.window, message.view);
            return null;
        }
    }
}
