package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.util.concurrent.Future;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketParticles;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Counts actual packets before and after repeated feeding and an age boundary. */
final class GrowthFeedbackWitness implements AutoCloseable {
    private static final String LISTENER = "rb_growth_feedback_probe";
    private static final int SECOND_WINDOW = 45;
    private static final double EPSILON = 0.00015D; // SPacketParticles stores positions as floats.
    private final Observed report;
    private final EntityResourcefulBee bee;
    private final Channel channel;
    private final long start;
    private final List<SPacketParticles> pending = new ArrayList<>(); // Only touched on the channel's event loop.
    private Box beforeMaturation;
    private boolean closed;

    GrowthFeedbackWitness(WorldServer world, EntityPlayerMP player, BlockPos pos, Observed report) {
        this.report = report;
        NetworkManager manager = player.connection.netManager;
        channel = manager.channel();
        require(manager.isLocalChannel() && channel != null && channel.isOpen(), "Expected the private host connection");
        bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(new ResourceLocation("resourcefulbees:diamond_bee"), world);
        require(bee != null, "Missing Diamond growth witness");
        NaturalOffspringPersistenceProbe.controlCell(world, pos);
        bee.setNoAI(true);
        bee.setNoGravity(true);
        bee.setGrowingAge(-2401);
        bee.setPosition(pos.getX() + 0.5D, pos.getY() + 1.65D, pos.getZ() + 0.5D);
        require(world.spawnEntity(bee), "Failed to spawn growth feedback witness");
        start = world.getTotalWorldTime();
        fence(channel.eventLoop().submit(() -> channel.pipeline().addBefore("packet_handler", LISTENER,
                new ChannelOutboundHandlerAdapter() {
                    @Override public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) throws Exception {
                        if (message instanceof SPacketParticles
                                && ((SPacketParticles) message).getParticleType() == EnumParticleTypes.VILLAGER_HAPPY) {
                            pending.add((SPacketParticles) message);
                        }
                        ctx.write(message, promise);
                    }
                })));
        try {
            giveGrowthFood(player, -2161);
        } catch (RuntimeException | LinkageError failure) {
            close();
            throw failure;
        }
    }

    boolean observe(WorldServer world, EntityPlayerMP player) {
        int elapsed = (int) (world.getTotalWorldTime() - start);
        require(elapsed == bee.ticksExisted && elapsed == report.entityTicks + 1, "Growth feedback tick window drifted");
        report.entityTicks = elapsed;
        // Enqueued behind the actual sends, so packets are attributed to the emitting entity tick, not receipt latency.
        List<SPacketParticles> current = fence(channel.eventLoop().submit(() -> {
            List<SPacketParticles> packets = new ArrayList<>(pending);
            pending.clear();
            return packets;
        }));
        for (SPacketParticles packet : current) {
            Packet row = new Packet(elapsed, packet);
            report.packets.add(row);
            Box bounds = elapsed == SECOND_WINDOW + 1 ? beforeMaturation : new Box(bee);
            require(row.count == 1 && !row.longDistance && row.speed == 0F
                            && row.offset[0] == 0F && row.offset[1] == 0F && row.offset[2] == 0F
                            && bounds.contains(row.position), "Growth packet did not match the donor's size, offsets or speed");
        }
        if (elapsed == 10) giveGrowthFood(player, -1951);
        if (elapsed == SECOND_WINDOW) {
            // A zero-delta feed still starts feedback after the first window expires. The first
            // packet in this second window must use the small pre-maturation box, not the snapped adult box.
            bee.setGrowingAge(-1);
            beforeMaturation = new Box(bee);
            giveGrowthFood(player, -1);
            report.maturationStartY = bee.posY;
        } else if (elapsed == SECOND_WINDOW + 1) {
            report.maturationEndY = bee.posY;
            require(!bee.isChild() && bee.posY == Math.floor(report.maturationStartY), "Expected real maturity during feedback");
        } else if (elapsed == SECOND_WINDOW * 2) {
            close();
            List<Integer> ticks = report.packets.stream().map(packet -> packet.tick).collect(Collectors.toList());
            List<Integer> expected = IntStream.range(0, 20).map(i -> (i < 10 ? 1 : SECOND_WINDOW + 1) + (i % 10) * 4)
                    .boxed().collect(Collectors.toList());
            require(ticks.equals(expected), "Wrong happy-villager packet cadence: got " + ticks + ", expected " + expected);
            return true;
        }
        return false;
    }

    private void giveGrowthFood(EntityPlayerMP player, int expectedAge) {
        ItemStack held = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.LAVA_BUCKET));
            require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS, "Growth interaction failed");
            report.fedAges.add(bee.getGrowingAge());
            require(bee.getGrowingAge() == expectedAge && bee.getFeedCount() == 0, "Growth food did not have its expected effect");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
        }
    }

    private static <T> T fence(Future<T> future) {
        require(future.awaitUninterruptibly(2, TimeUnit.SECONDS) && future.isSuccess(), "Growth packet fence did not drain");
        return future.getNow();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        bee.setDead();
        fence(channel.eventLoop().submit(() -> channel.pipeline().remove(LISTENER)));
    }

    static final class Observed {
        int entityTicks;
        final List<Integer> fedAges = new ArrayList<>();
        final List<Packet> packets = new ArrayList<>();
        double maturationStartY, maturationEndY;
    }

    private static final class Box {
        final double x, y, z, width, height;

        Box(EntityResourcefulBee bee) {
            x = bee.posX;
            y = bee.posY;
            z = bee.posZ;
            width = bee.width;
            height = bee.height;
        }

        boolean contains(double[] xyz) {
            return Math.abs(xyz[0] - x) <= width + EPSILON && Math.abs(xyz[2] - z) <= width + EPSILON
                    && xyz[1] >= y + 0.5D - EPSILON && xyz[1] <= y + height + 0.5D + EPSILON;
        }
    }

    static final class Packet {
        final int tick, count;
        final boolean longDistance;
        final double[] position;
        final float[] offset;
        final float speed;

        Packet(int tick, SPacketParticles packet) {
            this.tick = tick;
            count = packet.getParticleCount();
            longDistance = packet.isLongDistance();
            position = new double[]{packet.getXCoordinate(), packet.getYCoordinate(), packet.getZCoordinate()};
            offset = new float[]{packet.getXOffset(), packet.getYOffset(), packet.getZOffset()};
            speed = packet.getParticleSpeed();
        }
    }
}
