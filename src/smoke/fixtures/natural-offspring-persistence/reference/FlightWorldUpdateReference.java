import com.teamresourceful.resourcefulbees.smoke.offspringpersistence.FlightWorldUpdateScenarios;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.StringJoiner;

import static net.minecraft.world.level.block.Block.UPDATE_CLIENTS;
import static net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;
import static net.minecraft.world.level.block.Block.UPDATE_SKIP_ON_PLACE;

/** A tracked donor navigator in the same relative block-update sequence as Forge. */
public final class FlightWorldUpdateReference {
    private static final Field DELAYED = delayedField();

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "world_updates", 100, FlightWorldUpdateReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        // All writes fit in the already active GameTest chunk, including the out-of-range control.
        BlockPos origin = new BlockPos(chunk.getMinBlockX() + 3, 184, chunk.getMinBlockZ() + 4);
        long at = helper.getTick() + Math.max(1L, 21L - level.getGameTime());
        var run = new Object() {
            long start;
            FlightWorldUpdateScenarios scenarios;
        };
        helper.runAtTickTime(at, () -> {
            run.start = level.getGameTime();
            FlightTravelReference.require(run.start > 20L, "World update witness needs an open recompute window");
            run.scenarios = new FlightWorldUpdateScenarios(height -> new Flyer(level, origin.above(height)));
        });
        for (int i = 1; i <= FlightWorldUpdateScenarios.TICKS; i++) {
            int elapsed = i;
            helper.runAtTickTime(at + i, () -> {
                FlightTravelReference.require(level.getGameTime() - run.start == elapsed, "Unexpected world time at " + elapsed);
                run.scenarios.tick(elapsed);
                if (elapsed == FlightWorldUpdateScenarios.TICKS) {
                    var rows = new ArrayList<String>();
                    run.scenarios.samples.forEach((name, frame) -> rows.add(name + "\t" + frame.tsv()));
                    FlightTravelReference.writeWitness(helper, rows);
                }
            });
        }
    }

    private static Field delayedField() {
        try {
            var field = PathNavigation.class.getDeclaredField("hasDelayedRecomputation");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("The pinned navigator has changed", ex);
        }
    }

    private static final class Flyer implements FlightWorldUpdateScenarios.Flyer {
        private final ServerLevel level;
        private final BlockPos origin;
        private final FlightTravelReference.TraceBee bee;
        private final PathNavigation nav;

        Flyer(ServerLevel level, BlockPos origin) {
            this.level = level;
            this.origin = origin;
            bee = new FlightTravelReference.TraceBee(level);
            bee.setNoAi(true);
            bee.setPos(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
            FlightTravelReference.require(level.addFreshEntity(bee) && level.getEntity(bee.getId()) == bee,
                    "The donor bee is not tracked");
            nav = bee.getNavigation();
        }

        @Override public void place(int x, int z, FlightWorldUpdateScenarios.Cell cell) {
            BlockPos pos = origin.offset(x, 0, z);
            Block block = switch (cell) {
                case AIR -> Blocks.AIR;
                case STONE -> Blocks.STONE;
                case MAGMA -> Blocks.MAGMA_BLOCK;
            };
            FlightTravelReference.require(level.getChunkAt(pos).getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING),
                    "World-update placement needs notifications from a ticking chunk: " + pos);
            FlightTravelReference.require(level.setBlock(pos, block.defaultBlockState(),
                    UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE | UPDATE_SKIP_ON_PLACE), "World-update placement failed: " + pos);
        }

        @Override public void plan() {
            BlockPos target = origin.east(FlightWorldUpdateScenarios.TARGET_X);
            Path path = nav.createPath(target, 0);
            FlightTravelReference.require(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(target)
                    && nav.moveTo(path, 1.0D), "No complete donor route to " + target);
        }

        @Override public void leaveNodes(int count) {
            Path path = nav.getPath();
            FlightTravelReference.require(path.getNodeCount() >= count, "Not enough nodes for the eligibility boundary");
            path.setNextNodeIndex(path.getNodeCount() - count);
        }

        @Override public void stepNavigation() { nav.tick(); }
        @Override public boolean active() { return !nav.isDone(); }
        @Override public Object path() { return nav.getPath(); }
        @Override public void close() { bee.discard(); }

        @Override public boolean delayed() {
            try {
                return DELAYED.getBoolean(nav);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException(ex);
            }
        }

        @Override public String route() {
            Path path = nav.getPath();
            if (path == null) return "";
            var nodes = new StringJoiner(";");
            for (int i = 0; i < path.getNodeCount(); i++) {
                var node = path.getNode(i);
                nodes.add((node.x - origin.getX()) + "," + (node.y - origin.getY()) + "," + (node.z - origin.getZ()));
            }
            return nodes.toString();
        }
    }
}
