package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.generator.ContainerHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidStack;

import java.text.NumberFormat;

public final class GuiHoneyGenerator extends GuiContainer {
    private static final ResourceLocation TEXTURE = PortContent.id("textures/gui/sprites/generator/background.png");
    private static final int TANK_X = 28, ENERGY_X = 136, METER_Y = 16, METER_WIDTH = 12, METER_HEIGHT = 54;
    private static final String[] UPGRADE_TOOLTIP_KEYS = {
            "gui.resourcefulbees.honey_generator.slot.tank_capacity",
            "gui.resourcefulbees.honey_generator.slot.energy_capacity",
            "gui.resourcefulbees.honey_generator.slot.energy_transfer",
            "gui.resourcefulbees.honey_generator.slot.energy_generation"
    };
    private final TileHoneyGenerator generator;

    public GuiHoneyGenerator(ContainerHoneyGenerator menu) {
        super(menu);
        generator = menu.tile();
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
        if (overMeter(TANK_X, mouseX, mouseY)) {
            drawHoveringText(SingleTankGui.tooltip(generator.tank().getFluid(), isShiftKeyDown()), mouseX, mouseY);
        } else if (overMeter(ENERGY_X, mouseX, mouseY)) {
            IEnergyStorage energy = generator.energy();
            NumberFormat number = NumberFormat.getNumberInstance();
            drawHoveringText(number.format(energy.getEnergyStored()) + " / " + number.format(energy.getMaxEnergyStored()) + " RF", mouseX, mouseY);
        } else {
            Slot slot = getSlotUnderMouse();
            if (slot != null && slot.slotNumber < UPGRADE_TOOLTIP_KEYS.length && !slot.getHasStack()) {
                drawHoveringText(I18n.format(UPGRADE_TOOLTIP_KEYS[slot.slotNumber]), mouseX, mouseY);
            }
        }
    }

    @Override protected void drawGuiContainerBackgroundLayer(float ticks, int mouseX, int mouseY) {
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(TEXTURE);
        drawTexturedModalRect(guiLeft, guiTop, 0, 0, xSize, ySize);
        IEnergyStorage energy = generator.energy();
        int capacity = energy.getMaxEnergyStored();
        int amount = energy.getEnergyStored();
        if (amount > 0 && capacity > 0) {
            int fill = (int) Math.min(METER_HEIGHT, (long) amount * METER_HEIGHT / capacity);
            int gap = METER_HEIGHT - fill;
            if (fill > 0) drawTexturedModalRect(guiLeft + ENERGY_X, guiTop + METER_Y + gap, 176, gap, METER_WIDTH, fill);
        }
        SingleTankGui.drawMeter(mc, generator.tank(), guiLeft + TANK_X, guiTop + METER_Y, METER_WIDTH, METER_HEIGHT, zLevel);
    }

    @Override protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.honey_generator"), 8, 6, 0x404040);
        fontRenderer.drawString(I18n.format("container.inventory"), 8, 72, 0x404040);
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.single_tank.fluid"), 45, 18, 0xFFFFFF);
        FluidStack fluid = generator.tank().getFluid();
        SingleTankGui.drawFluidName(mc, guiLeft, guiTop, 45, 130, 28, fluid);
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.single_tank.amount", SingleTankGui.amount(fluid)), 45, 39, 0xFFFFFF);
    }

    private boolean overMeter(int x, int mouseX, int mouseY) {
        return SingleTankGui.contains(mouseX, mouseY, guiLeft + x, guiTop + METER_Y, METER_WIDTH, METER_HEIGHT);
    }
}
