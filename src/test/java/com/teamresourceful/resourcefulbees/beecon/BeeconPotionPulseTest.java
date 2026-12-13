package com.teamresourceful.resourcefulbees.beecon;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.config.BeeconConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import io.netty.buffer.Unpooled;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketEntityEffect;
import net.minecraft.network.play.server.SPacketRemoveEntityEffect;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.event.entity.living.PotionEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

import static org.junit.Assert.*;

public class BeeconPotionPulseTest {
    private static final BlockPos POS = new BlockPos(8, 64, 8);
    private static final float SPEED_COST = 15F;
    private static List<HoneyContent.Variant> variants;
    private static HoneyContent.Variant rainbow;
    private static Hook mergeHook;
    private int oldBase;
    private double oldMultiplier;

    @ClassRule public static final TemporaryFolder config = new TemporaryFolder();

    @BeforeClass @SuppressWarnings("unchecked")
    public static void loadRainbowFixture() throws Exception {
        Bootstrap.register();
        // Use the actual bundled data, but give the fixture a private ID to avoid registering
        // another copy of the base Rainbow fluid in the shared JUnit JVM.
        String data = BundledDefaults.load().definition(BundledDefaults.Kind.HONEY,
                new ResourceLocation("resourcefulbees", "rainbow")).get().toString();
        Path root = config.getRoot().toPath();
        Files.write(Files.createDirectory(root.resolve("honey")).resolve("R98 Pulse Rainbow.json"),
                data.getBytes(StandardCharsets.UTF_8));
        Field field = HoneyContent.class.getDeclaredField("VARIANTS");
        field.setAccessible(true);
        variants = (List<HoneyContent.Variant>) field.get(null);
        List<HoneyContent.Variant> saved = new ArrayList<>(variants);
        try {
            HoneyContent.load(BundledDefaults.loadStartup(root, false, false, false));
            rainbow = HoneyContent.variants().stream().filter(v -> v.stem.equals(
                    new ResourceLocation("resourcefulbees", "r98_pulse_rainbow_honey"))).findFirst().get();
            Method createBlocks = HoneyContent.Variant.class.getDeclaredMethod("createBlocks");
            createBlocks.setAccessible(true);
            createBlocks.invoke(rainbow);
        } finally {
            variants.clear();
            variants.addAll(saved);
        }
        try {
            // FML registers the annotated production subscriber at mod load; this JVM does not
            // load mods. Keeping the test binary independent also lets it run against frozen R97.
            Class<?> type = Class.forName(TileBeecon.class.getPackage().getName() + ".BeeconPotionPulse");
            Method subscriber = type.getMethod("beforeCombine", PotionEvent.PotionAddedEvent.class);
            Method handler = type.getDeclaredMethod("beforeCombine", PotionEvent.PotionAddedEvent.class,
                    BiConsumer.class);
            handler.setAccessible(true);
            mergeHook = new Hook(new PotionEvent.PotionAddedEvent(null, null, null),
                    subscriber.getAnnotation(SubscribeEvent.class).priority(), event -> {
                if (!(event instanceof PotionEvent.PotionAddedEvent)) return;
                try {
                    handler.invoke(null, event, (BiConsumer<EntityLivingBase, SPacketRemoveEntityEffect>)
                            (target, packet) -> {
                                if (target instanceof TestPlayer) ((TestPlayer) target).recordRemoval(packet);
                            });
                } catch (ReflectiveOperationException ex) {
                    throw new AssertionError(ex);
                }
            });
        } catch (ClassNotFoundException expectedOnR97) { }
    }

    @AfterClass public static void unregisterHook() {
        if (mergeHook != null) mergeHook.close();
    }

    @Before public void attachDefaultRates() {
        variants.add(rainbow);
        oldBase = BeeconConfig.beeconBaseDrain;
        oldMultiplier = BeeconConfig.beeconRangeMultiplier;
        BeeconConfig.beeconBaseDrain = 1;
        BeeconConfig.beeconRangeMultiplier = 0.33D;
    }

    @After public void restoreRates() {
        BeeconConfig.beeconBaseDrain = oldBase;
        BeeconConfig.beeconRangeMultiplier = oldMultiplier;
        variants.remove(rainbow);
    }

