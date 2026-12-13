package com.teamresourceful.resourcefulbees.smoke.naturalbreed;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityAIPanic;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Controlled geometry around the real registered goal and the real integrated server scheduler. */
final class CourtshipTimingChecks {
    private static final int FIRST_ATTEMPT_OFFSET = 58;
    private static final int LAST_ATTEMPT_OFFSET = 118;
    private static final int STOP_OFFSET = 120;
    private static final int CLEAR_LOVE_OFFSET = 19; // intentionally not a courtship update

    private enum Scenario {
        EARLIEST(2.5, 66), STRICT_DISTANCE(3.0, 124), LAST_CHANCE(3.0, 124),
        INITIATOR_LOSES_LOVE(2.5, 66), PARTNER_LOSES_LOVE(2.5, 66),
        EXACT_SEARCH_RANGE(8.0, 12), OUTSIDE_SEARCH_RANGE(8.125, 12),
        PANICKING_CANDIDATE(2.5, 32), PARTNER_STARTS_PANIC(2.5, 32);

        final double separation;
        final int timeout;

        Scenario(double separation, int timeout) {
            this.separation = separation;
            this.timeout = timeout;
        }
    }

    private final Scenario[] scenarios = Scenario.values();
    final List<Trace> results = new ArrayList<>();
    private Trial trial;

    boolean tick(WorldServer world, BlockPos base, TickEvent.Phase phase) {
        if (phase == TickEvent.Phase.START) {
            if (trial != null) trial.beforeTick();
        } else if (trial == null) {
            trial = new Trial(world, base, scenarios[results.size()]);
            results.add(trial.trace);
        } else if (trial.afterTick()) {
            trial.close();
            trial = null;
        }
        return trial == null && results.size() == scenarios.length;
    }

    void onBaby(BabyEntitySpawnEvent event) {
        if (trial != null) trial.record(event);
    }

    boolean passed() {
        return results.size() == scenarios.length && results.stream().allMatch(result -> result.failures.isEmpty());
    }

    private static final class Trial {
        final Trace trace;
        final Scenario scenario;
        final WorldServer world;
        final EntityPlayerMP player;
        final EntityResourcefulBee initiator, partner;
        final EntityAITasks.EntityAITaskEntry breed, panicEntry;
        final TestPanic panic;
        final int initialAge;
        final double x, y, z;
        UUID cancelledChild;

        Trial(WorldServer world, BlockPos base, Scenario scenario) {
            this.world = world;
            this.player = (EntityPlayerMP) world.playerEntities.get(0);
            this.scenario = scenario;
            this.trace = new Trace(scenario);
            x = base.getX() + 0.5;
            y = base.getY() + 1.25;
            z = base.getZ() + 0.5;
            initiator = spawn(world, "coal_bee", x, y, z);
            partner = spawn(world, "skeleton_bee", x + scenario.separation, y, z);
            // Keep one real goal and the 1.12 scheduler. No partner can initiate in reverse;
            // movement is measured in the unmasked controls, not in these timing discriminators.
            EntityAITasks.EntityAITaskEntry found = null;
            for (EntityAITasks.EntityAITaskEntry entry : new ArrayList<>(initiator.tasks.taskEntries)) {
                if (entry.action.getClass().getSimpleName().equals("BeeBreedGoal")) {
                    require(found == null, "Duplicate registered breeding task");
                    found = entry;
                } else initiator.tasks.removeTask(entry.action);
            }
            require(found != null && !initiator.isAIDisabled(), "Missing enabled breeding goal");
            breed = found;
            if (scenario == Scenario.PANICKING_CANDIDATE || scenario == Scenario.PARTNER_STARTS_PANIC) {
                for (EntityAITasks.EntityAITaskEntry entry : new ArrayList<>(partner.tasks.taskEntries)) {
                    partner.tasks.removeTask(entry.action);
                }
                panic = new TestPanic(partner);
                panic.requested = scenario == Scenario.PANICKING_CANDIDATE;
                partner.tasks.addTask(0, panic);
                panicEntry = partner.tasks.taskEntries.iterator().next();
                require(panicEntry.action == panic, "Wrong fixture panic entry");
            } else {
                panic = null;
                panicEntry = null;
                partner.setNoAI(true);
            }
            if (scenario != Scenario.PANICKING_CANDIDATE) initiator.setInLove(player);
            partner.setInLove(player);
            require(partner.isInLove() && (initiator.isInLove() || scenario == Scenario.PANICKING_CANDIDATE),
                    "Could not arm the trial parents");
            initialAge = initiator.ticksExisted;
        }

