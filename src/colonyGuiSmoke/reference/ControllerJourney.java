package local.rb26.controller;

import com.mojang.blaze3d.platform.InputConstants;
import com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyCourierSnapshot;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyRouteSnapshot;
import com.teamresourceful.resourcefulbees.common.menus.ColonyControllerMenu;
import earth.terrarium.olympus.client.components.base.ListWidget;
import earth.terrarium.olympus.client.components.base.renderer.WidgetRenderer;
import earth.terrarium.olympus.client.components.buttons.Button;
import earth.terrarium.olympus.client.components.compound.LayoutWidget;
import earth.terrarium.olympus.client.components.dropdown.DropdownState;
import earth.terrarium.olympus.client.components.renderers.TextWidgetRenderer;
import earth.terrarium.olympus.client.components.string.TextWidget;
import earth.terrarium.olympus.client.ui.context.ContextMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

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

/** Scroll, edit and confirm through the pinned native Routes UI, including the real Olympus overlay. */
final class ControllerJourney {
    private static final UUID FIRST = id(1), DISABLED = id(2), LAST = id(7);
    private static final String CONFIRM = "Delete this route? This cannot be undone.";
    private static final int LABEL_INK = 0x555555, OPTION_INK = 0xffffff;

    enum Routes {
        INITIAL(0), FIRST_RAISED(1), REORDERED(3), LAST_RAISED(4), LAST_DISABLED(5), DELETED(6);

        final int revisionDelta;

        Routes(int revisionDelta) { this.revisionDelta = revisionDelta; }

        List<ColonyRouteSnapshot> snapshots(BlockPos pos) {
            var order = switch (this) {
                case INITIAL, FIRST_RAISED -> List.of(1, 2, 3, 4, 5, 6, 7);
                case REORDERED, LAST_RAISED, LAST_DISABLED -> List.of(1, 3, 4, 5, 6, 7, 2);
                case DELETED -> List.of(1, 3, 4, 5, 6, 2);
            };
            return order.stream().map(number -> {
                var fixture = route(number, pos);
                if ((number == 1 && this != INITIAL) || (number == 7 && ordinal() >= LAST_RAISED.ordinal())) {
                    fixture = fixture.withPriority(6);
                }
                if (number == 7 && this == LAST_DISABLED) fixture = fixture.withEnabled(false);
                return ColonyRouteSnapshot.from(fixture);
            }).toList();
        }
    }

    enum Step {
        OPEN, SCROLL_FIRST_POPUP, SHOW_FIRST_POPUP, SCROLL_FIRST_DETAILS, RAISE_FIRST, OPEN_REORDER_POPUP,
        SCROLL_REORDER_POPUP, MOVE_DISABLED, PICK_OLD_LAST, SCROLL_LAST_DETAILS, SHOW_ACTIONS,
        DISABLE, ASK_DELETE, SCROLL_PROMPT, SHOW_CONFIRM, SCROLL_CANCELLED, ASK_AGAIN,
        SCROLL_REARMED, CONFIRM_DELETE, VERIFY_DELETED, DONE
    }

    private record ServerState(long revision, List<ColonyRouteSnapshot> routes, List<ColonyCourierSnapshot> couriers) {}

    final Map<String, Object> actions = new LinkedHashMap<>();
    Step step = Step.OPEN;
    Routes routes = Routes.INITIAL;
    private final ControllerEntry owner;
    private final Scene lastScene;
    private final Field selection = pinnedField(ColonyControllerScreen.class, "routeSelection");
    private final Field details = pinnedField(ColonyControllerScreen.class, "routeDetails");
    private final Field pendingDelete = pinnedField(ColonyControllerScreen.class, "pendingRouteDeletion");
    private final Field buttonRenderer = pinnedField(Button.class, "renderer");
    private final Field rendererText = pinnedField(TextWidgetRenderer.class, "text");
    private final Field widgetText = pinnedField(TextWidget.class, "text");
    private FutureTask<ServerState> sample;
    private FutureTask<Void> reorder;
    private long initialRevision = -1, witnessedRevision;
    private ContextMenu popup;
    private int backgroundScroll;
    private List<String> oldPopupLabels;

    ControllerJourney(ControllerEntry owner, Scene lastScene) throws ReflectiveOperationException {
        this.owner = owner;
        this.lastScene = lastScene;
    }

