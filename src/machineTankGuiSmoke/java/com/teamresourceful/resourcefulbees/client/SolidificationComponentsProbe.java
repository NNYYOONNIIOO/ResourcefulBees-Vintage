package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.ContainerSolidification;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;

import java.io.DataInputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Separate release-client scope: production reload -> world ticks -> real synchronized menu slot. */
final class SolidificationComponentsProbe {
    private static final String COMPONENTS = "solidification-components";
    private static final String CUSTOM_SCOPE = "solidification-custom-data";
    private static final String CUSTOM_DATA = "minecraft:custom_data";
    private static final ResourceLocation RAINBOW = new ResourceLocation("resourcefulbees:rainbow_honey_fluid_source");
    private static final ResourceLocation RECIPE = new ResourceLocation("resourcefulbees:solidification/rainbow_honey_block");
    private static final int INPUT = 1000, COST = 250, PROCESS_TICKS = 3, OBSERVE_TICKS = 2 * PROCESS_TICKS;

    private enum Case {
        TOOL("tool"), DIFFERENT_NBT("different-nbt"), NO_SPACE("no-space"), MERGED("merged"),
        CUSTOM_TOOL("custom-tool"), CUSTOM_DIFFERENT_BATCH("custom-different-batch"), CUSTOM_MERGED("custom-merged");
        final String id;
        Case(String id) { this.id = id; }

        boolean tool() { return this == TOOL || this == CUSTOM_TOOL; }
        boolean fresh() { return tool() || this == DIFFERENT_NBT || this == CUSTOM_DIFFERENT_BATCH; }
        boolean merged() { return this == MERGED || this == CUSTOM_MERGED; }

        ItemStack initial() {
            if (tool()) return ItemStack.EMPTY;
            if (this == CUSTOM_DIFFERENT_BATCH || this == CUSTOM_MERGED) {
                return batchIngots(62, this == CUSTOM_MERGED ? "rainbow" : "other");
            }
            return ingots(this == NO_SPACE ? 63 : 62, this == DIFFERENT_NBT ? 4 : 3);
        }
        ItemStack end() {
            if (tool()) {
                ItemStack tool = new ItemStack(Items.IRON_PICKAXE, 1, 7);
                tool.setRepairCost(3);
                tool.getTagCompound().setBoolean("Unbreakable", true);
                if (this == CUSTOM_TOOL) tool.getTagCompound().setTag(CUSTOM_DATA, toolPayload());
                return tool;
            }
            if (this == CUSTOM_MERGED) return batchIngots(64, "rainbow");
            return this == MERGED ? ingots(64, 3) : initial();
        }
        int remaining() { return tool() || merged() ? INPUT - COST : INPUT; }
    }

    private final long start = System.nanoTime();
    private final JsonArray rows = new JsonArray();
    private final String phase, scope, worldName, schema;
    private final boolean customData, read;
    private final Map<Case, BlockPos> savedPositions = new EnumMap<>(Case.class);
    private final Map<Case, Snapshot> anvil = new EnumMap<>(Case.class);
    private FutureTask<Void> save;
    private Case scenario;
    private BlockPos pos;
    private Snapshot before, serverReady;
    private boolean started, opened, drew, drawing, done;
    private String tooltip;
    private ItemStack tooltipStack = ItemStack.EMPTY;
    private String waiting = "main menu";

    SolidificationComponentsProbe(String phase) {
        check(phase.isEmpty() || phase.equals("write") || phase.equals("read"), "Unknown custom_data phase " + phase);
        this.phase = phase;
        this.customData = !phase.isEmpty();
        this.read = phase.equals("read");
        this.scope = customData ? CUSTOM_SCOPE : COMPONENTS;
        this.worldName = "rb-" + scope;
        this.schema = worldName + "/v1";
        this.scenario = customData ? Case.CUSTOM_TOOL : Case.TOOL;
    }

