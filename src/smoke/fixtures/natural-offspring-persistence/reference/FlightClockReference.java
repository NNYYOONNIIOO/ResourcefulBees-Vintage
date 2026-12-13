import com.teamresourceful.resourcefulbees.smoke.offspringpersistence.FlightClockScenarios;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Use real world time and 26.3 navigation while controlling the bee's input position and speed. */
public final class FlightClockReference {
    private static final Field DELAYED = field("hasDelayedRecomputation");

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "clocks", 180, FlightClockReference::test);
    }

    private static void test(GameTestHelper helper) {
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        BlockPos floor = new BlockPos(chunk.getMinBlockX() + 4, 68, chunk.getMinBlockZ() + 5);
        ServerLevel level = helper.getLevel();
        FlightTravelReference.build(level, floor, false);
        BlockPos cell = floor.above();
        var factory = new FlightClockScenarios.Factory() {
            @Override public long gameTime() { return level.getGameTime(); }
            @Override public Flyer create(float speed) { return new Flyer(level, cell, speed); }
        };
        var test = new FlightClockScenarios(factory);
        long at = helper.getTick() + Math.max(1L, 21L - level.getGameTime());
        helper.runAtTickTime(at, () -> FlightClockScenarios.start(test));
        for (int i = 1; i <= FlightClockScenarios.TICKS; i++) {
            int tick = i;
            helper.runAtTickTime(at + i, () -> {
                test.tick(tick);
                if (tick == FlightClockScenarios.TICKS) {
                    List<String> rows = new ArrayList<>();
                    test.samples.forEach((name, frame) -> rows.add(name + "\t" + frame.active + "\t" + frame.index + "\t"
                            + frame.delayed + "\t" + frame.stuck + "\t" + frame.samePath));
                    FlightTravelReference.writeWitness(helper, rows);
                }
            });
        }
    }

    private static Field field(String name) {
        try {
            Field field = PathNavigation.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("The pinned 26.3 navigator has changed", ex);
        }
    }

    private static final class Flyer implements FlightClockScenarios.Flyer {
        private final FlightTravelReference.TraceBee bee;
        private final PathNavigation nav;
        private final BlockPos cell;

        Flyer(ServerLevel level, BlockPos cell, float speed) {
            bee = new FlightTravelReference.TraceBee(level);
            nav = bee.getNavigation();
            this.cell = cell;
            bee.setPos(cell.getX() + 0.5D, cell.getY(), cell.getZ() + 0.5D);
            bee.setSpeed(speed);
        }

        @Override public void synthetic(int... westwardNodes) {
            List<Node> nodes = new ArrayList<>();
            for (int distance : westwardNodes) {
                var node = new Node(cell.getX() - distance, cell.getY(), cell.getZ());
                node.type = PathType.FIRE_IN_NEIGHBOR;
                nodes.add(node);
            }
            FlightTravelReference.require(nav.moveTo(new Path(nodes, nodes.getLast().asBlockPos(), true), 1.0D),
                    "The donor rejected the controlled route");
        }

        @Override public void plan(int eastwardTarget) {
            BlockPos target = cell.east(eastwardTarget);
            Path route = nav.createPath(target, 0);
            FlightTravelReference.require(route != null && route.canReach() && route.getTarget().equals(target)
                    && nav.moveTo(route, 1.0D), "No real donor route to " + target);
        }

        @Override public void step(double displacement) {
            bee.setPos(cell.getX() + 0.5D + displacement, cell.getY(), cell.getZ() + 0.5D);
            nav.tick();
        }

        @Override public void node(int index) { nav.getPath().setNextNodeIndex(index); }
        @Override public void replan() { nav.recomputePath(); }
        @Override public void mount() {
            FlightTravelReference.require(bee.startRiding(new ArmorStand(EntityTypes.ARMOR_STAND, bee.level()), true, false),
                    "Test bee did not mount");
        }
        @Override public void dismount() { bee.stopRiding(); }
        @Override public Object path() { return nav.getPath(); }
        @Override public boolean active() { return !nav.isDone(); }
        @Override public int index() { return nav.getPath() == null ? -1 : nav.getPath().getNextNodeIndex(); }
        @Override public Boolean stuck() { return nav.isStuck(); }

        @Override public boolean delayed() {
            try {
                return DELAYED.getBoolean(nav);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }
}
