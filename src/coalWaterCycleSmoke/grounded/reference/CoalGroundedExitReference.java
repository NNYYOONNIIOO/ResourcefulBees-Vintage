import com.teamresourceful.resourcefulbees.smoke.grounded.GroundedExitTrace;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunctionLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.teamresourceful.resourcefulbees.smoke.grounded.GroundedExitTrace.*;

/** Coal-sized native 26.3 Bee with only the native FloatGoal and the fixture seed goal. */
public final class CoalGroundedExitReference {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        require("26.3".equals(SharedConstants.getCurrentVersion().id()), "Wrong fixed reference");
        Path runtime = Path.of("").toRealPath();
        require(args.length == 1, "Supply the private witness path");
        Path output = Path.of(args[0]).toAbsolutePath().normalize();
        require(output.getParent().equals(runtime) && !Files.exists(output), "Expected a fresh private witness");
        var id = Identifier.fromNamespaceAndPath("rbgrounded", "coal_grounded_exit");
        TestFunctionLoader.registerLoader(registrar -> registrar.accept(ResourceKey.create(Registries.TEST_FUNCTION, id),
                helper -> diagnose(() -> test(helper, output))));
        Bootstrap.bootStrap();
        var storage = LevelStorageSource.createDefault(Files.createDirectory(runtime.resolve("test-worlds")))
                .validateAndCreateAccess("coal-grounded-exit");
        Path pack = storage.getLevelPath(LevelResource.DATAPACK_DIR).resolve("rb-grounded");
        Path tests = Files.createDirectories(pack.resolve("data/rbgrounded/test_instance"));
        Files.writeString(pack.resolve("pack.mcmeta"), """
                {"pack":{"description":"Private grounded-exit witness","min_format":[121,0],"max_format":[121,0]}}
                """);
        Files.writeString(tests.resolve("coal_grounded_exit.json"), """
                {"type":"minecraft:function","environment":"minecraft:default","function":"%s",
                 "max_ticks":40,"required":true,"setup_ticks":1,"structure":"minecraft:empty"}
                """.formatted(id));
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(id.toString()), false, 1))
                .getRunningThread().join();
    }

    private static void diagnose(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | Error failure) {
            failure.printStackTrace(System.err);
            throw failure;
        }
    }

    private static void test(GameTestHelper helper, Path output) {
        ServerLevel level = helper.getLevel();
        require(level.getServer() instanceof GameTestServer && level.players().isEmpty(), "Expected a private GameTest");
        ChunkPos chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        level.setChunkForced(chunk.x(), chunk.z(), true);
        List<Trial> trials = new ArrayList<>();
        for (int lane = 0; lane < CASES.size(); lane++) {
            trials.add(new Trial(level, new BlockPos(chunk.getMinBlockX() + 7, floorY(lane), chunk.getMinBlockZ() + 7), lane));
        }
        long start = helper.getTick();
        helper.runAtTickTime(start + 2, () -> diagnose(() -> trials.forEach(Trial::land)));
        helper.runAtTickTime(start + EXIT_AGE, () -> diagnose(() -> {
            List<String> rows = new ArrayList<>();
            rows.add(SCHEMA + "\treference");
            for (Trial trial : trials) {
                rows.add(trial.sample());
                trial.bee.discard();
            }
            rows.add(SENTINEL);
            try {
                Files.write(output, rows, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (IOException error) {
                throw new IllegalStateException("Cannot write grounded-exit samples", error);
            }
            helper.succeed();
        }));
    }

    private static void place(ServerLevel level, BlockPos pos, Block block) {
        var state = block.defaultBlockState();
        level.setBlock(pos, state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        require(level.getBlockState(pos) == state, "Cannot place fixture block at " + pos);
    }

    private static final class Trial {
        final int lane;
        final BlockPos dry;
        final CoalBee bee;
        boolean wetBefore, grounded;
        double before;

        Trial(ServerLevel level, BlockPos wet, int lane) {
            this.lane = lane;
            dry = wet.offset(3, 0, 0);
            place(level, wet.below(), Blocks.STONE);
            place(level, wet, Blocks.WATER);
            place(level, wet.above(), Blocks.WATER);
            place(level, dry.below(), Blocks.STONE);
            for (int y = 0; y < 3; y++) place(level, dry.above(y), Blocks.AIR);
            bee = new CoalBee(level, lane);
            bee.setId(42000 + lane * 2);
            bee.setNoGravity(true);
            bee.setPersistenceRequired();
            bee.snapTo(wet.getX() + 0.5D, wet.getY() + 0.125D, wet.getZ() + 0.5D, 0F, 0F);
            require(level.addFreshEntity(bee), "Cannot spawn reference bee");
        }

        void land() {
            wetBefore = bee.tickCount == 2 && bee.isInWater() && bee.floating.isRunning();
            require(wetBefore, "Reference swimming must be running at age 2");
            bee.snapTo(dry.getX() + 0.5D, dry.getY() + 0.0625D, dry.getZ() + 0.5D, 0F, 0F);
            bee.move(MoverType.SELF, new Vec3(0D, -0.125D, 0D));
            grounded = bee.onGround();
            require(grounded && bee.getY() == dry.getY(), "Reference did not collide with dry stone");
            bee.setDeltaMovement(0D, incoming(lane), 0D);
            before = bee.getDeltaMovement().y;
        }

        String sample() {
            return GroundedExitTrace.sample("ref", lane, bee.tickCount, wetBefore, grounded, bee.isInWater(),
                    bee.isEyeInFluid(FluidTags.WATER), bee.floating.isRunning(), bee.isJumping(), before,
                    bee.jumps, bee.impulse, bee.getY() - dry.getY(), bee.getDeltaMovement().y);
        }
    }

    private static final class CoalBee extends Bee {
        final int lane;
        WrappedGoal floating;
        int jumps;
        double impulse;

        CoalBee(ServerLevel level, int lane) {
            super(EntityTypes.BEE, level);
            this.lane = lane;
            refreshDimensions();
        }

        @Override protected EntityDimensions getDefaultDimensions(Pose pose) {
            return EntityDimensions.scalable(0.7F, 0.6F);
        }

        @Override protected void registerGoals() {
            super.registerGoals();
            var nativeGoals = List.copyOf(goalSelector.getAvailableGoals());
            Goal swim = nativeGoals.stream().map(WrappedGoal::getGoal).filter(goal -> goal.getClass() == FloatGoal.class)
                    .findFirst().orElseThrow();
            for (var entry : nativeGoals) goalSelector.removeGoal(entry.getGoal());
            for (var entry : List.copyOf(targetSelector.getAvailableGoals())) targetSelector.removeGoal(entry.getGoal());
            goalSelector.addGoal(0, new Goal() {
                @Override public boolean canUse() { return true; }
                @Override public boolean requiresUpdateEveryTick() { return true; }
                @Override public void tick() {
                    if (tickCount == EXIT_AGE) getRandom().setSeed(exitSeed(lane));
                }
            });
            goalSelector.addGoal(10, swim);
            floating = goalSelector.getAvailableGoals().stream().filter(entry -> entry.getGoal() == swim).findFirst().orElseThrow();
        }

        @Override public void jumpFromGround() {
            require(tickCount == EXIT_AGE && onGround() && !isInWater() && !isInLava() && !isSprinting(),
                    "Wrong reference ground-jump branch");
            require(getDeltaMovement().y == incoming(lane), "Incoming reference velocity changed before the jump");
            super.jumpFromGround();
            jumps++;
            impulse = getDeltaMovement().y;
        }
    }
}
