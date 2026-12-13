package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.profiler.Profiler;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;

public class ResourcefulBeeFloatGoalCadenceTest {
    private static final int JUMP = 4;

    @Test public void sixEvenIdWaterEntriesStartOnDonorTicksWithoutMovingOtherGoalClocks() {
        int[] firstStarts = {8, 8, 10, 10, 12, 12};
        for (int lane = 0; lane < firstStarts.length; lane++) {
            Fixture f = new Fixture(41002 + 2 * lane);
            Fixture.TraceGoal forge = f.addForgeGoal(8, 2);
            f.flower.eligible = true;
            for (int age = 1; age <= 16; age++) {
                forge.eligible = age >= 7;
                f.tick(age, age >= 7 + lane);
            }
            assertEquals("float lane " + lane, asList(firstStarts[lane]), f.floating.starts);
            assertEquals(asList(1, 2, 4, 6, 8, 10, 12, 14, 16), f.flower.updates);
            assertEquals(asList(1, 4, 7), forge.startChecks);
            assertEquals(asList(7, 8, 9, 10, 11, 12, 13, 14, 15, 16), forge.updates);
        }
    }

    @Test public void runningFloatUpdatesOncePerTickAndDefersDryContinuationUntilSelection() {
        Fixture f = new Fixture(41012);
        for (int age = 1; age <= 23; age++) f.tick(age, age >= 12 && age <= 20);
        assertEquals(asList(12), f.floating.starts);
        assertEquals(asList(14, 16, 18, 20, 22), f.floating.continuationChecks);
        // Tick 21 is dry but only updates already-running goals. This does not model a ground jump.
        assertEquals(asList(12, 13, 14, 15, 16, 17, 18, 19, 20, 21), f.floating.updates);
        assertEquals(asList(22), f.floating.stops);
    }

    @Test public void oddIdMovesBothSelectionEdgesButDoesNotSkipTheRunningUpdate() {
        Fixture f = new Fixture(41013);
        for (int age = 1; age <= 12; age++) f.tick(age, age == 8 || age == 9);
        assertEquals(asList(9), f.floating.starts);
        assertEquals(asList(11), f.floating.continuationChecks);
        assertEquals(asList(9, 10), f.floating.updates);
        assertEquals(asList(11), f.floating.stops);
    }

    @Test public void floatCannotTakeAnOccupiedOrDisabledJumpFlag() {
        Fixture f = new Fixture(41002);
        Fixture.TraceGoal owner = f.addForgeGoal(1, JUMP);
        owner.eligible = true;
        f.tick(1, false);
        f.tick(2, true); // The higher-priority JUMP goal still owns the flag.
        f.tasks.removeTask(owner);
        f.tasks.disableControlFlag(JUMP);
        f.tick(3, true);
        f.tick(4, true); // The selector's control flag, not the water predicate, blocks entry.
        f.tasks.enableControlFlag(JUMP);
        f.tick(5, true); // Re-enabling does not cause a start on a light tick.
        f.tick(6, true);
        assertEquals(asList(1), owner.starts);
        assertEquals(asList(1, 6), f.floating.startChecks);
        assertEquals(asList(6), f.floating.starts);
    }

    private static final class Fixture {
        private int age;
        final TraceGoal flower = new TraceGoal(1);
        final TraceGoal floating = new TraceGoal(JUMP);
        final ResourcefulBeeGoalTasks tasks;

        Fixture(int id) {
            tasks = new ResourcefulBeeGoalTasks(new Profiler(),
                    () -> ResourcefulBeeGoalTasks.isDonorSelectionTick(age, id),
                    action -> action == flower, action -> action == floating);
            tasks.addTask(4, flower);
            tasks.addTask(10, floating);
        }

        TraceGoal addForgeGoal(int priority, int controlBits) {
            TraceGoal goal = new TraceGoal(controlBits);
            tasks.addTask(priority, goal);
            return goal;
        }

        void tick(int age, boolean floatEligible) {
            this.age = age;
            floating.eligible = floatEligible;
            tasks.onUpdateTasks();
        }

        final class TraceGoal extends EntityAIBase {
            final List<Integer> startChecks = new ArrayList<>(), continuationChecks = new ArrayList<>();
            final List<Integer> starts = new ArrayList<>(), stops = new ArrayList<>(), updates = new ArrayList<>();
            boolean eligible;

            TraceGoal(int controlBits) { setMutexBits(controlBits); }
            @Override public boolean shouldExecute() { startChecks.add(age); return eligible; }
            @Override public boolean shouldContinueExecuting() { continuationChecks.add(age); return eligible; }
            @Override public void startExecuting() { starts.add(age); }
            @Override public void resetTask() { stops.add(age); }
            @Override public void updateTask() { updates.add(age); }
        }
    }
}
