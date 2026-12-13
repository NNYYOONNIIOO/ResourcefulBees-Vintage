package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.smoke.wander.WanderArrival;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

final class WanderArrivalWitness {
    static void run(WorldServer world, BlockPos start, List<String> rows) throws ReflectiveOperationException {
        BlockPos base = new BlockPos((start.getX() & ~15) + 8, start.getY(), (start.getZ() & ~15) + 8);
        for (int x = -3; x <= 3; ++x) for (int z = -3; z <= 3; ++z) world.getChunkFromBlockCoords(base.add(16 * x, 0, 16 * z));
        if (world.getTotalWorldTime() <= 20) world.getWorldInfo().setWorldTotalTime(21);
        Method range;
        try {
            range = BeePathNavigation.class.getDeclaredMethod("getPathWithin", BlockPos.class, int.class);
        } catch (NoSuchMethodException baseline) {
            // Run the same SRG probe against the previous release, which always requested exact paths.
            range = null;
        }
        for (WanderArrival.Case scene : WanderArrival.CASES) {
            rows.add(WanderArrival.PREFIX + new Gson().toJson(observe(world, base, scene, range)));
            base = base.up(12);
        }
    }

    private static WanderArrival observe(WorldServer world, BlockPos base, WanderArrival.Case scene, Method range)
            throws ReflectiveOperationException {
        if (scene.floor) for (int x = -8; x <= 8; ++x) for (int z = -8; z <= 8; ++z) place(world, base.add(x, -1, z));
        for (int[] stone : scene.stone) place(world, base.add(stone[0], stone[1], stone[2]));
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        if (bee == null) throw new AssertionError("Could not instantiate the stock port Coal Bee");
        bee.setLocationAndAngles(base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, 0, 0);
        BeePathNavigation nav = (BeePathNavigation) bee.getNavigator();
        BlockPos goal = base.add(scene.x, scene.y, scene.z);
        Path path = request(nav, goal, scene.reach, range);
        WanderArrival result = new WanderArrival(scene);
        collect(path, base, result.nodes);
        result.installed = nav.setPath(path, 1.0D);
        if (scene.testRecompute()) {
            result.sameTargetCache = path != null && request(nav, goal, scene.reach, range) == path;
            result.differentReachCache = path != null && nav.getPathToPos(goal) == path;
            bee.setLocationAndAngles(goal.getX() - 0.5D, goal.getY(), goal.getZ() + 0.5D, 0, 0);
            nav.updatePath();
            Path recomputed = nav.getPath();
            if (recomputed == path) throw new AssertionError("The first recomputation must not be delayed");
            result.recomputed = new ArrayList<>();
            collect(recomputed, base, result.recomputed);
            nav.updatePath();
            result.deferred = nav.getPath() == recomputed;
        }
        return result;
    }

    private static Path request(BeePathNavigation nav, BlockPos goal, int reach, Method range)
            throws ReflectiveOperationException {
        return reach == 0 || range == null ? nav.getPathToPos(goal) : (Path) range.invoke(nav, goal, reach);
    }

    private static void collect(Path path, BlockPos base, List<int[]> nodes) {
        if (path == null) return;
        for (int i = 0; i < path.getCurrentPathLength(); ++i) {
            PathPoint p = path.getPathPointFromIndex(i);
            nodes.add(new int[]{p.x - base.getX(), p.y - base.getY(), p.z - base.getZ()});
        }
    }

    private static void place(WorldServer world, BlockPos p) {
        world.setBlockState(p, Blocks.STONE.getDefaultState(), 2 | 16);
        if (world.getBlockState(p).getBlock() != Blocks.STONE) throw new AssertionError("Missing stone at " + p);
    }
}
