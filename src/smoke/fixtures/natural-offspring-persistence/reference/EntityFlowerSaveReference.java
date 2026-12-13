import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.config.BeeConfig;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.lang.Math.abs;

/**
 * Vanilla 26.3 Bee base NBT plus the unchanged donor {@link ModBeePollinateGoal},
 * not a full mod save or world reload. The donor ResourcefulBee's extra save methods
 * do not serialize the runtime flower ID or flower-search cooldown either.
 */
public final class EntityFlowerSaveReference {
    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "entity_flower_save", 20, EntityFlowerSaveReference::test);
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
        var pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
        FlightTravelReference.require(pig != null, "Could not create pig");
        ResourcefulBee writer = null, loaded = null;
        try {
            pig.setNoAi(true);
            snap(pig, base.offset(1, 1, 0));
            register(level, pig);
            BlockPos oldPos = pig.blockPosition();

            writer = ResourcefulBee.forPigFlowers(level);
            snap(writer, base.above());
            register(level, writer);
            writer.setRemainingCooldownBeforeLocatingNewFlower(0);
            startAt(writer, 5);
            int writerTarget = writer.entityFlower;
            FlightTravelReference.require(oldPos.equals(writer.getSavedFlowerPos()) && writerTarget != 0
                    && level.getEntity(writerTarget) == pig, "Writer did not find the loaded pig");

            BlockPos movedPos = oldPos.offset(1, 0, 1);
            snap(pig, movedPos);
            FlightTravelReference.require(movedPos.equals(pig.blockPosition()) && level.getEntity(writerTarget) == pig,
                    "The same loaded pig must be in the moved cell");
            // No goal update after the move: Bee's flower_pos still holds the old cell.
            writer.setRemainingCooldownBeforeLocatingNewFlower(347);
            CompoundTag decoded = roundTrip(writer);
            var savedUuid = writer.getUUID();
            writer.discard();

            loaded = ResourcefulBee.forPigFlowers(level);
            int constructorCooldown = cooldown(loaded);
            var freshUuid = loaded.getUUID();
            FlightTravelReference.require(loaded.getSavedFlowerPos() == null && loaded.entityFlower == 0,
                    "Expected a fresh adapter before loading");
            var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), decoded);
            FlightTravelReference.require(oldPos.equals(input.read("flower_pos", BlockPos.CODEC).orElse(null)),
                    "Serialized flower_pos did not contain the old cell");
            loaded.load(input);
            boolean savedCoordinate = oldPos.equals(loaded.getSavedFlowerPos());
            boolean runtimeIdReset = loaded.entityFlower == 0;
            int savedCooldown = cooldown(loaded);
            FlightTravelReference.require(!freshUuid.equals(savedUuid) && savedUuid.equals(loaded.getUUID()),
                    "Entity UUID did not carry over through NBT");
            FlightTravelReference.require(savedCoordinate && runtimeIdReset, "Expected the old cell without a runtime ID");
            FlightTravelReference.require(savedCooldown == constructorCooldown && savedCooldown >= 20 && savedCooldown <= 60,
                    "Load changed the fresh flower-search cooldown: " + constructorCooldown + " -> " + savedCooldown);
            register(level, loaded);

            return new Witness(manual ? "manual" : "default", savedCoordinate, runtimeIdReset, savedCooldown,
                    trace(loaded, pig, oldPos, movedPos, savedCooldown));
        } finally {
            if (loaded != null) loaded.discard();
            if (writer != null && !writer.isRemoved()) writer.discard();
            pig.discard();
        }
    }

    private static CompoundTag roundTrip(ResourcefulBee writer) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, writer.registryAccess());
        writer.saveWithoutId(output);
        var bytes = new ByteArrayOutputStream();
        try {
            NbtIo.writeCompressed(output.buildResult(), bytes);
            return NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.create(1L << 20));
        } catch (IOException error) {
            throw new IllegalStateException("Bee base NBT round trip failed", error);
        }
    }

    private static Map<String, Stage> trace(ResourcefulBee bee, Entity pig, BlockPos oldPos, BlockPos movedPos,
                                             int savedCooldown) {
        Map<String, Stage> stages = new LinkedHashMap<>();
        var goal = bee.pollinationGoal();
        FlightTravelReference.require(!canUseAt(bee, 0), "Fresh constructor cooldown did not gate start");
        sample(stages, "initial-gated", bee, pig, oldPos, movedPos, new Stage(false, "old", "none", savedCooldown, false));

        // Model cooldown expiry explicitly so there are no intervening world or goal ticks.
        bee.setRemainingCooldownBeforeLocatingNewFlower(0);
        startAt(bee, 61); // An existing address can start even off the new-search cadence.
        sample(stages, "stale-start", bee, pig, oldPos, movedPos, new Stage(true, "old", "none", 0, false));
        FlightTravelReference.require(!goal.canContinueToUse(), "Stale address without a runtime ID was not rejected");
        sample(stages, "stale-rejected", bee, pig, oldPos, movedPos, new Stage(true, "none", "none", 0, false));
        goal.stop();
        sample(stages, "formal-stop", bee, pig, oldPos, movedPos, new Stage(false, "none", "none", 200, false));
        FlightTravelReference.require(!canUseAt(bee, 65), "Stop cooldown did not gate a cadence-eligible retry");
        sample(stages, "retry-gated", bee, pig, oldPos, movedPos, new Stage(false, "none", "none", 200, false));

        bee.setRemainingCooldownBeforeLocatingNewFlower(0);
        FlightTravelReference.require(!canUseAt(bee, 261), "Address cleared but search ran off cadence");
        startAt(bee, 265);
        sample(stages, "research", bee, pig, oldPos, movedPos, new Stage(true, "moved", "pig", 0, false));
        return stages;
    }

    private static boolean canUseAt(ResourcefulBee bee, int age) {
        bee.tickCount = age;
        bee.getRandom().setSeed(0L); // First nextFloat is above the donor's 0.7 gate in 26.3.
        return bee.pollinationGoal().canUse();
    }

    private static void startAt(ResourcefulBee bee, int age) {
        FlightTravelReference.require(canUseAt(bee, age), "Pollination start gate did not open at age " + age);
        bee.pollinationGoal().start();
    }

    private static void sample(Map<String, Stage> stages, String name, ResourcefulBee bee, Entity pig,
                               BlockPos oldPos, BlockPos movedPos, Stage expected) {
        BlockPos pos = bee.getSavedFlowerPos();
        String address = pos == null ? "none" : oldPos.equals(pos) ? "old" : movedPos.equals(pos) ? "moved" : "other";
        int id = bee.entityFlower;
        String target = id == 0 ? "none" : bee.level().getEntity(id) == pig ? "pig" : "other";
        var stage = new Stage(bee.pollinating(), address, target, cooldown(bee), bee.hasNectar());
        FlightTravelReference.require(stage.equals(expected), name + ": expected " + expected + ", got " + stage);
        stages.put(name, stage);
    }

    private static int cooldown(ResourcefulBee bee) {
        return bee.getRemainingCooldownBeforeLocatingNewFlower();
    }

    private static void register(ServerLevel level, Entity entity) {
        FlightTravelReference.require(level.addFreshEntity(entity) && level.getEntity(entity.getId()) == entity,
                "Could not register loaded " + entity.getType());
    }

    private static void snap(Entity entity, BlockPos pos) {
        entity.snapTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 0F, 0F);
    }

    private record Stage(boolean started, String address, String target, int cooldown, boolean nectar) {}

    private record Witness(String mode, boolean savedCoordinate, boolean runtimeIdReset, int savedCooldown,
                           Map<String, Stage> stages) {}
}
