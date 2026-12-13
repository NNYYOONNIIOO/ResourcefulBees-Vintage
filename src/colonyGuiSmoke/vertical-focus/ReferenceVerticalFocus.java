import com.mojang.blaze3d.platform.InputConstants;
import com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyCourierSnapshot;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyRouteSnapshot;
import com.teamresourceful.resourcefulbees.common.logistics.CourierResourceType;
import com.teamresourceful.resourcefulbees.common.logistics.CourierRouteExecutionMode;
import com.teamresourceful.resourcefulbees.common.menus.ColonyControllerMenu;
import earth.terrarium.olympus.client.components.compound.LayoutWidget;
import earth.terrarium.olympus.client.components.compound.radio.RadioState;
import net.minecraft.client.InputType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import sun.misc.Unsafe;

import java.util.List;
import java.util.UUID;

import static org.lwjgl.sdl.SDLKeycode.SDLK_DOWN;
import static org.lwjgl.sdl.SDLKeycode.SDLK_TAB;
import static org.lwjgl.sdl.SDLKeycode.SDLK_UP;

/** Runs the pinned Screen/Controller key path. Only shell client/menus and font/close endpoints are inert. */
public final class ReferenceVerticalFocus {
    static void set(Class<?> owner, Object obj, String name, Object value) throws Exception {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(obj, value);
    }

    public static void main(String[] args) throws Exception {
        var uf = Unsafe.class.getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        var unsafe = (Unsafe) uf.get(null);
        var client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        set(Minecraft.class, null, "instance", client);
        set(Minecraft.class, client, "font", new Font(null) {
            @Override public int width(FormattedText text) { return text.getString().length() * 6; }
        });
        set(Minecraft.class, client, "lastInputType", InputType.MOUSE);
        var options = (Options) unsafe.allocateInstance(Options.class);
        set(Minecraft.class, client, "options", options);
        var inventoryKey = new KeyMapping("fixture.inventory", InputConstants.KEY_E, KeyMapping.Category.INVENTORY);
        set(Options.class, options, "keyInventory", inventoryKey);
        set(Options.class, options, "keyDrop", new KeyMapping("fixture.drop", InputConstants.KEY_Q, KeyMapping.Category.INVENTORY));
        var inv = (Inventory) unsafe.allocateInstance(Inventory.class);
        var pages = Class.forName(ColonyControllerScreen.class.getName() + "$Tab").asSubclass(Enum.class).getEnumConstants();
        if (args.length == 1 && args[0].equals("--route-boundaries")) {
            routeBoundaries(unsafe, client, inv, inventoryKey, pages[1]);
            return;
        }
        if (args.length == 1 && args[0].equals("--courier-arrows")) {
            courierArrows(unsafe, client, inv, inventoryKey, pages[2]);
            return;
        }
        var activeTab = ColonyControllerMenu.class.getDeclaredField("activeTab");
        activeTab.setAccessible(true);
        for (int[] size : new int[][]{{512, 384}, {427, 240}}) {
            for (int page : new int[]{0, 1, 2, 3}) {
                var menu = (ColonyControllerMenu) unsafe.allocateInstance(ColonyControllerMenu.class);
                set(ColonyControllerMenu.class, menu, "controllerData", new SimpleContainerData(6));
                menu.setRouteSnapshots(List.of());
                set(ColonyControllerMenu.class, menu, "courierSnapshots", List.of());
                menu.setActiveTab(page);
                set(AbstractContainerMenu.class, menu, "carried", ItemStack.EMPTY);
                var screen = new Screen(menu, inv);
                var selectedTab = RadioState.ofEnum(pages[page]);
                set(ColonyControllerScreen.class, screen, "selectedTab", selectedTab);
                screen.width = size[0];
                screen.height = size[1];
                screen.init();
                if (screen.children().size() != 6) throw new AssertionError("full controller failed to initialize");
                var tabs = (LayoutWidget<?>) screen.children().getFirst();
                if (tabs.children().size() != 4) throw new AssertionError("missing tabs");
                // Start from the selected top tab, not a direct write of the focus field.
                client.setLastInputType(InputType.KEYBOARD_TAB);
                for (int i = 0; i <= page; i++) screen.keyPressed(new KeyEvent(InputConstants.KEY_TAB, SDLK_TAB, 0));
                assertFocus(screen, tabs, page, "Tab setup");
                int expectedCloses = 0;
                for (boolean rebound : new boolean[]{false, true}) {
                    for (boolean up : new boolean[]{true, false}) {
                        int code = up ? InputConstants.KEY_UP : InputConstants.KEY_DOWN;
                        inventoryKey.setKey(InputConstants.Type.KEYBOARD.getOrCreate(rebound ? code : InputConstants.KEY_E));
                        var input = new KeyEvent(code, up ? SDLK_UP : SDLK_DOWN, 0);
                        client.setLastInputType(InputType.KEYBOARD_ARROW);
                        var handled = screen.keyPressed(input);
                        assertFocus(screen, tabs, page, rebound ? "rebound arrow" : "ordinary arrow");
                        if (rebound) ++expectedCloses;
                        if (handled != rebound || screen.closes != expectedCloses) {
                            throw new AssertionError("wrong arrow dispatch: " + handled + " closes=" + screen.closes);
                        }
                        if (selectedTab.get() != pages[page] || activeTab.getInt(menu) != page) {
                            throw new AssertionError("arrow changed selected page");
                        }
                    }
                }
                System.out.printf("REFERENCE %dx%d page=%s focus=retained up+down next=inventory-close%n", size[0], size[1], pages[page]);
            }
        }
    }

