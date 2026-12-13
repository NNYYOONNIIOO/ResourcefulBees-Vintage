package com.teamresourceful.resourcefulbees.client.locator;

import com.teamresourceful.resourcefulbees.client.GuiEntityPreview;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorNetwork;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.input.Keyboard;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class GuiBeeLocator extends GuiScreen {
    private static final String TEXT = "gui.resourcefulbees.bee_locator.";
    private final int slot;
    private final List<ResourceLocation> bees = new ArrayList<>();
    private final Map<ResourceLocation, EntityLivingBase> previews = new HashMap<>();
    private enum Focus { NONE, LIST, SEARCH, CANCEL }

    private int selected = -1;
    private boolean hasClickedChoice;
    private Focus focus = Focus.NONE;
    private Choices list;
    private GuiButton search, cancel;

    GuiBeeLocator(int slot, List<ResourceLocation> choices) {
        this.slot = slot;
        for (ResourceLocation choice : choices) if (BeeContent.isDefined(choice)) bees.add(choice);
    }

    @Override public void initGui() {
        list = new Choices();
        focus = Focus.NONE;
        cancel = addButton(new ActionButton(0, width / 2 - 90, "cancel", Focus.CANCEL));
        search = addButton(new ActionButton(1, width / 2 + 10, "search", Focus.SEARCH));
        search.enabled = hasClickedChoice;
    }

    @Override public void drawScreen(int x, int y, float partialTicks) {
        drawDefaultBackground();
        list.drawScreen(x, y, partialTicks);
        String name = selected < 0 ? I18n.format(TEXT + "none") : BeeLocatorClient.name(bees.get(selected));
        drawCenteredString(fontRenderer, I18n.format(TEXT + "selected", name), width / 2, 11, 0xFFFFFF);
        super.drawScreen(x, y, partialTicks);
    }

    @Override public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        list.handleMouseInput();
    }

    @Override protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_TAB) {
            tabFocus(isShiftKeyDown());
            return;
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER || keyCode == Keyboard.KEY_SPACE) {
            GuiButton button = focus == Focus.SEARCH ? search : focus == Focus.CANCEL ? cancel : null;
            if (active(button)) {
                button.playPressSound(mc.getSoundHandler());
                actionPerformed(button);
                return;
            }
        }
        super.keyTyped(typedChar, keyCode);
    }

    private static boolean active(GuiButton button) {
        return button != null && button.enabled && button.visible;
    }

    private void tabFocus(boolean reverse) {
        // Order of the widgets registered by the fixed 26.3 BeeLocatorScreen.
        List<Focus> stops = new ArrayList<>(3);
        if (!bees.isEmpty()) stops.add(Focus.LIST);
        if (active(search)) stops.add(Focus.SEARCH);
        if (active(cancel)) stops.add(Focus.CANCEL);
        if (stops.isEmpty()) {
            focus = Focus.NONE;
            return;
        }
        int current = stops.indexOf(focus);
        if (current < 0 && reverse) current = 0;
        focus = stops.get(Math.floorMod(current + (reverse ? -1 : 1), stops.size()));
        if (focus == Focus.LIST) {
            // Native focus selects a row, but does not invoke the callback that enables Search.
            if (selected < 0) selected = reverse ? bees.size() - 1 : 0;
            list.revealSelection();
        }
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (button.id == 1 && selected >= 0 && mc.player != null && !BeeLocatorItem.inSlot(mc.player, slot).isEmpty()) {
            BeeLocatorNetwork.request(slot, bees.get(selected));
        }
        mc.displayGuiScreen(null);
    }

    @Override public boolean doesGuiPauseGame() { return false; }

    private final class ActionButton extends GuiButton {
        private final Focus stop;

        ActionButton(int id, int x, String label, Focus stop) {
            super(id, x, GuiBeeLocator.this.height - 26, 80, 20, I18n.format(TEXT + label));
            this.stop = stop;
        }

        @Override protected int getHoverState(boolean hovered) {
            return super.getHoverState(hovered || focus == stop);
        }
    }

    private final class Choices extends GuiSlot {
        Choices() { super(GuiBeeLocator.this.mc, GuiBeeLocator.this.width, GuiBeeLocator.this.height, 32, GuiBeeLocator.this.height - 32, 36); }
        @Override protected int getSize() { return bees.size(); }
        @Override protected boolean isSelected(int index) { return selected == index; }
        @Override protected void drawBackground() {}
        @Override protected void elementClicked(int index, boolean doubleClick, int mouseX, int mouseY) {
            selected = index;
            focus = Focus.LIST;
            hasClickedChoice = true;
            search.enabled = true;
        }
        void revealSelection() {
            int row = 4 + headerPadding + selected * slotHeight;
            int visible = bottom - top;
            if (row < amountScrolled) amountScrolled = row;
            else if (row + slotHeight > amountScrolled + visible) amountScrolled = row + slotHeight - visible;
            bindAmountScrolled();
        }
        @Override protected void drawSlot(int index, int x, int y, int slotHeight, int mouseX, int mouseY, float partialTicks) {
            ResourceLocation id = bees.get(index);
            EntityLivingBase preview = previews.computeIfAbsent(id, BeeLocatorClient::preview);
            if (preview != null) GuiEntityPreview.drawLocatorChoice(mc, x + 2, y + 2, top, bottom, preview);
            fontRenderer.drawString(BeeLocatorClient.name(id), x + 38, y + 12, 0xFFFFFF);
        }
    }
}