    boolean done() { return step == Step.DONE; }

    long witnessedRevision() { return witnessedRevision; }

    void tick(Minecraft mc, ColonyControllerScreen base, BlockPos pos) throws Exception {
        var client = base.getMenu();
        require(client == mc.player.containerMenu && pos.equals(client.getEntity().getBlockPos()), "Wrong journey client menu");
        require(!client.isInventoryVisible() && !client.areUpgradeSlotsActive() && client.getCarried().isEmpty(),
                "Routes input leaked into the player inventory");
        var pane = (LayoutWidget<?>) details.get(base);
        var selected = (DropdownState<?>) selection.get(base);
        switch (step) {
            case OPEN -> {
                if (!synced(mc, base, pos, Routes.INITIAL)) return;
                require(FIRST.equals(selected.get()) && pane.getYScroll() == 0, "Expected unscrolled first route");
                openPopup(mc, base, selected, pane);
                go(Step.SCROLL_FIRST_POPUP);
            }
            case SCROLL_FIRST_POPUP -> {
                scrollPopup(mc, true);
                go(Step.SHOW_FIRST_POPUP);
            }
            case SHOW_FIRST_POPUP -> {
                require(FIRST.equals(selected.get()) && pane.getYScroll() == backgroundScroll,
                        "Popup input changed selection or scrolled the route details");
                var nativeList = list(mc);
                var labels = popupLabels(nativeList);
                require(labels.equals(routeLabels(Routes.INITIAL.snapshots(pos))), "Wrong original popup labels: " + labels);
                require(atBottom(nativeList) && shown(popup, nativeList.children().getLast(), box(nativeList)).h() == 20,
                        "Popup bottom does not show the entire seventh row");
                if (!owner.captureJourney(mc, base, pos, ROUTE_POPUP, popupWitness(nativeList, labels, pos), popupInk(nativeList, labels))) return;
                // The Olympus list owns wheel input inside its bounds, not everywhere outside it.
                boolean outsideWheel = popup.mouseScrolled(4, 4, 0, -1);
                require(mc.gui.screen() == popup && pane.getYScroll() == backgroundScroll && FIRST.equals(selected.get()),
                        "Outside wheel affected the Controller behind the popup");
                click(mc, popup, 4, 4);
                require(mc.gui.screen() == base && FIRST.equals(selected.get()) && !selected.isOpened(), "Click-through or popup did not dismiss");
                actions.put("popupInput", Map.of("trackClickReachedBottom", true, "outsideWheelConsumed", outsideWheel,
                        "outsideClickDismissedWithoutChangingSelection", true));
                go(lastScene == ROUTE_POPUP ? Step.DONE : Step.SCROLL_FIRST_DETAILS);
            }
            case SCROLL_FIRST_DETAILS -> {
                scrollDetails(mc, base, pane);
                go(Step.RAISE_FIRST);
            }
            case RAISE_FIRST -> {
                require(FIRST.equals(selected.get()), "Priority click was not on first route");
                clickControl(mc, base, pane, "Priority +1");
                go(Step.OPEN_REORDER_POPUP);
            }
            case OPEN_REORDER_POPUP -> {
                if (!synced(mc, base, pos, Routes.FIRST_RAISED)) return;
                actions.put("firstPriority", witness(pos));
                openPopup(mc, base, selected, pane);
                go(Step.SCROLL_REORDER_POPUP);
            }
            case SCROLL_REORDER_POPUP -> {
                scrollPopup(mc, false);
                go(Step.MOVE_DISABLED);
            }
            case MOVE_DISABLED -> {
                var nativeList = list(mc);
                oldPopupLabels = popupLabels(nativeList);
                require(atBottom(nativeList) && FIRST.equals(selected.get()) && pane.getYScroll() == backgroundScroll
                                && oldPopupLabels.equals(routeLabels(Routes.FIRST_RAISED.snapshots(pos))),
                        "Wrong native popup before reorder");
                // Same fixture perturbation as Forge: move the disabled second route while the popup is open.
                var server = mc.getSingleplayerServer();
                var playerId = mc.player.getUUID();
                reorder = new FutureTask<>(() -> {
                    var tile = serverMenu(server, playerId, pos).getEntity();
                    var disabled = tile.getRoutes().get(DISABLED);
                    require(disabled != null && !disabled.enabled() && tile.removeRoute(DISABLED) && tile.addRoute(disabled),
                            "Could not move the disabled fixture route to the end");
                    return null;
                });
                server.execute(reorder);
                go(Step.PICK_OLD_LAST);
            }
            case PICK_OLD_LAST -> {
                if (!reorder.isDone()) return;
                reorder.get();
                if (!synced(mc, base, pos, Routes.REORDERED)) return;
                var nativeList = list(mc);
                require(atBottom(nativeList) && popupLabels(nativeList).equals(oldPopupLabels)
                        && DISABLED.equals(client.getRouteSnapshots().getLast().id()) && FIRST.equals(selected.get()),
                        "Opened popup changed when the real menu reordered");
                click(mc, popup, shown(popup, nativeList.children().getLast(), box(nativeList)));
                require(mc.gui.screen() == base && LAST.equals(selected.get()), "Old seventh row did not keep its original UUID");
                var proof = witness(pos);
                proof.put("clickedFrozenLabel", oldPopupLabels.getLast());
                proof.put("chosenUuid", selected.get().toString());
                actions.put("stableUuidAfterReorder", proof);
                go(Step.SCROLL_LAST_DETAILS);
            }
            case SCROLL_LAST_DETAILS -> {
                scrollDetails(mc, base, pane);
                go(Step.SHOW_ACTIONS);
            }
            case SHOW_ACTIONS -> {
                require(LAST.equals(selected.get()) && pane.getYScroll() == bottom(pane), "Wrong selected/scroll state for route actions");
                if (!owner.captureJourney(mc, base, pos, ROUTE_ACTIONS, detailsWitness(base, pane, pos),
                        controlInk(base, pane, "Disable Route", "Priority +1", "Priority -1", "Delete Route"))) return;
                if (lastScene == ROUTE_ACTIONS) go(Step.DONE);
                else {
                    clickControl(mc, base, pane, "Priority +1");
                    go(Step.DISABLE);
                }
            }
            case DISABLE -> {
                if (!synced(mc, base, pos, Routes.LAST_RAISED)) return;
                actions.put("selectedPriority", witness(pos));
                clickControl(mc, base, pane, "Disable Route");
                go(Step.ASK_DELETE);
            }
            case ASK_DELETE -> {
                if (!synced(mc, base, pos, Routes.LAST_DISABLED)) return;
                require(LAST.equals(selected.get()), "Route toggle displaced selection");
                actions.put("selectedDisabled", witness(pos));
                clickControl(mc, base, pane, "Delete Route");
                go(Step.SCROLL_PROMPT);
            }
            case SCROLL_PROMPT -> {
                require(LAST.equals(pendingDelete.get(base)), "Delete click did not arm the inline prompt");
                scrollDetails(mc, base, pane);
                go(Step.SHOW_CONFIRM);
            }
            case SHOW_CONFIRM -> {
                if (!synced(mc, base, pos, Routes.LAST_DISABLED)) return;
                var evidence = detailsWitness(base, pane, pos);
                var ink = controlInk(base, pane, CONFIRM, "Confirm Delete", "Cancel");
                require(LAST.equals(selected.get()) && LAST.equals(pendingDelete.get(base))
                        && pane.getYScroll() == bottom(pane), "Expected pending prompt for last route at the details bottom");
                evidence.put("pendingDelete", pendingDelete.get(base).toString());
                if (!owner.captureJourney(mc, base, pos, ROUTE_CONFIRM, evidence, ink)) return;
                actions.put("promptDidNotDelete", witness(pos));
                clickControl(mc, base, pane, "Cancel");
                go(Step.SCROLL_CANCELLED);
            }
            case SCROLL_CANCELLED -> {
                require(pendingDelete.get(base) == null && LAST.equals(selected.get()), "Cancel did not disarm the same route");
                scrollDetails(mc, base, pane);
                go(Step.ASK_AGAIN);
            }
            case ASK_AGAIN -> {
                if (!synced(mc, base, pos, Routes.LAST_DISABLED)) return;
                actions.put("cancelPreservedRoute", witness(pos));
                clickControl(mc, base, pane, "Delete Route");
                go(Step.SCROLL_REARMED);
            }
            case SCROLL_REARMED -> {
                require(LAST.equals(pendingDelete.get(base)), "Reopened prompt was not for the same route");
                scrollDetails(mc, base, pane);
                go(Step.CONFIRM_DELETE);
            }
            case CONFIRM_DELETE -> {
                clickControl(mc, base, pane, "Confirm Delete");
                go(Step.VERIFY_DELETED);
            }
            case VERIFY_DELETED -> {
                if (!synced(mc, base, pos, Routes.DELETED)) return;
                // The server and menu lists, endpoint snapshots and revision must now differ only by this deletion.
                require(pendingDelete.get(base) == null && FIRST.equals(selected.get()), "Deleted route selection did not recover");
                var proof = witness(pos);
                proof.put("removedUuid", LAST.toString());
                actions.put("confirmRemovedOnlySelectedRoute", proof);
                go(Step.DONE);
            }
            case DONE -> throw new IllegalStateException("Journey already completed");
        }
    }

