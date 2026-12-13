package com.teamresourceful.resourcefulbees.smoke.flowstorage;

import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.beehouse.ApiaryOccupant;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.flowhive.BlockFlowHive;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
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
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Three separate headless JVMs; the only input to either reopened hive is the real Anvil world. */
public final class FlowHiveStorageProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final String WORLD = "native-flow-hive-storage";
    private static final long SEED = 9963505L;
    private static final BlockPos HIVE = new BlockPos(8, 96, 8);
    private static final EnumFacing FACE = EnumFacing.WEST;
    private static final String NAME = "FFD storage probe";
    private static final ResourceLocation HONEY_SOURCE = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final String FORGE_HONEY = "resourcefulbees_honey";
    private static final int EMPTY = 0, DELIVERY = 250, OCCUPATION = 300;
    // Keep each headless phase below 2859's 300-tick idle cutoff for worlds without players.
    private static final int WET_CHECKPOINT = 123, DRY_CHECKPOINT = 41;
    private final List<String> evidence = new ArrayList<>();

    public static void main(String[] args) throws InterruptedException {
        // Forge 1.12 restores persisted registries only on its effective logical server side.
        Thread server = new Thread(SidedThreadGroups.SERVER, () -> new FlowHiveStorageProbe().runPhase(), "Flow Hive storage probe");
        server.start();
        server.join();
    }

    private void runPhase() {
        String phase = System.getProperty("rb.flowHiveStorage.phase");
        int code = 1;
        try {
            require("write".equals(phase) || "deliver".equals(phase) || "verify".equals(phase), "Expected write, deliver or verify");
            require(Boolean.getBoolean("java.awt.headless") && FML.getEffectiveSide() == Side.SERVER, "Expected headless logical server");
            requireNoBoot();
            record("phase=" + phase + " jvm=" + jvm());
            runWorld(phase);
            requireNoBoot();
            record("PASS RB112 FLOW HIVE STORAGE: " + phase);
            Files.write(note(phase, "result"), evidence, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[Flow Hive storage] " + phase + " failed", failure);
        }
        FML.exitJava(code, false); // Only after Anvil and Forge's shutdown callbacks finish.
    }

    private void runWorld(String phase) throws Exception {
        boolean write = "write".equals(phase);
        if (write) require(Files.notExists(Paths.get(WORLD)), "Write phase requires a fresh save");
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "flow-hive-storage-probe");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth, auth.createMinecraftSessionService(),
                auth.createProfileRepository(), new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Cannot start a dedicated server in this probe"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "probe-only.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        // Normally set by DedicatedServer.init(). Without it WorldServer removes every animal on update.
        server.setCanSpawnAnimals(true);
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ffd != null && "1.7.1".equals(ffd.getVersion())
                && "farmers-future-delight-9983436.jar".equals(ffd.getSource().getName()), "Wrong FFD input");
        record("FFD 1.7.1 from " + ffd.getSource().getAbsolutePath());
        Fluid honey = HoneyContent.fromUpstream(HONEY_SOURCE);
        require(honey != null && honey == FluidRegistry.getFluid(FORGE_HONEY), "Wrong Forge fluid binding for " + HONEY_SOURCE);
        require(FML.handleServerAboutToStart(server), "Forge rejected server setup");
        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, false, server.getDataFixer());
        WorldInfo info = write ? new WorldInfo(new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT), WORLD)
                : openAnvil(save);
        WorldServer world = new WorldServer(server, save, info, 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            if (!write) require(world.getChunkProvider().loadChunk(HIVE.getX() >> 4, HIVE.getZ() >> 4) != null,
                    "Hive chunk was not found on disk");
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) world.getChunkProvider().provideChunk(x, z);
            if (write) write(world, save);
            else reopen(world, save, "deliver".equals(phase));
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private void write(WorldServer world, AnvilSaveHandler save) throws Exception {
        world.setSpawnPoint(HIVE);
        for (String rule : new String[]{"doMobSpawning", "doDaylightCycle", "doWeatherCycle"}) {
            world.getGameRules().setOrCreateGameRule(rule, "false");
        }
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        BeeHouseFlagChecks.verify(world, () -> tick(world));
        record("holder pulse tick=81 before_release=false released_flagged=apiary,flow_hive empty_house=true");
        require(world.isAirBlock(HIVE) && world.isAirBlock(HIVE.offset(FACE)), "Hive fixture not fresh");
        require(world.setBlockState(HIVE.down(), Blocks.STONE.getDefaultState()), "Cannot place support");
        BlockFlowHive block = FlowHiveContent.FLOW_HIVE;
        IBlockState state = block.getDefaultState().withProperty(BeeHousePart.FACING, FACE);
        require(world.setBlockState(HIVE, state), "Cannot place Flow Hive");
        block.onBlockPlacedBy(world, HIVE, state, null, ItemStack.EMPTY);
        TileFlowHive hive = hive(world);
        require(hive.bees().isEmpty(), "Fresh Flow Hive occupied");
        expectHoney(hive, EMPTY);
        Entity entity = EntityList.createEntityByIDFromName(FFDEntities.BEE_ID, world);
        require(entity != null && entity.getClass() == EntityBee.class, "Missing native FFD bee");
        EntityBee bee = (EntityBee) entity;
        require(!bee.isAIDisabled(), "The probe requires a ticking native bee");
        BlockPos start = HIVE.offset(FACE, 3);
        bee.setLocationAndAngles(start.getX() + .5, start.getY() + .3, start.getZ() + .5, 0F, 0F);
        bee.setCustomNameTag(NAME);
        bee.setHivePos(HIVE);
        bee.setHasNectar(true);
        UUID id = bee.getUniqueID();
        require(world.spawnEntity(bee) && world.getEntityFromUuid(id) == bee, "Native FFD bee did not spawn");
        for (int i = 0; i < 8 && hive.bees().isEmpty(); i++) tick(world);
        require(bee.isDead && hive.bees().size() == 1, "No living-update entry into Flow Hive: age=" + bee.ticksExisted + " dead=" + bee.isDead + " home=" + bee.getHivePos());
        int entered = hive.bees().get(0).ticks();
        advance(world, hive, id, entered, WET_CHECKPOINT, EMPTY);
        expectSnapshot(hive, id, true);
        save(world, save, "write", id);
        record("saved wet uuid=" + id + " in_hive=" + WET_CHECKPOINT + " remaining=" + (OCCUPATION - WET_CHECKPOINT) + " honey=0");
    }

    private void reopen(WorldServer world, AnvilSaveHandler save, boolean deliver) throws Exception {
        String previous = deliver ? "write" : "deliver";
        Checkpoint checkpoint = readCheckpoint(previous);
        require(!jvm().equals(checkpoint.jvm) && world.getTotalWorldTime() == checkpoint.time,
                "Expected the exact saved world time in a new JVM: " + checkpoint.time);
        if (!deliver) {
            Checkpoint first = readCheckpoint("write");
            require(first.id.equals(checkpoint.id) && !jvm().equals(first.jvm), "Unexpected first checkpoint or reused writer JVM");
        }
        UUID id = checkpoint.id;
        TileFlowHive hive = hive(world);
        require(world.getEntityFromUuid(id) == null, "Stored UUID was also loaded as a world entity");
        int savedTicks = deliver ? WET_CHECKPOINT : DRY_CHECKPOINT;
        int before = deliver ? EMPTY : DELIVERY;
        expectOccupied(world, hive, id, savedTicks, before);
        expectSnapshot(hive, id, deliver);
        record("reopened " + previous + " uuid=" + id + " writer=" + checkpoint.jvm + " in_hive=" + savedTicks
                + " remaining=" + (OCCUPATION - savedTicks) + " nectar=" + deliver + " honey=" + before);
        advance(world, hive, id, savedTicks, OCCUPATION - 1, before);
        record("still occupied tick=" + (OCCUPATION - 1) + " honey=" + before + " live_bees=0");
        tick(world);
        Entity found = world.getEntityFromUuid(id);
        require(hive.bees().isEmpty() && found != null && found.getClass() == EntityBee.class && found.isEntityAlive()
                && FFDEntities.BEE_ID.equals(EntityList.getKey(found)) && NAME.equals(found.getCustomNameTag())
                && nativeBees(world).size() == 1, "Expected one live matching native FFD bee at tick " + OCCUPATION);
        EntityBee bee = (EntityBee) found;
        require(HIVE.equals(bee.getHivePos()) && !bee.hasNectar(), "Hive home or nectar changed on release");
        expectHoney(hive, DELIVERY);
        record("released uuid=" + id + " at=" + OCCUPATION + " nectar=false live_bees=1 honey=" + DELIVERY
                + " fluid=" + FORGE_HONEY + " delta=" + (DELIVERY - before));
        if (deliver) {
            for (int i = 0; i < 3 && hive.bees().isEmpty(); i++) tick(world);
            require(bee.isDead && hive.bees().size() == 1, "Released FFD bee did not reenter");
            advance(world, hive, id, hive.bees().get(0).ticks(), DRY_CHECKPOINT, DELIVERY);
            expectSnapshot(hive, id, false);
            save(world, save, "deliver", id);
            record("saved dry uuid=" + id + " in_hive=" + DRY_CHECKPOINT + " remaining=" + (OCCUPATION - DRY_CHECKPOINT)
                    + " honey=" + DELIVERY + " fluid=" + FORGE_HONEY);
        }
    }

    private static WorldInfo openAnvil(AnvilSaveHandler save) throws Exception {
        requireAnvil(save);
        WorldInfo info = save.loadWorldInfo();
        require(info != null && info.getSeed() == SEED && WORLD.equals(info.getWorldName()), "Unexpected level.dat");
        return info;
    }

    private static void save(WorldServer world, AnvilSaveHandler save, String phase, UUID id) throws Exception {
        world.saveAllChunks(true, null);
        world.flushToDisk();
        requireAnvil(save);
        // Comparison-only oracle. The UUID, JVM and time are never supplied to a load or spawn path.
        Files.write(note(phase, "oracle"), Arrays.asList(id.toString(), jvm(), Long.toString(world.getTotalWorldTime())),
                StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }

    private static void requireAnvil(AnvilSaveHandler save) throws Exception {
        Path root = save.getWorldDirectory().toPath();
        require(Files.isRegularFile(root.resolve("level.dat")) && Files.size(root.resolve("region/r.0.0.mca")) > 8192,
                "Expected level.dat and a populated region file below " + root.toAbsolutePath());
    }

    private static void advance(WorldServer world, TileFlowHive hive, UUID id, int from, int to, int honey) {
        require(from >= 0 && from <= to && to < OCCUPATION, "Invalid occupancy interval " + from + ".." + to);
        expectOccupied(world, hive, id, from, honey);
        for (int i = from + 1; i <= to; i++) {
            tick(world);
            expectOccupied(world, hive, id, i, honey);
        }
    }

    private static void expectOccupied(WorldServer world, TileFlowHive hive, UUID id, int ticks, int honey) {
        require(hive.bees().size() == 1, "Expected exactly one occupied slot at " + ticks + ", found " + hive.bees().size());
        ApiaryOccupant bee = hive.bees().get(0);
        require(id.equals(bee.id()) && !bee.locked() && bee.ticks() == ticks && bee.ticksLeft() == OCCUPATION - ticks,
                "Wrong UUID or timer at " + ticks + ": " + bee.id() + " actual=" + bee.ticks() + " remaining=" + bee.ticksLeft());
        Entity indexed = world.getEntityFromUuid(id);
        require((indexed == null || indexed.isDead) && nativeBees(world).isEmpty(), "Duplicate live bee during occupation at " + ticks);
        expectHoney(hive, honey);
    }

    private static void expectSnapshot(TileFlowHive hive, UUID id, boolean nectar) {
        // Read-only check of the live tile's saved representation; the actual world save uses the chunk loader.
        NBTTagList bees = hive.writeToNBT(new NBTTagCompound()).getTagList("Bees", NBT.TAG_COMPOUND);
        NBTTagCompound entity = bees.getCompoundTagAt(0).getCompoundTag("EntityData");
        require(bees.tagCount() == 1 && FFDEntities.BEE_ID.toString().equals(entity.getString("id"))
                && id.equals(entity.getUniqueId("UUID")) && NAME.equals(entity.getString("CustomName"))
                && entity.getBoolean("HasNectar") == nectar, "Wrong occupant snapshot: " + entity);
    }

    private static void expectHoney(TileFlowHive hive, int amount) {
        FluidStack actual = hive.tank().getTankProperties()[0].getContents();
        require(amount == EMPTY ? actual == null : actual != null && actual.amount == amount
                        && actual.getFluid() == FluidRegistry.getFluid(FORGE_HONEY),
                "Expected " + amount + " mB of " + FORGE_HONEY + ", got "
                        + (actual == null ? "empty" : actual.amount + " mB of " + actual.getFluid().getName()));
    }

    private static TileFlowHive hive(WorldServer world) {
        TileEntity tile = world.getTileEntity(HIVE);
        IBlockState state = world.getBlockState(HIVE);
        require(tile instanceof TileFlowHive && !tile.isInvalid() && state.getBlock() == FlowHiveContent.FLOW_HIVE
                && state.getValue(BeeHousePart.FACING) == FACE, "Missing Flow Hive at " + HIVE);
        return (TileFlowHive) tile;
    }

    private static List<EntityBee> nativeBees(WorldServer world) {
        return world.getEntitiesWithinAABB(EntityBee.class, new AxisAlignedBB(HIVE).grow(16),
                e -> e != null && e.getClass() == EntityBee.class && e.isEntityAlive());
    }

    private static void tick(WorldServer world) {
        FML.onPreWorldTick(world);
        world.tick();
        world.updateEntities();
        FML.onPostWorldTick(world);
    }

    private static Checkpoint readCheckpoint(String phase) throws Exception {
        List<String> result = Files.readAllLines(note(phase, "result"), StandardCharsets.UTF_8);
        require(!result.isEmpty() && result.get(result.size() - 1).equals("PASS RB112 FLOW HIVE STORAGE: " + phase),
                "Expected successful " + phase + " phase");
        List<String> values = Files.readAllLines(note(phase, "oracle"), StandardCharsets.UTF_8);
        require(values.size() == 3 && !values.get(1).isEmpty(), "Invalid checkpoint oracle for " + phase);
        return new Checkpoint(UUID.fromString(values.get(0)), values.get(1), Long.parseLong(values.get(2)));
    }

    private static Path note(String phase, String type) {
        return Paths.get("flowhive-storage-" + phase + "-" + type + ".txt");
    }

    private static String jvm() {
        RuntimeMXBean runtime = ManagementFactory.getRuntimeMXBean();
        return runtime.getName() + "/" + runtime.getStartTime();
    }

    private static void requireNoBoot() {
        require(Files.notExists(Paths.get("eula.txt")) && Files.notExists(Paths.get("server.properties")),
                "Unsafe run directory: no EULA or dedicated setup permitted");
    }

    private void record(String line) {
        evidence.add(line);
        FMLLog.log.info("[Flow Hive storage] {}", line);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Checkpoint {
        final UUID id;
        final String jvm;
        final long time;

        Checkpoint(UUID id, String jvm, long time) {
            this.id = id;
            this.jvm = jvm;
            this.time = time;
        }
    }
}
