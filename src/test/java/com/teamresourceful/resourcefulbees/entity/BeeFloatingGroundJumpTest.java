package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingEvent.LivingJumpEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.eventhandler.ListenerList;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BeeFloatingGroundJumpTest {
    private static final double JUMP = 0.42F;
    private static BeeDefinition definition;
    private static int busId;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        Field bus = EventBus.class.getDeclaredField("busID");
        bus.setAccessible(true);
        busId = bus.getInt(MinecraftForge.EVENT_BUS);
        definition = BeeDefinition.decode(BundledDefaults.load(false, false), new ResourceLocation("test", "float_jump"),
                new JsonParser().parse("{\"resourcefulbees:rendering/v1\":{\"texture\":\"test/coal\"}}").getAsJsonObject());
    }

    @Test public void forgeEventSeesIncomingDoubleAndCanChangeIt() {
        TestBee bee = new TestBee();
        try (JumpTrace trace = new JumpTrace(bee)) {
            trace.editVelocity = true;
            bee.tick(true, 0.6D, bee::requestFromFloatGoal);
            trace.assertJump(0.6D);
            assertEquals(0.25D, bee.motionY, 0D);
        }
    }

    @Test public void lowerIncomingVelocityStillUsesStockJumpPower() {
        TestBee bee = new TestBee();
        try (JumpTrace trace = new JumpTrace(bee)) {
            bee.tick(true, 0D, bee::requestFromFloatGoal);
            trace.assertJump(JUMP);
        }
    }

    @Test public void airborneFloatRequestDoesNotAffectNextStockRequest() {
        TestBee bee = new TestBee();
        try (JumpTrace trace = new JumpTrace(bee)) {
            bee.tick(false, 0.6D, bee::requestFromFloatGoal);
            assertEquals(0, trace.count);
            bee.tick(true, 0.6D, bee.getJumpHelper()::setJumping);
            trace.assertJump(JUMP);
        }
    }

    @Test public void sprintRetainsStockForwardImpulse() {
        TestBee bee = new TestBee();
        bee.setSprinting(true);
        try (JumpTrace trace = new JumpTrace(bee)) {
            bee.tick(true, 0.6D, bee::requestFromFloatGoal);
            trace.assertJump(JUMP);
            assertEquals((double) 0.2F, bee.motionZ, 0D);
        }
    }

    @Test public void jumpBoostRetainsStockVerticalImpulse() {
        TestBee bee = new TestBee();
        bee.addPotionEffect(new PotionEffect(MobEffects.JUMP_BOOST, 20));
        try (JumpTrace trace = new JumpTrace(bee)) {
            bee.tick(true, 0.6D, bee::requestFromFloatGoal);
            trace.assertJump(JUMP + 0.1F);
        }
    }

    private static final class JumpTrace implements AutoCloseable, IEventListener {
        private final TestBee bee;
        private final ListenerList listeners;
        private boolean editVelocity, airborne;
        private int count;
        private double velocity;

        private JumpTrace(TestBee bee) {
            this.bee = bee;
            // Mapped JUnit lacks the event transformer used by EventBus.register().
            listeners = new LivingJumpEvent(bee).getListenerList();
            listeners.register(busId, EventPriority.NORMAL, this);
        }

        @Override public void invoke(Event event) {
            if (!(event instanceof LivingJumpEvent) || ((LivingJumpEvent) event).getEntityLiving() != bee) return;
            count++;
            airborne = bee.isAirBorne;
            velocity = bee.motionY;
            if (editVelocity) bee.motionY = 0.25D;
        }

        private void assertJump(double expectedVelocity) {
            assertEquals(1, count);
            assertEquals(expectedVelocity, velocity, 0D);
            assertTrue(airborne);
        }

        @Override public void close() { listeners.unregister(busId, this); }
    }

    private static final class TestBee extends EntityResourcefulBee {
        private final BeeFloatingGoal floating;
        private Runnable request;

        private TestBee() {
            super(new DryWorld(), definition);
            floating = tasks.taskEntries.stream().map(entry -> entry.action).filter(BeeFloatingGoal.class::isInstance)
                    .map(BeeFloatingGoal.class::cast).findFirst().orElseThrow(AssertionError::new);
            tasks.taskEntries.clear();
            targetTasks.taskEntries.clear();
            setLocationAndAngles(0.5D, 64D, 0.5D, 0F, 0F);
            ticksExisted = 1;
        }

        private void requestFromFloatGoal() {
            getRNG().setSeed(0L);
            floating.updateTask();
        }

        private void tick(boolean grounded, double incoming, Runnable request) {
            onGround = grounded;
            motionY = incoming;
            this.request = request;
            onLivingUpdate();
            ticksExisted++;
        }

        @Override protected void updateAITasks() { request.run(); }
        @Override public void travel(float strafe, float vertical, float forward) { }
    }

    private static final class DryWorld extends World {
        private DryWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "float-jump"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            return (pos.getY() == 63 ? Blocks.DIRT : Blocks.AIR).getDefaultState();
        }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