    private void go(Step next) {
        step = next;
        trace("Routes journey -> " + step);
    }

    private static UUID id(int number) { return new UUID(0xC0L, number); }

    static boolean isAutomaticCourier(ColonyCourierSnapshot bee) {
        return bee.id().equals(BEE) && bee.location() == ColonyCourierSnapshot.Location.ACTIVE && !bee.manualMode()
                && "IDLE".equals(bee.deliveryState()) && bee.routeId() == null && bee.preferredRouteId() == null
                && bee.cargoAmount() == 0 && !bee.name().isBlank();
    }

    private static ColonyControllerMenu serverMenu(net.minecraft.server.MinecraftServer server, UUID uuid, BlockPos pos) {
        var player = server.getPlayerList().getPlayer(uuid);
        require(player != null && player.containerMenu instanceof ColonyControllerMenu menu && menu.stillValid(player)
                        && !menu.isInventoryVisible() && pos.equals(menu.getEntity().getBlockPos()), "Wrong journey server menu");
        return (ColonyControllerMenu) player.containerMenu;
    }

    private boolean synced(Minecraft mc, ColonyControllerScreen screen, BlockPos pos, Routes expected) throws Exception {
        var target = expected.snapshots(pos);
        var menu = screen.getMenu();
        var bees = menu.getCourierSnapshots();
        if (menu.getRouteCount() != target.size() || menu.getOperatingRadius() != 16 || menu.getMaxRoutes() != 8
                || menu.getMaxBees() != 2 || menu.getRegisteredCourierCount() != 1 || menu.getStoredBeeCount() != 0
                || !menu.getRouteSnapshots().equals(target) || bees.size() != 1 || !isAutomaticCourier(bees.getFirst())) return false;
        if (sample == null) {
            var server = mc.getSingleplayerServer();
            var playerId = mc.player.getUUID();
            sample = new FutureTask<>(() -> {
                var tile = serverMenu(server, playerId, pos).getEntity();
                return new ServerState(tile.getRouteRevision(), tile.getRouteSnapshots(), tile.getCourierSnapshots());
            });
            server.execute(sample);
            return false;
        }
        if (!sample.isDone()) return false;
        var observed = sample.get();
        sample = null;
        require(observed.routes.equals(target) && observed.couriers.equals(bees), "Integrated server and live client menu have different snapshots");
        if (initialRevision < 0) initialRevision = observed.revision;
        require(observed.revision == initialRevision + expected.revisionDelta, "Unexpected server route revision: " + observed.revision);
        witnessedRevision = observed.revision;
        routes = expected;
        return true;
    }

