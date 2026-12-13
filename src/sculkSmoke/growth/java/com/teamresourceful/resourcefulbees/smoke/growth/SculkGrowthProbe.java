package com.teamresourceful.resourcefulbees.smoke.growth;

import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.entity.BeeSculkSubstrateSmoke;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockRedSandstone;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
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
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.ISaveHandler;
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
import xy177.farmersfuturedelight.common.block.BlockSculkShrieker;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.tile.TileEntitySculkCatalyst;
import xy177.farmersfuturedelight.common.tile.TileEntitySculkSensor;
import xy177.farmersfuturedelight.common.tile.TileEntitySculkShrieker;
import xy177.farmersfuturedelight.common.vibration.SculkSpread;

import java.io.File;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/** Exercises real bee AI and the FFD level cursor against dry, controlled WorldServer fixtures. */
public final class SculkGrowthProbe {
    // Controls the ordinary bee stream. Only the trait reward draw gets an independent fixture seed.
    private static final long POLLINATION_SEED = 9963506L;

    private enum Reward {
        CONTINUING(3L, 6), MINIMUM(10L, 1);

        final long seed;
        final int expectedCharge;

        Reward(long seed, int expectedCharge) {
            this.seed = seed;
            this.expectedCharge = expectedCharge;
        }
    }
    // Seed 2 deliberately halves charge if the six-face substrate scan fails.
    private static final long SUBSTRATE_SEED = 2L;
    // Both seeds yield 0,0 on nextInt(10), then 3 or 0 on nextInt(11), respectively.
    private static final long SENSOR_SEED = 101L;
    private static final long SHRIEKER_SEED = 1220L;
    private static final BlockPos FIRST_FLOWER = new BlockPos(8, 96, 8);
    private static final ResourceLocation BEE_ID = new ResourceLocation("resourcefulbees", "sculk_smoke_bee");
    private static final ResourceLocation TRAIT_ID = new ResourceLocation("resourcefulbees", "sculk");
    private static final String CURSORS = "ResourcefulSculkCursors";
    private static final boolean RELEASE = Boolean.getBoolean("rb.sculkGrowth.release");

    private SculkGrowthProbe() {}

