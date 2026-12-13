import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.config.BeeConfig;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.lang.Math.abs;

/** Drive the unchanged donor goal against loaded pigs, without any intervening world ticks. */
public final class EntityFlowerReference {
    private static final Field ELAPSED = goalField("ticks"), DWELL = goalField("pollinationTicks");

    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "entity_flower", 20, EntityFlowerReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var base = new BlockPos(chunk.getMinBlockX() + 7, 68, chunk.getMinBlockZ() + 7);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) for (int y = 0; y <= 4; y++) {
            boolean wall = abs(x) == 4 || abs(z) == 4 || y == 0 || y == 4;
            level.setBlock(base.offset(x, y, z), (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState(),
                    Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        }

        var gson = new Gson();
        boolean priorMode = BeeConfig.manualMode;
        List<String> rows;
        try {
            rows = List.of(gson.toJson(runMode(level, base, false)), gson.toJson(runMode(level, base, true)));
        } finally {
            BeeConfig.manualMode = priorMode;
        }
        FlightTravelReference.writeWitness(helper, rows);
    }

    private static Witness runMode(ServerLevel level, BlockPos base, boolean manual) {
        BeeConfig.manualMode = manual;
        Map<String, Frame> frames = new LinkedHashMap<>();
        try (var live = new Trial(level, base)) {
            live.searchAndStart();
            frames.put("search", live.frame());
            live.hoverAt(live.first);
            for (int age = 5; age <= 15; age += 2) live.update(age);
            frames.put("before-order", live.frame());

            live.orderSecond();
            frames.put("order", live.frame());
            snap(live.second, live.movedPos);
            live.hoverAt(live.second);
            live.update(17);
            frames.put("off-cadence", live.frame());
            live.update(25);
            frames.put("on-cadence", live.frame());

            // Keep the timeout leg away from the current flower, as in the Forge trial.
            snap(live.bee, base.offset(-3, 1, 0));
            int age = 25;
            for (int elapsed = 8; elapsed < 600; elapsed++) live.update(age += 2);
            frames.put("update-600", live.frame());
            live.update(age + 2);
            frames.put("update-601", live.frame());
            live.probeMovement(() -> {
                if (!live.goal.canContinueToUse()) live.goal.stop();
            });
            frames.put("after-stop", live.frame());
        }

        try (var dead = new Trial(level, base)) {
            dead.searchAndStart();
            dead.first.discard();
            FlightTravelReference.require(level.getEntity(dead.first.getId()) == null,
                    "Discarded pig still resolves by runtime ID");
            frames.put("dead-before-check", dead.frame());
            // Observe only the continuation check. Do not tick, stop, or clear the target ourselves.
            dead.probeMovement(dead.goal::canContinueToUse);
            frames.put("dead-after-check", dead.frame());
        }
        return new Witness(manual ? "manual" : "default", frames);
    }

    private record Witness(String mode, Map<String, Frame> frames) {}

    private record Frame(int elapsed, int dwell, boolean active, boolean nectar, int cooldown,
                         String saved, String target, boolean movement) {}

    private static final class Trial implements AutoCloseable {
        final ServerLevel level;
        final BlockPos firstPos, secondPos, movedPos;
        final ResourcefulBee bee;
        final ModBeePollinateGoal goal;
        final Mob first;
        Mob second;
        boolean movement;

        Trial(ServerLevel level, BlockPos base) {
            this.level = level;
            firstPos = base.offset(1, 1, 0);
            secondPos = base.offset(2, 1, 0);
            movedPos = base.offset(2, 1, 1);
            first = spawnPig(firstPos);
            bee = ResourcefulBee.forPigFlowers(level);
            goal = bee.pollinationGoal();
            spawn(bee, base.above());
        }

        void searchAndStart() {
            FlightTravelReference.require(bee.getSavedFlowerPos() == null && bee.entityFlower == 0 && !bee.hasNectar(),
                    "Expected an unordered bee before natural search");
            bee.setRemainingCooldownBeforeLocatingNewFlower(0);
            bee.tickCount = 5;
            bee.getRandom().setSeed(0L);
            probeMovement(() -> {
                for (int attempt = 0; attempt < 64; attempt++) {
                    if (goal.canUse()) {
                        FlightTravelReference.require(firstPos.equals(bee.getSavedFlowerPos()) && bee.entityFlower == first.getId(),
                                "Natural search did not choose the first loaded pig");
                        goal.start();
                        return;
                    }
                    FlightTravelReference.require(bee.getRemainingCooldownBeforeLocatingNewFlower() == 0,
                            "Natural search ran but did not find a loaded pig");
                }
                throw new IllegalStateException("Natural search never passed the RNG gate");
            });
        }

        void orderSecond() {
            second = spawnPig(secondPos);
            // Only the bee writes in the pinned HoneyDipperItem.interactLivingEntity branch.
            bee.entityFlower = second.getId();
            bee.setSavedFlowerPos(second.blockPosition());
        }

        void hoverAt(Mob flower) {
            bee.snapTo(flower.getX(), flower.getBoundingBox().maxY, flower.getZ(), 0F, 0F);
        }

        void update(int age) {
            bee.tickCount = age;
            probeMovement(goal::tick);
        }

        void probeMovement(Runnable action) {
            var control = bee.getMoveControl();
            double sentinelX = bee.getX() + 1024.0D;
            control.setWantedPosition(sentinelX, bee.getY(), bee.getZ(), 0.5D);
            action.run();
            // The controller and navigator are never ticked; a retained search path is not a write.
            movement |= control.getWantedX() != sentinelX;
        }

        Frame frame() {
            BlockPos pos = bee.getSavedFlowerPos();
            String saved = pos == null ? "none" : firstPos.equals(pos) ? "first" : secondPos.equals(pos) ? "second"
                    : movedPos.equals(pos) ? "moved" : "other";
            int id = bee.entityFlower;
            String target = id == 0 ? "none" : id == first.getId() ? "first"
                    : second != null && id == second.getId() ? "second" : "other";
            var frame = new Frame(count(ELAPSED, goal), count(DWELL, goal), goal.isPollinating(), bee.hasNectar(),
                    bee.getRemainingCooldownBeforeLocatingNewFlower(), saved, target, movement);
            movement = false;
            return frame;
        }

        private Mob spawnPig(BlockPos pos) {
            var pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
            FlightTravelReference.require(pig != null, "Could not create pig");
            pig.setNoAi(true);
            spawn(pig, pos);
            return pig;
        }

        private void spawn(Entity entity, BlockPos pos) {
            snap(entity, pos);
            FlightTravelReference.require(level.addFreshEntity(entity) && level.getEntity(entity.getId()) == entity,
                    "Could not register loaded " + entity.getType());
        }

        @Override public void close() {
            bee.discard();
            if (!first.isRemoved()) first.discard();
            if (second != null) second.discard();
        }
    }

    private static void snap(Entity entity, BlockPos pos) {
        entity.snapTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 0F, 0F);
    }

    private static Field goalField(String name) {
        try {
            Field result = ModBeePollinateGoal.class.getDeclaredField(name);
            result.setAccessible(true);
            return result;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    private static int count(Field field, ModBeePollinateGoal goal) {
        try { return field.getInt(goal); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }
}
