package local.rb26.controller;

import com.mojang.blaze3d.platform.InputConstants;
import com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen;
import com.teamresourceful.resourcefulbees.common.blockentities.ColonyControllerBlockEntity;
import com.teamresourceful.resourcefulbees.common.lib.constants.ColonyConstants;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyCourierSnapshot;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyRouteSnapshot;
import com.teamresourceful.resourcefulbees.common.logistics.CourierRouteEndpointEdit;
import com.teamresourceful.resourcefulbees.common.logistics.CourierRouteExecutionMode;
import com.teamresourceful.resourcefulbees.common.menus.ColonyControllerMenu;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModDataComponents;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModItems;
import earth.terrarium.olympus.client.components.base.ListWidget;
import earth.terrarium.olympus.client.components.compound.LayoutWidget;
import earth.terrarium.olympus.client.components.compound.radio.RadioState;
import earth.terrarium.olympus.client.components.dropdown.DropdownState;
import earth.terrarium.olympus.client.ui.context.ContextMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.FutureTask;

import static local.rb26.controller.ControllerEntry.*;
import static local.rb26.controller.ControllerEntry.Scene.*;
import static local.rb26.controller.ControllerJourney.*;

/** Continue the real Routes journey through courier scheduling, vanilla slots and a new menu. */
final class ControllerContinuation {
    static final String PREFERRED_NOT_REACHED = "compact_preferred_not_reached_by_mouse_or_tab";
    private static final UUID FIRST = new UUID(0xC0, 1), FIFTH = new UUID(0xC0, 6), NONE = new UUID(0, 0);
    private static final int HOTBAR_SLOT = ColonyConstants.SLOT_COUNT + 27 + 1;
    private static final List<String> OPTIONS = List.of("None (Idle)", "Route 1", "Route 3", "Route 4", "Route 5");
    private static final int DARK = 0x555555, WHITE = 0xffffff;

    enum Step { COURIERS, MANUAL, POPUP, PREFERENCE, UPGRADES_BEFORE, PUT_RADIUS, SWAP_RADIUS, VERIFY_RADIUS,
        EDIT_SOURCE, CLOSED, REOPENED, DONE }

    private record Observation(int menuId, long revision, List<ColonyRouteSnapshot> routes,
                               List<ColonyCourierSnapshot> couriers, int radius, boolean slotsActive,
                               ItemStack installed, ItemStack hotbar, ItemStack carried, UUID colony,
                               CourierRouteEndpointEdit dipperEdit) {}

    final Map<String, Object> actions = new LinkedHashMap<>();
    Step step = Step.COURIERS;
    private final ControllerEntry owner;
    private final ControllerJourney journey;
    // Private fields are pinned, read-only observations of native Olympus widgets/state.
    private final Field courierDetails = pinnedField(ColonyControllerScreen.class, "courierDetails");
    private final Field courierSelection = pinnedField(ColonyControllerScreen.class, "courierSelection");
    private final Field preferredSelection = pinnedField(ColonyControllerScreen.class, "preferredRouteSelection");
    private final Field routeDetails = pinnedField(ColonyControllerScreen.class, "routeDetails");
    private final Field routeSelection = pinnedField(ColonyControllerScreen.class, "routeSelection");
    private final Field content = pinnedField(ColonyControllerScreen.class, "content");
    private final Field selectedTab = pinnedField(ColonyControllerScreen.class, "selectedTab");
    private FutureTask<Observation> pending;
    private Observation observed;
    private ColonyCourierSnapshot initialCourier;
    private ContextMenu popup;
    private long stepStarted;
    private UUID preferred;
    private UUID colony;
    private ColonyControllerScreen closedScreen;
    private int closedMenuId;
    private String radiusInput;
    private Box hotbarBounds, upgradeBounds;
    private GuiPoint radiusMousePlace;

