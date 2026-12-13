package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeSounds;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

public class BeeBlockPollinationTest {
    private static final BlockPos FLOWER = new BlockPos(0, 64, 0);
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = definition("[\"minecraft:coal_block\"]");
    }

    private static BeeDefinition definition(String selector) throws Exception {
        return BeeDefinition.decode(BundledDefaults.load(false, false), new ResourceLocation("test", "pollination"),
                new JsonParser().parse("{\"resourcefulbees:core/v1\":{\"flower\":" + selector + "},"
                        + "\"resourcefulbees:rendering/v1\":{\"texture\":\"test/coal\"}}").getAsJsonObject());
    }

    @Test public void searchesFromBeeFeetAndPrefersTheFlowerOneBlockBelow() {
        boolean previous = BeeConfig.manualMode;
        try {
            BeeConfig.manualMode = false;
            BlockPos feet = new BlockPos(-2, 64, -4);
            BlockPos below = feet.down();
            TestBee bee = new TestBee(new TestWorld(feet, below));
            bee.setPosition(-1.25D, 64.75D, -3.25D);
            bee.setPollinationCooldown(0);
            bee.script.values.add(0.99F);

            BeePollinationGoal goal = new BeePollinationGoal(bee);
            assertTrue(bee.isFlower(feet));
            assertTrue(bee.isFlower(below));
            assertTrue(goal.shouldExecute());
            assertEquals(below, bee.getFlowerPos());
        } finally { BeeConfig.manualMode = previous; }
    }

    @Test public void autonomousSearchSkipsAirEvenWhenTheSelectorNamesIt() throws Exception {
        boolean previous = BeeConfig.manualMode;
        try {
            BeeConfig.manualMode = false;
            BlockPos air = FLOWER.down();
            TestWorld world = new TestWorld(FLOWER) {
                @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) {
                    return air.equals(pos) || super.isBlockLoaded(pos, allowEmpty);
                }
            };
            TestBee bee = new TestBee(world, definition("[\"minecraft:air\",\"minecraft:coal_block\"]"));
            bee.setPosition(0.5D, 64D, 0.5D);
            bee.setPollinationCooldown(0);
            bee.script.values.add(0.99F);

            assertTrue(bee.isFlower(air)); // Existing-address selector validation is separate from search.
            assertTrue(new BeePollinationGoal(bee).shouldExecute());
            assertEquals(FLOWER, bee.getFlowerPos());
        } finally { BeeConfig.manualMode = previous; }
    }

    @Test public void autonomousSearchSkipsCandidatesOutsideTheLegacyBuildBounds() {
        boolean previous = BeeConfig.manualMode;
        try {
            BeeConfig.manualMode = false;
            BlockPos outside = new BlockPos(0, -1, 0);
            TestBee bee = new TestBee(new TestWorld(outside, BlockPos.ORIGIN));
            bee.setPosition(0.5D, 0D, 0.5D);
            bee.setPollinationCooldown(0);
            bee.script.values.add(0.99F);

            assertTrue(new BeePollinationGoal(bee).shouldExecute());
            assertEquals(BlockPos.ORIGIN, bee.getFlowerPos());
        } finally { BeeConfig.manualMode = previous; }
    }

    @Test public void closeHoverOnlyReissuesMoveOnRetargetAndConsumesSoundRollLast() {
        TestBee bee = new TestBee();
        BeePollinationGoal goal = start(bee);
        bee.getMoveHelper().setMoveTo(8, 72, 9, 1.2D);
        int clears = bee.clears;
        tick(bee, goal);
        assertEquals(Arrays.asList("int25", "float"), bee.script.reads);
        assertEquals(8D, bee.getMoveHelper().getX(), 0D);
        assertEquals(clears, bee.clears);
        bee.script.reads.clear();
        tick(bee, goal);
        assertTrue(bee.script.reads.isEmpty());
        bee.script.retarget = true;
        bee.script.values.add(0.75F);
        bee.script.values.add(0.25F);
        tick(bee, goal);
        assertEquals(Arrays.asList("int25", "float", "float", "float"), bee.script.reads);
        assertEquals(clears + 1, bee.clears);
        assertEquals(0.66666667D, bee.getMoveHelper().getX(), 1e-12D);
        assertEquals(65D, bee.getMoveHelper().getY(), 0D);
        assertEquals(0.33333333D, bee.getMoveHelper().getZ(), 1e-12D);
        assertEquals(0.5D, bee.getMoveHelper().getSpeed(), 0D);
        assertEquals(0, bee.sounds);
    }

    @Test public void rollsSoundDuringCooldownAndUsesStrictSixtyUpdateSpacing() {
        TestBee bee = new TestBee();
        BeePollinationGoal goal = start(bee);
        for (int i = 0; i < 120; i++) tick(bee, goal);
        assertEquals(120, bee.script.reads.size());
        assertEquals(0, bee.sounds);
        for (int i = 0; i < 2; i++) tick(bee, goal);
        assertEquals(1, bee.sounds);
        for (int i = 0; i < 120; i++) tick(bee, goal);
        assertEquals(1, bee.sounds);
        tick(bee, goal);
        assertEquals(2, bee.sounds);
    }

    @Test public void timeoutClearsBeforeStoppingOnlyInAutomaticMode() {
        boolean previous = BeeConfig.manualMode;
        try {
            for (boolean manual : new boolean[]{false, true}) {
                BeeConfig.manualMode = manual;
                TestBee bee = new TestBee();
                BeePollinationGoal goal = start(bee);
                bee.setPosition(4.5D, 65.5D, 0.5D);
                for (int i = 0; i < 1200; i++) tick(bee, goal);
                assertEquals(FLOWER, bee.getFlowerPos());
                assertTrue(goal.shouldContinueExecuting());
                bee.getMoveHelper().setMoveTo(8, 72, 9, 1.2D);
                int clears = bee.clears;
                tick(bee, goal);
                assertEquals(manual ? FLOWER : null, bee.getFlowerPos());
                assertTrue(bee.isPollinating());
                assertEquals(8D, bee.getMoveHelper().getX(), 0D);
                assertEquals(clears, bee.clears);
                assertTrue(goal.shouldContinueExecuting());
                tick(bee, goal);
                assertEquals(manual, goal.shouldContinueExecuting());
                assertFalse(bee.hasNectar());
            }
        } finally { BeeConfig.manualMode = previous; }
    }

    @Test public void completedDwellWaitsForScheduledStopDuringDipperOrder() {
        boolean previous = BeeConfig.manualMode;
        try {
            for (boolean manual : new boolean[]{false, true}) {
                BeeConfig.manualMode = manual;
                TestBee bee = new TestBee();
                bee.setPollinationCooldown(0);
                bee.setPosition(0.5D, 65.5D, 0.5D);
                bee.setFlowerPos(FLOWER);
                BeePollinationGoal goal = bee.tasks.taskEntries.stream().map(entry -> entry.action)
                        .filter(BeePollinationGoal.class::isInstance).map(BeePollinationGoal.class::cast)
                        .findFirst().orElseThrow(AssertionError::new);
                goal.startExecuting();
                for (int i = 0; i < 801; i++) tick(bee, goal);

                int clears = bee.clears;
                BlockPos replacement = FLOWER.south();
                bee.setDipperFlower(replacement);
                assertFalse(bee.isPollinating());
                assertFalse(bee.hasNectar());
                assertEquals(replacement, bee.getFlowerPos());
                assertEquals(0, bee.pollinationCooldown());
                assertEquals(clears, bee.clears);
                assertTrue(goal.shouldContinueExecuting());
                tick(bee, goal);
                assertFalse(goal.shouldContinueExecuting());
                goal.resetTask();
                assertTrue(bee.hasNectar());
                assertEquals(replacement, bee.getFlowerPos());
                assertEquals(200, bee.pollinationCooldown());
                assertEquals(clears + 1, bee.clears);
            }
        } finally { BeeConfig.manualMode = previous; }
    }

    private static BeePollinationGoal start(TestBee bee) {
        bee.setPollinationCooldown(0);
        bee.setPosition(0.5D, 65.5D, 0.5D);
        bee.setFlowerPos(FLOWER);
        BeePollinationGoal goal = new BeePollinationGoal(bee);
        goal.startExecuting();
        return goal;
    }

    private static void tick(TestBee bee, BeePollinationGoal goal) {
        goal.updateTask();
        bee.ticksExisted++;
    }

    private static final class TestBee extends EntityResourcefulBee {
        final ScriptRandom script = new ScriptRandom();
        int sounds, clears;

        TestBee() { this(new TestWorld(FLOWER)); }
        TestBee(World world) { this(world, coal); }
        TestBee(World world, BeeDefinition beeDefinition) { super(world, beeDefinition); }
        @Override public Random getRNG() { return script == null ? super.getRNG() : script; }
        @Override public void playSound(SoundEvent sound, float volume, float pitch) {
            assertSame(BeeSounds.POLLINATE, sound);
            assertEquals(1F, volume, 0F);
            assertEquals(1F, pitch, 0F);
            ++sounds;
        }
        @Override protected PathNavigate createNavigator(World world) {
            return new PathNavigateFlying(this, world) {
                @Override public boolean tryMoveToXYZ(double x, double y, double z, double speed) { return false; }
                @Override public void clearPath() { super.clearPath(); ++clears; }
            };
        }
    }

    private static final class ScriptRandom extends Random {
        final List<String> reads = new ArrayList<>();
        final Deque<Float> values = new ArrayDeque<>();
        boolean retarget;
        @Override public int nextInt(int bound) { reads.add("int" + bound); return retarget ? 0 : 1; }
        @Override public float nextFloat() { reads.add("float"); return values.isEmpty() ? 0F : values.remove(); }
    }

    private static class TestWorld extends World {
        private final List<BlockPos> flowers;

        TestWorld(BlockPos... flowers) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "block-pollination"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            this.flowers = Arrays.asList(flowers);
        }
        @Override public IBlockState getBlockState(BlockPos pos) {
            return (flowers.contains(pos) ? Blocks.COAL_BLOCK : Blocks.AIR).getDefaultState();
        }
        @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return flowers.contains(pos); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
