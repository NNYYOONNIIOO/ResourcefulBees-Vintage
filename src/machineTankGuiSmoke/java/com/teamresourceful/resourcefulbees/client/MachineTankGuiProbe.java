package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.honey.TileHoneyTank;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.input.Keyboard;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Optional probe: open the actual machine menus, fill them on the integrated server and read Forge's drawn tooltips. */
@Mod(modid = MachineTankGuiProbe.ID, name = "Machine tank GUI probe", version = "1", clientSideOnly = true,
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees")
@Mod.EventBusSubscriber(modid = MachineTankGuiProbe.ID, value = Side.CLIENT)
public final class MachineTankGuiProbe {
    static final String ID = "rb_machine_tank_gui_probe";
    private static final String WORLD = "rb-machine-tank-gui";
    private static final String CUSTOM_DATA_PHASE = System.getProperty("rb.machineTankGui.solidificationCustomData", "");
    private static final SolidificationComponentsProbe COMPONENTS = Boolean.getBoolean("rb.machineTankGui.solidificationComponents")
            || !CUSTOM_DATA_PHASE.isEmpty() ? new SolidificationComponentsProbe(CUSTOM_DATA_PHASE) : null;
    private static final String R58_LOCALE = System.getProperty("rb.machineTankGui.r58Locale", "");
    private static final R58TankTextProbe R58 = R58_LOCALE.isEmpty() ? null : new R58TankTextProbe(R58_LOCALE);
    private static final String[] SLOT_TEXT = {"Tank Capacity Upgrade", "Energy Capacity Upgrade",
            "Energy Transfer Upgrade", "Energy Generation Upgrade"};
    private static final String[] SLOT_KEYS = {"tank_capacity", "energy_capacity", "energy_transfer", "energy_generation"};
    private static final int SCALE = Integer.getInteger("rb.machineTankGui.scale", 0);
    private static final String[] NAMES = {"honey-pot", "honey-generator", "solidification-chamber"};
    private static final int[] X = {129, 28, 67}, Y = {16, 16, 12}, WIDTH = {12, 12, 14}, HEIGHT = {54, 54, 62};
    private static final long START = System.nanoTime();
    private static final List<String> EVIDENCE = new ArrayList<>();
    private static List<String> tooltip = Collections.emptyList();
    private static BlockPos[] positions;
    private static ByteBuffer keyboard;
    private static BufferedImage empty;
    private static boolean started, finished;
    private static int machine, step, frames, paintedFluid, paintedEnergy;

    private static boolean enabled() { return SCALE > 0 && !finished; }
    private static int machineCount() { return R58 == null ? NAMES.length : 2; }
    private static boolean shiftHeld() { return step == 10 || (R58 != null && step == 18); }

    private static String tankUnit(String number, boolean buckets) {
        if (R58 == null) return number + (buckets ? " Buckets" : " mB");
        return I18n.format("gui.resourcefulbees.beecon.tank." + (buckets ? "buckets" : "millibuckets"), number);
    }

    @SubscribeEvent public static void frame(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (COMPONENTS != null) { COMPONENTS.frame(event); return; }
        if (!enabled() || !matches(event.getGui())) return;
        Minecraft mc = Minecraft.getMinecraft();
        GuiContainer gui = (GuiContainer) event.getGui();
        int x = X[machine], y = Y[machine];
        switch (step) {
            case 2: break; // First pixel inside the tank.
            case 3: --x; break; // Left frame, not part of the widget.
            case 4: x += WIDTH[machine]; break; // Right frame, exclusive upper bound.
            case 5: y += HEIGHT[machine]; break; // Bottom frame.
            case 6: if (machine == 1) { x = 136; y = 16; } else { x = -4; y = 0; } break;
            case 9: case 10: x += WIDTH[machine] - 1; y += HEIGHT[machine] - 1; break;
            case 11: case 12: case 13: case 14: x = 61 + (step - 11) * 18; y = 62; break;
            case 15: x = 101; y = 62; break;
            case 16: case 17: case 18: x += WIDTH[machine] / 2; y += 2; break;
            default: x = -4; y = 0;
        }
        try {
            // Use the real GuiScreen.isShiftKeyDown during this one draw without input to the desktop.
            if (keyboard == null) {
                Field field = Keyboard.class.getDeclaredField("keyDownBuffer");
                field.setAccessible(true);
                keyboard = (ByteBuffer) field.get(null);
            }
            byte previous = keyboard.get(Keyboard.KEY_LSHIFT);
            tooltip = Collections.emptyList();
            event.setCanceled(true);
            try {
                keyboard.put(Keyboard.KEY_LSHIFT, shiftHeld() ? (byte) 1 : 0);
                if (R58 != null && (step == 1 || step == 19)) {
                    R58.drawPanel(mc, gui, gui.getGuiLeft() + x, gui.getGuiTop() + y, machine == 0);
                } else gui.drawScreen(gui.getGuiLeft() + x, gui.getGuiTop() + y, mc.getRenderPartialTicks());
            } finally {
                keyboard.put(Keyboard.KEY_LSHIFT, previous);
            }
            TileHoneyTank tile = (TileHoneyTank) mc.world.getTileEntity(positions[machine]);
            paintedFluid = tile.tank().getFluidAmount();
            paintedEnergy = tile instanceof TileHoneyGenerator ? ((TileHoneyGenerator) tile).energy().getEnergyStored() : 0;
            ++frames;
        } catch (Throwable e) { fail(mc, e); }
    }

    @SubscribeEvent public static void tooltip(RenderTooltipEvent.PostText event) {
        if (COMPONENTS != null) { COMPONENTS.tooltip(event); return; }
        if (enabled() && matches(Minecraft.getMinecraft().currentScreen)) {
            tooltip = new ArrayList<>();
            for (String line : event.getLines()) tooltip.add(TextFormatting.getTextWithoutFormattingCodes(line));
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (COMPONENTS != null) { COMPONENTS.tick(); return; }
        if (!enabled()) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            check(System.nanoTime() - START < TimeUnit.SECONDS.toNanos(150), "timed out");
            if (!started) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                check(new File(mc.mcDataDir, ".rb-machine-tank-fixture").isFile() && !new File(mc.mcDataDir, "saves/" + WORLD).exists(),
                        "use a fresh isolated fixture profile");
                if (R58 != null) R58.checkLocale(mc);
                mc.gameSettings.renderDistanceChunks = 3;
                mc.gameSettings.pauseOnLostFocus = false;
                started = true;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
                return;
            }
            run(mc);
        } catch (Throwable e) { fail(mc, e); }
    }

    private static void run(Minecraft mc) throws Exception {
        if (mc.player == null || mc.world == null || mc.getIntegratedServer() == null) return;
        if (positions == null) {
            if (mc.currentScreen != null || mc.player.ticksExisted < 20) return;
            positions = server(mc, () -> {
                EntityPlayerMP p = player(mc);
                WorldServer world = (WorldServer) p.world;
                BlockPos pos = p.getPosition();
                BlockPos[] result = Arrays.copyOf(new BlockPos[]{pos.east(2), pos.north(2), pos.west(2)}, machineCount());
                Block[] blocks = {HoneyPotContent.POT, GeneratorContent.GENERATOR, SolidificationContent.CHAMBER};
                for (int i = 0; i < result.length; i++) world.setBlockState(result[i], blocks[i].getDefaultState());
                return result;
            });
            return;
        }
        if (machine == machineCount()) {
            if (R58 != null) R58.checkLocale(mc);
            finish(mc, "PASS");
            return;
        }
        BlockPos pos = positions[machine];
        if (step == 0) {
            if (mc.currentScreen != null || !(mc.world.getTileEntity(pos) instanceof TileHoneyTank)) return;
            mc.playerController.processRightClickBlock(mc.player, mc.world, pos, EnumFacing.UP,
                    new Vec3d(pos.getX() + .5, pos.getY() + 1, pos.getZ() + .5), EnumHand.MAIN_HAND);
            advance();
            return;
        }
        if (!matches(mc.currentScreen) || frames < 2) return;
        GuiContainer gui = (GuiContainer) mc.currentScreen;
        TileHoneyTank tile = (TileHoneyTank) mc.world.getTileEntity(pos);
        switch (step) {
            case 1:
                if (machine == 1 && tile.tank().getCapacity() == 0) return;
                checkTile(tile, 0, machine == 0 ? 1024000 : 64000);
                verifySlots(gui);
                empty = capture(mc, "empty");
                if (R58 != null) R58.panel(machine == 0 ? "pot-panel-empty" : "generator-panel-empty",
                        gui, paintedFluid, imageName("empty"));
                break;
            case 2:
                hover(I18n.format("tile.air.name"), tankUnit("0", false));
                capture(mc, "empty-hover");
                if (R58 != null && machine == 0) recordPotHover(mc, pos, gui, "pot-hover-empty", "empty-hover");
                break;
            case 3: case 4: case 5:
                hover();
                if (step == 3) capture(mc, "outside-hover");
                if (step == 5) {
                    if (machine == 1) {
                        server(mc, () -> ((TileHoneyGenerator) serverTile(mc, pos)).energy().receiveEnergy(50000, false));
                    } else fillHalf(mc, pos);
                }
                break;
            case 6:
                if (machine == 1) {
                    if (paintedEnergy != 50000) return;
                    hover("50,000 / 100,000 RF");
                    capture(mc, "half-rf-hover");
                }
                break;
            case 7:
                if (machine == 1) {
                    BufferedImage halfBattery = capture(mc, "half-rf");
                    verifyMeter(empty, halfBattery, gui, 136, 16, 12, 54, 27);
                    fillHalf(mc, pos);
                }
                break;
            case 8:
                int capacity = machine == 0 ? 1024000 : 64000;
                if (paintedFluid != capacity / 2 || (machine == 1 && paintedEnergy != 100000)) return;
                checkTile(tile, capacity / 2, capacity);
                BufferedImage half = capture(mc, "half-fluid");
                verifyMeter(empty, half, gui, X[machine], Y[machine], WIDTH[machine], HEIGHT[machine], HEIGHT[machine] / 2);
                if (machine == 1) verifyMeter(empty, half, gui, 136, 16, 12, 54, 54);
                if (machine == 0) verifyNameBounds(gui, empty, half);
                break;
            case 9:
                hover(fluidName(), tankUnit(machine == 0 ? "512" : "32", true));
                capture(mc, "filled-hover");
                break;
            case 10:
                hover(fluidName(), tankUnit(machine == 0 ? "512,000" : "32,000", false));
                capture(mc, "filled-shift");
                if (machine == 0) { setPotLevel(mc, pos, 499); go(16); return; }
                if (machine == 2) { go(15); return; }
                break;
            case 11: case 12: case 13: case 14:
                int index = step - 11;
                hover(R58 == null ? SLOT_TEXT[index]
                        : I18n.format("gui.resourcefulbees.honey_generator.slot." + SLOT_KEYS[index]));
                String shot = index == 0 ? "empty-upgrade-hover" : "empty-upgrade-hover-" + index;
                if (index == 0 || R58 != null) capture(mc, shot);
                if (R58 != null) R58.upgradeHover(index, gui, tooltip, imageName(shot));
                if (step == 14) { nextMachine(mc); return; }
                break;
            case 15:
                check(gui.inventorySlots.getSlot(0).getStack().getItem() == Item.getItemFromBlock(Blocks.STONE), "output slot did not receive the server's stack");
                hover(new ItemStack(Blocks.STONE).getDisplayName());
                capture(mc, "output-hover");
                nextMachine(mc);
                return;
            case 16:
                if (paintedFluid != 499) return;
                hover(fluidName(), tankUnit("499", false));
                if (R58 != null) {
                    capture(mc, "499-hover");
                    recordPotHover(mc, pos, gui, "pot-hover-499", "499-hover");
                }
                setPotLevel(mc, pos, 500);
                break;
            case 17:
                if (paintedFluid != 500) return;
                hover(fluidName(), tankUnit("0.5", true));
                if (R58 == null) { nextMachine(mc); return; }
                capture(mc, "500-hover");
                recordPotHover(mc, pos, gui, "pot-hover-500", "500-hover");
                break;
            case 18:
                if (paintedFluid != 500) return;
                hover(fluidName(), tankUnit("500", false));
                capture(mc, "500-shift");
                recordPotHover(mc, pos, gui, "pot-hover-500-shift", "500-shift");
                break;
            case 19:
                if (paintedFluid != 500) return;
                capture(mc, "500-panel");
                R58.panel("pot-panel-500", gui, paintedFluid, imageName("500-panel"));
                nextMachine(mc);
                return;
            default: throw new IllegalStateException("unexpected step");
        }
        advance();
    }

    private static void recordPotHover(Minecraft mc, BlockPos pos, GuiContainer gui, String lane, String shot) throws Exception {
        int serverMb = server(mc, () -> serverTile(mc, pos).tank().getFluidAmount());
        R58.tankHover(lane, gui, paintedFluid, serverMb, shiftHeld(), tooltip, imageName(shot));
    }

    private static void verifySlots(GuiContainer gui) {
        int offset = machine == 0 ? 0 : machine == 1 ? 4 : 1;
        check(gui.inventorySlots.inventorySlots.size() == 36 + offset, "wrong slot count");
        for (int i = 0; i < 36; ++i) checkSlot(gui, offset + i, 8 + 18 * (i % 9), i < 27 ? 84 + 18 * (i / 9) : 142);
        if (machine == 1) for (int i = 0; i < 4; ++i) checkSlot(gui, i, 53 + 18 * i, 54);
        if (machine == 2) checkSlot(gui, 0, 93, 54);
    }

    private static void checkSlot(GuiContainer gui, int index, int x, int y) {
        Slot slot = gui.inventorySlots.getSlot(index);
        check(slot.xPos == x && slot.yPos == y, "wrong position at slot " + index);
    }

    private static String imageName(String id) { return NAMES[machine] + '-' + id + ".png"; }

    private static BufferedImage capture(Minecraft mc, String id) throws Exception {
        check(new ScaledResolution(mc).getScaleFactor() == SCALE, "client did not use GUI scale " + SCALE);
        String name = imageName(id);
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        BufferedImage image = ImageIO.read(new File(mc.mcDataDir, "screenshots/" + name));
        check(image != null, "failed to capture " + name);
        EVIDENCE.add(name);
        return image;
    }

    private static void verifyMeter(BufferedImage empty, BufferedImage filled, GuiContainer gui, int x, int y, int width, int height, int fill) {
        int left = (gui.getGuiLeft() + x) * SCALE, top = (gui.getGuiTop() + y) * SCALE;
        for (int row = 0; row < height * SCALE; ++row) {
            int changed = 0;
            for (int i = 0; i < width * SCALE; ++i) {
                if (empty.getRGB(left + i, top + row) != filled.getRGB(left + i, top + row)) ++changed;
            }
            check(row < (height - fill) * SCALE ? changed == 0 : changed > width * SCALE / 2,
                    "wrong fill in meter at " + x + ", physical row " + row + ": " + changed + " changed pixels");
        }
    }

    private static void verifyNameBounds(GuiContainer gui, BufferedImage empty, BufferedImage filled) {
        int top = (gui.getGuiTop() + 26) * SCALE;
        boolean longName = Minecraft.getMinecraft().fontRenderer.getStringWidth(fluidName()) > 78;
        check(longName == Boolean.getBoolean("rb.machineTankGui.longName"), "wrong fluid name fixture");
        if (!longName) return;
        for (int y = top; y < top + 11 * SCALE; ++y) {
            int leftFrame = (gui.getGuiLeft() + 36) * SCALE;
            int rightFrame = (gui.getGuiLeft() + 118) * SCALE;
            for (int x = leftFrame; x < leftFrame + 4 * SCALE; ++x)
                check(empty.getRGB(x, y) == filled.getRGB(x, y), "fluid name escaped left edge");
            for (int x = rightFrame; x < rightFrame + 8 * SCALE; ++x)
                check(empty.getRGB(x, y) == filled.getRGB(x, y), "fluid name escaped right edge");
        }
    }

    private static void fillHalf(Minecraft mc, BlockPos pos) throws Exception {
        server(mc, () -> {
            TileHoneyTank tile = serverTile(mc, pos);
            if (tile instanceof TileHoneyGenerator) ((TileHoneyGenerator) tile).energy().receiveEnergy(50000, false);
            if (tile instanceof TileSolidificationChamber) ((TileSolidificationChamber) tile).output().setStackInSlot(0, new ItemStack(Blocks.STONE, 64));
            int amount = tile.tank().getCapacity() / 2;
            check(tile.tank().fill(new FluidStack(fluid(), amount), true) == amount, "fixture fill rejected");
            return true;
        });
    }

    private static void setPotLevel(Minecraft mc, BlockPos pos, int amount) throws Exception {
        server(mc, () -> {
            TileHoneyTank tile = serverTile(mc, pos);
            tile.tank().drain(Integer.MAX_VALUE, true);
            check(tile.tank().fill(new FluidStack(fluid(), amount), true) == amount, "fixture fill rejected");
            return true;
        });
    }

    private static void checkTile(TileHoneyTank tile, int amount, int capacity) {
        check(tile != null && tile.tank().getFluidAmount() == amount && tile.tank().getCapacity() == capacity,
                "wrong client tank snapshot");
        if (amount > 0) check(tile.tank().getFluid().getFluid() == fluid(), "wrong synced fluid type");
    }

    private static Fluid fluid() { return FluidRegistry.getFluid(machine == 0 ? "resourcefulbees_catnip_honey" : "resourcefulbees_honey"); }
    private static String fluidName() { return new FluidStack(fluid(), 1).getLocalizedName(); }

    private static boolean matches(Object gui) {
        return machine == 0 && gui instanceof GuiHoneyPot || machine == 1 && gui instanceof GuiHoneyGenerator
                || machine == 2 && gui instanceof GuiSolidification;
    }

    private static void hover(String... expected) {
        List<String> target = Arrays.asList(expected);
        boolean matches = tooltip.equals(target);
        if (!matches && expected.length == 2 && tooltip.size() > 2) {
            // Forge wraps a long fluid name to fit near the screen edge. The final amount must still match exactly.
            int last = tooltip.size() - 1;
            matches = String.join(" ", tooltip.subList(0, last)).equals(expected[0]) && tooltip.get(last).equals(expected[1]);
        }
        check(matches, "tooltip: " + tooltip + ", expected " + target);
    }
    static EntityPlayerMP player(Minecraft mc) { return mc.getIntegratedServer().getPlayerList().getPlayers().get(0); }
    private static TileHoneyTank serverTile(Minecraft mc, BlockPos pos) { return (TileHoneyTank) player(mc).world.getTileEntity(pos); }
    static <T> T server(Minecraft mc, Callable<T> call) throws Exception {
        FutureTask<T> task = new FutureTask<>(call);
        mc.getIntegratedServer().addScheduledTask(task);
        return task.get(5, TimeUnit.SECONDS);
    }

    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
    private static void go(int to) { step = to; frames = 0; }
    private static void advance() { go(step + 1); }
    private static void nextMachine(Minecraft mc) { mc.player.closeScreen(); ++machine; go(0); }
    private static void fail(Minecraft mc, Throwable failure) {
        FMLLog.log.error("Machine tank GUI probe machine={} step={}", machine, step, failure);
        finish(mc, "FAIL machine=" + machine + " step=" + step + ": " + failure);
    }

    private static void finish(Minecraft mc, String state) {
        finished = true;
        try {
            List<String> lines = new ArrayList<>();
            lines.add(state);
            lines.addAll(EVIDENCE);
            if (R58 != null) R58.write(mc, state, EVIDENCE);
            else Files.write(new File(mc.mcDataDir, "machine-tank-gui-result.txt").toPath(), lines, StandardCharsets.UTF_8);
        } catch (Exception e) { throw new IllegalStateException(e); }
        finally { mc.shutdown(); }
    }
}
