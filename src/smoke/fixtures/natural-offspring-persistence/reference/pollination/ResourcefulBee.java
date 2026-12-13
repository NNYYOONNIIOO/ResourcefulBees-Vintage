package com.teamresourceful.resourcefulbees.common.entities.entity;

import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import com.teamresourceful.resourcefulbees.common.entities.pathfinding.BeePathNavigation;
import com.teamresourceful.resourcefulbees.mixin.common.BeeEntityAccessor;
import com.teamresourceful.resourcefulbees.mixin.common.BeeInvoker;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Supplies only the mixin and species-data calls needed by the unchanged donor goal. */
public final class ResourcefulBee extends Bee implements BeeEntityAccessor, BeeInvoker {
    private static final Field FLOWER_COOLDOWN = field("remainingCooldownBeforeLocatingNewFlower");
    private static final Method SET_FLAG = flagSetter();
    private final ModBeePollinateGoal goal = new ModBeePollinateGoal(this);
    private final FlowerData core;
    private final boolean assisted;
    private RandomSource probeRandom;
    public int entityFlower;
    public int completions;
    public BlockPos completedFlower;

    public ResourcefulBee(Level level) { this(level, false); }

    public ResourcefulBee(Level level, boolean assisted) {
        this(level, assisted, new Coal());
    }

    public static ResourcefulBee forPigFlowers(Level level) {
        return new ResourcefulBee(level, false, new PigFlower());
    }

    private ResourcefulBee(Level level, boolean assisted, FlowerData core) {
        super(EntityTypes.BEE, level);
        this.assisted = assisted;
        this.core = core;
        // The donor replaces the superclass' pollination goal so BeeLookControl observes its real state.
        try { field("beePollinateGoal").set(this, new FakePollinateGoal()); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48.0D);
        getAttribute(Attributes.FLYING_SPEED).setBaseValue(0.6D);
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.3D);
        getNavigation().updatePathfinderMaxVisitedNodes();
        refreshDimensions();
        setNoGravity(true);
        setPersistenceRequired();
        goalSelector.removeAllGoals(other -> true);
        targetSelector.removeAllGoals(other -> true);
        // The pig witness drives the same goal explicitly, without a selector tick.
        if (!core.hasEntityFlower()) goalSelector.addGoal(4, goal);
        getRandom().setSeed(602L);
    }

    public static ResourcefulBee forStartSearch(Level level, boolean entity) {
        ResourcefulBee bee = entity ? forPigFlowers(level) : new ResourcefulBee(level);
        if (entity) bee.goalSelector.addGoal(4, bee.goal);
        return bee;
    }

    public void setProbeRandom(RandomSource random) { probeRandom = random; }

    @Override public RandomSource getRandom() { return probeRandom == null ? super.getRandom() : probeRandom; }

    @Override protected PathNavigation createNavigation(Level level) {
        return new BeePathNavigation(this, level, () -> !pollinating());
    }

    @Override protected EntityDimensions getDefaultDimensions(Pose pose) {
        return EntityDimensions.scalable(0.7F, 0.6F);
    }

    public boolean pollinating() { return goal != null && goal.isPollinating(); }
    public ModBeePollinateGoal pollinationGoal() { return goal; }
    public FlowerData getCoreData() { return core; }
    public boolean beekeeperInRange() { return assisted; }
    public boolean isFlowerValid(BlockPos pos) {
        if (core.hasEntityFlower()) return level().getEntity(entityFlower) != null;
        return core.isBlockFlower(level().getBlockState(pos));
    }
    @Override public int getRemainingCooldownBeforeLocatingNewFlower() {
        try { return FLOWER_COOLDOWN.getInt(this); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }

    @Override public void setRemainingCooldownBeforeLocatingNewFlower(int ticks) {
        try { FLOWER_COOLDOWN.setInt(this, ticks); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }

    @Override public void callSetFlag(int mask, boolean enabled) {
        try { SET_FLAG.invoke(this, mask, enabled); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    public void pollinationComplete(BlockPos flower) {
        ++completions;
        completedFlower = flower;
    }

    private static Field field(String name) {
        try {
            Field result = Bee.class.getDeclaredField(name);
            result.setAccessible(true);
            return result;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    private static Method flagSetter() {
        try {
            Method result = Bee.class.getDeclaredMethod("setFlag", int.class, boolean.class);
            result.setAccessible(true);
            return result;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    private final class FakePollinateGoal extends BeePollinateGoal {
        @Override public boolean isPollinating() { return pollinating(); }
        @Override public void stopPollinating() { goal.stopPollinating(); }
    }

    public interface FlowerData {
        boolean hasBlockFlowers();
        boolean hasEntityFlower();
        boolean isBlockFlower(BlockState state);
        boolean isEntityFlower(EntityType<?> type);
    }

    public static final class Coal implements FlowerData {
        public boolean hasBlockFlowers() { return true; }
        public boolean hasEntityFlower() { return false; }
        public boolean isBlockFlower(BlockState state) { return state.is(Blocks.COAL_BLOCK); }
        public boolean isEntityFlower(EntityType<?> type) { return false; }
    }

    private static final class PigFlower implements FlowerData {
        public boolean hasBlockFlowers() { return false; }
        public boolean hasEntityFlower() { return true; }
        public boolean isBlockFlower(BlockState state) { return false; }
        public boolean isEntityFlower(EntityType<?> type) { return type == EntityTypes.PIG; }
    }
}
