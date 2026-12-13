package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.ContainerBreeder;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.block.BlockHopper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.items.ItemStackHandler;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Stock SRG witness. Not armed by the other scenarios built in the same sidecar. */
@Mod(modid = "rbbreeder_probe", name = "Breeder Automation Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class BeeBreederProbe {
    private static final String WORLD = "BreederAutomationFixture";
    private static final String SCHEMA = "breeder-automation/v1";
    private static final String ANVIL_WORLD = "BreederAnvilFixture";
    private static final String ANVIL_SCHEMA = "breeder-anvil/v1";
    private static final int ANVIL_STAGGER = 90;
    private static final int ANVIL_CLOSE_AT = 130;
    private static final int OLD_LEFT = 400;
    private static final int OLD_RIGHT = 500;
    private static final ResourceLocation LEFT = new ResourceLocation("rbbreederprobe", "paper");
    private static final ResourceLocation RIGHT = new ResourceLocation("rbbreederprobe", "sugar");
    private final JsonObject observations = new JsonObject();
    private final TileEntityHopper[] breederHoppers = new TileEntityHopper[EnumFacing.values().length];
    private final TileEntityHopper[] chestHoppers = new TileEntityHopper[EnumFacing.values().length];
    private String runId;
    private Path profile;
    private long deadline;
    private volatile boolean launched;
    private volatile boolean finished;
    private volatile String stage = "start-client";
    private BreederRecipes.Snapshot originalRecipes;
    private long warmStart;
    private long before;
    private TileBreeder warm;
    private TileBreeder reopened;
    private TileBreeder sealed;
    private TileEntityChest chest;
    private NBTTagCompound sealedInventory;
    private String anvilPhase;
    private volatile boolean checkpointReady;
    private volatile boolean closingWriter;
    private volatile boolean savedWriter;
    private volatile boolean readFirstTick;
    private BlockPos anvilPos;
    private long savedTick;
    private NBTTagCompound diskInventory;
    private int[] diskTimers;

    @Mod.EventHandler public void init(FMLInitializationEvent event) throws IOException {
        profile = Minecraft.getMinecraft().mcDataDir.toPath();
        Path request = profile.resolve(".rb-breeder-automation");
        Path anvil = profile.resolve(".rb-breeder-anvil");
        if (Files.isRegularFile(anvil)) {
            require(!Files.exists(request), "Two breeder probe requests");
            String[] fields = new String(Files.readAllBytes(anvil), StandardCharsets.US_ASCII).trim().split(" ", -1);
            require(fields.length == 2 && ("write".equals(fields[0]) || "read".equals(fields[0])), "Invalid breeder Anvil phase");
            anvilPhase = fields[0];
            runId = fields[1];
        } else {
            if (!Files.isRegularFile(request)) return;
            runId = new String(Files.readAllBytes(request), StandardCharsets.US_ASCII).trim();
        }
        require(runId.matches("[0-9a-f]{32}"), "Invalid breeder automation request");
        deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || closingWriter) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (finished) {
            MinecraftForge.EVENT_BUS.unregister(this);
            mc.shutdown();
            return;
        }
        try {
            require(System.nanoTime() - deadline < 0, "Timed out in " + stage);
            if (!launched && mc.currentScreen instanceof GuiMainMenu) {
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                ModContainer port = Loader.instance().getIndexedModList().get("resourcefulbees");
                require(ffd != null && "1.7.1".equals(ffd.getVersion()) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                        && "1.8.0_202".equals(System.getProperty("java.version")) && port != null
                        && "resourcefulbees-port.jar".equals(port.getSource().getName()), "Wrong release runtime");
                String world = anvilPhase == null ? WORLD : ANVIL_WORLD;
                Path save = profile.resolve("saves").resolve(world);
                if ("read".equals(anvilPhase)) {
                    stage = "inspect-writer-anvil-before-launch";
                    inspectAnvil(save);
                } else {
                    require(!Files.exists(save), "Refusing to reuse a previous world");
                }
                if (anvilPhase != null) observations.addProperty("jvm_started_at_ms", ManagementFactory.getRuntimeMXBean().getStartTime());
                observations.addProperty("forge", ForgeVersion.getVersion());
                observations.addProperty("ffd", ffd.getVersion());
                observations.addProperty("java", System.getProperty("java.version"));
                observations.addProperty("port", port.getSource().getName());
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 4;
                launched = true;
                mc.launchIntegratedServer(world, world, "read".equals(anvilPhase) ? null :
                        new WorldSettings(9983436L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } else if ("write".equals(anvilPhase) && checkpointReady && mc.player != null) {
                stage = "normal-integrated-save-and-stop";
                closingWriter = true;
                // shutdown() only clears the run flag. Leave player/world intact for the rest
                // of this frame; vanilla app cleanup disconnects and waits for the integrated server.
                mc.shutdown();
            } else if ("read".equals(anvilPhase) && readFirstTick && mc.world != null && mc.player != null) {
                finish(null);
            } else if (launched && mc.world != null && mc.currentScreen instanceof GuiIngameMenu) {
                mc.displayGuiScreen(null);
            }
        } catch (RuntimeException | IOException ex) { finish(ex); }
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (!launched || finished || !(event.world instanceof WorldServer) || event.world.provider.getDimension() != 0
                || event.world.getMinecraftServer().isDedicatedServer()) return;
        // These vanilla members are declared by World, not WorldServer.
        World world = event.world;
        if (anvilPhase != null) {
            anvilTick(world, event.phase);
            return;
        }
        if (world.playerEntities.isEmpty()) return;
        try {
            long now = world.getTotalWorldTime();
            if (event.phase == TickEvent.Phase.START) {
                if (warm == null) {
                    stage = "start-real-breeder";
                    originalRecipes = BreederRecipes.active();
                    Map<ResourceLocation, JsonObject> pack = new HashMap<>();
                    pack.put(LEFT, recipe("paper", 200, "gold_ingot"));
                    pack.put(RIGHT, recipe("sugar", 200, "iron_ingot"));
                    BreederRecipes.publish(BreederRecipes.prepare(pack));
                    BlockPos spawn = world.getSpawnPoint();
                    warm = placeBreeder(world, new BlockPos((spawn.getX() & ~15) + 4, 96, (spawn.getZ() & ~15) + 11));
                    seed(menu(warm), 0, Items.PAPER);
                    warmStart = now;
                    observations.addProperty("warm_start", now);
                } else if (now == warmStart + 90) {
                    stage = "start-second-row";
                    expectTiming(warm, 90, 0, 200, 0);
                    seed(menu(warm), 1, Items.SUGAR);
                } else if (now == warmStart + 130) {
                    prepareFirstTick(world, now);
                } else {
                    require(now < warmStart + 130, "Missed the restart tick");
                }
            } else if (reopened != null) {
                verifyFirstTick(world, now);
                restoreRecipes();
                finish(null);
            }
        } catch (RuntimeException | IOException ex) {
            restoreRecipes();
            finish(ex);
        }
    }

    private void anvilTick(World world, TickEvent.Phase phase) {
        try {
            if ("write".equals(anvilPhase)) {
                if (checkpointReady || world.playerEntities.isEmpty()) return;
                long now = world.getTotalWorldTime();
                if (phase == TickEvent.Phase.START && warm == null) {
                    stage = "start-anvil-breeder";
                    publishAnvilRecipes();
                    BlockPos spawn = world.getSpawnPoint();
                    warm = placeBreeder(world, new BlockPos((spawn.getX() & ~15) + 4, 96, (spawn.getZ() & ~15) + 11));
                    seed(menu(warm), 0, anvilRow(0, 3));
                    warmStart = now;
                } else if (phase == TickEvent.Phase.START && now == warmStart + ANVIL_STAGGER) {
                    expectTiming(warm, ANVIL_STAGGER, 0, OLD_LEFT, 0);
                    seed(menu(warm), 1, anvilRow(1, 3));
                } else if (phase == TickEvent.Phase.END && now >= warmStart + ANVIL_CLOSE_AT) {
                    expectTiming(warm, ANVIL_CLOSE_AT, ANVIL_CLOSE_AT - ANVIL_STAGGER, OLD_LEFT, OLD_RIGHT);
                    checkpointReady = true;
                }
            } else if (!readFirstTick) {
                if (phase == TickEvent.Phase.START) beforeAnvilFirstTick(world);
                else afterAnvilFirstTick(world);
            }
        } catch (RuntimeException | IOException ex) { finish(ex); }
    }

    @SubscribeEvent public void captureNormalSave(WorldEvent.Unload event) {
        if (!closingWriter || finished || warm == null || event.getWorld() != warm.getWorld()) return;
        try {
            // Forge posts this in stopServer after saveAllWorlds, before the native chunk I/O flush.
            long now = event.getWorld().getTotalWorldTime();
            long age = now - warmStart;
            require(age >= ANVIL_CLOSE_AT && age < OLD_LEFT, "Shutdown missed the nonzero progress window: " + age);
            require(event.getWorld().getTileEntity(warm.getPos()) == warm, "Saved world lost the production breeder");
            expectTiming(warm, (int) age, (int) age - ANVIL_STAGGER, OLD_LEFT, OLD_RIGHT);
            require(expectedAnvilInventory(false).equals(warm.inventoryTag()), "Unexpected saved breeder inventory");
            observations.add("pos", numbers(warm.getPos().getX(), warm.getPos().getY(), warm.getPos().getZ()));
            observations.add("saved_timers", numbers(timing(warm)));
            observations.addProperty("warm_start", warmStart);
            observations.addProperty("saved_tick", now);
            observations.addProperty("saved_inventory_verified", true);
            savedWriter = true;
        } catch (RuntimeException ex) { finish(ex); }
    }

    @Mod.EventHandler public void afterVanillaStop(FMLServerStoppedEvent event) {
        if (!closingWriter || finished) return;
        if (!savedWriter) {
            finish(new IllegalStateException("Integrated shutdown did not observe the saved breeder"));
            return;
        }
        // Forge dispatches this after stopServer; the runner still demands exit 0 and disk evidence.
        observations.addProperty("vanilla_stop_observed", true);
        finish(null);
    }

    private void inspectAnvil(Path save) throws IOException {
        JsonObject writer = new JsonParser().parse(new String(Files.readAllBytes(profile.resolve(anvilResult("write"))),
                StandardCharsets.UTF_8)).getAsJsonObject();
        require(ANVIL_SCHEMA.equals(writer.get("schema").getAsString()) && "write".equals(writer.get("phase").getAsString())
                && "PASS".equals(writer.get("status").getAsString()) && runId.equals(writer.get("run_id").getAsString()),
                "Missing this run's successful writer");
        JsonArray xyz = writer.getAsJsonArray("pos");
        anvilPos = new BlockPos(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt());
        try (InputStream in = Files.newInputStream(save.resolve("level.dat"))) {
            NBTTagCompound data = CompressedStreamTools.readCompressed(in).getCompoundTag("Data");
            require(data.hasKey("Time", 4), "Missing saved level time");
            savedTick = data.getLong("Time");
        }
        require(savedTick == writer.get("saved_tick").getAsLong(), "Writer world time is not the persisted world time");
        int chunkX = anvilPos.getX() >> 4, chunkZ = anvilPos.getZ() >> 4;
        Path region = save.resolve("region/r." + (chunkX >> 5) + "." + (chunkZ >> 5) + ".mca");
        long size = Files.size(region);
        require(size > 8192 && size % 4096 == 0, "Incomplete writer region " + region);
        RegionFile file = new RegionFile(region.toFile());
        try (DataInputStream in = file.getChunkDataInputStream(chunkX & 31, chunkZ & 31)) {
            require(in != null, "Missing writer chunk at " + anvilPos);
            NBTTagCompound level = CompressedStreamTools.read(in).getCompoundTag("Level");
            require(level.getInteger("xPos") == chunkX && level.getInteger("zPos") == chunkZ, "Wrong Anvil chunk");
            NBTTagList tiles = level.getTagList("TileEntities", 10);
            for (int i = 0; i < tiles.tagCount(); i++) {
                NBTTagCompound tag = tiles.getCompoundTagAt(i);
                if (!anvilPos.equals(new BlockPos(tag.getInteger("x"), tag.getInteger("y"), tag.getInteger("z")))) continue;
                require(diskInventory == null && "resourcefulbees:breeder".equals(tag.getString("id")), "Wrong or duplicate Anvil tile");
                int[] elapsed = tag.getIntArray("Times"), end = tag.getIntArray("EndTimes");
                require(elapsed.length == 2 && end.length == 2, "Missing persisted two-row clocks");
                diskTimers = new int[]{elapsed[0], elapsed[1], end[0], end[1]};
                require(numbers(diskTimers).equals(writer.getAsJsonArray("saved_timers")), "Anvil clocks disagree with writer");
                diskInventory = tag.getCompoundTag("Items");
            }
        } finally { file.close(); }
        require(expectedAnvilInventory(false).equals(diskInventory), "Missing or mismatched Anvil input/output inventory");
        observations.add("pos", numbers(anvilPos.getX(), anvilPos.getY(), anvilPos.getZ()));
        observations.add("anvil_timers", numbers(diskTimers));
        observations.addProperty("anvil_inventory_verified", true);
        observations.addProperty("saved_tick", savedTick);
    }

    private void beforeAnvilFirstTick(World world) throws IOException {
        stage = "first-world-tick-start-from-anvil";
        long now = world.getTotalWorldTime();
        require(reopened == null && now == savedTick && world.isBlockLoaded(anvilPos), "Missed the first saved Overworld tick: " + now);
        TileEntity tile = world.getTileEntity(anvilPos);
        require(tile instanceof TileBreeder && world.getBlockState(anvilPos).getBlock() == BreederContent.BREEDER,
                "Saved production block and tile did not reopen");
        reopened = (TileBreeder) tile;
        expectTiming(reopened, diskTimers);
        require(diskInventory.equals(reopened.inventoryTag()), "Opened breeder inventory differs from Anvil");
        observations.add("reopened_timers", numbers(timing(reopened)));
        observations.addProperty("reopened_inventory_verified", true);
        observations.addProperty("before_tick", now);

        // Warm the cache via a real slot edit, then install the changed snapshot before this same natural tick.
        publishAnvilRecipes();
        reopened.items().setStackInSlot(TileBreeder.start(1) + 1, anvilRow(1, 4)[1]);
        expectTiming(reopened, diskTimers);
        BreederRecipes.publish(BreederRecipes.prepare(Collections.singletonMap(LEFT, recipe("paper", 100, "diamond"))));
    }

    private void afterAnvilFirstTick(World world) {
        stage = "first-world-tick-end-from-anvil";
        long now = world.getTotalWorldTime();
        require(reopened != null && world.getTileEntity(anvilPos) == reopened && now == savedTick + 1,
                "Expected exactly one natural tick of the disk-loaded breeder: " + now);
        observations.add("first_tick_timers", numbers(timing(reopened)));
        expectTiming(reopened, 0, 0, 100, 0);
        require(expectedAnvilInventory(true).equals(reopened.inventoryTag()), "Wrong output, input decrement or retained batch tag");
        observations.addProperty("first_tick_inventory_verified", true);
        observations.addProperty("child", reopened.items().getStackInSlot(TileBreeder.OUTPUT_START).getItem().getRegistryName().toString());
        int a = TileBreeder.start(0), b = TileBreeder.start(1);
        observations.add("remaining_inputs", numbers(count(reopened, a + 1), count(reopened, a + 3), count(reopened, a + 4),
                count(reopened, b + 1), count(reopened, b + 3), count(reopened, b + 4)));
        observations.addProperty("after_tick", now);
        readFirstTick = true;
    }

    private static void publishAnvilRecipes() throws IOException {
        Map<ResourceLocation, JsonObject> pack = new HashMap<>();
        pack.put(LEFT, recipe("paper", OLD_LEFT, "gold_ingot"));
        pack.put(RIGHT, recipe("sugar", OLD_RIGHT, "iron_ingot"));
        BreederRecipes.publish(BreederRecipes.prepare(pack));
    }

    private ItemStack[] anvilRow(int row, int count) {
        ItemStack[] items = seedItems(row == 0 ? Items.PAPER : Items.SUGAR);
        items[1].setCount(count);
        items[1].setTagInfo("rbBreederAnvil", new NBTTagString(runId + ":" + row));
        return items;
    }

    private NBTTagCompound expectedAnvilInventory(boolean after) {
        ItemStackHandler items = new ItemStackHandler(TileBreeder.SLOTS);
        for (int row = 0; row < 2; row++) {
            ItemStack[] expected = anvilRow(row, after ? (row == 0 ? 2 : 4) : 3);
            if (after && row == 0) {
                expected[3].shrink(1);
                expected[4] = ItemStack.EMPTY;
            }
            for (int i = 0; i < expected.length; i++) items.setStackInSlot(TileBreeder.start(row) + i, expected[i]);
        }
        if (after) items.setStackInSlot(TileBreeder.OUTPUT_START, new ItemStack(Items.DIAMOND));
        return items.serializeNBT();
    }

    private static String anvilResult(String phase) { return "breeder-anvil-" + phase + "-result.json"; }

    private void prepareFirstTick(World world, long now) throws IOException {
        stage = "rebuild-before-world-tick";
        expectTiming(warm, 130, 40, 200, 200);
        NBTTagCompound saved = warm.writeToNBT(new NBTTagCompound());
        BlockPos pos = warm.getPos();
        world.removeTileEntity(pos);
        TileEntity tile = TileEntity.create(world, saved);
        require(tile instanceof TileBreeder && tile != warm && pos.equals(tile.getPos()), "Failed to deserialize breeder");
        world.setTileEntity(pos, tile);
        require(world.getTileEntity(pos) == tile, "Failed to attach reconstructed tile");
        reopened = (TileBreeder) tile;
        expectTiming(reopened, 130, 40, 200, 200);
        require(saved.getCompoundTag("Items").equals(reopened.inventoryTag()), "Reconstruction changed inventory");
        observations.add("reopened_timers", numbers(timing(reopened)));
        menu(reopened).getSlot(TileBreeder.start(1) + 1).putStack(new ItemStack(Items.SUGAR, 4));
        expectTiming(reopened, 130, 40, 200, 200);
        BreederRecipes.publish(BreederRecipes.prepare(Collections.singletonMap(LEFT, recipe("paper", 100, "diamond"))));
        before = now;
        observations.addProperty("before_tick", now);

        stage = "place-hoppers";
        BlockPos sealedPos = pos.north(7);
        sealed = placeBreeder(world, sealedPos);
        sealed.items().setStackInSlot(TileBreeder.OUTPUT_START, new ItemStack(Items.BRICK, 2));
        sealedInventory = sealed.inventoryTag();
        BlockPos chestPos = sealedPos.east(7);
        require(world.setBlockState(chestPos, Blocks.CHEST.getDefaultState()), "Failed to place chest control");
        chest = (TileEntityChest) world.getTileEntity(chestPos);
        require(chest != null, "Missing chest control");
        chest.setInventorySlotContents(0, new ItemStack(Items.BRICK, 2));
        for (EnumFacing side : EnumFacing.values()) {
            // The upper hopper touches the normal roof; side/bottom hoppers touch the breeder tile directly.
            breederHoppers[side.ordinal()] = placeHopper(world, side == EnumFacing.UP ? sealedPos.up(2) : sealedPos.offset(side), side);
            chestHoppers[side.ordinal()] = placeHopper(world, chestPos.offset(side), side);
        }
    }

    private void verifyFirstTick(World world, long now) {
        observations.addProperty("after_tick", now);
        require(now == before + 1, "Expected exactly one new world tick: " + before + " -> " + now);
        stage = "verify-reopened-breeder";
        require(world.getTileEntity(reopened.getPos()) == reopened, "Reopened tile was detached");
        observations.add("first_tick_timers", numbers(timing(reopened)));
        expectTiming(reopened, 0, 0, 100, 0);
        int out = TileBreeder.OUTPUT_START;
        ItemStack child = reopened.items().getStackInSlot(out);
        expectStack(child, Items.DIAMOND, 1, "child");
        observations.addProperty("child", child.getItem().getRegistryName().toString());
        for (int slot = out + 1; slot < TileBreeder.SLOTS; slot++) require(reopened.items().getStackInSlot(slot).isEmpty(), "Extra output in slot " + slot);
        for (int row = 0; row < 2; row++) {
            int slot = TileBreeder.start(row);
            expectStack(reopened.items().getStackInSlot(slot), Items.COAL, 1, "parent 1, row " + row);
            expectStack(reopened.items().getStackInSlot(slot + 2), Items.CLAY_BALL, 1, "parent 2, row " + row);
        }
        int[] inputs = {count(reopened, 2), count(reopened, 4), count(reopened, 5), count(reopened, 7), count(reopened, 9), count(reopened, 10)};
        observations.add("remaining_inputs", numbers(inputs));
        require(Arrays.equals(inputs, new int[]{2, 1, 0, 4, 2, 1}), "Wrong remaining feed/optional counts");

        stage = "verify-hoppers";
        require(world.getBlockState(sealed.getPos().up()).getBlock() == BeeHouseContent.ROOF, "Missing breeder roof");
        boolean unchanged = sealedInventory.equals(sealed.inventoryTag());
        observations.addProperty("hopper_breeder_unchanged", unchanged);
        require(unchanged, "Hopper mutated the breeder inventory");
        JsonObject sides = new JsonObject();
        observations.add("hoppers", sides);
        for (EnumFacing side : EnumFacing.values()) {
            TileEntityHopper candidate = breederHoppers[side.ordinal()], control = chestHoppers[side.ordinal()];
            require(candidate.getLastUpdateTime() == now && control.getLastUpdateTime() == now,
                    "Hopper pair did not receive this natural tick: " + side);
            ItemStack actual = candidate.getStackInSlot(0), baseline = control.getStackInSlot(0);
            sides.add(side.getName(), numbers(actual.getCount(), baseline.getCount()));
            if (side == EnumFacing.DOWN) require(candidate.isEmpty(), "Bottom hopper extracted from the breeder");
            else expectStack(actual, Items.PAPER, 2, "breeder pusher " + side);
            expectStack(baseline, side == EnumFacing.DOWN ? Items.BRICK : Items.PAPER, 1, "chest control " + side);
        }
        expectStack(chest.getStackInSlot(0), Items.BRICK, 1, "chest pull control");
        expectStack(chest.getStackInSlot(1), Items.PAPER, 5, "chest push controls");
    }

    private static TileBreeder placeBreeder(World world, BlockPos pos) {
        require(world.setBlockState(pos, BreederContent.BREEDER.getDefaultState()), "Failed to place breeder at " + pos);
        BreederContent.BREEDER.onBlockPlacedBy(world, pos, world.getBlockState(pos), world.playerEntities.get(0), ItemStack.EMPTY);
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileBreeder, "Missing production breeder at " + pos);
        return (TileBreeder) tile;
    }

    private static TileEntityHopper placeHopper(World world, BlockPos pos, EnumFacing side) {
        EnumFacing target = side == EnumFacing.DOWN ? EnumFacing.DOWN : side.getOpposite();
        require(world.setBlockState(pos, Blocks.HOPPER.getDefaultState().withProperty(BlockHopper.FACING, target)), "Failed to place hopper at " + pos);
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileEntityHopper, "Missing hopper at " + pos);
        TileEntityHopper hopper = (TileEntityHopper) tile;
        if (side != EnumFacing.DOWN) hopper.setInventorySlotContents(0, new ItemStack(Items.PAPER, 2));
        return hopper;
    }

    private static ContainerBreeder menu(TileBreeder tile) { return new ContainerBreeder(tile.getWorld().playerEntities.get(0).inventory, tile); }

    private static ItemStack[] seedItems(Item feed) {
        return new ItemStack[]{new ItemStack(Items.COAL), new ItemStack(feed, 3), new ItemStack(Items.CLAY_BALL),
                new ItemStack(Items.FLINT, 2), new ItemStack(Items.PRISMARINE_SHARD)};
    }

    private static void seed(ContainerBreeder menu, int row, Item feed) { seed(menu, row, seedItems(feed)); }

    private static void seed(ContainerBreeder menu, int row, ItemStack[] items) {
        for (int i = 0; i < items.length; i++) menu.getSlot(TileBreeder.start(row) + i).putStack(items[i]);
    }

    private static JsonObject recipe(String feed, int time, String child) {
        return new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\",\"time\":" + time
                + ",\"optional\":\"minecraft:prismarine_shard\",\"parent1\":{\"parent\":\"minecraft:coal\",\"feedItems\":\"minecraft:"
                + feed + "\"},\"parent2\":{\"parent\":\"minecraft:clay_ball\",\"feedItems\":\"minecraft:flint\"},"
                + "\"outputs\":[{\"child\":{\"id\":\"minecraft:" + child + "\"}}]}").getAsJsonObject();
    }

    private static int count(TileBreeder tile, int slot) { return tile.items().getStackInSlot(slot).getCount(); }
    private static int[] timing(TileBreeder tile) { return new int[]{tile.elapsed(0), tile.elapsed(1), tile.end(0), tile.end(1)}; }

    private static void expectTiming(TileBreeder tile, int... expected) {
        int[] actual = timing(tile);
        require(Arrays.equals(expected, actual), "Timers: expected " + Arrays.toString(expected) + ", found " + Arrays.toString(actual));
    }

    private static void expectStack(ItemStack stack, Item item, int count, String context) {
        require(stack.getItem() == item && stack.getCount() == count, context + ": got " + stack);
    }

    private static JsonArray numbers(int... values) {
        JsonArray row = new JsonArray();
        for (int value : values) row.add(value);
        return row;
    }

    private void restoreRecipes() {
        if (originalRecipes != null) BreederRecipes.publish(originalRecipes);
    }

    private synchronized void finish(Exception failure) {
        if (finished) return;
        // A failure on the client thread can race server writes; success follows the volatile phase handoff.
        JsonObject proof = failure == null ? observations : new JsonObject();
        proof.addProperty("schema", anvilPhase == null ? SCHEMA : ANVIL_SCHEMA);
        if (anvilPhase != null) proof.addProperty("phase", anvilPhase);
        proof.addProperty("run_id", runId);
        proof.addProperty("status", failure == null ? "PASS" : "FAIL");
        if (failure != null) {
            proof.addProperty("stage", stage);
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[breeder automation] failed at " + stage, failure);
        }
        try {
            String result = anvilPhase == null ? "breeder-automation-result.json" : anvilResult(anvilPhase);
            Files.write(profile.resolve(result), (proof + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) { FMLLog.log.error("[breeder automation] could not write proof", ex); }
        finished = true;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