    private record GuiPoint(int x, int y) {
        static GuiPoint center(Box bounds) { return new GuiPoint(bounds.x() + bounds.w() / 2, bounds.y() + bounds.h() / 2); }
        List<Integer> coordinates() { return List.of(x, y); }
        Box clickBox() { return new Box(x, y, 1, 1); }
    }

    ControllerContinuation(ControllerEntry owner, ControllerJourney journey) throws ReflectiveOperationException {
        this.owner = owner;
        this.journey = journey;
    }

    boolean done() { return step == Step.DONE; }

    void checkDeadline() {
        // Catch a stalled packet, focus or reopen without occupying the shared slot for the entire fixture timeout.
        require(done() || stepStarted == 0 || System.nanoTime() - stepStarted < 12_000_000_000L,
                "Continuation did not reach native checkpoint " + step);
    }

    void tick(Minecraft mc, ColonyControllerScreen base, BlockPos pos) throws Exception {
        if (stepStarted == 0) stepStarted = System.nanoTime();
        require(journey.done() && journey.routes == Routes.DELETED, "Missing verified post-delete route state");
        var menu = base.getMenu();
        require(menu == mc.player.containerMenu && pos.equals(menu.getEntity().getBlockPos()), "Wrong continuation client menu");
        var details = (LayoutWidget<?>) courierDetails.get(base);
        var preference = (DropdownState<?>) preferredSelection.get(base);
        switch (step) {
            case COURIERS -> {
                if (!owner.showTab(mc, base, COURIER_MANUAL.tab)) return;
                if (!synced(mc, base, pos, false, 16, false, null)) return;
                initialCourier = observed.couriers.getFirst();
                colony = observed.colony;
                require(BEE.equals(((DropdownState<?>) courierSelection.get(base)).get()), "Wrong courier selected");
                click(mc, base, shown(base, journey.control(details, "Switch to Manual"), view(details)));
                go(Step.MANUAL);
            }
            case MANUAL -> {
                if (!synced(mc, base, pos, false, 16, true, null)) return;
                require(BEE.equals(((DropdownState<?>) courierSelection.get(base)).get()) && NONE.equals(preference.get())
                        && details.children().contains(preference.getButton()), "Wrong native manual selector");
                actions.put("manualModeSync", witness());
                click(mc, base, shown(base, preference.getButton(), view(details)));
                require(mc.gui.screen() instanceof ContextMenu && preference.isOpened(), "Preferred route popup did not open");
                popup = (ContextMenu) mc.gui.screen();
                go(Step.POPUP);
            }
            case POPUP -> {
                var list = popupList(mc);
                var rows = list.children();
                var labels = new ArrayList<String>();
                var ink = new LinkedHashMap<String, Ink>();
                for (var row : rows) {
                    String label = journey.label(row);
                    labels.add(label);
                    var visible = shown(popup, row, box(list));
                    if (visible.h() >= 15) ink.put(label, new Ink(visible, WHITE));
                }
                var eligible = menu.getRouteSnapshots().stream().filter(route -> route.enabled()
                        && route.executionMode() == CourierRouteExecutionMode.COURIER).map(ColonyRouteSnapshot::id).toList();
                require(labels.equals(OPTIONS) && eligible.equals(List.of(FIRST, new UUID(0xC0, 4), new UUID(0xC0, 5), FIFTH))
                        && !ink.isEmpty() && NONE.equals(preference.get()), "Wrong native preferred options: " + labels);
                var evidence = witness();
                evidence.put("popupLabels", labels);
                evidence.put("eligibleRouteUuids", eligible.stream().map(UUID::toString).toList());
                evidence.put("popupBounds", box(list).coordinates());
                evidence.put("popupVisibleBounds", box(list).intersect(viewport(popup)).coordinates());
                evidence.put("fifthRowBounds", box(rows.getLast()).coordinates());
                evidence.put("fifthRowVisibleBounds", shown(popup, rows.getLast(), box(list)).coordinates());
                if (!owner.captureJourney(mc, base, pos, PREFERRED_POPUP, evidence, ink)) return;
                actions.put("preferredOptions", evidence);
                choosePreference(mc, base, preference, list);
                go(Step.PREFERENCE);
            }
            case PREFERENCE -> {
                if (!synced(mc, base, pos, false, 16, true, preferred)) return;
                if (preferred != null) {
                    require(FIFTH.equals(preference.get()) && BEE.equals(((DropdownState<?>) courierSelection.get(base)).get()),
                            "Preferred route selection did not survive the menu sync");
                    var ink = journey.controlInk(base, details, "Scheduling: Manual", "Preferred route:");
                    var button = box(preference.getButton());
                    // Left-hand text only, not the chevron at the other end of the native button.
                    ink.put("Route 5", new Ink(new Box(button.x() + 4, button.y(), 55, button.h()).intersect(viewport(base)), DARK));
                    var evidence = witness();
                    evidence.put("input", actions.get("preferredInput"));
                    if (!owner.captureJourney(mc, base, pos, COURIER_MANUAL, evidence, ink)) return;
                    actions.put("preferredRouteSync", evidence);
                }
                go(owner.wantsAny(UPGRADES, UPGRADES_SYNCED, REOPENED) ? Step.UPGRADES_BEFORE : Step.DONE);
            }
            case UPGRADES_BEFORE -> {
                if (!owner.showTab(mc, base, UPGRADES.tab) || !synced(mc, base, pos, true, 16, true, preferred)) return;
                var labels = journey.controlInk(base, (LayoutWidget<?>) content.get(base), "Radius: 16 blocks", "Routes: 8", "Bees: 2");
                if (!owner.captureJourney(mc, base, pos, UPGRADES, witness(), labels)) return;
                if (!owner.wantsAny(UPGRADES_SYNCED, REOPENED)) { go(Step.DONE); return; }
                beginRadiusInput(mc, base);
            }
            case PUT_RADIUS -> {
                // Even the cursor transfer is witnessed server-side before placing the item.
                if (!observe(mc, pos)) return;
                require(observed.menuId == menu.containerId && observed.radius == 16 && observed.slotsActive
                        && observed.installed.isEmpty(), "Wrong server menu during radius pickup");
                if (observed.carried.isEmpty() && radiusItem(observed.hotbar)) return; // Await the vanilla click packet.
                require(observed.hotbar.isEmpty() && radiusItem(observed.carried) && radiusItem(menu.getCarried()),
                        "Mouse pickup did not synchronize before placing the radius upgrade");
                actions.put("radiusMousePickupSynced", true);
                require(radiusMousePlace != null && base.getChildAt(radiusMousePlace.x(), radiusMousePlace.y()).isEmpty(),
                        "Visible radius placement is now intercepted by a screen child");
                click(mc, base, radiusMousePlace.clickBox());
                go(Step.VERIFY_RADIUS);
            }
            case SWAP_RADIUS -> {
                require(base.getHoveredSlot() == menu.getSlot(ColonyConstants.RADIUS_SLOT) && menu.getCarried().isEmpty()
                        && mc.options.keyHotbarSlots[1].matches(keyEvent(InputConstants.KEY_2)),
                        "Native hotbar key does not target the visible radius slot");
                key(mc, InputConstants.KEY_2);
                moveMouse(mc, 2, 2);
                actions.put("radiusKeyboardHoveredSlot", ColonyConstants.RADIUS_SLOT);
                go(Step.VERIFY_RADIUS);
            }
            case VERIFY_RADIUS -> {
                if (!synced(mc, base, pos, true, 32, true, preferred)) return;
                var evidence = witness();
                evidence.put("input", radiusInput);
                evidence.put("hotbarBounds", hotbarBounds.coordinates());
                evidence.put("hotbarVisibleBounds", hotbarBounds.intersect(viewport(base)).coordinates());
                evidence.put("radiusSlotBounds", upgradeBounds.coordinates());
                evidence.put("upgradeInRadiusSlot", true);
                evidence.put("hotbarAndCursorEmpty", true);
                var ink = journey.controlInk(base, (LayoutWidget<?>) content.get(base), "Radius: 32 blocks", "Routes: 8", "Bees: 2");
                if (!owner.captureJourney(mc, base, pos, UPGRADES_SYNCED, evidence, ink)) return;
                actions.put("radiusUpgradeSync", evidence);
                go(owner.wantsAny(REOPENED) ? Step.EDIT_SOURCE : Step.DONE);
            }
            case EDIT_SOURCE -> {
                if (!owner.showTab(mc, base, ROUTE_ACTIONS.tab) || !synced(mc, base, pos, false, 32, true, preferred)) return;
                require(FIRST.equals(((DropdownState<?>) routeSelection.get(base)).get()) && observed.dipperEdit == null,
                        "Wrong selected route or stale Dipper context before Edit Source");
                var routes = (LayoutWidget<?>) routeDetails.get(base);
                var edit = shown(base, journey.control(routes, "Edit Source"), view(routes));
                // If the route details retained their lower scroll from the deletion, restore via its scrollbar.
                if (edit.h() == 0 && routes.getYScroll() > 0) {
                    scrollDetailsToTop(mc, base, routes);
                    return;
                }
                closedScreen = base;
                closedMenuId = menu.containerId;
                click(mc, base, edit);
                require(mc.gui.screen() == null && mc.player.containerMenu == mc.player.inventoryMenu,
                        "Edit Source did not close the real client menu");
                go(Step.CLOSED);
            }
            case REOPENED -> {
                require(base != closedScreen && menu.containerId != closedMenuId, "Did not get a new native screen and menu");
                if (!synced(mc, base, pos, false, 32, true, preferred)) return;
                require("OVERVIEW".equals(((Enum<?>) ((RadioState<?>) selectedTab.get(base)).get()).name()),
                        "New controller screen is not on its default Overview tab");
                require(reopenContext(mc, pos).equals(observed.dipperEdit), "Reopening changed the edit context");
                var evidence = witness();
                evidence.put("oldMenuId", closedMenuId);
                evidence.put("newMenuId", menu.containerId);
                evidence.put("defaultOverview", true);
                var ink = journey.controlInk(base, (LayoutWidget<?>) content.get(base),
                        "Operating radius: 32 blocks", "Routes: 6 / 8", "Registered couriers: 1 / 2", "Stored bees: 0");
                if (!owner.captureJourney(mc, base, pos, REOPENED, evidence, ink)) return;
                actions.put("freshOverviewSync", evidence);
                go(Step.DONE);
            }
            case CLOSED, DONE -> throw new IllegalStateException("Not a rendered continuation step: " + step);
        }
    }

