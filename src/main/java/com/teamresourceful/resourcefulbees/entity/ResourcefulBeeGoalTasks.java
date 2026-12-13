package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.profiler.Profiler;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Uses the 26.3 selector clock for selected resource bee goals and retains Forge's clock for the rest. */
final class ResourcefulBeeGoalTasks extends EntityAITasks {
    private final Profiler profiler;
    private final BooleanSupplier donorTick;
    private final Predicate<EntityAIBase> usesDonorClock;
    private final Predicate<EntityAIBase> ticksBetweenDonorSelections;
    private final Set<EntityAITaskEntry> running = new LinkedHashSet<>();
    private int forgeTick;

    ResourcefulBeeGoalTasks(Profiler profiler, BooleanSupplier donorTick, Predicate<EntityAIBase> usesDonorClock) {
        this(profiler, donorTick, usesDonorClock, action -> false);
    }

    ResourcefulBeeGoalTasks(Profiler profiler, BooleanSupplier donorTick, Predicate<EntityAIBase> usesDonorClock,
                            Predicate<EntityAIBase> ticksBetweenDonorSelections) {
        super(profiler);
        this.profiler = profiler;
        this.donorTick = donorTick;
        this.usesDonorClock = usesDonorClock.or(ticksBetweenDonorSelections);
        this.ticksBetweenDonorSelections = ticksBetweenDonorSelections;
    }

    static void install(EntityResourcefulBee bee) {
        ResourcefulBeeGoalTasks tasks = new ResourcefulBeeGoalTasks(bee.world.profiler,
                () -> isDonorSelectionTick(bee.ticksExisted, bee.getEntityId()),
                action -> action instanceof BeePollinationGoal || action instanceof BeeKnownFlowerGoal
                        || action instanceof BeeWanderGoal,
                BeeFloatingGoal.class::isInstance);
        // initEntityAI runs in the server-side constructor; no entity or goal can have ticked yet.
        // Copy any registrations already supplied by integrations before replacing the private clock.
        tasks.taskEntries.addAll(bee.tasks.taskEntries);
        try { GoalField.TASKS.set(bee, tasks); }
        catch (IllegalAccessException e) { throw new IllegalStateException("Could not install the resource bee goal selector", e); }
    }

    static boolean isDonorSelectionTick(int age, int id) { return age <= 1 || ((age + id) & 1) == 0; }

    @Override public void removeTask(EntityAIBase task) {
        // Forge clears the entry's using flag, runs its reset callback and removes the registration.
        super.removeTask(task);
        running.removeIf(entry -> entry.action == task);
    }

    @Override public void onUpdateTasks() {
        final boolean forgeSelection = forgeTick++ % 3 == 0;
        final boolean donorSelection = donorTick.getAsBoolean();
        profiler.startSection("goalSetup");
        for (Iterator<EntityAITaskEntry> it = running.iterator(); it.hasNext(); ) {
            EntityAITaskEntry entry = it.next();
            boolean donor = usesDonorClock.test(entry.action);
            boolean checkContinuation = donor ? donorSelection : !forgeSelection;
            if (checkContinuation && ((donor && isControlFlagDisabled(entry.action.getMutexBits()))
                    || !entry.action.shouldContinueExecuting())) {
                reset(entry);
                it.remove();
            }
        }
        for (EntityAITaskEntry entry : taskEntries) {
            if (usesDonorClock.test(entry.action)) {
                if (donorSelection) tryStartDonorGoal(entry);
            } else if (forgeSelection) {
                if (entry.using) {
                    if (!canUse(entry) || !entry.action.shouldContinueExecuting()) stop(entry);
                } else if (canUse(entry) && entry.action.shouldExecute()) {
                    stopDisplacedGoals(entry);
                    start(entry);
                }
            }
        }
        profiler.endSection();

        if (!running.isEmpty()) {
            profiler.startSection("goalTick");
            for (EntityAITaskEntry entry : running) {
                EntityAIBase action = entry.action;
                // FloatGoal requiresUpdateEveryTick: tick it even when selection/continuation is skipped.
                if (donorSelection || ticksBetweenDonorSelections.test(action) || !usesDonorClock.test(action)) {
                    action.updateTask();
                }
            }
            profiler.endSection();
        }
    }

    private void tryStartDonorGoal(EntityAITaskEntry candidate) {
        if (candidate.using || isControlFlagDisabled(candidate.action.getMutexBits())) return;
        for (EntityAITaskEntry entry : running) {
            if (conflicts(candidate, entry) && (entry.priority <= candidate.priority || !entry.action.isInterruptible())) return;
        }
        if (!candidate.action.shouldExecute()) return;
        stopDisplacedGoals(candidate);
        start(candidate);
    }

    private void stopDisplacedGoals(EntityAITaskEntry candidate) {
        boolean donor = usesDonorClock.test(candidate.action);
        for (Iterator<EntityAITaskEntry> it = running.iterator(); it.hasNext(); ) {
            EntityAITaskEntry entry = it.next();
            if (!conflicts(candidate, entry) || (!donor && !usesDonorClock.test(entry.action))) continue;
            reset(entry);
            it.remove();
        }
    }

    private boolean canUse(EntityAITaskEntry candidate) {
        if (running.isEmpty()) return true;
        if (isControlFlagDisabled(candidate.action.getMutexBits())) return false;
        for (EntityAITaskEntry entry : running) {
            if (entry == candidate) continue;
            if (candidate.priority >= entry.priority ? conflicts(candidate, entry) : !entry.action.isInterruptible()) return false;
        }
        return true;
    }

    private static boolean conflicts(EntityAITaskEntry first, EntityAITaskEntry second) {
        return (first.action.getMutexBits() & second.action.getMutexBits()) != 0;
    }

    private void start(EntityAITaskEntry entry) {
        entry.using = true;
        entry.action.startExecuting();
        running.add(entry);
    }

    private void stop(EntityAITaskEntry entry) {
        reset(entry);
        running.remove(entry);
    }

    private static void reset(EntityAITaskEntry entry) {
        entry.using = false;
        entry.action.resetTask();
    }

    private static final class GoalField {
        // Both dev launch and the release FMLAT remove final before the first resource bee is constructed.
        private static final Field TASKS = ReflectionHelper.findField(EntityLiving.class, new String[]{"tasks", "field_70714_bg"});
    }
}
