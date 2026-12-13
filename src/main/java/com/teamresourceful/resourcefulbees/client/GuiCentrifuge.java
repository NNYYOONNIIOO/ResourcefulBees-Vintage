package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;

public final class GuiCentrifuge extends GuiContainer {
    private static final ResourceLocation TEXTURE = PortContent.id("textures/gui/sprites/centrifuge/basic.png");
    private static final int TANK_X = 152, TANK_Y = 23, TANK_WIDTH = 16, TANK_HEIGHT = 52;
    private final ContainerCentrifuge menu;
    private int selectedTank;

    public GuiCentrifuge(ContainerCentrifuge menu) {
        super(menu);
        this.menu = menu;
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
        if (isPointInRegion(TANK_X, TANK_Y, TANK_WIDTH, TANK_HEIGHT, mouseX, mouseY)) {
            FluidStack fluid = menu.displayedFluid(selectedTank);
            int amount = fluid == null ? 0 : fluid.amount;
            List<String> lines = new ArrayList<>();
            NumberFormat numbers = NumberFormat.getNumberInstance();
            lines.add(fluid == null ? I18n.format("gui.resourcefulbees.fluids.empty") : fluid.getLocalizedName());
            lines.add(isShiftKeyDown() || amount < 500 ? numbers.format(amount) + " mB"
                    : numbers.format(amount / 1000D) + " Buckets");
            lines.add("Tank " + (selectedTank + 1) + "/" + ContainerCentrifuge.TANK_COUNT);
            if (isShiftKeyDown()) lines.add("Scroll to change tank");
            drawHoveringText(lines, mouseX, mouseY);
        }
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float partialTicks, int mouseX, int mouseY) {
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(TEXTURE);
        drawTexturedModalRect(guiLeft, guiTop, 0, 0, xSize, ySize);
        FluidStack stack = menu.displayedFluid(selectedTank);
        if (stack != null) LegacyFluidVisuals.drawMeter(mc, stack, ContainerCentrifuge.TANK_CAPACITY,
                guiLeft + TANK_X, guiTop + TANK_Y, TANK_WIDTH, TANK_HEIGHT, zLevel);
    }

    @Override
    protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString(I18n.format("container.inventory"), 8, 72, 0x404040);
    }

    @Override
    public void handleMouseInput() throws IOException {
        int delta = Mouse.getEventDWheel();
        if (delta != 0 && isShiftKeyDown()) {
            int x = Mouse.getEventX() * width / mc.displayWidth;
            int y = height - Mouse.getEventY() * height / mc.displayHeight - 1;
            if (isPointInRegion(TANK_X, TANK_Y, TANK_WIDTH, TANK_HEIGHT, x, y)) {
                selectedTank = Math.floorMod(selectedTank - Integer.signum(delta), ContainerCentrifuge.TANK_COUNT);
                return;
            }
        }
        super.handleMouseInput();
    }
}
