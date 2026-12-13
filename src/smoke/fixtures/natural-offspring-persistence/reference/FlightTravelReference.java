import com.teamresourceful.resourcefulbees.common.entities.pathfinding.BeePathNavigation;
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
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.function.Consumer;

/** Tick living vanilla 26.3 bees in an unpublished GameTest world with the pinned RB navigator. */
public final class FlightTravelReference {
    private static final int TICKS = 160;
    private static final BlockPos GOAL = new BlockPos(7, 1, 0), GAP_GOAL = new BlockPos(7, 1, 3);
    private static final EntityDimensions DIAMOND = EntityDimensions.scalable(0.7F, 0.6F);
    private static java.nio.file.Path output;

    public static void main(String[] args) throws Exception {
        runGameTest(args, "travel", 200, FlightTravelReference::test);
    }

    static void runGameTest(String[] args, String name, int maxTicks, Consumer<GameTestHelper> test) throws Exception {
        var id = Identifier.fromNamespaceAndPath("rbflight", name);
        SharedConstants.tryDetectVersion();
        require(SharedConstants.getCurrentVersion().id().equals("26.3"), "Wrong vanilla reference version");
        TestFunctionLoader.registerLoader(registrar -> registrar.accept(ResourceKey.create(Registries.TEST_FUNCTION, id), helper -> {
            ServerLevel level = helper.getLevel();
            require(level.getServer() instanceof GameTestServer && !level.getServer().isDedicatedServer()
                    && !level.getServer().isPublished() && level.players().isEmpty(), "Expected a private headless GameTest");
            test.accept(helper);
        }));
        Bootstrap.bootStrap();
        java.nio.file.Path runtime = java.nio.file.Path.of("").toRealPath();
        output = java.nio.file.Path.of(args[1]).toAbsolutePath().normalize();
        require(output.getParent().equals(runtime) && !Files.exists(output), "Use a fresh private runtime output");
        java.nio.file.Path worlds = Files.createDirectory(runtime.resolve("test-worlds"));
        var storage = LevelStorageSource.createDefault(worlds).validateAndCreateAccess("flight");
        var pack = storage.getLevelPath(net.minecraft.world.level.storage.LevelResource.DATAPACK_DIR).resolve("rb-flight");
        var instances = Files.createDirectories(pack.resolve("data/rbflight/test_instance"));
        Files.writeString(pack.resolve("pack.mcmeta"), """
                {"pack":{"description":"Private flight travel test","min_format":[121,0],"max_format":[121,0]}}
                """);
        Files.writeString(instances.resolve(name + ".json"), """
                {"type":"minecraft:function","environment":"minecraft:default","function":"%s",
                 "max_ticks":%d,"required":true,"setup_ticks":1,"structure":"minecraft:empty"}
                """.formatted(id, maxTicks));
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(id.toString()), false, 1))
                .getRunningThread().join();
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos anchor = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        BlockPos wall = new BlockPos(anchor.getMinBlockX() + 4, 68, anchor.getMinBlockZ() + 5);
        // Share one ticking chunk, but keep the arenas vertically isolated.
        BlockPos open = wall.above(13), gap = wall.above(26);
        build(level, wall, true);
        build(level, open, false);
        build(level, gap, true);
        List<Trial> trials = List.of(new Trial(level, wall, "rb_wall", GOAL), new Trial(level, open, "rb_open", GOAL),
                new Trial(level, gap, "rb_gap", GAP_GOAL));
        for (int i = 1; i <= TICKS; i++) {
            int tick = i;
            helper.runAtTickTime(helper.getTick() + i, () -> {
                for (Trial trial : trials) trial.observe(tick);
                if (tick == TICKS) finish(trials, helper);
            });
        }
    }

    static void build(ServerLevel level, BlockPos base, boolean hasWall) {
        var lo = ChunkPos.containing(base.offset(-2, 0, -4));
        var hi = ChunkPos.containing(base.offset(10, 0, 5));
        for (int x = lo.x(); x <= hi.x(); x++) for (int z = lo.z(); z <= hi.z(); z++) level.setChunkForced(x, z, true);
        for (int x = -2; x <= 10; x++) for (int z = -4; z <= 5; z++) for (int y = 0; y <= 2; y++) {
            var relative = new BlockPos(x, y, z);
            var state = FlightNavigationReference.arenaBlock(hasWall, relative);
            var at = base.offset(relative);
            level.setBlock(at, state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
            require(level.getBlockState(at) == state, "Arena block failed to place: " + at);
        }
    }

    private static void finish(List<Trial> trials, GameTestHelper helper) {
        List<String> rows = new ArrayList<>();
        rows.add("mode\t26.3\tGameTestServer\tfalse\tfalse");
        for (Trial trial : trials) {
            rows.add(trial.route);
            rows.addAll(trial.samples);
            trial.bee.discard();
        }
        writeWitness(helper, rows);
    }

    static void writeWitness(GameTestHelper helper, List<String> rows) {
        require(!Files.exists(java.nio.file.Path.of("eula.txt")) && !Files.exists(java.nio.file.Path.of("server.properties")),
                "Unexpected dedicated-server file");
        try {
            Files.write(output, rows, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not persist the GameTest witness", ex);
        }
        helper.succeed();
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private static String xyz(Vec3 v) { return v.x + "\t" + v.y + "\t" + v.z; }

    private static final class Trial {
        private final BlockPos base;
        private final String name;
        private final TraceBee bee;
        private final Path path;
        private final int atStart;
        private final String route;
        private final List<String> samples = new ArrayList<>();

        Trial(ServerLevel level, BlockPos base, String name, BlockPos goal) {
            this.base = base;
            this.name = name;
            bee = new TraceBee(level);
            bee.snapTo(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0, 0);
            require(level.addFreshEntity(bee), "Could not spawn " + name);
            path = bee.getNavigation().createPath(base.offset(goal), 0);
            require(path != null && path.canReach() && path.getTarget().equals(base.offset(goal))
                    && bee.getNavigation().moveTo(path, 1.0D), "No exact real-world path: " + name);
            atStart = bee.tickCount;
            StringJoiner nodes = new StringJoiner(";");
            for (int i = 0; i < path.getNodeCount(); i++) {
                Node n = path.getNode(i);
                nodes.add((n.x - base.getX()) + "," + (n.y - base.getY()) + "," + (n.z - base.getZ()) + "," + n.type);
            }
            route = "path\t" + name + "\t" + bee.getBbWidth() + "\t" + bee.getBbHeight() + "\t" + nodes;
            observe(0);
        }

        private Vec3 relative(Vec3 global) { return global.subtract(base.getX(), base.getY(), base.getZ()); }

        void observe(int tick) {
            require(bee.isAlive() && bee.tickCount - atStart == tick, "Wrong entity tick in " + name + ": " + tick
                    + " observed " + (bee.tickCount - atStart));
            Path live = bee.getNavigation().getPath();
            int index = live == null ? -1 : live.getNextNodeIndex();
            var control = bee.getMoveControl();
            Vec3 target = tick == 0 ? Vec3.ZERO : relative(new Vec3(control.getWantedX(), control.getWantedY(), control.getWantedZ()));
            require(tick == 0 || bee.travels == 1 && bee.selfMoves == 1, "Unexpected travel or movement count: " + name + " at " + tick);
            samples.add("tick\t" + name + "\t" + tick + "\t" + index + "\t" + xyz(relative(bee.position())) + "\t"
                    + bee.getYRot() + "\t" + bee.getXRot() + "\t" + bee.onGround() + "\t" + bee.horizontalCollision
                    + "\t" + bee.verticalCollision + "\t" + xyz(target) + "\t"
                    + xyz(bee.lastRequest) + "\t" + xyz(bee.lastClipped) + "\t" + xyz(bee.getDeltaMovement()) + "\t"
                    + (live == path) + "\t" + bee.getSpeed() + "\t" + xyz(bee.lastInput));
        }
    }

    static class TraceBee extends Bee {
        private Vec3 lastRequest = Vec3.ZERO, lastClipped = Vec3.ZERO, lastInput = Vec3.ZERO;
        private int travels, selfMoves;

        TraceBee(ServerLevel level) {
            super(EntityTypes.BEE, level);
            getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48.0D);
            getAttribute(Attributes.FLYING_SPEED).setBaseValue(0.6D);
            getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.3D);
            getNavigation().updatePathfinderMaxVisitedNodes();
            refreshDimensions();
            setNoGravity(true);
            setPersistenceRequired();
            goalSelector.removeAllGoals(goal -> true);
            targetSelector.removeAllGoals(goal -> true);
        }

        @Override protected EntityDimensions getDefaultDimensions(Pose pose) { return DIAMOND; }

        @Override protected PathNavigation createNavigation(Level level) {
            // The donor's normal navigator gate is true with no pollination goal in progress.
            return new BeePathNavigation(this, level, () -> true);
        }

        @Override public void tick() {
            travels = selfMoves = 0;
            super.tick();
        }

        @Override public void travel(Vec3 input) {
            travels++;
            lastInput = input;
            super.travel(input);
        }

        @Override public void move(MoverType type, Vec3 step) {
            Vec3 before = position();
            super.move(type, step);
            if (type == MoverType.SELF) {
                selfMoves++;
                lastRequest = step;
                lastClipped = position().subtract(before);
            }
        }
    }
}
