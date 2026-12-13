package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.Action;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.View;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Slot;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.settings.KeyConflictContext;
import org.lwjgl.BufferUtils;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.client.ColonyControllerLayout.*;
import static com.teamresourceful.resourcefulbees.client.ColonyGuiText.label;

/** Forge screen for the pinned 26.3 ColonyControllerScreen. All displayed logistics state comes from the menu snapshot. */
public final class GuiColonyController extends GuiContainer {
    public static final int WIDTH = ColonyControllerLayout.WIDTH, HEIGHT = ColonyControllerLayout.HEIGHT;
    private static final int PANEL_COLOR = 0xff20242c, UPGRADE_SLOT_COLOR = 0xff555b68;
    private static final int LABEL_COLOR = 0xff404040, WIDGET_COLOR = 0xff555555;
    private static final int NO_FOCUS = -1, OPTION_START = 32;
    private static final int EDIT_SOURCE = 4, EDIT_DESTINATION = 5, TOGGLE = 6, MORE = 7, LESS = 8;
    private static final int DELETE = 9, CANCEL = 10, MODE = 11, CONFIRM = 15;
    private static final String[] TAB_KEYS = {"tab.overview", "tab.routes", "tab.couriers", "tab.upgrades"};

    private final ContainerColonyController colony;
    private final Panel main = new Panel(GAP), routes = new Panel(GAP), couriers = new Panel(GAP), options = new Panel(0);
    private final BitSet inventoryButtons = new BitSet();
    @Nullable private UUID selectedRoute, selectedCourier, pendingDelete, popupCourier;
    @Nullable private Picker openPicker;
    @Nullable private Panel draggingScrollbar;
    private int popupX, popupY, popupHeight, lastDragY;
    private int focus = NO_FOCUS;
    private View shown;

    public GuiColonyController(ContainerColonyController colony) {
        super(colony);
        this.colony = colony;
        xSize = WIDTH;
        ySize = HEIGHT;
    }

    @Override public void initGui() {
        // 1.12 may choose a GUI scale with only 240 logical pixels of screen height.
        // At that scale keep every slot accessible and only shorten the scrolling viewport.
        ySize = canvasHeight(height);
        super.initGui();
        colony.layoutSlots(ySize - HEIGHT);
        int detailHeight = contentHeight(ySize, DETAILS_Y, DETAILS_HEIGHT);
        routes.setBounds(PANEL_X, DETAILS_Y, PANEL_WIDTH, detailHeight);
        couriers.setBounds(PANEL_X, DETAILS_Y, PANEL_WIDTH, detailHeight);
        closePicker();
        draggingScrollbar = null;
        inventoryButtons.clear();
        focus = NO_FOCUS;
        rebuild();
    }

    @Override public void updateScreen() {
        super.updateScreen();
        refresh();
    }

    private void refresh() {
        if (shown != colony.view()) rebuild();
    }

    private void rebuild() {
        shown = colony.view();
        if (route(selectedRoute) == null) {
            selectedRoute = shown.routes.isEmpty() ? null : shown.routes.get(0).id;
            pendingDelete = null;
        }
        if (courier(selectedCourier) == null) {
            selectedCourier = shown.couriers.isEmpty() ? null : shown.couriers.get(0).id;
            if (openPicker == Picker.PREFERRED) closePicker();
        }

        List<Row> summary = new ArrayList<>();
        switch (colony.tab()) {
            case ContainerColonyController.ROUTES:
                summary.add(text(label("route.count", shown.routes.size(), shown.maxRoutes)));
                summary.add(shown.routes.isEmpty() ? text(label("route.empty")) : picker(Picker.ROUTE, routeLabel(selectedRoute)));
                routeDetails();
                break;
            case ContainerColonyController.COURIERS:
                summary.add(text(label("courier.count", shown.couriers.size(), shown.maxBees)));
                CourierSnapshot courier = courier(selectedCourier);
                summary.add(courier == null ? text(label("courier.empty")) : picker(Picker.COURIER, courierLabel(courier)));
                courierDetails(courier);
                break;
            case ContainerColonyController.UPGRADES:
                summary.add(text(label("radius", shown.radius)));
                summary.add(text(label("route.limit", shown.maxRoutes)));
                summary.add(text(label("bee_limit", shown.maxBees)));
                break;
            default:
                summary.add(text(label("operating_radius", shown.radius)));
                summary.add(text(label("route.count", shown.routes.size(), shown.maxRoutes)));
                summary.add(text(label("courier.registered_count", shown.couriers.size(), shown.maxBees)));
                summary.add(text(label("stored_bees", shown.stored)));
        }
        main.setRows(summary);
        int mainHeight = details() == null ? CONTENT_HEIGHT : SELECTOR_HEIGHT;
        main.setBounds(PANEL_X, PANEL_Y, PANEL_WIDTH, contentHeight(ySize, PANEL_Y, mainHeight));
        if (openPicker != null) placePicker(openPicker);
        if (focus >= TAB_KEYS.length && focusedRow() == null) focus = NO_FOCUS;
    }