    /** The old screen is intentionally gone; wait for the packet result before a new block interaction. */
    void whileClosed(Minecraft mc, BlockPos pos) throws Exception {
        require(step == Step.CLOSED && mc.gui.screen() == null && mc.player.containerMenu == mc.player.inventoryMenu,
                "Expected the closed native screen and player inventory menu");
        if (!observe(mc, pos) || observed.menuId != mc.player.inventoryMenu.containerId) return;
        var expected = reopenContext(mc, pos);
        require(expected.equals(observed.dipperEdit), "Real Edit Source packet did not arm the offhand Honey Dipper");
        assertRetainedState(pos, 32, true, preferred);
        actions.put("editSourceClose", Map.of("oldMenuId", closedMenuId, "verifiedServerDipperContext", true,
                "controller", pos.toShortString(), "colony", colony.toString(), "routeUuid", FIRST.toString(), "endpoint", "SOURCE"));
        require(mc.player.getMainHandItem().isEmpty(), "Reopening needs the player's empty main hand");
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
        var result = mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        actions.put("reopenInteraction", Map.of("method", "MultiPlayerGameMode.useItemOn", "clientResult", result.toString()));
        go(Step.REOPENED);
    }

    private CourierRouteEndpointEdit reopenContext(Minecraft mc, BlockPos pos) {
        return new CourierRouteEndpointEdit(mc.level.dimension(), pos, colony, FIRST, CourierRouteEndpointEdit.EndpointType.SOURCE);
    }

