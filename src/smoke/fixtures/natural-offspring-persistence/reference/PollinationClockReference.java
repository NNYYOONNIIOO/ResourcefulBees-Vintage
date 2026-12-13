import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import com.teamresourceful.resourcefulbees.smoke.offspringpersistence.PollinationClockTrace;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Run living 26.3 bees with the original donor goal through completion or timeout. */
public final class PollinationClockReference {
    private static final int LIMIT = 1320;
    private static final BlockPos FLOWER = new BlockPos(4, 1, 0);
    private static final Field UPDATES = field(ModBeePollinateGoal.class, "ticks");
    private static final Field DWELL = field(ModBeePollinateGoal.class, "pollinationTicks");
    private static final Field SEARCH = field(Bee.class, "ticksWithoutNectarSinceExitingHive");

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "pollination_clocks", LIMIT + 2, PollinationClockReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var base = new BlockPos(chunk.getMinBlockX() + 4, 68, chunk.getMinBlockZ() + 5);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        List<Visit> visits = List.of(new Visit(level, base, "open", false, false),
                new Visit(level, base.above(8), "resolve", false, true),
                new Visit(level, base.above(16), "blocked", true, false));
        for (int i = 1; i <= LIMIT; i++) {
            helper.runAtTickTime(helper.getTick() + i, () -> {
                boolean done = true;
                for (Visit visit : visits) done &= visit.observe();
                if (!done) return;
                Map<String, PollinationClockTrace> results = new TreeMap<>();
                for (Visit visit : visits) results.put(visit.name, visit.trace);
                FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(results)));
            });
        }
    }

    private static final class Visit {
        final ResourcefulBee bee;
        final String name;
        final BlockPos flower;
        final PollinationClockTrace trace;

        Visit(ServerLevel level, BlockPos base, String name, boolean wall, boolean assisted) {
            this.name = name;
            flower = base.offset(FLOWER);
            trace = new PollinationClockTrace(assisted ? 200 : 400);
            for (int x = -1; x <= 6; x++) for (int z = -3; z <= 3; z++) for (int y = 0; y <= 4; y++) {
                boolean stone = x == -1 || x == 6 || Math.abs(z) == 3 || y == 0 || y == 4 || wall && x == 2;
                var state = (stone ? Blocks.STONE : Blocks.AIR).defaultBlockState();
                level.setBlock(base.offset(x, y, z), state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
            }
            level.setBlock(flower, Blocks.COAL_BLOCK.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
            bee = new ResourcefulBee(level, assisted);
            bee.snapTo(base.getX() + (wall ? 0.5D : 4.5D), base.getY() + 2.5D, base.getZ() + 0.5D, 0F, 0F);
            FlightTravelReference.require(bee.getSavedFlowerPos() == null && !bee.hasNectar() && level.addFreshEntity(bee),
                    "Bad natural clock specimen: " + name);
        }

        boolean observe() {
            if (trace.isDone()) return true;
            BlockPos saved = bee.getSavedFlowerPos();
            FlightTravelReference.require(bee.isAlive() && (saved == null || flower.equals(saved)), "Wrong clock specimen or flower");
            var goal = bee.pollinationGoal();
            if (!trace.observe(bee.tickCount, bee.pollinating(), saved != null, bee.hasNectar(), value(UPDATES, goal),
                    value(DWELL, goal), value(SEARCH, bee), bee.getRemainingCooldownBeforeLocatingNewFlower(),
                    bee.horizontalCollision, bee.beekeeperInRange())) return false;
            FlightTravelReference.require(bee.hasNectar() ? bee.completions == 1 && flower.equals(bee.completedFlower)
                    : bee.completions == 0, "Wrong pollination callback: " + name);
            bee.discard();
            return true;
        }
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    private static int value(Field field, Object instance) {
        try { return field.getInt(instance); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }
}
