package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.smoke.wander.WanderSelection;
import net.minecraft.block.Block;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.lang.reflect.Field;
import java.util.List;

final class WanderSelectionWitness {
    static void run(WorldServer world, BlockPos start, List<String> rows) throws ReflectiveOperationException {
        BlockPos base = new BlockPos((start.getX() & ~15) + 8, start.getY(), (start.getZ() & ~15) + 8);
        for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z) world.getChunkFromBlockCoords(base.add(16 * x, 0, 16 * z));
        Field navigation = ReflectionHelper.findField(EntityLiving.class, "navigator", "field_70699_by");
        for (WanderSelection.Case scene : WanderSelection.CASES) {
            rows.add(WanderSelection.PREFIX + new Gson().toJson(observe(world, base, scene, navigation)));
            base = base.up(WanderSelection.ARENA_STEP);
        }
    }

    private static WanderSelection observe(WorldServer world, BlockPos base, WanderSelection.Case scene, Field navigation)
            throws IllegalAccessException {
        if (scene.floor != 0) {
            int r = WanderSelection.ARENA_RADIUS;
            for (int x = -r; x <= r; ++x) for (int z = -r; z <= r; ++z) place(world, base.add(x, scene.floor, z), Blocks.STONE);
        }
        if (scene.mark == WanderSelection.Mark.TORCH) place(world, base.add(2, 0, 4), Blocks.TORCH);
        if (scene.mark == WanderSelection.Mark.GLASS) {
            place(world, base.add(2, 0, 4), Blocks.GLASS);
            place(world, base.add(2, 3, 4), Blocks.STONE);
        }
        BlockPos hive = scene.hiveX == 0 ? null : base.add(scene.hiveX, 0, 0);
        if (scene.validHive) place(world, hive, FFDBlocks.BEE_NEST);
        WanderSelection trace = new WanderSelection(scene.id);
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        if (bee == null) throw new AssertionError("Could not instantiate the stock port Coal Bee");
        bee.setLocationAndAngles(base.getX() + 0.5D, base.getY() + 0.25D, base.getZ() + 0.5D, 0, 0);
        bee.setHivePos(hive);
        navigation.set(bee, new PathNavigateFlying(bee, world) {
            @Override public boolean noPath() { return !scene.busy; }

            @Override public Path getPathToPos(BlockPos target) {
                trace.requests.add(new int[]{target.getX() - base.getX(), target.getY() - base.getY(), target.getZ() - base.getZ()});
                return null;
            }
        });
        BeeWanderGoal goal = bee.tasks.taskEntries.stream().map(entry -> entry.action)
                .filter(BeeWanderGoal.class::isInstance).map(BeeWanderGoal.class::cast).findFirst().get();
        bee.getRNG().setSeed(scene.seed);
        trace.started = goal.shouldExecute();
        if (trace.started) goal.startExecuting();
        trace.nextRandom = bee.getRNG().nextInt(Integer.MAX_VALUE);
        return trace;
    }

    private static void place(WorldServer world, BlockPos pos, Block block) {
        world.setBlockState(pos, block.getDefaultState(), 2 | 16);
        if (world.getBlockState(pos).getBlock() != block) throw new AssertionError("Could not place " + block + " at " + pos);
    }
}
