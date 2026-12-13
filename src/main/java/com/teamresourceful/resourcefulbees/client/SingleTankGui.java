package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.I18n;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import org.lwjgl.opengl.GL11;

import javax.annotation.Nullable;
import java.text.NumberFormat;
import java.util.Arrays;
import java.util.List;

/** The single-tank widgets used by the honey pot, generator, and solidification chamber. */
final class SingleTankGui {
    private SingleTankGui() {}

    static int amount(@Nullable FluidStack fluid) {
        return fluid == null ? 0 : Math.max(0, fluid.amount);
    }

    static boolean contains(int mouseX, int mouseY, int x, int y, int width, int height) {
        // Unlike item slots, the upstream widgets do not include the one-pixel frame in their hover area.
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    static List<String> tooltip(@Nullable FluidStack fluid, boolean shift) {
        int amount = amount(fluid);
        NumberFormat number = NumberFormat.getNumberInstance();
        // The upstream tank tooltip uses the empty fluid's hover name (Air), not the panel label (Empty).
        String name = amount == 0 ? I18n.format("tile.air.name") : fluid.getLocalizedName();
        // Use the same display units as the Beecon without changing this widget's threshold.
        String quantity = shift || amount < 500
                ? I18n.format("gui.resourcefulbees.beecon.tank.millibuckets", number.format(amount))
                : I18n.format("gui.resourcefulbees.beecon.tank.buckets", number.format(amount / 1000D));
        return Arrays.asList(name, quantity);
    }

    static void drawMeter(Minecraft mc, FluidTank tank, int x, int y, int width, int height, float zLevel) {
        FluidStack fluid = tank.getFluid();
        int capacity = tank.getCapacity();
        if (fluid != null && fluid.amount > 0 && capacity > 0) {
            LegacyFluidVisuals.drawMeter(mc, fluid, capacity, x, y, width, height, zLevel);
        }
    }

    static void drawFluidName(Minecraft mc, int guiLeft, int guiTop, int left, int right, int y, @Nullable FluidStack fluid) {
        String name = amount(fluid) == 0 ? I18n.format("gui.resourcefulbees.fluids.empty") : fluid.getLocalizedName();
        FontRenderer font = mc.fontRenderer;
        int overflow = font.getStringWidth(name) - (right - left);
        if (overflow <= 0) {
            font.drawStringWithShadow(name, left, y, 0xFFFFFF);
            return;
        }

        double period = Math.max(overflow * 0.5D, 3D);
        double progress = 0.5D + 0.5D * Math.sin(Math.PI * 0.5D * Math.cos(2D * Math.PI * Minecraft.getSystemTime() / (1000D * period)));
        int scale = new ScaledResolution(mc).getScaleFactor();
        GL11.glPushAttrib(GL11.GL_SCISSOR_BIT);
        try {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor((guiLeft + left) * scale, mc.displayHeight - (guiTop + y + font.FONT_HEIGHT) * scale,
                    (right - left) * scale, (font.FONT_HEIGHT + 1) * scale);
            font.drawStringWithShadow(name, left - (int) (progress * overflow), y, 0xFFFFFF);
        } finally {
            GL11.glPopAttrib();
        }
    }
}
