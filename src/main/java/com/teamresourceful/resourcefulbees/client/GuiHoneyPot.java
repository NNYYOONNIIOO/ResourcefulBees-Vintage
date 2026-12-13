package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.honey.ContainerHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;

public final class GuiHoneyPot extends GuiContainer {
    private static final ResourceLocation BACKGROUND = PortContent.id("textures/gui/sprites/honey_pot/background.png");
    private static final int TANK_X = 129, TANK_Y = 16, TANK_WIDTH = 12, TANK_HEIGHT = 54;
    private final TileHoneyPot pot;

    public GuiHoneyPot(ContainerHoneyPot menu) {
        super(menu);
        pot = menu.tile();
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
        if (SingleTankGui.contains(mouseX, mouseY, guiLeft + TANK_X, guiTop + TANK_Y, TANK_WIDTH, TANK_HEIGHT)) {
            drawHoveringText(SingleTankGui.tooltip(pot.tank().getFluid(), isShiftKeyDown()), mouseX, mouseY);
        }
    }

    @Override protected void drawGuiContainerBackgroundLayer(float ticks, int mouseX, int mouseY) {
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(BACKGROUND);
        drawTexturedModalRect(guiLeft, guiTop, 0, 0, xSize, ySize);
        SingleTankGui.drawMeter(mc, pot.tank(), guiLeft + TANK_X, guiTop + TANK_Y, TANK_WIDTH, TANK_HEIGHT, zLevel);
    }

    @Override protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.honey_pot"), 8, 6, 0x404040);
        fontRenderer.drawString(I18n.format("container.inventory"), 8, 72, 0x404040);
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.single_tank.fluid"), 36, 17, 0xFFFFFF);
        FluidStack fluid = pot.tank().getFluid();
        SingleTankGui.drawFluidName(mc, guiLeft, guiTop, 40, 118, 27, fluid);
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.single_tank.amount", SingleTankGui.amount(fluid)), 36, 39, 0xFFFFFF);
    }
}
