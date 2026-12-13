package com.teamresourceful.resourcefulbees.smoke.cane;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.BlockReed;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemBlockSpecial;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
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
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.GameType;
import net.minecraft.world.MinecraftException;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.File;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Native cane item use, neighbor notifications and random ticks in a dedicated-side Forge world. */
public final class HoneyCaneProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final int Y = 96;
    static final int QUIET = BlockFlags.NO_OBSERVERS;
    private static final boolean PATCHED = Boolean.getBoolean("resourcefulbees.honeyCaneSmoke.patched");
    final WorldServer world;
    private final FakePlayer player;
    private final List<String> evidence = new ArrayList<>();
    private int rooms;

    private HoneyCaneProbe(WorldServer world) {
        this.world = world;
        for (String rule : new String[]{"doMobSpawning", "doDaylightCycle", "doWeatherCycle", "doTileDrops"}) {
            world.getGameRules().setOrCreateGameRule(rule, "false");
        }
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        for (int x = -1; x <= 4; x++) {
            for (int z = -1; z <= 6; z++) world.getChunkProvider().provideChunk(x, z);
        }
        player = new FakePlayer(world, new GameProfile(new UUID(0L, 9963505L), "RBCaneProbe"));
        player.interactionManager.setGameType(GameType.SURVIVAL);
    }

    public static void main(String[] args) {
        runHeadless("honey-cane-result.txt", probe -> {
            probe.exercise();
            return "PASS RB112 HONEY CANE " + (PATCHED ? "patched" : "baseline") + ": " + probe.evidence.size()
                    + " cases; item placement, direct updates, scheduled fluid and world random ticks";
        });
    }

    static void runHeadless(String result, Function<HoneyCaneProbe, String> test) {
        int code = 1;
        try {
            requireNoDedicatedBoot();
            require(transformerCount("HoneyReedTransformer") == (PATCHED ? 1 : 0), "Unexpected cane transformer count");
            require(transformerCount("HoneyBoatTransformer") == 1, "Missing mainline boat transformer");
            List<String> results = run(test);
            requireNoDedicatedBoot();
            Files.write(Paths.get(result), results, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            FMLLog.log.info(results.get(results.size() - 1));
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[honey cane] FAIL", failure);
        }
        FML.exitJava(code, false);
    }

    private static long transformerCount(String type) {
        String name = "com.teamresourceful.resourcefulbees.core." + type;
        return Launch.classLoader.getTransformers().stream().map(t -> t.getClass().getName())
                .filter(n -> n.equals(name) || n.equals("$wrapper." + name)).count();
    }

    private static List<String> run(Function<HoneyCaneProbe, String> test) throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "honey-cane-smoke");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a normal dedicated server"); }
        };
        setField(DedicatedServer.class, server, "settings", "field_71340_o", new PropertyManager(new File(dir, "probe-only.properties")));
        setField(MinecraftServer.class, server, "serverThread", "field_175590_aa", Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        String expected = Boolean.getBoolean("resourcefulbees.honeyCaneSmoke.release")
                ? "farmers-future-delight-9983436.jar" : "farmers-future-delight-9983436-dev.jar";
        require(ffd != null && "1.7.1".equals(ffd.getVersion())
                && expected.equals(ffd.getSource().getName()), "Wrong FFD input");
        FMLLog.log.info("[honey cane] Using FFD 1.7.1 from {}", ffd.getSource().getAbsolutePath());
        ResourceLocation reeds = new ResourceLocation("minecraft", "reeds");
        require(ForgeRegistries.BLOCKS.getValue(reeds) == Blocks.REEDS && Blocks.REEDS.getClass() == BlockReed.class
                && ForgeRegistries.ITEMS.getValue(reeds) == Items.REEDS && Items.REEDS.getClass() == ItemBlockSpecial.class,
                "Expected actual vanilla cane block and item");
        require(FML.handleServerAboutToStart(server), "Forge rejected world setup");

        String name = "honey-cane-world";
        WorldSettings flat = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        String persistence = System.getProperty("resourcefulbees.honeyCaneSmoke.persistence", "");
        boolean reading = "read".equals(persistence);
        if (!persistence.isEmpty()) require(new File(dir, ".rb-honey-cane-persistence").isFile(), "Expected a scratch persistence profile");
        File level = new File(new File(dir, name), "level.dat");
        require(level.isFile() == reading, "Unexpected level.dat for " + (reading ? "disk reopen" : "fresh world"));
        AnvilSaveHandler save = new AnvilSaveHandler(dir, name, false, server.getDataFixer());
        WorldInfo info = reading ? save.loadWorldInfo() : new WorldInfo(flat, name);
        require(info != null && name.equals(info.getWorldName()), "Failed to load the saved probe level");
        WorldServer world = new WorldServer(server, save, info, 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            HoneyCaneProbe probe = new HoneyCaneProbe(world);
            probe.evidence.add(test.apply(probe));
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
        BlockHoneyLiquid enabled = honey("enabled_cane_probe_honey", true);
        BlockHoneyLiquid[] variants = {enabled, honey("disabled_cane_probe_honey", false),
                honey("omitted_cane_probe_honey", false), honey("honey", false)};
        String[] labels = {"true", "false", "omitted", "default"};
        List<GrowthPlot> growth = new ArrayList<>();
        for (int i = 0; i < variants.length; i++) {
            boolean supported = PATCHED && variants[i] == enabled;
            IBlockState source = variants[i].getDefaultState();
            for (int level : new int[]{0, 4}) {
                IBlockState liquid = source.withProperty(BlockFluidBase.LEVEL, level);
                require(liquid.getMaterial() != Material.WATER, "Honey must remain non-water");
                String label = labels[i] + (level == 0 ? "/source" : "/flow");
                placement(label, Blocks.DIRT.getDefaultState(), liquid, 1, 0, 0, supported);
                neighbor(label, liquid, supported);
                growth.add(growthPlot(label, source, level != 0, supported));
            }
        }
        IBlockState wet = enabled.getDefaultState(), dirt = Blocks.DIRT.getDefaultState(), water = Blocks.WATER.getDefaultState();
        placement("soil/grass", Blocks.GRASS.getDefaultState(), wet, -1, 0, 0, PATCHED);
        placement("soil/sand", Blocks.SAND.getDefaultState(), wet, 0, 0, -1, PATCHED);
        placement("soil/dirt_south", dirt, wet, 0, 0, 1, PATCHED);
        placement("soil/stone", Blocks.STONE.getDefaultState(), wet, 1, 0, 0, false);
        placement("offset/diagonal", dirt, wet, 1, 0, 1, false);
        placement("offset/two_away", dirt, wet, 2, 0, 0, false);
        placement("offset/one_level_down", dirt, wet, 1, -1, 0, false);
        placement("offset/one_level_up", dirt, wet, 1, 1, 0, false);
        placement("control/water_source", dirt, water, 1, 0, 0, true);
        placement("control/water_flow", dirt, Blocks.FLOWING_WATER.getStateFromMeta(4), 1, 0, 0, true);
        placement("control/frosted_ice", dirt, Blocks.FROSTED_ICE.getDefaultState(), 1, 0, 0, true);
        placement("control/ice", dirt, Blocks.ICE.getDefaultState(), 1, 0, 0, false);
        placement("control/lava", dirt, Blocks.LAVA.getDefaultState(), 1, 0, 0, false);
        placement("control/no_neighbor", dirt, Blocks.AIR.getDefaultState(), 1, 0, 0, false);
        stacking(water);
        if (PATCHED) stacking(wet);
        growth.add(growthPlot("control/water_source", water, false, true));
        naturalGrowth(growth);
    }

    static BlockHoneyLiquid honey(String name, boolean enabled) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", name);
        HoneyContent.Variant variant = HoneyContent.variants().stream().filter(v -> v.stem.equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing startup fixture " + id));
        BlockHoneyLiquid liquid = variant.liquid();
        boolean base = name.equals("honey");
        require(liquid != null && liquid == ForgeRegistries.BLOCKS.getValue(variant.id("_fluid_block"))
                && (base ? variant.definition == null : variant.definition != null && variant.definition.liquid.canHydrate == enabled)
                && FluidRegistry.getFluid(variant.fluid().getName()) == variant.fluid() && variant.fluid().getBlock() == liquid,
                "Invalid honey variant " + id);
        return liquid;
    }

    private void placement(String label, IBlockState soil, IBlockState liquid, int dx, int dy, int dz, boolean supported) {
        BlockPos root = room(soil), neighbor = root.down().add(dx, dy, dz);
        put(neighbor, liquid, QUIET);
        if (liquid.getBlock() instanceof BlockHoneyLiquid) {
            require(!soil.getBlock().canSustainPlant(soil, world, root.down(), EnumFacing.UP, Blocks.REEDS),
                    "Forge Beach soil hook must not start treating honey as water");
        }
        String used = useReeds(root, supported);
        expect(neighbor, liquid);
        record("placement/" + label, "neighbor=" + liquid + " " + used);
        put(root, Blocks.AIR.getDefaultState(), QUIET);
        put(neighbor, Blocks.AIR.getDefaultState(), QUIET);
    }

    String useReeds(BlockPos root, boolean supported) {
        require(Blocks.REEDS.canBlockStay(world, root) == supported, "Unexpected stay check at " + root);
        ItemStack stack = new ItemStack(Items.REEDS, 2);
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        player.setPosition(root.getX() + .5D, root.getY() + 1D, root.getZ() + 2.5D);
        EnumActionResult used = player.interactionManager.processRightClickBlock(player, world, stack,
                EnumHand.MAIN_HAND, root.down(), EnumFacing.UP, .5F, 1F, .5F);
        require(used == (supported ? EnumActionResult.SUCCESS : EnumActionResult.FAIL) && stack.getCount() == (supported ? 1 : 2),
                "Unexpected item use at " + root + ": " + used + " count=" + stack.getCount());
        IBlockState result = supported ? Blocks.REEDS.getDefaultState() : Blocks.AIR.getDefaultState();
        expect(root, result);
        return "result=" + used + " count=" + stack.getCount() + " root=" + result;
    }

    private void neighbor(String label, IBlockState honey, boolean supported) {
        BlockPos root = room(Blocks.DIRT.getDefaultState()), fluid = root.down().east(), signal = root.west();
        put(fluid, Blocks.WATER.getDefaultState(), QUIET);
        useReeds(root, true);
        // This change is adjacent to the soil, but is not a direct neighbor update for the cane.
        put(fluid, honey, BlockFlags.DEFAULT);
        expect(root, Blocks.REEDS.getDefaultState());
        put(signal, Blocks.STONE.getDefaultState(), BlockFlags.DEFAULT);
        expect(root, supported ? Blocks.REEDS.getDefaultState() : Blocks.AIR.getDefaultState());
        put(fluid, Blocks.AIR.getDefaultState(), BlockFlags.DEFAULT);
        if (supported) expect(root, Blocks.REEDS.getDefaultState());
        put(signal, Blocks.AIR.getDefaultState(), BlockFlags.DEFAULT);
        if (supported) {
            expect(root, Blocks.REEDS.getDefaultState());
            step();
        }
        expect(root, Blocks.AIR.getDefaultState());
        record("neighbor/" + label, "soil_side_change=still_reeds first_direct=" + (supported ? "reeds" : "air")
                + " after_removal=" + (supported ? "air_at_T+1" : "air_immediate"));
    }

    private void stacking(IBlockState liquid) {
        BlockPos root = room(Blocks.DIRT.getDefaultState()), fluid = root.down().east();
        put(fluid, liquid, QUIET);
        useReeds(root, true);
        String used = useReeds(root.up(), true);
        put(fluid, Blocks.AIR.getDefaultState(), BlockFlags.DEFAULT);
        put(root.west(), Blocks.STONE.getDefaultState(), BlockFlags.DEFAULT);
        boolean honey = liquid.getBlock() instanceof BlockHoneyLiquid;
        if (honey) {
            expect(root, Blocks.REEDS.getDefaultState());
            step();
            expect(root, Blocks.AIR.getDefaultState());
            expect(root.up(), Blocks.REEDS.getDefaultState());
            step();
        }
        expect(root, Blocks.AIR.getDefaultState());
        expect(root.up(), Blocks.AIR.getDefaultState());
        record("control/stacking", liquid + " upper_" + used + " cascade=" + (honey ? "T+1/T+2" : "immediate"));
    }

    private GrowthPlot growthPlot(String name, IBlockState source, boolean flow, boolean supported) {
        BlockPos root = room(Blocks.DIRT.getDefaultState()), neighbor = root.down().east();
        BlockPos inlet = flow ? neighbor.east() : neighbor;
        IBlockState stone = Blocks.STONE.getDefaultState();
        for (BlockPos cell : new BlockPos[]{neighbor, inlet}) {
            put(cell.down(), stone, QUIET);
            put(cell.north(), stone, QUIET);
            put(cell.south(), stone, QUIET);
        }
        put(inlet.east(), stone, QUIET);
        expect(neighbor, Blocks.AIR.getDefaultState());
        put(inlet, source, BlockFlags.DEFAULT);
        return new GrowthPlot(name, root, neighbor, inlet, source, supported);
    }

    private void naturalGrowth(List<GrowthPlot> plots) {
        // With no logged-in player, use Forge's real persistent-chunk path to run random ticks.
        Object mod = Loader.instance().getIndexedModList().get("resourcefulbees").getMod();
        ForgeChunkManager.setForcedChunkLoadingCallback(mod, (tickets, w) -> {});
        ForgeChunkManager.Ticket ticket = ForgeChunkManager.requestTicket(mod, world, ForgeChunkManager.Type.NORMAL);
        require(ticket != null, "No Forge chunk ticket");
        try {
            for (GrowthPlot plot : plots) {
                ChunkPos chunk = new ChunkPos(plot.root);
                ForgeChunkManager.forceChunk(ticket, chunk);
                require(world.getPersistentChunks().containsKey(chunk), "Growth chunk is not ticking: " + chunk);
            }
            for (int i = 0; i < 90; i++) step();
            for (GrowthPlot plot : plots) {
                expect(plot.inlet, plot.source);
                plot.contact = plot.inlet.equals(plot.neighbor) ? plot.source : plot.source.withProperty(BlockFluidBase.LEVEL, 1);
                expect(plot.neighbor, plot.contact); // Scheduled flow, not hand-written fluid metadata.
                useReeds(plot.root, plot.supported);
                if (!plot.supported) put(plot.root, Blocks.REEDS.getDefaultState(), QUIET);
            }
            // No natural growth or loss in this time window with random ticking disabled.
            for (int i = 0; i < 32; i++) step();
            for (GrowthPlot plot : plots) {
                expect(plot.root, Blocks.REEDS.getDefaultState());
                expect(plot.root.up(), Blocks.AIR.getDefaultState());
            }

            world.getGameRules().setOrCreateGameRule("randomTickSpeed", "384");
            int pending = plots.size();
            for (int tick = 1; pending > 0 && tick <= 640; tick++) {
                step();
                for (GrowthPlot plot : plots) {
                    if (plot.finished) continue;
                    expect(plot.neighbor, plot.contact);
                    boolean reeds = world.getBlockState(plot.root).getBlock() == Blocks.REEDS;
                    boolean grown = world.getBlockState(plot.root.up()).getBlock() == Blocks.REEDS;
                    require(plot.supported ? reeds : !grown, "Unexpected random-tick result " + plot.name);
                    if (plot.supported ? grown : !reeds) {
                        if (!plot.supported) expect(plot.root, Blocks.AIR.getDefaultState());
                        record("random_tick/" + plot.name, "neighbor=" + plot.contact + " tick=" + tick
                                + " result=" + (grown ? "grew_from_age_0" : "unsupported_root_removed"));
                        plot.finished = true;
                        pending--;
                    }
                }
            }
            require(pending == 0, "Timed out waiting for " + pending + " of " + plots.size() + " natural random-tick results");
        } finally {
            ForgeChunkManager.releaseTicket(ticket);
        }
    }

    private static final class GrowthPlot {
        final String name;
        final BlockPos root, neighbor, inlet;
        final IBlockState source;
        final boolean supported;
        IBlockState contact;
        boolean finished;

        GrowthPlot(String name, BlockPos root, BlockPos neighbor, BlockPos inlet, IBlockState source, boolean supported) {
            this.name = name;
            this.root = root;
            this.neighbor = neighbor;
            this.inlet = inlet;
            this.source = source;
            this.supported = supported;
        }
    }

    BlockPos room(IBlockState soil) {
        int index = rooms++;
        BlockPos root = new BlockPos(6 + (index % 6) * 8, Y, 6 + (index / 6) * 8);
        expect(root, Blocks.AIR.getDefaultState());
        put(root.down(), soil, QUIET);
        return root;
    }

    void save() {
        try {
            world.saveAllChunks(true, null);
            world.flush();
        } catch (MinecraftException failure) {
            throw new IllegalStateException("Could not save the cane fixture", failure);
        }
    }

    void step() {
        FML.onPreWorldTick(world);
        world.tick();
        world.updateEntities();
        FML.onPostWorldTick(world);
    }

    void put(BlockPos pos, IBlockState state, int flags) {
        require(world.isBlockLoaded(pos, false), "Fixture unloaded at " + pos);
        if (world.getBlockState(pos) != state) require(world.setBlockState(pos, state, flags), "Write failed at " + pos);
        expect(pos, state);
    }

    void expect(BlockPos pos, IBlockState state) {
        IBlockState actual = world.getBlockState(pos);
        require(actual == state, "At " + pos + " expected " + state + ", got " + actual);
    }

    void record(String name, String observation) {
        String row = "case " + name + " " + observation;
        evidence.add(row);
        FMLLog.log.info("[honey cane] {}", row);
    }

    private static void requireNoDedicatedBoot() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                "Expected a run without a dedicated boot or an EULA");
    }

    private static void setField(Class<?> owner, Object instance, String name, String srg, Object value) throws ReflectiveOperationException {
        Field field;
        try { field = owner.getDeclaredField(name); }
        catch (NoSuchFieldException notInDev) { field = owner.getDeclaredField(srg); }
        field.setAccessible(true);
        field.set(instance, value);
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
