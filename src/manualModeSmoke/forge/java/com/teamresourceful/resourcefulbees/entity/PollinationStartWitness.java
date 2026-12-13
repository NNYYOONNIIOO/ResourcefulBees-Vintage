package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationStartTrace;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationStartTrace.Scenario;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Run actual registered Resourceful Bees through Forge AI, without calling their goal methods. */
final class PollinationStartWitness {
    private static final Field RANDOM = ObfuscationReflectionHelper.findField(Entity.class, "field_70146_Z");
    private static final Field UPDATES = updatesField();
    private final List<Visit> visits = new ArrayList<>();
    private final Map<String, PollinationStartTrace> results = new TreeMap<>();
    private int ticks;

    PollinationStartWitness(WorldServer world, BlockPos base) {
        world.setWorldTime(6000);
        for (Scenario scenario : PollinationStartTrace.SCENARIOS) {
            visits.add(new Visit(world, base.up(visits.size() * 6), scenario));
        }
    }

    boolean observe(List<String> rows) {
        if (++ticks > PollinationStartTrace.TICKS + 5) throw new AssertionError("Loaded bees did not run each tick");
        for (Visit visit : visits) if (!results.containsKey(visit.name) && visit.observe()) {
            results.put(visit.name, visit.trace);
            visit.bee.setDead();
            if (visit.pig != null) visit.pig.setDead();
        }
        if (results.size() != visits.size()) return false;
        rows.add(PollinationStartTrace.PREFIX + new Gson().toJson(results));
        return true;
    }

    private static final class Visit {
        final String name;
        final EntityResourcefulBee bee;
        final BeePollinationGoal goal;
        final EntityPig pig;
        final BlockPos candidate, stale;
        final PollinationStartTrace trace;

        Visit(WorldServer world, BlockPos base, Scenario scenario) {
            name = scenario.name;
            candidate = base.add(2, 1, 0);
            stale = base.add(3, 1, 1);
            for (int x = -1; x <= 5; x++) for (int y = 0; y <= 4; y++) for (int z = -2; z <= 2; z++) {
                boolean wall = x == -1 || x == 5 || y == 0 || y == 4 || Math.abs(z) == 2;
                world.setBlockState(base.add(x, y, z), (wall ? Blocks.STONE : Blocks.AIR).getDefaultState(), 2);
            }
            if (scenario.entity) {
                pig = new EntityPig(world);
                pig.setNoAI(true);
                pig.setNoGravity(true);
                pig.setLocationAndAngles(candidate.getX() + 0.5D, candidate.getY(), candidate.getZ() + 0.5D, 0F, 0F);
                if (!world.spawnEntity(pig)) throw new AssertionError("Could not spawn flower pig");
            } else {
                pig = null;
                if (scenario.candidate) world.setBlockState(candidate, Blocks.COAL_BLOCK.getDefaultState(), 2);
            }
            EntityResourcefulBee created;
            do {
                created = (EntityResourcefulBee) EntityList.createEntityByIDFromName(scenario.entity
                        ? PortContent.id("manual_mode_entity_bee") : PortContent.COAL_BEE, world);
                if (created == null) throw new AssertionError("Missing registered bee for " + name);
            } while ((created.getEntityId() & 1) != scenario.parity);
            bee = created;
            trace = new PollinationStartTrace(bee.getEntityId(), scenario);
            if (bee.usesEntityFlowers() != scenario.entity || bee.hasNectar()) throw new AssertionError("Wrong starting bee: " + name);
            goal = bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(BeePollinationGoal.class::isInstance)
                    .map(BeePollinationGoal.class::cast).findFirst().orElseThrow(AssertionError::new);
            // The goal stays at its actual priority in the live Forge task selector.
            bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(action -> action != goal)
                    .collect(Collectors.toList()).forEach(bee.tasks::removeTask);
            bee.enablePersistence();
            bee.setNoGravity(true);
            bee.setLocationAndAngles(base.getX() + 0.5D, base.getY() + 2.5D, base.getZ() + 0.5D, 0F, 0F);
            bee.ticksExisted = scenario.age;
            bee.setPollinationCooldown(scenario.cooldown);
            if (scenario.cached) bee.setFlowerPos(scenario.validCache() ? candidate : stale);
            try {
                RANDOM.set(bee, new Random(602L) {
                    @Override public float nextFloat() {
                        Float roll = trace.startRoll(BeePollinationGoal.class.getName(), "shouldExecute", "func_75250_a");
                        return roll == null ? super.nextFloat() : roll;
                    }
                });
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
            if (!world.spawnEntity(bee) || world.getEntityByID(bee.getEntityId()) != bee) throw new AssertionError("Could not spawn " + name);
            observe();
        }

        boolean observe() {
            if (!bee.isEntityAlive() || bee.hasNectar()) throw new AssertionError("Wrong starting bee state: " + name);
            BlockPos flower = bee.getFlowerPos();
            String address = flower == null ? "none" : flower.equals(candidate) ? "candidate" : flower.equals(stale) ? "stale" : "other";
            try { return trace.observe(bee.ticksExisted, bee.pollinationCooldown(), address, bee.isPollinating(), UPDATES.getInt(goal)); }
            catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        }
    }

    private static Field updatesField() {
        try {
            Field field = BeePollinationGoal.class.getDeclaredField("elapsed");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException error) { throw new IllegalStateException(error); }
    }
}
