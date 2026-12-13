package com.teamresourceful.resourcefulbees.smoke.naturaloffspring;

import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.util.concurrent.Future;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketParticles;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/** Companion for the offspring fixture's unchanged Dragon equality and just-above trials. */
@Mod(modid = "rbfailureparticleprobe", name = "RB Failure Particle Probe", version = "1",
        dependencies = "required-after:rbnaturaloffspringprobe", clientSideOnly = true)
public final class FailureParticleProbe {
    private static final String HANDLER = "rb_failure_particles";
    private static final Field ENTITY_RANDOM = ReflectionHelper.findField(Entity.class, "rand", "field_70146_Z");
    private final List<Trace> traces = new ArrayList<>();
    private Window active;

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (Boolean.getBoolean("resourcefulbees.smoke.naturalOffspring")
                && Boolean.getBoolean("resourcefulbees.smoke.naturalOffspringOutcomes")) {
            MinecraftForge.EVENT_BUS.register(this);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBaby(BabyEntitySpawnEvent event) {
        if (!species(event.getChild(), "dragon_bee") || !(
                species(event.getParentA(), "wither_bee") && species(event.getParentB(), "ender_bee")
                || species(event.getParentA(), "ender_bee") && species(event.getParentB(), "wither_bee"))) return;
        Path game = Minecraft.getMinecraft().mcDataDir.toPath();
        if (!Files.isRegularFile(game.resolve(".rb-natural-offspring-release"))) return;
        require(active == null && traces.size() < 2, "Unexpected Dragon callback");
        EntityResourcefulBee initiator = (EntityResourcefulBee) event.getParentA();
        EntityResourcefulBee partner = (EntityResourcefulBee) event.getParentB();
        WorldServer world = (WorldServer) initiator.world;
        require(event.getCausedByPlayer() instanceof EntityPlayerMP, "Missing local breeding player");
        EntityPlayerMP player = (EntityPlayerMP) event.getCausedByPlayer();
        require(player.world == world, "Unexpected breeding player world");
        NetworkManager manager = player.connection.netManager;
        Channel channel = manager.channel();
        require(manager.isLocalChannel() && channel != null && channel.isOpen(), "Expected a private integrated connection");

        Trace trace = new Trace(initiator, partner);
        // required-after registers this LOWEST listener after the shared fixture, which owns the world tape.
        WorldRollTape.observeBreedDraws(world, (method, value) -> trace.draws.add(new Draw("world", method, value)));
        active = new Window(world, channel, trace, new EntityTape(initiator, "initiator", trace),
                new EntityTape(partner, "partner", trace));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void worldTick(TickEvent.WorldTickEvent event) {
        Window window = active;
        if (window == null || event.world != window.world || event.phase != TickEvent.Phase.END) return;
        active = null;
        window.close();
        traces.add(window.trace);
        if (traces.size() == 2) {
            Path result = Minecraft.getMinecraft().mcDataDir.toPath().resolve("natural-offspring-particles-result.json");
            String json = new GsonBuilder().setPrettyPrinting().create().toJson(traces);
            try {
                Files.write(result, (json + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            } catch (IOException error) {
                throw new IllegalStateException("Cannot write the particle probe result", error);
            }
        }
    }

    private static boolean species(Entity entity, String id) {
        return entity instanceof EntityResourcefulBee && PortContent.id(id).equals(((EntityResourcefulBee) entity).definition().id());
    }

    private static void require(boolean valid, String detail) {
        if (!valid) throw new IllegalStateException(detail);
    }

    private static final class Window {
        final WorldServer world;
        final Channel channel;
        final Trace trace;
        final EntityTape initiator, partner;

        Window(WorldServer world, Channel channel, Trace trace, EntityTape initiator, EntityTape partner) {
            this.world = world;
            this.channel = channel;
            this.trace = trace;
            this.initiator = initiator;
            this.partner = partner;
            initiator.install();
            try {
                partner.install();
                channel.pipeline().addBefore("packet_handler", HANDLER, new ChannelOutboundHandlerAdapter() {
                    @Override public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
                        if (message instanceof SPacketParticles) {
                            SPacketParticles packet = (SPacketParticles) message;
                            if (packet.getParticleType() == EnumParticleTypes.VILLAGER_ANGRY) trace.packets.add(new Particle(packet));
                        }
                        context.write(message, promise);
                    }
                });
            } catch (RuntimeException | LinkageError failure) {
                restoreEntities();
                throw failure;
            }
        }

        private void restoreEntities() {
            try {
                initiator.restore();
            } finally {
                partner.restore();
            }
        }

        void close() {
            try {
                restoreEntities();
                trace.entityRngsRestored = true;
            } finally {
                // Removal is queued behind the earlier sends on the actual recipient's event loop.
                Future<?> drained = channel.eventLoop().submit(() -> channel.pipeline().remove(HANDLER));
                trace.packetFence = drained.awaitUninterruptibly(2, TimeUnit.SECONDS) && drained.isSuccess();
                require(trace.packetFence, "Particle packet fence did not drain");
            }
        }
    }

    private static final class Trace {
        final String initiator, partner;
        final double[] origin;
        final double width, height;
        final List<Draw> draws = new ArrayList<>();
        final List<Particle> packets = new ArrayList<>();
        boolean entityRngsRestored, packetFence;

        Trace(EntityResourcefulBee initiator, EntityResourcefulBee partner) {
            this.initiator = initiator.definition().id().toString();
            this.partner = partner.definition().id().toString();
            origin = new double[]{initiator.posX, initiator.posY, initiator.posZ};
            width = initiator.width;
            height = initiator.height;
        }
    }

    private static final class Draw {
        final String source, method;
        final double value;

        Draw(String source, String method, double value) {
            this.source = source;
            this.method = method;
            this.value = value;
        }
    }

    private static final class Particle {
        final int count;
        final double speed;
        final boolean longDistance;
        final double[] position, velocity;

        Particle(SPacketParticles packet) {
            count = packet.getParticleCount();
            speed = packet.getParticleSpeed();
            longDistance = packet.isLongDistance();
            position = new double[]{packet.getXCoordinate(), packet.getYCoordinate(), packet.getZCoordinate()};
            velocity = new double[]{packet.getXOffset(), packet.getYOffset(), packet.getZOffset()};
        }
    }

    private static final class EntityTape extends Random {
        private static final long serialVersionUID = 1L;
        private final EntityResourcefulBee bee;
        private final String source;
        private final Trace trace;
        private final Random original;
        private final Thread owner = Thread.currentThread();

        EntityTape(EntityResourcefulBee bee, String source, Trace trace) {
            super(0L);
            this.bee = bee;
            this.source = source;
            this.trace = trace;
            original = bee.getRNG();
        }

        void install() { replace(original, this); }

        void restore() {
            if (bee.getRNG() != original) replace(this, original);
        }

        private void replace(Random from, Random to) {
            require(bee.getRNG() == from, "Entity random changed during particle observation");
            try {
                ENTITY_RANDOM.set(bee, to);
            } catch (IllegalAccessException error) {
                throw new IllegalStateException("Could not change entity random for the probe", error);
            }
            require(bee.getRNG() == to, "Entity RNG swap was not observed by getRNG()");
        }

        @Override public double nextDouble() {
            double value = original.nextDouble();
            if (WorldRollTape.calledDirectlyByBreed(owner)) trace.draws.add(new Draw(source, "double", value));
            return value;
        }

        @Override public double nextGaussian() {
            double value = original.nextGaussian();
            if (WorldRollTape.calledDirectlyByBreed(owner)) trace.draws.add(new Draw(source, "gaussian", value));
            return value;
        }

        @Override protected int next(int bits) { return original.nextInt() >>> (32 - bits); }
        @Override public void nextBytes(byte[] bytes) { original.nextBytes(bytes); }
        @Override public int nextInt() { return original.nextInt(); }
        @Override public int nextInt(int bound) { return original.nextInt(bound); }
        @Override public long nextLong() { return original.nextLong(); }
        @Override public boolean nextBoolean() { return original.nextBoolean(); }
        @Override public float nextFloat() { return original.nextFloat(); }
    }
}