    private void routeDetails() {
        List<Row> rows = new ArrayList<>();
        RouteView route = route(selectedRoute);
        if (route == null) {
            rows.add(text(label("route.select")));
        } else {
            rows.add(text(label("route.selected")));
            rows.add(text(label("route.status", label(route.enabled ? "route.enabled" : "route.disabled"))));
            rows.add(text(label("route.resource", ColonyGuiText.resource(route.resource))));
            rows.add(text(label("route.priority", route.priority)));
            rows.add(text(label("route.source", position(route.source.pos))));
            rows.add(text(label("route.destination", position(route.destination.pos))));
            rows.add(button(EDIT_SOURCE, label("route.edit_source"), BUTTON_HEIGHT, () -> send(Action.EDIT_SOURCE, route, 0)));
            rows.add(button(EDIT_DESTINATION, label("route.edit_destination"), BUTTON_HEIGHT, () -> send(Action.EDIT_DESTINATION, route, 0)));
            rows.add(button(TOGGLE, label(route.enabled ? "route.disable" : "route.enable"), BUTTON_HEIGHT, () -> send(Action.ENABLED, route, route.enabled ? 0 : 1)));
            rows.add(button(MORE, label("route.priority_up"), 18, () -> changePriority(route, 1)));
            rows.add(button(LESS, label("route.priority_down"), 18, () -> changePriority(route, -1)));
            if (route.id.equals(pendingDelete)) {
                rows.add(text(label("route.delete_warning")));
                rows.add(button(CONFIRM, label("route.delete_confirm"), BUTTON_HEIGHT, () -> {
                    send(Action.DELETE, route, 0);
                    pendingDelete = null;
                    rebuild();
                }));
                rows.add(button(CANCEL, I18n.format("gui.resourcefulbees.bee_locator.cancel"), BUTTON_HEIGHT, () -> {
                    pendingDelete = null;
                    rebuild();
                }));
            } else {
                rows.add(button(DELETE, label("route.delete"), BUTTON_HEIGHT, () -> {
                    pendingDelete = route.id;
                    rebuild();
                }));
            }
        }
        routes.setRows(rows);
    }

    private void courierDetails(@Nullable CourierSnapshot bee) {
        List<Row> rows = new ArrayList<>();
        if (bee == null) {
            rows.add(text(label("courier.select")));
        } else {
            rows.add(text(label("courier.name", bee.name)));
            rows.add(text(label("courier.location", ColonyGuiText.location(bee.location, false))));
            rows.add(text(label("courier.state", ColonyGuiText.state(bee.state))));
            rows.add(text(label("courier.assigned", assignedLabel(bee.route))));
            rows.add(text(ColonyGuiText.cargo(bee.cargoAmount, bee.cargoName)));
            rows.add(text(label("courier.scheduling", label(bee.manual ? "courier.manual" : "courier.automatic"))));
            rows.add(button(MODE, label(bee.manual ? "courier.switch_automatic" : "courier.switch_manual"), BUTTON_HEIGHT,
                    () -> ColonyNetwork.schedule(colony.windowId, bee.id, !bee.manual, bee.manual ? null : bee.preferred)));
            if (bee.manual) {
                rows.add(text(label("courier.preferred")));
                rows.add(picker(Picker.PREFERRED, preferredLabel(bee.preferred)));
            }
        }
        couriers.setRows(rows);
    }

