package com.teamresourceful.resourcefulbees.smoke.sponge;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import net.minecraft.block.Block;
import net.minecraft.block.BlockSponge;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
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
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.File;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** A dedicated-side WorldServer with real sponge calls and no server init()/EULA/client. */
public final class HoneySpongeProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final BlockPos ORIGIN = new BlockPos(15, 96, 8);
    private final IBlockState AIR = Blocks.AIR.getDefaultState();
    private final IBlockState DRY = Blocks.SPONGE.getDefaultState();
    private final IBlockState WET = DRY.withProperty(BlockSponge.WET, true);
    private final IBlockState STONE = Blocks.STONE.getDefaultState();
    private final IBlockState WATER = Blocks.WATER.getDefaultState();
    private final WorldServer world;
    private final FakePlayer player;
    private final List<String> evidence = new ArrayList<>();
    private int plots;

    private HoneySpongeProbe(WorldServer world) {
        this.world = world;
        world.setSpawnPoint(new BlockPos(8, 96, 8));
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        for (int x = -1; x <= 9; x++) for (int z = -1; z <= 8; z++) world.getChunkProvider().provideChunk(x, z);
        player = new FakePlayer(world, new GameProfile(new UUID(0L, 9963505L), "RBSpongeProbe"));
    }

    public static void main(String[] args) {
        int code = 1;
        try {
            requireNoDedicatedBoot();
            List<String> evidence = boot();
            requireNoDedicatedBoot();
            require(evidence.size() == 28, "Incomplete test matrix: " + evidence.size());
            String sentinel = "PASS RB112 HONEY SPONGE: " + evidence.size() + " cases; native placement, neighbor, mixed liquids and capacity";
            evidence.add(sentinel);
            Files.write(Paths.get("honey-sponge-result.txt"), evidence, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            FMLLog.log.info(sentinel);
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[honey sponge] FAIL", failure);
        }
        FML.exitJava(code, false);
    }

    private static List<String> boot() throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "honey-sponge-smoke");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("No dedicated boot"); }
        };
        field(DedicatedServer.class, server, "settings", "field_71340_o", new PropertyManager(new File(dir, "probe-only.properties")));
        field(MinecraftServer.class, server, "serverThread", "field_175590_aa", Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ffd != null && "1.7.1".equals(ffd.getVersion()), "Wrong FFD input");
        FMLLog.log.info("[honey sponge] FFD source: {}", ffd.getSource().getAbsolutePath());
        require(FML.handleServerAboutToStart(server), "Forge rejected probe world setup");
        String name = "honey-sponge-world";
        WorldSettings flat = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = new WorldServer(server, new AnvilSaveHandler(dir, name, false, server.getDataFixer()),
                new WorldInfo(flat, name), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected probe world start");
        FML.handleServerStarted();
        try {
            HoneySpongeProbe probe = new HoneySpongeProbe(world);
            probe.exercise();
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
        IBlockState wet = honey("hydrating_probe_", 0), flowingWet = honey("hydrating_probe_", 4);
        BlockPos east = offset(EnumFacing.EAST, 1);
        for (EnumFacing direction : EnumFacing.values()) {
            single("source_" + direction.getName(), Start.PLACE, offset(direction, 1), wet, true);
        }
        single("flow_item", Start.ITEM, east, flowingWet, true);
        single("flow_neighbor", Start.NEIGHBOR, east, flowingWet, true);
        single("omitted_source", Start.PLACE, east, honey("dry_probe_", 0), false);
        single("omitted_flow", Start.ITEM, east, honey("dry_probe_", 4), false);
        single("disabled_source", Start.PLACE, east, honey("false_probe_", 0), false);
        single("disabled_flow", Start.NEIGHBOR, east, honey("false_probe_", 4), false);
        single("ordinary", Start.ITEM, east, honey("", 0), false);
        single("rainbow", Start.ITEM, east, honey("rainbow_", 4), false);
        single("diagonal", Start.PLACE, new BlockPos(1, 0, 1), wet, false);
        single("wet_sponge", Start.WET, east, wet, false);
        single("water_control", Start.ITEM, east, WATER, true);
        single("lava_control", Start.ITEM, east, Blocks.FLOWING_LAVA.getDefaultState(), false);
        check("omitted_barrier", Start.ITEM, Arrays.asList(new Cell(east, honey("dry_probe_", 0)), new Cell(east.east(), wet)), "00");
        check("mixed", Start.ITEM, Arrays.asList(new Cell(east, WATER), new Cell(offset(EnumFacing.EAST, 2), flowingWet),
                new Cell(offset(EnumFacing.EAST, 3), wet), new Cell(offset(EnumFacing.EAST, 4), WATER),
                new Cell(offset(EnumFacing.EAST, 5), honey("false_probe_", 0)), new Cell(offset(EnumFacing.EAST, 6), wet)), "111100");
        IBlockState slab = Blocks.WOODEN_SLAB.getDefaultState();
        IBlockState wetSlab = WaterloggedBlockApi.withWaterlogged(slab, true);
        require(wetSlab != null && wetSlab != slab, "FFD did not supply the slab's waterlogged state");
        check("waterlogged", Start.ITEM, Arrays.asList(new Cell(east, wetSlab, slab), new Cell(east.east(), wet)), "11");
        // These FFD plants intrinsically contain water: absorb the plant cell, not its support.
        check("kelp_connected", Start.ITEM, Arrays.asList(new Cell(east, FFDBlocks.KELP.getDefaultState()),
                new Cell(east.east(), wet), new Cell(east.down(), STONE)), "110");
        List<Cell> depth = new ArrayList<>();
        List<Cell> vanilla = new ArrayList<>();
        for (int d = 1; d <= 8; d++) {
            BlockPos offset = offset(EnumFacing.EAST, d);
            depth.add(new Cell(offset, d % 2 == 0 ? flowingWet : wet));
            vanilla.add(new Cell(offset, Blocks.FLOWING_WATER.getDefaultState()));
        }
        check("depth", Start.ITEM, depth, "11111100");
        check("native_water_depth", Start.ITEM, vanilla, "11111110");
        List<Cell> capacity = new ArrayList<>();
        capacity.add(new Cell(east, wet));
        for (BlockPos p : BlockPos.getAllInBox(new BlockPos(2, -4, -4), new BlockPos(6, 4, 4))) {
            if (distance(p) <= 6) capacity.add(new Cell(p, p.getY() % 2 == 0 ? wet : flowingWet));
        }
        check("capacity_single_entry", Start.ITEM, capacity,
                "10110011111010011111111101101011111111111111101110110101111111111011010111111010011000");
        List<Cell> dense = new ArrayList<>();
        for (BlockPos p : BlockPos.getAllInBox(new BlockPos(-4, -4, -4), new BlockPos(4, 4, 4))) {
            int distance = distance(p);
            if (distance > 0 && distance <= 4 && !p.equals(offset(EnumFacing.WEST, 1)))
                dense.add(new Cell(p, p.getY() % 2 == 0 ? wet : flowingWet));
        }
        check("capacity_dense_placement", Start.PLACE, dense,
                "0001000010011100101111011110111111001110111111111111011111101111110111111001110111111101111011111100111011110010011100101001000");
        check("capacity_dense_neighbor", Start.NEIGHBOR, dense,
                "0001000010011100100101001110011111001110010011110111001111100001110011111001110010010100111001111100111001000010011100100001000");
        single("vetoed_item", Start.VETO, east, flowingWet, false);
    }

    private void single(String name, Start start, BlockPos offset, IBlockState state, boolean removed) {
        check(name, start, Arrays.asList(new Cell(offset, state)), removed ? "1" : "0");
    }

    private void check(String name, Start start, List<Cell> cells, String pattern) {
        int plot = plots++;
        BlockPos origin = ORIGIN.add(plot % 6 * 20, 0, plot / 6 * 20);
        expect(origin, AIR);
        if (start == Start.ITEM || start == Start.VETO) stage(origin.down(), STONE);
        if (start == Start.NEIGHBOR) stage(origin, DRY);
        for (Cell cell : cells) stage(origin.add(cell.offset), cell.state);
        for (Cell cell : cells) expect(origin.add(cell.offset), cell.state);
        switch (start) {
            case ITEM: placeItem(origin, true); break;
            case VETO: placeVetoedItem(origin); break;
            case NEIGHBOR: require(world.setBlockState(origin.west(), STONE, BlockFlags.DEFAULT), "Could not notify neighbor"); break;
            case WET: require(world.setBlockState(origin, WET, BlockFlags.DEFAULT), "Could not set wet sponge"); break;
            default: require(world.setBlockState(origin, DRY, BlockFlags.DEFAULT), "Could not place sponge"); break;
        }
        require(pattern.length() == cells.size(), "Invalid test fixture " + name);
        int removed = 0;
        for (int i = 0; i < cells.size(); i++) {
            Cell cell = cells.get(i);
            boolean drained = pattern.charAt(i) == '1';
            if (drained) removed++;
            BlockPos at = origin.add(cell.offset);
            IBlockState expected = drained ? cell.drained : cell.state;
            require(world.getBlockState(at) == expected, name + " at offset " + cell.offset + ": expected " + expected
                    + " but found " + world.getBlockState(at));
            if (drained && expected != AIR) require(!WaterloggedBlockApi.containsWater(world, at), "Retained FFD fluid at " + at);
        }
        boolean wet = removed > 0 || start == Start.WET;
        expect(origin, start == Start.VETO ? AIR : wet ? WET : DRY);
        BlockPos first = origin.add(cells.get(0).offset);
        boolean cross = (first.getX() >> 4) != (origin.getX() >> 4) || (first.getZ() >> 4) != (origin.getZ() >> 4);
        if (name.equals("flow_item")) require(cross, "Missing loaded chunk boundary");
        String row = "case " + name + " trigger=" + start + " crossChunk=" + cross + " wet=" + wet + " removed=" + removed
                + " retained=" + (cells.size() - removed) + (cells.size() > 8 ? " pattern=" + pattern : "");
        evidence.add(row);
        FMLLog.log.info("[honey sponge] " + row);
    }

    private void placeItem(BlockPos origin, boolean accepted) {
        ItemStack stack = new ItemStack(Item.getItemFromBlock(Blocks.SPONGE));
        player.setPosition(origin.getX() + .5, origin.getY(), origin.getZ() - 2.0);
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        EnumActionResult result = stack.onItemUse(player, world, origin.down(), EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F);
        require((result == EnumActionResult.SUCCESS) == accepted && stack.getCount() == (accepted ? 0 : 1),
                "Unexpected item placement result " + result + ", count " + stack.getCount());
    }

    private void placeVetoedItem(BlockPos origin) {
        Veto veto = new Veto(origin);
        Loader loader = Loader.instance();
        ModContainer previous = loader.activeModContainer();
        loader.setActiveModContainer(loader.getIndexedModList().get("resourcefulbees"));
        try { MinecraftForge.EVENT_BUS.register(veto); } finally { loader.setActiveModContainer(previous); }
        try { placeItem(origin, false); } finally { MinecraftForge.EVENT_BUS.unregister(veto); }
        require(veto.calls == 1, "The sponge placement veto did not run");
    }

    public static final class Veto {
        private final BlockPos target;
        private int calls;
        Veto(BlockPos target) { this.target = target; }
        @SubscribeEvent public void place(BlockEvent.PlaceEvent event) {
            if (event.getPos().equals(target)) { calls++; event.setCanceled(true); }
        }
    }

    private void stage(BlockPos at, IBlockState state) {
        require(world.isBlockLoaded(at, false), "Point not loaded: " + at);
        if (world.getBlockState(at) != state) require(world.setBlockState(at, state, BlockFlags.NO_OBSERVERS), "Write failed at " + at);
        expect(at, state);
    }

    private void expect(BlockPos at, IBlockState expected) {
        IBlockState actual = world.getBlockState(at);
        require(actual == expected, "At " + at + " expected " + expected + " but found " + actual);
    }

    private static IBlockState honey(String prefix, int level) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", prefix + "honey_fluid_block");
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block instanceof BlockHoneyLiquid && id.equals(block.getRegistryName()), "Honey not registered: " + id);
        return block.getDefaultState().withProperty(BlockFluidBase.LEVEL, level);
    }

    private static int distance(BlockPos p) { return Math.abs(p.getX()) + Math.abs(p.getY()) + Math.abs(p.getZ()); }
    private static BlockPos offset(EnumFacing face, int d) { return BlockPos.ORIGIN.offset(face, d); }
    private static void requireNoDedicatedBoot() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")), "Wrong run directory");
    }
    private static void field(Class<?> owner, Object instance, String mcp, String srg, Object value) throws ReflectiveOperationException {
        Field field;
        try { field = owner.getDeclaredField(mcp); } catch (NoSuchFieldException ignored) { field = owner.getDeclaredField(srg); }
        field.setAccessible(true);
        field.set(instance, value);
    }
    private static void require(boolean ok, String error) { if (!ok) throw new AssertionError(error); }
    private enum Start { PLACE, ITEM, NEIGHBOR, WET, VETO }
    private static final class Cell {
        final BlockPos offset;
        final IBlockState state, drained;
        Cell(BlockPos offset, IBlockState state) { this(offset, state, Blocks.AIR.getDefaultState()); }
        Cell(BlockPos offset, IBlockState state, IBlockState drained) {
            this.offset = offset.toImmutable(); this.state = state; this.drained = drained;
        }
    }
}