    private LinkedHashMap<String, Object> witness(BlockPos pos) {
        var result = new LinkedHashMap<String, Object>();
        result.put("serverRouteRevision", witnessedRevision);
        result.put("serverAndClientRoutes", routes.snapshots(pos).stream().map(route -> Map.of(
                "uuid", route.id().toString(), "priority", route.priority(), "enabled", route.enabled(),
                "executionMode", route.executionMode().name())).toList());
        return result;
    }

    private Map<String, Object> popupWitness(ListWidget list, List<String> labels, BlockPos pos) {
        var result = witness(pos);
        result.put("selectedRoute", FIRST.toString());
        result.put("popupViewport", box(list).coordinates());
        result.put("popupScroll", list.getScroll());
        result.put("popupContentHeight", list.getContentHeight());
        result.put("popupLabels", labels);
        result.put("underlyingDetailsScroll", backgroundScroll);
        return result;
    }

    private LinkedHashMap<String, Object> detailsWitness(ColonyControllerScreen base, LayoutWidget<?> pane, BlockPos pos)
            throws IllegalAccessException {
        var result = witness(pos);
        result.put("selectedRoute", Objects.toString(((DropdownState<?>) selection.get(base)).get()));
        result.put("detailsViewport", view(pane).coordinates());
        result.put("detailsScroll", pane.getYScroll());
        return result;
    }

