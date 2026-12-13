package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.block.Block;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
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
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import xy177.farmersfuturedelight.common.block.BlockSculkCatalyst;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.tile.TileEntitySculkCatalyst;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One real command-driven world-pack witness and one independent, near-source native death. */
public final class SculkWorldTagsProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final String WORLD = "sculk-world-tags-world";
    private static final String PORT_JAR = "resourcefulbees-port.jar";
    private static final String FFD_JAR = "farmers-future-delight-9983436.jar";
    private static final String OVERRIDE = "{\"values\":[\"minecraft:obsidian\"],\"remove\":[\"minecraft:dirt\"]}\n";
    private static final String BROKEN = "{\"replace\":true,\"values\":[\"minecraft:cinnabar\"]}\n";
    private static final String PACK_META = "{\"pack\":{\"pack_format\":3,\"description\":\"Sculk world tags stock witness\"}}\n";
    private static final String REJECTION = "Resourceful Bees kept the previous server resources:";
    private static final ResourceLocation CATALYST = new ResourceLocation("farmers_future_delight", "sculk_catalyst");
    private static final int CHARGE = 6;
    private static final int NATIVE_TICKS = 24;
    private static final int ENTITY_TICK_RADIUS = 32;

    private SculkWorldTagsProbe() {}

    public static void main(String[] args) {
        new Thread(SidedThreadGroups.SERVER, SculkWorldTagsProbe::run, "Server thread").start();
    }

    private static void run() {
        JsonObject report = new JsonObject();
        report.addProperty("schema", 2);
        String runId = System.getProperty("rb.sculkWorldTags.runId", "");
        report.addProperty("run_id", runId);
        report.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getName());
        report.addProperty("java", System.getProperty("java.version"));
        int exit = 1;
        try {
            UUID.fromString(runId);
            require(FML.getEffectiveSide() == Side.SERVER && Boolean.getBoolean("java.awt.headless"), "Expected stock logical server");
            require(noDedicatedFiles() && Files.notExists(Paths.get(WORLD)), "Expected fresh run profile");
            inWorld(report);
            require(noDedicatedFiles(), "Normal dedicated startup files appeared");
            exit = 0; // The same Java code records both behaviors; the private runner grades the A/B rows.
        } catch (Throwable failure) {
            report.addProperty("error", failure.toString());
            FMLLog.log.error("[sculk world tags] failure", failure);
        }
        try {
            report.addProperty("status", exit == 0 ? "OBSERVED" : "FAILED");
            String json = new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(report);
            Files.write(Paths.get("sculk-world-tags-witness.json"), (json + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            FMLLog.log.error("[sculk world tags] could not write witness", failure);
            exit = 1;
        }
        FML.exitJava(exit, false);
    }

    private static void inWorld(JsonObject report) throws IOException, NoSuchAlgorithmException {
        Bootstrap.register();
        File here = new File(".");
        ProbeServer observed = new ProbeServer(here, new YggdrasilAuthenticationService(Proxy.NO_PROXY, WORLD));
        MinecraftServer server = observed;
        ReflectionHelper.setPrivateValue(DedicatedServer.class, observed,
                new PropertyManager(new File(here, "sculk-tags-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(observed));
        // DedicatedServer.init normally sets the save name before ABOUT_TO_START.
        server.setFolderName(WORLD);
        server.setCanSpawnAnimals(true);
        FML.onServerStart(server);
        FML.onServerStarted();
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Expected stock Forge 2859");
        checkSource("resourcefulbees", PORT_JAR, null);
        checkSource("farmers_future_delight", FFD_JAR, "1.7.1");
        report.addProperty("forge", ForgeVersion.getVersion());
        report.addProperty("ffd", "1.7.1:9983436");
        report.addProperty("port", PORT_JAR);
        require(FML.handleServerAboutToStart(server), "Forge rejected headless setup");

        WorldSettings flat = new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(flat, WORLD), 0, new Profiler()).init();
        world.setSpawnPoint(new BlockPos(8, 64, 8));
        world.setWorldTime(1000L);
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            require(server.getWorld(0) == world && server.isCallingFromMinecraftThread()
                            && server.getCommandManager().getCommands().get("reload") instanceof CommandReload,
                    "Wrong registered reload command, world or thread");
            if (Boolean.getBoolean("rb.sculkWorldTags.stairCollision")) {
                runStairCollision(world, observed, report);
            } else {
                runPhases(world, observed, report);
            }
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private static void runPhases(WorldServer world, ProbeServer server, JsonObject report)
            throws IOException, NoSuchAlgorithmException {
        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/sculk-world-tags-release");
        Path tag = pack.resolve("data/minecraft/tags/block/sculk_replaceable.json");
        JsonArray phases = new JsonArray();
        report.add("phases", phases);
        // All cursors already exist under defaults; a reload must not affect only newly constructed cursors.
        BeeSculkCursor[][] pads = new BeeSculkCursor[5][3];
        for (int i = 0; i < pads.length; i++) {
            int z = 8 + 16 * i;
            for (int j = 0; j < pads[i].length; j++) pads[i][j] = new BeeSculkCursor(new BlockPos(8 + 16 * j, 64, z), CHARGE);
        }
        report.addProperty("cursors_created_before_edit", pads.length * pads[0].length);
        sample(world, phases, "initial", pads[0], tag, null);
        Files.createDirectories(tag.getParent());
        Path meta = pack.resolve("pack.mcmeta");
        Files.write(meta, PACK_META.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        report.addProperty("pack_meta_sha256", sha(meta));
        Files.write(tag, OVERRIDE.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        sample(world, phases, "edited", pads[1], tag, null);
        sample(world, phases, "applied", pads[2], tag, dispatch(server));
        nativeDeath(world, report); // In the SAME generation as "applied", before disturbing the pack.
        Files.write(tag, BROKEN.getBytes(StandardCharsets.UTF_8), StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        sample(world, phases, "rejected", pads[3], tag, dispatch(server));
        Files.delete(tag);
        sample(world, phases, "restored", pads[4], tag, dispatch(server));
    }

    private static void runStairCollision(WorldServer world, ProbeServer server, JsonObject report)
            throws IOException, NoSuchAlgorithmException {
        report.addProperty("variant", "r87-stair-collision");
        JsonArray rows = new JsonArray();
        report.add("collision", rows);
        rows.add(stairCollision(world, new BlockPos(8, 64, 8), false));
        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/sculk-stair-collision");
        Path tag = pack.resolve("data/minecraft/tags/block/sculk_replaceable.json");
        Files.createDirectories(tag.getParent());
        Path meta = pack.resolve("pack.mcmeta");
        Files.write(meta, PACK_META.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        Files.write(tag, "{\"replace\":true,\"values\":[\"minecraft:oak_stairs\"]}\n".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW);
        report.addProperty("pack_meta_sha256", sha(meta));
        report.addProperty("collision_tag_sha256", sha(tag));
        report.add("command", dispatch(server));
        rows.add(stairCollision(world, new BlockPos(24, 64, 8), false));
        rows.add(stairCollision(world, new BlockPos(40, 64, 8), true));
    }

    private static JsonObject stairCollision(WorldServer world, BlockPos pad, boolean top) {
        loadPad(world, pad);
        BlockPos target = pad.east();
        double floor = top ? 0.125D : 0.5D;
        double lip = top ? 0.5D : 1.0D;
        IBlockState stair = Blocks.OAK_STAIRS.getDefaultState().withProperty(BlockStairs.FACING, EnumFacing.WEST)
                .withProperty(BlockStairs.HALF, top ? BlockStairs.EnumHalf.TOP : BlockStairs.EnumHalf.BOTTOM);
        require(world.setBlockState(pad.down(), state(Blocks.COBBLESTONE), 3)
                        && world.setBlockState(target, stair, 3)
                        && BlockSculkVein.hasSupport(world, pad, EnumFacing.EAST), "Cannot stage genuine stair face");
        List<AxisAlignedBB> original = new ArrayList<>();
        stair.addCollisionBoxToList(world, target, new AxisAlignedBB(target), original, null, false);
        require(original.size() == 2, "Expected straight stair's two native boxes");
        EntityItem pocket = item(world, target, 0.75D, floor, 0.5D);
        EntityItem riser = item(world, target, 0.25D, floor, 0.5D);
        EntityItem edge = item(world, target, 0.75D, lip, 0.5D);
        JsonObject row = new JsonObject();
        row.add("target", point(target));
        row.addProperty("half", top ? "top" : "bottom");
        row.addProperty("before", id(world.getBlockState(target)));
        row.addProperty("old_boxes", original.size());
        row.add("pocket_before", itemPosition(pocket));
        row.add("riser_before", itemPosition(riser));
        row.add("edge_before", itemPosition(edge));
        world.rand.setSeed(2L);
        new BeeSculkCursor(pad, CHARGE).update(world, pad);
        row.addProperty("after", id(world.getBlockState(target)));
        row.add("pocket_after", itemPosition(pocket));
        row.add("riser_after", itemPosition(riser));
        row.add("edge_after", itemPosition(edge));
        return row;
    }

    private static EntityItem item(WorldServer world, BlockPos pos, double x, double y, double z) {
        EntityItem entity = new EntityItem(world, pos.getX() + x, pos.getY() + y, pos.getZ() + z,
                new ItemStack(Items.STICK));
        require(world.spawnEntity(entity), "Cannot spawn real collision-witness item");
        return entity;
    }

    private static JsonArray itemPosition(EntityItem item) {
        JsonArray out = new JsonArray();
        out.add(item.posX);
        out.add(item.posY);
        out.add(item.posZ);
        return out;
    }

    private static JsonObject dispatch(ProbeServer observer) {
        MinecraftServer server = observer;
        int before = observer.reloadCompleted;
        observer.rejection = null;
        int result = server.getCommandManager().executeCommand(server, "/reload");
        JsonObject command = new JsonObject();
        command.addProperty("input", "/reload");
        command.addProperty("result", result);
        command.addProperty("vanilla_completed", observer.reloadCompleted - before);
        command.addProperty("rejection", observer.rejection);
        return command;
    }

    private static void sample(WorldServer world, JsonArray phases, String name, BeeSculkCursor[] pads, Path tag, JsonObject command)
            throws IOException, NoSuchAlgorithmException {
        JsonObject phase = new JsonObject();
        phases.add(phase);
        phase.addProperty("name", name);
        phase.addProperty("tag_sha256", Files.isRegularFile(tag) ? sha(tag) : null);
        phase.add("command", command == null ? JsonNull.INSTANCE : command);
        phase.add("dirt", conversion(world, pads[0], Blocks.DIRT));
        phase.add("obsidian", conversion(world, pads[1], Blocks.OBSIDIAN));
        phase.add("movement", movement(world, pads[2]));
    }

    private static JsonObject conversion(WorldServer world, BeeSculkCursor cursor, Block substrate) {
        BlockPos pad = cursor.pos;
        loadPad(world, pad);
        BlockPos target = pad.east();
        IBlockState before = substrate.getDefaultState();
        require(world.isAirBlock(target) && world.setBlockState(pad.down(), state(Blocks.COBBLESTONE), 3)
                        && world.setBlockState(target, before, 3) && world.getBlockState(target).equals(before),
                "Could not set conversion pad " + pad + " for " + before);
        world.rand.setSeed(2L);
        cursor.update(world, pad);
        IBlockState after = world.getBlockState(target);
        JsonObject row = new JsonObject();
        row.add("target", point(target));
        row.addProperty("before", id(before));
        row.addProperty("after", id(after));
        row.addProperty("preserved_state", before.equals(after));
        row.addProperty("charge", cursor.charge);
        row.addProperty("floor_after", id(world.getBlockState(pad.down())));
        return row;
    }

    private static JsonObject movement(WorldServer world, BeeSculkCursor cursor) {
        BlockPos pad = cursor.pos;
        loadPad(world, pad);
        BlockPos east = pad.east(), west = pad.west();
        IBlockState dirt = state(Blocks.DIRT), obsidian = state(Blocks.OBSIDIAN);
        require(world.isAirBlock(east) && world.isAirBlock(west)
                        && world.setBlockState(east.down(), dirt, 3) && world.setBlockState(west.down(), obsidian, 3)
                        && BlockSculkVein.growFace(world, east, EnumFacing.DOWN, false)
                        && BlockSculkVein.growFace(world, west, EnumFacing.DOWN, false), "Could not set two-vein pad " + pad);
        world.rand.setSeed(1L);
        cursor.update(world, pad);
        JsonObject row = new JsonObject();
        row.add("start", point(pad));
        row.add("end", point(cursor.pos));
        row.addProperty("charge", cursor.charge);
        row.addProperty("east_support", id(world.getBlockState(east.down())));
        row.addProperty("west_support", id(world.getBlockState(west.down())));
        require(world.getBlockState(east.down()).equals(dirt) && world.getBlockState(west.down()).equals(obsidian),
                "Movement sample changed its supports");
        return row;
    }

    private static void loadPad(WorldServer world, BlockPos pad) {
        world.getChunkFromBlockCoords(pad);
        require(world.isAreaLoaded(pad, 3, false) && world.isAirBlock(pad), "Pad not clear and loaded at " + pad);
    }

    private static void nativeDeath(WorldServer world, JsonObject report) {
        JsonObject row = new JsonObject();
        report.add("native_catalyst", row);
        BlockPos source = new BlockPos(8, 64, 88);
        BlockPos catalystPos = source.east(3), cursorPos = source.up();
        BlockPos dirtPos = cursorPos.east(), obstacle = cursorPos.west();
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) world.getChunkFromBlockCoords(source.add(dx, 0, dz));
        }
        // v1 sampled only this 3x3. Unlike the catalyst tile, regular entities need the full ±32 block halo.
        boolean legacyReady = entityTickAreaLoaded(world, source);
        row.addProperty("legacy_3x3_entity_tick_ready", legacyReady);
        for (int dx = -32; dx <= 32; dx += 16) {
            for (int dz = -32; dz <= 32; dz += 16) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) == ENTITY_TICK_RADIUS) {
                    world.getChunkFromBlockCoords(source.add(dx, 0, dz));
                }
            }
        }
        boolean ready = entityTickAreaLoaded(world, source);
        row.addProperty("entity_tick_radius", ENTITY_TICK_RADIUS);
        row.addProperty("entity_tick_ready_before_kill", ready);
        row.addProperty("mob_loot", world.getGameRules().getBoolean("doMobLoot"));
        System.out.println("SCULK_NATIVE_HALO legacy3x3=" + legacyReady + " radius=" + ENTITY_TICK_RADIUS + " ready=" + ready);
        require(ready, "Production entity tick halo is not loaded around " + source);
        Block catalyst = FFDBlocks.SCULK_CATALYST;
        require(world.isAirBlock(catalystPos) && world.setBlockState(catalystPos, catalyst.getDefaultState(), 3),
                "Could not place native catalyst");
        require(ForgeRegistries.BLOCKS.getValue(CATALYST) == catalyst, "Unexpected native catalyst registration");
        TileEntity tile = world.getTileEntity(catalystPos);
        require(tile instanceof TileEntitySculkCatalyst && !tile.isInvalid(), "Missing live FFD catalyst tile");
        row.addProperty("block", id(world.getBlockState(catalystPos)));
        row.addProperty("tile", tile.getClass().getName());
        row.add("position", point(catalystPos));
        row.add("kill_feet_block", point(source));
        row.addProperty("idle_bloom", bloom(world, catalystPos, tile));
        row.addProperty("idle_queue", cursors(tile).tagCount());

        require(world.isAirBlock(cursorPos) && world.isAirBlock(dirtPos) && world.isAirBlock(obstacle)
                        && world.setBlockState(source.down(), state(Blocks.OBSIDIAN), 3)
                        && world.setBlockState(obstacle, state(Blocks.OBSIDIAN), 3)
                        && world.setBlockState(dirtPos, state(Blocks.DIRT), 3), "Could not set native death pad");
        row.add("target", point(dirtPos));
        row.addProperty("target_before", id(world.getBlockState(dirtPos)));
        AxisAlignedBB area = new AxisAlignedBB(source).grow(12);
        require(world.getEntitiesWithinAABB(EntityXPOrb.class, area).isEmpty(), "Preexisting XP in native death pad");
        EntityZombie zombie = new EntityZombie(world);
        zombie.setNoAI(true);
        zombie.setNoGravity(true);
        zombie.setPosition(source.getX() + 0.5, source.getY() + 0.5, source.getZ() + 0.5);
        require(world.spawnEntity(zombie) && zombie.attackEntityFrom(DamageSource.causePlayerDamage(FakePlayerFactory.getMinecraft(world)), 100.0F)
                        && zombie.getHealth() <= 0, "Native control did not receive an ordinary lethal hit");
        row.addProperty("death_bloom", bloom(world, catalystPos, tile));
        NBTTagList queue = cursors(tile);
        row.addProperty("death_queue", queue.tagCount());
        if (queue.tagCount() == 1) {
            NBTTagCompound entry = queue.getCompoundTagAt(0);
            require(entry.hasKey("Pos", NBT.TAG_LONG) && entry.hasKey("Charge", NBT.TAG_INT), "Bad native cursor schema: " + entry);
            row.add("source", point(BlockPos.fromLong(entry.getLong("Pos"))));
            row.addProperty("charge", entry.getInteger("Charge"));
            for (String field : new String[]{"Faces", "Delay", "Life"}) {
                require(entry.hasKey(field, NBT.TAG_INT), "Missing native cursor field " + field);
                row.addProperty(field.toLowerCase(java.util.Locale.ROOT), entry.getInteger(field));
            }
        }
        JsonArray corpse = new JsonArray();
        row.add("corpse_trace", corpse);
        long startTime = world.getTotalWorldTime();
        Entity entity = zombie;
        int startAge = entity.ticksExisted;
        sampleCorpse(world, zombie, corpse, 0, startTime, startAge, entityTickAreaLoaded(world, source));
        for (int i = 1; i <= NATIVE_TICKS; i++) {
            world.tick();
            boolean updateReady = entityTickAreaLoaded(world, new BlockPos(entity.posX, 0, entity.posZ));
            world.rand.setSeed(2L);
            world.updateEntities();
            sampleCorpse(world, zombie, corpse, i, startTime, startAge, updateReady);
        }
        row.addProperty("ticks", NATIVE_TICKS);
        row.addProperty("final_bloom", bloom(world, catalystPos, tile));
        row.addProperty("zombie_dead", entity.isDead);
        row.addProperty("target_after", id(world.getBlockState(dirtPos)));
        row.addProperty("obstacle_after", id(world.getBlockState(obstacle)));
        int xp = world.getEntitiesWithinAABB(EntityXPOrb.class, area).stream().mapToInt(EntityXPOrb::getXpValue).sum();
        row.addProperty("orb_xp", xp);
        System.out.println("SCULK_NATIVE_TICKS first=" + corpse.get(1) + " deathFence=" + corpse.get(20)
                + " last=" + corpse.get(NATIVE_TICKS) + " orbXP=" + xp);
    }

    private static boolean entityTickAreaLoaded(WorldServer world, BlockPos feet) {
        BlockPos horizontal = new BlockPos(feet.getX(), 0, feet.getZ());
        return world.isAreaLoaded(horizontal.add(-ENTITY_TICK_RADIUS, 0, -ENTITY_TICK_RADIUS),
                horizontal.add(ENTITY_TICK_RADIUS, 0, ENTITY_TICK_RADIUS), true);
    }

    private static void sampleCorpse(WorldServer world, EntityLivingBase mob, JsonArray trace, int tick,
                                     long startTime, int startAge, boolean ready) {
        Entity entity = mob;
        JsonObject sample = new JsonObject();
        sample.addProperty("tick", tick);
        sample.addProperty("world_ticks", world.getTotalWorldTime() - startTime);
        sample.addProperty("entity_ticks", entity.ticksExisted - startAge);
        sample.addProperty("death_time", mob.deathTime);
        sample.addProperty("entity_tick_ready", ready);
        sample.addProperty("indexed", world.getEntityByID(entity.getEntityId()) == entity);
        sample.addProperty("dead", entity.isDead);
        trace.add(sample);
    }

    private static boolean bloom(WorldServer world, BlockPos pos, TileEntity tile) {
        IBlockState state = world.getBlockState(pos);
        require(state.getBlock() == FFDBlocks.SCULK_CATALYST && world.getTileEntity(pos) == tile && !tile.isInvalid(),
                "Not the original native catalyst and tile at " + pos);
        return state.getValue(BlockSculkCatalyst.BLOOM);
    }

    private static NBTTagList cursors(TileEntity tile) {
        return tile.writeToNBT(new NBTTagCompound()).getTagList("Cursors", NBT.TAG_COMPOUND);
    }

    private static final class ProbeServer extends DedicatedServer {
        int reloadCompleted;
        String rejection;

        ProbeServer(File here, YggdrasilAuthenticationService auth) {
            super(here, DataFixesManager.createFixer(), auth, auth.createMinecraftSessionService(), auth.createProfileRepository(),
                    new PlayerProfileCache(auth.createProfileRepository(), new File(here, "sculk-tags-usercache.json")));
        }

        @Override public boolean init() { throw new AssertionError("Never start the public dedicated server"); }

        @Override public void reload() {
            super.reload();
            reloadCompleted++;
        }

        @Override public void sendMessage(ITextComponent component) {
            super.sendMessage(component);
            String message = component.getUnformattedText();
            if (message.startsWith(REJECTION)) rejection = message;
        }
    }

    private static IBlockState state(Block block) { return block.getDefaultState(); }

    private static String id(IBlockState state) {
        return String.valueOf(state.getBlock().getRegistryName());
    }

    private static JsonArray point(BlockPos pos) {
        JsonArray result = new JsonArray();
        result.add(pos.getX());
        result.add(pos.getY());
        result.add(pos.getZ());
        return result;
    }

    private static String sha(Path path) throws IOException, NoSuchAlgorithmException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
        StringBuilder result = new StringBuilder(64);
        for (byte b : digest) result.append(String.format("%02x", b & 0xff));
        return result.toString();
    }

    private static void checkSource(String id, String name, String version) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                        && mod.getSource().getCanonicalFile().equals(new File("mods", name).getCanonicalFile()), "Wrong loaded " + id);
    }

    private static boolean noDedicatedFiles() {
        return Files.notExists(Paths.get("eula.txt")) && Files.notExists(Paths.get("server.properties"));
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
