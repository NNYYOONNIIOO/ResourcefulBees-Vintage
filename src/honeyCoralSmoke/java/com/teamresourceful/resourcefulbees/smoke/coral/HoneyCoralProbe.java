package com.teamresourceful.resourcefulbees.smoke.coral;

import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.block.BlockCoralBlock;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Drives the registered FFD solid blocks and the real WorldServer scheduled-tick queue. */
public final class HoneyCoralProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final Path RESULT = Paths.get("solid-coral-result.txt");
    private static final String[] COLORS = {"tube", "brain", "bubble", "fire", "horn"};
    private final WorldServer world;
    private final boolean parity;
    private final IBlockState stone, air;
    private final Supply empty;
    private final List<Plot> plots = new ArrayList<>();

    private HoneyCoralProbe(WorldServer world, boolean parity) {
        this.world = world;
        this.parity = parity;
        stone = Blocks.STONE.getDefaultState();
        air = Blocks.AIR.getDefaultState();
        empty = new Supply(stone, null, false, false);
    }

    public static void main(String[] args) throws InterruptedException {
        Thread thread = new Thread(SidedThreadGroups.SERVER, HoneyCoralProbe::run, "Solid coral fixture");
        thread.start();
        thread.join();
    }

    private static void run() {
        int exit = 1;
        try {
            requireNoDedicatedBoot();
            String expected = System.getProperty("rb.coral.expected", "");
            require("baseline".equals(expected) || "parity".equals(expected), "Missing expected profile");
            String launchMode = new String(Files.readAllBytes(Paths.get(".rb-solid-coral-probe")), StandardCharsets.UTF_8).trim();
            require("dev".equals(launchMode) || "release".equals(launchMode), "Use an isolated probe profile");
            Files.createFile(RESULT);
            runWorld(expected, launchMode);
            requireNoDedicatedBoot();
            report("PASS RB112 SOLID CORAL " + expected + ": 38 plots; six-face source/flow/false matrix; delayed death, removal and rescue");
            exit = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[solid coral] FAIL", failure);
        }
        FML.exitJava(exit, false);
    }

    private static void runWorld(String expected, String launchMode) throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "solid-coral-probe");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth, auth.createMinecraftSessionService(),
                auth.createProfileRepository(), new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Never start the normal dedicated server"); }
        };
        setOnlyField(DedicatedServer.class, server, PropertyManager.class, new PropertyManager(new File(dir, "probe-only.properties")));
        setOnlyField(MinecraftServer.class, server, Thread.class, Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        String ffdName = "dev".equals(launchMode) ? "farmers-future-delight-9983436-dev.jar" : "farmers-future-delight-9983436.jar";
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && ffdName.equals(ffd.getSource().getName()), "Wrong FFD input");
        report("fixture launch=" + launchMode + " expected=" + expected + " ffd=" + ffd.getSource().getCanonicalPath());
        require(FML.handleServerAboutToStart(server), "Forge rejected world setup");
        String worldName = "probe-solid-coral-world";
        WorldSettings flat = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = new WorldServer(server, new AnvilSaveHandler(dir, worldName, false, server.getDataFixer()),
                new WorldInfo(flat, worldName), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world setup");
        FML.handleServerStarted();
        try {
            new HoneyCoralProbe(world, "parity".equals(expected)).exercise();
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private void exercise() throws IOException {
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.getChunkProvider().provideChunk(x, z);
        Supply enabled = honey("hydrating_probe_honey", true, true), enabledFlow = honey("hydrating_probe_honey", false, true);
        Supply disabled = honey("false_probe_honey", true, false), disabledFlow = honey("false_probe_honey", false, false);
        for (EnumFacing side : EnumFacing.values()) {
            String dir = side.name().toLowerCase(Locale.ROOT);
            add("true_source_" + dir, enabled, side);
            add("true_flow_" + dir, enabledFlow, side);
            add("false_source_" + dir, disabled, side);
            add("false_flow_" + dir, disabledFlow, side);
        }
        add("omitted_source", honey("omitted_probe_honey", true, false), EnumFacing.EAST);
        add("omitted_flow", honey("omitted_probe_honey", false, false), EnumFacing.WEST);
        add("builtin_source", honey("honey", true, false), EnumFacing.UP);
        add("builtin_flow", honey("honey", false, false), EnumFacing.DOWN);
        add("water_source", new Supply(Blocks.WATER.getDefaultState(), FluidRegistry.WATER, true, false), EnumFacing.EAST);
        add("water_flow", new Supply(Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 4), FluidRegistry.WATER, false, false), EnumFacing.DOWN);
        IBlockState stair = Blocks.OAK_STAIRS.getDefaultState();
        add("waterlogged_stair", new Supply(stair, FluidRegistry.WATER, true, false), EnumFacing.NORTH);
        add("dry_stair", new Supply(stair, null, false, false), EnumFacing.SOUTH);
        add("no_fluid", empty, EnumFacing.UP);
        add("diagonal", enabled, new BlockPos(1, 0, 1));
        add("two_away", enabledFlow, new BlockPos(0, 2, 0));
        Plot removeSource = add("remove_source", enabled, EnumFacing.NORTH);
        Plot removeFlow = add("remove_flow", enabledFlow, EnumFacing.UP);
        Plot rescue = add("rescue_queued_death", empty, EnumFacing.WEST);
        require(plots.size() == 38, "Wrong fixture count");

        for (Plot plot : plots) {
            stage(plot.pos, air);
            for (EnumFacing side : EnumFacing.values()) stage(plot.pos.offset(side), stone);
            for (EnumFacing side : EnumFacing.values()) {
                BlockPos cage = plot.supplyPos.offset(side);
                if (!cage.equals(plot.pos)) stage(cage, stone);
            }
            stage(plot.supplyPos, plot.supply.state);
            if ("waterlogged_stair".equals(plot.id)) {
                require(WaterloggedBlockApi.setContainedFluid(world, plot.supplyPos, plot.supply.state, FluidRegistry.WATER,
                        BlockFlags.NO_OBSERVERS), "FFD rejected waterlogging the stair fixture");
            }
        }
        for (Plot plot : plots) {
            // Normal setBlockState calls the native onBlockAdded. Do not notify the fixed liquid fixtures.
            require(world.setBlockState(plot.pos, plot.live.getDefaultState(), BlockFlags.SEND_TO_CLIENTS | BlockFlags.NO_OBSERVERS), "Could not add " + plot.id);
            observe("added", plot, plot.supply, true, !supports(plot, plot.supply));
            expectNewDelay(plot, !supports(plot, plot.supply));
        }
        tick(25);
        stage(rescue.supplyPos, enabledFlow.state);
        observe("rescued_while_queued", rescue, enabledFlow, true, true);
        tick(33);
        for (Plot plot : plots) observe("before_minimum_death_delay", plot, plot == rescue ? enabledFlow : plot.supply,
                true, !supports(plot, plot.supply));
        tick(46);
        for (Plot plot : plots) {
            Supply active = plot == rescue ? enabledFlow : plot.supply;
            observe("after_initial_window", plot, active, supports(plot, active), false);
        }
        for (Plot plot : Arrays.asList(removeSource, removeFlow)) {
            // This time emit normal adjacent block notifications to exercise FFD's scheduleDeath neighbor path.
            require(world.setBlockState(plot.supplyPos, stone, BlockFlags.DEFAULT), "Could not remove " + plot.id);
            observe("support_removed", plot, empty, parity, parity);
            expectNewDelay(plot, parity);
        }
        tick(58);
        for (Plot plot : Arrays.asList(removeSource, removeFlow)) observe("before_minimum_removal_delay", plot, empty, parity, parity);
        tick(46);
        for (Plot plot : plots) {
            Supply active = plot == rescue ? enabledFlow : plot == removeSource || plot == removeFlow ? empty : plot.supply;
            observe("final", plot, active, supports(plot, active), false);
        }
    }

    private Plot add(String id, Supply supply, EnumFacing face) { return add(id, supply, BlockPos.ORIGIN.offset(face)); }

    private Plot add(String id, Supply supply, BlockPos offset) {
        int i = plots.size();
        BlockPos pos = new BlockPos(3 + i % 3 * 5, 64 + i / 9 * 5, 3 + i / 3 % 3 * 5);
        String color = COLORS[i % COLORS.length];
        BlockCoralBlock live = coral(color + "_coral_block", true), dead = coral("dead_" + color + "_coral_block", false);
        Plot plot = new Plot(id, pos, pos.add(offset), live, dead, supply);
        plots.add(plot);
        return plot;
    }

    private boolean supports(Plot plot, Supply sample) {
        return plot.supplyPos.distanceSq(plot.pos) == 1 && (sample.fluid == FluidRegistry.WATER || parity && sample.optedIn);
    }

    private void observe(String phase, Plot plot, Supply supply, boolean live, boolean pending) throws IOException {
        IBlockState adjacent = world.getBlockState(plot.supplyPos);
        Fluid actual = WaterloggedBlockApi.getContainedFluid(world, plot.supplyPos);
        boolean source = WaterloggedBlockApi.isFluidSource(world, plot.supplyPos);
        boolean water = WaterloggedBlockApi.containsWater(world, plot.supplyPos);
        boolean scheduled = world.isUpdateScheduled(plot.pos, plot.live);
        Block coral = world.getBlockState(plot.pos).getBlock();
        report("phase=" + phase + " plot=" + plot.id + " support=" + adjacent + " fluid=" + (actual == null ? "none" : actual.getName())
                + " source=" + source + " opted_in=" + supply.optedIn + " ffd_contains_water=" + water
                + " scheduled=" + scheduled + " coral=" + coral.getRegistryName());
        require(adjacent.getBlock() == supply.state.getBlock() && actual == supply.fluid && source == supply.source
                && water == (actual == FluidRegistry.WATER), "Wrong fluid or changed global containsWater: " + plot.id);
        if (!"waterlogged_stair".equals(plot.id)) require(adjacent == supply.state, "Fixture state changed: " + plot.id);
        require(WaterloggedBlockApi.getContainedFluid(world, plot.pos) == null, "Unexpected fluid inside solid coral: " + plot.id);
        for (EnumFacing face : EnumFacing.values()) {
            BlockPos pos = plot.pos.offset(face);
            if (!pos.equals(plot.supplyPos)) require(WaterloggedBlockApi.getContainedFluid(world, pos) == null, "Unexpected second fluid: " + plot.id);
        }
        require(scheduled == pending && coral == (live ? plot.live : plot.dead), "Wrong coral/tick state in " + phase + ": " + plot.id);
    }

    private void expectNewDelay(Plot plot, boolean pending) throws IOException {
        if (!pending) return;
        List<NextTickListEntry> updates = world.getPendingBlockUpdates(world.getChunkFromBlockCoords(plot.pos), false);
        require(updates != null, "Missing scheduled coral tick: " + plot.id);
        long delay = updates.stream().filter(e -> e.getBlock() == plot.live && e.position.equals(plot.pos)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing scheduled coral tick: " + plot.id)).scheduledTime - world.getTotalWorldTime();
        require(delay >= 60 && delay <= 99, "Wrong native death delay: " + delay + " for " + plot.id);
        report("delay plot=" + plot.id + " ticks=" + delay);
    }

    private void stage(BlockPos pos, IBlockState state) {
        if (world.getBlockState(pos) == state) return;
        // Suppress onBlockAdded/spreading only for fixture cells, not coral or its scheduled ticks.
        require(!world.captureBlockSnapshots && world.capturedBlockSnapshots.isEmpty(), "Unexpected capture scope");
        world.captureBlockSnapshots = true;
        try {
            require(world.setBlockState(pos, state, BlockFlags.NO_OBSERVERS), "Could not stage " + pos + " " + state);
        } finally {
            world.captureBlockSnapshots = false;
            world.capturedBlockSnapshots.clear();
        }
    }

    private void tick(int count) {
        for (int i = 0; i < count; i++) {
            world.getWorldInfo().setWorldTotalTime(world.getTotalWorldTime() + 1);
            world.tickUpdates(false);
        }
    }

    private static Supply honey(String stem, boolean source, boolean hydrate) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", stem);
        HoneyContent.Variant variant = HoneyContent.variants().stream().filter(v -> v.stem.equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing registered honey " + id));
        Block block = variant.liquid();
        Fluid fluid = variant.fluid();
        require(block instanceof BlockHoneyLiquid && fluid != null && block == ForgeRegistries.BLOCKS.getValue(variant.id("_fluid_block"))
                && FluidRegistry.getFluid(fluid.getName()) == fluid && fluid.getBlock() == block
                && block.getDefaultState().getMaterial() != Material.WATER
                && (variant.definition != null && variant.definition.liquid.canHydrate) == hydrate, "Wrong honey fixture: " + id);
        return new Supply(block.getDefaultState().withProperty(BlockFluidBase.LEVEL, source ? 0 : 4), fluid, source, hydrate);
    }

    private static BlockCoralBlock coral(String id, boolean live) {
        ResourceLocation key = new ResourceLocation("farmers_future_delight", id);
        Block block = ForgeRegistries.BLOCKS.getValue(key);
        require(block != null && block.getClass() == BlockCoralBlock.class && ((BlockCoralBlock) block).isAlive() == live
                && key.equals(block.getRegistryName()), "Not the native FFD solid coral: " + key);
        return (BlockCoralBlock) block;
    }

    private static void setOnlyField(Class<?> owner, Object target, Class<?> type, Object value) throws ReflectiveOperationException {
        Field[] fields = Arrays.stream(owner.getDeclaredFields()).filter(f -> f.getType() == type).toArray(Field[]::new);
        require(fields.length == 1, "Unexpected " + owner.getName() + " fields for " + type.getName());
        fields[0].setAccessible(true);
        fields[0].set(target, value);
    }

    private static void requireNoDedicatedBoot() {
        require(Boolean.getBoolean("java.awt.headless") && !Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                "Expected headless smoke, without dedicated startup or an EULA");
    }

    private static void report(String line) throws IOException {
        Files.write(RESULT, (line + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        FMLLog.log.info("[solid coral] {}", line);
    }

    private static void require(boolean ok, String reason) { if (!ok) throw new AssertionError(reason); }

    private static final class Supply {
        final IBlockState state;
        final Fluid fluid;
        final boolean source, optedIn;
        Supply(IBlockState state, Fluid fluid, boolean source, boolean optedIn) {
            this.state = state;
            this.fluid = fluid;
            this.source = source;
            this.optedIn = optedIn;
        }
    }

    private static final class Plot {
        final String id;
        final BlockPos pos, supplyPos;
        final BlockCoralBlock live, dead;
        final Supply supply;
        Plot(String id, BlockPos pos, BlockPos supplyPos, BlockCoralBlock live, BlockCoralBlock dead, Supply supply) {
            this.id = id;
            this.pos = pos;
            this.supplyPos = supplyPos;
            this.live = live;
            this.dead = dead;
            this.supply = supply;
        }
    }
}
