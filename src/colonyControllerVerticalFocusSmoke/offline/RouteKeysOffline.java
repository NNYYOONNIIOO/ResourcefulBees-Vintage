package local.rb112.colonyverticalfocus;

import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.View;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.client.settings.KeyConflictContext;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import java.lang.reflect.Constructor;
import java.util.Collections;
import java.util.StringJoiner;
import java.util.UUID;

import static local.rb112.colonyverticalfocus.RouteKeys.field;
import static local.rb112.colonyverticalfocus.RouteKeys.require;

/** No game client boot. Real SRG GUI/menu/keys; only supplies an inert Minecraft shell and one view. */
public final class RouteKeysOffline {
    public static void main(String[] args) throws Exception {
        Bootstrap.func_151354_b();
        Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
        Minecraft mc = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        field(Minecraft.class, "field_71432_P").set(null, mc);
        field(Minecraft.class, "field_147127_av").set(mc, unsafe.allocateInstance(SilentSound.class));
        field(I18n.class, "field_135054_a").set(null, new Locale());
        // Tab asks LWJGL for modifiers. Supply its empty in-memory state; do not create a display/device.
        field(Keyboard.class, "created").setBoolean(null, true);
        Player player = (Player) unsafe.allocateInstance(Player.class);
        player.field_71071_by = new InventoryPlayer(player);
        WorldClient world = (WorldClient) unsafe.allocateInstance(WorldClient.class);
        field(World.class, "field_72995_K").setBoolean(world, true);
        player.field_70170_p = world;
        mc.field_71439_g = player;
        mc.field_71474_y = (GameSettings) unsafe.allocateInstance(GameSettings.class);
        KeyBinding close = new KeyBinding("fixture.inventory", KeyConflictContext.GUI, Keyboard.KEY_E, "fixture");
        mc.field_71474_y.field_151445_Q = close;

        ContainerColonyController menu = new ContainerColonyController(player.field_71071_by, new TileColonyController());
        menu.selectTab(ContainerColonyController.ROUTES);
        Constructor<RouteView> ctor = RouteView.class.getDeclaredConstructor(UUID.class, Resource.class,
                Endpoint.class, Endpoint.class, boolean.class, boolean.class, boolean.class, boolean.class, int.class);
        ctor.setAccessible(true);
        RouteView route = ctor.newInstance(new UUID(0xC076L, 1), Resource.ITEM,
                new Endpoint(new BlockPos(1, 4, 0), EnumFacing.UP), new Endpoint(new BlockPos(2, 4, 0), EnumFacing.UP),
                true, false, true, false, 5);
        menu.receiveView(new View(16, 2, 2, 0, 0, Collections.singletonList(route), Collections.emptyList()));
        GuiColonyController gui = new GuiColonyController(menu);
        gui.field_146297_k = mc;
        gui.field_146294_l = 427;
        gui.field_146295_m = 240;
        mc.field_71462_r = gui;
        player.field_71070_bA = menu;
        gui.func_73866_w_();
        RouteKeys keys = new RouteKeys(gui, RouteKeysOffline::row, () -> require(mc.field_71462_r == gui
                && player.field_71070_bA == menu && menu.tab() == ContainerColonyController.ROUTES
                && menu.view().routes.get(0) == route && player.closes == 0, "offline screen identity/page changed"));
        keys.press(Keyboard.KEY_TAB);
        keys.press(Keyboard.KEY_TAB);
        System.out.println("OFFLINE_PANEL_TRACE");
        keys.exercise();
        keys.reboundDown(close, () -> player.closes == 1);
        require(player.closes == 1 && close.isActiveAndMatches(Keyboard.KEY_E), "wrong intercepted close or binding not restored");
        System.out.println("R76_ROUTE_KEYS_OFFLINE_OK");
    }

    private static void row(Object... values) {
        StringJoiner line = new StringJoiner("\t");
        for (Object value : values) line.add(value.toString());
        System.out.println(line);
    }

    private static final class Player extends EntityPlayerSP {
        int closes;
        private Player() { super(null, null, null, null, null); }
        @Override public boolean func_175149_v() { return false; }
        @Override public void func_71053_j() { ++closes; }
    }

    private static final class SilentSound extends SoundHandler {
        private SilentSound() { super(null, null); }
        @Override public void func_147682_a(ISound sound) { }
    }
}
