package local.rb112.colonyverticalfocus;

import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.CPacketCloseWindow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.input.Keyboard;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = ColonyVerticalFocusProbe.ID, name = "RB Controller Vertical Focus Probe", version = "2", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = ColonyVerticalFocusProbe.ID, value = Side.CLIENT)
public final class ColonyVerticalFocusProbe {
    static final String ID = "rbcolonyverticalfocussmoke";
    // Reuse the frozen Mouse 4 runner's JVM lease protocol, but require our own marker and artifact.
    private static final String KEY = "rb.colonyOffhandMouse.", RUN = System.getProperty(KEY + "run", "");
    private static final String SCHEMA = "rb-controller-route-keyboard/v2", WORLD = "rb112-controller-route-keys-r76";
    private static final UUID ROUTE = new UUID(0xC076L, 1);
    private static final boolean ENABLED = Boolean.getBoolean(KEY + "enabled");
    private static final Tap TAP = new Tap();
    private static final StringBuilder TRACE = new StringBuilder();
    private enum Phase { MENU, JOIN, PLACE, OPEN, SELECT, NAVIGATE, REBIND, CLOSE, DONE }
    private static Phase phase = Phase.MENU;
    private static Path profile;
    private static MinecraftServer server;
    private static UUID owner;
    private static BlockPos pos;
    private static Future<BlockPos> placing;
    private static Future<Integer> page;
    private static ChannelPipeline pipeline;
    private static GuiColonyController screen;
    private static RouteKeys keys;
    private static CourierRoute seededRoute;
    private static long seededRevision;
    private static boolean drawn;
    private static int window;
    private static long deadline;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || phase == Phase.DONE || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(phase == Phase.MENU || System.nanoTime() - deadline < 0,
                    "deadline in " + phase + ": observed close=" + TAP.window + " count=" + TAP.count);
            require(TAP.failure == null, TAP.failure);
            switch (phase) {
                case MENU:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    profile = lease(mc);
                    row(SCHEMA, RUN);
                    mc.gameSettings.pauseOnLostFocus = false;
                    mc.gameSettings.renderDistanceChunks = 3;
                    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
                    phase = Phase.JOIN;
                    mc.launchIntegratedServer(WORLD, WORLD,
                            new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT));
                    return;
                case JOIN:
                    if (mc.player == null || mc.world == null || mc.player.ticksExisted < 20 || mc.currentScreen != null) return;
                    server = mc.getIntegratedServer();
                    require(server != null && mc.getConnection() != null && !mc.player.isCreative() && !mc.player.isSpectator(),
                            "expected a real local survival client");
                    NetworkManager network = mc.getConnection().getNetworkManager();
                    require(network.isLocalChannel(), "not the real integrated PLAY connection");
                    pipeline = network.channel().pipeline();
                    require(pipeline.get("packet_handler") == network, "native client packet handler missing");
                    pipeline.addBefore("packet_handler", ID, TAP);
                    row("runtime", "srg", "integrated-local", "survival", "code-keyTyped");
                    owner = mc.player.getUniqueID();
                    placing = server.callFromMainThread(ColonyVerticalFocusProbe::place);
                    phase = Phase.PLACE;
                    return;
                case PLACE:
                    if (!placing.isDone()) return;
                    pos = placing.get();
                    if (mc.world.getBlockState(pos).getBlock() != ColonyContent.CONTROLLER
                            || !(mc.world.getTileEntity(pos) instanceof TileColonyController)) return;
                    require(mc.player.getHeldItemMainhand().isEmpty() && !mc.player.isSneaking(), "not an empty-hand activation");
                    require(mc.playerController.processRightClickBlock(mc.player, mc.world, pos, EnumFacing.WEST,
                            new Vec3d(pos.getX(), pos.getY() + .5, pos.getZ() + .5), EnumHand.MAIN_HAND)
                            == EnumActionResult.SUCCESS, "production controller activation failed");
                    phase = Phase.OPEN;
                    return;
                case OPEN:
                    if (!(mc.currentScreen instanceof GuiColonyController)) return;
                    screen = (GuiColonyController) mc.currentScreen;
                    window = screen.inventorySlots.windowId;
                    require(window > 0 && window <= 100, "not a native window id: " + window);
                    keys = new RouteKeys(screen, ColonyVerticalFocusProbe::row, () -> routeGuard(mc));
                    page = server.callFromMainThread(ColonyVerticalFocusProbe::serverPage);
                    phase = Phase.SELECT;
                    return;
                case SELECT:
                    if (!drawn || !page.isDone() || menu().view().routes.isEmpty()) return;
                    selectRoutes(mc, page.get());
                    drawn = false;
                    page = server.callFromMainThread(ColonyVerticalFocusProbe::serverPage);
                    phase = Phase.NAVIGATE;
                    return;
                case NAVIGATE:
                    if (!drawn || !page.isDone()) return;
                    if (page.get() != ContainerColonyController.ROUTES) {
                        page = server.callFromMainThread(ColonyVerticalFocusProbe::serverPage);
                        return;
                    }
                    routeGuard(mc);
                    row("routes", menu().tab(), page.get(), menu().view().routes.size(), seededRoute.id);
                    keys.exercise();
                    page = server.callFromMainThread(ColonyVerticalFocusProbe::serverPage);
                    phase = Phase.REBIND;
                    return;
                case REBIND:
                    if (!page.isDone()) return;
                    require(page.get() == ContainerColonyController.ROUTES, "navigation changed the server tab");
                    routeGuard(mc);
                    row("stable", menu().tab(), page.get(), menu().view().routes.size(), seededRoute.id, TAP.count);
                    keys.reboundDown(mc.gameSettings.keyBindInventory, () -> clientClosed(mc));
                    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                    page = server.callFromMainThread(ColonyVerticalFocusProbe::serverPage);
                    phase = Phase.CLOSE;
                    return;
                case CLOSE:
                    if (!page.isDone()) return;
                    int serverPage = page.get();
                    if (serverPage != -1 || TAP.count == 0) {
                        page = server.callFromMainThread(ColonyVerticalFocusProbe::serverPage);
                        return;
                    }
                    boolean closed = clientClosed(mc);
                    row("closed", TAP.count, TAP.window, closed, serverPage == -1, mc.gameSettings.keyBindInventory.getKeyCode());
                    require(TAP.count == 1 && TAP.window == window && closed
                            && mc.gameSettings.keyBindInventory.getKeyCode() == Keyboard.KEY_E,
                            "wrong original-window close or binding not restored");
                    finish(mc, true);
                    return;
                default:
                    return;
            }
        } catch (Exception failure) {
            System.err.println("[controller vertical focus] " + phase + ": " + failure);
            failure.printStackTrace(System.err);
            if (profile != null) finish(mc, false);
            else phase = Phase.DONE; // Never close an unowned session.
        }
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (ENABLED && (phase == Phase.SELECT || phase == Phase.NAVIGATE) && event.getGui() == screen) drawn = true;
    }

    private static ContainerColonyController menu() { return (ContainerColonyController) screen.inventorySlots; }

    private static void checkView() {
        require(menu().view().routes.size() == 1, "missing or extra route in the real client snapshot");
        RouteView view = menu().view().routes.get(0);
        require(view.id.equals(ROUTE) && view.resource == CourierRoute.Resource.ITEM && view.enabled && !view.pending
                        && view.priority == 5 && seededRoute.source.equals(view.source) && seededRoute.destination.equals(view.destination),
                "the seeded server route was not synchronized unchanged");
    }

    private static void selectRoutes(Minecraft mc, int serverPage) throws Exception {
        checkView();
        KeyBinding binding = mc.gameSettings.keyBindInventory;
        row("open", window, screen.width, screen.height, keys.focus(), menu().tab(), serverPage, binding.getKeyCode());
        require(screen.width == 427 && screen.height == 240 && mc.gameSettings.guiScale == 2
                && keys.focus() == -1 && menu().tab() == 0 && serverPage == 0 && sameWindow(mc)
                && binding.getKeyModifier() == KeyModifier.NONE && binding.isActiveAndMatches(Keyboard.KEY_E)
                && TAP.count == 0, "expected a drawn short Overview with the default Inventory binding");
        for (int tab = 0; tab < 2; ++tab) {
            keys.press(Keyboard.KEY_TAB);
            row("select", Keyboard.KEY_TAB, keys.focus(), menu().tab());
            require(keys.focus() == tab && menu().tab() == 0 && sameWindow(mc) && TAP.count == 0,
                    "Tab must focus tabs without activating them");
        }
        keys.press(Keyboard.KEY_RETURN);
        row("select", Keyboard.KEY_RETURN, keys.focus(), menu().tab());
        routeGuard(mc);
        require(keys.focus() == ContainerColonyController.ROUTES, "Return did not activate the focused Routes tab");
    }

    private static void routeGuard(Minecraft mc) {
        require(sameWindow(mc) && menu().tab() == ContainerColonyController.ROUTES && TAP.count == 0
                        && screen.width == 427 && screen.height == 240,
                "left the original short Routes screen or sent an early CloseWindow");
        checkView();
    }

    private static boolean sameWindow(Minecraft mc) {
        return mc.currentScreen == screen && mc.player.openContainer == screen.inventorySlots
                && screen.inventorySlots.windowId == window;
    }
    private static boolean clientClosed(Minecraft mc) {
        return mc.currentScreen == null && mc.player.openContainer == mc.player.inventoryContainer;
    }
    private static EntityPlayerMP actor() {
        EntityPlayerMP actor = server.getPlayerList().getPlayerByUUID(owner);
        require(actor != null, "integrated actor missing");
        return actor;
    }
    private static int serverPage() {
        EntityPlayerMP actor = actor();
        require(actor.getServerWorld().getTileEntity(pos) instanceof TileColonyController, "controller tile disappeared");
        TileColonyController tile = (TileColonyController) actor.getServerWorld().getTileEntity(pos);
        require(tile.routeRevision() == seededRevision && tile.routes().size() == 1
                        && seededRoute.equals(tile.routes().get(ROUTE)) && !tile.isPending(ROUTE),
                "navigation unexpectedly edited the real route");
        Container open = actor.openContainer;
        if (open == actor.inventoryContainer) return -1;
        require(open instanceof ContainerColonyController && open.windowId == window && open.canInteractWith(actor),
                "not the matching live controller menu on the server");
        return ((ContainerColonyController) open).tab();
    }
    private static BlockPos place() {
        EntityPlayerMP actor = actor();
        WorldServer world = actor.getServerWorld();
        BlockPos dst = new BlockPos(actor).east(2);
        require(actor.inventory.isEmpty() && world.isAirBlock(dst), "nonfresh flat setup");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        require(world.setBlockState(dst, ColonyContent.CONTROLLER.getDefaultState())
                && world.getTileEntity(dst) instanceof TileColonyController, "real controller not placed");
        Endpoint from = new Endpoint(dst.east(2), EnumFacing.UP), to = new Endpoint(dst.east(4), EnumFacing.UP);
        require(world.setBlockState(from.pos, Blocks.CHEST.getDefaultState())
                && world.setBlockState(to.pos, Blocks.CHEST.getDefaultState()), "fixture chests not placed");
        TileColonyController tile = (TileColonyController) world.getTileEntity(dst);
        seededRoute = new CourierRoute(ROUTE, CourierRoute.Resource.ITEM, from, to,
                true, 5, CourierRoute.Execution.COURIER, CourierRoute.Filter.NONE);
        require(tile.addRoute(seededRoute), "fixture item route not installed on the server");
        seededRevision = tile.routeRevision();
        return dst;
    }

    private static Path lease(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String pinned = System.getProperty(KEY + "game", "");
        require("14.23.5.2859".equals(ForgeVersion.getVersion()) && !FMLLaunchHandler.isDeobfuscatedEnvironment()
                && RUN.matches("[0-9a-f]{32}") && !pinned.isEmpty() && path.equals(Paths.get(pinned).toRealPath())
                && "client".equals(path.getFileName().toString()) && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-controller-vertical-focus")), StandardCharsets.US_ASCII))
                && !Files.exists(path.resolve("saves").resolve(WORLD)), "not a fresh owned stock SRG client");
        return path;
    }
    private static void finish(Minecraft mc, boolean ok) {
        phase = Phase.DONE;
        try {
            if (pipeline != null && pipeline.get(ID) != null) pipeline.remove(ID);
            Files.write(profile.resolve("controller-vertical-focus-actions.tsv"), TRACE.toString().getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
            String verdict = (ok ? "COMPLETE" : "FAIL") + "\t" + RUN + "\n";
            Files.write(profile.resolve("controller-vertical-focus-result.txt"), verdict.getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            failure.printStackTrace(System.err);
        } finally { mc.shutdown(); }
    }
    private static void row(Object... values) {
        StringJoiner row = new StringJoiner("\t");
        for (Object value : values) row.add(value.toString());
        TRACE.append(row).append('\n');
    }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }

    // Observe the real outbound packet without replacing, modifying or synthesizing packets.
    private static final class Tap extends ChannelOutboundHandlerAdapter {
        volatile int count, window;
        volatile String failure;
        @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (msg instanceof CPacketCloseWindow) {
                PacketBuffer bytes = new PacketBuffer(Unpooled.buffer(1));
                try {
                    ((Packet<?>) msg).writePacketData(bytes);
                    if (bytes.readableBytes() != 1) throw new IllegalStateException("bad native close payload size");
                    window = bytes.readUnsignedByte();
                    ++count;
                } catch (Exception error) { failure = "could not observe native CloseWindow: " + error; }
                finally { bytes.release(); }
            }
            super.write(ctx, msg, promise);
        }
    }
}