    private void selectTab(int tab) {
        if (colony.tab() == tab) return;
        closePicker();
        draggingScrollbar = null;
        colony.selectTab(tab);
        ColonyNetwork.action(colony.windowId, Action.TAB, null, tab);
        rebuild();
    }

    private void send(Action action, RouteView route, int value) {
        // The server still checks the window, tab, distance, route revision/pending edits, and active assignments.
        ColonyNetwork.action(colony.windowId, action, route.id, value);
    }

    private void changePriority(RouteView route, int delta) {
        int priority = Math.max(0, Math.min(100, route.priority + delta));
        if (priority != route.priority) send(Action.PRIORITY, route, priority);
    }

    private void openPicker(Picker picker) {
        List<Row> entries = new ArrayList<>();
        // Olympus opens a separate context menu. Keep the order and UUID of each visible entry even
        // if a new menu snapshot arrives while the pointer is over it.
        if (picker == Picker.ROUTE) {
            for (RouteView route : shown.routes) addOption(entries, routeLabel(route.id), () -> {
                if (route(route.id) != null) {
                    // Show the new route's summary before the actions at the bottom of the previous route.
                    if (!route.id.equals(selectedRoute)) routes.setScroll(0);
                    selectedRoute = route.id;
                    pendingDelete = null;
                }
            });
        } else if (picker == Picker.COURIER) {
            for (CourierSnapshot bee : shown.couriers) addOption(entries, courierLabel(bee), () -> {
                if (courier(bee.id) != null) selectedCourier = bee.id;
            });
        } else {
            CourierSnapshot bee = courier(selectedCourier);
            if (bee != null && bee.manual) {
                addPreference(entries, bee, null);
                if (bee.preferred != null && shown.routes.stream().noneMatch(r -> r.id.equals(bee.preferred) && r.enabled && r.courier)) {
                    addPreference(entries, bee, bee.preferred);
                }
                for (RouteView route : shown.routes) if (route.enabled && route.courier) addPreference(entries, bee, route.id);
            }
        }
        if (entries.isEmpty()) return;
        openPicker = picker;
        popupCourier = picker == Picker.PREFERRED ? selectedCourier : null;
        focus = NO_FOCUS;
        options.setRows(entries);
        options.setScroll(0);
        placePicker(picker);
    }

    private void closePicker() {
        if (openPicker == null) return;
        openPicker = null;
        popupCourier = null;
        focus = NO_FOCUS;
        if (draggingScrollbar == options) draggingScrollbar = null;
    }

    private void placePicker(Picker picker) {
        Panel parent = picker == Picker.PREFERRED ? couriers : main;
        Row anchor = parent.row(picker.id);
        int anchorY = anchor == null ? 0 : parent.rowY(anchor);
        if (anchor == null || (picker == Picker.PREFERRED && !Objects.equals(popupCourier, selectedCourier))
                || anchorY + anchor.height <= parent.y || anchorY >= parent.y + parent.height) {
            closePicker();
            return;
        }
        popupX = parent.x;
        popupHeight = popupOuterHeight(options.contentHeight);
        popupY = popupTop(anchorY, popupHeight, -guiTop, height - guiTop);
        options.setBounds(popupX + POPUP_INSET, popupY + POPUP_INSET, POPUP_WIDTH - 2 * POPUP_INSET,
                popupListHeight(options.contentHeight));
    }

    private void addPreference(List<Row> entries, CourierSnapshot bee, @Nullable UUID id) {
        addOption(entries, preferredLabel(id), () -> {
            CourierSnapshot current = courier(bee.id);
            RouteView route = route(id);
            if (current != null && current.manual && !Objects.equals(current.preferred, id)
                    && (id == null || (route != null && route.enabled && route.courier))) {
                ColonyNetwork.schedule(colony.windowId, bee.id, true, id);
            }
        });
    }