    public static void main(String[] args) {
        int code = 1;
        try {
            require(!Files.exists(Paths.get("eula.txt")), "This probe requires an unused run directory, without eula.txt");
            run();
            require(!Files.exists(Paths.get("eula.txt")), "Probe must not create eula.txt");
            Files.write(Paths.get("sculk-growth-result.txt"), "PASS\n".getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
            FMLLog.log.info("[sculk growth] PASS: 15 dry/wet pollination cases, substrate projection and native catalyst death/XP controls");
            code = 0;
        } catch (Throwable failure) {
            try {
                SculkGrowthEvidence.note("failure", "%s", failure);
            } catch (RuntimeException reportFailure) {
                failure.addSuppressed(reportFailure);
            }
            FMLLog.log.error("[sculk growth] failed", failure);
        }
        FMLCommonHandler.instance().exitJava(code, false);
    }

    private static void run() throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "sculk-growth-probe");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "sculk-growth-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Cannot start a normal server in the Sculk probe"); }
        };
        // Same dedicated-side setup as the Anvil probe: no normal DedicatedServer.init(), socket or EULA.
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "sculk-growth-server.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(),
                "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        server.setCanSpawnAnimals(true);
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        String ffdName = RELEASE ? "farmers-future-delight-9983436.jar" : "farmers-future-delight-9983436-dev.jar";
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && ffdName.equals(ffd.getSource().getName()), "Wrong FFD input");
        ModContainer rb = Loader.instance().getIndexedModList().get("resourcefulbees");
        require(rb != null && (!RELEASE || "resourcefulbees-port.jar".equals(rb.getSource().getName())), "Wrong RB input");
        SculkGrowthEvidence.note("phase", "fml-loaded:%s:%s", ffd.getVersion(), ffd.getSource().getName());
        require(fml.handleServerAboutToStart(server), "Forge rejected server setup");

        String name = "sculk-dry-growth-world";
        WorldSettings flat = new WorldSettings(POLLINATION_SEED, GameType.SURVIVAL, false, false, WorldType.FLAT);
        AnvilSaveHandler save = new AnvilSaveHandler(dir, name, false, server.getDataFixer());
        GrowthWorld world = new GrowthWorld(server, save, new WorldInfo(flat, name));
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected server start");
        fml.handleServerStarted();
        try {
            SculkGrowthEvidence.note("phase", "world-started");
            exercise(world);
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
    }

    private static void exercise(GrowthWorld world) {
        world.setSpawnPoint(FIRST_FLOWER);
        world.setWorldTime(1000);
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");

        IBlockState andesite = Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE);
        IBlockState polished = andesite.withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE_SMOOTH);
        // Separate sites outside one another's flower-search and growth-inhibition radii.
        world.removeEntity(pollinateAndCheckSubstrate(world, "polished-control", FIRST_FLOWER, polished, false));
        checkGrowth(world, "sensor-near", FIRST_FLOWER.east(32), andesite, 3, SENSOR_SEED, Blocks.AIR);
        checkGrowth(world, "sensor-edge", FIRST_FLOWER.east(64), andesite, 4, SENSOR_SEED, FFDBlocks.SCULK_SENSOR);
        checkGrowth(world, "shrieker-edge", FIRST_FLOWER.east(96), andesite, 4, SHRIEKER_SEED, FFDBlocks.SCULK_SHRIEKER);
        int distance = 128;
        for (BlockSandStone.EnumType type : BlockSandStone.EnumType.values()) {
            IBlockState state = Blocks.SANDSTONE.getDefaultState().withProperty(BlockSandStone.TYPE, type);
            world.removeEntity(pollinateAndCheckSubstrate(world, "sandstone-" + type, FIRST_FLOWER.east(distance), state,
                    type == BlockSandStone.EnumType.DEFAULT));
            distance += 32;
        }
        for (BlockRedSandstone.EnumType type : BlockRedSandstone.EnumType.values()) {
            IBlockState state = Blocks.RED_SANDSTONE.getDefaultState().withProperty(BlockRedSandstone.TYPE, type);
            world.removeEntity(pollinateAndCheckSubstrate(world, "red-sandstone-" + type, FIRST_FLOWER.east(distance), state,
                    type == BlockRedSandstone.EnumType.DEFAULT));
            distance += 32;
        }
        checkNativeSandstoneControl(world, FIRST_FLOWER.south(48));
        BeeSculkSubstrateSmoke.verify(world, FIRST_FLOWER.south(80));

        // Keep the catalyst outside the existing six-block dry-room assertions but within eight blocks
        // of the fresh cursor and the hovering bee. Pollination must not go through the death listener.
        BlockPos coexistFlower = FIRST_FLOWER.south(112);
        BlockPos catalystPos = coexistFlower.up().west(7);
        TileEntitySculkCatalyst catalyst = SculkCatalystSmoke.place(world, catalystPos);
        world.removeEntity(pollinateAndCheckSubstrate(world, "with-idle-catalyst", coexistFlower, andesite, true,
                Reward.CONTINUING, () -> SculkCatalystSmoke.requireIdle(world, catalystPos, catalyst)));
        SculkGrowthEvidence.note("catalyst", "pollination-only: bee converted andesite; nearby native catalyst stayed idle");
        world.removeEntity(pollinateAndCheckSubstrate(world, "minimum-charge-control", FIRST_FLOWER.south(240),
                andesite, true, Reward.MINIMUM, () -> {}));
        IBlockState source = Blocks.WATER.getDefaultState();
        IBlockState flow = Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 3);
        BlockPos wetFlower = FIRST_FLOWER.south(304);
        SculkVibrationSmoke.verify(world, wetFlower.up(2).east(), () ->
                checkGrowth(world, "wet-sensor", wetFlower, andesite, 4, SENSOR_SEED, FFDBlocks.SCULK_SENSOR, source));
        checkGrowth(world, "wet-shrieker", FIRST_FLOWER.south(336), andesite, 4, SHRIEKER_SEED, FFDBlocks.SCULK_SHRIEKER, source);
        checkGrowth(world, "flowing-control", FIRST_FLOWER.south(368), andesite, 4, SENSOR_SEED, Blocks.AIR, flow);
        SculkGrowthEvidence.note("phase", "wet-growth-complete");
        SculkGrowthEvidence.note("phase", "native-catalyst-started");
        SculkCatalystSmoke.verify(world, FIRST_FLOWER.south(144));
    }

    private static void checkNativeSandstoneControl(GrowthWorld world, BlockPos start) {
        world.getChunkFromBlockCoords(start);
        IBlockState chiseled = Blocks.SANDSTONE.getDefaultState().withProperty(BlockSandStone.TYPE, BlockSandStone.EnumType.CHISELED);
        require(world.setBlockState(start.down(), Blocks.OBSIDIAN.getDefaultState(), 3)
                        && world.setBlockState(start.east(), chiseled, 3), "Could not build native sandstone control");
        SculkSpread.Cursor cursor = new SculkSpread.Cursor(start, 6);
        world.rand.setSeed(SUBSTRATE_SEED);
        cursor.update(world, start);
        expectNative(world, start.east(), FFDBlocks.SCULK, "sculk");
        require(cursor.charge == 5, "Native FFD control did not spend one charge");
        SculkGrowthEvidence.note("substrate", "Native FFD still replaces chiseled sandstone (6 -> 5 charge)");
    }

    private static EntityResourcefulBee pollinateAndCheckSubstrate(GrowthWorld world, String label, BlockPos flower,
                                                                  IBlockState stone, boolean converts) {
        return pollinateAndCheckSubstrate(world, label, flower, stone, converts, Reward.CONTINUING, () -> {});
    }

    private static EntityResourcefulBee pollinateAndCheckSubstrate(GrowthWorld world, String label, BlockPos flower,
                                                                  IBlockState stone, boolean converts, Reward reward,
                                                                  Runnable afterTick) {
        BlockPos start = flower.up();
        BlockPos target = start.east();
        IBlockState obsidian = Blocks.OBSIDIAN.getDefaultState();
        IBlockState air = Blocks.AIR.getDefaultState();
        for (int dx = -32; dx <= 32; dx += 16) {
            for (int dz = -32; dz <= 32; dz += 16) world.getChunkFromBlockCoords(start.add(dx, 0, dz));
        }
        inspectRoom(world, start, true, null, null);
        require(world.setBlockState(flower, obsidian) && world.setBlockState(target, stone), label + ": fixture blocks not set");
        Entity entity = EntityList.createEntityByIDFromName(BEE_ID, world);
        require(entity instanceof EntityResourcefulBee, "Missing registered fixture bee " + BEE_ID);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        require(BEE_ID.equals(bee.definition().id()) && bee.traits().abilities.contains(TRAIT_ID) && bee.traits().sculkCharge == 10
                        && bee.isFlower(flower) && !bee.hasNectar() && cursors(bee).tagCount() == 0,
                "Wrong fixture or preexisting nectar/cursor");
        bee.enablePersistence();
        bee.setNoGravity(true);
        hold(bee, start, 1.1);
        require(world.spawnEntity(bee), label + ": bee did not spawn");
        SculkChargeRandom random = new SculkChargeRandom(POLLINATION_SEED, reward.seed, bee::hasNectar);
        ReflectionHelper.setPrivateValue(Entity.class, bee, random, "rand", "field_70146_Z");
        require(bee.getRNG() == random, label + ": fixture did not install the bee RNG");
        world.observeFirstVein(bee, start);

        boolean sawPollinating = false;
        for (int i = 0; i < 1220 && !bee.hasNectar(); i++) {
            // Vanilla ticks the pollination goal before the bee's spread callback in the same entity tick.
            step(world, bee, start, 1.1, SUBSTRATE_SEED);
            afterTick.run();
            if (bee.isPollinating()) {
                require(flower.equals(bee.getFlowerPos()), label + ": pollinated the wrong flower");
                sawPollinating = true;
            }
            if (!bee.hasNectar()) {
                expectState(world, start, air);
                expectState(world, target, stone);
                expectState(world, target.up(), air);
                require(cursors(bee).tagCount() == 0, label + ": charge before nectar");
            }
        }
        require(sawPollinating && bee.hasNectar() && !bee.isPollinating() && flower.equals(bee.getFlowerPos()),
                label + ": production pollination did not complete");
        NBTTagCompound earned = world.finishObservation();
        require(earned != null, label + ": no fresh cursor observed at the first native vein placement: "
                + world.getBlockState(start) + ", " + cursors(bee));
        int charge = earned.getInteger("Charge");
        SculkGrowthEvidence.note("growth", "%s: pollination tick %s, flower %s, bee seed %s, reward seed %s, "
                        + "uncontrolled charge %s, controlled charge %s, earned %s",
                label, bee.ticksExisted, flower, POLLINATION_SEED, reward.seed, random.uncontrolledCharge(),
                random.controlledCharge(), earned);
        require(random.draws() == 1 && charge == random.controlledCharge() && charge == reward.expectedCharge
                        && earned.getInteger("Faces") == -1 && earned.getInteger("Life") == 1,
                label + ": wrong fresh cursor for the one real trait draw: " + earned);
        if (reward == Reward.CONTINUING) {
            require(charge > 1, label + ": expected enough charge to inspect its first spend");
        }

        expectState(world, flower, obsidian);
        expectState(world, target.up(), air);
        if (converts) {
            expectNative(world, target, FFDBlocks.SCULK, "sculk");
            expectState(world, target, FFDBlocks.SCULK.getDefaultState());
            if (reward == Reward.MINIMUM) {
                require(cursors(bee).tagCount() == 0, label + ": charge 1 did not exhaust on the first conversion");
                SculkGrowthEvidence.note("growth", "%s: converted %s at %s, spent the only charge and left no growth",
                        label, stone, target);
            } else {
                NBTTagCompound onSculk = cursorAt(bee, target, 1);
                require(onSculk.getInteger("Charge") == charge - 1, label + ": did not spend 1 conversion charge: " + onSculk);
                SculkGrowthEvidence.note("growth", "%s: %s -> %s at %s, world seed %s, cursor now %s",
                        label, stone, world.getBlockState(target), target, SUBSTRATE_SEED, onSculk);
            }
            inspectRoom(world, start, false, target, null);
        } else {
            expectState(world, target, stone);
            int mask = BlockSculkVein.bit(EnumFacing.DOWN) | BlockSculkVein.bit(EnumFacing.EAST);
            IBlockState vein = world.getBlockState(start);
            NBTTagCompound after = cursorAt(bee, start, 1);
            require(vein.getBlock() instanceof BlockSculkVein && BlockSculkVein.mask(vein) == mask
                            && after.getInteger("Faces") == mask && after.getInteger("Charge") == charge / 2,
                    label + ": FFD did not visit both supports and take the failed-conversion decay path: " + vein + ", " + after);
            inspectRoom(world, start, false, null, null);
            SculkGrowthEvidence.note("growth", "%s: attached to both supports (mask %s), kept %s and %s with world seed %s, cursor now %s",
                    label, mask, stone, obsidian, SUBSTRATE_SEED, after);
            for (int i = 0; i < 8 && cursors(bee).tagCount() > 0; i++) {
                step(world, bee, start, 1.1, SUBSTRATE_SEED);
                // Veins may spread over the protected stone; the solid support must stay unchanged.
                expectState(world, flower, obsidian);
                expectState(world, target, stone);
            }
            require(cursors(bee).tagCount() == 0, label + ": expected the negative-control cursor to exhaust its charge");
            inspectRoom(world, start, false, null, null);
            SculkGrowthEvidence.note("growth", "%s: spent cursor by tick %s; no converted substrate or growth", label, bee.ticksExisted);
        }
        return bee;
    }

    private static void checkGrowth(GrowthWorld world, String label, BlockPos flower, IBlockState stone,
                                    int distance, long seed, Block expected) {
        checkGrowth(world, label, flower, stone, distance, seed, expected, Blocks.AIR.getDefaultState());
    }

    private static void checkGrowth(GrowthWorld world, String label, BlockPos flower, IBlockState stone,
                                    int distance, long seed, Block expected, IBlockState fill) {
        EntityResourcefulBee bee = pollinateAndCheckSubstrate(world, label, flower, stone, true);
        BlockPos sculk = flower.up().east();
        BlockPos above = sculk.up();
        BlockPos origin = sculk.east(distance);
        int charge = cursorAt(bee, sculk, 1).getInteger("Charge");
        require(charge > 1, label + ": need enough charge to observe near-control decay");
        step(world, bee, origin, 0.5, seed); // Only consume the normal one-tick cursor delay.
        require(cursorAt(bee, sculk, 0).getInteger("Charge") == charge, label + ": charge changed on the delay tick");
        expectState(world, above, Blocks.AIR.getDefaultState());
        boolean wet = fill.getBlock() == Blocks.WATER;
        if (fill.getBlock() != Blocks.AIR) {
            // This state is tested on the very next tick, before water flows. Solid side walls
            // would turn the cell into a legal vein attachment before the growth branch runs.
            require(world.setBlockState(above, fill, 3) && WaterloggedBlockApi.isWaterSource(world, above) == wet,
                    label + ": wrong fluid before growth");
        }
        require(new BlockPos(bee).distanceSq(sculk) == (double) distance * distance, label + ": wrong growth distance");
        step(world, bee, origin, 0.5, seed);
        expectState(world, sculk, FFDBlocks.SCULK.getDefaultState());
        TileEntity tile = world.getTileEntity(above);
        if (expected == Blocks.AIR) {
            expectState(world, above, fill);
            NBTTagList after = cursors(bee);
            // Seed 101 reaches the one-charge decay roll when the origin is too near or the fluid is flowing.
            require(tile == null && after.tagCount() == 1 && after.getCompoundTagAt(0).getInteger("Charge") == charge - 1,
                    label + ": expected an actual no-growth update at distance " + distance + ", got " + after);
        } else {
            boolean shrieker = expected == FFDBlocks.SCULK_SHRIEKER;
            expectNative(world, above, expected, shrieker ? "sculk_shrieker" : "sculk_sensor");
            require(tile != null && tile.getClass() == (shrieker ? TileEntitySculkShrieker.class : TileEntitySculkSensor.class),
                    label + ": missing native growth tile entity: " + tile);
            require(WaterloggedBlockApi.isWaterlogged(world, above) == wet
                            && WaterloggedBlockApi.isWaterSource(world, above) == wet,
                    label + ": native growth did not retain the expected fluid state");
            require(!shrieker || !world.getBlockState(above).getValue(BlockSculkShrieker.CAN_SUMMON),
                    label + ": level-grown shrieker can summon");
            require(cursors(bee).tagCount() == 0, label + ": growth did not exhaust the earned charge");
        }
        inspectRoom(world, flower.up(), false, sculk, expected == Blocks.AIR ? null : above);
        SculkGrowthEvidence.note("growth", "%s: origin %s, sculk %s, distance %s, world seed %s, at %s %s -> %s, tile %s, charge %s -> %s",
                label, origin, sculk, distance, seed, above, fill, world.getBlockState(above),
                tile == null ? "none" : tile.getClass().getSimpleName(), charge, cursors(bee));
        world.removeEntity(bee);
    }

    private static void inspectRoom(WorldServer world, BlockPos center, boolean empty, BlockPos sculk, BlockPos growth) {
        int radius = 6;
        require(world.isAreaLoaded(center, radius, false), "Sculk fixture volume not loaded: " + center);
        for (BlockPos pos : BlockPos.getAllInBoxMutable(center.add(-radius, -radius, -radius), center.add(radius, radius, radius))) {
            Block block = world.getBlockState(pos).getBlock();
            boolean unexpected = empty ? block != Blocks.AIR : block == FFDBlocks.SCULK_CATALYST
                    || block == FFDBlocks.CALIBRATED_SCULK_SENSOR
                    || (block == FFDBlocks.SCULK && !pos.equals(sculk))
                    || ((block == FFDBlocks.SCULK_SENSOR || block == FFDBlocks.SCULK_SHRIEKER) && !pos.equals(growth));
            if (unexpected) throw new AssertionError("Unexpected block in fixture at " + pos + ": " + block);
        }
    }

    private static NBTTagList cursors(EntityResourcefulBee bee) {
        return bee.writeToNBT(new NBTTagCompound()).getTagList(CURSORS, NBT.TAG_COMPOUND);
    }

    private static NBTTagCompound cursorAt(EntityResourcefulBee bee, BlockPos pos, int delay) {
        NBTTagList list = cursors(bee);
        require(list.tagCount() == 1, "Expected one earned cursor at " + pos + ", got " + list);
        NBTTagCompound cursor = list.getCompoundTagAt(0);
        for (String field : new String[] {"Charge", "Faces", "Delay", "Life"}) {
            require(cursor.hasKey(field, NBT.TAG_INT), "Missing " + field + ": " + cursor);
        }
        int charge = cursor.getInteger("Charge");
        require(cursor.hasKey("Pos", NBT.TAG_LONG) && cursor.getLong("Pos") == pos.toLong()
                        && cursor.getInteger("Delay") == delay && charge > 0 && charge < bee.traits().sculkCharge,
                "Wrong cursor at " + pos + " with delay " + delay + ": " + cursor);
        return cursor;
    }

    private static void step(WorldServer world, EntityResourcefulBee bee, BlockPos pos, double yOffset, long worldSeed) {
        world.tick();
        hold(bee, pos, yOffset);
        BlockPos origin = new BlockPos(bee);
        // Block/chunk ticking has already run, so it cannot consume the measured spread RNG rolls.
        world.rand.setSeed(worldSeed);
        int before = bee.ticksExisted;
        world.updateEntity(bee); // Empty servers otherwise idle entity ticking after 300 world ticks.
        require(bee.isEntityAlive() && !bee.isInWater() && bee.ticksExisted == before + 1 && origin.equals(new BlockPos(bee)),
                "Lost dry bee or controlled origin " + origin + " on entity tick " + bee.ticksExisted);
    }

    private static void hold(EntityResourcefulBee bee, BlockPos pos, double yOffset) {
        bee.setPosition(pos.getX() + 0.5, pos.getY() + yOffset, pos.getZ() + 0.5);
        bee.motionX = bee.motionY = bee.motionZ = 0;
    }

    private static void expectState(WorldServer world, BlockPos pos, IBlockState expected) {
        IBlockState actual = world.getBlockState(pos);
        require(actual.equals(expected), "At " + pos + " expected " + expected + ", got " + actual);
    }

    private static void expectNative(WorldServer world, BlockPos pos, Block expected, String path) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", path);
        Block actual = world.getBlockState(pos).getBlock();
        require(actual == expected && id.equals(actual.getRegistryName()) && ForgeRegistries.BLOCKS.getValue(id) == actual,
                "At " + pos + " expected registered " + id + ", got " + actual);
    }

    /** Read the cursor at the first successful vein placement; never change a world write. */
    private static final class GrowthWorld extends WorldServer {
        private EntityResourcefulBee observedBee;
        private BlockPos observedPos;
        private NBTTagCompound earned;

        GrowthWorld(DedicatedServer server, ISaveHandler save, WorldInfo info) {
            super(server, save, info, 0, new Profiler());
        }

        void observeFirstVein(EntityResourcefulBee bee, BlockPos pos) {
            observedBee = bee;
            observedPos = pos;
            earned = null;
        }

        NBTTagCompound finishObservation() {
            observedBee = null;
            return earned;
        }

        @Override
        public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            boolean changed = super.setBlockState(pos, state, flags);
            if (changed && observedBee != null && earned == null && pos.equals(observedPos)
                    && state.getBlock() instanceof BlockSculkVein) {
                require(observedBee.hasNectar() && !observedBee.isPollinating(), "Vein appeared before pollination finished");
                earned = cursorAt(observedBee, pos, 0); // Before returning to the bee cursor's charge spending code.
            }
            return changed;
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
