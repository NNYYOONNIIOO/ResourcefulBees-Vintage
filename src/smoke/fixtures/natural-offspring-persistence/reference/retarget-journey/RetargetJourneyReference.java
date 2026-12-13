import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.common.config.BeeConfig;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Natural 26.3 flight from a single spawn and two assignment events; never rebases a visit. */
public final class RetargetJourneyReference {
    private static final long SEED = 109L;
    private static final int HORIZON = 1749;
    private static final BlockPos CENTER = new BlockPos(969, 66, 26);
    private static final BlockPos FIRST = CENTER.offset(2, -1, 0), SECOND = CENTER.offset(0, -1, 3);
    private static final BlockPos HOME = CENTER.offset(-4, -1, 2);
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final Field DWELL = field("pollinationTicks"), ELAPSED = field("ticks"), HOVER = field("nextTarget");
    private static Instant started;

    private record Case(String label, int id, int cooldown, Boolean initialNoGravity) {}

    public static void main(String[] args) throws Exception {
        started = Instant.now();
        List<Case> cases = Files.readAllLines(Path.of(args[0])).stream().map(line -> {
            String[] t = line.split("\t");
            return new Case(t[0], Integer.parseInt(t[1]), Integer.parseInt(t[2]),
                    t[3].equals("native") ? null : Boolean.valueOf(t[3]));
        }).toList();
        require(!cases.isEmpty() && cases.size() <= 6, "One to six sequential scenarios per server session");
        FlightTravelReference.runGameTest(args, "retarget_journey", HORIZON * cases.size() + 50,
                helper -> test(helper, cases));
    }

