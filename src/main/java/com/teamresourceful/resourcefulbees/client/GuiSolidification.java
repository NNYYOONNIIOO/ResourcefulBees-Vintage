package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.solidification.ContainerSolidification;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.ResourceLocation;

public final class GuiSolidification extends GuiContainer {
    private static final ResourceLocation TEXTURE = PortContent.id("textures/gui/sprites/solidification/background.png");
    private static final int TANK_X = 67, TANK_Y = 12, TANK_W = 14, TANK_H = 62;
    private final TileSolidificationChamber chamber;

    public GuiSolidification(ContainerSolidification menu, TileSolidificationChamber chamber) {
        super(menu);
        this.chamber = chamber;
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
        if (SingleTankGui.contains(mouseX, mouseY, guiLeft + TANK_X, guiTop + TANK_Y, TANK_W, TANK_H)) {
            drawHoveringText(SingleTankGui.tooltip(chamber.tank().getFluid(), isShiftKeyDown()), mouseX, mouseY);
        }
    }

    @Override protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.solidification_chamber"), 8, 3, 0x404040);
        fontRenderer.drawString(I18n.format("container.inventory"), 8, 72, 0x404040);
    }

    @Override protected void drawGuiContainerBackgroundLayer(float ticks, int mouseX, int mouseY) {
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(TEXTURE);
        drawTexturedModalRect(guiLeft, guiTop, 0, 0, xSize, ySize);
        SingleTankGui.drawMeter(mc, chamber.tank(), guiLeft + TANK_X, guiTop + TANK_Y, TANK_W, TANK_H, zLevel);
    }
}