    @Test public void extendsVanillaBeaconSpeedAndOrdersRemovalBeforeChangedEffectPacket() throws ReflectiveOperationException, IOException {
        BeeconWorld world = new BeeconWorld(250, 85);
        world.beacon.update();
        assertEquals(245, world.beacon.tank().getFluidAmount());
        assertEquals(85, world.player.speed().getDuration());
        assertTrue(world.player.speed().getIsAmbient());
        assertEquals(0, world.player.changes);

        try (PulseEvents events = new PulseEvents(world.player)) {
            world.pulseAt(80);
            assertEquals(java.util.Arrays.asList("applicable", "added", "remove", "update"), events.order);
        }
        assertEquals(240, world.beacon.tank().getFluidAmount());
        assertSpeed(world.player, 120);
        assertRemovePacket(world.player);
    }

    @Test public void preservesLongerSpeedDurationEvenWhenRemovingTheAmbientFlag() {
        BeeconWorld world = new BeeconWorld(250, 160);
        world.pulseAt(80);
        assertSpeed(world.player, 160);
    }

    @Test public void unchangedLongerStrongerSpeedSkipsForgeEventsAndRedundantUpdate() throws ReflectiveOperationException {
        PotionEffect stronger = new PotionEffect(MobEffects.SPEED, 160, 1, false, false);
        BeeconWorld world = new BeeconWorld(250, stronger);

        try (PulseEvents events = new PulseEvents(world.player)) {
            world.pulseAt(80);
            assertTrue(events.order.isEmpty());
        }

        assertEquals(245, world.beacon.tank().getFluidAmount());
        assertSame(stronger, world.player.speed());
        assertEquals(160, world.player.speed().getDuration());
        assertEquals(1, world.player.speed().getAmplifier());
        assertFalse(world.player.speed().getIsAmbient());
        assertFalse(world.player.speed().doesShowParticles());
        assertEquals("an unchanged stronger effect is not re-applied", 0, world.player.changes);
        assertNull(world.player.packet);
    }

    @Test public void weakPulseRetainsShorterStrongerSpeedAndSyncsItsChangedFlagsOnce() throws ReflectiveOperationException, IOException {
        PotionEffect stronger = new PotionEffect(MobEffects.SPEED, 85, 1, true, true);
        BeeconWorld world = new BeeconWorld(250, stronger);

        try (PulseEvents events = new PulseEvents(world.player)) {
            world.pulseAt(80);
            assertEquals(java.util.Arrays.asList("applicable", "added", "remove", "update"), events.order);
        }

        assertSame(stronger, world.player.speed());
        assertSpeed(world.player, 85, 1);
        assertRemovePacket(world.player);
    }

    @Test public void weakerLongerPulsePersistsAndResumesAfterTheStrongerEffectExpires() throws ReflectiveOperationException {
        BeeconWorld world = new BeeconWorld(250,
                new PotionEffect(MobEffects.SPEED, 85, 1, true, true));
        world.pulseAt(80);
        assertSpeed(world.player, 85, 1);

        NBTTagCompound savedData = world.player.getEntityData().copy();
        TestPlayer restored = new TestPlayer(world);
        restored.addPotionEffect(new PotionEffect(MobEffects.SPEED, 85, 1, false, false));
        restored.getEntityData().merge(savedData);
        for (int tick = 0; tick < 85; tick++) tickDeferred(restored);

        assertEquals(35, deferredDuration(restored, MobEffects.SPEED));
        restored.getActivePotionMap().remove(MobEffects.SPEED);
        tickDeferred(restored);

        assertNotNull(restored.speed());
        restored.speed().onUpdate(restored);
        assertEquals(34, restored.speed().getDuration());
        assertEquals(0, restored.speed().getAmplifier());
        assertFalse(restored.speed().getIsAmbient());
        assertFalse(restored.speed().doesShowParticles());
        assertFalse(restored.getEntityData().hasKey("resourcefulbees:beecon_deferred_effects"));
    }

    @Test public void repeatedWeakPulsesRefreshOnlyAnOlderDeferredEffect() throws ReflectiveOperationException {
        BeeconWorld world = new BeeconWorld(250,
                new PotionEffect(MobEffects.SPEED, 85, 1, true, true));
        world.pulseAt(80);
        for (int tick = 0; tick < 80; tick++) tickDeferred(world.player);
        assertEquals(40, deferredDuration(world.player, MobEffects.SPEED));

        world.pulseAt(160);

        assertEquals(120, deferredDuration(world.player, MobEffects.SPEED));
        assertEquals(85, world.player.speed().getDuration());
        assertEquals(1, world.player.speed().getAmplifier());
        assertFalse(world.player.speed().getIsAmbient());
        assertFalse(world.player.speed().doesShowParticles());
        assertEquals("refreshing a hidden pulse does not resend unchanged visible state", 1, world.player.changes);
    }

