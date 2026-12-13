package com.teamresourceful.resourcefulbees.smoke.concrete;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.BlockColored;
import net.minecraft.block.BlockConcretePowder;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.File;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Real dedicated-side registries, a ticked WorldServer, and player item use without a client or login. */
public final class HoneyConcreteProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final EnumDyeColor ORANGE = EnumDyeColor.ORANGE;
    private static final int QUIET = BlockFlags.NO_OBSERVERS;
    private static final int NORMAL = BlockFlags.DEFAULT;
    private static final int Y = 96;
    private final WorldServer world;
    private final FakePlayer player;
    private final List<String> evidence = new ArrayList<>();
    private int rooms;

    private HoneyConcreteProbe(WorldServer world) {
        this.world = world;
        world.setSpawnPoint(new BlockPos(8, Y, 8));
        for (String rule : new String[]{"doMobSpawning", "doDaylightCycle", "doWeatherCycle"}) {
            world.getGameRules().setOrCreateGameRule(rule, "false");
        }
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        for (int x = -1; x <= 4; x++) {
            for (int z = -1; z <= 5; z++) world.getChunkProvider().provideChunk(x, z);
        }
        player = new FakePlayer(world, new GameProfile(new UUID(0L, 9963505L), "RBConcreteProbe"));
    }

    public static void main(String[] args) {
        boolean falling = Boolean.getBoolean("rb.concrete.falling");
        int code = 1;
        try {
            requireNoDedicatedBoot();
            List<String> evidence = run(falling);
            requireNoDedicatedBoot();
            String sentinel = falling
                    ? "PASS RB112 HONEY FALLING CONCRETE: " + evidence.size() + " cases; native falling entities, endpoint and source sweep"
                    : "PASS RB112 HONEY CONCRETE: " + evidence.size() + " cases; placement, rollback, neighbor updates, and natural flow";
            evidence.add(sentinel);
            Files.write(Paths.get(falling ? "honey-falling-concrete-result.txt" : "honey-concrete-result.txt"),
                    evidence, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            FMLLog.log.info(sentinel);
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[honey concrete] FAIL", failure);
        }
        FML.exitJava(code, false);
    }

    private static List<String> run(boolean falling) throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "honey-concrete-smoke");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("This probe must never initialize a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "probe-only.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ffd != null && "1.7.1".equals(ffd.getVersion())
                && ("farmers-future-delight-9983436-dev.jar".equals(ffd.getSource().getName())
                    || "farmers-future-delight-9983436.jar".equals(ffd.getSource().getName())), "Wrong FFD input");
        FMLLog.log.info("[honey concrete] Using FFD 1.7.1 from {}", ffd.getSource().getAbsolutePath());
        require(FML.handleServerAboutToStart(server), "Forge rejected world setup");

        String name = "honey-concrete-world";
        WorldSettings flat = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = new WorldServer(server, new AnvilSaveHandler(dir, name, false, server.getDataFixer()),
                new WorldInfo(flat, name), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            HoneyConcreteProbe probe = new HoneyConcreteProbe(world);
            if (falling) {
                new HoneyFallingConcreteCases(world, probe::step, probe::record)
                        .exercise(honey("hydrating_probe_honey", true), honey("dry_probe_honey", false));
            } else {
                probe.exercise();
            }
            return probe.evidence;
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private void exercise() {
        BlockHoneyLiquid wet = honey("hydrating_probe_honey", true), dry = honey("dry_probe_honey", false);
        for (BlockHoneyLiquid variant : new BlockHoneyLiquid[]{wet, dry}) {
            for (int level : new int[]{0, 4}) {
                IBlockState fluid = variant.getDefaultState().withProperty(BlockFluidBase.LEVEL, level);
                boolean hardens = variant == wet;
                String suffix = (hardens ? "true" : "omitted") + (level == 0 ? "/source" : "/flowing");
                placement("replace/" + suffix, fluid, true, hardens, GameType.SURVIVAL, ORANGE);
                placement("side/" + suffix, fluid, false, hardens, GameType.SURVIVAL, ORANGE);
                for (EnumFacing face : new EnumFacing[]{EnumFacing.EAST, EnumFacing.UP, EnumFacing.DOWN}) {
                    neighbor("neighbor/" + face + "/" + suffix, fluid, face, hardens && face != EnumFacing.DOWN);
                }
                if (hardens) vetoPlacement("rollback/" + suffix, fluid, true);
            }
        }
        IBlockState source = wet.getDefaultState();
        vetoPlacement("rollback/side/true/source", source, false);
        placement("creative/replace", source, true, true, GameType.CREATIVE, EnumDyeColor.CYAN);
        placement("vanilla_water/side", Blocks.FLOWING_WATER.getDefaultState(), false, true, GameType.SURVIVAL, ORANGE);
        placement("vanilla_water/replace_legacy", Blocks.WATER.getDefaultState(), true, false, GameType.SURVIVAL, ORANGE);
        placement("empty/replace", Blocks.AIR.getDefaultState(), true, false, GameType.SURVIVAL, ORANGE);
        neighborGuards(source);
        naturalFlow("true", wet, true, 65);
        naturalFlow("omitted", dry, false, 73);
    }

    private static BlockHoneyLiquid honey(String name, boolean hydrates) {
        ResourceLocation stem = new ResourceLocation("resourcefulbees", name);
        HoneyContent.Variant variant = HoneyContent.variants().stream().filter(v -> v.stem.equals(stem)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing startup fixture " + stem));
        BlockHoneyLiquid block = variant.liquid();
        require(block != null && block == ForgeRegistries.BLOCKS.getValue(variant.id("_fluid_block"))
                && FluidRegistry.getFluid(variant.fluid().getName()) == variant.fluid() && variant.fluid().getBlock() == block
                && variant.definition.liquid.canHydrate == hydrates && block.getDefaultState().getMaterial() != Material.WATER,
                "Not a registered honey of the expected definition/material: " + stem);
        return block;
    }

    private void placement(String name, IBlockState fluid, boolean replace, boolean hardens, GameType mode, EnumDyeColor dye) {
        BlockPos pos = room(), fluidPos = replace ? pos : pos.east();
        put(fluidPos, fluid, QUIET);
        usePowder(pos, dye, mode, EnumActionResult.SUCCESS);
        IBlockState expected = result(hardens, dye);
        expect(pos, expected);
        if (!replace) expect(fluidPos, fluid);
        step();
        expect(pos, expected);
        if (!replace) {
            expect(fluidPos, fluid);
            put(fluidPos, Blocks.AIR.getDefaultState(), QUIET);
        }
        record(name, expected + " result=SUCCESS count=" + (mode == GameType.CREATIVE ? 2 : 1));
    }

    private void vetoPlacement(String name, IBlockState fluid, boolean replace) {
        BlockPos pos = room(), fluidPos = replace ? pos : pos.east();
        put(fluidPos, fluid, QUIET);
        IBlockState before = world.getBlockState(pos);
        Veto veto = new Veto(pos, before, null);
        registerVeto(veto);
        try {
            usePowder(pos, ORANGE, GameType.SURVIVAL, EnumActionResult.FAIL);
            require(veto.calls == 1, "Expected one late PlaceEvent veto");
            expect(pos, before);
            expect(fluidPos, fluid);
            // The next placement at the exact same position must not inherit the old liquid.
            put(fluidPos, Blocks.AIR.getDefaultState(), QUIET);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(veto);
        }
        usePowder(pos, ORANGE, GameType.SURVIVAL, EnumActionResult.SUCCESS);
        step();
        expect(pos, result(false, ORANGE));
        record(name, "veto=FAIL count=2 restored=" + before + " next=orange_powder");
    }

    private void usePowder(BlockPos pos, EnumDyeColor dye, GameType mode, EnumActionResult expected) {
        player.interactionManager.setGameType(mode);
        player.setPosition(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 2.5);
        ItemStack stack = new ItemStack(Item.getItemFromBlock(Blocks.CONCRETE_POWDER), 2, dye.getMetadata());
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        EnumActionResult actual = player.interactionManager.processRightClickBlock(player, world, stack,
                EnumHand.MAIN_HAND, pos.down(), EnumFacing.UP, 0.5F, 1F, 0.5F);
        int count = expected == EnumActionResult.SUCCESS && mode == GameType.SURVIVAL ? 1 : 2;
        require(actual == expected && stack.getCount() == count && stack.getMetadata() == dye.getMetadata(),
                "Unexpected item use at " + pos + ": " + actual + " " + stack + " (expected " + expected + " count=" + count + ")");
    }

    private void neighbor(String name, IBlockState fluid, EnumFacing fromPowder, boolean hardens) {
        BlockPos pos = powderRoom(), fluidPos = pos.offset(fromPowder);
        put(fluidPos, fluid, NORMAL);
        expect(pos, result(false, ORANGE)); // The adapter writes only after the notification has resolved.
        step();
        expect(pos, result(hardens, ORANGE));
        expect(fluidPos, fluid);
        put(fluidPos, fromPowder == EnumFacing.DOWN ? Blocks.STONE.getDefaultState() : Blocks.AIR.getDefaultState(), QUIET);
        record(name, result(hardens, ORANGE) + " after world tick END");
    }

    private void neighborGuards(IBlockState source) {
        BlockPos pos = powderRoom(), fluidPos = pos.east();
        Veto veto = new Veto(null, null, fluidPos);
        registerVeto(veto);
        try {
            put(fluidPos, source, NORMAL);
            require(veto.calls == 1, "Expected one late NeighborNotifyEvent veto");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(veto);
        }
        step();
        expect(pos, result(false, ORANGE));
        world.notifyNeighborsOfStateChange(fluidPos, source.getBlock(), false);
        step();
        expect(pos, result(true, ORANGE));
        put(fluidPos, Blocks.AIR.getDefaultState(), QUIET);
        record("notification_veto", "canceled=orange_powder accepted=orange_concrete");

        pos = powderRoom();
        fluidPos = pos.east();
        put(fluidPos, source, QUIET);
        world.notifyNeighborsOfStateExcept(fluidPos, source.getBlock(), EnumFacing.WEST);
        step();
        expect(pos, result(false, ORANGE));
        world.notifyNeighborsOfStateExcept(fluidPos, source.getBlock(), EnumFacing.EAST);
        step();
        expect(pos, result(true, ORANGE));
        put(fluidPos, Blocks.AIR.getDefaultState(), QUIET);
        record("notification_sides", "west_skipped=orange_powder west_notified=orange_concrete");

        pos = powderRoom();
        fluidPos = pos.east();
        put(fluidPos, source, NORMAL);
        put(fluidPos, Blocks.AIR.getDefaultState(), QUIET);
        step();
        expect(pos, result(false, ORANGE));
        record("stale_contact", "fluid_removed_before_tick_END=orange_powder");
    }

    private void naturalFlow(String name, BlockHoneyLiquid honey, boolean hardens, int z) {
        BlockPos source = new BlockPos(15, Y, z), gap = source.east(), pos = gap.east();
        for (BlockPos cell : new BlockPos[]{source, gap, pos}) {
            put(cell.down(), Blocks.STONE.getDefaultState(), QUIET);
            put(cell.north(), Blocks.STONE.getDefaultState(), QUIET);
            put(cell.south(), Blocks.STONE.getDefaultState(), QUIET);
        }
        put(source.west(), Blocks.STONE.getDefaultState(), QUIET);
        put(pos.east(), Blocks.STONE.getDefaultState(), QUIET);
        put(pos, result(false, ORANGE), QUIET);
        expect(gap, Blocks.AIR.getDefaultState());
        require((source.getX() >> 4) != (gap.getX() >> 4), "Flow must cross a loaded chunk boundary");
        put(source, honey.getDefaultState(), NORMAL);
        int waited = 0;
        while (world.isAirBlock(gap) && waited < 120) {
            expect(pos, result(false, ORANGE));
            step();
            waited++;
        }
        IBlockState flow = world.getBlockState(gap);
        require(flow.getBlock() == honey && flow.getValue(BlockFluidBase.LEVEL) > 0,
                "Scheduled spread did not produce a non-source honey neighbor: " + flow);
        IBlockState expected = result(hardens, ORANGE);
        expect(pos, expected);
        step();
        expect(pos, expected);
        expect(source, honey.getDefaultState());
        record("natural_cross_chunk_flow/" + name, "arrival_tick=" + waited + " neighbor=" + flow + " target=" + expected);
    }

    private BlockPos room() {
        int room = rooms++;
        BlockPos pos = new BlockPos(6 + (room % 6) * 8, Y, 6 + (room / 6) * 8);
        expect(pos, Blocks.AIR.getDefaultState());
        put(pos.down(), Blocks.STONE.getDefaultState(), QUIET);
        return pos;
    }

    private BlockPos powderRoom() {
        BlockPos pos = room();
        put(pos, result(false, ORANGE), QUIET);
        return pos;
    }

    private static IBlockState result(boolean hardens, EnumDyeColor dye) {
        return hardens ? Blocks.CONCRETE.getDefaultState().withProperty(BlockColored.COLOR, dye)
                : Blocks.CONCRETE_POWDER.getDefaultState().withProperty(BlockConcretePowder.COLOR, dye);
    }

    private void step() {
        FML.onPreWorldTick(world);
        world.tick();
        world.updateEntities();
        FML.onPostWorldTick(world);
    }

    private void put(BlockPos pos, IBlockState state, int flags) {
        require(world.isBlockLoaded(pos, false), "Fixture unexpectedly unloaded at " + pos);
        if (world.getBlockState(pos) != state) require(world.setBlockState(pos, state, flags), "Write failed at " + pos);
        expect(pos, state);
    }

    private void expect(BlockPos pos, IBlockState expected) {
        IBlockState state = world.getBlockState(pos);
        require(state == expected, "At " + pos + " expected " + expected + ", got " + state);
    }

    private void record(String name, String result) {
        String row = "case " + name + " " + result;
        evidence.add(row);
        FMLLog.log.info("[honey concrete] {}", row);
    }

    public static final class Veto {
        private final BlockPos placement, neighbor;
        private final IBlockState replaced;
        private int calls;

        Veto(BlockPos placement, IBlockState replaced, BlockPos neighbor) {
            this.placement = placement;
            this.replaced = replaced;
            this.neighbor = neighbor;
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void place(BlockEvent.PlaceEvent event) {
            if (!event.getPos().equals(placement)) return;
            require(event.getBlockSnapshot().getReplacedBlock() == replaced && event.getPlacedBlock() == result(false, ORANGE),
                    "Expected a tentative orange powder placement over " + replaced);
            calls++;
            event.setCanceled(true);
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void neighbor(BlockEvent.NeighborNotifyEvent event) {
            if (!event.getPos().equals(neighbor)) return;
            require(event.getNotifiedSides().contains(EnumFacing.WEST), "Expected the powder to be a notified neighbor");
            calls++;
            event.setCanceled(true);
        }
    }

    static void registerVeto(Object veto) {
        // This class isn't a separate mod. Register the inspection/veto as a late fixture listener.
        Loader loader = Loader.instance();
        ModContainer previous = loader.activeModContainer();
        loader.setActiveModContainer(loader.getIndexedModList().get("resourcefulbees"));
        try {
            MinecraftForge.EVENT_BUS.register(veto);
        } finally {
            loader.setActiveModContainer(previous);
        }
    }

    private static void requireNoDedicatedBoot() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                "Expected a scratch run without normal dedicated setup or an EULA");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
