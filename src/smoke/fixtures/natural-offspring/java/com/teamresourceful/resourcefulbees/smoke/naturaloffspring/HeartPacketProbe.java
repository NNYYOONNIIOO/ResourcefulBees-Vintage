package com.teamresourceful.resourcefulbees.smoke.naturaloffspring;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.util.concurrent.Future;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketEntityStatus;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;

/** Passive observer of packets going to the scratch world's actual local player. */
final class HeartPacketProbe {
    private static final String NAME = "rb_natural_offspring_hearts";
    private static final Field TARGET = ReflectionHelper.findField(SPacketEntityStatus.class, "entityId", "field_149164_a");
    private final Channel channel;
    private volatile Window active;

    HeartPacketProbe(EntityPlayerMP player) {
        NetworkManager manager = player.connection.netManager;
        channel = manager.channel();
        if (!manager.isLocalChannel() || channel == null || !channel.isOpen()) {
            throw new IllegalStateException("Heart packet probe requires an open integrated-server connection");
        }
        channel.pipeline().addBefore("packet_handler", NAME, new ChannelOutboundHandlerAdapter() {
            @Override public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
                Window current = active;
                if (current != null && message instanceof SPacketEntityStatus && ((SPacketEntityStatus) message).getOpCode() == 18) {
                    int target = TARGET.getInt(message);
                    if (target == current.initiator) current.initiatorHearts++;
                    if (target == current.partner) current.partnerHearts++;
                }
                context.write(message, promise);
            }
        });
    }

    Window watch(int initiator, int partner) {
        if (active != null || initiator == partner) throw new IllegalStateException("Invalid overlapping birth packet window");
        Window window = new Window(initiator, partner);
        active = window;
        return window;
    }

    Future<?> fence() {
        if (!channel.isOpen()) throw new IllegalStateException("Local connection closed before packet fence");
        // NetworkManager enqueues outbound writes here; this task runs after the earlier writes.
        return channel.eventLoop().submit(() -> {});
    }

    void end(Window window) {
        if (active != window) throw new IllegalStateException("Unexpected birth packet window");
        active = null;
    }

    void close() {
        active = null;
        if (channel.pipeline().context(NAME) != null) channel.pipeline().remove(NAME);
    }

    static final class Window {
        final int initiator, partner;
        volatile int initiatorHearts, partnerHearts;

        Window(int initiator, int partner) {
            this.initiator = initiator;
            this.partner = partner;
        }
    }
}
