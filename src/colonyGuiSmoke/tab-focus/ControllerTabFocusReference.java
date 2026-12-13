import com.mojang.blaze3d.platform.InputConstants;
import com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen;
import earth.terrarium.olympus.client.components.compound.LayoutWidget;
import earth.terrarium.olympus.client.components.compound.radio.RadioState;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import sun.misc.Unsafe;

import static org.lwjgl.sdl.SDLKeycode.SDLK_LEFT;
import static org.lwjgl.sdl.SDLKeycode.SDLK_RIGHT;
import static org.lwjgl.sdl.SDLKeycode.SDLK_TAB;

/** Feeds real 26.3 keys to the fixed Controller's actual tab widget; no game, renderer or menu. */
public final class ControllerTabFocusReference {
    public static void main(String[] args) throws Exception {
        Class<?> type = ColonyControllerScreen.class;
        var createTabs = type.getDeclaredMethod("createTabs");
        createTabs.setAccessible(true);
        var selectedTab = type.getDeclaredField("selectedTab");
        selectedTab.setAccessible(true);
        var pages = Class.forName(type.getName() + "$Tab").asSubclass(Enum.class).getEnumConstants();
        var unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        var owner = (ColonyControllerScreen) ((Unsafe) unsafe.get(null)).allocateInstance(type);

        for (var page : pages) {
            var state = RadioState.ofEnum(page);
            selectedTab.set(owner, state); // createTabs does not use the unconstructed menu or client.
            var tabs = (LayoutWidget<?>) createTabs.invoke(owner);
            var host = new HeadlessScreen(tabs);
            var keys = new int[][] {{InputConstants.KEY_TAB, SDLK_TAB},
                    {InputConstants.KEY_LEFT, SDLK_LEFT}, {InputConstants.KEY_RIGHT, SDLK_RIGHT},
                    {InputConstants.KEY_RIGHT, SDLK_RIGHT}, {InputConstants.KEY_RIGHT, SDLK_RIGHT},
                    {InputConstants.KEY_RIGHT, SDLK_RIGHT}, {InputConstants.KEY_LEFT, SDLK_LEFT},
                    {InputConstants.KEY_LEFT, SDLK_LEFT}, {InputConstants.KEY_LEFT, SDLK_LEFT}};
            var expected = new int[] {0, 0, 1, 2, 3, 3, 2, 1, 0};
            var observed = new int[keys.length];
            if (tabs.children().size() != 4) throw new AssertionError("Expected the four Controller tab widgets");
            for (int i = 0; i < keys.length; i++) {
                host.keyPressed(new KeyEvent(keys[i][0], keys[i][1], 0));
                observed[i] = host.getFocused() == tabs ? tabs.children().indexOf(tabs.getFocused()) : -1;
                if (observed[i] != expected[i] || state.get() != page) {
                    throw new AssertionError(page + " step " + i + ": focus=" + observed[i] + ", selected=" + state.get());
                }
            }
            System.out.println("CONTROLLER_TAB_FOCUS " + page + " " + java.util.Arrays.toString(observed));
        }
    }

    private static final class HeadlessScreen extends Screen {
        HeadlessScreen(LayoutWidget<?> tabs) {
            super(null, null, Component.empty());
            width = 512;
            height = 384;
            tabs.setPosition((width - 256) / 2 + 16, (height - 300) / 2 + 25);
            addRenderableWidget(tabs);
        }
    }
}
