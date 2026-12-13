import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.List;

import static java.lang.Math.abs;

/** Observe the unchanged donor goal while the real 26.3 mob scheduler and flight controls run. */
public final class PollinationApproachReference {
    private static final int TICKS = 32, LIMIT = 80;
    private static final BlockPos FLOWER = new BlockPos(4, 1, 0);

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "pollination_approach", LIMIT + TICKS + 2, PollinationApproachReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var base = new BlockPos(chunk.getMinBlockX() + 4, 68, chunk.getMinBlockZ() + 5);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        build(level, base, false);
        build(level, base.above(8), true);
        List<Visit> visits = List.of(new Visit(level, base, "open"), new Visit(level, base.above(8), "pillar"));
        for (int i = 1; i <= LIMIT + TICKS; i++) {
            int tick = i;
            helper.runAtTickTime(helper.getTick() + tick, () -> {
                boolean done = true;
                for (Visit visit : visits) done &= visit.observe(tick);
                if (done) {
                    List<String> rows = new ArrayList<>();
                    rows.add("mode\t26.3\tGameTestServer\tfalse\tfalse");
                    for (Visit visit : visits) rows.addAll(visit.frames);
                    FlightTravelReference.writeWitness(helper, rows);
                }
            });
        }
    }

    private static void build(ServerLevel level, BlockPos base, boolean pillar) {
        for (int x = -1; x <= 6; x++) for (int z = -3; z <= 3; z++) for (int y = 0; y <= 4; y++) {
            boolean stone = x == -1 || x == 6 || abs(z) == 3 || y == 0 || y == 4 || pillar && x == 2 && z == 0;
            var state = (stone ? Blocks.STONE : Blocks.AIR).defaultBlockState();
            level.setBlock(base.offset(x, y, z), state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        }
        level.setBlock(base.offset(FLOWER), Blocks.COAL_BLOCK.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
    }

    private static final class Visit {
        private final ResourcefulBee bee;
        private final BlockPos base;
        private final String name;
        private final List<String> frames = new ArrayList<>();
        private Path firstPath;

        Visit(ServerLevel level, BlockPos base, String name) {
            this.base = base;
            this.name = name;
            bee = new ResourcefulBee(level);
            bee.snapTo(base.getX() + 0.5D, base.getY() + 2.5D, base.getZ() + 0.5D, 0F, 0F);
            FlightTravelReference.require(bee.getSavedFlowerPos() == null && !bee.hasNectar() && level.addFreshEntity(bee),
                    "Bad initial natural Coal Bee visit: " + name);
        }

        boolean observe(int tick) {
            if (frames.size() == TICKS) return true;
            if (!bee.pollinating()) {
                FlightTravelReference.require(frames.isEmpty() && tick <= LIMIT, "Natural pollination did not start or ended: " + name);
                return false;
            }
            FlightTravelReference.require(base.offset(FLOWER).equals(bee.getSavedFlowerPos()) && !bee.hasNectar(),
                    "Reference did not choose the right block flower without injected nectar: " + name);
            Path path = bee.getNavigation().getPath();
            if (frames.isEmpty()) firstPath = path;
            var move = bee.getMoveControl();
            frames.add(String.join("\t", name, Integer.toString(frames.size() + 1), Integer.toString(bee.tickCount),
                    Integer.toString(path == null ? -1 : path.getNextNodeIndex()), Integer.toString(path == null ? 0 : path.getNodeCount()),
                    Boolean.toString(path != null && path == firstPath), Boolean.toString(bee.horizontalCollision),
                    relative(bee.getX(), bee.getY(), bee.getZ()), relative(move.getWantedX(), move.getWantedY(), move.getWantedZ()),
                    Double.toString(move.getSpeedModifier())));
            if (frames.size() < TICKS) return false;
            bee.discard();
            return true;
        }

        private String relative(double x, double y, double z) {
            return (x - base.getX()) + "\t" + (y - base.getY()) + "\t" + (z - base.getZ());
        }
    }
}
