package local.rb12.creativetabs;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Observes one stock GUI frame without changing the strings, renderer, or physical mouse. */
final class GuiTextSample {
    private static final Field SCREEN_FONT = ObfuscationReflectionHelper.findField(GuiScreen.class, "field_146289_q");
    private static final ResourceLocation ASCII_FONT = new ResourceLocation("textures/font/ascii.png");

    final GuiScreen screen;
    final int mouseX, mouseY;
    final List<RenderTooltipEvent.PostText> tooltips = new ArrayList<>();
    private final List<DrawnText> text = new ArrayList<>();
    private final FloatBuffer matrix = BufferUtils.createFloatBuffer(16);
    private float originX, originY;
    private boolean drawing;
    boolean complete;
    Throwable error;

    GuiTextSample(GuiScreen screen, int mouseX, int mouseY) {
        this.screen = screen;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
    }

    // Called by Forge at the actual GUI render point (correct GL projection). The caller
    // skips only the ordinary frame, so the original GUI draws exactly once with our pointer.
    void draw(float partialTicks) {
        Minecraft mc = Minecraft.getMinecraft();
        try {
            readMatrix();
            originX = matrix.get(12);
            originY = matrix.get(13);
            FontRenderer originalScreen = (FontRenderer) SCREEN_FONT.get(screen);
            FontRenderer originalClient = mc.fontRenderer;
            ObservingFont screenFont = new ObservingFont(mc, originalScreen);
            // A Forge DrawForeground subscriber can draw with Minecraft.fontRenderer rather
            // than the screen field. Observe it too but restore both before leaving the frame.
            FontRenderer clientFont = originalClient == originalScreen ? screenFont : new ObservingFont(mc, originalClient);
            SCREEN_FONT.set(screen, screenFont);
            mc.fontRenderer = clientFont;
            drawing = true;
            try {
                screen.drawScreen(mouseX, mouseY, partialTicks);
            } finally {
                mc.fontRenderer = originalClient;
                SCREEN_FONT.set(screen, originalScreen);
            }
        } catch (Throwable failure) {
            error = failure;
        } finally {
            drawing = false;
            complete = true;
        }
    }

    void observeTooltip(RenderTooltipEvent.PostText event) {
        if (drawing && event.getFontRenderer() instanceof ObservingFont && event.getStack().isEmpty()) {
            tooltips.add(event);
        }
    }

    List<DrawnText> textNear(int x, int y) {
        return text.stream().filter(call -> Math.abs(call.x - x) <= 1 && Math.abs(call.y - y) <= 1)
                .collect(Collectors.toList());
    }

    List<DrawnText> textInColumn(int x, int top, int bottom) {
        return text.stream().filter(call -> Math.abs(call.x - x) <= 1 && call.y >= top && call.y < bottom)
                .collect(Collectors.toList());
    }

    private void readMatrix() {
        matrix.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, matrix);
    }

    static final class DrawnText {
        final String value;
        final float x, y;
        final int fontWidth;
        final float renderedWidth;

        private DrawnText(String value, float x, float y, int fontWidth, float renderedWidth) {
            this.value = value;
            this.x = x;
            this.y = y;
            this.fontWidth = fontWidth;
            this.renderedWidth = renderedWidth;
        }

        @Override public String toString() { return value; }
    }

    private final class ObservingFont extends FontRenderer {
        private final FontRenderer original;

        private ObservingFont(Minecraft mc, FontRenderer original) {
            super(mc.gameSettings, ASCII_FONT, mc.getTextureManager(), original.getUnicodeFlag());
            this.original = original;
        }

        @Override public int drawString(String value, float x, float y, int color, boolean shadow) {
            if (value != null && !value.isEmpty()) {
                readMatrix();
                int width = original.getStringWidth(value);
                float screenX = matrix.get(0) * x + matrix.get(4) * y + matrix.get(12) - originX;
                float screenY = matrix.get(1) * x + matrix.get(5) * y + matrix.get(13) - originY;
                text.add(new DrawnText(value, screenX, screenY, width, Math.abs(matrix.get(0)) * width));
            }
            return original.drawString(value, x, y, color, shadow);
        }

        @Override public int getStringWidth(String value) {
            return original.getStringWidth(value);
        }

        @Override public String trimStringToWidth(String value, int width, boolean reverse) {
            return original.trimStringToWidth(value, width, reverse);
        }

        @Override public List<String> listFormattedStringToWidth(String value, int width) {
            return original.listFormattedStringToWidth(value, width);
        }
    }
}