    private static List<String> routeLabels(List<ColonyRouteSnapshot> snapshots) {
        var labels = new ArrayList<String>();
        for (var snapshot : snapshots) {
            labels.add("Route " + (labels.size() + 1) + " - " + snapshot.resourceType() + (snapshot.enabled() ? "" : " [Disabled]"));
        }
        return labels;
    }

    private List<String> popupLabels(ListWidget list) throws ReflectiveOperationException {
        var labels = new ArrayList<String>();
        for (var row : list.children()) labels.add(label(row));
        return labels;
    }

    String label(AbstractWidget widget) throws ReflectiveOperationException {
        if (widget instanceof TextWidget) return ((Component) widgetText.get(widget)).getString();
        if (!(widget instanceof Button)) return "";
        Object renderer = buttonRenderer.get(widget);
        if (!(renderer instanceof TextWidgetRenderer<?>)) {
            // Olympus Widgets.dropdown wraps a TextWidgetRenderer with one padded renderer.
            for (Field capture : renderer.getClass().getDeclaredFields()) {
                if (!WidgetRenderer.class.isAssignableFrom(capture.getType())) continue;
                capture.setAccessible(true);
                renderer = capture.get(renderer);
                break;
            }
        }
        return renderer instanceof TextWidgetRenderer<?> ? ((Component) rendererText.get(renderer)).getString() : "";
    }

    private Map<String, Ink> popupInk(ListWidget list, List<String> labels) {
        var ink = new LinkedHashMap<String, Ink>();
        for (int i = 0; i < labels.size(); i++) {
            var row = list.children().get(i);
            var bounds = shown(popup, row, box(list));
            if (bounds.h() >= 15 && bounds.y() <= row.getY() + 6) {
                ink.put(labels.get(i), new Ink(bounds, OPTION_INK));
            }
        }
        require(ink.containsKey(labels.getLast()), "Final native option has no visible sample area");
        return ink;
    }

    Map<String, Ink> controlInk(Screen screen, LayoutWidget<?> pane, String... names) throws ReflectiveOperationException {
        var ink = new LinkedHashMap<String, Ink>();
        for (var name : names) {
            var control = control(pane, name);
            var bounds = shown(screen, control, view(pane));
            require(bounds.h() == control.getHeight() && bounds.w() == control.getWidth(), "Clipped native control: " + name);
            ink.put(name, new Ink(bounds, LABEL_INK));
        }
        return ink;
    }

    AbstractWidget control(LayoutWidget<?> pane, String name) throws ReflectiveOperationException {
        for (var listener : pane.children()) {
            if (listener instanceof AbstractWidget widget && widget.visible && label(widget).equals(name)) return widget;
        }
        throw new IllegalStateException("No native control with text " + name + " at " + step);
    }

    private void openPopup(Minecraft mc, ColonyControllerScreen base, DropdownState<?> selection, LayoutWidget<?> pane) {
        require(mc.gui.screen() == base && !selection.isOpened(), "Unexpected Routes foreground");
        backgroundScroll = pane.getYScroll();
        click(mc, base, shown(base, selection.getButton(), viewport(base)));
        require(mc.gui.screen() instanceof ContextMenu && selection.isOpened(), "Native route selector did not open Olympus ContextMenu");
        popup = (ContextMenu) mc.gui.screen();
    }

    private ListWidget list(Minecraft mc) {
        require(mc.gui.screen() == popup && popup.children().size() == 1 && popup.children().getFirst() instanceof ListWidget,
                "Native Routes popup did not stay open with its original list");
        return (ListWidget) popup.children().getFirst();
    }

