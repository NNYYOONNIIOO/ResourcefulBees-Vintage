package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.apiary.ContainerApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.beehouse.ApiaryOccupant;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public final class GuiApiary extends GuiContainer {
    private static final ResourceLocation TEXTURE = PortContent.id("textures/gui/sprites/apiary/background.png");
    private static final int VISIBLE = 7, ROW = 18;
    private static final int BEE_X = 5, LOCK_X = BEE_X + ROW, ROW_TOP = 34;
    private static final int THUMB_X = 44, THUMB_WIDTH = 6, THUMB_HEIGHT = 27, THUMB_TRAVEL = 99;
    private final TileApiary tile;
    private final Map<UUID, EntityLivingBase> previews = new HashMap<>();
    private int offset, hiddenRows;
    private float sliderProgress;
    private boolean dragging;

    public GuiApiary(ContainerApiary container) {
        super(container);
        tile = container.tile();
        xSize = 224;
        ySize = 168;
    }

    private void updateRosterSize() {
        int rows = Math.max(0, tile.bees().size() - VISIBLE);
        if (hiddenRows == rows) return;
        hiddenRows = rows;
        offset = Math.min(offset, rows);
        sliderProgress = rows == 0 ? 0F : (float) offset / rows;
        if (rows == 0) dragging = false;
    }

    private void setSliderProgress(float progress) {
        sliderProgress = MathHelper.clamp(progress, 0F, 1F);
        offset = Math.round(sliderProgress * hiddenRows);
    }

    private int thumbTop() { return ROW_TOP + (int) (THUMB_TRAVEL * sliderProgress); }
    private int rowTop(int row) { return ROW_TOP + row * ROW; }

    // GuiContainer's isPointInRegion adds a one-pixel margin. These are atlas buttons,
    // not vanilla slots; the upstream rows and the lock/preview columns never overlap.
    private boolean hits(int x, int y, int width, int height, int mouseX, int mouseY) {
        int localX = mouseX - guiLeft, localY = mouseY - guiTop;
        return localX >= x && localX < x + width && localY >= y && localY < y + height;
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
        for (int row = 0; row < VISIBLE && offset + row < tile.bees().size(); row++) {
            if (!hits(BEE_X, rowTop(row), ROW, ROW, mouseX, mouseY)) continue;
            ApiaryOccupant bee = tile.bees().get(offset + row);
            drawHoveringText(Arrays.asList(bee.name().getFormattedText(), I18n.format("gui.resourcefulbees.apiary.bee.ticks_in_hive", bee.ticks()),
                    I18n.format("gui.resourcefulbees.apiary.bee.ticks_left", bee.ticksLeft())), mouseX, mouseY);
            break;
        }
    }

    @Override protected void drawGuiContainerBackgroundLayer(float partialTicks, int mouseX, int mouseY) {
        updateRosterSize();
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(TEXTURE);
        drawTexturedModalRect(guiLeft, guiTop, 0, 0, xSize, ySize);
        drawTexturedModalRect(guiLeft + THUMB_X, guiTop + thumbTop(), hiddenRows == 0 ? 60 : 54, ySize,
                THUMB_WIDTH, THUMB_HEIGHT);
        for (int row = 0; row < VISIBLE && offset + row < tile.bees().size(); row++) {
            int y = rowTop(row);
            ApiaryOccupant bee = tile.bees().get(offset + row);
            drawTexturedModalRect(guiLeft + BEE_X, guiTop + y, 0,
                    ySize + (hits(BEE_X, y, ROW, ROW, mouseX, mouseY) ? ROW : 0), ROW, ROW);
            drawTexturedModalRect(guiLeft + LOCK_X, guiTop + y, bee.locked() ? 36 : 18,
                    ySize + (hits(LOCK_X, y, ROW, ROW, mouseX, mouseY) ? ROW : 0), ROW, ROW);
        }
        if (mc.world == null) return;
        previews.keySet().retainAll(tile.bees().stream().map(ApiaryOccupant::id).collect(Collectors.toSet()));
        for (int row = 0; row < VISIBLE && offset + row < tile.bees().size(); row++) {
            ApiaryOccupant bee = tile.bees().get(offset + row);
            EntityLivingBase preview = previews.computeIfAbsent(bee.id(), ignored -> createPreview(bee));
            if (preview != null) GuiEntityPreview.drawApiaryBee(mc, guiLeft + BEE_X, guiTop + rowTop(row) + 2, preview);
        }
    }

    private EntityLivingBase createPreview(ApiaryOccupant bee) {
        EntityLivingBase preview = bee.create(mc.world);
        if (preview != null) GuiEntityPreview.prepare(preview);
        return preview;
    }

    @Override protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString("(" + tile.bees().size() + "/" + tile.tier().capacity() + ")", 4, 17, 0x404040);
        fontRenderer.drawString(I18n.format("gui.resourcefulbees.apiary"), 55, 7, 0x404040);
        fontRenderer.drawString(I18n.format("container.inventory"), 55, 75, 0x404040);
    }

    @Override public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0) scrollBees(wheel / 120 == 0 ? Integer.signum(wheel) : wheel / 120);
    }

    void scrollBees(int steps) {
        updateRosterSize();
        if (hiddenRows > 0) setSliderProgress(sliderProgress - (float) steps / hiddenRows);
    }

    @Override protected void mouseClicked(int mouseX, int mouseY, int button) throws IOException {
        if (button == 0) {
            updateRosterSize();
            for (int row = 0; row < VISIBLE && offset + row < tile.bees().size(); row++) {
                if (!hits(LOCK_X, rowTop(row), ROW, ROW, mouseX, mouseY)) continue;
                PortNetwork.toggleApiaryBee(inventorySlots.windowId, tile.bees().get(offset + row).id());
                mc.getSoundHandler().playSound(PositionedSoundRecord.getMasterRecord(SoundEvents.UI_BUTTON_CLICK, 1F));
                return;
            }
            if (hiddenRows > 0 && hits(THUMB_X, thumbTop(), THUMB_WIDTH, THUMB_HEIGHT, mouseX, mouseY)) {
                dragging = true;
                return;
            }
        }
        super.mouseClicked(mouseX, mouseY, button);
    }

    @Override protected void mouseClickMove(int mouseX, int mouseY, int button, long elapsed) {
        updateRosterSize();
        if (button == 0 && dragging) {
            // The pinned screen maps the pointer through [top + 28 + 7.5, top + 129 - 7.5],
            // separately from the thumb's 99-pixel visual travel.
            setSliderProgress((mouseY - guiTop - 35.5F) / 86F);
        } else super.mouseClickMove(mouseX, mouseY, button, elapsed);
    }

    @Override protected void mouseReleased(int mouseX, int mouseY, int button) {
        if (button == 0 && dragging) { dragging = false; return; }
        super.mouseReleased(mouseX, mouseY, button);
    }
}
