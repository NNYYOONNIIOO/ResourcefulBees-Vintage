package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.beecon.BlockBeecon;
import com.teamresourceful.resourcefulbees.beecon.ContainerBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.client.GuiBeecon;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import net.minecraft.client.Minecraft;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

/** Uses the real stock container, render callback, and Shift branch on a private profile. */
public final class BeeconClientLocaleProbe {
    static final String MODE = "resourcefulbees.smoke.beeconZhCn";
    private static final String WORLD = "RB-Beecon-ZhCn";
    private static final String MARK = "[beecon zh_cn] ";
    private static final String[] CASES = {"buckets", "shift-millibuckets", "speed-drain"};
    private static final String[][] LINES = {{"彩虹蜂蜜", "9.137 桶"}, {"彩虹蜂蜜", "9,137 mB"}, {"速度", "消耗：15.0mb/t"}};
    private static final int AMOUNT = 9137;
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
    private final List<List<String>> drawn = new ArrayList<>();
    private BlockPos pos;
    private boolean started, opened, capturing, finished;
    private int frame;
    private ByteBuffer keys;

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() < deadline, "Beecon client expired at frame " + frame + ", opened=" + opened);
            if (!started && mc.currentScreen instanceof GuiMainMenu) {
                Path profile = mc.mcDataDir.toPath();
                require(Files.isRegularFile(profile.resolve(".rb-beecon-zh-cn")) && !Files.exists(profile.resolve("saves").resolve(WORLD)),
                        "Use an isolated Beecon probe profile");
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                require(ffd != null && "1.7.1".equals(ffd.getVersion()) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                        && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong Beecon client runtime");
                require("zh_cn".equals(mc.getLanguageManager().getCurrentLanguage().getLanguageCode()), "Not a zh_cn client");
                mc.gameSettings.renderDistanceChunks = 3;
                mc.gameSettings.pauseOnLostFocus = false;
                started = true;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9983436L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
                return;
            }
            if (mc.player == null || mc.world == null || mc.getIntegratedServer() == null) return;
            if (mc.currentScreen instanceof GuiIngameMenu) mc.displayGuiScreen(null);
            if (pos == null && mc.currentScreen == null && mc.player.ticksExisted >= 20) {
                IntegratedServer server = mc.getIntegratedServer();
                UUID playerId = mc.player.getUniqueID();
                FutureTask<BlockPos> place = new FutureTask<>(() -> {
                    EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(playerId);
                    require(player != null, "Missing integrated player");
                    WorldServer world = player.getServerWorld();
                    BlockPos at = player.getPosition().east(2);
                    world.setBlockState(at.down(), Blocks.STONE.getDefaultState());
                    require(world.setBlockState(at, BeeconContent.BEECON.getDefaultState()
                            .withProperty(BlockBeecon.BEAM, false).withProperty(BlockBeecon.SOUND, false)), "Cannot place the real Beecon");
                    TileBeecon tile = (TileBeecon) world.getTileEntity(at);
                    require(tile != null && !tile.active() && tile.tank().fill(
                            new FluidStack(FluidRegistry.getFluid("resourcefulbees_rainbow_honey"), AMOUNT), true) == AMOUNT,
                            "Cannot fill inactive Beecon with 9137 mB");
                    return at;
                });
                server.addScheduledTask(place);
                pos = place.get(5, TimeUnit.SECONDS);
            } else if (!opened && pos != null && mc.currentScreen == null && mc.world.getTileEntity(pos) instanceof TileBeecon) {
                require(mc.playerController.processRightClickBlock(mc.player, mc.world, pos, EnumFacing.UP,
                        new Vec3d(pos.getX() + .5, pos.getY() + 1, pos.getZ() + .5), EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                        "Client could not right click the Beecon");
                opened = true;
            } else if (frame == CASES.length) {
                FMLLog.log.info(MARK + "PASS: language=zh_cn, Forge={}, FFD=1.7.1, Java=1.8.0_202; 3 tooltips", ForgeVersion.getVersion());
                finish(mc, "PASS");
            }
        } catch (Exception error) { fail(mc, error); }
    }

    @SubscribeEvent public void draw(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (finished || !opened || frame >= CASES.length || !(event.getGui() instanceof GuiBeecon)) return;
        Minecraft mc = Minecraft.getMinecraft();
        GuiBeecon gui = (GuiBeecon) event.getGui();
        ContainerBeecon menu = (ContainerBeecon) gui.inventorySlots;
        if (!pos.equals(menu.tile().getPos()) || menu.tile().tank().getFluidAmount() != AMOUNT || menu.tile().availableEffects().isEmpty()) return;
        try {
            require(new ScaledResolution(mc).getScaleFactor() == 2, "Wrong Beecon GUI scale");
            if (keys == null) {
                Field field = Keyboard.class.getDeclaredField("keyDownBuffer");
                field.setAccessible(true);
                keys = (ByteBuffer) field.get(null);
            }
            byte left = keys.get(Keyboard.KEY_LSHIFT), right = keys.get(Keyboard.KEY_RSHIFT);
            drawn.clear();
            capturing = true;
            event.setCanceled(true);
            try {
                keys.put(Keyboard.KEY_LSHIFT, frame == 1 ? (byte) 1 : 0);
                keys.put(Keyboard.KEY_RSHIFT, (byte) 0);
                gui.drawScreen(gui.getGuiLeft() + (frame == 2 ? 43 : 24), gui.getGuiTop() + (frame == 2 ? 22 : 50), event.getRenderPartialTicks());
            } finally {
                capturing = false;
                keys.put(Keyboard.KEY_LSHIFT, left);
                keys.put(Keyboard.KEY_RSHIFT, right);
            }
            List<String> expected = Arrays.asList(LINES[frame]);
            require(drawn.size() == 1 && expected.equals(drawn.get(0)), "Wrong " + CASES[frame] + " tooltip: " + drawn);
            String name = "beecon-zh-cn-" + CASES[frame] + ".png";
            ScreenShotHelper.saveScreenshot(mc.mcDataDir, name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            require(Files.isRegularFile(mc.mcDataDir.toPath().resolve("screenshots").resolve(name)), "Did not capture " + name);
            FMLLog.log.info(MARK + "{}: {} / {}", CASES[frame], expected.get(0), expected.get(1));
            ++frame;
        } catch (Exception error) { fail(mc, error); }
    }

    @SubscribeEvent public void tooltip(RenderTooltipEvent.PostText event) {
        if (capturing && event.getStack().isEmpty()) drawn.add(new ArrayList<>(event.getLines()));
    }

    private void fail(Minecraft mc, Exception error) {
        FMLLog.log.error(MARK + "Failed Beecon client verification", error);
        try { finish(mc, "FAIL: " + error); } catch (Exception write) { FMLLog.log.error(MARK + "Missing verdict", write); }
    }

    private void finish(Minecraft mc, String result) throws Exception {
        finished = true;
        try {
            Files.write(mc.mcDataDir.toPath().resolve("coal-smoke-result.txt"), (result + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } finally { mc.shutdown(); }
    }
}