    @Test public void explicitEffectRemovalDiscardsItsDeferredBeeconPulse() throws ReflectiveOperationException {
        BeeconWorld world = new BeeconWorld(250,
                new PotionEffect(MobEffects.SPEED, 85, 1, true, true));
        world.pulseAt(80);
        assertEquals(120, deferredDuration(world.player, MobEffects.SPEED));

        BeeconPotionPulse.clearDeferredOnRemoval(
                new PotionEvent.PotionRemoveEvent(world.player, MobEffects.SPEED));
        world.player.getActivePotionMap().remove(MobEffects.SPEED);
        tickDeferred(world.player);

        assertNull(world.player.speed());
        assertFalse(world.player.getEntityData().hasKey("resourcefulbees:beecon_deferred_effects"));
    }

    @Test public void longerStrongerSpeedStillSyncsWhenItsFlagsChange() {
        BeeconWorld world = new BeeconWorld(250, new PotionEffect(MobEffects.SPEED, 160, 1, false, true));
        world.pulseAt(80);
        assertSpeed(world.player, 160, 1);
    }

    @Test public void staleClientMarkerHasAValidRemovalPacketAndCorrectFollowingUpdate() throws IOException {
        BeeconWorld world = new BeeconWorld(250, 85);
        world.pulseAt(80);
        assertSpeed(world.player, 120);

        PacketBuffer wire = new PacketBuffer(Unpooled.buffer());
        SPacketEntityEffect received = new SPacketEntityEffect();
        try {
            world.player.packet.writePacketData(wire);
            received.readPacketData(wire);
            assertFalse(wire.isReadable());
        } finally {
            wire.release();
        }
        assertEquals(world.player.getEntityId(), received.getEntityId());
        assertEquals(Potion.getIdFromPotion(MobEffects.SPEED), received.getEffectId() & 255);
        assertEquals(120, received.getDuration());
        assertEquals(0, received.getAmplifier());
        assertFalse(received.getIsAmbient());
        assertFalse(received.doesShowParticles());

        // Only the effect reconstruction and the merge from handleEntityEffect, not a live client.
        PotionEffect incoming = new PotionEffect(Potion.getPotionById(received.getEffectId() & 255),
                received.getDuration(), received.getAmplifier(), received.getIsAmbient(), received.doesShowParticles());
        incoming.setPotionDurationMax(received.isMaxDuration());
        PotionEffect stale = new PotionEffect(MobEffects.SPEED, 85, 0, true, true);
        stale.combine(incoming);
        assertEquals(120, stale.getDuration());
        assertFalse(stale.doesShowParticles());
        assertTrue("the 1.12 client merge can retain ambient despite a correct packet", stale.getIsAmbient());

        assertTrue(BeeconPotionPulse.needsClientReset(stale, incoming));
        SPacketRemoveEntityEffect reset = BeeconPotionPulse.createClientResetPacket(world.player, stale, incoming);
        assertNotNull(reset);
        PacketBuffer resetWire = new PacketBuffer(Unpooled.buffer());
        try {
            reset.writePacketData(resetWire);
            assertEquals(world.player.getEntityId(), resetWire.readVarInt());
            assertEquals(Potion.getIdFromPotion(MobEffects.SPEED), resetWire.readUnsignedByte());
            assertFalse(resetWire.isReadable());
        } finally {
            resetWire.release();
        }
        assertNull(BeeconPotionPulse.createClientResetPacket(world.player, incoming, incoming));

        // The removal packet clears the stale client instance; the following update recreates it.
        PotionEffect recreated = new PotionEffect(incoming.getPotion(), incoming.getDuration(),
                incoming.getAmplifier(), incoming.getIsAmbient(), incoming.doesShowParticles());
        assertEquals(120, recreated.getDuration());
        assertFalse(recreated.getIsAmbient());
        assertFalse(recreated.doesShowParticles());
    }

    @Test public void checksRemainingFuelAfterDebitingThePulseTick() {
        BeeconWorld world = new BeeconWorld(9, 85);
        world.pulseAt(80);
        assertEquals(4, world.beacon.tank().getFluidAmount());
        assertFalse(world.beacon.active());
        assertUntouched(world.player);

        assertEquals(6, world.beacon.tank().fill(new FluidStack(rainbow.fluid(), 6), true));
        world.pulseAt(160);
        assertEquals(5, world.beacon.tank().getFluidAmount());
        assertTrue(world.beacon.active());
        assertSpeed(world.player, 120);
    }

