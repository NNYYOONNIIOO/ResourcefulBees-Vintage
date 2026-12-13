package com.teamresourceful.resourcefulbees.smoke.anvil;

import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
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
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/** Ticks a private Forge WorldServer and uses its actual Anvil entity/block save path. */
public final class SculkAnvilProbe {
    private static final String WORLD = "sculk-wet-anvil-world";
    private static final long SEED = 9963505L; // Fixture seed, not a dependency version.
    private static final int POLLINATION_HORIZON = 1280; // 401 qualifying full evaluations plus approach.
    private static final BlockPos FLOWER = new BlockPos(8, 96, 8);
    private static final BlockPos WET = FLOWER.up();
    private static final EnumFacing[] SUPPORTS = {
            EnumFacing.DOWN, EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST
    };
    private static final int FULL_MASK = BlockSculkVein.bit(EnumFacing.DOWN) | BlockSculkVein.bit(EnumFacing.NORTH)
            | BlockSculkVein.bit(EnumFacing.SOUTH) | BlockSculkVein.bit(EnumFacing.WEST) | BlockSculkVein.bit(EnumFacing.EAST);
    private static final ResourceLocation BEE_ID = new ResourceLocation("resourcefulbees", "sculk_smoke_bee");
    private static final ResourceLocation TRAIT_ID = new ResourceLocation("resourcefulbees", "sculk");
    private static final String CURSORS = "ResourcefulSculkCursors";
    private static final Path EXPECTED = Paths.get("sculk-anvil-expected.nbt");

    private SculkAnvilProbe() {}

