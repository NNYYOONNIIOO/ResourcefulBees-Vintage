package local.rb112.jarTooltip;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderItemInFrameEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.event.RenderSpecificHandEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;

/** Live stock GuiInventory -> Forge tooltip events -> main framebuffer, without desktop input. */
@Mod(modid = BeeJarTooltipProbe.ID, name = "Bee Jar Tooltip Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = BeeJarTooltipProbe.ID, value = Side.CLIENT)
public final class BeeJarTooltipProbe {
    static final String ID = "rb112jar_tooltip_probe";
    private static final String RUN_ID = System.getProperty("rb112.jarTooltip.runId", "");
    private static final String WORLD = "bee-jar-tooltip-fixture";
    private static final BeeJarIconWitness ICONS = Boolean.getBoolean("rb112.jarTooltip.iconAnimation") ? new BeeJarIconWitness() : null;
    private static final BeeJarContextsWitness CONTEXTS = Boolean.getBoolean("rb112.jarTooltip.worldContexts") ? new BeeJarContextsWitness() : null;
    private static final boolean CHINESE = Boolean.getBoolean("rb112.jarTooltip.captureZhCn");
    private static final BeeJarCaptureZhCn CAPTURE = CHINESE || ICONS != null || CONTEXTS != null ? new BeeJarCaptureZhCn() : null;
    private static final int COAL = BeeJarCaptureZhCn.COAL_TINT, WHITE = 0xffffff, EMPTY = -1, RAINBOW = -2;
    private static final String LANGUAGE = CHINESE ? "zh_cn" : "en_us";
    private static final String PREFIX = CHINESE ? "蜂罐 - " : "Filled Bee Jar - ";
    private static final Hover[] CASES = !CHINESE ? new Hover[]{
            new Hover("coal", "Coal Bee", 0, COAL), new Hover("rainbow-a", "RGBee", 1, RAINBOW),
            new Hover("rainbow-b", "RGBee", 1, RAINBOW), new Hover("empty", "Empty Bee Jar", 2, EMPTY)
    } : new Hover[]{
            new Hover("coal", BeeJarCaptureZhCn.Sample.COAL), new Hover("rainbow-a", BeeJarCaptureZhCn.Sample.RAINBOW),
            new Hover("rainbow-b", BeeJarCaptureZhCn.Sample.RAINBOW), new Hover("native", BeeJarCaptureZhCn.Sample.NATIVE),
            new Hover("named", BeeJarCaptureZhCn.Sample.NAMED), new Hover("empty", "空蜂罐", BeeJarCaptureZhCn.EMPTY_SLOT, EMPTY)
    };
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static final JsonArray ROWS = new JsonArray(), FAILURES = new JsonArray();
    private static boolean launched, finished, hovering, pre, post;
    private static ItemStack[] jars;
    private static FutureTask<Void> delivery;
    private static GuiInventory inventory;
    private static Path evidence;
    private static String renderer;
    private static long firstRainbowTime;
    private static int firstRainbowRgb, step;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (RUN_ID.isEmpty() || event.phase != TickEvent.Phase.END || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - DEADLINE < 0, "timed out at "
                    + (CONTEXTS != null && jars != null ? CONTEXTS.stage() : CAPTURE != null && inventory == null ? CAPTURE.stage() : ICONS != null ? "inventory icons" : CASES[step].lane));
            if (!launched) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                Path game = mc.mcDataDir.toPath();
                require(Files.isRegularFile(game.resolve(".rb-jar-tooltip-fixture")) &&
                        !Files.exists(game.resolve("saves").resolve(WORLD)), "use the fresh reserved validation slot");
                evidence = Files.createDirectory(game.resolve("bee-jar-tooltip"));
                require(LANGUAGE.equals(mc.getLanguageManager().getCurrentLanguage().getLanguageCode()), "expected language " + LANGUAGE);
                mc.gameSettings.advancedItemTooltips = false;
                launched = true;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT));
                return;
            }
            MinecraftServer server = mc.getIntegratedServer();
            if (inventory != null || mc.world == null || mc.player == null || server == null || mc.currentScreen != null) return;
            if (CONTEXTS != null) {
                if (jars == null) {
                    if (!CAPTURE.prepare(mc, server)) return;
                    jars = CAPTURE.jars();
                }
                CONTEXTS.tick(mc, server, jars[BeeJarCaptureZhCn.Sample.COAL.output]);
                if (CONTEXTS.complete()) finish(mc, null);
                return;
            }
            if (CAPTURE == null) {
                if (!prepareTypeOnly(mc, server)) return;
            } else {
                if (!CAPTURE.prepare(mc, server)) return;
                jars = CAPTURE.jars();
            }
            inventory = new GuiInventory(mc.player);
            mc.displayGuiScreen(inventory);
            require(mc.currentScreen == inventory, "did not open stock survival inventory");
        } catch (Throwable failure) { finish(mc, failure); }
    }

    private static boolean prepareTypeOnly(Minecraft mc, MinecraftServer server) throws Exception {
        if (delivery == null) {
            ItemBeeJar jar = BeeContainers.jar();
            jars = new ItemStack[]{jar.displayJar(new ResourceLocation("resourcefulbees", "coal_bee"), LegacyColor.solid(COAL)),
                    jar.displayJar(new ResourceLocation("resourcefulbees", "rgbee_bee"), LegacyColor.RAINBOW), new ItemStack(jar)};
            UUID id = mc.player.getUniqueID();
            FutureTask<Void> task = new FutureTask<>(() -> {
                EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(id);
                require(player != null, "missing integrated server player");
                for (int i = 0; i < jars.length; ++i) player.inventory.setInventorySlotContents(i, jars[i].copy());
                player.inventoryContainer.detectAndSendChanges();
                return null;
            });
            delivery = task;
            server.addScheduledTask(task);
            return false;
        }
        if (!delivery.isDone()) return false;
        delivery.get();
        for (int i = 0; i < jars.length; ++i) {
            if (!ItemStack.areItemStacksEqual(jars[i], mc.player.inventory.getStackInSlot(i))) return false;
        }
        return true;
    }

    @SubscribeEvent public static void worldFrame(TickEvent.RenderTickEvent event) {
        withContexts(mc -> {
            if (event.phase == TickEvent.Phase.START) CONTEXTS.beginRender();
            else CONTEXTS.finishRender(mc, evidence);
        });
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void held(RenderSpecificHandEvent event) {
        withContexts(mc -> CONTEXTS.hand(mc, event));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void shownPlayer(RenderPlayerEvent.Post event) {
        withContexts(mc -> CONTEXTS.player(mc, event));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void shownWorld(RenderWorldLastEvent event) {
        withContexts(mc -> CONTEXTS.dropped(mc, event));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void shownFrame(RenderItemInFrameEvent event) {
        withContexts(mc -> CONTEXTS.framed(mc, event));
    }

    @SubscribeEvent public static void pickedUp(PlayerEvent.ItemPickupEvent event) {
        if (!RUN_ID.isEmpty() && CONTEXTS != null) CONTEXTS.pickedUp(event);
    }

    private interface WorldObservation { void apply(Minecraft mc) throws Exception; }

    private static void withContexts(WorldObservation action) {
        if (CONTEXTS == null || finished || jars == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (renderer == null) renderer = GL11.glGetString(GL11.GL_RENDERER);
            action.apply(mc);
        } catch (Throwable failure) { finish(mc, failure); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void interact(PlayerInteractEvent.EntityInteract event) {
        if (!RUN_ID.isEmpty() && CAPTURE != null) CAPTURE.beforeInteraction(event);
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (finished || inventory == null || event.getGui() != inventory || hovering) return;
        if (ICONS != null) {
            Minecraft mc = Minecraft.getMinecraft();
            try {
                event.setCanceled(true);
                if (renderer == null) renderer = GL11.glGetString(GL11.GL_RENDERER);
                ICONS.capture(mc, inventory, jars, evidence, event.getRenderPartialTicks());
                if (ICONS.complete()) finish(mc, null);
            } catch (Throwable failure) { finish(mc, failure); }
            return;
        }
        Hover sample = CASES[step];
        if (sample.lane.equals("rainbow-b") && System.nanoTime() - firstRainbowTime < TimeUnit.MILLISECONDS.toNanos(250)) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            Slot slot = inventory.inventorySlots.getSlotFromInventory(mc.player.inventory, sample.slot);
            require(slot != null && ItemStack.areItemStacksEqual(jars[sample.slot], slot.getStack()), "synced slot changed at " + sample.lane);
            event.setCanceled(true);
            pre = post = false;
            hovering = true;
            try {
                // Drive exactly one genuine GuiInventory draw through the hovered slot, not renderToolTip or GuiUtils directly.
                inventory.drawScreen(inventory.getGuiLeft() + slot.xPos + 8, inventory.getGuiTop() + slot.yPos + 8,
                        event.getRenderPartialTicks());
            } finally { hovering = false; }
            require(pre && post, "missing actual tooltip Pre/PostText at " + sample.lane);
            if (++step == CASES.length) finish(mc, null);
        } catch (Throwable failure) { finish(mc, failure); }
    }

    @SubscribeEvent public static void tooltipPre(RenderTooltipEvent.Pre event) {
        if (!hovering) return;
        require(!pre && matches(event), "unexpected Forge Pre at " + CASES[step].lane + ": " + event.getLines());
        pre = true;
    }

    @SubscribeEvent public static void tooltipPost(RenderTooltipEvent.PostText event) throws IOException {
        if (!hovering) return;
        require(pre && !post && matches(event), "unexpected Forge PostText at " + CASES[step].lane + ": " + event.getLines());
        post = true;
        Minecraft mc = Minecraft.getMinecraft();
        require(new ScaledResolution(mc).getScaleFactor() == 1 && OpenGlHelper.isFramebufferEnabled(), "expected 1:1 real framebuffer");
        require(GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING) == mc.getFramebuffer().framebufferObject,
                "PostText did not draw into the client's main framebuffer");
        if (renderer == null) renderer = GL11.glGetString(GL11.GL_RENDERER);
        Hover sample = CASES[step];
        String title = TextFormatting.getTextWithoutFormattingCodes(event.getLines().get(0));
        boolean empty = sample.tint == EMPTY;
        int width = mc.fontRenderer.getStringWidth(title), height = mc.fontRenderer.FONT_HEIGHT;
        int split = empty ? width : mc.fontRenderer.getStringWidth(PREFIX);
        int x = event.getX(), y = event.getY();
        require(x >= 0 && y >= 0 && x + width <= mc.displayWidth && y + height <= mc.displayHeight,
                "tooltip title outside the framebuffer: " + x + "," + y + " / " + width + "x" + height);
        ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
        GL11.glReadPixels(x, mc.displayHeight - y - height, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int row = 0; row < height; ++row) for (int col = 0; col < width; ++col) {
            int p = ((height - 1 - row) * width + col) * 4;
            image.setRGB(col, row, (pixels.get(p) & 255) << 16 | (pixels.get(p + 1) & 255) << 8 | pixels.get(p + 2) & 255);
        }
        String lane = sample.lane;
        require(ImageIO.write(image, "PNG", evidence.resolve(lane + ".png").toFile()), "no PNG writer");
        int prefixWhite = count(image, 0, split, rgb -> rgb == WHITE), beeWhite = count(image, split, width, rgb -> rgb == WHITE);
        int prefixTint = count(image, 0, split, rgb -> rgb == COAL || rainbow(rgb)
                || (CAPTURE != null && rgb == BeeJarCaptureZhCn.NATIVE_TINT));
        int coalPixels = count(image, split, width, rgb -> rgb == COAL);
        int solidPixels = sample.tint >= 0 ? count(image, split, width, rgb -> rgb == sample.tint) : 0;
        int rgb = firstRainbowPixel(image, split);
        int rainbowPixels = rgb < 0 ? 0 : count(image, split, width, p -> p == rgb);
        int allRainbow = count(image, split, width, BeeJarTooltipProbe::rainbow);
        boolean stockFont = event.getFontRenderer() == mc.fontRenderer;
        JsonObject row = new JsonObject();
        row.addProperty("case", lane);
        row.addProperty("title", title);
        row.addProperty("stack", event.getStack().serializeNBT().toString());
        row.addProperty("screen", event.getX() + "," + event.getY() + " " + width + "x" + height);
        row.addProperty("prefix_white", prefixWhite);
        row.addProperty("prefix_tinted", prefixTint);
        row.addProperty("occupant_white", beeWhite);
        row.addProperty("coal_pixels", coalPixels);
        row.addProperty("rainbow_rgb", rgb);
        row.addProperty("rainbow_pixels", rainbowPixels);
        row.addProperty("stock_font", stockFont);
        if (CAPTURE != null) {
            row.addProperty("solid_pixels", solidPixels);
            row.addProperty("solid_tint", sample.tint >= 0 ? sample.tint : -1);
            float model = BeeJarCaptureZhCn.model(mc, event.getStack());
            require(model == (empty ? 0F : 1F), "wrong real hover stack model for " + lane);
            row.addProperty("filled_model", model);
        }
        ROWS.add(row);
        FMLLog.log.info("[bee jar tooltip] {}", row);
        if (prefixWhite < 8 || prefixTint != 0 || beeWhite != 0 || empty != stockFont
                || (sample.tint >= 0 && (solidPixels < 8 || allRainbow != 0))
                || (sample.tint == RAINBOW && (rainbowPixels < 8 || allRainbow != rainbowPixels || coalPixels != 0))
                || (lane.equals("rainbow-b") && rgb == firstRainbowRgb)) FAILURES.add(lane);
        if (lane.equals("rainbow-a")) {
            firstRainbowTime = System.nanoTime();
            firstRainbowRgb = rgb;
        }
    }

    private static boolean matches(RenderTooltipEvent event) {
        Hover sample = CASES[step];
        return ItemStack.areItemStacksEqual(jars[sample.slot], event.getStack()) && !event.getLines().isEmpty()
                && sample.title.equals(TextFormatting.getTextWithoutFormattingCodes(event.getLines().get(0)));
    }

    private static int count(BufferedImage image, int from, int to, IntPredicate test) {
        int found = 0;
        for (int y = 0; y < image.getHeight(); ++y) for (int x = from; x < to; ++x) {
            if (test.test(image.getRGB(x, y) & WHITE)) ++found;
        }
        return found;
    }

    private static int firstRainbowPixel(BufferedImage image, int from) {
        for (int y = 0; y < image.getHeight(); ++y) for (int x = from; x < image.getWidth(); ++x) {
            int rgb = image.getRGB(x, y) & WHITE;
            if (rainbow(rgb)) return rgb;
        }
        return -1;
    }

    private static boolean rainbow(int rgb) {
        int r = rgb >> 16, g = (rgb >> 8) & 255, b = rgb & 255;
        return r + g + b == 255 && (r == 0 || g == 0 || b == 0);
    }

    static void require(boolean ok, String reason) { if (!ok) throw new IllegalStateException(reason); }

    // Null means the observer was not selected; false means its scenario is incomplete.
    static boolean receiptPassed(Throwable error, int failures, Boolean worldComplete, Boolean iconsComplete, boolean allHoverRows) {
        return error == null && failures == 0 && (worldComplete != null ? worldComplete
                : iconsComplete != null ? iconsComplete : allHoverRows);
    }

    private static void finish(Minecraft mc, Throwable error) {
        finished = true;
        boolean passed = receiptPassed(error, FAILURES.size(), CONTEXTS == null ? null : CONTEXTS.complete(),
                ICONS == null ? null : ICONS.complete(), ROWS.size() == CASES.length);
        if (error != null) FMLLog.log.error("[bee jar tooltip] witness failed", error);
        JsonObject proof = new JsonObject();
        proof.addProperty("run_id", RUN_ID);
        proof.addProperty("passed", passed);
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion());
        proof.addProperty("language", mc.getLanguageManager().getCurrentLanguage().getLanguageCode());
        proof.addProperty("renderer", renderer);
        if (error != null) proof.addProperty("error", error.toString());
        proof.add("observations", ROWS);
        proof.add("failed_cases", FAILURES);
        if (CAPTURE != null) {
            proof.addProperty("scenario", CONTEXTS != null ? "world-contexts" : ICONS == null ? "capture-zh-cn" : "icon-animation");
            proof.add("captures", CAPTURE.receipts());
            if (ICONS != null) proof.add("icons", ICONS.receipt());
            if (CONTEXTS != null) proof.add("world_contexts", CONTEXTS.receipt());
        }
        try {
            if (evidence != null) Files.write(evidence.resolve("result.json"), new Gson().toJson(proof).getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) { FMLLog.log.error("[bee jar tooltip] writing receipt", failure); }
        mc.shutdown(); // The runner gates on the receipt as well as the confirmed private JVM exit.
    }

    private static final class Hover {
        final String lane, title;
        final int slot, tint;

        Hover(String lane, String label, int slot, int tint) {
            this.lane = lane;
            this.title = tint == EMPTY ? label : PREFIX + label;
            this.slot = slot;
            this.tint = tint;
        }

        Hover(String lane, BeeJarCaptureZhCn.Sample sample) {
            this(lane, sample.label, sample.output, sample.tint < 0 ? RAINBOW : sample.tint);
        }
    }
}
