package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.breeder.ContainerBreeder;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.ResourceLocation;

public final class GuiBreeder extends GuiContainer {
    private static final ResourceLocation TEXTURE = PortContent.id("textures/gui/sprites/breeder/background.png");
    private final ContainerBreeder menu;

    public GuiBreeder(ContainerBreeder menu) {
        super(menu);
        this.menu = menu;
        xSize = 198;
        ySize = 188;
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
    }

    @Override protected void drawGuiContainerBackgroundLayer(float partialTicks, int mouseX, int mouseY) {
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(TEXTURE);
        drawTexturedModalRect(guiLeft, guiTop, 0, 0, xSize, ySize);
        for (int row = 0; row < TileBreeder.ROWS; row++) {
            int end = menu.end(row);
            int width = end <= 0 ? 0 : Math.min(118, menu.elapsed(row) * 118 / end);
            if (width > 0) drawTexturedModalRect(guiLeft + 51, guiTop + 21 + row * 20, 0, 246, width, 10);
        }
    }

    @Override protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.apiary_breeder"), 30, 6, 0x404040);
        fontRenderer.drawString(I18n.format("container.inventory"), 30, 95, 0x404040);
    }
}
