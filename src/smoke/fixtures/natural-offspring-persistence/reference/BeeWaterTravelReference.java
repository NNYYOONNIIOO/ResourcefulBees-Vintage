import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BeeWaterTravelTrace.*;

/** The default coal bee inherits these mechanics from 26.3 Bee and LivingEntity. */
public final class BeeWaterTravelReference {
    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "water_travel", 20, BeeWaterTravelReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos anchor = ChunkPos.containing(origin);
        level.setChunkForced(anchor.x(), anchor.z(), true);
        BlockPos base = new BlockPos(anchor.getMinBlockX() + 7, origin.getY() + 8, anchor.getMinBlockZ() + 7);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -2; y <= 4; y++) {
            boolean rim = Math.abs(x) == 2 || Math.abs(z) == 2;
            set(level, base.offset(x, y, z), (y == -2 || y <= 0 && rim ? Blocks.STONE : y <= 0 ? Blocks.WATER : Blocks.AIR)
                    .defaultBlockState());
        }
        Map<String, List<Frame>> results = new LinkedHashMap<>();
        for (Trial trial : trials()) {
            set(level, base.offset(1, 1, 0), trial.cap
                    ? Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)
                    : Blocks.AIR.defaultBlockState());
            CoalBee bee = new CoalBee(level);
            bee.snapTo(base.getX() + trial.x, base.getY() + trial.y, base.getZ() + 0.5D, 0F, 0F);
            bee.setNoGravity(trial.noGravity);
            bee.setDeltaMovement(trial.vx, trial.vy, trial.vz);
            FloatGoal floatGoal = new FloatGoal(bee);
            List<Frame> frames = new ArrayList<>();
            results.put(trial.name, frames);
            for (int tick = 0; tick < STEPS; tick++) {
                bee.refreshFluids();
                Frame frame = new Frame(position(bee, base), xyz(bee.getDeltaMovement()), bee.isInWater(),
                        floatGoal.canUse(), bee.getFluidHeight(FluidTags.WATER));
                if (trial.jump && tick == 0 && frame.wet) {
                    bee.jumpInWater();
                    frame.jumpDelta = bee.getDeltaMovement().y - frame.incoming[1];
                }
                bee.travel(new Vec3(trial.strafe, trial.vertical, trial.forward));
                frame.finish(position(bee, base), xyz(bee.getDeltaMovement()), bee.isInWater(),
                        bee.horizontalCollision, bee.verticalCollision, bee.onGround());
                frames.add(frame);
            }
        }
        FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(results)));
    }

    private static void set(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        FlightTravelReference.require(level.getBlockState(pos) == state, "Cannot prepare the water pool at " + pos);
    }

    private static double[] position(Bee bee, BlockPos base) {
        return new double[] {bee.getX() - base.getX(), bee.getY() - base.getY(), bee.getZ() - base.getZ()};
    }

    private static double[] xyz(Vec3 vector) {
        return new double[] {vector.x, vector.y, vector.z};
    }

    private static final class CoalBee extends Bee {
        CoalBee(ServerLevel level) {
            super(EntityTypes.BEE, level);
            refreshDimensions();
        }

        @Override protected EntityDimensions getDefaultDimensions(Pose pose) {
            return EntityDimensions.scalable(WIDTH, HEIGHT);
        }

        void refreshFluids() { updateFluidInteraction(); }
        void jumpInWater() { jumpInLiquid(FluidTags.WATER); }
    }
}
