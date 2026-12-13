import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import com.teamresourceful.resourcefulbees.common.config.BeeConfig;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationStartTrace;
import com.teamresourceful.resourcefulbees.smoke.pollination.PollinationStartTrace.Scenario;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.LegacyRandomSource;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The unchanged donor goal runs through 26.3 Mob's real server AI and GoalSelector. */
public final class PollinationStartReference {
    private static final int WINDOW = PollinationStartTrace.TICKS + 5;
    private static final Field UPDATES = updatesField();

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "pollination_start", 2 * WINDOW + 2, PollinationStartReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var base = new BlockPos(chunk.getMinBlockX() + 4, 68, chunk.getMinBlockZ() + 5);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        Map<String, Map<String, PollinationStartTrace>> modes = new TreeMap<>();
        class Matrix {
            List<Visit> visits;
            Map<String, PollinationStartTrace> results;
            void spawn(String mode) {
                BeeConfig.manualMode = "manual".equals(mode);
                visits = new ArrayList<>();
                results = new TreeMap<>();
                modes.put(mode, results);
                for (Scenario scenario : PollinationStartTrace.SCENARIOS) {
                    visits.add(new Visit(level, base.above(visits.size() * 6), scenario));
                }
            }
            boolean observe() {
                for (Visit visit : visits) if (!results.containsKey(visit.name) && visit.observe()) {
                    results.put(visit.name, visit.trace);
                    visit.bee.discard();
                    if (visit.pig != null) visit.pig.discard();
                }
                return results.size() == visits.size();
            }
        }
        Matrix matrix = new Matrix();
        matrix.spawn("default");
        for (int i = 1; i <= 2 * WINDOW; i++) {
            int tick = i;
            helper.runAtTickTime(helper.getTick() + tick, () -> {
                boolean done = matrix.observe();
                if (tick == WINDOW) {
                    FlightTravelReference.require(done, "Default selector traces did not finish");
                    matrix.spawn("manual");
                } else if (tick == 2 * WINDOW) {
                    FlightTravelReference.require(done, "Manual selector traces did not finish");
                    FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(modes)));
                }
            });
        }
    }

    private static final class Visit {
        final String name;
        final ResourcefulBee bee;
        final Mob pig;
        final BlockPos candidate, stale;
        final PollinationStartTrace trace;

        Visit(ServerLevel level, BlockPos base, Scenario scenario) {
            name = scenario.name;
            candidate = base.offset(2, 1, 0);
            stale = base.offset(3, 1, 1);
            for (int x = -1; x <= 5; x++) for (int y = 0; y <= 4; y++) for (int z = -2; z <= 2; z++) {
                boolean wall = x == -1 || x == 5 || y == 0 || y == 4 || Math.abs(z) == 2;
                level.setBlock(base.offset(x, y, z), (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState(),
                        Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
            }
            if (scenario.entity) {
                pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
                FlightTravelReference.require(pig != null, "Could not construct flower pig");
                pig.setNoAi(true);
                pig.setNoGravity(true);
                pig.snapTo(candidate.getX() + 0.5D, candidate.getY(), candidate.getZ() + 0.5D, 0F, 0F);
                FlightTravelReference.require(level.addFreshEntity(pig), "Could not spawn flower pig");
            } else {
                pig = null;
                if (scenario.candidate) level.setBlock(candidate, Blocks.COAL_BLOCK.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
            }
            ResourcefulBee created;
            do { created = ResourcefulBee.forStartSearch(level, scenario.entity); }
            while ((created.getId() & 1) != scenario.parity);
            bee = created;
            trace = new PollinationStartTrace(bee.getId(), scenario);
            bee.snapTo(base.getX() + 0.5D, base.getY() + 2.5D, base.getZ() + 0.5D, 0F, 0F);
            bee.tickCount = scenario.age;
            bee.setRemainingCooldownBeforeLocatingNewFlower(scenario.cooldown);
            if (scenario.cached) bee.setSavedFlowerPos(scenario.validCache() ? candidate : stale);
            bee.setProbeRandom(new LegacyRandomSource(602L) {
                @Override public float nextFloat() {
                    Float roll = trace.startRoll(ModBeePollinateGoal.class.getName(), "canBeeStart");
                    return roll == null ? super.nextFloat() : roll;
                }
            });
            FlightTravelReference.require(!bee.hasNectar() && level.addFreshEntity(bee), "Could not spawn " + name);
            observe();
        }

        boolean observe() {
            FlightTravelReference.require(bee.isAlive() && !bee.hasNectar(), "Wrong starting bee state: " + name);
            BlockPos flower = bee.getSavedFlowerPos();
            String address = flower == null ? "none" : flower.equals(candidate) ? "candidate" : flower.equals(stale) ? "stale" : "other";
            try {
                return trace.observe(bee.tickCount, bee.getRemainingCooldownBeforeLocatingNewFlower(), address,
                        bee.pollinating(), UPDATES.getInt(bee.pollinationGoal()));
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        }
    }

    private static Field updatesField() {
        try {
            Field field = ModBeePollinateGoal.class.getDeclaredField("ticks");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException error) { throw new IllegalStateException(error); }
    }
}
