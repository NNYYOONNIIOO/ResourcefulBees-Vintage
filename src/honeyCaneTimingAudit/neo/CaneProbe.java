package local.rb26.cane;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Uses the pinned reference launcher, but independently observes the exact due ticks. */
@Mod(CaneProbe.ID)
public final class CaneProbe {
    static final String ID = "rb26_cane_probe";
    private static final String TEST = "honey_cane_timing";
    private static final Identifier KEY = Identifier.fromNamespaceAndPath(ID, TEST);
    private static final int STAGE = Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
    private static Path evidence;

    public CaneProbe(IEventBus bus) {
        var functions = DeferredRegister.create(Registries.TEST_FUNCTION, ID);
        functions.register(TEST, () -> CaneProbe::test);
        functions.register(bus);
        bus.addListener(this::registerTest);
    }

    private void registerTest(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(Identifier.fromNamespaceAndPath(ID, "empty"), new TestEnvironmentDefinition.AllOf(List.of()));
        event.registerTest(KEY, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, KEY),
                new TestData<>(env, Identifier.withDefaultNamespace("empty"), 80, 0, true)));
    }

    public static void run(Path profile) throws Exception {
        evidence = profile.resolve("cane-timing-evidence.txt");
        require(SharedConstants.getCurrentVersion().id().equals("26.3"), "Expected Minecraft 26.3");
        var storage = LevelStorageSource.createDefault(profile.resolve("test-worlds")).createAccess("honey-cane-timing");
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(KEY.toString()), false, 1))
                .getRunningThread().join();
    }

    private static void test(GameTestHelper helper) {
        var level = helper.getLevel();
        var server = level.getServer();
        require(server instanceof GameTestServer && !server.isDedicatedServer() && !server.isPublished(), "Wrong server type");
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        level.getWeatherData().setRaining(false);
        level.setRainLevel(0);
        fluidAmounts();

        var source = honey(true);
        var flow = honey(false);
        var water = Blocks.WATER.defaultBlockState();
        var frost = Blocks.FROSTED_ICE.defaultBlockState();
        var samples = List.of(new Sample("source_lost", source, null, true, false),
                new Sample("flow_rescued_with_flow", flow, flow, false, false),
                new Sample("source_rescued_with_water", source, water, false, false),
                new Sample("water_lost_control", water, null, false, false),
                new Sample("frost_lost_control", frost, null, false, false),
                new Sample("flow_lost_forced_random", flow, null, false, true));
        var home = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var origin = new BlockPos(home.getMinBlockX() + 4, 64, home.getMinBlockZ() + 4);
        var plots = new ArrayList<Plot>();
        Set<ChunkPos> chunks = new LinkedHashSet<>();
        for (var sample : samples) {
            int i = plots.size();
            var soil = origin.offset(i % 3 * 8, 0, i / 3 * 8);
            plots.add(new Plot(sample, soil.above()));
            for (var pos : BlockPos.betweenClosed(soil.offset(-2, 0, -2), soil.offset(2, 0, 2))) {
                chunks.add(ChunkPos.containing(pos));
            }
        }
        prepareChunks(level, chunks);
        for (var p : plots) {
            stage(level, p.root.below(), Blocks.DIRT.defaultBlockState());
            stage(level, p.liquid(), p.sample.liquid);
            stage(level, p.root, Blocks.SUGAR_CANE.defaultBlockState().setValue(SugarCaneBlock.AGE, 14));
            if (p.sample.stack) stage(level, p.root.above(), Blocks.SUGAR_CANE.defaultBlockState());
            require(alive(level, p.root) && valid(level, p) && !pending(level, p.root), "False initial support: " + p);
            require(level.setBlock(p.liquid(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL), "Could not unplug " + p);
            require(alive(level, p.root) && !valid(level, p) && !pending(level, p.root), "Unexpected diagonal notification " + p);
        }
        long removed = level.getGameTime();
        report("removed_at=" + removed + " roots=6 random_tick_speed=0");
        helper.runAfterDelay(8, () -> notifications(helper, level, plots, removed));
    }

    private static void notifications(GameTestHelper helper, ServerLevel level, List<Plot> plots, long removed) {
        long sent = level.getGameTime();
        require(sent == removed + 8, "Wrong no-notification interval");
        for (var p : plots) {
            require(alive(level, p.root) && !valid(level, p) && !pending(level, p.root), "No-update root changed: " + p);
            if (p.sample.random) {
                level.getBlockState(p.root).randomTick(level, p.root, level.getRandom());
                require(age(level, p) == 15 && !pending(level, p.root) && !alive(level, p.root.above()), "Age 14 did not age without recheck");
                level.getBlockState(p.root).randomTick(level, p.root, level.getRandom());
                require(age(level, p) == 0 && alive(level, p.root.above()), "Age 15 did not grow without recheck");
            } else {
                require(level.setBlock(p.root.west(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL), "Could not send direct update " + p);
            }
            require(alive(level, p.root) && pending(level, p.root), "Root not queued and present at T: " + p);
            if (p.sample.rescue != null) {
                stage(level, p.liquid(), p.sample.rescue);
                require(valid(level, p) && pending(level, p.root), "Rescue did not leave the scheduled recheck: " + p);
            }
            report("T=" + sent + " " + p.sample.name + " no_notice_ticks=8 present=true pending=true age=" + age(level, p)
                    + " rescue=" + (p.sample.rescue != null) + " forced_random=" + p.sample.random);
        }
        helper.runAfterDelay(1, () -> {
            require(level.getGameTime() == sent + 1, "Not the next world tick");
            for (var p : plots) {
                boolean rescued = p.sample.rescue != null;
                require(alive(level, p.root) == rescued && !pending(level, p.root), "Wrong due root result at T+1: " + p);
                if (rescued) require(age(level, p) == 14, "Scheduled recheck advanced growth: " + p);
                if (p.sample.stack || p.sample.random) {
                    require(alive(level, p.root.above()) && pending(level, p.root.above()), "Upper did not get its own recheck: " + p);
                }
                report("T+1=" + level.getGameTime() + " " + p.sample.name + " root=" + alive(level, p.root)
                        + " upper=" + alive(level, p.root.above()) + " upper_pending=" + pending(level, p.root.above())
                        + (rescued ? " rescue_age=" + age(level, p) : ""));
            }
            var lost = plots.getFirst();
            stage(level, lost.liquid(), lost.sample.liquid);
            require(valid(level, lost) && !alive(level, lost.root), "Late refill resurrected cane");
        });
        helper.runAfterDelay(2, () -> {
            require(level.getGameTime() == sent + 2, "Wrong follow-up time");
            for (var p : plots) require(!alive(level, p.root.above()) && !pending(level, p.root.above()), "Upper did not drop at T+2: " + p);
            require(!alive(level, plots.getFirst().root), "Unexpected resurrection after due tick");
            report("T+2=" + level.getGameTime() + " lost_uppers_removed=true late_refill_no_resurrection=true");
            report("PASS RB26 CANE TIMING: next-tick survival, rescue, and ungated random growth");
            helper.succeed();
        });
    }

    private static void fluidAmounts() {
        for (int raw = 0; raw < 16; raw++) {
            var fluid = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, raw).getFluidState();
            int expected = raw == 0 || raw >= 8 ? 8 : 8 - raw;
            require(fluid.getAmount() == expected && fluid.isSource() == (raw == 0)
                    && fluid.getValue(FlowingFluid.FALLING) == (raw >= 8) && fluid.is(FluidTags.SUPPORTS_SUGAR_CANE_ADJACENTLY),
                    "Water LEVEL " + raw + " did not map to the fixed fluid amount/tag");
        }
        var slab = Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true).getFluidState();
        var frost = Blocks.FROSTED_ICE.defaultBlockState();
        require(slab.is(FluidTags.SUPPORTS_SUGAR_CANE_ADJACENTLY) && slab.isSource() && slab.getAmount() == 8
                && frost.getFluidState().isEmpty() && frost.is(BlockTags.SUPPORTS_SUGAR_CANE_ADJACENTLY), "Wrong waterlogged/frost mapping");
        report("26.3 water LEVEL=0 source amount=8; LEVEL=1..7 amount=8-LEVEL; LEVEL>=8 falling amount=8; wet_slab=source; frost=block_tag");
    }

    private static BlockState honey(boolean source) {
        var id = Identifier.fromNamespaceAndPath("resourcefulbees", "hydrating_probe_honey_fluid_" + (source ? "source" : "flowing"));
        var fluid = BuiltInRegistries.FLUID.getValue(id);
        require(fluid instanceof FlowingFluid && id.equals(BuiltInRegistries.FLUID.getKey(fluid)), "Missing pinned honey: " + id);
        var flow = (FlowingFluid) fluid;
        var state = source ? flow.getSource(false) : flow.getFlowing(4, false);
        require(!state.is(FluidTags.SUPPORTS_SUGAR_CANE_ADJACENTLY), "Honey entered the water tag");
        return state.createLegacyBlock();
    }

    private static void prepareChunks(ServerLevel level, Set<ChunkPos> chunks) {
        var source = level.getChunkSource();
        var loading = chunks.stream().map(chunk -> source.addTicketAndLoadWithRadius(TicketType.FORCED, chunk, 2)).toList();
        var all = CompletableFuture.allOf(loading.toArray(CompletableFuture<?>[]::new));
        long start = System.nanoTime();
        level.getServer().managedBlock(() -> {
            require(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(25), "Chunk loading timed out");
            return all.isDone();
        });
        for (var future : loading) require(future.join() instanceof ChunkResult<?> loaded && loaded.isSuccess(), "Missing fixture chunk");
        for (var chunk : chunks) {
            level.waitForEntities(chunk, 0);
            require(level.isPositionTickingWithEntitiesLoaded(chunk.pack()), "Inactive fixture chunk: " + chunk);
        }
    }

    private static boolean alive(ServerLevel level, BlockPos pos) { return level.getBlockState(pos).is(Blocks.SUGAR_CANE); }
    private static boolean valid(ServerLevel level, Plot p) { return Blocks.SUGAR_CANE.defaultBlockState().canSurvive(level, p.root); }
    private static boolean pending(ServerLevel level, BlockPos pos) { return level.getBlockTicks().hasScheduledTick(pos, Blocks.SUGAR_CANE); }
    private static int age(ServerLevel level, Plot p) { return level.getBlockState(p.root).getValue(SugarCaneBlock.AGE); }
    private static void stage(ServerLevel level, BlockPos pos, BlockState state) {
        require(level.getBlockState(pos) == state || level.setBlock(pos, state, STAGE), "Could not stage " + pos + " = " + state);
    }
    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void report(String line) {
        try {
            Files.writeString(evidence, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        System.out.println("[rb26-cane-timing] " + line);
    }
    private record Sample(String name, BlockState liquid, BlockState rescue, boolean stack, boolean random) {}
    private record Plot(Sample sample, BlockPos root) { BlockPos liquid() { return root.below().east(); } }
}
