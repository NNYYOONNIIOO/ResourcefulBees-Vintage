package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.smoke.retarget.BlockRetargetTrace;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.lang.reflect.Field;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

/** Real scheduler and item calls; isolate the pollination goal from lower-priority wander. */
final class BlockRetargetWitness {
    private static final Field ELAPSED = field("elapsed"), DWELL = field("pollinationTicks");
    private final EntityResourcefulBee bee;
    private final BeePollinationGoal goal;
    private final BlockPos oldFlower, newFlower;
    private final boolean ready;
    private final BiConsumer<EntityResourcefulBee, BlockPos> assign;
    final BlockRetargetTrace trace;
    private Path path;

    BlockRetargetWitness(WorldServer world, BlockPos base, String mode, boolean ready,
                         BiConsumer<EntityResourcefulBee, BlockPos> assign) {
        this.ready = ready;
        this.assign = assign;
        trace = new BlockRetargetTrace(mode, ready);
        for (int x = -1; x <= 6; x++) for (int z = -3; z <= 3; z++) for (int y = 0; y <= 4; y++) {
            boolean wall = x == -1 || x == 6 || Math.abs(z) == 3 || y == 0 || y == 4;
            world.setBlockState(base.add(x, y, z), (wall ? Blocks.STONE : Blocks.AIR).getDefaultState(), 2);
        }
        oldFlower = base.add(4, 1, 0);
        newFlower = base.add(4, 1, 2);
        world.setBlockState(oldFlower, Blocks.COAL_BLOCK.getDefaultState(), 2);
        world.setBlockState(newFlower, Blocks.COAL_BLOCK.getDefaultState(), 2);
        bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        if (bee == null) throw new AssertionError("Missing registered Coal Bee");
        goal = bee.tasks.taskEntries.stream().map(e -> e.action).filter(BeePollinationGoal.class::isInstance)
                .map(BeePollinationGoal.class::cast).findFirst().orElseThrow(AssertionError::new);
        bee.tasks.taskEntries.stream().map(e -> e.action).filter(task -> task != goal).collect(Collectors.toList())
                .forEach(bee.tasks::removeTask);
        bee.enablePersistence();
        bee.setNoGravity(true);
        bee.getRNG().setSeed(602L);
        bee.setLocationAndAngles(base.getX() + (ready ? 4.5D : 0.5D), base.getY() + 2.5D, base.getZ() + 0.5D, 0F, 0F);
        if (!world.spawnEntity(bee)) throw new AssertionError("Could not spawn " + trace.trial);
        assign.accept(bee, oldFlower);
    }

    boolean observe() {
        if (trace.isDone()) return true;
        if (trace.frames.isEmpty()) {
            if (!bee.isPollinating() || (ready ? count(DWELL) <= 400 : count(ELAPSED) == 0)) return false;
            if (!oldFlower.equals(bee.getFlowerPos()) || bee.hasNectar() || bee.pollinationCooldown() != 0)
                throw new AssertionError("Wrong pre-order state for " + trace.trial);
            path = bee.getNavigator().getPath();
            if (!ready && path == null) throw new AssertionError("Missing parked path for " + trace.trial);
            sample();
            assign.accept(bee, newFlower);
        }
        if (!newFlower.equals(bee.getFlowerPos())) throw new AssertionError("Lost the replacement address: " + trace.trial);
        sample();
        if (trace.isDone()) bee.setDead();
        return trace.isDone();
    }

    private void sample() {
        trace.record(bee.isPollinating(), bee.hasNectar(), bee.pollinationCooldown(), newFlower.equals(bee.getFlowerPos()),
                path != null && path == bee.getNavigator().getPath());
    }

    private static Field field(String key) {
        try {
            Field field = BeePollinationGoal.class.getDeclaredField(key);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException error) { throw new IllegalStateException(error); }
    }

    private int count(Field field) {
        try { return field.getInt(goal); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }
}