    private void scrollPopup(Minecraft mc, boolean trackClick) {
        var list = list(mc);
        int x = list.getX() + list.getWidth() - list.getScrollbarPadding() - list.getScrollbarThumbWidth() / 2;
        int firstY = list.getY() + list.getScrollbarPadding();
        int lastY = list.getBottom() - list.getScrollbarPadding();
        require(list.getScroll() == 0 && list.getContentHeight() > list.getHeight()
                && x < popup.width && firstY >= 0 && lastY < popup.height, "Native popup scrollbar is not operable in viewport");
        if (trackClick) click(mc, popup, x, lastY);
        else {
            var start = mouse(x, firstY);
            require(popup.mouseClicked(start, false) && list.isScrolling(), "Native popup did not capture scrollbar press");
            require(popup.mouseDragged(mouse(x + 20, lastY + 1), 20, lastY + 1 - firstY), "Native popup lost captured drag");
            popup.mouseReleased(mouse(x, lastY));
        }
        require(mc.gui.screen() == popup && atBottom(list) && !list.isScrolling(), "Popup did not stay open at native bottom after release");
        if (!trackClick) actions.put("popupDragReachedBottom", true);
    }

    private static boolean atBottom(ListWidget list) {
        return list.getScroll() > 0 && list.getScroll() == list.getContentHeight() - list.getHeight();
    }

    private void scrollDetails(Minecraft mc, Screen screen, LayoutWidget<?> pane) {
        var bounds = box(pane).intersect(viewport(screen));
        int x = bounds.x() + bounds.w() - 4, y = bounds.y() + 8;
        int dragX = pane.getRight() + 8, dragY = y + 64;
        require(screen == mc.gui.screen() && pane.visible && bottom(pane) > 0 && pane.isOverScrollbarY(x, y)
                && dragX < screen.width && dragY < screen.height, "Native details scrollbar is not operable in viewport");
        moveMouse(mc, x, y);
        require(screen.mouseClicked(mouse(x, y), false) && screen.getFocused() == pane && pane.isDragging(),
                "Native details scrollbar did not capture the press");
        require(screen.mouseDragged(mouse(dragX, dragY), dragX - x, dragY - y), "Native details lost its relative drag outside the pane");
        screen.mouseReleased(mouse(dragX, dragY));
        moveMouse(mc, 2, 2);
        require(pane.getYScroll() == bottom(pane) && !pane.isDragging(),
                "Native details drag did not reach bottom/release: " + pane.getYScroll() + " / " + bottom(pane));
        actions.put("detailsDragReachedBottom", true);
    }

    private static int bottom(LayoutWidget<?> pane) { return pane.getContentHeight() - pane.getOverscrollY() - pane.getViewHeight(); }

    private void clickControl(Minecraft mc, Screen screen, LayoutWidget<?> pane, String text) throws ReflectiveOperationException {
        var child = control(pane, text);
        var bounds = shown(screen, child, view(pane));
        require(bounds.h() >= 10 && child instanceof Button, "Native action is clipped out: " + text);
        click(mc, screen, bounds);
    }

    static Box view(LayoutWidget<?> pane) { return new Box(pane.getX(), pane.getY(), pane.getViewWidth(), pane.getViewHeight()); }
    static Box viewport(Screen screen) { return new Box(0, 0, screen.width, screen.height); }
    static Box shown(Screen screen, AbstractWidget widget, Box clip) { return box(widget).intersect(clip).intersect(viewport(screen)); }
    static MouseButtonEvent mouse(int x, int y) { return new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)); }

    static void click(Minecraft mc, Screen screen, Box bounds) {
        require(bounds.w() > 0 && bounds.h() > 0, "Native target is outside the viewport");
        click(mc, screen, bounds.x() + bounds.w() / 2, bounds.y() + bounds.h() / 2);
    }

    private static void click(Minecraft mc, Screen screen, int x, int y) {
        require(x >= 0 && x < screen.width && y >= 0 && y < screen.height && screen == mc.gui.screen(), "Not a visible native target");
        moveMouse(mc, x, y);
        var click = mouse(x, y);
        require(screen.mouseClicked(click, false), "Native click not handled at " + x + "," + y);
        screen.mouseReleased(click);
        moveMouse(mc, 2, 2);
    }
}