    private static void routeBoundaries(Unsafe unsafe, Minecraft client, Inventory inv, KeyMapping inventoryKey,
                                        Enum<?> routesPage) throws Exception {
        var id = new UUID(0, 1);
        for (int[] size : new int[][]{{512, 384}, {427, 240}}) {
            for (int start = 0; start <= 4; start++) {
                boolean top = start < 4;
                var menu = (ColonyControllerMenu) unsafe.allocateInstance(ColonyControllerMenu.class);
                set(ColonyControllerMenu.class, menu, "controllerData", new SimpleContainerData(6));
                menu.setRouteSnapshots(List.of(new ColonyRouteSnapshot(id, CourierResourceType.ITEM,
                        new BlockPos(1, 4, 0), new BlockPos(2, 4, 0), true, 5, CourierRouteExecutionMode.COURIER)));
                set(ColonyControllerMenu.class, menu, "courierSnapshots", List.of());
                menu.setActiveTab(routesPage.ordinal());
                set(AbstractContainerMenu.class, menu, "carried", ItemStack.EMPTY);
                var screen = new Screen(menu, inv);
                var selectedTab = RadioState.ofEnum(routesPage);
                set(ColonyControllerScreen.class, screen, "selectedTab", selectedTab);
                screen.width = size[0];
                screen.height = size[1];
                screen.init();
                var tabs = (LayoutWidget<?>) screen.children().getFirst();
                var details = (LayoutWidget<?>) screen.children().get(3);
                var group = top ? tabs : details;
                var target = top ? tabs.children().get(start) : details.children().getLast();
                client.setLastInputType(InputType.KEYBOARD_TAB);
                // Four header controls, then the route selector and six detail buttons.
                for (int i = 0; i < (top ? start + 1 : 11); i++) {
                    screen.keyPressed(new KeyEvent(InputConstants.KEY_TAB, SDLK_TAB, 0));
                }
                if (screen.getFocused() != group || group.getFocused() != target) {
                    throw new AssertionError("Tab setup did not reach the expected route boundary");
                }
                int code = top ? InputConstants.KEY_UP : InputConstants.KEY_DOWN;
                var arrow = new KeyEvent(code, top ? SDLK_UP : SDLK_DOWN, 0);
                client.setLastInputType(InputType.KEYBOARD_ARROW);
                inventoryKey.setKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_E));
                if (screen.keyPressed(arrow) || screen.closes != 0 || screen.getFocused() != group || group.getFocused() != target) {
                    throw new AssertionError("Ordinary arrow changed the route boundary focus");
                }
                inventoryKey.setKey(InputConstants.Type.KEYBOARD.getOrCreate(code));
                if (!screen.keyPressed(arrow) || screen.closes != 1 || screen.getFocused() != group || group.getFocused() != target
                        || selectedTab.get() != routesPage) {
                    throw new AssertionError("Rebound arrow did not reach the native inventory close binding");
                }
                System.out.printf("ROUTE_BOUNDARY_REFERENCE %dx%d edge=%s focus=retained next=inventory-close%n",
                        size[0], size[1], top ? "tab-" + start : "bottom");
            }
        }
    }

    private static void courierArrows(Unsafe unsafe, Minecraft client, Inventory inv, KeyMapping inventoryKey,
                                     Enum<?> page) throws Exception {
        var activeTab = ColonyControllerMenu.class.getDeclaredField("activeTab");
        activeTab.setAccessible(true);
        for (int[] size : new int[][]{{512, 384}, {427, 240}}) for (boolean manual : new boolean[]{false, true}) {
            var courier = new ColonyCourierSnapshot(new UUID(0, 1), "Courier Bee", ColonyCourierSnapshot.Location.ACTIVE,
                    null, "IDLE", "", 0, manual, null);
            var menu = (ColonyControllerMenu) unsafe.allocateInstance(ColonyControllerMenu.class);
            set(ColonyControllerMenu.class, menu, "controllerData", new SimpleContainerData(6));
            menu.setRouteSnapshots(List.of());
            set(ColonyControllerMenu.class, menu, "courierSnapshots", List.of(courier));
            menu.setActiveTab(page.ordinal());
            set(AbstractContainerMenu.class, menu, "carried", ItemStack.EMPTY);
            var screen = new Screen(menu, inv);
            var selectedTab = RadioState.ofEnum(page);
            set(ColonyControllerScreen.class, screen, "selectedTab", selectedTab);
            screen.width = size[0];
            screen.height = size[1];
            screen.init();

            // Index 0–3 are tabs, 4 is the courier selector, 5 the mode button, 6 the manual preference.
            var tabs = (LayoutWidget<?>) screen.children().getFirst();
            var selector = (LayoutWidget<?>) screen.children().get(4);
            var details = (LayoutWidget<?>) screen.children().get(5);
            var groups = List.of(tabs, tabs, tabs, tabs, selector, details, details);
            var controls = List.of(tabs.children().get(0), tabs.children().get(1), tabs.children().get(2),
                    tabs.children().get(3), selector.children().getLast(), details.children().get(6), details.children().getLast());
            int[][] targets = {{0, 4}, {1, 4}, {2, 4}, {3, 4}, {0, 5}, {4, manual ? 6 : 5}, {5, 6}};
            int checked = 0;
            for (int start = 0; start < (manual ? 7 : 6); ++start) {
                for (int direction = 0; direction < 2; ++direction) for (boolean rebound : new boolean[]{false, true}) {
                    int key = direction == 0 ? InputConstants.KEY_UP : InputConstants.KEY_DOWN;
                    inventoryKey.setKey(InputConstants.Type.KEYBOARD.getOrCreate(rebound ? key : InputConstants.KEY_E));
                    screen.closes = 0;
                    screen.clearFocus();
                    client.setLastInputType(InputType.KEYBOARD_TAB);
                    for (int i = 0; i <= start; ++i) screen.keyPressed(new KeyEvent(InputConstants.KEY_TAB, SDLK_TAB, 0));
                    if (screen.getFocused() != groups.get(start) || groups.get(start).getFocused() != controls.get(start)) {
                        throw new AssertionError("Tab setup did not reach courier control " + start);
                    }
                    client.setLastInputType(InputType.KEYBOARD_ARROW);
                    boolean handled = screen.keyPressed(new KeyEvent(key, direction == 0 ? SDLK_UP : SDLK_DOWN, 0));
                    int target = targets[start][direction];
                    if (screen.getFocused() != groups.get(target) || groups.get(target).getFocused() != controls.get(target)
                            || handled != rebound || screen.closes != (rebound ? 1 : 0)
                            || selectedTab.get() != page || activeTab.getInt(menu) != page.ordinal()) {
                        throw new AssertionError("Native courier dispatch changed: start=" + start + " target=" + target
                                + " rebound=" + rebound + " handled=" + handled + " closes=" + screen.closes);
                    }
                    ++checked;
                }
            }
            System.out.printf("COURIER_ARROW_REFERENCE %dx%d manual=%b cases=%d%n", size[0], size[1], manual, checked);
        }
    }

    static void assertFocus(Screen screen, LayoutWidget<?> tabs, int i, String where) {
        int actual = screen.getFocused() == tabs ? tabs.children().indexOf(tabs.getFocused()) : -1;
        if (actual != i) throw new AssertionError(where + " expected " + i + " but got " + actual);
    }

    static final class Screen extends ColonyControllerScreen {
        int closes;
        Screen(ColonyControllerMenu menu, Inventory inventory) { super(menu, inventory, Component.empty()); }
        @Override public void onClose() { ++closes; }
        @Override public void init() { super.init(); }
    }
}