        void beforeTick() {
            int offset = ++trace.worldTicks - trace.firstActive;
            if (scenario == Scenario.PANICKING_CANDIDATE && trace.worldTicks == 5) {
                require(panicEntry.using, "Fixture never started the partner's panic goal");
                initiator.setInLove(player);
                require(initiator.isInLove(), "Could not arm the initiator after the target began panicking");
            }
            if (scenario == Scenario.PARTNER_STARTS_PANIC && trace.firstActive >= 0 && offset == 16) {
                panic.requested = true;
            }
            if (trace.firstActive >= 0 && offset == CLEAR_LOVE_OFFSET) {
                if (scenario == Scenario.INITIATOR_LOSES_LOVE) initiator.resetInLove();
                if (scenario == Scenario.PARTNER_LOSES_LOVE) partner.resetInLove();
            }
            double distance = scenario == Scenario.LAST_CHANCE && trace.firstActive >= 0 && offset >= LAST_ATTEMPT_OFFSET
                    ? 2.5 : scenario.separation;
            hold(initiator, x, y, z);
            hold(partner, x + distance, y, z);
        }

        boolean afterTick() {
            if (panicEntry != null && panicEntry.using) {
                if (trace.firstPanic == -1) trace.firstPanic = trace.worldTicks;
                trace.panicWorldTicks++;
            }
            if (breed.using) {
                if (trace.firstActive == -1) trace.firstActive = trace.worldTicks;
            } else if (trace.firstActive >= 0 && trace.firstStop == -1) trace.firstStop = trace.worldTicks;
            if (trace.firstBirth == -1 && trace.worldTicks < scenario.timeout) return false;
            check(initiator.ticksExisted - initialAge == trace.worldTicks, "Subject did not tick once per world tick");
            if (scenario != Scenario.OUTSIDE_SEARCH_RANGE && scenario != Scenario.PANICKING_CANDIDATE) {
                check(trace.firstActive >= 1 && trace.firstActive <= 3, "Did not acquire the in-range target on a Forge selector tick");
            }
            int birthOffset = trace.firstBirth - trace.firstActive;
            int stopOffset = trace.firstStop - trace.firstActive;
            switch (scenario) {
                case EARLIEST:
                case INITIATOR_LOSES_LOVE:
                case LAST_CHANCE:
                    check(trace.births == 1 && trace.correctParents && trace.birthDistanceSq == 6.25,
                            "Expected one Coal -> Skeleton event at d^2=6.25");
                    check(birthOffset == (scenario == Scenario.LAST_CHANCE ? LAST_ATTEMPT_OFFSET : FIRST_ATTEMPT_OFFSET),
                            "Wrong birth tick relative to the first running tick");
                    check(trace.initiatorInLoveAtBirth == (scenario != Scenario.INITIATOR_LOSES_LOVE) && trace.partnerInLoveAtBirth,
                            "Unexpected love state at birth");
                    check(cancelledChild != null && world.getEntityFromUuid(cancelledChild) == null
                                    && !initiator.isInLove() && !partner.isInLove()
                                    && onCooldown(initiator) && onCooldown(partner),
                            "Cancelled Forge event should leave no child and still put both parents on cooldown");
                    break;
                case STRICT_DISTANCE:
                    check(trace.births == 0 && stopOffset == STOP_OFFSET, "Exactly 3 blocks should not breed; a full courtship should stop at +120");
                    break;
                case PARTNER_LOSES_LOVE:
                    check(trace.births == 0 && stopOffset == CLEAR_LOVE_OFFSET + 1, "Loss of partner love did not stop on the next active update");
                    break;
                case EXACT_SEARCH_RANGE:
                    check(trace.births == 0 && trace.firstStop == -1, "Exactly 8 blocks should acquire, not breed");
                    break;
                case OUTSIDE_SEARCH_RANGE:
                    check(trace.births == 0 && trace.firstActive == -1, "Outside the 8-block radius must not acquire");
                    break;
                case PANICKING_CANDIDATE:
                    check(trace.births == 0 && trace.firstActive == -1 && trace.firstPanic >= 1 && trace.firstPanic < 5
                                    && initiator.isInLove() && partner.isInLove() && panicEntry.using,
                            "A loved candidate with a running panic task must not be acquired");
                    break;
                case PARTNER_STARTS_PANIC:
                    check(trace.births == 0 && trace.firstPanic > trace.firstActive && trace.firstStop >= trace.firstPanic
                                    && trace.firstStop <= trace.firstPanic + 2 && initiator.isInLove() && partner.isInLove(),
                            "A retained, loved partner starting a panic task should interrupt courtship on its next update");
                    break;
                default:
                    throw new AssertionError(scenario);
            }
            FMLLog.log.info("[natural breed courtship] {}: first={}, born={}, stopped={}, panic={}, failures={}",
                    scenario, trace.firstActive, trace.firstBirth, trace.firstStop, trace.firstPanic, trace.failures);
            return true;
        }

