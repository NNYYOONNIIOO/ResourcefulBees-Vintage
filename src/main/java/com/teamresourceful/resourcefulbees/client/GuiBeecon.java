package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.beecon.BeeconEffect;
import com.teamresourceful.resourcefulbees.beecon.BlockBeecon;
import com.teamresourceful.resourcefulbees.beecon.ContainerBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon.Setting;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.resources.I18n;
import net.minecraft.init.SoundEvents;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.fluids.FluidStack;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.text.NumberFormat;
import java.util.Arrays;
import java.util.List;

public final class GuiBeecon extends GuiContainer {
    private static final ResourceLocation BACKGROUND = PortContent.id("textures/gui/sprites/ender_beecon/background.png");
    private static final int EFFECT_LEFT = 41, EFFECT_TOP = 20, EFFECT_BOTTOM = 89, ROW = 24;
    private static final int TRACK_X = 69, TRACK_Y = 22, TRACK_WIDTH = 6, TRACK_HEIGHT = 65, THUMB = 4;
    private static final int SLIDER_X = 80, SLIDER_Y = 75;
    private static final int TANK_X = 17, TANK_Y = 27, TANK_W = 14, TANK_H = 56;
    private final TileBeecon tile;
    private double scroll;
    private double dragOffset;
    private boolean draggingScroll, draggingRange;
    private int lastRange;

    public GuiBeecon(ContainerBeecon menu) {
        super(menu);
        tile = menu.tile();
        xSize = 180;
        ySize = 200;
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
        List<String> tooltip = tooltipAt(mouseX, mouseY, isShiftKeyDown());
        if (tooltip != null) drawHoveringText(tooltip, mouseX, mouseY);
    }

    private List<String> tooltipAt(int mouseX, int mouseY, boolean shiftDown) {
        if (isPointInRegion(TANK_X, TANK_Y, TANK_W, TANK_H, mouseX, mouseY)) {
            FluidStack fluid = tile.tank().getFluid();
            int amount = fluid == null ? 0 : fluid.amount;
            NumberFormat number = NumberFormat.getNumberInstance();
            return Arrays.asList(fluid == null ? I18n.format("gui.resourcefulbees.fluids.empty") : fluid.getLocalizedName(),
                    shiftDown || amount < 500
                            ? I18n.format("gui.resourcefulbees.beecon.tank.millibuckets", number.format(amount))
                            : I18n.format("gui.resourcefulbees.beecon.tank.buckets", number.format(amount / 1000D)));
        }
        BeeconEffect effect = effectAt(mouseX - guiLeft, mouseY - guiTop);
        return effect == null ? null : Arrays.asList(I18n.format(effect.potion.getName()),
                I18n.format("gui.resourcefulbees.beecon.effect.drain", Float.toString(effect.cost)));
    }

    @Override protected void drawGuiContainerBackgroundLayer(float ticks, int mouseX, int mouseY) {
        sprite(0, 0, 0, 0, xSize, ySize);
        sprite(124, 40, 180, 57, 42, 47);
        FluidStack stack = tile.tank().getFluid();
        if (stack != null) LegacyFluidVisuals.drawMeter(mc, stack, TileBeecon.CAPACITY, guiLeft + TANK_X, guiTop + TANK_Y, TANK_W, TANK_H, zLevel);
        IBlockState state = tile.getWorld().getBlockState(tile.getPos());
        if (state.getBlock() instanceof BlockBeecon) {
            sprite(80, 21, 180, state.getValue(BlockBeecon.SOUND) ? 15 : 0, 14, 14);
            sprite(95, 21, 194, state.getValue(BlockBeecon.BEAM) ? 15 : 0, 14, 14);
        }
        sprite(110, 21, 209, tile.targetsPlayers() ? 15 : 0, 14, 14);
        sprite(SLIDER_X, SLIDER_Y, 180, 45, 42, 11);
        int range = shownRange();
        sprite(SLIDER_X + (int) ((range - TileBeecon.MIN_RANGE) * 39 / 40D), SLIDER_Y + 2, 222, 45, 3, 7);
        drawEffects();
    }

