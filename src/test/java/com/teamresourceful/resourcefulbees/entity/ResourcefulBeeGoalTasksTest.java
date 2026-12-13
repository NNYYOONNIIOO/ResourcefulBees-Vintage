package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.profiler.Profiler;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

public class ResourcefulBeeGoalTasksTest {
    @Test public void donorClockUsesAgeAndIdWithoutChangingForgeGoalChecks() {
        Fixture f = new Fixture(2);
        Fixture.Trace unrelated = f.goal("unrelated", 0);
        f.tasks.addTask(9, unrelated);
        f.tick(1, 1); // Both clocks may consider a new task, but the pollination roll fails.
        f.pollination.ready = true;
        f.tick(2, 8);
        assertEquals(asList(1, 2), f.pollination.checks);
        assertEquals(asList(2, 4, 6, 8), f.pollination.updates);
        assertEquals(asList(1, 4, 7), unrelated.checks);
        assertTrue(ResourcefulBeeGoalTasks.isDonorSelectionTick(1, 3));
        assertFalse(ResourcefulBeeGoalTasks.isDonorSelectionTick(2, 3));
        assertTrue(ResourcefulBeeGoalTasks.isDonorSelectionTick(3, 3));
    }

    @Test public void knownFlowerCanReplaceDefaultWanderOnTheDonorClock() {
        Fixture f = new Fixture(3);
        Fixture.Trace knownFlower = f.donorGoal("known flower", 1);
        Fixture.Trace wander = f.donorGoal("default wander", 1);
        f.tasks.addTask(7, knownFlower);
        f.tasks.addTask(9, wander);
        wander.ready = true;
        f.tick(1, 2);
        assertEquals(asList(1), wander.checks);
        assertEquals(asList(1), wander.updates);
        assertEquals(asList(1), knownFlower.checks);

        knownFlower.ready = true;
        f.events.clear();
        f.tick(3, 4);
        assertEquals(asList("stop default wander", "start known flower", "tick known flower"), f.events);
        assertEquals(asList(1, 3), knownFlower.checks);
        assertEquals(asList(3), knownFlower.updates);
        assertEquals(asList(1), wander.checks);
    }

    @Test public void lightForgeTickCanReplaceWanderBeforeStartingPollination() {
        Fixture f = new Fixture(2);
        Fixture.Trace wander = f.goal("wander", 1);
        wander.ready = true;
        f.tasks.addTask(9, wander);
        f.tick(1, 1);
        f.events.clear();
        f.pollination.ready = true;
        f.tick(2, 3);
        assertEquals(asList("stop wander", "start pollination", "tick pollination"), f.events);
        assertTrue(f.tasks.taskEntries.stream().anyMatch(entry -> entry.action == wander && !entry.using));
    }

    @Test public void runningEqualPriorityAndDisabledMoveBlockTheEligibilityRoll() {
        Fixture f = new Fixture(2);
        Fixture.Trace equal = f.goal("equal", 1);
        equal.ready = true;
        f.tasks.addTask(4, equal);
        f.tick(1, 1);
        f.pollination.checks.clear();
        f.pollination.ready = true;
        f.tick(2, 4);
        assertTrue(f.pollination.checks.isEmpty());
        f.tasks.removeTask(equal);
        f.tasks.disableControlFlag(1);
        f.tick(5, 6);
        assertTrue(f.pollination.checks.isEmpty());
        f.tasks.enableControlFlag(1);
        f.tick(7, 8);
        assertEquals(asList(8), f.pollination.updates);
    }

    @Test public void nonInterruptibleLowerMoveOwnerPreventsAttemptAndHigherOwnerPreemptsBeforeUpdating() {
        Fixture f = new Fixture(2);
        Fixture.Trace blocked = f.goal("blocked", 1);
        blocked.ready = true;
        blocked.interruptible = false;
        f.tasks.addTask(9, blocked);
        f.tick(1, 1);
        f.pollination.checks.clear();
        f.pollination.ready = true;
        f.tick(2, 2);
        assertTrue(f.pollination.checks.isEmpty());
        f.tasks.removeTask(blocked);
        Fixture.Trace hive = f.goal("hive", 1);
        f.tasks.addTask(1, hive);
        f.tick(3, 5);
        assertEquals(asList(4), f.pollination.updates);
        hive.ready = true;
        f.tick(6, 6);
        f.events.clear();
        f.tick(7, 8);
        assertEquals(asList("stop pollination", "start hive", "tick hive", "tick hive"), f.events);
        assertEquals(asList(4, 6), f.pollination.updates);
    }

    private static final class Fixture {
        final List<String> events = new ArrayList<>();
        final List<Trace> donorGoals = new ArrayList<>();
        final Trace pollination = donorGoal("pollination", 1);
        final ResourcefulBeeGoalTasks tasks;
        int age;

        Fixture(int id) {
            tasks = new ResourcefulBeeGoalTasks(new Profiler(), () -> ResourcefulBeeGoalTasks.isDonorSelectionTick(age, id),
                    donorGoals::contains);
            tasks.addTask(4, pollination);
        }

        Trace goal(String name, int flags) { return new Trace(name, flags); }

        Trace donorGoal(String name, int flags) {
            Trace trace = goal(name, flags);
            donorGoals.add(trace);
            return trace;
        }

        void tick(int first, int last) {
            for (age = first; age <= last; age++) tasks.onUpdateTasks();
        }

        private final class Trace extends EntityAIBase {
            final String name;
            final List<Integer> checks = new ArrayList<>(), updates = new ArrayList<>();
            boolean ready, interruptible = true;

            Trace(String name, int flags) { this.name = name; setMutexBits(flags); }
            @Override public boolean shouldExecute() { checks.add(age); return ready; }
            @Override public boolean shouldContinueExecuting() { return true; }
            @Override public boolean isInterruptible() { return interruptible; }
            @Override public void startExecuting() { events.add("start " + name); }
            @Override public void resetTask() { events.add("stop " + name); }
            @Override public void updateTask() { updates.add(age); events.add("tick " + name); }
        }
    }
}