        void record(BabyEntitySpawnEvent event) {
            if (event.getParentA() != initiator && event.getParentB() != initiator
                    && event.getParentA() != partner && event.getParentB() != partner) return;
            trace.births++;
            if (trace.firstBirth == -1) {
                trace.firstBirth = trace.worldTicks;
                trace.correctParents = event.getParentA() == initiator && event.getParentB() == partner
                        && event.getChild() != null && PortContent.id("wither_bee").equals(EntityList.getKey(event.getChild()));
                trace.initiatorInLoveAtBirth = initiator.isInLove();
                trace.partnerInLoveAtBirth = partner.isInLove();
                trace.birthDistanceSq = initiator.getDistanceSq(partner);
                if (event.getChild() != null) cancelledChild = event.getChild().getUniqueID();
            }
            // Timing probe only. The unmasked control asserts a real successful spawn and XP.
            event.setCanceled(true);
        }

        void close() {
            initiator.setDead();
            partner.setDead();
        }

        private static boolean onCooldown(EntityResourcefulBee bee) {
            int expected = bee.definition().breedDelay();
            return bee.getGrowingAge() >= expected - 1 && bee.getGrowingAge() <= expected;
        }

        private void check(boolean ok, String message) {
            if (!ok) trace.failures.add(message);
        }
    }

    /** Exercise the scheduler's real running-state transition without adding panic to ordinary bees. */
    private static final class TestPanic extends EntityAIPanic {
        boolean requested;

        TestPanic(EntityResourcefulBee bee) { super(bee, 1.0); }
        @Override public boolean shouldExecute() { return requested; }
        @Override public boolean shouldContinueExecuting() { return requested; }
        @Override public void startExecuting() { }
    }

    static final class Trace {
        final String scenario;
        final List<String> failures = new ArrayList<>();
        int worldTicks, births, panicWorldTicks;
        int firstActive = -1, firstBirth = -1, firstStop = -1, firstPanic = -1;
        boolean correctParents, initiatorInLoveAtBirth, partnerInLoveAtBirth;
        double birthDistanceSq;

        Trace(Scenario scenario) { this.scenario = scenario.name(); }
    }

    private static EntityResourcefulBee spawn(WorldServer world, String id, double x, double y, double z) {
        Entity entity = EntityList.createEntityByIDFromName(PortContent.id(id), world);
        require(entity instanceof EntityResourcefulBee, "Missing probe bee " + id);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.enablePersistence();
        bee.setNoGravity(true);
        bee.setLocationAndAngles(x, y, z, 0F, 0F);
        require(world.spawnEntity(bee), "Could not add " + id + " to the integrated world");
        return bee;
    }

    private static void hold(EntityResourcefulBee bee, double x, double y, double z) {
        bee.setPosition(x, y, z);
        bee.motionX = bee.motionY = bee.motionZ = 0.0;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