    private static void test(GameTestHelper helper, List<Case> cases) {
        ServerLevel level = helper.getLevel();
        BeeConfig.manualMode = false;
        // Force one area only. Scenarios run sequentially at the exact same absolute coordinates.
        ChunkPos chunk = ChunkPos.containing(CENTER);
        for (int x = chunk.x() - 2; x <= chunk.x() + 2; ++x) {
            for (int z = chunk.z() - 2; z <= chunk.z() + 2; ++z) level.setChunkForced(x, z, true);
        }
        for (int x = -16; x <= 16; ++x) for (int z = -16; z <= 16; ++z) {
            place(level, CENTER.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        }
        place(level, FIRST, Blocks.COAL_BLOCK.defaultBlockState());
        place(level, SECOND, Blocks.COAL_BLOCK.defaultBlockState());
        place(level, HOME, Blocks.BEE_NEST.defaultBlockState().setValue(BeehiveBlock.FACING, Direction.EAST));
        // Boundaries left a second nest, another out-of-platform nest and a poppy in the Forge arena.
        place(level, CENTER.offset(5, -1, 0), Blocks.BEE_NEST.defaultBlockState());
        place(level, CENTER.offset(48, -1, 0), Blocks.BEE_NEST.defaultBlockState());
        place(level, CENTER.offset(0, 0, 2), Blocks.POPPY.defaultBlockState());
        require(level.getBlockState(CENTER).isAir() && level.getBlockState(CENTER.offset(0, -2, 0)).isAir(),
                "Expected an open arena above and below the one-block platform");
        // In-process vanilla GameTest player: situated as on Forge, no network listener or Dipper implementation.
        var operator = helper.makeMockServerPlayerInLevel();
        operator.snapTo(CENTER.getX() - 1.5D, CENTER.getY(), CENTER.getZ() + 1.5D, 0F, 0F);

        class Matrix {
            final List<String> rows = new ArrayList<>();
            int index;
            Journey journey;

            void next() {
                helper.setTime(6000);
                level.resetWeatherCycle();
                journey = new Journey(level, cases.get(index++), rows);
            }

            void observe(GameTestHelper gameTest, int slotTick) {
                if (journey.bee != null) journey.advance(slotTick);
                if (slotTick != HORIZON) return;
                require(journey.ordered, "Did not get a running first visit: " + journey.trial.label);
                if (journey.bee != null) journey.bee.discard();
                if (index != cases.size()) next();
                else {
                    rows.add(JSON.toJson(Map.of("event", "session", "jvmMainEnteredAt", started.toString(),
                            "observationsEndedAt", Instant.now().toString(), "seed", SEED, "center", xyz(CENTER),
                            "operatorPosition", xyz(operator.position()), "privateGameTest", !level.getServer().isPublished())));
                    FlightTravelReference.writeWitness(gameTest, rows);
                }
            }
        }
        Matrix trials = new Matrix();
        trials.next();
        long start = helper.getTick();
        for (int t = 1; t <= HORIZON * cases.size(); ++t) {
            int slotTick = (t - 1) % HORIZON + 1;
            helper.runAtTickTime(start + t, () -> trials.observe(helper, slotTick));
        }
    }

    private static final class Journey {
        final ServerLevel level;
        final Case trial;
        final List<String> rows;
        ResourcefulBee bee;
        boolean ordered;
        net.minecraft.world.level.pathfinder.Path lastPath;

        Journey(ServerLevel level, Case trial, List<String> rows) {
            this.level = level;
            this.trial = trial;
            this.rows = rows;
            bee = new ResourcefulBee(level);
            require(trial.cooldown >= 20 && trial.cooldown <= 60, "Initial cooldown outside the constructed-bee range");
            require(level.getEntity(trial.id) == null, "Bee entity ID is occupied: " + trial.id);
            bee.setId(trial.id);
            bee.snapTo(CENTER.getX() + 0.5D, CENTER.getY(), CENTER.getZ() + 0.5D, 0F, 0F);
            if (trial.initialNoGravity != null) bee.setNoGravity(trial.initialNoGravity);
            require(level.addFreshEntity(bee) && bee.tickCount == 0 && !bee.hasNectar(), "Did not spawn a new live bee");
            int constructorCooldown = bee.getRemainingCooldownBeforeLocatingNewFlower();
            require(constructorCooldown >= 20 && constructorCooldown <= 60, "Unexpected vanilla constructor cooldown");
            // Forge seeded after construction. Match the independently observed/specified cooldown without consuming this RNG.
            bee.setRemainingCooldownBeforeLocatingNewFlower(trial.cooldown);
            bee.getRandom().setSeed(SEED);
            bee.assignCoalBlock(FIRST);
            bee.setHivePos(HOME);
            require(bee.isHiveValid(), "Assigned hive proxy is not valid");
            record(0, "initial");
        }

        void advance(int tick) {
            require(bee.isAlive() && bee.tickCount == tick, "Not exactly one real level entity tick: " + trial.label + " expected "
                    + tick + " but got " + bee.tickCount + " at " + bee.position());
            record(tick, "tick");
            if (!ordered && bee.visiting()) {
                require(FIRST.equals(bee.getSavedFlowerPos()) && !bee.hasNectar(), "Wrong first visit");
                bee.assignCoalBlock(SECOND);
                require(!bee.visiting() && SECOND.equals(bee.getSavedFlowerPos()) && bee.isHiveValid(), "Bad active retarget");
                ordered = true;
                record(tick, "order");
            }
            if (bee.hasNectar()) {
                require(ordered && bee.completions() == 1 && SECOND.equals(bee.completedFlower()), "Nectar not from the replacement flower");
                bee.discard(); // No RB hive admission in this adapter; nectar is the cutoff.
                bee = null;
            }
        }

        void record(int tick, String phase) {
            var frame = new LinkedHashMap<String,Object>();
            var nav = bee.getNavigation();
            var path = nav.getPath();
            var move = bee.getMoveControl();
            var pollinate = bee.pollinationGoal();
            frame.put("case", trial.label);
            frame.put("phase", phase);
            frame.put("tick", tick);
            frame.put("id", bee.getId());
            frame.put("age", bee.tickCount);
            frame.put("worldTick", level.getGameTime());
            frame.put("pos", xyz(bee.position()));
            frame.put("motion", xyz(bee.getDeltaMovement()));
            frame.put("yaw", bee.getYRot());
            frame.put("pitch", bee.getXRot());
            frame.put("headYaw", bee.getYHeadRot());
            frame.put("onGround", bee.onGround());
            frame.put("verticalCollision", bee.verticalCollision);
            frame.put("horizontalCollision", bee.horizontalCollision);
            frame.put("noGravity", bee.isNoGravity());
            frame.put("visiting", bee.visiting());
            frame.put("nectar", bee.hasNectar());
            frame.put("cooldown", bee.getRemainingCooldownBeforeLocatingNewFlower());
            frame.put("flower", xyz(bee.getSavedFlowerPos()));
            frame.put("home", xyz(bee.getHivePos()));
            frame.put("dwell", integer(DWELL, pollinate));
            frame.put("elapsed", integer(ELAPSED, pollinate));
            frame.put("pathTarget", path == null ? null : xyz(path.getTarget()));
            frame.put("pathIndex", path == null ? null : path.getNextNodeIndex());
            frame.put("pathLength", path == null ? null : path.getNodeCount());
            frame.put("pathReachable", path == null ? null : path.canReach());
            frame.put("pathDone", path == null ? null : path.isDone());
            if (path != null && path != lastPath) {
                var nodes = new ArrayList<int[]>();
                for (int i = 0; i < path.getNodeCount(); ++i) nodes.add(xyz(path.getNodePos(i)));
                frame.put("pathNodesOnReplacement", nodes);
            }
            lastPath = path;
            frame.put("moveGoal", bee.moveGoal());
            frame.put("hoverTarget", xyz((Vec3) get(HOVER, pollinate)));
            frame.put("moveDestination", move.hasWanted() ? new double[] {move.getWantedX(), move.getWantedY(), move.getWantedZ()} : null);
            frame.put("speedModifier", move.getSpeedModifier());
            if (phase.equals("initial")) frame.put("rng", bee.getRandom().getClass().getName());
            rows.add(JSON.toJson(frame));
        }
    }

    private static void place(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        require(level.getBlockState(pos) == state, "Could not set scene block at " + pos);
    }
    private static int[] xyz(BlockPos pos) { return pos == null ? null : new int[]{pos.getX(), pos.getY(), pos.getZ()}; }
    private static double[] xyz(Vec3 vec) { return vec == null ? null : new double[]{vec.x, vec.y, vec.z}; }
    private static void require(boolean ok, String reason) { FlightTravelReference.require(ok, reason); }
    private static Field field(String name) {
        try {
            var field = ModBeePollinateGoal.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    private static Object get(Field field, Object holder) {
        try { return field.get(holder); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }
    private static int integer(Field field, Object holder) { return (int) get(field, holder); }
}