    private ListWidget popupList(Minecraft mc) {
        require(popup == mc.gui.screen() && popup.children().size() == 1 && popup.children().getFirst() instanceof ListWidget,
                "Native preferred popup did not stay open");
        return (ListWidget) popup.children().getFirst();
    }

    private void choosePreference(Minecraft mc, ColonyControllerScreen base, DropdownState<?> selector, ListWidget list) {
        var target = list.children().getLast();
        var visible = shown(popup, target, box(list));
        var input = new LinkedHashMap<String, Object>();
        input.put("targetVisibleBounds", visible.coordinates());
        actions.put("preferredInput", input);
        if (visible.h() > 0 && visible.w() > 0) {
            var point = GuiPoint.center(visible);
            boolean hit = popup.getChildAt(point.x(), point.y()).orElse(null) == list
                    && list.getChildAt(point.x(), point.y()).orElse(null) == target && target.active;
            input.put("method", "mouse_click");
            input.put("pointGui", point.coordinates());
            input.put("nativeHitFifth", hit);
            require(hit, "Visible preferred-route point does not target the fifth native popup button");
            var oldButton = selector.getButton();
            click(mc, popup, point.clickBox());
            input.put("popupClosedToController", mc.gui.screen() == base && !selector.isOpened());
            input.put("backgroundButtonRebuilt", selector.getButton() != oldButton);
            input.put("selectorImmediatelyAfterClose", Objects.toString(selector.get()));
            // ContextMenu auto-closes. Gui.setScreen reinitializes the background, whose
            // preferred dropdown is built from the pre-packet menu snapshot. PREFERENCE
            // must prove the actual synchronized selection instead of reading that transient value.
            preferred = FIFTH;
        } else {
            int remainingScroll = Math.max(0, list.getContentHeight() - list.getHeight() - list.getScroll());
            require(base.height == 240 && target.getY() - remainingScroll >= popup.height,
                    "Unexpected popup geometry; cannot classify the native mouse path as clipped");
            // Tab and Enter go through KeyboardHandler and Screen's own focus traversal, never setFocused or state setters.
            var focus = new ArrayList<Integer>();
            for (int i = 0; i < list.children().size(); i++) {
                key(mc, InputConstants.KEY_TAB);
                require(mc.gui.screen() == popup, "Tab unexpectedly closed the preferred popup");
                int index = popup.getFocused() == list ? list.children().indexOf(list.getFocused()) : -1;
                focus.add(index);
                if (index == list.children().size() - 1) {
                    key(mc, InputConstants.KEY_RETURN);
                    require(FIFTH.equals(selector.get()), "Native Enter on the fifth focused option did not select it");
                    preferred = FIFTH;
                    break;
                }
            }
            input.put("method", preferred == null ? "not_reached" : "keyboard_tab_enter_clipped");
            input.put("tabFocusIndexes", focus);
            input.put("mouseClippedEvenAtMaxScroll", true);
            if (mc.gui.screen() == popup) key(mc, InputConstants.KEY_ESCAPE);
            if (preferred == null) {
                require(NONE.equals(selector.get()), "Clipped native popup changed an unexpected preference");
                owner.markUnavailable(COURIER_MANUAL, PREFERRED_NOT_REACHED);
            }
        }
        require(mc.gui.screen() == base && !selector.isOpened(), "Native preferred popup did not close back to its Controller");
    }

