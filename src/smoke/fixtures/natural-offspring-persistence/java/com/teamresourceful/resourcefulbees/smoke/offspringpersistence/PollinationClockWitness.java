package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Let the installed goals run in the live server until nectar or the first timeout. */
final class PollinationClockWitness {
    private static final BlockPos FLOWER = new BlockPos(4, 1, 0);
    private final List<Visit> visits = new ArrayList<>();
    private final long start;

    PollinationClockWitness(WorldServer world, EntityPlayerMP player, BlockPos base, Map<String, PollinationClockTrace> results) {
        start = world.getTotalWorldTime();
        require(!player.isPotionActive(BeekeeperContent.RESOLVE), "Unexpected preexisting Resolve effect in the private world");
        player.addPotionEffect(new PotionEffect(BeekeeperContent.RESOLVE, 1600, 0, false, false));
        trials(world, base.up(94), "open", false, false, results);
        trials(world, base.add(1, 0, -21), "resolve", false, true, results);
        trials(world, base.up(102), "blocked", true, false, results);
    }

    private void trials(WorldServer world, BlockPos base, String name, boolean wall, boolean assisted,
                        Map<String, PollinationClockTrace> results) {
        for (int x = -1; x <= 6; x++) for (int z = -3; z <= 3; z++) for (int y = 0; y <= 4; y++) {
            BlockPos pos = base.add(x, y, z);
            require(world.isBlockLoaded(pos), "Unloaded pollination arena: " + pos);
            boolean stone = x == -1 || x == 6 || Math.abs(z) == 3 || y == 0 || y == 4 || wall && x == 2;
            world.setBlockState(pos, (stone ? Blocks.STONE : Blocks.AIR).getDefaultState(), 2);
        }
        BlockPos flower = base.add(FLOWER);
        world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState(), 2);
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(
                new ResourceLocation("resourcefulbees", "coal_bee"), world);
        require(bee != null, "Missing registered Coal Bee");
        bee.enablePersistence();
        bee.setGrowingAge(0);
        bee.setNoGravity(true);
        bee.getRNG().setSeed(602L);
        bee.setLocationAndAngles(base.getX() + (wall ? 0.5D : 4.5D), base.getY() + 2.5D, base.getZ() + 0.5D, 0F, 0F);
        require(bee.isFlower(flower) && bee.getFlowerPos() == null && !bee.hasNectar(), "Bad starting flower or nectar: " + name);
        require(BeekeeperContent.inRange(world, bee.getPosition()) == assisted, "Wrong initial Resolve range: " + name);
        require(world.spawnEntity(bee), "Could not spawn the natural clock specimen");
        PollinationClockTrace trace = new PollinationClockTrace(assisted ? 200 : 400);
        results.put(name, trace);
        visits.add(new Visit(bee, flower, trace));
    }

    boolean observe(WorldServer world, EntityPlayerMP player) {
        boolean done = true;
        for (Visit visit : visits) done &= visit.observe();
        require(done || world.getTotalWorldTime() - start < 1320, "Natural pollination clock exceeded the observation window");
        if (done) player.removePotionEffect(BeekeeperContent.RESOLVE);
        return done;
    }

    private static final class Visit {
        private final EntityResourcefulBee bee;
        private final BlockPos flower;
        private final PollinationClockTrace trace;
        private final Object goal;
        private final Field elapsed, dwell, search, assisted;

        Visit(EntityResourcefulBee bee, BlockPos flower, PollinationClockTrace trace) {
            this.bee = bee;
            this.flower = flower;
            this.trace = trace;
            try {
                goal = field(EntityResourcefulBee.class, "pollinationGoal").get(bee);
                elapsed = field(goal.getClass(), "elapsed");
                dwell = field(goal.getClass(), "pollinationTicks");
                search = field(EntityResourcefulBee.class, "ticksWithoutNectar");
                assisted = field(EntityResourcefulBee.class, "beekeeperInRange");
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        }

        boolean observe() {
            if (trace.isDone()) return true;
            require(bee.isEntityAlive() && (bee.getFlowerPos() == null || flower.equals(bee.getFlowerPos())),
                    "A different flower or entity entered the isolated clock trial");
            try {
                if (!trace.observe(bee.ticksExisted, bee.isPollinating(), bee.getFlowerPos() != null, bee.hasNectar(),
                        elapsed.getInt(goal), dwell.getInt(goal), search.getInt(bee), bee.pollinationCooldown(),
                        bee.collidedHorizontally, assisted.getBoolean(bee))) return false;
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
            bee.setDead();
            return true;
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }
}
