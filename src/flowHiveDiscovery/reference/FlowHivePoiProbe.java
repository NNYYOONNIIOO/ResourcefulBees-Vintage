package local.rb26.discovery;

import com.teamresourceful.resourcefulbees.common.blockentities.FlowHiveBlockEntity;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModBlocks;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModPOIs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.tags.PoiTypeTags;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Mod(FlowHivePoiProbe.ID)
public final class FlowHivePoiProbe {
    static final String ID = "rb26_flowhive_discovery";
    private static final String TEST = "unassigned_native_bee";
    private static final Identifier TEST_ID = Identifier.fromNamespaceAndPath(ID, TEST);
    private static Path profile;
    private static final int RANGE = Integer.getInteger("rb26.flowhive.range", 6);
    private static final String SCENARIO = System.getProperty("rb26.flowhive.scenario", "unassigned_nectar");

    public FlowHivePoiProbe(IEventBus bus) {
        var functions = DeferredRegister.create(Registries.TEST_FUNCTION, ID);
        functions.register(TEST, () -> FlowHivePoiProbe::test);
        functions.register(bus);
        bus.addListener(this::registerTest);
    }

    private void registerTest(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(Identifier.fromNamespaceAndPath(ID, "empty"),
                new TestEnvironmentDefinition.AllOf(List.of()));
        event.registerTest(TEST_ID, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, TEST_ID),
                new TestData<>(environment, Identifier.withDefaultNamespace("empty"), 470, 0, true)));
    }

    public static void run(Path game) throws Exception {
        profile = game;
        var storage = LevelStorageSource.createDefault(game.resolve("test-worlds")).createAccess("flow-hive-poi-reference");
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(TEST_ID.toString()), false, 1))
                .getRunningThread().join();
    }

    private static void test(GameTestHelper helper) {
        var level = helper.getLevel();
        require(!level.getServer().isDedicatedServer() && !level.getServer().isPublished(), "not isolated");
        BlockPos start = helper.absolutePos(new BlockPos(0, 2, 0));
        boolean assigned = SCENARIO.startsWith("assigned_");
        boolean tired = "unassigned_tired_empty".equals(SCENARIO);
        boolean nectar = !"assigned_empty_cooldown".equals(SCENARIO) && !tired;
        BlockPos full = start.west(3), open = start.east(RANGE), nativeHive = start.east(assigned ? 10 : RANGE + 4);
        FlowHiveBlockEntity fullTile = placeFlow(level, full);
        FlowHiveBlockEntity openTile = placeFlow(level, open);
        for (int i = 0; i < 6; i++) fullTile.tryEnterHive(createBee(level));
        require(fullTile.beeCount() == 6 && !fullTile.hasSpace() && openTile.hasSpace(), "capacity fixture failed");
        if (!assigned) require(level.setBlockAndUpdate(nativeHive, Blocks.BEEHIVE.defaultBlockState()), "failed to place vanilla hive");

        Bee bee = createBee(level);
        bee.setPos(start.getX() + 0.5, start.getY() + 0.3, start.getZ() + 0.5);
        if (assigned) bee.setHivePos(open);
        if (assigned && !nectar) bee.setStayOutOfHiveCountdown(200);
        try {
            var setNectar = Bee.class.getDeclaredMethod("setHasNectar", boolean.class);
            setNectar.setAccessible(true);
            if (nectar) setNectar.invoke(bee, true); // Fix return readiness, not the target or navigator.
            if (tired) {
                var time = Bee.class.getDeclaredField("ticksWithoutNectarSinceExitingHive");
                time.setAccessible(true);
                time.setInt(bee, 3601);
            }
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }

        // Do not set a path or change the target after spawning. Capture only observations from the real AI.
        long[] stamps = {-1, -1, -1, -1}; // entry, release, first cleared target, reentry
        double[] closest = {bee.distanceToSqr(open.getX() + 0.5, open.getY() + 0.5, open.getZ() + 0.5)};
        helper.onEachTick(() -> {
            if (bee.tickCount == 0) return;
            if (!bee.isRemoved()) {
                closest[0] = Math.min(closest[0], bee.distanceToSqr(open.getX() + 0.5, open.getY() + 0.5, open.getZ() + 0.5));
                if (bee.tickCount >= 2 && stamps[2] < 0 && !open.equals(bee.getHivePos())) stamps[2] = helper.getTick();
            } else if (stamps[0] < 0 && openTile.beeCount() == 1) {
                stamps[0] = helper.getTick();
            }
            if (stamps[0] >= 0 && stamps[1] < 0 && openTile.beeCount() == 0
                    && level.getEntityInAnyDimension(bee.getUUID()) instanceof Bee released && !released.isRemoved()) {
                helper.assertTrue(!released.hasNectar(), "released bee still has nectar");
                helper.assertTrue(open.equals(released.getHivePos()), "unexpected home on release");
                stamps[1] = helper.getTick();
            } else if (stamps[1] >= 0 && stamps[3] < 0 && openTile.beeCount() == 1) {
                stamps[3] = helper.getTick();
            }
        });

        // Build the whole sequence up front. Adding onEachTick callbacks from inside a
        // 26.3 runAfterDelay callback would mutate its tick-time map while it is being iterated.
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            // Observe the POI built by the normal block update, not a manually inserted PoiRecord.
            var poi = level.getPoiManager();
            helper.assertTrue(poi.exists(open, type -> type.is(ModPOIs.TIERED_BEEHIVE_POI_KEY) && type.is(PoiTypeTags.BEE_HOME))
                    && poi.exists(full, type -> type.is(ModPOIs.TIERED_BEEHIVE_POI_KEY) && type.is(PoiTypeTags.BEE_HOME)),
                    "Flow Hives did not register tagged bee-home POIs");
            var positions = poi.getInRange(type -> type.is(PoiTypeTags.BEE_HOME), start, 20, PoiManager.Occupancy.ANY)
                    .map(PoiRecord::getPos).collect(Collectors.toSet());
            if (!assigned) helper.assertTrue(positions.equals(Set.of(full, open, nativeHive)), "unexpected bee-home positions: " + positions);
            helper.assertTrue(bee.hasNectar() == nectar && (assigned ? open.equals(bee.getHivePos()) : bee.getHivePos() == null)
                    && level.addFreshEntity(bee), "not a fresh test bee");
        }).thenWaitUntil(() -> helper.assertTrue(bee.getHivePos() != null, "unassigned bee never selected a home"))
                .thenExecute(() -> {
                    if (!assigned) {
                        helper.assertTrue(!bee.isRemoved() && openTile.beeCount() == 0, "bee entered before target observation");
                        helper.assertTrue(bee.tickCount > 0 && open.equals(bee.getHivePos()),
                                "wrong autonomously selected target: " + bee.getHivePos());
                    }
                    System.out.println("[26.3 flow hive] First choice is Flow Hive at range " + RANGE + " on tick " + helper.getTick());
                }).thenIdle(440).thenExecute(() -> {
                    helper.assertTrue(stamps[0] > 0 && closest[0] > 4.0, "native bee did not enter from outside the vanilla approach radius");
                    // The 26-block assigned case is outside the probe's reliable tile tick area: assert entry only.
                    if (RANGE <= 15) {
                        helper.assertTrue(stamps[1] - stamps[0] == 299, "release did not occur on the 300th occupation tick");
                        helper.assertTrue(openTile.fluidHandler().getAmountAsInt(0) == (nectar ? 250 : 0), "wrong nectar output");
                    }
                    // The released 26.3 bee sometimes loses its home in a later native validity tick.
                    // Reentry is an observation, not a claim that the fixed game guarantees it.
                    String result = "PASS: fixed 26.3 native Flow Hive entry and timed releases where tickable; range=" + RANGE
                            + ", entered_at=" + stamps[0] + ", released_at=" + stamps[1]
                            + ", first_target_cleared_at=" + stamps[2] + ", reentered_at=" + stamps[3] + ", scenario=" + SCENARIO
                            + ", closest_distance_sq=" + closest[0]
                            + ", final_occupants=" + openTile.beeCount() + ", fluid=" + openTile.fluidHandler().getAmountAsInt(0);
                    try { Files.writeString(profile.resolve("flowhive-poi-result.txt"), result + "\n"); }
                    catch (IOException ex) { throw new IllegalStateException(ex); }
                    System.out.println("[26.3 flow hive discovery] " + result);
                }).thenSucceed();
    }

    private static FlowHiveBlockEntity placeFlow(ServerLevel level, BlockPos pos) {
        var block = ModBlocks.FLOW_HIVE.get();
        var state = block.defaultBlockState().setValue(BeehiveBlock.FACING, Direction.WEST);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        require(level.setBlockAndUpdate(pos, state), "failed to place Flow Hive");
        block.setPlacedBy(level, pos, state, null, ItemStack.EMPTY);
        require(level.getBlockEntity(pos) instanceof FlowHiveBlockEntity, "missing Flow Hive tile");
        return (FlowHiveBlockEntity) level.getBlockEntity(pos);
    }

    private static Bee createBee(ServerLevel level) {
        Bee bee = EntityTypes.BEE.create(level, EntitySpawnReason.SPAWN_ITEM_USE);
        require(bee != null && bee.getClass() == Bee.class && !bee.isNoAi(), "not an AI-enabled native Bee");
        return bee;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