    private void beginRadiusInput(Minecraft mc, ColonyControllerScreen base) {
        var menu = base.getMenu();
        var hotbar = menu.getSlot(HOTBAR_SLOT);
        var upgrade = menu.getSlot(ColonyConstants.RADIUS_SLOT);
        require(hotbar.getContainerSlot() == 1 && upgrade.getContainerSlot() == ColonyConstants.RADIUS_SLOT,
                "Wrong menu slots for native radius gesture");
        hotbarBounds = slotBounds(base, hotbar);
        upgradeBounds = slotBounds(base, upgrade);
        require(upgradeBounds.intersect(viewport(base)).equals(upgradeBounds), "Native radius slot is not visible");
        var plan = new LinkedHashMap<String, Object>();
        plan.put("hotbarBounds", hotbarBounds.coordinates());
        plan.put("radiusSlotBounds", upgradeBounds.coordinates());
        actions.put("radiusInputPlan", plan);
        var pickup = slotMousePoint(base, hotbarBounds, "hotbar", plan);
        radiusMousePlace = slotMousePoint(base, upgradeBounds, "radius", plan);
        if (pickup != null && radiusMousePlace != null) {
            radiusInput = "mouse_pickup_place";
            plan.put("method", radiusInput);
            click(mc, base, pickup.clickBox());
            require(radiusItem(menu.getCarried()) && hotbar.getItem().isEmpty(), "Native radius pickup had no carried item");
            go(Step.PUT_RADIUS);
        } else {
            boolean clipped = hotbarBounds.intersect(viewport(base)).h() == 0;
            require(!clipped || base.height == 240, "Unexpected clipped hotbar outside compact profile");
            radiusInput = clipped ? "keyboard_hotbar_2_swap_clipped" : "keyboard_hotbar_2_swap_widget_intercept";
            plan.put("method", radiusInput);
            var hover = GuiPoint.center(upgradeBounds);
            moveMouse(mc, hover.x(), hover.y());
            owner.awaitForegroundFrames();
            go(Step.SWAP_RADIUS);
        }
    }