    private void addOption(List<Row> entries, String label, Runnable choose) {
        entries.add(button(OPTION_START + entries.size(), label, BUTTON_HEIGHT, () -> {
            closePicker();
            choose.run();
            rebuild();
        }));
    }

    @Nullable private RouteView route(@Nullable UUID id) {
        for (RouteView route : shown.routes) if (route.id.equals(id)) return route;
        return null;
    }

    @Nullable private CourierSnapshot courier(@Nullable UUID id) {
        for (CourierSnapshot bee : shown.couriers) if (bee.id.equals(id)) return bee;
        return null;
    }

    private int routeIndex(@Nullable UUID id) {
        for (int i = 0; i < shown.routes.size(); ++i) if (shown.routes.get(i).id.equals(id)) return i;
        return -1;
    }

    private String routeLabel(@Nullable UUID id) {
        int index = routeIndex(id);
        if (index < 0) return label("route.unknown");
        RouteView route = shown.routes.get(index);
        String choice = label("route.choice", label("route.number", index + 1), ColonyGuiText.resource(route.resource));
        return route.enabled ? choice : label("route.badge_disabled", choice);
    }

    private static String courierLabel(CourierSnapshot bee) {
        return label("courier.choice", bee.name, ColonyGuiText.location(bee.location, true));
    }

    private String assignedLabel(@Nullable UUID id) {
        if (id == null) return label("route.unassigned");
        int index = routeIndex(id);
        return index < 0 ? label("route.unknown") : label("route.number", index + 1);
    }

    private String preferredLabel(@Nullable UUID id) {
        if (id == null) return label("route.none");
        RouteView route = route(id);
        if (route == null) return label("route.deleted");
        String number = assignedLabel(id);
        if (!route.enabled) return label("route.badge_disabled", number);
        return route.courier ? number : label("route.badge_not_courier", number);
    }

    @Nullable private Panel details() {
        if (colony.tab() == ContainerColonyController.ROUTES) return routes;
        if (colony.tab() == ContainerColonyController.COURIERS) return couriers;
        return null;
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        refresh();
        drawDefaultBackground();
        super.drawScreen(openPicker == null ? mouseX : -1, openPicker == null ? mouseY : -1, partialTicks);
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        int x = openPicker == null ? mouseX - guiLeft : -1, y = openPicker == null ? mouseY - guiTop : -1;
        int hoveredTab = tabAt(x, y);
        for (int i = 0; i < TAB_KEYS.length; ++i) {
            drawButton(i, label(TAB_KEYS[i]), null, tabX(i), TAB_Y, TAB_WIDTH, BUTTON_HEIGHT, hoveredTab == i, false);
        }
        main.draw(x, y, false);
        Panel details = details();
        if (details != null) details.draw(x, y, false);
        if (openPicker != null) {
            ColonyControllerSprite.MENU.draw(guiLeft + popupX, guiTop + popupY, POPUP_WIDTH, popupHeight);
            options.draw(mouseX - guiLeft, mouseY - guiTop, true);
        }
        GlStateManager.disableBlend();
        GlStateManager.enableDepth();
        if (openPicker == null) renderHoveredToolTip(mouseX, mouseY);
    }

    @Override protected void drawGuiContainerBackgroundLayer(float partial, int mouseX, int mouseY) {
        drawRect(guiLeft, guiTop, guiLeft + xSize, guiTop + ySize, PANEL_COLOR);
        if (!colony.upgradesVisible()) return;
        // The fixed upstream has no background for the 36 player inventory slots.
        for (int i = 0; i < ContainerColonyController.INVENTORY_START; ++i) {
            Slot slot = colony.getSlot(i);
            int x = guiLeft + slot.xPos, y = guiTop + slot.yPos;
            drawRect(x - 1, y - 1, x + 17, y + 17, UPGRADE_SLOT_COLOR);
        }
    }