    @Override protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.ender_beecon"), 110, 6, 0x404040);
        fontRenderer.drawString(I18n.format("container.inventory"), 10, 104, 0x404040);
        fontRenderer.drawString(Integer.toString(shownRange()), SLIDER_X + 45, SLIDER_Y + 2, 0x683E36);
    }

    private int shownRange() { return draggingRange ? lastRange : tile.range(); }

    private void drawEffects() {
        List<BeeconEffect> effects = tile.availableEffects();
        double max = maxScroll(effects);
        scroll = MathHelper.clamp(scroll, 0D, max);
        int scale = new ScaledResolution(mc).getScaleFactor();
        GL11.glPushAttrib(GL11.GL_SCISSOR_BIT);
        try {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor((guiLeft + EFFECT_LEFT) * scale, mc.displayHeight - (guiTop + EFFECT_BOTTOM) * scale,
                    (100 - EFFECT_LEFT) * scale, (EFFECT_BOTTOM - EFFECT_TOP) * scale);
            for (int i = 0; i < effects.size(); i++) {
                int y = EFFECT_TOP + i * ROW - (int) Math.round(scroll);
                if (y + 23 <= EFFECT_TOP || y >= EFFECT_BOTTOM) continue;
                BeeconEffect effect = effects.get(i);
                sprite(EFFECT_LEFT, y + 1, 178, tile.selected(effect) ? 112 : 136, 27, 23);
                int x = guiLeft + EFFECT_LEFT + 2, iconY = guiTop + y + 2;
                Potion potion = effect.potion;
                mc.getTextureManager().bindTexture(INVENTORY_BACKGROUND);
                if (potion.hasStatusIcon()) {
                    int index = potion.getStatusIconIndex();
                    drawTexturedModalRect(x, iconY, index % 8 * 18, 198 + index / 8 * 18, 18, 18);
                }
                potion.renderInventoryEffect(new PotionEffect(potion), this, x - 6, iconY - 7, zLevel);
            }
        } finally { GL11.glPopAttrib(); }
        if (max > 0) sprite(TRACK_X, thumbY(max), 178, 108, TRACK_WIDTH, THUMB);
    }

    private static double maxScroll(List<BeeconEffect> effects) { return Math.max(0, effects.size() * ROW - EFFECT_BOTTOM + EFFECT_TOP); }
    private int thumbY(double max) { return TRACK_Y + (int) Math.round(scroll / max * (TRACK_HEIGHT - THUMB)); }

    private void sprite(int x, int y, int u, int v, int w, int h) {
        GlStateManager.color(1F, 1F, 1F, 1F);
        mc.getTextureManager().bindTexture(BACKGROUND);
        drawTexturedModalRect(guiLeft + x, guiTop + y, u, v, w, h);
    }

    private BeeconEffect effectAt(int x, int y) {
        if (x < EFFECT_LEFT || x >= EFFECT_LEFT + 27 || y < EFFECT_TOP || y >= EFFECT_BOTTOM) return null;
        List<BeeconEffect> effects = tile.availableEffects();
        int row = y - EFFECT_TOP + (int) Math.round(MathHelper.clamp(scroll, 0D, maxScroll(effects)));
        return row / ROW < effects.size() && row % ROW < 23 ? effects.get(row / ROW) : null;
    }

    @Override public void handleMouseInput() throws IOException {
        int wheel = Mouse.getEventDWheel();
        int x = Mouse.getEventX() * width / mc.displayWidth - guiLeft;
        int y = height - Mouse.getEventY() * height / mc.displayHeight - 1 - guiTop;
        if (wheel != 0 && x >= EFFECT_LEFT && x < 100 && y >= EFFECT_TOP && y < EFFECT_BOTTOM) {
            scroll = MathHelper.clamp(scroll - 12D * Integer.signum(wheel), 0D, maxScroll(tile.availableEffects()));
        }
        super.handleMouseInput();
    }

    @Override protected void mouseClicked(int mouseX, int mouseY, int button) throws IOException {
        int x = mouseX - guiLeft, y = mouseY - guiTop;
        if (button == 0) {
            BeeconEffect effect = effectAt(x, y);
            if (effect != null) {
                send(tile.selected(effect) ? Setting.EFFECT_OFF : Setting.EFFECT_ON, Potion.getIdFromPotion(effect.potion), effect.cost);
                clickSound();
                return;
            }
            double max = maxScroll(tile.availableEffects());
            if (max > 0 && x >= TRACK_X && x < TRACK_X + TRACK_WIDTH && y >= TRACK_Y && y < TRACK_Y + TRACK_HEIGHT) {
                int thumb = thumbY(max);
                draggingScroll = true;
                dragOffset = y >= thumb && y < thumb + THUMB ? y - thumb : THUMB / 2D;
                setScrollFromMouse(y);
                return;
            }
            if (y >= 21 && y < 35) {
                IBlockState state = tile.getWorld().getBlockState(tile.getPos());
                if (state.getBlock() instanceof BlockBeecon) {
                    if (x >= 80 && x < 94) { send(Setting.SOUND, state.getValue(BlockBeecon.SOUND) ? 0 : 1, 0); clickSound(); return; }
                    if (x >= 95 && x < 109) { send(Setting.BEAM, state.getValue(BlockBeecon.BEAM) ? 0 : 1, 0); clickSound(); return; }
                    if (x >= 110 && x < 124) { send(Setting.TARGET, tile.targetsPlayers() ? 0 : 1, 0); clickSound(); return; }
                }
            }
            if (x >= SLIDER_X && x < SLIDER_X + 42 && y >= SLIDER_Y && y < SLIDER_Y + 11) {
                draggingRange = true;
                lastRange = tile.range();
                setRangeFromMouse(x);
                return;
            }
        }
        super.mouseClicked(mouseX, mouseY, button);
    }

    @Override protected void mouseClickMove(int mouseX, int mouseY, int button, long elapsed) {
        if (draggingScroll) setScrollFromMouse(mouseY - guiTop);
        else if (draggingRange) setRangeFromMouse(mouseX - guiLeft);
        else super.mouseClickMove(mouseX, mouseY, button, elapsed);
    }

    @Override protected void mouseReleased(int x, int y, int button) {
        if (draggingRange) {
            draggingRange = false;
            clickSound();
        } else if (draggingScroll) draggingScroll = false;
        else super.mouseReleased(x, y, button);
    }

    private void setScrollFromMouse(int y) {
        scroll = maxScroll(tile.availableEffects()) * MathHelper.clamp((y - TRACK_Y - dragOffset) / (TRACK_HEIGHT - THUMB), 0D, 1D);
    }

    private void setRangeFromMouse(int x) {
        int range = TileBeecon.MIN_RANGE + (int) (40D * MathHelper.clamp((x - SLIDER_X - 4) / 34D, 0D, 1D));
        if (range != lastRange) {
            lastRange = range;
            send(Setting.RANGE, range, 0);
        }
    }

    private void send(Setting setting, int value, float cost) { PortNetwork.configureBeecon(inventorySlots.windowId, setting, value, cost); }
    private void clickSound() { mc.getSoundHandler().playSound(PositionedSoundRecord.getMasterRecord(SoundEvents.UI_BUTTON_CLICK, 1F)); }
}