    private static GuiPoint slotMousePoint(ColonyControllerScreen screen, Box bounds, String name, Map<String, Object> plan) {
        // AbstractContainerScreen dispatches to Screen first. A hit on any top-level widget
        // consumes that click before vanilla checks slots, even if the widget has no button there.
        // Include AbstractContainerScreen.isHovering's one-pixel halo; never claim a widget
        // blocks the whole slot based on its centre alone.
        var area = new Box(bounds.x() - 1, bounds.y() - 1, bounds.w() + 2, bounds.h() + 2).intersect(viewport(screen));
        var blockedBy = new java.util.LinkedHashSet<String>();
        GuiPoint best = null;
        var center = GuiPoint.center(bounds);
        int nearest = Integer.MAX_VALUE;
        for (int y = area.y(); y < area.y() + area.h(); y++) {
            for (int x = area.x(); x < area.x() + area.w(); x++) {
                var child = screen.getChildAt(x, y).orElse(null);
                if (child != null) {
                    blockedBy.add(child.getClass().getName());
                } else {
                    int distance = Math.abs(x - center.x()) + Math.abs(y - center.y());
                    if (distance < nearest) {
                        nearest = distance;
                        best = new GuiPoint(x, y);
                    }
                }
            }
        }
        plan.put(name + "VisibleHitArea", area.coordinates());
        plan.put(name + "MouseInterceptors", List.copyOf(blockedBy));
        plan.put(name + "MousePointGui", best == null ? List.of() : best.coordinates());
        return best;
    }

    private static Box slotBounds(ColonyControllerScreen screen, Slot slot) {
        return new Box(screen.getLeftPos() + slot.x, screen.getTopPos() + slot.y, 16, 16);
    }