    void tick() {
        if (done) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            check(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(150), "Timed out waiting for " + waiting);
            if (!started) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                Path profile = mc.mcDataDir.toPath();
                Path world = profile.resolve("saves").resolve(worldName);
                check(Files.isRegularFile(profile.resolve(".rb-" + scope + "-fixture"))
                                && (read ? Files.isRegularFile(world.resolve("level.dat")) : !Files.exists(world)),
                        "Use the isolated " + scope + " scope in the shared runner");
                mc.gameSettings.renderDistanceChunks = 3;
                mc.gameSettings.pauseOnLostFocus = false;
                started = true;
                if (read) {
                    waiting = "read writer's Anvil chunks before opening world";
                    readAnvil(profile, world);
                }
                waiting = read ? "reopened integrated world" : "integrated world";
                mc.launchIntegratedServer(worldName, worldName, read ? null : new WorldSettings(648214L, GameType.CREATIVE, false, false,
                        WorldType.FLAT).enableCommands());
                return;
            }
            if (mc.world == null || mc.player == null || mc.getIntegratedServer() == null) return;
            if (read) {
                if (mc.player.ticksExisted >= 20) observeReopened(mc);
                return;
            }
            if (pos == null) {
                if (mc.currentScreen != null || mc.player.ticksExisted < 20) return;
                pos = MachineTankGuiProbe.server(mc, () -> prepareChamber(MachineTankGuiProbe.player(mc)));
                waiting = "placed chamber on client";
                return;
            }
            if (!opened) {
                if (mc.currentScreen != null || !(mc.world.getTileEntity(pos) instanceof TileSolidificationChamber)) return;
                mc.playerController.processRightClickBlock(mc.player, mc.world, pos, EnumFacing.UP,
                        new Vec3d(pos.getX() + .5, pos.getY() + 1, pos.getZ() + .5), EnumHand.MAIN_HAND);
                opened = true;
                waiting = "production chamber menu";
                return;
            }
            if (drew) {
                if (scenario.merged()) {
                    if (!customData || flushWrite(mc)) finish(mc, null);
                    return;
                }
                if (scenario.tool()) {
                    mc.player.closeScreen();
                    pos = null;
                    opened = false;
                }
                scenario = Case.values()[scenario.ordinal() + 1];
                before = serverReady = null;
                drew = false;
                return;
            }
            if (!(mc.currentScreen instanceof GuiSolidification)) return;
            GuiSolidification gui = (GuiSolidification) mc.currentScreen;
            Slot slot = outputSlot(gui);
            int window = gui.inventorySlots.windowId;
            if (before == null) {
                check(mc.player.openContainer == gui.inventorySlots && window > 0, "Client is not in an open chamber window");
                before = MachineTankGuiProbe.server(mc, () -> startCase(MachineTankGuiProbe.player(mc), window));
                waiting = "natural server ticks";
            } else if (serverReady == null) {
                Snapshot server = MachineTankGuiProbe.server(mc, () -> observeServer(MachineTankGuiProbe.player(mc), window));
                if (server.tick - before.tick < OBSERVE_TICKS) return;
                check(server.matches(scenario.remaining(), scenario.end()), "Wrong server result after natural ticks: " + server.json());
                Snapshot client = observeClient(mc, slot);
                waiting = "client tank and output slot sync; server=" + server.json() + "; client=" + client.json();
                if (!client.matches(server.honey, server.output)) return;
                serverReady = server;
                waiting = "real output tooltip frame";
            }
        } catch (Throwable error) { finish(mc, error); }
    }

    void frame(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (done || serverReady == null || drew || !(event.getGui() instanceof GuiSolidification)) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            GuiSolidification gui = (GuiSolidification) event.getGui();
            Slot slot = outputSlot(gui);
            Snapshot client = observeClient(mc, slot);
            check(client.matches(serverReady.honey, serverReady.output), "GUI slot or tank changed before draw: " + client.json());
            check(new ScaledResolution(mc).getScaleFactor() == 2, "Expected GUI scale 2");
            tooltip = null;
            tooltipStack = ItemStack.EMPTY;
            // Same draw path as the base probe, but hover the real slot without injecting desktop input.
            event.setCanceled(true);
            drawing = true;
            try {
                gui.drawScreen(gui.getGuiLeft() + slot.xPos + 8, gui.getGuiTop() + slot.yPos + 8, mc.getRenderPartialTicks());
            } finally { drawing = false; }
            String name = scope + "-" + scenario.id + ".png";
            ScreenShotHelper.saveScreenshot(mc.mcDataDir, name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            Path picture = mc.mcDataDir.toPath().resolve("screenshots").resolve(name);
            check(Files.isRegularFile(picture) && Files.size(picture) > 0, "Failed to capture " + name);
            check(ItemStack.areItemStacksEqual(client.output, tooltipStack)
                            && client.output.getDisplayName().equals(tooltip), "Wrong real output tooltip: " + tooltip);
            JsonObject row = new JsonObject();
            row.addProperty("case", scenario.id);
            row.addProperty("elapsed_world_ticks", serverReady.tick - before.tick);
            row.addProperty("window_id", gui.inventorySlots.windowId);
            if (customData) row.add("pos", posJson(pos));
            row.add("before", before.json());
            row.add("server", serverReady.json());
            row.add("client", client.json());
            row.addProperty("tooltip", tooltip);
            row.addProperty("screenshot", name);
            rows.add(row);
            drew = true;
        } catch (Throwable error) { finish(mc, error); }
    }

    void tooltip(RenderTooltipEvent.PostText event) {
        if (drawing && !event.getLines().isEmpty()) {
            tooltip = TextFormatting.getTextWithoutFormattingCodes(event.getLines().get(0));
            tooltipStack = event.getStack().copy();
        }
    }

    private BlockPos prepareChamber(EntityPlayerMP player) throws Exception {
        boolean tool = scenario.tool();
        WorldServer world = player.getServerWorld();
        check(!customData || world.provider.getDimension() == 0, "Expected Overworld chamber fixture");
        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/rb-" + scope);
        Files.createDirectories(pack);
        write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"Solidification release scope\",\"min_format\":101,\"max_format\":101}}");
        Path path = pack.resolve("data/resourcefulbees/recipe/solidification/rainbow_honey_block.json");
        Files.createDirectories(path.getParent());
        String result = tool ? "\"id\":\"minecraft:iron_pickaxe\",\"count\":1,\"components\":{\"minecraft:damage\":7,\"minecraft:repair_cost\":3,\"minecraft:unbreakable\":{}"
                : "\"id\":\"minecraft:iron_ingot\",\"count\":2,\"components\":{" + (customData ? "" : "\"minecraft:repair_cost\":3");
        if (customData) {
            result += (tool ? "," : "") + "\"minecraft:custom_data\":" + (tool
                    ? "{\"quest_batch\":\"rainbow\",\"serial\":4294967337,\"Damage\":91,\"RepairCost\":77,\"Unbreakable\":false,\"display\":{\"Name\":\"Payload only\"}}"
                    : "{\"quest_batch\":\"rainbow\"}");
        }
        result += "}";
        write(path, "{\"type\":\"resourcefulbees:solidification\",\"fluid\":{\"ingredient\":\"" + RAINBOW + "\",\"amount\":" + COST
                + "},\"time\":" + PROCESS_TICKS + ",\"result\":{" + result + "}}");
        SolidificationRecipes.Prepared previous = SolidificationRecipes.current();
        check(player.getServer().getCommandManager().executeCommand(player, "/reload") == 1, "Production reload command not handled");
        SolidificationRecipes.Prepared published = SolidificationRecipes.current();
        MachineDisplays.Solidification recipe = published.displays().stream().filter(row -> RECIPE.equals(row.id))
                .findFirst().orElseThrow(() -> new IllegalStateException("No published recipe for " + path));
        check(published != previous && recipe.amount == COST && recipe.fluids.contains(rainbow())
                        && ItemStack.areItemStacksEqual(recipe.result(), tool ? scenario.end()
                        : customData ? batchIngots(2, "rainbow") : ingots(2, 3)),
                "Production reload did not publish the component recipe: " + path);
        BlockPos spot = tool ? player.getPosition().west(2) : player.getPosition().east(2);
        check(player.getServerWorld().setBlockState(spot, SolidificationContent.CHAMBER.getDefaultState()), "Chamber placement failed at " + spot);
        return spot;
    }

    private Snapshot startCase(EntityPlayerMP player, int window) {
        TileSolidificationChamber chamber = serverChamber(player, window);
        check(chamber.tank().getFluidAmount() == (scenario.fresh() ? 0 : INPUT),
                "Unexpected tank at case start");
        if (scenario.fresh()) {
            check(chamber.output().getStackInSlot(0).isEmpty(), "Fresh chamber output not empty");
        }
        // Seed only the stackable controls. The positive tool is never put into either output by the fixture.
        if (!scenario.tool()) chamber.output().setStackInSlot(0, scenario.initial());
        if (scenario.fresh()) {
            check(chamber.tank().fill(new FluidStack(rainbow(), INPUT), true) == INPUT, "Fixture fill rejected");
        }
        Snapshot start = observeServer(player, window);
        check(start.matches(INPUT, scenario.initial()), "Wrong initial output or tank: " + start.json());
        return start;
    }

    private TileSolidificationChamber serverChamber(EntityPlayerMP player, int window) {
        check(player.openContainer instanceof ContainerSolidification && player.openContainer.windowId == window,
                "No matching server chamber menu for window " + window);
        return (TileSolidificationChamber) player.getServerWorld().getTileEntity(pos);
    }

    private Snapshot observeServer(EntityPlayerMP player, int window) {
        TileSolidificationChamber chamber = serverChamber(player, window);
        ItemStack stack = chamber.output().getStackInSlot(0);
        check(ItemStack.areItemStacksEqual(stack, player.openContainer.getSlot(0).getStack()), "Server menu does not expose the chamber output");
        return new Snapshot(chamber, stack, player.getServerWorld().getTotalWorldTime());
    }

    private Snapshot observeClient(Minecraft mc, Slot slot) {
        return new Snapshot((TileSolidificationChamber) mc.world.getTileEntity(pos), slot.getStack(), 0);
    }

    private static Slot outputSlot(GuiSolidification gui) {
        check(gui.inventorySlots instanceof ContainerSolidification && gui.inventorySlots.inventorySlots.size() == 37,
                "Wrong chamber container or number of slots");
        Slot slot = gui.inventorySlots.getSlot(0);
        check(slot.xPos == 93 && slot.yPos == 54, "Wrong output slot position");
        return slot;
    }

    private final class Snapshot {
        final int honey;
        final ItemStack output;
        final long tick;
        Snapshot(TileSolidificationChamber chamber, ItemStack output, long tick) {
            check(chamber != null && chamber.tank().getCapacity() == TileSolidificationChamber.CAPACITY, "Missing chamber or wrong tank capacity");
            FluidStack fluid = chamber.tank().getFluid();
            check(fluid == null || fluid.getFluid() == rainbow(), "Wrong registered tank fluid: " + fluid);
            this.honey = chamber.tank().getFluidAmount();
            this.output = output.copy();
            this.tick = tick;
        }
        boolean matches(int amount, ItemStack stack) {
            return honey == amount && ItemStack.areItemStacksEqual(output, stack);
        }
        JsonObject json() {
            NBTTagCompound tag = output.getTagCompound();
            JsonObject stack = new JsonObject();
            stack.addProperty("item", output.isEmpty() ? "minecraft:air" : output.getItem().getRegistryName().toString());
            stack.addProperty("count", output.getCount());
            stack.addProperty("damage", output.getItemDamage());
            stack.addProperty("repair_cost", output.getRepairCost());
            stack.addProperty("unbreakable", tag != null && tag.hasKey("Unbreakable", NBT.TAG_BYTE) && tag.getByte("Unbreakable") == 1);
            JsonObject data = new JsonObject();
            data.addProperty("honey_mb", honey);
            if (customData) {
                NBTTagCompound payload = output.getSubCompound(CUSTOM_DATA);
                stack.add("custom_data", payload == null ? JsonNull.INSTANCE : typedPayload(payload));
            }
            data.add("output", stack);
            return data;
        }
    }

    private boolean flushWrite(Minecraft mc) throws Exception {
        if (save == null) {
            waiting = "save and flush both completed chambers";
            save = new FutureTask<>(() -> {
                WorldServer world = MachineTankGuiProbe.player(mc).getServerWorld();
                world.saveAllChunks(true, null);
                world.flushToDisk();
                return null;
            });
            mc.getIntegratedServer().addScheduledTask(save);
        }
        if (!save.isDone()) return false;
        save.get();
        return true;
    }

    private void readAnvil(Path profile, Path world) throws Exception {
        JsonObject writer = new JsonParser().parse(new String(Files.readAllBytes(profile.resolve(scope + "-write-result.json")),
                StandardCharsets.UTF_8)).getAsJsonObject();
        check(schema.equals(writer.get("schema").getAsString()) && "write".equals(writer.get("phase").getAsString())
                && "PASS".equals(writer.get("status").getAsString()), "Missing a successful custom_data writer");
        JsonArray written = writer.getAsJsonArray("rows");
        for (Case checkpoint : new Case[] {Case.CUSTOM_TOOL, Case.CUSTOM_MERGED}) {
            JsonObject row = written.get(checkpoint.tool() ? 0 : 2).getAsJsonObject();
            check(checkpoint.id.equals(row.get("case").getAsString()), "Unexpected writer row");
            JsonArray xyz = row.getAsJsonArray("pos");
            BlockPos target = new BlockPos(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt());
            Path region = world.resolve("region/r." + (target.getX() >> 9) + "." + (target.getZ() >> 9) + ".mca");
            check(Files.isRegularFile(region), "Missing saved Anvil region " + region);
            RegionFile file = new RegionFile(region.toFile());
            try (DataInputStream chunk = file.getChunkDataInputStream((target.getX() >> 4) & 31, (target.getZ() >> 4) & 31)) {
                check(chunk != null, "Missing saved Anvil chunk at " + target);
                NBTTagCompound level = CompressedStreamTools.read(chunk).getCompoundTag("Level");
                check(level.getInteger("xPos") == target.getX() >> 4 && level.getInteger("zPos") == target.getZ() >> 4,
                        "Wrong saved Anvil chunk for " + target);
                NBTTagList tiles = level.getTagList("TileEntities", NBT.TAG_COMPOUND);
                for (int i = 0; i < tiles.tagCount(); i++) {
                    NBTTagCompound tag = tiles.getCompoundTagAt(i);
                    if (tag.getInteger("x") != target.getX() || tag.getInteger("y") != target.getY() || tag.getInteger("z") != target.getZ()) continue;
                    TileEntity loaded = TileEntity.create(null, tag);
                    check(loaded instanceof TileSolidificationChamber && !anvil.containsKey(checkpoint), "Wrong or duplicate Anvil chamber at " + target);
                    Snapshot snapshot = checkpoint((TileSolidificationChamber) loaded, checkpoint, "before any world ticks");
                    anvil.put(checkpoint, snapshot);
                }
            } finally { file.close(); }
            check(anvil.containsKey(checkpoint), "No persisted chamber at " + target);
            savedPositions.put(checkpoint, target);
        }
    }

    private void observeReopened(Minecraft mc) throws Exception {
        JsonArray loaded = MachineTankGuiProbe.server(mc, () -> {
            WorldServer world = MachineTankGuiProbe.player(mc).getServerWorld();
            check(world.provider.getDimension() == 0, "Read did not join the saved Overworld");
            JsonArray observations = new JsonArray();
            for (Map.Entry<Case, BlockPos> entry : savedPositions.entrySet()) {
                Case checkpoint = entry.getKey();
                BlockPos target = entry.getValue();
                if (!world.isBlockLoaded(target)) return null;
                TileEntity tile = world.getTileEntity(target);
                check(tile instanceof TileSolidificationChamber, "Reloaded world has no chamber at " + target);
                JsonObject row = new JsonObject();
                row.addProperty("case", checkpoint.id);
                row.add("pos", posJson(target));
                row.add("anvil", anvil.get(checkpoint).json());
                row.add("reopened", checkpoint((TileSolidificationChamber) tile, checkpoint, "reopened world").json());
                observations.add(row);
            }
            return observations;
        });
        if (loaded != null) {
            rows.addAll(loaded);
            finish(mc, null);
        }
    }

    private Snapshot checkpoint(TileSolidificationChamber chamber, Case at, String origin) {
        Snapshot snapshot = new Snapshot(chamber, chamber.output().getStackInSlot(0), 0);
        check(snapshot.matches(at.remaining(), at.end()), "Wrong " + origin + " stack or tank: " + at.id + ": " + snapshot.json());
        return snapshot;
    }

    private static JsonArray posJson(BlockPos pos) {
        JsonArray xyz = new JsonArray();
        xyz.add(pos.getX());
        xyz.add(pos.getY());
        xyz.add(pos.getZ());
        return xyz;
    }

    private static JsonObject typedPayload(NBTTagCompound input) {
        JsonObject result = new JsonObject();
        for (String key : input.getKeySet()) {
            JsonArray typed = new JsonArray();
            int type = input.getTag(key).getId();
            typed.add(type);
            switch (type) {
                case NBT.TAG_BYTE: typed.add(input.getByte(key)); break;
                case NBT.TAG_LONG: typed.add(input.getLong(key)); break;
                case NBT.TAG_STRING: typed.add(input.getString(key)); break;
                case NBT.TAG_COMPOUND: typed.add(typedPayload(input.getCompoundTag(key))); break;
                default: throw new IllegalStateException("Unexpected fixture payload tag type " + type + " at " + key);
            }
            result.add(key, typed);
        }
        return result;
    }

    private static NBTTagCompound toolPayload() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("quest_batch", "rainbow");
        tag.setLong("serial", 4294967337L);
        tag.setByte("Damage", (byte) 91);
        tag.setByte("RepairCost", (byte) 77);
        tag.setBoolean("Unbreakable", false);
        NBTTagCompound display = new NBTTagCompound();
        display.setString("Name", "Payload only");
        tag.setTag("display", display);
        return tag;
    }

    private static ItemStack batchIngots(int count, String batch) {
        ItemStack stack = new ItemStack(Items.IRON_INGOT, count);
        stack.getOrCreateSubCompound(CUSTOM_DATA).setString("quest_batch", batch);
        return stack;
    }

    private static Fluid rainbow() {
        Fluid fluid = HoneyContent.fromUpstream(RAINBOW);
        check(fluid != null, "Missing registered rainbow honey");
        return fluid;
    }
    private static ItemStack ingots(int count, int repairCost) {
        ItemStack stack = new ItemStack(Items.IRON_INGOT, count);
        stack.setRepairCost(repairCost);
        return stack;
    }
    private static void write(Path file, String text) throws Exception {
        Files.write(file, (text + '\n').getBytes(StandardCharsets.UTF_8));
    }
    private static void check(boolean value, String message) { if (!value) throw new IllegalStateException(message); }

    private void finish(Minecraft mc, Throwable failure) {
        done = true;
        JsonObject report = new JsonObject();
        report.addProperty("schema", schema);
        report.addProperty("status", failure == null ? "PASS" : "FAIL");
        if (customData) {
            report.addProperty("phase", phase);
            report.addProperty("jvm_started_at_ms", ManagementFactory.getRuntimeMXBean().getStartTime());
            if (!read) report.addProperty("flushed", failure == null);
        }
        report.add("rows", rows);
        if (failure != null) {
            report.addProperty("error", scenario.id + ": " + waiting + ": " + failure);
            FMLLog.log.error("Solidification components probe failed in {} ({})", scenario.id, waiting, failure);
        }
        try {
            Files.write(mc.mcDataDir.toPath().resolve(scope + (customData ? "-" + phase : "") + "-result.json"),
                    (report.toString() + '\n').getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (Exception error) { FMLLog.log.error("Could not write solidification components result", error); }
        finally { mc.shutdown(); }
    }
}
