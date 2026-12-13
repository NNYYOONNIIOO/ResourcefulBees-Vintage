package com.teamresourceful.resourcefulbees.common.entities.entity;

import com.teamresourceful.resourcefulbees.common.entities.goals.BeeWanderGoal;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import com.teamresourceful.resourcefulbees.common.entities.pathfinding.BeePathNavigation;
import com.teamresourceful.resourcefulbees.mixin.common.BeeEntityAccessor;
import com.teamresourceful.resourcefulbees.mixin.common.BeeInvoker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Adapter for pinned server without NeoForge. The pollinator, idle wander and path planner compile from donor. */
public final class ResourcefulBee extends Bee implements BeeEntityAccessor, BeeInvoker {
    private static final Field FLOWER_COOLDOWN = field("remainingCooldownBeforeLocatingNewFlower");
    private static final Field POLLINATE = field("beePollinateGoal");
    private static final Field KNOWN_FLOWER = field("goToKnownFlowerGoal");
    private static final Method SET_FLAG = method("setFlag", int.class, boolean.class);
    private final ModBeePollinateGoal pollination = new ModBeePollinateGoal(this);
    private final BeeWanderGoal wander = new BeeWanderGoal(this);
    public int entityFlower;
    private int completions;
    private BlockPos completedFlower;

    public ResourcefulBee(Level level) {
        super(EntityTypes.BEE, level);
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48D);
        getAttribute(Attributes.FLYING_SPEED).setBaseValue(0.6D);
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.3D);
        getNavigation().updatePathfinderMaxVisitedNodes();
        refreshDimensions();
        // Do not set noGravity, velocity, controller state, or onGround; this is a freshly spawned bee.
        setPersistenceRequired();
        goalSelector.removeAllGoals(other -> true);
        targetSelector.removeAllGoals(other -> true);
        try {
            POLLINATE.set(this, new PollinateBridge());
            goalSelector.addGoal(4, pollination);
            goalSelector.addGoal(7, (Goal) KNOWN_FLOWER.get(this));
            goalSelector.addGoal(9, wander);
            goalSelector.addGoal(10, new FloatGoal(this));
        } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }

    @Override protected PathNavigation createNavigation(Level level) {
        return new BeePathNavigation(this, level, () -> !visiting());
    }

    @Override protected EntityDimensions getDefaultDimensions(Pose pose) {
        return EntityDimensions.scalable(0.7F, 0.6F);
    }

    @Override public boolean isHiveValid() {
        var hive = getHivePos();
        return hive != null && level().getBlockEntity(hive) instanceof BeehiveBlockEntity;
    }

    public void assignCoalBlock(BlockPos pos) {
        if (!isFlowerValid(pos)) throw new IllegalArgumentException("Not a coal flower: " + pos);
        // HoneyDipperItem.setFlowerPosition: stop via the bridge, then save the clicked block.
        try {
            var bridge = (BeePollinateGoal) POLLINATE.get(this);
            if (bridge.isPollinating()) bridge.stopPollinating();
        } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        setSavedFlowerPos(pos);
    }

    public boolean visiting() { return pollination != null && pollination.isPollinating(); }
    public ModBeePollinateGoal pollinationGoal() { return pollination; }
    public int completions() { return completions; }
    public BlockPos completedFlower() { return completedFlower; }
    public String moveGoal() {
        return goalSelector.getAvailableGoals().stream()
                .filter(w -> w.isRunning() && w.getFlags().contains(Goal.Flag.MOVE))
                .map(w -> w.getGoal().getClass().getSimpleName()).findFirst().orElse(null);
    }
    public boolean beekeeperInRange() { return false; }
    public boolean isFlowerValid(BlockPos pos) { return getCoreData().isBlockFlower(level().getBlockState(pos)); }
    public Coal getCoreData() { return Coal.INSTANCE; }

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
        completions++;
        completedFlower = flower;
    }

    private static Field field(String name) {
        try {
            var result = Bee.class.getDeclaredField(name);
            result.setAccessible(true);
            return result;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    private static Method method(String name, Class<?>... types) {
        try {
            var result = Bee.class.getDeclaredMethod(name, types);
            result.setAccessible(true);
            return result;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    private final class PollinateBridge extends BeePollinateGoal {
        @Override public boolean isPollinating() { return visiting(); }
        @Override public void stopPollinating() { pollination.stopPollinating(); }
    }

    public enum Coal {
        INSTANCE;
        public boolean hasBlockFlowers() { return true; }
        public boolean hasEntityFlower() { return false; }
        public boolean isBlockFlower(BlockState state) { return state.is(Blocks.COAL_BLOCK); }
        public boolean isEntityFlower(EntityType<?> type) { return false; }
    }
}