    private static KeyEvent keyEvent(int key) {
        // 26.3's SDL event carries both a physical key and a shortcut key. Screen reads the latter for Tab.
        int shortcut = switch (key) {
            case InputConstants.KEY_TAB -> '\t';
            case InputConstants.KEY_RETURN -> '\r';
            case InputConstants.KEY_ESCAPE -> 0x1b;
            case InputConstants.KEY_2 -> '2';
            default -> throw new IllegalArgumentException("Unexpected fixture key: " + key);
        };
        return new KeyEvent(key, shortcut, 0);
    }

    private static void key(Minecraft mc, int key) {
        var event = keyEvent(key);
        long window = mc.getWindow().handle();
        mc.keyboardHandler.keyPress(window, InputConstants.PRESS, event);
        mc.keyboardHandler.keyPress(window, InputConstants.RELEASE, event);
    }

    private static void scrollDetailsToTop(Minecraft mc, ColonyControllerScreen screen, LayoutWidget<?> pane) {
        var bounds = box(pane).intersect(viewport(screen));
        int x = bounds.x() + bounds.w() - 4, y = bounds.y() + bounds.h() - 8, endY = bounds.y() + 4;
        require(pane.isOverScrollbarY(x, y), "Routes scrollbar is outside the visible pane");
        moveMouse(mc, x, y);
        require(screen.mouseClicked(mouse(x, y), false) && pane.isDragging(), "Native Routes scrollbar did not capture press");
        require(screen.mouseDragged(mouse(x, endY), 0, endY - y), "Native Routes scrollbar rejected drag to top");
        screen.mouseReleased(mouse(x, endY));
        moveMouse(mc, 2, 2);
        require(pane.getYScroll() == 0 && !pane.isDragging(), "Native Routes scrollbar did not return to top");
    }

    private boolean observe(Minecraft mc, BlockPos pos) throws Exception {
        if (pending == null) {
            var server = mc.getSingleplayerServer();
            var uuid = mc.player.getUUID();
            pending = new FutureTask<>(() -> {
                var player = server.getPlayerList().getPlayer(uuid);
                require(player != null && player.level().getBlockEntity(pos) instanceof ColonyControllerBlockEntity,
                        "Missing server player or Controller");
                var tile = (ColonyControllerBlockEntity) player.level().getBlockEntity(pos);
                var current = player.containerMenu;
                boolean active = false;
                if (current instanceof ColonyControllerMenu menu) {
                    require(menu.getEntity() == tile && menu.stillValid(player), "Wrong continuation server menu");
                    active = slotsGated(menu);
                } else require(current == player.inventoryMenu, "Unexpected server menu while Controller is closed");
                var dipper = player.getOffhandItem();
                require(dipper.is(ModItems.HONEY_DIPPER.get()), "Server no longer holds the offhand Honey Dipper");
                var inventory = tile.getUpgradeInventory();
                var installed = inventory.getAmountAsInt(ColonyConstants.RADIUS_SLOT) == 0 ? ItemStack.EMPTY
                        : inventory.getResource(ColonyConstants.RADIUS_SLOT).toStack(inventory.getAmountAsInt(ColonyConstants.RADIUS_SLOT));
                return new Observation(current.containerId, tile.getRouteRevision(), tile.getRouteSnapshots(), tile.getCourierSnapshots(),
                        tile.getOperatingRadius(), active, installed, player.getInventory().getItem(1).copy(), current.getCarried().copy(),
                        tile.getColonyId(), dipper.get(ModDataComponents.DIPPER_ROUTE_EDIT));
            });
            server.execute(pending);
            return false;
        }
        if (!pending.isDone()) return false;
        observed = pending.get();
        pending = null;
        return true;
    }