    @Test public void forgeApplicabilityDenialDoesNotMutateTheExistingEffect() throws Exception {
        BeeconWorld world = new BeeconWorld(250, 85);
        int[] queries = {0};
        try (PulseEvents events = new PulseEvents(world.player);
             Hook ignored = new Hook(new PotionEvent.PotionApplicableEvent(world.player, world.player.speed()),
                EventPriority.NORMAL, posted -> {
            if (!(posted instanceof PotionEvent.PotionApplicableEvent)) return;
            PotionEvent.PotionApplicableEvent event = (PotionEvent.PotionApplicableEvent) posted;
            if (event.getEntityLiving() != world.player || event.getPotionEffect().getPotion() != MobEffects.SPEED) return;
            queries[0]++;
            event.setResult(Event.Result.DENY);
        })) {
            world.pulseAt(80);
            assertEquals(1, queries[0]);
            assertEquals(1, events.order.size());
            assertEquals("applicable", events.order.get(0));
            assertEquals(245, world.beacon.tank().getFluidAmount());
            assertUntouched(world.player);
        }
    }

    @Test public void longerSameLevelPulseClearsParticlesEvenWhenAmbientAlreadyMatches() {
        BeeconWorld world = new BeeconWorld(250,
                new PotionEffect(MobEffects.SPEED, 85, 0, false, true));

        world.pulseAt(80);

        assertSpeed(world.player, 120);
    }

    @Test public void ordinaryPotionAddsDoNotUseTheBeeconMergeRule() {
        BeeconWorld world = new BeeconWorld(250, 85);
        world.player.addPotionEffect(new PotionEffect(MobEffects.SPEED, 120, 0, false, false));
        assertEquals(120, world.player.speed().getDuration());
        assertTrue("the shim must not change non-Beecon applications", world.player.speed().getIsAmbient());
        assertEquals(1, world.player.changes);
    }

    private static void assertSpeed(TestPlayer player, int duration) {
        assertSpeed(player, duration, 0);
    }

    private static void assertSpeed(TestPlayer player, int duration, int amplifier) {
        PotionEffect speed = player.speed();
        assertEquals(duration, speed.getDuration());
        assertEquals(amplifier, speed.getAmplifier());
        assertFalse("a Rainbow Beecon pulse must not remain ambient after vanilla Beacon Speed", speed.getIsAmbient());
        assertFalse(speed.doesShowParticles());
        assertEquals("a pulse must notify only once", 1, player.changes);
        assertNotNull(player.packet);
        assertEquals(duration, player.packet.getDuration());
        assertEquals(amplifier, player.packet.getAmplifier());
        assertFalse(player.packet.getIsAmbient());
        assertFalse(player.packet.doesShowParticles());
    }

    private static void assertRemovePacket(TestPlayer player) throws IOException {
        assertEquals(1, player.removePackets.size());
        PacketBuffer wire = new PacketBuffer(Unpooled.buffer());
        try {
            player.removePackets.get(0).writePacketData(wire);
            assertEquals(player.getEntityId(), wire.readVarInt());
            assertEquals(Potion.getIdFromPotion(MobEffects.SPEED), wire.readUnsignedByte());
            assertFalse(wire.isReadable());
        } finally {
            wire.release();
        }
    }

    private static void tickDeferred(TestPlayer player) {
        BeeconPotionPulse.tickDeferred(new LivingUpdateEvent(player));
    }

    private static int deferredDuration(TestPlayer player, Potion potion) {
        NBTTagCompound data = player.getEntityData();
        if (!data.hasKey("resourcefulbees:beecon_deferred_effects", 9)) return 0;
        net.minecraft.nbt.NBTTagList effects = data.getTagList("resourcefulbees:beecon_deferred_effects", 10);
        for (int index = 0; index < effects.tagCount(); index++) {
            NBTTagCompound stored = effects.getCompoundTagAt(index);
            if (potion.getRegistryName().toString().equals(stored.getString("Potion"))) {
                return stored.getInteger("Duration");
            }
        }
        return 0;
    }

    private static final class PulseEvents implements AutoCloseable {
        private final List<String> order;
        private final Hook applicable;
        private final Hook added;

        PulseEvents(TestPlayer player) throws ReflectiveOperationException {
            order = player.potionTrace;
            order.clear();
            applicable = new Hook(new PotionEvent.PotionApplicableEvent(player, player.speed()),
                    EventPriority.NORMAL, event -> {
                if (event instanceof PotionEvent.PotionApplicableEvent) {
                    PotionEvent.PotionApplicableEvent applied = (PotionEvent.PotionApplicableEvent) event;
                    if (applied.getEntityLiving() == player && applied.getPotionEffect() instanceof BeeconPotionPulse) {
                        order.add("applicable");
                    }
                }
            });
            added = new Hook(new PotionEvent.PotionAddedEvent(player, new BeeconPotionPulse(MobEffects.SPEED),
                    player.speed()), EventPriority.NORMAL, event -> {
                if (event instanceof PotionEvent.PotionAddedEvent) {
                    PotionEvent.PotionAddedEvent applied = (PotionEvent.PotionAddedEvent) event;
                    if (applied.getEntityLiving() == player && applied.getPotionEffect() instanceof BeeconPotionPulse) {
                        order.add("added");
                    }
                }
            });
        }

