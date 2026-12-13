package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.GuiBeepedia;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.BlockFarmland;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.FarmlandWaterManager;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

@Mod(modid = "rbhoneyfarmlandprobe", name = "RB Honey Farmland Smoke", version = "1",
        dependencies = "required-after:resourcefulbees", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = "rbhoneyfarmlandprobe", value = Side.CLIENT)
public final class HoneyFarmlandProbe {
    private static final String WORLD = "RBHoneyFarmlandProbe", WET = "hydrating_probe", DRY = "dry_probe";
    private static final String LABEL = "Hydrates Farmland";
    private static final int HONEY_CATEGORY = 11, FIRST_SIDEBAR_ROW = 100;
    private static final int WHITE = 0xffffff, GREEN = 0x008000;
    private static final BlockPos REMOTE_HONEY = new BlockPos(-1024, 80, -1024);
    private static final int REMOTE_X = REMOTE_HONEY.getX() >> 4, REMOTE_Z = REMOTE_HONEY.getZ() >> 4;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
    private static volatile boolean checkedWorld;
    private static volatile Throwable serverFailure;
    private static boolean launched, finished;
    // Server thread only.
    private static int step;
    private static BlockPos source;
    private static Plot[] plots;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (finished || event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (serverFailure != null) throw new IllegalStateException("Integrated world checks failed", serverFailure);
            require(System.nanoTime() - DEADLINE < 0, "Timed out starting or verifying the integrated world");
            if (!launched && client.currentScreen instanceof GuiMainMenu) {
                launched = true;
                client.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
            } else if (checkedWorld && client.player != null && client.world != null) {
                verifyBook(client);
                finish(client, "PASS");
            }
        } catch (Exception | AssertionError ex) {
            FMLLog.log.error("[honey farmland smoke] failed", ex);
            finish(client, "FAIL: " + ex);
        }
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.world instanceof WorldServer)
                || event.world.provider.getDimension() != 0 || event.world.playerEntities.isEmpty()
                || checkedWorld || serverFailure != null) return;
        WorldServer world = (WorldServer) event.world;
        try {
            switch (step++) {
                case 0:
                    startPlots(world);
                    break;
                case 1:
                    checkPlots(world, "source", 7);
                    require(world.setBlockState(source, honey(WET).getStateFromMeta(3)), "Cannot set flowing honey");
                    tickPlots(world);
                    break;
                case 2:
                    require(world.getBlockState(source).getBlock() == honey(WET)
                            && world.getBlockState(source).getValue(BlockFluidBase.LEVEL) == 3, "Flowing state was lost");
                    checkPlots(world, "flowing", 7);
                    require(world.setBlockToAir(source), "Cannot remove source of hydration");
                    tickPlots(world);
                    break;
                case 3:
                    checkPlots(world, "removed", 0);
                    require(world.setBlockState(REMOTE_HONEY, honey(WET).getDefaultState()), "Cannot place remote source");
                    Chunk loaded = world.getChunkFromBlockCoords(REMOTE_HONEY.west());
                    require(loaded.x == REMOTE_X - 1, "Lifecycle target must be in the adjacent chunk");
                    require(FarmlandWaterManager.hasBlockWaterTicket(world, REMOTE_HONEY.west()), "No water across the loaded chunk edge");
                    world.getChunkProvider().queueUnload(world.getChunkFromBlockCoords(REMOTE_HONEY));
                    break;
                case 4:
                    // Do not run vanilla's own water scan here: it may read/generate a missing chunk.
                    ChunkProviderServer provider = world.getChunkProvider();
                    require(!provider.chunkExists(REMOTE_X, REMOTE_Z), "Remote source chunk did not unload");
                    require(!FarmlandWaterManager.hasBlockWaterTicket(world, REMOTE_HONEY.west()), "Unloaded honey still waters farmland");
                    require(!provider.chunkExists(REMOTE_X, REMOTE_Z), "Hydration query loaded the neighboring chunk");
                    require(world.getBlockState(REMOTE_HONEY).getBlock() == honey(WET), "Source was not restored on chunk reload");
                    require(FarmlandWaterManager.hasBlockWaterTicket(world, REMOTE_HONEY.west()), "Restored honey no longer waters farmland");
                    FMLLog.log.info("[honey farmland smoke] Cross-chunk water check lost/restored on real chunk unload/reload; no forced load");
                    checkedWorld = true;
                    break;
                default:
                    throw new AssertionError("unexpected world step");
            }
        } catch (Exception | AssertionError ex) {
            serverFailure = ex;
        }
    }

    private static void startPlots(WorldServer world) {
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.getWorldInfo().setRaining(false);
        EntityPlayer player = world.playerEntities.get(0);
        BlockPos start = new BlockPos(player);
        source = new BlockPos((start.getX() >> 4) << 4, 80, (start.getZ() >> 4) << 4);
        BlockHoneyLiquid wet = honey(WET), dry = honey(DRY);
        require(wet.getDefaultState().getMaterial() != Material.WATER && dry.getDefaultState().getMaterial() != Material.WATER,
                "A fixture uses the vanilla water material");
        require(world.setBlockState(source, wet.getDefaultState()), "Cannot place opt-in source");
        require(world.setBlockState(source.east(13), dry.getDefaultState()), "Cannot place default honey");
        require(world.setBlockState(source.east(25), Blocks.WATER.getDefaultState()), "Cannot place vanilla water control");
        plots = new Plot[] {
                new Plot(source.west(), "wet across chunk edge", 7, true),
                new Plot(source.add(-4, -1, -4), "wet at horizontal limit and one higher", 7, true),
                new Plot(source.west(5), "outside horizontal limit", 0, false),
                new Plot(source.add(4, -2, 3), "water two levels higher", 0, false),
                new Plot(source.east(12), "omitted canHydrate", 0, false),
                new Plot(source.east(24), "vanilla water control", 7, false)
        };
        tickPlots(world);
    }

    private static void tickPlots(WorldServer world) {
        for (Plot plot : plots) {
            world.setBlockState(plot.pos, Blocks.FARMLAND.getDefaultState().withProperty(BlockFarmland.MOISTURE, 1));
            world.scheduleUpdate(plot.pos, Blocks.FARMLAND, 1);
        }
    }

    private static void checkPlots(WorldServer world, String phase, int wetMoisture) {
        StringBuilder values = new StringBuilder();
        for (Plot plot : plots) {
            int expected = plot.wet ? wetMoisture : plot.controlMoisture;
            IBlockState state = world.getBlockState(plot.pos);
            require(state.getBlock() == Blocks.FARMLAND && state.getValue(BlockFarmland.MOISTURE) == expected,
                    phase + ": " + plot.name + " expected moisture " + expected + ", got " + state);
            if (values.length() > 0) values.append("; ");
            values.append(plot.name).append('=').append(state.getValue(BlockFarmland.MOISTURE));
        }
        FMLLog.log.info("[honey farmland smoke] Scheduled farmland ticks ({}): {}", phase, values);
    }

    private static BlockHoneyLiquid honey(String variant) {
        ResourceLocation id = PortContent.id(variant + "_honey_fluid_block");
        require(ForgeRegistries.BLOCKS.getValue(id) instanceof BlockHoneyLiquid, "Missing registered honey block " + id);
        return (BlockHoneyLiquid) ForgeRegistries.BLOCKS.getValue(id);
    }

    private static void verifyBook(Minecraft client) throws ReflectiveOperationException, IOException {
        GuiBeepedia book = new GuiBeepedia(false);
        client.displayGuiScreen(book);
        click(book, b -> b.id == HONEY_CATEGORY && "Honey".equals(b.displayString), "Honey category");
        verifyRow(client, book, WET, true);
        verifyRow(client, book, DRY, false);
        client.displayGuiScreen(null);
    }

    private static void verifyRow(Minecraft client, GuiBeepedia book, String variant, boolean hydrated)
            throws ReflectiveOperationException, IOException {
        String name = I18n.format("honey_type." + PortContent.translationPath(PortContent.id(variant)));
        click(book, b -> b.id >= FIRST_SIDEBAR_ROW && name.equals(b.displayString), "honey sidebar row " + name);
        int x = ReflectionHelper.findField(GuiBeepedia.class, "contentX").getInt(book);
        int top = (book.height - Math.min(300, book.height - 8)) / 2 + 10;
        Method scroll = ReflectionHelper.findMethod(GuiBeepedia.class, "scrollAt", "scrollAt", int.class, int.class, int.class);
        scroll.invoke(book, x + 4, top + 4, -1000);
        int scale = new ScaledResolution(client).getScaleFactor(), line = client.fontRenderer.FONT_HEIGHT;
        int right = x + ReflectionHelper.findField(GuiBeepedia.class, "contentWidth").getInt(book) - 10;
        String value = I18n.format(hydrated ? "gui.yes" : "gui.no");
        int nameWidth = client.fontRenderer.getStringWidth(LABEL), valueWidth = client.fontRenderer.getStringWidth(value);
        // Use the same real font and overlay projection as a reference for the glyphs in the book's framebuffer.
        BufferedImage reference = render(client, () -> {
            client.fontRenderer.drawStringWithShadow(LABEL, 2, 2, WHITE);
            client.fontRenderer.drawStringWithShadow(value, 2, 2 + line + 2, GREEN);
        });
        BufferedImage frame = render(client, () -> book.drawScreen(-1, -1, 0));
        boolean found = false;
        for (int y = 0; y + line <= book.height; ++y) {
            if (glyphs(reference, frame, 2, 2, x, y, nameWidth, line, scale, WHITE)
                    && glyphs(reference, frame, 2, 2 + line + 2, right - valueWidth, y, valueWidth, line, scale, GREEN)) {
                found = true;
                break;
            }
        }
        File screenshot = new File(client.mcDataDir, "honey-farmland-" + variant + ".png");
        require(ImageIO.write(frame, "png", screenshot), "No PNG writer");
        require(found, "Rendered page did not show " + LABEL + " = " + value + " for " + variant + "; see " + screenshot);
        FMLLog.log.info("[honey farmland smoke] Beepedia framebuffer {}: {} = {}", variant, LABEL, value);
    }

    private static BufferedImage render(Minecraft client, Runnable draw) {
        Framebuffer framebuffer = client.getFramebuffer();
        framebuffer.framebufferClear();
        framebuffer.bindFramebuffer(true);
        try {
            client.entityRenderer.setupOverlayRendering();
            RenderHelper.disableStandardItemLighting();
            draw.run();
        } finally {
            framebuffer.unbindFramebuffer();
        }
        return ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, framebuffer);
    }

    private static boolean glyphs(BufferedImage reference, BufferedImage actual, int sx, int sy, int x, int y,
                                  int w, int h, int scale, int color) {
        if ((x + w) * scale > actual.getWidth() || (y + h) * scale > actual.getHeight()) return false;
        int ink = 0;
        for (int dy = 0; dy < h; ++dy) {
            for (int dx = 0; dx < w; ++dx) {
                boolean expected = rgb(reference, sx + dx, sy + dy, scale) == color;
                if (expected != (rgb(actual, x + dx, y + dy, scale) == color)) return false;
                if (expected) ++ink;
            }
        }
        return ink > 0;
    }

    private static int rgb(BufferedImage image, int x, int y, int scale) {
        return image.getRGB(x * scale + scale / 2, y * scale + scale / 2) & 0xffffff;
    }

    private static void click(GuiBeepedia book, Predicate<GuiButton> check, String description) throws ReflectiveOperationException {
        Field buttons = ReflectionHelper.findField(GuiScreen.class, "buttonList", "field_146292_n");
        @SuppressWarnings("unchecked") List<GuiButton> widgets = (List<GuiButton>) buttons.get(book);
        GuiButton button = widgets.stream().filter(b -> b.enabled && b.visible).filter(check).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing Beepedia button " + description));
        Method click = ReflectionHelper.findMethod(GuiScreen.class, "mouseClicked", "func_73864_a", int.class, int.class, int.class);
        click.invoke(book, button.x + 2, button.y + 2, 0);
        book.updateScreen();
    }

    private static void finish(Minecraft client, String result) {
        finished = true;
        try {
            Files.write(Paths.get("honey-farmland-result.txt"), (result + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            FMLLog.log.error("[honey farmland smoke] cannot write result", ex);
        }
        client.shutdown();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class Plot {
        final BlockPos pos;
        final String name;
        final int controlMoisture;
        final boolean wet;

        Plot(BlockPos pos, String name, int controlMoisture, boolean wet) {
            this.pos = pos;
            this.name = name;
            this.controlMoisture = controlMoisture;
            this.wet = wet;
        }
    }
}
