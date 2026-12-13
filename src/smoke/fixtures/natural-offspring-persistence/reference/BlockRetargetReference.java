import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.config.BeeConfig;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import com.teamresourceful.resourcefulbees.smoke.retarget.BlockRetargetTrace;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** The real donor goal and selector; drive the two bee operations from HoneyDipperItem.setFlowerPosition. */
public final class BlockRetargetReference {
    private static final int LIMIT = 960;
    private static final Field UPDATES = field("ticks"), DWELL = field("pollinationTicks");

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "block_retarget", 2 * LIMIT + 2, BlockRetargetReference::test);
    }

    private static void test(GameTestHelper helper) {
        var level = helper.getLevel();
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var base = new BlockPos(chunk.getMinBlockX() + 4, 68, chunk.getMinBlockZ() + 5);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        BeeConfig.manualMode = false;
        List<Visit> visits = new ArrayList<>(List.of(new Visit(level, base, false), new Visit(level, base.above(8), true)));
        for (int i = 1; i <= 2 * LIMIT; i++) {
            int tick = i;
            helper.runAtTickTime(helper.getTick() + i, () -> {
                boolean done = true;
                for (Visit visit : visits) done &= visit.observe();
                if (!done) {
                    FlightTravelReference.require(tick != LIMIT || visits.size() == 4, "Default retarget trials did not finish");
                } else if (visits.size() == 2) {
                    BeeConfig.manualMode = true;
                    visits.add(new Visit(level, base.above(16), false));
                    visits.add(new Visit(level, base.above(24), true));
                } else {
                    BeeConfig.manualMode = false;
                    FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(visits.stream().map(v -> v.trace).toList())));
                }
            });
        }
    }

    private static final class Visit {
        final ResourcefulBee bee;
        final BlockRetargetTrace trace;
        final BlockPos oldFlower, newFlower;
        final boolean ready;
        Path path;

        Visit(ServerLevel level, BlockPos base, boolean ready) {
            this.ready = ready;
            trace = new BlockRetargetTrace(BeeConfig.manualMode ? "manual" : "default", ready);
            for (int x = -1; x <= 6; x++) for (int z = -3; z <= 3; z++) for (int y = 0; y <= 4; y++) {
                boolean wall = x == -1 || x == 6 || Math.abs(z) == 3 || y == 0 || y == 4;
                level.setBlock(base.offset(x, y, z), (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState(),
                        Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
            }
            oldFlower = base.offset(4, 1, 0);
            newFlower = base.offset(4, 1, 2);
            level.setBlock(oldFlower, Blocks.COAL_BLOCK.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(newFlower, Blocks.COAL_BLOCK.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
            bee = new ResourcefulBee(level);
            bee.snapTo(base.getX() + (ready ? 4.5D : 0.5D), base.getY() + 2.5D, base.getZ() + 0.5D, 0F, 0F);
            FlightTravelReference.require(level.addFreshEntity(bee), "Could not spawn " + trace.trial);
            assign(oldFlower);
        }

        void assign(BlockPos flower) {
            if (bee.pollinating()) bee.pollinationGoal().stopPollinating();
            bee.setSavedFlowerPos(flower);
        }

        boolean observe() {
            if (trace.isDone()) return true;
            if (trace.frames.isEmpty()) {
                if (!bee.pollinating() || (ready ? count(DWELL, bee) <= 400 : count(UPDATES, bee) == 0)) return false;
                FlightTravelReference.require(oldFlower.equals(bee.getSavedFlowerPos()) && !bee.hasNectar()
                        && bee.getRemainingCooldownBeforeLocatingNewFlower() == 0, "Wrong pre-order state: " + trace.trial);
                path = bee.getNavigation().getPath();
                FlightTravelReference.require(ready || path != null, "Missing parked path: " + trace.trial);
                sample();
                assign(newFlower);
            }
            FlightTravelReference.require(newFlower.equals(bee.getSavedFlowerPos()), "Lost the replacement address: " + trace.trial);
            sample();
            if (trace.isDone()) {
                FlightTravelReference.require(ready ? bee.completions == 1 && newFlower.equals(bee.completedFlower)
                        : bee.completions == 0, "Unexpected completion callback: " + trace.trial);
                bee.discard();
            }
            return trace.isDone();
        }

        void sample() {
            trace.record(bee.pollinating(), bee.hasNectar(), bee.getRemainingCooldownBeforeLocatingNewFlower(),
                    newFlower.equals(bee.getSavedFlowerPos()), path != null && path == bee.getNavigation().getPath());
        }
    }

    private static Field field(String name) {
        try {
            Field out = ModBeePollinateGoal.class.getDeclaredField(name);
            out.setAccessible(true);
            return out;
        } catch (NoSuchFieldException error) { throw new IllegalStateException(error); }
    }

    private static int count(Field field, ResourcefulBee bee) {
        try { return field.getInt(bee.pollinationGoal()); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }
}
