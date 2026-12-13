import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunctionLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.teamresourceful.resourcefulbees.smoke.watercycle.WaterCycleTrace.*;

/** Fixed 26.3 inheritance proxy: real Bee/LivingEntity ticks and FloatGoal, not a loaded NeoForge RB entity. */
public final class CoalWaterCycleReference {
    private static final Field WET_TICKS = wetCounter();

    public static void main(String[] args) throws Exception {
        var id = Identifier.fromNamespaceAndPath("rbwatercycle", "coal_water_cycle");
        SharedConstants.tryDetectVersion();
        require("26.3".equals(SharedConstants.getCurrentVersion().id()), "Wrong vanilla reference version");
        Path runtime = Path.of("").toRealPath();
        require(args.length == 1, "Supply the private witness path");
        Path output = Path.of(args[0]).toAbsolutePath().normalize();
        require(output.getParent().equals(runtime) && !Files.exists(output), "Need a fresh private reference output");
        privateProfile();
        TestFunctionLoader.registerLoader(registrar -> registrar.accept(ResourceKey.create(Registries.TEST_FUNCTION, id),
                helper -> diagnose("setup", () -> {
                    ServerLevel level = helper.getLevel();
                    require(level.getServer() instanceof GameTestServer && !level.getServer().isDedicatedServer()
                            && !level.getServer().isPublished() && level.players().isEmpty(), "Expected a private headless GameTest");
                    test(helper, output);
                })));
        Bootstrap.bootStrap();
        Path worlds = Files.createDirectory(runtime.resolve("test-worlds"));
        var storage = LevelStorageSource.createDefault(worlds).validateAndCreateAccess("coal-water-cycle");
        var pack = storage.getLevelPath(LevelResource.DATAPACK_DIR).resolve("rb-coal-water-cycle");
        var instances = Files.createDirectories(pack.resolve("data/rbwatercycle/test_instance"));
        Files.writeString(pack.resolve("pack.mcmeta"), """
                {"pack":{"description":"Private coal water-cycle witness","min_format":[121,0],"max_format":[121,0]}}
                """);
        Files.writeString(instances.resolve("coal_water_cycle.json"), """
                {"type":"minecraft:function","environment":"minecraft:default","function":"%s",
                 "max_ticks":%d,"required":true,"setup_ticks":1,"structure":"minecraft:empty"}
                """.formatted(id, BREATH_TICKS + 20));
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(id.toString()), false, 1))
                .getRunningThread().join();
    }

    private static void privateProfile() {
        require(!Files.exists(Path.of("eula.txt")) && !Files.exists(Path.of("server.properties")), "Unexpected dedicated-server file");
    }

    private static void diagnose(String stage, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | Error failure) {
            printFailure(stage, failure);
            throw failure;
        }
    }

    private static void printFailure(String stage, Throwable failure) {
        System.err.println("RB_WATER_CYCLE_FAILURE\t" + stage);
        failure.printStackTrace(System.err);
    }

    private static void test(GameTestHelper helper, Path output) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        level.setChunkForced(chunk.x(), chunk.z(), true);
        List<Trial> trials = new ArrayList<>();
        for (int lane = BREATH; lane < FLOAT_LANES; lane++) {
            trials.add(new Trial(level, new BlockPos(chunk.getMinBlockX() + 7, arenaHeight(0, lane), chunk.getMinBlockZ() + 7), lane));
        }
        List<String> rows = new ArrayList<>();
        rows.add(SCHEMA + "\treference");
        long start = helper.getTick();
        System.err.println("RB_WATER_CYCLE_READY\t" + trials.size() + "\tgameTestTick=" + start);
        for (int t = 1; t <= BREATH_TICKS; t++) {
            int tick = t;
            helper.runAtTickTime(start + tick, () -> {
                for (Trial trial : trials) {
                    if (tick > duration(trial.lane)) continue;
                    diagnose(laneName(trial.lane) + "/" + tick, () -> {
                        rows.add(trial.observe(tick));
                        if (tick == duration(trial.lane)) trial.bee.discard();
                        else trial.prepare(tick + 1);
                    });
                }
                if (tick == BREATH_TICKS) diagnose("write-witness", () -> {
                    rows.add(SENTINEL);
                    privateProfile();
                    try {
                        Files.write(output, rows, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    } catch (IOException error) {
                        throw new IllegalStateException("Cannot persist the fixed reference rows", error);
                    }
                    helper.succeed();
                });
            });
        }
    }

    private static void build(ServerLevel level, BlockPos base) {
        Block[] blocks = {Blocks.AIR, Blocks.STONE, Blocks.WATER};
        for (int x = X_MIN; x <= X_MAX; x++) for (int y = Y_MIN; y <= Y_MAX; y++) for (int z = Z_MIN; z <= Z_MAX; z++) {
            BlockPos at = base.offset(x, y, z);
            var state = blocks[block(x, y, z)].defaultBlockState();
            level.setBlock(at, state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
            require(level.getBlockState(at) == state, "Wrong reference arena state at " + at);
        }
    }

    private static Field wetCounter() {
        try {
            Field field = Bee.class.getDeclaredField("underWaterTicks");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Fixed 26.3 Bee counter is missing", e);
        }
    }

    private static final class Trial {
        final int lane;
        final BlockPos base;
        final CoalBee bee;
        final WrappedGoal floating;

        Trial(ServerLevel level, BlockPos base, int lane) {
            this.lane = lane;
            this.base = base;
            build(level, base);
            bee = new CoalBee(level);
            bee.setId(entityId(0, lane));
            bee.getRandom().setSeed(seed(lane));
            bee.setPersistenceRequired();
            bee.setNoGravity(lane != BREATH);
            if (lane == BREATH) {
                bee.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HEALTH);
                bee.setHealth(HEALTH);
            }
            require(bee.getAirSupply() == 300 && bee.tickCount == 0
                    && bee.getBbWidth() == WIDTH && bee.getBbHeight() == HEIGHT, "Wrong initial reference bee");
            floating = bee.getGoalSelector().getAvailableGoals().stream()
                    .filter(entry -> entry.getPriority() == 10 && entry.getGoal().getClass() == FloatGoal.class)
                    .findFirst().orElseThrow();
            prepare(1);
            require(level.addFreshEntity(bee), "Cannot spawn reference " + laneName(lane));
        }

        void prepare(int tick) {
            bee.attacks.clear();
            bee.losses.clear();
            if (reposition(lane, tick)) {
                bee.snapTo(base.getX() + (wet(lane, tick) ? WET_X : DRY_X), base.getY() + FEET_Y, base.getZ() + Z, 0F, 0F);
                bee.setDeltaMovement(Vec3.ZERO);
            }
        }

        String observe(int tick) {
            require(bee.isAlive() && bee.tickCount == tick, "Missed reference entity tick " + laneName(lane)
                    + '/' + tick + " age=" + bee.tickCount);
            Vec3 velocity = bee.getDeltaMovement();
            try {
                return frame("ref", lane, tick, bee.tickCount, bee.getId(), bee.isInWater(), bee.isEyeInFluid(FluidTags.WATER),
                        WET_TICKS.getInt(bee), bee.getAirSupply(), bee.getHealth(), bee.getInvulnerableTime(), bee.hurtTime,
                        floating.isRunning(), bee.isJumping(), bee.getX() - base.getX(), bee.getY() - base.getY(),
                        bee.getZ() - base.getZ(), velocity.x, velocity.y, velocity.z, bee.attacks, bee.losses);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static final class CoalBee extends Bee {
        final List<Float> attacks = new ArrayList<>(), losses = new ArrayList<>();

        CoalBee(ServerLevel level) {
            super(EntityTypes.BEE, level);
            refreshDimensions();
        }

        @Override protected EntityDimensions getDefaultDimensions(Pose pose) {
            return EntityDimensions.scalable(WIDTH, HEIGHT);
        }

        @Override protected void registerGoals() {
            // Bee.hurtServer needs the native pollinate goal even without flowers/nectar.
            // Keep native goals and navigation; only move the existing FloatGoal to RB's priority.
            super.registerGoals();
            var floats = goalSelector.getAvailableGoals().stream()
                    .filter(entry -> entry.getGoal().getClass() == FloatGoal.class).toList();
            require(floats.size() == 1, "Expected exactly one native FloatGoal");
            var goal = floats.getFirst().getGoal();
            goalSelector.removeGoal(goal);
            goalSelector.addGoal(10, goal);
        }

        @Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
            try {
                require(source.is(DamageTypes.DROWN), "Unexpected reference damage " + source);
                float before = getHealth();
                attacks.add(amount);
                boolean result = super.hurtServer(level, source, amount);
                float applied = before - getHealth();
                if (applied > 0F) losses.add(applied);
                return result;
            } catch (RuntimeException | Error failure) {
                printFailure("hurtServer/id=" + getId() + "/age=" + tickCount + "/amount=" + amount, failure);
                throw failure;
            }
        }
    }
}