    private boolean synced(Minecraft mc, ColonyControllerScreen base, BlockPos pos, boolean slots, int radius,
                           boolean manual, UUID route) throws Exception {
        var menu = base.getMenu();
        if (menu.getOperatingRadius() != radius || menu.getRouteCount() != 6 || menu.getMaxRoutes() != 8
                || menu.getMaxBees() != 2 || menu.getRegisteredCourierCount() != 1 || menu.getStoredBeeCount() != 0
                || !menu.getRouteSnapshots().equals(Routes.DELETED.snapshots(pos)) || !courier(menu.getCourierSnapshots(), manual, route)) return false;
        require(slotsGated(menu) == slots && menu.getCarried().isEmpty(), "Wrong native tab slot gates or cursor");
        var installed = menu.getSlot(ColonyConstants.RADIUS_SLOT).getItem();
        var hotbar = menu.getSlot(HOTBAR_SLOT).getItem();
        if (!radiusStorage(radius, installed, hotbar) || !observe(mc, pos)) return false;
        require(observed.menuId == menu.containerId, "Client/server continuation menu id mismatch");
        if (observed.slotsActive != slots) return false; // The native tab packet can lag the client gate.
        assertRetainedState(pos, radius, manual, route);
        require(observed.couriers.equals(menu.getCourierSnapshots()) && ItemStack.matches(observed.installed, installed)
                && ItemStack.matches(observed.hotbar, hotbar), "Live menu differs from integrated server");
        return true;
    }

    private void assertRetainedState(BlockPos pos, int radius, boolean manual, UUID route) {
        require(observed.revision == journey.witnessedRevision() && observed.routes.equals(Routes.DELETED.snapshots(pos))
                && (colony == null || colony.equals(observed.colony)), "Controller identity or routes changed after delete checkpoint");
        require(observed.radius == radius && courier(observed.couriers, manual, route)
                && radiusStorage(radius, observed.installed, observed.hotbar) && observed.carried.isEmpty(),
                "Wrong server courier, radius upgrade storage, or carried item");
    }

    private boolean courier(List<ColonyCourierSnapshot> snapshots, boolean manual, UUID route) {
        if (snapshots.size() != 1) return false;
        var bee = snapshots.getFirst();
        if (!manual) return isAutomaticCourier(bee);
        return initialCourier != null && BEE.equals(bee.id()) && initialCourier.name().equals(bee.name())
                && bee.location() == initialCourier.location() && bee.deliveryState().equals(initialCourier.deliveryState())
                && bee.routeId() == null && bee.manualMode() && Objects.equals(route, bee.preferredRouteId())
                && bee.cargoAmount() == 0 && initialCourier.cargoName().equals(bee.cargoName());
    }

    private static boolean slotsGated(ColonyControllerMenu menu) {
        boolean active = menu.isInventoryVisible();
        require(menu.areUpgradeSlotsActive() == active && menu.slots.size() == 39
                && menu.slots.stream().allMatch(slot -> slot.isActive() == active), "Wrong tab slot activation");
        return active;
    }

    private static boolean radiusStorage(int radius, ItemStack installed, ItemStack hotbar) {
        return radius == 16 ? installed.isEmpty() && radiusItem(hotbar) : radiusItem(installed) && hotbar.isEmpty();
    }

    private static boolean radiusItem(ItemStack stack) { return stack.is(ModItems.COLONY_RADIUS_UPGRADE.get()) && stack.getCount() == 1; }

    private LinkedHashMap<String, Object> witness() {
        var bee = observed.couriers.getFirst();
        var proof = new LinkedHashMap<String, Object>();
        proof.put("serverRouteRevision", observed.revision);
        proof.put("serverAndClientRouteUuids", observed.routes.stream().map(route -> route.id().toString()).toList());
        proof.put("serverAndClientCourierUuid", bee.id().toString());
        proof.put("manual", bee.manualMode());
        proof.put("deliveryState", bee.deliveryState());
        proof.put("preferredUuid", Objects.toString(bee.preferredRouteId(), "none"));
        proof.put("radius", observed.radius);
        proof.put("menuId", observed.menuId);
        proof.put("allSlotsActive", observed.slotsActive);
        return proof;
    }

    private void go(Step next) {
        step = next;
        stepStarted = System.nanoTime();
        trace("Continuation -> " + step);
    }
}
