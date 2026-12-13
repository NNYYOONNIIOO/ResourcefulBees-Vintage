import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.entities.pathfinding.BeeNodeEvaluator;
import com.teamresourceful.resourcefulbees.smoke.flight.FlightHeight;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathfindingContext;

import java.util.ArrayList;
import java.util.List;

public final class FlightHeightReference {
    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "flight_height", 160, helper -> prepare(helper));
    }

    private static void prepare(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos anchor = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z)
            level.setChunkForced(anchor.x() + x, anchor.z() + z, true);
        BlockPos base = new BlockPos(anchor.getMinBlockX() + 3, 0, anchor.getMinBlockZ() + 3);
        helper.runAfterDelay(25, () -> test(helper, level, base));
    }

    private static void test(GameTestHelper helper, ServerLevel level, BlockPos base) {
        var trace = new FlightHeight(level.getMinY(), level.getMaxY() + 1);
        for (int y : FlightHeight.LEVELS) build(level, base.offset(0, y, 0));
        BlockPos bottom = base.offset(0, trace.minY, 0), top = base.offset(0, trace.maxY - 1, 0);
        clearEdge(level, bottom);
        clearEdge(level, top);
        boundary(level, trace, "below-min-start", bottom, -0.25D, 1, 0);
        boundary(level, trace, "min-to-void", bottom, FlightHeight.START_Y, 0, -1);
        boundary(level, trace, "ceiling-to-sky", top, FlightHeight.START_Y, 0, 1);
        List<Trial> trials = new ArrayList<>();
        for (int y : FlightHeight.LEVELS) {
            var lane = new FlightHeight.Lane();
            trace.lanes.put("rb:" + y, lane);
            trials.add(new Trial(level, base.offset(0, y, 0), lane));
        }
        helper.runAfterDelay(FlightHeight.TICKS + 10, () -> {
            for (Trial trial : trials) {
                FlightTravelReference.require(trial.report.observedTicks == FlightHeight.TICKS,
                        "Height witness did not tick through the observation window at " + trial.base);
                trial.bee.discard();
            }
            FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(trace)));
        });
    }

    private static void boundary(ServerLevel level, FlightHeight trace, String name, BlockPos origin,
                                 double feet, int dx, int dy) {
        var bee = bee(level, origin, feet);
        trace.bounds.put(name, new ArrayList<>());
        copy(bee.getNavigation().createPath(origin.offset(dx, dy, 0), 0), origin, trace.bounds.get(name));
    }

    private static FlightTravelReference.TraceBee bee(ServerLevel level, BlockPos origin, double feet) {
        var bee = new FlightTravelReference.TraceBee(level);
        bee.snapTo(origin.getX() + 0.5D, origin.getY() + feet, origin.getZ() + 0.5D, 0, 0);
        return bee;
    }

    private static void build(ServerLevel level, BlockPos origin) {
        for (int x = -2; x <= 9; ++x) for (int y = -1; y <= 1; ++y) for (int z = -2; z <= 2; ++z) {
            place(level, origin.offset(x, y, z), FlightHeight.stone(x, y, z) ? Blocks.STONE : Blocks.AIR);
        }
        BlockPos hot = origin.offset(-1, 0, 3);
        place(level, hot.below(), Blocks.MAGMA_BLOCK);
        place(level, hot, Blocks.AIR);
    }

    private static void clearEdge(ServerLevel level, BlockPos at) {
        for (int x = -1; x <= 2; ++x) for (int z = -1; z <= 1; ++z) place(level, at.offset(x, 0, z), Blocks.AIR);
    }

    private static void place(ServerLevel level, BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        FlightTravelReference.require(level.getBlockState(pos).is(block), "Missing block at " + pos);
    }

    private static void copy(Path path, BlockPos origin, List<int[]> out) {
        if (path == null) return;
        for (int i = 0; i < path.getNodeCount(); ++i) {
            var node = path.getNode(i);
            out.add(new int[]{node.x - origin.getX(), node.y - origin.getY(), node.z - origin.getZ()});
        }
    }

    private static final class Trial {
        final FlightTravelReference.TraceBee bee;
        final BlockPos base;
        final FlightHeight.Lane report;

        Trial(ServerLevel level, BlockPos base, FlightHeight.Lane report) {
            this.base = base;
            this.report = report;
            bee = new FlightTravelReference.TraceBee(level) {
                @Override public void tick() {
                    super.tick();
                    observe(tickCount);
                }
            };
            bee.snapTo(base.getX() + 0.5D, base.getY() + FlightHeight.START_Y, base.getZ() + 0.5D, 0, 0);
            var region = new PathNavigationRegion(level, base.offset(-3, -3, -3), base.offset(10, 3, 4));
            var evaluator = new BeeNodeEvaluator();
            evaluator.prepare(region, bee);
            try {
                var context = new PathfindingContext(region, bee);
                report.floor = evaluator.getPathType(context, base.getX() + 1, base.getY(), base.getZ()).name();
                report.magma = evaluator.getPathType(context, base.getX() - 1, base.getY(), base.getZ() + 3).name();
            } finally { evaluator.done(); }
            FlightTravelReference.require(level.addFreshEntity(bee), "Could not spawn flight witness at " + base);
            var nav = bee.getNavigation();
            Path path = nav.createPath(base.east(FlightHeight.GOAL), 0);
            copy(path, base, report.nodes);
            report.installed = nav.moveTo(path, 1.0D);
            nav.recomputePath();
            Path replanned = nav.getPath();
            copy(replanned, base, report.replanned);
            report.replaced = replanned != null && replanned != path;
        }

        void observe(int tick) {
            if (tick > FlightHeight.TICKS) return;
            FlightTravelReference.require(bee.isAlive() && tick == report.observedTicks + 1, "Incorrect signed-flight entity tick");
            report.observedTicks = tick;
            double x = bee.getX() - base.getX(), y = bee.getY() - base.getY(), z = bee.getZ() - base.getZ();
            if (report.arrivedAt < 0 && FlightHeight.arrived(x, y, z)) report.arrivedAt = tick;
            if (FlightHeight.sampled(tick)) {
                Path path = bee.getNavigation().getPath();
                report.samples.put(tick, new double[]{x, y, z, path == null ? -1 : path.getNextNodeIndex()});
            }
        }
    }
}
