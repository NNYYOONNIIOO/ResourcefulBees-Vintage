import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.config.BeeConfig;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationReplayTrace;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationReplayTrace.Case;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Real 26.3 selector, travel and unmodified donor goal after the cached flower becomes eligible. */
public final class PollinationReplayReference {
    private static final int WINDOW = PollinationReplayTrace.LIMIT + 5;
    private static final Field ELAPSED = field("ticks"), DWELL = field("pollinationTicks"), TARGET = field("nextTarget");

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "pollination_replay", 2 * WINDOW + 2, PollinationReplayReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var base = new BlockPos(chunk.getMinBlockX() + 1, 80, chunk.getMinBlockZ() + 1);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        Map<String, Map<String, PollinationReplayTrace>> modes = new TreeMap<>();
        class Matrix {
            final Map<Case, Visit> visits = new EnumMap<>(Case.class);
            Map<String, PollinationReplayTrace> results;
            void spawn(String mode) {
                BeeConfig.manualMode = "manual".equals(mode);
                visits.clear();
                results = new TreeMap<>();
                modes.put(mode, results);
                for (Case trial : Case.values()) visits.put(trial, new Visit(level, base.above(trial.ordinal() * 9), trial));
            }
            boolean observe() {
                for (var entry : visits.entrySet()) {
                    var key = entry.getKey().name().toLowerCase(Locale.ROOT);
                    var visit = entry.getValue();
                    if (!results.containsKey(key) && visit.observe()) {
                        results.put(key, visit.trace);
                        visit.bee.discard();
                    }
                }
                return results.size() == visits.size();
            }
        }
        var matrix = new Matrix();
        matrix.spawn("default");
        for (int i = 1; i <= 2 * WINDOW; i++) {
            int tick = i;
            helper.runAtTickTime(helper.getTick() + tick, () -> {
                boolean done = matrix.observe();
                if (tick == WINDOW) {
                    FlightTravelReference.require(done, "Default replay did not finish");
                    matrix.spawn("manual");
                } else if (tick == 2 * WINDOW) {
                    FlightTravelReference.require(done, "Manual replay did not finish");
                    FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(modes)));
                }
            });
        }
    }

    private static final class Visit {
        final BlockPos flower;
        final ResourcefulBee bee;
        final PollinationReplayTrace trace;

        Visit(ServerLevel level, BlockPos flower, Case trial) {
            this.flower = flower;
            for (int x = -1; x <= 14; x++) for (int z = -1; z <= 7; z++) for (int y = -2; y <= 5; y++) {
                level.setBlock(flower.offset(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
            }
            level.setBlock(flower, Blocks.COAL_BLOCK.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
            ResourcefulBee created;
            do { created = new ResourcefulBee(level); } while ((created.getId() & 1) != 0);
            bee = created;
            trace = new PollinationReplayTrace(bee.getId(), ModBeePollinateGoal.class);
            bee.snapTo(flower.getX() + trial.x, flower.getY() + trial.y, flower.getZ() + trial.z, 0F, 0F);
            bee.setYHeadRot(0F);
            bee.setYBodyRot(0F);
            bee.setDeltaMovement(Vec3.ZERO);
            bee.setOnGround(false);
            bee.setNoGravity(true);
            bee.tickCount = PollinationReplayTrace.START_AGE;
            bee.setRemainingCooldownBeforeLocatingNewFlower(0);
            bee.setSavedFlowerPos(flower);
            bee.setProbeRandom(new LegacyRandomSource(PollinationReplayTrace.SEED) {
                @Override public float nextFloat() {
                    Float roll = trace.nextGoalFloat();
                    return roll == null ? super.nextFloat() : roll;
                }
                @Override public int nextInt(int bound) {
                    Integer roll = trace.nextGoalInt(bound);
                    return roll == null ? super.nextInt(bound) : roll;
                }
            });
            FlightTravelReference.require(!bee.hasNectar() && level.addFreshEntity(bee), "Could not spawn replay specimen " + trial);
            observe();
        }

        boolean observe() {
            var saved = bee.getSavedFlowerPos();
            FlightTravelReference.require(bee.isAlive() && (saved == null || saved.equals(flower)), "Wrong replay specimen state");
            var move = bee.getMoveControl();
            var goal = bee.pollinationGoal();
            try {
                var target = (Vec3) TARGET.get(goal);
                var velocity = bee.getDeltaMovement();
                return trace.observe(bee.tickCount, bee.pollinating(), saved != null, bee.hasNectar(), ELAPSED.getInt(goal),
                        DWELL.getInt(goal), bee.getRemainingCooldownBeforeLocatingNewFlower(), relative(bee.getX(), bee.getY(), bee.getZ()),
                        new double[]{velocity.x, velocity.y, velocity.z}, bee.getYRot(), bee.getXRot(), bee.getYHeadRot(),
                        bee.onGround(), bee.horizontalCollision, bee.verticalCollision, bee.isNoGravity(),
                        target == null ? null : relative(target.x, target.y, target.z),
                        move.getSpeedModifier() == 0 ? null : relative(move.getWantedX(), move.getWantedY(), move.getWantedZ()),
                        move.getSpeedModifier());
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        }

        private double[] relative(double x, double y, double z) {
            return new double[]{x - flower.getX(), y - flower.getY(), z - flower.getZ()};
        }
    }

    private static Field field(String name) {
        try {
            var field = ModBeePollinateGoal.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException error) { throw new IllegalStateException(error); }
    }
}
