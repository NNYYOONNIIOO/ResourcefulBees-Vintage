import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.smoke.wander.WanderArrival;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.List;

public final class WanderArrivalReference {
    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "wander_arrival", 200,
                helper -> helper.runAfterDelay(25, () -> test(helper)));
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos anchor = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) level.setChunkForced(anchor.x() + x, anchor.z() + z, true);
        BlockPos base = new BlockPos(anchor.getMinBlockX() + 8, 66, anchor.getMinBlockZ() + 8);
        List<WanderArrival> cases = new ArrayList<>();
        for (WanderArrival.Case scene : WanderArrival.CASES) {
            cases.add(observe(level, base, scene));
            base = base.above(12);
        }
        FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(cases)));
    }

    private static WanderArrival observe(ServerLevel level, BlockPos base, WanderArrival.Case scene) {
        if (scene.floor) for (int x = -8; x <= 8; ++x) for (int z = -8; z <= 8; ++z) place(level, base.offset(x, -1, z));
        for (int[] stone : scene.stone) place(level, base.offset(stone[0], stone[1], stone[2]));
        var bee = new FlightTravelReference.TraceBee(level);
        bee.snapTo(base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, 0, 0);
        PathNavigation nav = bee.getNavigation();
        BlockPos goal = base.offset(scene.x, scene.y, scene.z);
        Path path = nav.createPath(goal, scene.reach);
        WanderArrival result = new WanderArrival(scene);
        collect(path, base, goal, result.nodes);
        result.referenceReached = path != null && path.canReach();
        result.installed = nav.moveTo(path, 1.0D);
        if (scene.testRecompute()) {
            result.sameTargetCache = path != null && nav.createPath(goal, scene.reach) == path;
            result.differentReachCache = path != null && nav.createPath(goal, 0) == path;
            bee.snapTo(goal.getX() - 0.5D, goal.getY(), goal.getZ() + 0.5D, 0, 0);
            nav.recomputePath();
            Path recomputed = nav.getPath();
            FlightTravelReference.require(recomputed != path, "The first recomputation must not be delayed");
            result.recomputed = new ArrayList<>();
            collect(recomputed, base, goal, result.recomputed);
            nav.recomputePath();
            result.deferred = nav.getPath() == recomputed;
        }
        return result;
    }

    private static void collect(Path path, BlockPos base, BlockPos goal, List<int[]> nodes) {
        if (path == null) return;
        FlightTravelReference.require(path.getTarget().equals(goal), "Navigator changed the requested target");
        for (int i = 0; i < path.getNodeCount(); ++i) {
            var p = path.getNode(i);
            nodes.add(new int[]{p.x - base.getX(), p.y - base.getY(), p.z - base.getZ()});
        }
    }

    private static void place(ServerLevel level, BlockPos p) {
        level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        FlightTravelReference.require(level.getBlockState(p).is(Blocks.STONE), "Missing stone at " + p);
    }
}