        @Override public void close() {
            added.close();
            applicable.close();
        }
    }

    private static void assertUntouched(TestPlayer player) {
        assertEquals(85, player.speed().getDuration());
        assertTrue(player.speed().getIsAmbient());
        assertTrue(player.speed().doesShowParticles());
        assertEquals(0, player.changes);
    }

    /** The mapped classes here have not run Forge's event subscription transformer. */
    private static final class Hook implements AutoCloseable {
        private final Event type;
        private final IEventListener listener;
        private final int bus;

        Hook(Event type, EventPriority priority, IEventListener listener) throws ReflectiveOperationException {
            this.type = type;
            this.listener = listener;
            Field id = EventBus.class.getDeclaredField("busID");
            id.setAccessible(true);
            bus = id.getInt(MinecraftForge.EVENT_BUS);
            type.getListenerList().register(bus, priority, listener);
        }

        @Override public void close() { type.getListenerList().unregister(bus, listener); }
    }

    private static final class TestPlayer extends EntityPlayer {
        private int changes;
        private SPacketEntityEffect packet;
        private final List<SPacketRemoveEntityEffect> removePackets = new ArrayList<>();
        private final List<String> potionTrace = new ArrayList<>();

        TestPlayer(World world) { super(world, new GameProfile(new UUID(0, 98), "R98Player")); }
        PotionEffect speed() { return getActivePotionEffect(MobEffects.SPEED); }
        void recordRemoval(SPacketRemoveEntityEffect packet) {
            removePackets.add(packet);
            potionTrace.add("remove");
        }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
        @Override protected void onChangedPotionEffect(PotionEffect effect, boolean reapply) {
            super.onChangedPotionEffect(effect, reapply);
            changes++;
            potionTrace.add("update");
            // Record the same packet snapshot used by a real server player effect update.
            packet = new SPacketEntityEffect(getEntityId(), effect);
        }
    }

    private static final class BeeconWorld extends World {
        private final Chunk chunk;
        private final IBlockState state = BeeconContent.BEECON.getDefaultState().withProperty(BlockBeecon.SOUND, false);
        private final TileBeecon beacon = new TileBeecon();
        private final TestPlayer player;

        BeeconWorld(int fuel, int remainingVanillaSpeed) {
            // A normal Beacon's Speed I is ambient and visible. Its last refresh has already aged.
            this(fuel, new PotionEffect(MobEffects.SPEED, remainingVanillaSpeed, 0, true, true));
        }

        BeeconWorld(int fuel, PotionEffect startingSpeed) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "Beecon pulse"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            chunk = new Chunk(this, 0, 0);
            chunkProvider = createChunkProvider();
            beacon.setWorld(this);
            beacon.setPos(POS);
            player = new TestPlayer(this);
            player.setPosition(POS.getX() + 0.5D, 70D, POS.getZ() + 0.5D);
            chunk.addEntity(player);
            player.addPotionEffect(startingSpeed);
            assertEquals(fuel, beacon.tank().fill(new FluidStack(rainbow.fluid(), fuel), true));
            assertEquals(10, beacon.range());
            beacon.change(TileBeecon.Setting.TARGET, 1, 0);
            beacon.change(TileBeecon.Setting.EFFECT_ON, Potion.getIdFromPotion(MobEffects.SPEED), SPEED_COST);
            assertEquals(5, beacon.drainAmount());
            assertTrue(beacon.active());
            setTotalWorldTime(79);
        }

        void pulseAt(long tick) { setTotalWorldTime(tick); beacon.update(); }
        @Override public IBlockState getBlockState(BlockPos pos) { return POS.equals(pos) ? state : super.getBlockState(pos); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? beacon : null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }
        @Override protected IChunkProvider createChunkProvider() {
            return new IChunkProvider() {
                @Override public Chunk getLoadedChunk(int x, int z) { return isChunkLoaded(x, z, true) ? chunk : null; }
                @Override public Chunk provideChunk(int x, int z) {
                    Chunk loaded = getLoadedChunk(x, z);
                    if (loaded == null) throw new AssertionError("Unexpected chunk: " + x + ", " + z);
                    return loaded;
                }
                @Override public boolean tick() { return false; }
                @Override public String makeString() { return "R98 Beecon pulse chunk"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
            };
        }
    }
}
