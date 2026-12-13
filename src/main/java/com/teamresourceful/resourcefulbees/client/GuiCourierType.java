package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.input.Keyboard;

import java.io.IOException;
import java.util.UUID;

public final class GuiCourierType extends GuiScreen {
    public static final int PANEL_WIDTH = 220, PANEL_HEIGHT = 130;
    private static final int PADDING = 12, GAP = 5, LABEL_HEIGHT = 9, BUTTON_HEIGHT = 20;
    private static final int LABEL_COLOR = 0xff555555;
    private static final String TITLE = "items.resourcefulbees.honey_dipper.select_route_type";
    private static final ResourceLocation BACKGROUND = PortContent.id("textures/gui/sprites/beepedia/background.png");

    private final EnumHand hand;
    private final UUID token;
    private final int mask;
    private int panelX, panelY;
    private GuiButton focused;

    public GuiCourierType(EnumHand hand, UUID token, int mask) {
        this.hand = hand;
        this.token = token;
        this.mask = mask;
    }

    @Override public void initGui() {
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        focused = null;
        int y = panelY + PADDING + LABEL_HEIGHT + GAP;
        for (Resource type : Resource.values()) {
            if ((mask & (1 << type.ordinal())) != 0) {
                addButton(new RouteButton(type, panelX + PADDING, y));
                y += BUTTON_HEIGHT + GAP;
            }
        }
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (!(button instanceof RouteButton)) return;
        ColonyNetwork.confirmType(hand, token, ((RouteButton) button).type);
        mc.displayGuiScreen(null);
    }

    @Override protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (mouseButton <= 0) {
            super.mouseClicked(mouseX, mouseY, mouseButton);
            return;
        }
        // Olympus withCallback(Runnable) is the default action for every mouse button.
        for (GuiButton button : buttonList) {
            if (button instanceof RouteButton && button.mousePressed(mc, mouseX, mouseY)) {
                actionPerformed(button);
                return;
            }
        }
    }

    @Override protected void keyTyped(char typedChar, int keyCode) throws IOException {
        switch (keyCode) {
            case Keyboard.KEY_TAB: moveFocus(isShiftKeyDown() ? -1 : 1, true); break;
            case Keyboard.KEY_UP: moveFocus(-1, false); break;
            case Keyboard.KEY_DOWN: moveFocus(1, false); break;
            case Keyboard.KEY_LEFT:
            case Keyboard.KEY_RIGHT:
                if (focused == null) moveFocus(1, false);
                break;
            case Keyboard.KEY_RETURN:
            case Keyboard.KEY_NUMPADENTER:
            case Keyboard.KEY_SPACE:
                if (focused != null && focused.enabled && focused.visible) actionPerformed(focused);
                break;
            default: super.keyTyped(typedChar, keyCode);
        }
    }

    private void moveFocus(int direction, boolean wrap) {
        int count = buttonList.size();
        if (count == 0) return;
        int current = buttonList.indexOf(focused);
        int next = current < 0 ? (direction > 0 ? 0 : count - 1) : current + direction;
        if (wrap || (next >= 0 && next < count)) focused = buttonList.get(Math.floorMod(next, count));
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(BACKGROUND);
        // Original sprite metadata: 32 px borders, stretched centre.
        int[] x = {0, 32, PANEL_WIDTH - 32, PANEL_WIDTH}, y = {0, 32, PANEL_HEIGHT - 32, PANEL_HEIGHT};
        for (int col = 0; col < 3; ++col) for (int row = 0; row < 3; ++row) {
            drawScaledCustomSizeModalRect(panelX + x[col], panelY + y[row], col * 32, row * 32, 32, 32,
                    x[col + 1] - x[col], y[row + 1] - y[row], 96F, 96F);
        }
        fontRenderer.drawString(I18n.format(TITLE), panelX + PADDING, panelY + PADDING, LABEL_COLOR);
        super.drawScreen(mouseX, mouseY, partialTicks);
        GlStateManager.disableBlend();
    }

    private final class RouteButton extends GuiButton {
        private final Resource type;

        RouteButton(Resource type, int x, int y) {
            super(type.ordinal(), x, y, PANEL_WIDTH - 2 * PADDING, BUTTON_HEIGHT, ColonyGuiText.resource(type));
            this.type = type;
        }

        @Override public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
            if (!visible) return;
            hovered = mousePressed(mc, mouseX, mouseY);
            // These are the generic Olympus 1.9.5 button sprites already packaged for the controller.
            (hovered || focused == this ? ColonyControllerSprite.HOVERED : ColonyControllerSprite.BUTTON).draw(x, y, width, height);
            int textX = x + (width + 1) / 2 - (fontRenderer.getStringWidth(displayString) + 1) / 2;
            fontRenderer.drawString(displayString, textX, y + height / 2 - LABEL_HEIGHT / 2, LABEL_COLOR);
        }

        @Override public void playPressSound(SoundHandler soundHandler) {
            // Olympus BaseWidget supplies no click sound.
        }
    }
}
