package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import org.lwjgl.input.Keyboard;
import xy177.farmersfuturedelight.client.SignTextRendering;
import xy177.farmersfuturedelight.common.FFDSignText;
import xy177.farmersfuturedelight.common.network.FFDNetwork;
import xy177.farmersfuturedelight.common.network.PacketSignText;

import java.io.IOException;

/** FFD's final editor selects its layout by tile class and loads its art from its own namespace. */
final class GuiWaxedHangingSign extends GuiScreen {
    private static final ResourceLocation BOARD = PortContent.id("textures/gui/hanging_signs/waxed.png");
    private final BlockWaxedHangingSign.Tile sign;
    private final boolean back;
    private final GuiTextField[] fields = new GuiTextField[4];
    private int activeLine;
    private boolean sent;

    GuiWaxedHangingSign(BlockWaxedHangingSign.Tile sign, boolean back) {
        this.sign = sign;
        this.back = back;
    }

    @Override public void initGui() {
        Keyboard.enableRepeatEvents(true);
        buttonList.add(new GuiButton(0, width / 2 - 75, height - 26, 150, 20, I18n.format("gui.done")));
        ITextComponent[] lines = back ? FFDSignText.getBackText(sign) : sign.signText;
        boolean glowing = FFDSignText.isGlowing(sign, back);
        int color = FFDSignText.getTextColor(sign, back);
        for (int i = 0; i < fields.length; i++) {
            String text = fields[i] != null ? fields[i].getText() : lines[i].getUnformattedText();
            GuiTextField field = new GuiTextField(i, fontRenderer, width / 2, height / 2 - 40 + i * BlockWaxedHangingSign.LINE_HEIGHT,
                    BlockWaxedHangingSign.TEXT_WIDTH, BlockWaxedHangingSign.LINE_HEIGHT);
            field.setEnableBackgroundDrawing(false);
            field.setMaxStringLength(90); // FFD's packet accepts at most 90 characters, in addition to the UI width limit.
            field.setValidator(value -> fontRenderer.getStringWidth(value) <= BlockWaxedHangingSign.TEXT_WIDTH);
            field.setText(fontRenderer.trimStringToWidth(text, BlockWaxedHangingSign.TEXT_WIDTH));
            field.setTextColor(glowing ? color : SignTextRendering.darkColor(color, false));
            field.setFocused(i == activeLine);
            fields[i] = field;
        }
    }

    @Override public void updateScreen() {
        if (mc.player == null || sign.isInvalid() || mc.player.getDistanceSqToCenter(sign.getPos()) > 64D) {
            mc.displayGuiScreen(null);
            return;
        }
        fields[activeLine].updateCursorCounter();
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (button.id == 0) mc.displayGuiScreen(null);
    }

    @Override protected void keyTyped(char character, int key) throws IOException {
        if (key == Keyboard.KEY_UP || key == Keyboard.KEY_DOWN || key == Keyboard.KEY_TAB
                || key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            fields[activeLine].setFocused(false);
            activeLine = (activeLine + (key == Keyboard.KEY_UP || key == Keyboard.KEY_TAB && isShiftKeyDown() ? -1 : 1)) & 3;
            fields[activeLine].setFocused(true);
            fields[activeLine].setCursorPositionEnd();
        } else if (!fields[activeLine].textboxKeyTyped(character, key)) {
            super.keyTyped(character, key);
        }
    }

    @Override public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        if (sent || fields[0] == null || mc.player == null || sign.isInvalid() || sign.getWorld() != mc.world) return;
        sent = true;
        String[] lines = new String[fields.length];
        for (int i = 0; i < lines.length; i++) lines[i] = fields[i].getText();
        FFDNetwork.sendSignText(new PacketSignText(sign.getPos(), back, lines));
    }

    @Override public boolean doesGuiPauseGame() { return false; }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        drawCenteredString(fontRenderer, I18n.format("hanging_sign.edit"), width / 2, 12, 0xFFFFFF);
        mc.getTextureManager().bindTexture(BOARD);
        GlStateManager.color(1F, 1F, 1F, 1F);
        GlStateManager.pushMatrix();
        GlStateManager.translate(width / 2F, height / 2F, 0F);
        GlStateManager.scale(4.5F, 4.5F, 1F);
        drawModalRectWithCustomSizedTexture(-8, -16, 0, 0, 16, 16, 16, 16);
        GlStateManager.popMatrix();
        for (GuiTextField field : fields) {
            field.x = (width - fontRenderer.getStringWidth(field.getText())) / 2;
            field.drawTextBox();
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
    }
}