    public static void main(String[] args) {
        String phase = System.getProperty("resourcefulbees.sculkAnvilSmoke");
        int exitCode = 1;
        try {
            require("write".equals(phase) || "read".equals(phase), "Expected write or read phase");
            require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                    "This probe requires a private world without an EULA or dedicated server properties");
            run(phase);
            require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                    "Probe ran normal dedicated startup");
            Files.write(Paths.get("sculk-anvil-" + phase + "-result.txt"), "PASS\n".getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
            FMLLog.log.info("[sculk anvil] {} PASS (JVM {})", phase, jvm());
            exitCode = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[sculk anvil] " + phase + " failed", failure);
        }
        // The Anvil I/O thread outlives the probe; save/flush must have completed before success.
        FMLCommonHandler.instance().exitJava(exitCode, false);
    }

    private static void run(String phase) throws Exception {
        boolean write = "write".equals(phase);
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "sculk-anvil-probe");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "sculk-anvil-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Cannot start a normal server in the Anvil probe"); }
        };
        // Same headless setup as the Anvil sign probe: no DedicatedServer.init(), socket, GUI or EULA.
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "sculk-anvil-server.properties")), "settings", "field_71340_o");
        // Manually stepping this world still has to honor FFD's server-thread checks.
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(),
                "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        server.setCanSpawnAnimals(true); // Vanilla removes animal entities on update otherwise.
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        boolean release = Boolean.getBoolean("rb.sculkAnvil.release");
        String ffdName = release ? "farmers-future-delight-9983436.jar" : "farmers-future-delight-9983436-dev.jar";
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && ffdName.equals(ffd.getSource().getName()), "Wrong FFD input");
        ModContainer rb = Loader.instance().getIndexedModList().get("resourcefulbees");
        require(rb != null && (!release || "resourcefulbees-port.jar".equals(rb.getSource().getName())), "Wrong RB input");
        evidence(phase, "ffd", ffd.getVersion() + ":" + ffdName);
        evidence(phase, "jvm", jvm());
        require(fml.handleServerAboutToStart(server), "Forge rejected server setup");

        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, false, server.getDataFixer());
        WorldInfo info;
        if (write) {
            WorldSettings flat = new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT);
            info = new WorldInfo(flat, WORLD);
        } else {
            requireSave(save.getWorldDirectory());
            info = save.loadWorldInfo();
            require(info != null && info.getSeed() == SEED && WORLD.equals(info.getWorldName()), "Wrong saved level.dat");
        }
        WorldServer world = (WorldServer) new WorldServer(server, save, info, 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected server start");
        fml.handleServerStarted();
        try {
            if (write) pollinateAndSave(world);
            else reopenAndVerify(world);
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
        if (write) requireSave(save.getWorldDirectory());
    }

    private static void evidence(String phase, String key, Object value) throws Exception {
        Files.write(Paths.get("sculk-anvil-" + phase + "-evidence.tsv"),
                (key + "\t" + value + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static void pollinateAndSave(WorldServer world) throws Exception {
        world.setSpawnPoint(FLOWER);
        world.setWorldTime(1000);
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        loadTickArea(world);
        checkRoom(world, true);

        // A contained source stays level 0 through the full pollination wait. Polished andesite
        // is not converted by the level spreader, so every face can remain attached in the save.
        IBlockState polished = Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT,
                BlockStone.EnumType.ANDESITE_SMOOTH);
        for (EnumFacing face : SUPPORTS) {
            require(world.setBlockState(WET.offset(face), face == EnumFacing.DOWN ? Blocks.OBSIDIAN.getDefaultState() : polished),
                    "Could not build the source-water basin: " + face);
        }
        require(world.setBlockState(WET, Blocks.WATER.getDefaultState()), "Could not place the initial source water");
        verifyPlainSource(world);
        Entity entity = EntityList.createEntityByIDFromName(BEE_ID, world);
        require(entity instanceof EntityResourcefulBee, "Missing registered smoke bee " + BEE_ID);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        require(BEE_ID.equals(bee.definition().id()) && bee.traits().abilities.contains(TRAIT_ID)
                        && bee.traits().sculkCharge == 10 && bee.isFlower(FLOWER) && !bee.hasNectar()
                        && cursors(bee).tagCount() == 0, "Wrong startup definition or a preexisting cursor");
        bee.enablePersistence();
        bee.setNoGravity(true);
        holdHover(bee);
        require(world.spawnEntity(bee), "Could not spawn the smoke bee");
        bee.getRNG().setSeed(SEED);
        world.rand.setSeed(SEED);
        FMLLog.log.info("[sculk anvil] Waiting for real pollination over source water at {}", WET);

        boolean sawPollinating = false;
        for (int tick = 0; tick < POLLINATION_HORIZON; ++tick) {
            step(world, bee);
            require(bee.isEntityAlive() && !bee.isInWater(), "Lost dry hover at tick " + bee.ticksExisted
                    + ": alive=" + bee.isEntityAlive() + ", in water=" + bee.isInWater() + ", y=" + bee.posY);
            if (bee.isPollinating()) {
                require(FLOWER.equals(bee.getFlowerPos()), "Pollination picked the wrong flower");
                sawPollinating = true;
            }
            if (!bee.hasNectar()) {
                verifyPlainSource(world);
                require(cursors(bee).tagCount() == 0, "Found a cursor before pollination completed");
            } else if (world.getBlockState(WET).getBlock() instanceof BlockSculkVein) {
                require(sawPollinating && !bee.isPollinating(), "Nectar was not acquired by the production pollination goal");
                verifyWet(world, FULL_MASK);
                checkRoom(world, false);
                NBTTagCompound cursor = activeCursor(bee);
                require(cursor.getLong("Pos") == WET.toLong() && cursor.getInteger("Faces") == FULL_MASK
                                && cursor.getInteger("Delay") == 1 && cursor.getInteger("Life") == 1,
                        "Expected a live cursor immediately after wet spread: " + cursor);
                save(world, bee, cursor);
                evidence("write", "bee", bee.getUniqueID());
                evidence("write", "cursor", cursor);
                evidence("write", "wet-faces", FULL_MASK);
                evidence("write", "pollinated-tick", bee.ticksExisted);
                FMLLog.log.info("[sculk anvil] Natural pollination and wet spread at tick {}; saved bee {}, cursor {}",
                        bee.ticksExisted, bee.getUniqueID(), cursor);
                return;
            }
        }
        throw new AssertionError("No wet spread in " + POLLINATION_HORIZON + " entity ticks: pollinating seen=" + sawPollinating
                + ", nectar=" + bee.hasNectar() + ", basin=" + world.getBlockState(WET));
    }

    private static void save(WorldServer world, EntityResourcefulBee bee, NBTTagCompound cursor) throws Exception {
        world.saveAllChunks(true, null);
        world.flushToDisk();
        // Oracle only: the reader never gives this data to Minecraft or the entity.
        NBTTagCompound expected = new NBTTagCompound();
        expected.setString("WriterJVM", jvm());
        expected.setUniqueId("Bee", bee.getUniqueID());
        expected.setTag("Cursor", cursor);
        try (OutputStream file = Files.newOutputStream(EXPECTED, StandardOpenOption.CREATE_NEW)) {
            CompressedStreamTools.writeCompressed(expected, file);
        }
    }

    private static void reopenAndVerify(WorldServer world) throws Exception {
        NBTTagCompound expected;
        try (InputStream file = Files.newInputStream(EXPECTED)) {
            expected = CompressedStreamTools.readCompressed(file);
        }
        require(!expected.getString("WriterJVM").isEmpty() && !jvm().equals(expected.getString("WriterJVM")),
                "The reader must run in a second JVM");
        require(world.getChunkProvider().loadChunk(WET.getX() >> 4, WET.getZ() >> 4) != null,
                "Could not load the saved basin chunk without regeneration");
        Entity entity = world.getEntityFromUuid(expected.getUniqueId("Bee"));
        require(entity instanceof EntityResourcefulBee, "No saved bee with the writer's UUID in the Anvil chunk");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        require(BEE_ID.equals(bee.definition().id()) && bee.hasNectar() && FLOWER.equals(bee.getFlowerPos()),
                "The loaded bee lost its definition, nectar or flower");
        require(bee.ticksExisted == 0, "Cold cursor comparison must precede the first entity tick");
        verifyWet(world, FULL_MASK);
        NBTTagCompound restored = activeCursor(bee);
        require(restored.equals(expected.getCompoundTag("Cursor")), "Cold cursor did not preserve Pos/Charge/Faces/Delay/Life: " + restored);
        evidence("read", "bee", bee.getUniqueID());
        evidence("read", "cursor", restored);
        evidence("read", "wet-faces", FULL_MASK);
        FMLLog.log.info("[sculk anvil] Restored bee {} and exact cursor {} from JVM {}", bee.getUniqueID(), restored,
                expected.getString("WriterJVM"));

        loadTickArea(world);
        step(world, bee);
        NBTTagCompound next = restored.copy();
        next.setInteger("Delay", 0);
        require(activeCursor(bee).equals(next), "First real AI tick did not consume the restored delay only");
        evidence("read", "cursor-delay-after-tick", next.getInteger("Delay"));
        verifyWet(world, FULL_MASK);

        // The probe removes only supports with ordinary neighbor notifications, not the vein or fluid.
        int remaining = FULL_MASK;
        for (EnumFacing face : SUPPORTS) {
            require(world.setBlockToAir(WET.offset(face)), "Could not remove support " + face);
            remaining &= ~BlockSculkVein.bit(face);
            if (remaining != 0) verifyWet(world, remaining);
        }
        verifyPlainSource(world);
        evidence("read", "restored-water-level", world.getBlockState(WET).getValue(BlockLiquid.LEVEL));
        FMLLog.log.info("[sculk anvil] Removed supports after restart; native vein restored level-0 water at {}", WET);
    }

    private static void loadTickArea(WorldServer world) {
        // Vanilla suppresses normal entity updates until the surrounding 32 blocks are loaded.
        for (int dx = -32; dx <= 32; dx += 16) {
            for (int dz = -32; dz <= 32; dz += 16) world.getChunkFromBlockCoords(WET.add(dx, 0, dz));
        }
    }

    private static void step(WorldServer world, EntityResourcefulBee bee) {
        holdHover(bee);
        int before = bee.ticksExisted;
        world.tick();
        // Use the regular WorldServer entity update for this bee; an empty server otherwise skips
        // all entity ticks after 300 ticks. No goal method or cursor is invoked by the probe.
        world.updateEntity(bee);
        require(bee.ticksExisted == before + 1, "WorldServer skipped the bee tick");
    }

    private static void holdHover(EntityResourcefulBee bee) {
        // Slightly above the water, still inside the goal's 1-block hover radius. No free-flight assertion.
        bee.setPosition(WET.getX() + 0.5, WET.getY() + 1.1, WET.getZ() + 0.5);
        bee.motionX = bee.motionY = bee.motionZ = 0;
    }

    private static NBTTagList cursors(EntityResourcefulBee bee) {
        return bee.writeToNBT(new NBTTagCompound()).getTagList(CURSORS, NBT.TAG_COMPOUND);
    }

    private static NBTTagCompound activeCursor(EntityResourcefulBee bee) {
        NBTTagList list = cursors(bee);
        require(list.tagCount() == 1, "Expected exactly one naturally queued cursor, got " + list);
        NBTTagCompound cursor = list.getCompoundTagAt(0);
        require(cursor.hasKey("Pos", NBT.TAG_LONG) && cursor.hasKey("Faces", NBT.TAG_INT)
                        && cursor.hasKey("Delay", NBT.TAG_INT) && cursor.hasKey("Life", NBT.TAG_INT)
                        && cursor.hasKey("Charge", NBT.TAG_INT) && cursor.getInteger("Charge") > 0
                        && cursor.getInteger("Charge") < bee.traits().sculkCharge, "Invalid active cursor " + cursor);
        return cursor;
    }

    private static void verifyWet(WorldServer world, int mask) {
        IBlockState state = world.getBlockState(WET);
        Block block = state.getBlock();
        ResourceLocation id = block.getRegistryName();
        require(block instanceof BlockSculkVein && id != null && "farmers_future_delight".equals(id.getResourceDomain())
                        && ForgeRegistries.BLOCKS.getValue(id) == block && BlockSculkVein.mask(state) == mask
                        && WaterloggedBlockApi.isWaterlogged(world, WET) && WaterloggedBlockApi.isWaterSource(world, WET),
                "Expected a registered wet vein, source water and face mask " + mask + ", got " + state);
    }

    private static void verifyPlainSource(WorldServer world) {
        IBlockState state = world.getBlockState(WET);
        require((state.getBlock() == Blocks.WATER || state.getBlock() == Blocks.FLOWING_WATER)
                        && state.getValue(BlockLiquid.LEVEL) == 0 && WaterloggedBlockApi.isWaterSource(world, WET),
                "Expected actual source water (liquid level 0), got " + state);
    }

    private static void checkRoom(WorldServer world, boolean empty) {
        int radius = 9;
        require(world.isAreaLoaded(WET, radius, false), "Catalyst exclusion volume not loaded");
        for (BlockPos pos : BlockPos.getAllInBoxMutable(WET.add(-radius, -radius, -radius), WET.add(radius, radius, radius))) {
            Block block = world.getBlockState(pos).getBlock();
            require(block != FFDBlocks.SCULK_CATALYST && (!empty || block == Blocks.AIR),
                    "Unexpected block in the smoke volume at " + pos + ": " + block);
        }
    }

    private static void requireSave(File worldDir) {
        File region = new File(worldDir, "region/r.0.0.mca");
        require(new File(worldDir, "level.dat").isFile() && region.isFile() && region.length() > 8192,
                "No level.dat and populated Anvil region in " + worldDir.getAbsolutePath());
    }

    private static String jvm() {
        RuntimeMXBean runtime = ManagementFactory.getRuntimeMXBean();
        return runtime.getName() + "@" + runtime.getStartTime();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
