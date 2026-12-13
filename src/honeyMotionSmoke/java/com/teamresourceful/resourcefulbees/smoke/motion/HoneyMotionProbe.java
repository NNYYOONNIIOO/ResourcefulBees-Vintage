package com.teamresourceful.resourcefulbees.smoke.motion;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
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
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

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
import java.util.UUID;

/** Actual registered fluids and WorldServer entity steps under Forge/FFD's transformers. */
public final class HoneyMotionProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final Path RESULT = Paths.get("honey-motion-result.txt");
    private static final double START_FALL = 12;
    private static final double DROP = 8.25;
    private static final Vec3d MOVING = new Vec3d(0.02, -0.125, -0.015);
    private static final double FLOW_Y = 4F / 9F - .25;
    private static final double SOURCE_TOP = 8F / 9F;

    private final DedicatedServer server;
    private final WorldServer world;
    private final boolean parity;
    private final BlockPos bench = new BlockPos(3, 64, 3);

    private HoneyMotionProbe(DedicatedServer server, WorldServer world, boolean parity) {
        this.server = server;
        this.world = world;
        this.parity = parity;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread thread = new Thread(SidedThreadGroups.SERVER, HoneyMotionProbe::run, "Honey motion fixture");
        thread.start();
        thread.join();
    }

    private static void run() {
        int exit = 1;
        try {
            requireNoDedicatedBoot();
            String mode = System.getProperty("rb.motion.expected", "");
            require("baseline".equals(mode) || "parity".equals(mode), "Expected baseline or parity");
            String launch = new String(Files.readAllBytes(Paths.get(".rb-honey-motion-probe")), StandardCharsets.UTF_8).trim();
            require("dev".equals(launch) || "release".equals(launch), "Use the isolated probe launcher");
            String speedMode = System.getProperty("rb.speed.expected");
            require(speedMode == null || ("parity".equals(mode)
                    && ("baseline".equals(speedMode) || "parity".equals(speedMode))), "Invalid speed matrix mode");
            String layerMode = System.getProperty("rb.item.flow.layer");
            String contactMode = System.getProperty("rb.item.contact");
            if (contactMode != null) {
                require(("legacy".equals(contactMode) || "parity".equals(contactMode)) && "release".equals(launch)
                                && "parity".equals(mode) && layerMode == null && speedMode == null
                                && System.getProperty("rb.item.expected") == null,
                        "The item contact cases need the release runner without the other matrices");
            } else if (layerMode == null) {
                Files.createFile(RESULT);
            } else {
                require("baseline".equals(layerMode) || "parity".equals(layerMode), "Use baseline or parity for rb.item.flow.layer");
                require("parity".equals(mode) && speedMode == null && System.getProperty("rb.item.expected") == null,
                        "The item layer probe requires rb.motion.expected=parity without the item or speed matrix options");
            }
            runWorld(mode, launch, speedMode, layerMode, contactMode);
            requireNoDedicatedBoot();
            if (contactMode == null && layerMode == null && runFullMatrix(speedMode)) {
                record("PASS RB112 HONEY MOTION %s: 36 impulse samples; 6 natural drops; 3 item samples", mode);
            }
            exit = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[honey motion] FAIL", failure);
        }
        FML.exitJava(exit, false);
    }

    private static boolean runFullMatrix(String speedMode) {
        return speedMode == null || System.getProperty("rb.item.expected") != null;
    }

    private static void runWorld(String mode, String launch, String speedMode, String layerMode,
                                 String contactMode) throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "honey-motion");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth, auth.createMinecraftSessionService(),
                auth.createProfileRepository(), new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Never run the normal server startup"); }
        };
        setOnlyField(DedicatedServer.class, server, PropertyManager.class, new PropertyManager(new File(dir, "probe-only.properties")));
        setOnlyField(MinecraftServer.class, server, Thread.class, Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        server.setCanSpawnAnimals(true); // WorldServer removes all EntityAnimal instances if init did not set this.
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        String name = "dev".equals(launch) ? "farmers-future-delight-9983436-dev.jar" : "farmers-future-delight-9983436.jar";
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && name.equals(ffd.getSource().getName()), "Wrong FFD input");
        ModContainer forge = Loader.instance().getIndexedModList().get("forge");
        require(forge != null && "14.23.5.2859".equals(forge.getVersion()), "Wrong Forge input");
        if (contactMode != null) {
            FMLLog.log.info("[honey item contact] expected={} forge={} ffd={}", contactMode, forge.getVersion(), ffd.getVersion());
        } else if (layerMode == null) {
            record("fixture launch=%s expected=%s forge=%s ffd=%s source=%s", launch, mode, forge.getVersion(), ffd.getVersion(), ffd.getSource().getCanonicalPath());
        } else {
            FMLLog.log.info("[honey item flow layer] launch={} expected={} forge={} ffd={} source={}",
                    launch, layerMode, forge.getVersion(), ffd.getVersion(), ffd.getSource().getCanonicalPath());
        }
        require(FML.handleServerAboutToStart(server), "Forge rejected world setup");
        WorldSettings flat = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        String worldName = "probe-honey-motion-world";
        WorldServer world = new WorldServer(server, new AnvilSaveHandler(dir, worldName, false, server.getDataFixer()),
                new WorldInfo(flat, worldName), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            HoneyMotionProbe fixture = new HoneyMotionProbe(server, world, "parity".equals(mode));
            if (contactMode != null) {
                HoneyContactProbe.run(world, (BlockHoneyLiquid) honey("honey", true).block, fixture::set);
            } else if (layerMode != null) {
                HoneyItemFlowLayerProbe.run(world, layerMode, fixture::set);
            } else {
                if (runFullMatrix(speedMode)) fixture.exercise();
                if (speedMode != null) HoneyHorizontalProbe.run(server, world, speedMode, fixture::set);
            }
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private void exercise() throws IOException {
        world.setSpawnPoint(new BlockPos(8, 72, 8)); // Keep the playerless world's fixture chunks resident.
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) world.getChunkProvider().provideChunk(x, z);
        List<Medium> all = Arrays.asList(honey("honey", true), honey("rainbow_honey", true),
                honey("motion_push_probe_honey", true), honey("motion_no_push_probe_honey", false),
                new Medium("water", Blocks.WATER, true), new Medium("air", Blocks.AIR, false));
        for (Medium m : all) {
            double y = m.block == Blocks.AIR ? .10 : FLOW_Y;
            channel(m, false, false);
            sample(m, "still_pig", pig(), Query.MOVEMENT, .35, MOVING, 0, true, false);
            channel(m, true, false);
            sample(m, "stream_pig", pig(), Query.MOVEMENT, y, MOVING, wanted(m, false, .25, false), true, true);
            sample(m, "stream_player", player(false), Query.MOVEMENT, y, MOVING, wanted(m, true, .25, false), true, true);
            sample(m, "world_player", player(false), Query.BODY, y, MOVING, wanted(m, true, .25, false), true, true);
        }
        Medium honey = all.get(0), water = all.get(4);
        channel(honey, true, false);
        sample(honey, "stream_player_at_rest", player(false), Query.MOVEMENT, FLOW_Y, Vec3d.ZERO,
                wanted(honey, true, .25, true), true, true);
        sample(honey, "stream_player_both_axes_below_rest_limit", player(false), Query.MOVEMENT, FLOW_Y,
                new Vec3d(.0029, -.125, -.0029), wanted(honey, true, .25, true), true, true);
        sample(honey, "stream_player_one_axis_at_rest_limit", player(false), Query.MOVEMENT, FLOW_Y,
                new Vec3d(.003, -.125, 0), wanted(honey, true, .25, false), true, true);
        sample(honey, "stream_flying_player", player(true), Query.MOVEMENT, FLOW_Y, MOVING, 0, true, true);
        sample(honey, "non_movement_over_water_player", player(false), Query.OVER_WATER, FLOW_Y, MOVING,
                parity ? 0 : .014, true, true);
        near("neighbor flow in two-cell sample", ((BlockHoneyLiquid) honey.block).getFlowVector(world, bench.east()).x, 1);
        sample(honey, "same_type_two_flow_cells_player", player(false), Query.BODY, FLOW_Y, MOVING,
                wanted(honey, true, .25, false), true, true, 1.0);
        channel(honey, true, true);
        sample(honey, "source_deep_player", player(false), Query.MOVEMENT, SOURCE_TOP - .5, MOVING,
                wanted(honey, true, .5, false), true, true);
        sample(honey, "source_skin_player", player(false), Query.MOVEMENT, SOURCE_TOP - .10, MOVING,
                parity ? wanted(honey, true, .10, false) : 0, false, true);
        // Forge getFilledPercentage is 1.0 for a source; the current surface is 8/9.
        sample(honey, "source_above_current_surface_player", player(false), Query.BODY, SOURCE_TOP + .05, MOVING,
                parity ? 0 : .014, true, true);
        Medium dryPush = honey("motion_no_swim_probe_honey", true);
        channel(dryPush, true, false);
        sample(dryPush, "push_without_forge_swim_contact", player(false), Query.MOVEMENT, FLOW_Y, MOVING,
                parity ? wanted(dryPush, true, .25, false) : 0, false, true);
        checkUnloadedQuery();
        channel(water, true, true);
        IBlockState stair = Blocks.OAK_STAIRS.getDefaultState();
        set(bench, stair);
        require(WaterloggedBlockApi.setContainedFluid(world, bench, stair, FluidRegistry.WATER, BlockFlags.NO_OBSERVERS), "Could not waterlog stairs");
        require(WaterloggedBlockApi.getContainedFluid(world, bench) == FluidRegistry.WATER, "No actual FFD waterlogged state");
        sample(water, "ffd_waterlogged_player", player(false), Query.MOVEMENT, FLOW_Y, MOVING, .014, true, true);
        require(WaterloggedBlockApi.restoreFluid(world, bench, world.getBlockState(bench), BlockFlags.NO_OBSERVERS), "Could not clear fixture waterlogging");

        List<Drop> drops = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            Medium m = all.get(i);
            BlockPos at = new BlockPos(3 + 5 * (i % 3), 72, 3 + 7 * (i / 3));
            pool(m, at);
            EntityPig pig = pig();
            pig.enablePersistence();
            place(pig, at, DROP);
            require(world.spawnEntity(pig), "could not spawn pig for " + m.name);
            drops.add(new Drop(m, pig, at));
        }
        for (int tick = 1; tick <= 55; tick++) {
            FML.onPreWorldTick(world);
            world.tick();
            world.updateEntities();
            FML.onPostWorldTick(world);
            for (Drop drop : drops) {
                require(drop.pig.ticksExisted == tick, "Missed WorldServer tick " + tick + " for " + drop.m.name
                        + "; ticks=" + drop.pig.ticksExisted + "; loaded=" + world.isBlockLoaded(drop.at)
                        + "; inChunk=" + drop.pig.addedToChunk + "; dead=" + drop.pig.isDead + "; updateBlocked=" + drop.pig.updateBlocked);
                drop.observe(tick);
            }
        }
        for (Drop drop : drops) drop.finish();
        boolean itemParity = "parity".equals(HoneyItemProbe.mode(true));
        for (Medium m : Arrays.asList(honey, water, all.get(5))) {
            channel(m, false, false);
            EntityItem item = new EntityItem(world, bench.getX() + .5, bench.getY() + .15, bench.getZ() + .5, new ItemStack(Items.STICK));
            motion(item, Vec3d.ZERO);
            item.fallDistance = (float) START_FALL;
            boolean wet = item.handleWaterMovement();
            require(wet == (m.block != Blocks.AIR), "wrong contact for item in " + m.name);
            double contactFall = item.fallDistance;
            require(contactFall == START_FALL, "EntityItem override unexpectedly reset fall distance");
            item.onUpdate();
            record("item=%s wet=%s contactFall=%.6f afterTickVy=%.6f afterTickY=%.6f", m.name, wet, contactFall, item.motionY, item.posY - bench.getY());
            near(m.name + " Forge item vertical velocity", item.motionY, m.block == Blocks.WATER || (itemParity && m.honey()) ? .000490 : -.039200);
        }
        if (System.getProperty("rb.item.expected") != null) {
            require(parity, "Run the item matrix against the 62c2174 current or later");
            new HoneyItemProbe(world, bench, itemParity).exercise();
        }
    }

    private double wanted(Medium m, boolean player, double depth, boolean atRest) {
        if (!m.push) return 0;
        if (!m.honey() || !parity) return 0.014;
        if (!player) return 0.0115;
        double impulse = (depth < .4 ? depth : 1) * .0115;
        return atRest ? Math.max(.0045, impulse) : impulse;
    }

    private enum Query { MOVEMENT, BODY, OVER_WATER }

    private void sample(Medium m, String name, Entity entity, Query query, double y, Vec3d old,
                        double want, boolean wetIfFluid, boolean stream) throws IOException {
        sample(m, name, entity, query, y, old, want, wetIfFluid, stream, .5);
    }

    private void sample(Medium m, String name, Entity entity, Query query, double y, Vec3d old,
                        double want, boolean wetIfFluid, boolean stream, double localX) throws IOException {
        entity.setPosition(bench.getX() + localX, bench.getY() + y, bench.getZ() + .5);
        motion(entity, old);
        entity.fallDistance = (float) START_FALL;
        IBlockState actual = world.getBlockState(bench);
        Vec3d flow = actual.getBlock() instanceof BlockHoneyLiquid ? ((BlockHoneyLiquid) actual.getBlock()).getFlowVector(world, bench)
                : name.equals("ffd_waterlogged_player") ? WaterloggedBlockApi.modifyAcceleration(world, bench, entity, Vec3d.ZERO)
                : actual.getBlock().modifyAcceleration(world, bench, entity, Vec3d.ZERO);
        double rawX = stream && m.block != Blocks.AIR ? 1 : 0;
        near(m.name + "/" + name + " flowX", flow.normalize().x, rawX);
        near(m.name + "/" + name + " flowY", flow.y, 0);
        near(m.name + "/" + name + " flowZ", flow.z, 0);
        boolean wet = query == Query.BODY ? world.handleMaterialAcceleration(entity.getEntityBoundingBox().shrink(.001), Material.WATER, entity)
                : query == Query.OVER_WATER ? entity.isOverWater() : entity.handleWaterMovement();
        double impulseX = entity.motionX - old.x;
        record("impulse=%s medium=%s relativeY=%.6f rawX=%.6f deltaX=%.6f deltaY=%.6f deltaZ=%.6f wet=%s fall=%.6f",
                name, m.name, y, flow.x, impulseX, entity.motionY - old.y, entity.motionZ - old.z, wet, entity.fallDistance);
        require(wet == (wetIfFluid && m.block != Blocks.AIR), "wrong wet contact for " + name + "/" + m.name);
        near(m.name + "/" + name + " Δvx", impulseX, want);
        near(m.name + "/" + name + " Δvy", entity.motionY - old.y, 0);
        near(m.name + "/" + name + " Δvz", entity.motionZ - old.z, 0);
        near(m.name + "/" + name + " fall", entity.fallDistance, query == Query.MOVEMENT && wet ? 0 : START_FALL);
    }

    private void checkUnloadedQuery() throws IOException {
        BlockPos absent = new BlockPos(8195, 64, 8195);
        EntityPlayerMP entity = player(false);
        place(entity, absent, .25);
        motion(entity, MOVING);
        entity.fallDistance = (float) START_FALL;
        require(!world.isBlockLoaded(absent), "Fixture chunk was already loaded");
        boolean wet = world.handleMaterialAcceleration(entity.getEntityBoundingBox(), Material.WATER, entity);
        require(!wet && !world.isBlockLoaded(absent), "Unloaded query changed contact or loaded a chunk");
        near("unloaded Δvx", entity.motionX - MOVING.x, 0);
        near("unloaded Δvy", entity.motionY - MOVING.y, 0);
        near("unloaded Δvz", entity.motionZ - MOVING.z, 0);
        near("unloaded fall", entity.fallDistance, START_FALL);
        record("impulse=unloaded_world_player medium=unloaded relativeY=0.250000 rawX=0.000000 deltaX=0.000000 deltaY=0.000000 deltaZ=0.000000 wet=false fall=12.000000");
    }

    private void channel(Medium m, boolean stream, boolean centerSource) {
        for (int x = -2; x <= 2; x++) {
            set(bench.add(x, -1, 0), Blocks.STONE.getDefaultState());
            set(bench.add(x, 0, 1), Blocks.STONE.getDefaultState());
            set(bench.add(x, 0, -1), Blocks.STONE.getDefaultState());
        }
        set(bench.up(), Blocks.AIR.getDefaultState());
        set(bench.west(2), Blocks.STONE.getDefaultState());
        set(bench.east(2), Blocks.STONE.getDefaultState());
        set(bench.west(), stream ? m.state(0) : Blocks.AIR.getDefaultState());
        set(bench, m.state(stream && !centerSource ? 4 : 0));
        set(bench.east(), stream ? m.state(6) : Blocks.AIR.getDefaultState());
    }

    private void pool(Medium m, BlockPos at) {
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            BlockPos cell = at.add(x, 0, z);
            set(cell.down(), Blocks.STONE.getDefaultState());
            if (x != 0 || z != 0) set(cell, Blocks.STONE.getDefaultState());
        }
        set(at, m.state(0));
    }

    private void set(BlockPos at, IBlockState state) {
        if (world.getBlockState(at) == state) return;
        require(!world.captureBlockSnapshots && world.capturedBlockSnapshots.isEmpty(), "Unexpected capture scope");
        world.captureBlockSnapshots = true; // Stage exact gradients; no scheduled spreading of the fixture channels.
        try {
            require(world.setBlockState(at, state, BlockFlags.NO_OBSERVERS), "Cannot stage " + at + " as " + state);
        } finally {
            world.captureBlockSnapshots = false;
            world.capturedBlockSnapshots.clear();
        }
        require(world.getBlockState(at) == state, "wrong staged fluid or block at " + at);
    }

    private EntityPlayerMP player(boolean fly) {
        EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(UUID.randomUUID(), "motion-probe"),
                new PlayerInteractionManager(world));
        player.capabilities.allowFlying = fly;
        player.capabilities.isFlying = fly;
        require(player.isPushedByWater() != fly, "Unexpected player push gate");
        return player;
    }

    private EntityPig pig() {
        EntityPig pig = new EntityPig(world);
        // Keep vanilla travel and gravity, but don't let goals steer/jump the animal.
        new ArrayList<>(pig.tasks.taskEntries).forEach(e -> pig.tasks.removeTask(e.action));
        return pig;
    }

    private static Medium honey(String stem, boolean push) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", stem + "_fluid_block");
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block instanceof BlockHoneyLiquid && id.equals(block.getRegistryName()), "Missing registered honey " + id);
        return new Medium(stem, block, push);
    }

    private static void place(Entity e, BlockPos p, double relativeY) {
        e.setPosition(p.getX() + .5, p.getY() + relativeY, p.getZ() + .5);
    }

    private static void motion(Entity e, Vec3d v) { e.motionX = v.x; e.motionY = v.y; e.motionZ = v.z; }

    private static final class Medium {
        final String name;
        final Block block;
        final boolean push;
        Medium(String name, Block block, boolean push) { this.name = name; this.block = block; this.push = push; }
        boolean honey() { return block instanceof BlockHoneyLiquid; }
        IBlockState state(int level) {
            if (honey()) return block.getDefaultState().withProperty(BlockFluidBase.LEVEL, level);
            if (block == Blocks.WATER && level != 0) return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
            return block.getDefaultState();
        }
    }

    private static final class Drop {
        final Medium m;
        final EntityPig pig;
        final BlockPos at;
        final float hp;
        double maxFall, wetY = Double.NaN, wetFall = Double.NaN;
        int wetTick = -1, landTick = -1;

        Drop(Medium m, EntityPig pig, BlockPos at) { this.m = m; this.pig = pig; this.at = at; hp = pig.getHealth(); }

        void observe(int tick) {
            maxFall = Math.max(maxFall, pig.fallDistance);
            if (wetTick < 0 && pig.isInWater()) {
                wetTick = tick;
                wetY = pig.posY - at.getY();
                wetFall = pig.fallDistance;
            }
            if (landTick < 0 && pig.onGround) landTick = tick;
        }

        void finish() throws IOException {
            record("drop=%s release=%.2f entityTicks=%d wetTick=%d wetY=%.6f wetFall=%.6f landTick=%d peakFall=%.6f finalY=%.6f finalFall=%.6f hp=%.1f->%.1f",
                    m.name, DROP, pig.ticksExisted, wetTick, wetY, wetFall, landTick, maxFall, pig.posY - at.getY(), pig.fallDistance, hp, pig.getHealth());
            require(pig.ticksExisted >= 54 && pig.isEntityAlive() && pig.onGround && landTick > 0 && maxFall > 5, "Invalid natural drop: " + m.name);
            require(pig.world.getBlockState(at) == m.state(0), "Pond changed during drop: " + m.name);
            require(m.block == Blocks.AIR ? wetTick == -1 : wetTick > 0 && wetTick <= landTick, "wrong entry before landing: " + m.name);
            near(m.name + " landing floor", pig.posY - at.getY(), 0);
            near(m.name + " completed fall", pig.fallDistance, 0);
            near(m.name + " landing damage", hp - pig.getHealth(), m.block == Blocks.AIR ? 5 : 0);
        }
    }

    private static void requireNoDedicatedBoot() {
        require(Boolean.getBoolean("java.awt.headless") && !Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                "Expected headless world fixture, not dedicated startup");
    }

    private static void setOnlyField(Class<?> owner, Object target, Class<?> type, Object value) throws ReflectiveOperationException {
        Field[] fields = Arrays.stream(owner.getDeclaredFields()).filter(f -> f.getType() == type).toArray(Field[]::new);
        require(fields.length == 1, "Unexpected " + owner.getName() + " fields for " + type.getName());
        fields[0].setAccessible(true);
        fields[0].set(target, value);
    }

    private static void record(String format, Object... values) throws IOException {
        String line = String.format(Locale.ROOT, format, values);
        Files.write(RESULT, (line + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        FMLLog.log.info("[honey motion] {}", line);
    }

    private static void near(String key, double got, double want) {
        require(Math.abs(got - want) < 1e-6, key + ": expected " + want + ", got " + got);
    }

    private static void require(boolean ok, String error) {
        if (!ok) throw new AssertionError(error);
    }
}
