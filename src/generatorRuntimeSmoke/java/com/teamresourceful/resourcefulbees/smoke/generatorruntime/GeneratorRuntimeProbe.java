package com.teamresourceful.resourcefulbees.smoke.generatorruntime;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.generator.BlockHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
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
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.items.CapabilityItemHandler;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Collections;

/** Ticks the release tile through WorldServer and reopens the native Anvil chunk in a second JVM. */
public final class GeneratorRuntimeProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final String WORLD = "rb-generator-runtime";
    private static final long SEED = 733531197L;
    private static final BlockPos POS = new BlockPos(8, 96, 8);
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final ResourceLocation RECIPE = new ResourceLocation("resourcefulbees", "honeygen/rbee_honey");
    private static final int STORAGE_SLOT = 1;
    private static final int TRANSFER_SLOT = 2;

    private final JsonObject proof = new JsonObject();
    private final JsonObject rows = new JsonObject();

    public static void main(String[] args) throws InterruptedException {
        // Forge restores saved registries only on the effective logical server side.
        Thread thread = new Thread(SidedThreadGroups.SERVER, () -> new GeneratorRuntimeProbe().run(), "Generator smoke");
        thread.start();
        thread.join();
    }

    private void run() {
        String phase = System.getProperty("rb.generatorRuntime.phase", "");
        String runId = System.getProperty("rb.generatorRuntime.id", "");
        Path result = Paths.get("generator-runtime-" + phase + ".json");
        int code = 1;
        boolean accelerator = "accelerator".equals(phase);
        boolean solidification = SolidificationTickWitness.WRITE.equals(phase) || SolidificationTickWitness.READ.equals(phase);
        boolean hiveComponents = HiveOutputWitness.WRITE.equals(phase) || HiveOutputWitness.READ.equals(phase);
        boolean validPhase = accelerator || solidification || hiveComponents || "write".equals(phase) || "read".equals(phase);
        try {
            require(validPhase, "Expected a known stock world witness phase");
            require(!runId.isEmpty() && Files.notExists(result), "Expected a fresh runner invocation");
            require(Boolean.getBoolean("java.awt.headless") && FML.getEffectiveSide() == Side.SERVER,
                    "Expected headless Forge on the logical server side");
            requireNoBoot();
            RuntimeMXBean runtime = ManagementFactory.getRuntimeMXBean();
            proof.addProperty("schema", "generator-runtime/v1");
            proof.addProperty("phase", phase);
            proof.addProperty("run_id", runId);
            proof.addProperty("jvm", runtime.getName() + "/" + runtime.getStartTime());
            proof.add("rows", rows);
            runWorld(phase);
            requireNoBoot();
            proof.addProperty("status", accelerator || solidification || hiveComponents ? "OBSERVED" : "PASS");
            writeProof(result);
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[generator runtime] " + phase + " failed", failure);
            proof.addProperty("status", "FAIL");
            proof.addProperty("error", failure.toString());
            if (validPhase && Files.notExists(result)) {
                try { writeProof(result); }
                catch (IOException writeFailure) { FMLLog.log.error("Could not write generator evidence", writeFailure); }
            }
        }
        FML.exitJava(code, false);
    }

    private void runWorld(String phase) throws Exception {
        boolean solidificationRead = SolidificationTickWitness.READ.equals(phase);
        boolean hiveRead = HiveOutputWitness.READ.equals(phase);
        boolean write = !"read".equals(phase) && !solidificationRead && !hiveRead;
        if (write) require(Files.notExists(Paths.get(WORLD)), "Expected a new world");
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "generator-runtime");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Normal dedicated startup is outside this probe"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "probe-only.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FML.onServerStart(server);
        FML.onServerStarted();
        checkRuntime();
        require(FML.handleServerAboutToStart(server), "Forge rejected server setup");
        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, false, server.getDataFixer());
        WorldSettings flat = new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT);
        if (!write) requireAnvil(save);
        WorldInfo info = write ? new WorldInfo(flat, WORLD) : save.loadWorldInfo();
        require(info != null && WORLD.equals(info.getWorldName()) && info.getSeed() == SEED, "Unexpected level.dat");
        if (!write && !solidificationRead && !hiveRead) PortConfig.honeyGenerator.maxEnergyCapacity = 10_000;
        WorldServer world = new WorldServer(server, save, info, 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            if (!write) require(world.getChunkProvider().loadChunk(0, 0) != null, "Generator chunk missing on disk");
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.getChunkProvider().provideChunk(x, z);
            if ("accelerator".equals(phase)) AcceleratorTickWitness.observe(world, proof, rows);
            else if (SolidificationTickWitness.WRITE.equals(phase) || HiveOutputWitness.WRITE.equals(phase)) {
                if (HiveOutputWitness.WRITE.equals(phase)) HiveOutputWitness.write(world, proof, rows);
                else SolidificationTickWitness.write(world, proof, rows);
                world.saveAllChunks(true, null);
                world.flushToDisk();
                requireAnvil(save);
            } else if (solidificationRead) SolidificationTickWitness.read(world, proof, rows);
            else if (hiveRead) HiveOutputWitness.read(world, proof, rows);
            else if (write) write(world, save);
            else read(world);
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private void checkRuntime() {
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        ModContainer port = Loader.instance().getIndexedModList().get("resourcefulbees");
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Wrong Forge version");
        require(ffd != null && "1.7.1".equals(ffd.getVersion())
                && "farmers-future-delight-9983436.jar".equals(ffd.getSource().getName()), "Wrong FFD input");
        require(port != null && "resourcefulbees-port.jar".equals(port.getSource().getName()), "Wrong release input");
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", ffd.getVersion() + ":9983436");
        proof.addProperty("port", port.getSource().getName());
    }

    private void write(WorldServer world, AnvilSaveHandler save) throws Exception {
        world.setSpawnPoint(POS);
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        HoneyGeneratorRecipes.Prepared original = HoneyGeneratorRecipes.current();
        try {
            TileHoneyGenerator tile = place(world);
            upgrade(tile, STORAGE_SLOT, 1);
            IFluidHandler tank = tank(tile);
            Fluid honey = HoneyContent.fromUpstream(HONEY);
            require(honey != null, "Missing registered ordinary honey");
            fuel(100_001, 7);
            require(tank.fill(new FluidStack(honey, 40), true) == 40, "Cannot fill recipe-limit fixture");
            tick(world);
            require(world.getBlockState(POS).getValue(BlockHoneyGenerator.ACTIVE), "No processing tick at the boundary");
            tick(world);
            expect("over_limit", tile, 40, 0, 325_000, 100, 1, 0);
            require(tank.drain(40, true).amount == 40, "Cannot clear cached fuel");
            fuel(100_000, 7);
            require(tank.fill(new FluidStack(honey, 40), true) == 40, "Cannot fill exact-limit fixture");
            tick(world);
            expect("at_limit", tile, 33, 100_000, 325_000, 100, 1, 0);
            require(world.setBlockToAir(POS), "Cannot remove boundary fixture");

            PortConfig.honeyGenerator.maxEnergyCapacity = 10_000;
            tile = place(world);
            upgrade(tile, TRANSFER_SLOT, 12);
            expect("transfer_first", tile, 0, 0, 10_000, 10_000, 0, 12);
            upgrade(tile, STORAGE_SLOT, 1);
            expect("storage_second", tile, 0, 0, 32_500, 10_000, 1, 12);

            IEnergyStorage north = energy(tile, EnumFacing.NORTH);
            IEnergyStorage south = energy(tile, EnumFacing.SOUTH);
            require(north == south && south == tile.energy(), "Different energy stores on opposite faces");
            require(!tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.UP), "Exposed upgrade inventory");
            require(north.receiveEnergy(30_000, false) == 10_000 && south.receiveEnergy(30_000, false) == 10_000,
                    "The battery did not keep its per-call insert limit across faces");
            fuel(125, 5);
            require(tank(tile).fill(new FluidStack(honey, 100), true) == 100, "Cannot fill checkpoint fixture");
            tick(world);
            expect("save", tile, 95, 20_125, 32_500, 10_000, 1, 12);
            TileEntity rebuilt = TileEntity.create(world, tile.writeToNBT(new NBTTagCompound()));
            require(rebuilt instanceof TileHoneyGenerator && rebuilt != tile && world.getTileEntity(POS) == tile,
                    "Expected a detached NBT rebuild alongside the live tile");
            expect("nbt_rebuild", (TileHoneyGenerator) rebuilt, 95, 20_125, 32_500, 12_974, 1, 12);
            world.saveAllChunks(true, null);
            world.flushToDisk();
            requireAnvil(save);
            proof.addProperty("world_tick", world.getTotalWorldTime());
        } finally {
            HoneyGeneratorRecipes.publish(original);
        }
    }

    private void read(WorldServer world) throws Exception {
        // Anvil supplies the loaded block and tile. No placement or NBT injection happens here.
        TileHoneyGenerator tile = tileAt(world);
        proof.addProperty("world_tick", world.getTotalWorldTime());
        expect("anvil_before_tick", tile, 95, 20_125, 32_500, 12_974, 1, 12);
        HoneyGeneratorRecipes.Prepared original = HoneyGeneratorRecipes.current();
        try {
            fuel(200, 7);
            tick(world);
            expect("anvil_first_tick", tile, 88, 20_325, 32_500, 12_974, 1, 12);
            proof.addProperty("after_tick", world.getTotalWorldTime());
            upgrade(tile, TRANSFER_SLOT, 11);
            expect("transfer_refresh", tile, 88, 20_325, 32_500, 8_649, 1, 11);
        } finally {
            HoneyGeneratorRecipes.publish(original);
        }
    }

    private void expect(String name, TileHoneyGenerator tile, int mb, int rf, int capacity, int transfer,
                        int storageUpgrades, int transferUpgrades) {
        IEnergyStorage battery = energy(tile, EnumFacing.NORTH);
        ItemStack storage = tile.upgrades().getStackInSlot(STORAGE_SLOT);
        ItemStack output = tile.upgrades().getStackInSlot(TRANSFER_SLOT);
        JsonObject measured = state(tile.tank().getFluidAmount(), battery.getEnergyStored(), battery.getMaxEnergyStored(),
                tile.transferRate(), storage.getCount(), output.getCount());
        rows.add(name, measured);
        require(measured.equals(state(mb, rf, capacity, transfer, storageUpgrades, transferUpgrades)),
                name + ": unexpected generator state " + measured);
        require(mb == 0 ? tile.tank().getFluid() == null : tile.tank().getFluid().getFluid() == HoneyContent.fromUpstream(HONEY),
                name + ": wrong saved fluid identity");
        require((storageUpgrades == 0 || storage.getItem() == GeneratorContent.upgrade(STORAGE_SLOT))
                && (transferUpgrades == 0 || output.getItem() == GeneratorContent.upgrade(TRANSFER_SLOT)), name + ": wrong upgrade identity");
        require(battery.extractEnergy(Integer.MAX_VALUE, true) == Math.min(rf, transfer) && battery.getEnergyStored() == rf,
                name + ": wrong non-mutating extraction from the Forge capability");
    }

    private static JsonObject state(int mb, int rf, int capacity, int transfer, int storage, int output) {
        JsonObject row = new JsonObject();
        row.addProperty("honey_mb", mb);
        row.addProperty("energy_rf", rf);
        row.addProperty("capacity_rf", capacity);
        row.addProperty("transfer_rf", transfer);
        row.addProperty("storage_upgrades", storage);
        row.addProperty("transfer_upgrades", output);
        return row;
    }

    private static void fuel(int rf, int mb) throws IOException {
        JsonObject recipe = new JsonObject();
        recipe.addProperty("type", "resourcefulbees:honey_gen");
        recipe.addProperty("honey", HONEY.toString());
        recipe.addProperty("energyFillRate", rf);
        recipe.addProperty("honeyDrainRate", mb);
        HoneyGeneratorRecipes.publish(HoneyGeneratorRecipes.prepare(Collections.singletonMap(RECIPE, recipe)));
    }

    private static TileHoneyGenerator place(WorldServer world) {
        require(world.isAirBlock(POS) && world.setBlockState(POS, GeneratorContent.GENERATOR.getDefaultState()), "Cannot place generator");
        return tileAt(world);
    }

    private static TileHoneyGenerator tileAt(WorldServer world) {
        TileEntity tile = world.getTileEntity(POS);
        require(world.getBlockState(POS).getBlock() == GeneratorContent.GENERATOR && tile instanceof TileHoneyGenerator,
                "Missing the registered generator and its real tile at " + POS);
        return (TileHoneyGenerator) tile;
    }

    private static void upgrade(TileHoneyGenerator tile, int slot, int count) {
        tile.upgrades().setStackInSlot(slot, new ItemStack(GeneratorContent.upgrade(slot), count));
    }

    private static IEnergyStorage energy(TileHoneyGenerator tile, EnumFacing side) {
        IEnergyStorage energy = tile.getCapability(CapabilityEnergy.ENERGY, side);
        require(energy != null, "Missing RF capability on " + side);
        return energy;
    }

    private static IFluidHandler tank(TileHoneyGenerator tile) {
        IFluidHandler tank = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.UP);
        require(tank != null, "Missing fluid capability");
        return tank;
    }

    private static void tick(WorldServer world) { tick(world, () -> {}); }

    static void tick(WorldServer world, Runnable beforeTiles) {
        long before = world.getTotalWorldTime();
        FML.onPreWorldTick(world);
        world.tick();
        beforeTiles.run();
        world.updateEntities();
        FML.onPostWorldTick(world);
        require(world.getTotalWorldTime() == before + 1, "World did not advance exactly one tick");
    }

    private static void requireAnvil(AnvilSaveHandler save) throws IOException {
        Path directory = save.getWorldDirectory().toPath();
        require(Files.isRegularFile(directory.resolve("level.dat")) && Files.size(directory.resolve("region/r.0.0.mca")) > 8192,
                "Missing populated Anvil save under " + directory);
    }

    private void writeProof(Path result) throws IOException {
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(proof);
        Files.write(result, (json + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static void requireNoBoot() {
        require(Files.notExists(Paths.get("eula.txt")) && Files.notExists(Paths.get("server.properties")), "Normal dedicated startup ran");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
