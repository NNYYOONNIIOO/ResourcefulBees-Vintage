import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.common.entities.goals.BeeWanderGoal;
import com.teamresourceful.resourcefulbees.common.entities.pathfinding.BeePathNavigation;
import com.teamresourceful.resourcefulbees.smoke.wander.WanderSelection;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.List;

public final class WanderSelectionReference {
    public static void main(String[] args) throws Exception {
        FlightTravelReference.runGameTest(args, "wander_selection", 200, WanderSelectionReference::test);
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos anchor = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) level.setChunkForced(anchor.x() + x, anchor.z() + z, true);
        BlockPos base = new BlockPos(anchor.getMinBlockX() + 8, 66, anchor.getMinBlockZ() + 8);
        List<WanderSelection> cases = new ArrayList<>();
        for (WanderSelection.Case scene : WanderSelection.CASES) {
            cases.add(observe(level, base, scene));
            base = base.above(WanderSelection.ARENA_STEP);
        }
        FlightTravelReference.writeWitness(helper, List.of(new Gson().toJson(cases)));
    }

    private static WanderSelection observe(ServerLevel world, BlockPos base, WanderSelection.Case scene) {
        if (scene.floor != 0) {
            int r = WanderSelection.ARENA_RADIUS;
            for (int x = -r; x <= r; ++x) for (int z = -r; z <= r; ++z) place(world, base.offset(x, scene.floor, z), Blocks.STONE);
        }
        if (scene.mark == WanderSelection.Mark.TORCH) place(world, base.offset(2, 0, 4), Blocks.TORCH);
        if (scene.mark == WanderSelection.Mark.GLASS) {
            place(world, base.offset(2, 0, 4), Blocks.GLASS);
            place(world, base.offset(2, 3, 4), Blocks.STONE);
        }
        BlockPos hive = scene.hiveX == 0 ? null : base.offset(scene.hiveX, 0, 0);
        if (scene.validHive) place(world, hive, Blocks.BEE_NEST);
        WanderSelection trace = new WanderSelection(scene.id);
        WitnessBee bee = new WitnessBee(world, hive);
        bee.snapTo(base.getX() + 0.5D, base.getY() + 0.25D, base.getZ() + 0.5D, 0, 0);
        bee.observer = new BeePathNavigation(bee, world, () -> true) {
            @Override public boolean isDone() { return !scene.busy; }

            @Override public Path createPath(BlockPos target, int accuracy) {
                FlightTravelReference.require(accuracy == 1, "Donor did not use reach 1");
                trace.requests.add(new int[]{target.getX() - base.getX(), target.getY() - base.getY(), target.getZ() - base.getZ()});
                return null;
            }
        };
        BeeWanderGoal goal = new BeeWanderGoal(bee);
        bee.getRandom().setSeed(scene.seed);
        trace.started = goal.canUse();
        if (trace.started) goal.start();
        trace.nextRandom = bee.getRandom().nextInt(Integer.MAX_VALUE);
        return trace;
    }

    private static void place(ServerLevel level, BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
    }

    private static final class WitnessBee extends Bee {
        private final BlockPos hive;
        private PathNavigation observer;

        WitnessBee(Level level, BlockPos hive) {
            super(EntityTypes.BEE, level);
            this.hive = hive;
        }

        @Override public PathNavigation getNavigation() { return observer == null ? super.getNavigation() : observer; }
        @Override public BlockPos getHivePos() { return hive; }
        @Override public boolean isHiveValid() { return hive != null && level().getBlockEntity(hive) instanceof BeehiveBlockEntity; }
    }
}
