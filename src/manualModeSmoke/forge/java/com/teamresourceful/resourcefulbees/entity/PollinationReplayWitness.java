package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationReplayTrace;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationReplayTrace.Case;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityMoveHelper;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

import java.lang.reflect.Field;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Replay the cached-flower approach and hover in a loaded Forge world with real species and controls. */
final class PollinationReplayWitness {
    private static final Field RANDOM = ObfuscationReflectionHelper.findField(Entity.class, "field_70146_Z");
    private static final Field ELAPSED = field("elapsed"), DWELL = field("pollinationTicks"), TARGET = field("nextBlockTarget");
    private final Map<Case, Visit> visits = new EnumMap<>(Case.class);
    private final Map<String, PollinationReplayTrace> results = new TreeMap<>();
    private int ticks;

    PollinationReplayWitness(WorldServer world, BlockPos center) {
        world.setWorldTime(6000);
        BlockPos base = new BlockPos((center.getX() & ~15) + 1, 80, (center.getZ() & ~15) + 1);
        for (Case trial : Case.values()) visits.put(trial, new Visit(world, base.up(trial.ordinal() * 9), trial));
    }

    boolean observe(List<String> rows) {
        if (++ticks > PollinationReplayTrace.LIMIT + 5) throw new AssertionError("Replay bees never finished world ticks");
        for (Map.Entry<Case, Visit> entry : visits.entrySet()) {
            String name = entry.getKey().name().toLowerCase(Locale.ROOT);
            Visit visit = entry.getValue();
            if (!results.containsKey(name) && visit.observe()) {
                results.put(name, visit.trace);
                visit.bee.setDead();
            }
        }
        if (results.size() != visits.size()) return false;
        rows.add(PollinationReplayTrace.PREFIX + new Gson().toJson(results));
        return true;
    }

    private static final class Visit {
        final BlockPos flower;
        final EntityResourcefulBee bee;
        final BeePollinationGoal goal;
        final PollinationReplayTrace trace;

        Visit(WorldServer world, BlockPos flower, Case trial) {
            this.flower = flower;
            // The two engines run in open air around one floating, full-block coal flower.
            for (int x = -1; x <= 14; x++) for (int z = -1; z <= 7; z++) for (int y = -2; y <= 5; y++) {
                world.setBlockState(flower.add(x, y, z), Blocks.AIR.getDefaultState(), 2);
            }
            world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState(), 2);
            EntityResourcefulBee created;
            do {
                created = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
                if (created == null) throw new AssertionError("Missing registered coal bee");
            } while ((created.getEntityId() & 1) != 0);
            bee = created;
            trace = new PollinationReplayTrace(bee.getEntityId(), BeePollinationGoal.class);
            goal = bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(BeePollinationGoal.class::isInstance)
                    .map(BeePollinationGoal.class::cast).findFirst().orElseThrow(AssertionError::new);
            bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(action -> action != goal)
                    .collect(Collectors.toList()).forEach(bee.tasks::removeTask);
            bee.enablePersistence();
            bee.setLocationAndAngles(flower.getX() + trial.x, flower.getY() + trial.y, flower.getZ() + trial.z, 0F, 0F);
            bee.rotationYawHead = bee.renderYawOffset = 0F;
            bee.motionX = bee.motionY = bee.motionZ = 0D;
            bee.onGround = false;
            bee.setNoGravity(true);
            bee.ticksExisted = PollinationReplayTrace.START_AGE;
            bee.setPollinationCooldown(0);
            bee.setFlowerPos(flower);
            try {
                RANDOM.set(bee, new Random(PollinationReplayTrace.SEED) {
                    @Override public float nextFloat() {
                        Float roll = trace.nextGoalFloat();
                        return roll == null ? super.nextFloat() : roll;
                    }
                    @Override public int nextInt(int bound) {
                        Integer roll = trace.nextGoalInt(bound);
                        return roll == null ? super.nextInt(bound) : roll;
                    }
                });
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
            if (bee.hasNectar() || !world.spawnEntity(bee) || world.getEntityByID(bee.getEntityId()) != bee) {
                throw new AssertionError("Could not spawn replay specimen " + trial);
            }
            observe();
        }

        boolean observe() {
            BlockPos saved = bee.getFlowerPos();
            if (!bee.isEntityAlive() || saved != null && !saved.equals(flower)) throw new AssertionError("Wrong replay specimen state");
            EntityMoveHelper move = bee.getMoveHelper();
            try {
                Vec3d target = (Vec3d) TARGET.get(goal);
                return trace.observe(bee.ticksExisted, bee.isPollinating(), saved != null, bee.hasNectar(), ELAPSED.getInt(goal),
                        DWELL.getInt(goal), bee.pollinationCooldown(), relative(bee.posX, bee.posY, bee.posZ),
                        new double[]{bee.motionX, bee.motionY, bee.motionZ}, bee.rotationYaw, bee.rotationPitch, bee.rotationYawHead,
                        bee.onGround, bee.collidedHorizontally, bee.collidedVertically, bee.hasNoGravity(),
                        target == null ? null : relative(target.x, target.y, target.z),
                        move.getSpeed() == 0 ? null : relative(move.getX(), move.getY(), move.getZ()), move.getSpeed());
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        }

        private double[] relative(double x, double y, double z) {
            return new double[]{x - flower.getX(), y - flower.getY(), z - flower.getZ()};
        }
    }

    private static Field field(String name) {
        try {
            Field field = BeePollinationGoal.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException error) { throw new IllegalStateException(error); }
    }
}
