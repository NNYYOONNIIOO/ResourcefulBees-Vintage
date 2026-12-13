package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.GuiBeepedia;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Predicate;

/** Verify that the actual book draws a property with the expected value, not just that its data exists. */
final class HoneyBookFlagProbe {
    private static final int HONEY_CATEGORY = 11, FIRST_SIDEBAR_ROW = 100;
    private static final int WHITE = 0xffffff, GREEN = 0x008000;

    private HoneyBookFlagProbe() {}

    static void verify(Minecraft client, String prefix, String label, String enabled, String omitted) throws ReflectiveOperationException, IOException {
        // Use the mapped owner for Minecraft methods and fields, retaining virtual dispatch.
        GuiScreen book = new GuiBeepedia(false);
        client.displayGuiScreen(book);
        click(book, b -> b.id == HONEY_CATEGORY && "Honey".equals(b.displayString), "Honey category");
        verifyRow(client, book, prefix, label, enabled, true);
        verifyRow(client, book, prefix, label, omitted, false);
        client.displayGuiScreen(null);
    }

    private static void verifyRow(Minecraft client, GuiScreen book, String prefix, String label, String variant, boolean enabled)
            throws ReflectiveOperationException, IOException {
        String name = I18n.format("honey_type." + PortContent.translationPath(PortContent.id(variant)));
        click(book, b -> b.id >= FIRST_SIDEBAR_ROW && name.equals(b.displayString), "honey sidebar row " + name);
        int x = ReflectionHelper.findField(GuiBeepedia.class, "contentX").getInt(book);
        int top = (book.height - Math.min(300, book.height - 8)) / 2 + 10;
        Method scroll = ReflectionHelper.findMethod(GuiBeepedia.class, "scrollAt", "scrollAt", int.class, int.class, int.class);
        scroll.invoke(book, x + 4, top + 4, -1000);
        int scale = new ScaledResolution(client).getScaleFactor(), line = client.fontRenderer.FONT_HEIGHT;
        int right = x + ReflectionHelper.findField(GuiBeepedia.class, "contentWidth").getInt(book) - 10;
        String value = I18n.format(enabled ? "gui.yes" : "gui.no");
        int nameWidth = client.fontRenderer.getStringWidth(label), valueWidth = client.fontRenderer.getStringWidth(value);
        // Use the same real font and overlay projection as a reference for the glyphs in the book's framebuffer.
        BufferedImage reference = render(client, () -> {
            client.fontRenderer.drawStringWithShadow(label, 2, 2, WHITE);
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
        File screenshot = new File(client.mcDataDir, prefix + "-" + variant + ".png");
        require(ImageIO.write(frame, "png", screenshot), "No PNG writer");
        require(found, "Rendered page did not show " + label + " = " + value + " for " + variant + "; see " + screenshot);
        FMLLog.log.info("[{} smoke] Beepedia framebuffer {}: {} = {}", prefix, variant, label, value);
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

    private static void click(GuiScreen book, Predicate<GuiButton> check, String description) throws ReflectiveOperationException {
        Field buttons = ReflectionHelper.findField(GuiScreen.class, "buttonList", "field_146292_n");
        @SuppressWarnings("unchecked") List<GuiButton> widgets = (List<GuiButton>) buttons.get(book);
        GuiButton button = widgets.stream().filter(b -> b.enabled && b.visible).filter(check).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing Beepedia button " + description));
        Method click = ReflectionHelper.findMethod(GuiScreen.class, "mouseClicked", "func_73864_a", int.class, int.class, int.class);
        click.invoke(book, button.x + 2, button.y + 2, 0);
        book.updateScreen();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