    @Override protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        if (!colony.upgradesVisible()) return;
        fontRenderer.drawString(label("title"), 12, 8, LABEL_COLOR);
        fontRenderer.drawString(I18n.format("container.inventory"), 47, 205 + ySize - HEIGHT, LABEL_COLOR);
    }

    private void drawButton(int id, String title, @Nullable Picker picker, int x, int y, int w, int h, boolean hover, boolean entry) {
        boolean highlighted = hover || focus == id;
        ColonyControllerSprite sprite = entry ? (highlighted ? ColonyControllerSprite.ENTRY_HOVERED : ColonyControllerSprite.ENTRY)
                : (highlighted ? ColonyControllerSprite.HOVERED : ColonyControllerSprite.BUTTON);
        sprite.draw(guiLeft + x, guiTop + y, w, h);
        if (picker != null) {
            drawText(title, x + 6, y + 4, w - 26, h - 8, WIDGET_COLOR, false);
            (openPicker == picker ? ColonyControllerSprite.CHEVRON_DOWN : ColonyControllerSprite.CHEVRON_UP)
                    .draw(guiLeft + chevronX(x, w), guiTop + y + (h - 10) / 2, 10, 10);
        } else {
            drawText(title, x + (entry ? 4 : 0), y, w - (entry ? 8 : 0), h, entry ? 0xffffffff : WIDGET_COLOR, !entry);
        }
    }

    private void drawText(String value, int x, int y, int w, int h, int color, boolean centered) {
        int textWidth = fontRenderer.getStringWidth(value);
        int lineY = guiTop + y + h / 2 - 4;
        if (textWidth <= w) {
            int offset = centered ? (w + 1) / 2 - (textWidth + 1) / 2 : 0;
            fontRenderer.drawString(value, guiLeft + x + offset, lineY, color);
        } else {
            int overflow = textWidth - w;
            double seconds = net.minecraft.client.Minecraft.getSystemTime() / 1000.0;
            double offset = overflow * (0.5 + 0.5 * Math.sin(Math.PI / 2 * Math.cos(2 * Math.PI * seconds / Math.max(3, overflow / 2.0))));
            try (Scissor ignored = new Scissor(x, y, w, h)) {
                fontRenderer.drawString(value, guiLeft + x - (int) offset, lineY, color);
            }
        }
    }

    @Override protected void mouseClicked(int mouseX, int mouseY, int button) throws IOException {
        refresh();
        int x = mouseX - guiLeft, y = mouseY - guiTop;
        if (button == 0) draggingScrollbar = null;
        if (openPicker != null) {
            if (button == 0 && options.scrollbarHit(x, y, true)) {
                draggingScrollbar = options;
                updateDrag(y);
            } else if (!options.click(x, y)) {
                closePicker();
            }
            return; // Modal: a dismissal never also clicks a tab, action or slot behind the popup.
        }
        int tab = tabAt(x, y);
        if (tab >= 0) {
            activateTab(tab);
            return;
        }
        if (colony.upgradesVisible()) {
            focus = NO_FOCUS;
            if (button >= 2 && inventoryButtons.isEmpty() && swapOffhandMouse(mouseX, mouseY, button - 100)) return;
            inventoryButtons.set(button);
            super.mouseClicked(mouseX, mouseY, button);
            return;
        }
        Panel details = details();
        if (details != null && details.scrollbarHit(x, y, false)) {
            if (button == 0) {
                draggingScrollbar = details;
                lastDragY = y; // Unlike the context list, layout scrollbars do not jump on press.
            }
        } else if (!main.click(x, y) && details != null) {
            details.click(x, y);
        }
    }

    private void activateTab(int tab) {
        // Do not change the enabled slots in the middle of a vanilla inventory gesture.
        if (!inventoryButtons.isEmpty()) return;
        playClick();
        selectTab(tab);
        focus = tab;
    }

    @Override protected void mouseClickMove(int mouseX, int mouseY, int button, long time) {
        if (button == 0 && draggingScrollbar != null) updateDrag(mouseY - guiTop);
        else if (inventoryButtons.get(button)) super.mouseClickMove(mouseX, mouseY, button, time);
    }

    @Override protected void mouseReleased(int mouseX, int mouseY, int button) {
        if (button == 0) draggingScrollbar = null;
        if (inventoryButtons.get(button)) {
            inventoryButtons.clear(button);
            super.mouseReleased(mouseX, mouseY, button);
        }
    }

    private void updateDrag(int y) {
        Panel panel = draggingScrollbar;
        if (panel == null || panel.maxScroll() == 0) return;
        panel.setScroll(panel == options ? popupDrag(y, panel.y, panel.height, panel.contentHeight)
                : detailDrag(panel.scroll, y - lastDragY, panel.height, panel.contentHeight));
        lastDragY = y;
    }

    @Override public void handleMouseInput() throws IOException {
        int delta = Mouse.getEventDWheel();
        if (delta != 0 && scrollAt(Mouse.getEventX() * width / mc.displayWidth,
                height - Mouse.getEventY() * height / mc.displayHeight - 1, delta)) {
            mouseHandled = true;
        } else {
            super.handleMouseInput();
        }
    }

    boolean scrollAt(int mouseX, int mouseY, int delta) {
        refresh();
        int x = mouseX - guiLeft, y = mouseY - guiTop;
        Panel panel = openPicker != null ? options : details();
        if (panel != null && panel.maxScroll() > 0 && panel.contains(x, y)) {
            panel.setScroll(wheelOffset(panel.scroll, delta));
            return true;
        }
        // An open picker blocks the underlying panel, but does not claim wheel events outside its bounds.
        return openPicker != null && hit(x, y, popupX, popupY, POPUP_WIDTH, popupHeight);
    }

    @Override protected void keyTyped(char character, int keyCode) throws IOException {
        refresh();
        if (openPicker != null && keyCode == Keyboard.KEY_ESCAPE) {
            closePicker();
            return;
        }
        if (keyCode == Keyboard.KEY_TAB) {
            stepFocus(isShiftKeyDown(), true);
            // Like 26.3, traverse first and then honor the container's Inventory binding.
            if (openPicker == null && mc.gameSettings.keyBindInventory.isActiveAndMatches(keyCode)) {
                // GuiContainer.keyTyped would continue into slot shortcuts after requesting close.
                mc.player.closeScreen();
            }
            return;
        }
        if ((openPicker != null || focus != NO_FOCUS) && (keyCode == Keyboard.KEY_UP || keyCode == Keyboard.KEY_DOWN)) {
            if (stepFocus(keyCode == Keyboard.KEY_UP, false)) return;
        }
        if (focus != NO_FOCUS && (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER || keyCode == Keyboard.KEY_SPACE)) {
            if (openPicker == null && focus < TAB_KEYS.length) {
                activateTab(focus);
            } else {
                Row row = focusedRow();
                if (row != null) press(row);
            }
            return;
        }
        if (openPicker == null) {
            // The 26.3 tab strip moves focus without selecting a page or consuming a container shortcut.
            if (focus >= 0 && focus < TAB_KEYS.length) {
                if (keyCode == Keyboard.KEY_LEFT && focus > 0) --focus;
                else if (keyCode == Keyboard.KEY_RIGHT && focus < TAB_KEYS.length - 1) ++focus;
            }
            if (!swapOffhand(keyCode, getSlotUnderMouse())) super.keyTyped(character, keyCode);
        }
    }

    private boolean swapOffhandMouse(int mouseX, int mouseY, int keyCode) {
        if (mc.gameSettings.keyBindSwapHands.getKeyCode() != keyCode
                || mc.gameSettings.keyBindPickBlock.isActiveAndMatches(keyCode)) return false;
        // The click may be on a different slot than the last rendered hover. Use the native slot hit bounds.
        for (Slot slot : colony.inventorySlots) {
            if (slot.isEnabled() && isPointInRegion(slot.xPos, slot.yPos, 16, 16, mouseX, mouseY)) {
                return swapOffhand(keyCode, slot);
            }
        }
        return false;
    }

    private boolean swapOffhand(int keyCode, @Nullable Slot slot) {
        if (!colony.upgradesVisible() || mc.player.openContainer != colony || mc.player.isSpectator()
                || !mc.player.inventory.getItemStack().isEmpty()) return false;
        if (slot == null || !slot.isEnabled()) return false;
        KeyBinding swap = mc.gameSettings.keyBindSwapHands;
        // Forge registers this binding as IN_GAME. Use its key/modifier here without changing its global context.
        if (keyCode == Keyboard.KEY_NONE || keyCode == Keyboard.KEY_ESCAPE || keyCode != swap.getKeyCode()
                || !swap.getKeyModifier().isActive(KeyConflictContext.GUI)
                || mc.gameSettings.keyBindInventory.isActiveAndMatches(keyCode)) return false;
        for (KeyBinding hotbar : mc.gameSettings.keyBindsHotbar) {
            if (hotbar.isActiveAndMatches(keyCode)) return false;
        }
        handleMouseClick(slot, slot.slotNumber, ContainerColonyController.OFFHAND_SWAP_SLOT, ClickType.SWAP);
        return true;
    }

    @Nullable private Row focusedRow() {
        if (openPicker != null) return options.row(focus);
        Row row = main.row(focus);
        Panel details = details();
        return row != null || details == null ? row : details.row(focus);
    }

    private boolean stepFocus(boolean previous, boolean tabKey) {
        List<Integer> ids = new ArrayList<>();
        Panel details = details();
        if (openPicker != null) {
            options.collectFocus(ids);
        } else {
            for (int i = 0; i < TAB_KEYS.length; ++i) ids.add(i);
            main.collectFocus(ids);
            if (details != null) details.collectFocus(ids);
        }
        // With no other focus targets, vertical arrows do not cycle the horizontal tab strip.
        if (!tabKey && openPicker == null && ids.size() == TAB_KEYS.length) return false;
        int index = ids.indexOf(focus);
        if (ids.isEmpty()) return true;
        int next = index + (previous ? -1 : 1);
        if (!tabKey && openPicker == null && details == couriers && index >= 0) {
            // The 26.3 vertical path treats the tab strip as one row above the courier selector.
            int selector = TAB_KEYS.length;
            if (index < selector) next = previous ? index : selector;
            else if (index == selector && previous) next = 0;
            else if (next == ids.size()) next = index;
            if (next != index) {
                focus = ids.get(next);
                details.ensureVisible(focus);
            }
            // Moving focus doesn't claim the arrow; the inventory close binding can still use it.
            return false;
        }
        // There is nothing above the route page's tab strip or below its last action. Unlike Tab,
        // the boundary arrow leaves focus in place and is still available to the container shortcuts.
        if (!tabKey && openPicker == null && details == routes && index >= 0
                && (previous ? focus < TAB_KEYS.length : next == ids.size())) return false;
        focus = ids.get(index < 0 ? (previous ? ids.size() - 1 : 0) : Math.floorMod(next, ids.size()));
        if (openPicker != null) options.ensureVisible(focus);
        else if (details != null) details.ensureVisible(focus);
        return true;
    }

    private void press(Row row) {
        if (row.pressed == null) return;
        focus = row.id;
        playClick();
        row.pressed.run();
    }

    private void playClick() { mc.getSoundHandler().playSound(PositionedSoundRecord.getMasterRecord(SoundEvents.UI_BUTTON_CLICK, 1F)); }

    private Row picker(Picker picker, String value) { return new Row(picker.id, value, BUTTON_HEIGHT, picker, () -> openPicker(picker)); }
    private static Row text(String value) { return new Row(NO_FOCUS, value, TEXT_HEIGHT, null, null); }
    private static Row button(int id, String value, int height, Runnable press) { return new Row(id, value, height, null, press); }

    private static String position(BlockPos pos) { return pos.getX() + ", " + pos.getY() + ", " + pos.getZ(); }

    private enum Picker {
        ROUTE(12), COURIER(13), PREFERRED(14);
        final int id;
        Picker(int id) { this.id = id; }
    }

    private static final class Row {
        final int id, height;
        final String label;
        @Nullable final Picker picker;
        @Nullable final Runnable pressed;

        Row(int id, String label, int height, @Nullable Picker picker, @Nullable Runnable pressed) {
            this.id = id;
            this.label = label;
            this.height = height;
            this.picker = picker;
            this.pressed = pressed;
        }
    }

    private final class Panel {
        final int gap;
        List<Row> rows = Collections.emptyList();
        int x, y, width, height, contentHeight, scroll;

        Panel(int gap) { this.gap = gap; }

        void setRows(List<Row> rows) {
            this.rows = rows;
            contentHeight = Math.max(0, -gap + rows.stream().mapToInt(row -> row.height + gap).sum());
            setScroll(scroll);
        }

        void setBounds(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = Math.max(0, height);
            setScroll(scroll);
        }

        int maxScroll() { return Math.max(0, contentHeight - height); }
        void setScroll(int value) { scroll = Math.max(0, Math.min(maxScroll(), value)); }
        boolean contains(int mx, int my) { return hit(mx, my, x, y, width, height); }
        int visibleWidth() { return viewWidth(width, maxScroll() > 0); }
        boolean scrollbarHit(int mx, int my, boolean popup) {
            return maxScroll() > 0 && overBar(mx, my, x, y, width, height, popup);
        }

        @Nullable Row row(int id) {
            for (Row row : rows) if (row.id == id) return row;
            return null;
        }

        int rowY(Row target) {
            int top = y - scroll;
            for (Row row : rows) {
                if (row == target) return top;
                top += row.height + gap;
            }
            return top;
        }

        void collectFocus(List<Integer> ids) { for (Row row : rows) if (row.pressed != null) ids.add(row.id); }

        void ensureVisible(int id) {
            Row row = row(id);
            if (row == null) return;
            int top = rowY(row);
            if (top < y) setScroll(scroll - y + top);
            else if (top + row.height > y + height) setScroll(scroll + top + row.height - y - height);
        }

        void draw(int mx, int my, boolean entry) {
            int w = visibleWidth();
            int top = y - scroll;
            try (Scissor ignored = new Scissor(x, y, w, height)) {
                for (Row row : rows) {
                    if (top < y + height && top + row.height > y) {
                        if (row.pressed == null) drawText(row.label, x, top, w, row.height, WIDGET_COLOR, true);
                        else drawButton(row.id, row.label, row.picker, x, top, w, row.height,
                                contains(mx, my) && hit(mx, my, x, top, w, row.height), entry);
                    }
                    top += row.height + gap;
                }
            }
            if (maxScroll() > 0) {
                int sx = guiLeft + barX(x, width), sy = guiTop + y + BAR_MARGIN;
                ColonyControllerSprite.TRACK.draw(sx + BAR_MARGIN, sy, 2, trackHeight(height));
                ColonyControllerSprite.THUMB.draw(sx, sy + thumbOffset(height, contentHeight, scroll, entry), BAR_WIDTH,
                        thumbHeight(height, contentHeight, entry));
            }
        }

        boolean click(int mx, int my) {
            if (!contains(mx, my)) return false;
            int top = y - scroll;
            int w = visibleWidth();
            for (Row row : rows) {
                if (row.pressed != null && hit(mx, my, x, top, w, row.height)) {
                    if (row.picker == null && openPicker == null) ensureVisible(row.id);
                    press(row);
                    return true;
                }
                top += row.height + gap;
            }
            return false;
        }
    }

    private final class Scissor implements AutoCloseable {
        @Nullable private final IntBuffer previous;

        Scissor(int x, int y, int width, int height) {
            int scale = new ScaledResolution(mc).getScaleFactor();
            int left = (guiLeft + x) * scale, bottom = mc.displayHeight - (guiTop + y + height) * scale;
            int right = left + width * scale, top = bottom + height * scale;
            if (GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
                previous = BufferUtils.createIntBuffer(16);
                GL11.glGetInteger(GL11.GL_SCISSOR_BOX, previous);
                left = Math.max(left, previous.get(0));
                bottom = Math.max(bottom, previous.get(1));
                right = Math.min(right, previous.get(0) + previous.get(2));
                top = Math.min(top, previous.get(1) + previous.get(3));
            } else {
                previous = null;
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
            GL11.glScissor(left, bottom, Math.max(0, right - left), Math.max(0, top - bottom));
        }

        @Override public void close() {
            if (previous == null) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            else GL11.glScissor(previous.get(0), previous.get(1), previous.get(2), previous.get(3));
        }
    }
}
