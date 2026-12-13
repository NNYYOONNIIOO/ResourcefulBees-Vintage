package local.rb112.colonyroutescroll;

import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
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
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = ColonyRouteScrollProbe.ID, name = "RB Controller Route Scroll Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = ColonyRouteScrollProbe.ID, value = Side.CLIENT)
public final class ColonyRouteScrollProbe {
    static final String ID = "rbcolonyroutescrollsmoke";
    private static final String KEY = "rb.colonyOffhandMouse.", RUN = System.getProperty(KEY + "run", "");
    private static final String SCHEMA = "rb-controller-route-scroll/v1", WORLD = "rb112-controller-route-scroll";
    private static final boolean ENABLED = Boolean.getBoolean(KEY + "enabled");
    private static final StringBuilder TRACE = new StringBuilder();
    private enum Phase { MENU, JOIN, PLACE, OPEN, SYNC, BEFORE, PICK, AFTER, DONE }
    private static Phase phase = Phase.MENU;
    private static Path profile;
    private static MinecraftServer server;
    private static UUID owner;
    private static BlockPos origin;
    private static Future<BlockPos> placing;
    private static Future<Integer> serverTab;
    private static GuiContainer screen;
    private static Method press, release, wheel;
    private static int window, draws, priorDraw;
    private static long deadline;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || phase == Phase.DONE || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            need(phase == Phase.MENU || System.nanoTime() - deadline < 0, "timed out in " + phase);
            switch (phase) {
                case MENU:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    profile = lease(mc);
                    row(SCHEMA, RUN);
                    press = entry("func_73864_a", int.class, int.class, int.class);
                    release = entry("func_146286_b", int.class, int.class, int.class);
                    wheel = entry("scrollAt", int.class, int.class, int.class);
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
                    need(server != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel()
                            && !mc.player.isCreative() && !mc.player.isSpectator(), "not an integrated survival client");
                    row("runtime", "srg", "integrated-local", "survival");
                    owner = mc.player.getUniqueID();
                    placing = server.callFromMainThread(ColonyRouteScrollProbe::place);
                    phase = Phase.PLACE;
                    return;
                case PLACE:
                    if (!placing.isDone()) return;
                    origin = placing.get();
                    if (mc.world.getBlockState(origin).getBlock() != ColonyContent.CONTROLLER
                            || !(mc.world.getTileEntity(origin) instanceof TileColonyController)) return;
                    need(mc.player.getHeldItemMainhand().isEmpty() && !mc.player.isSneaking(), "not an empty-hand activation");
                    need(mc.playerController.processRightClickBlock(mc.player, mc.world, origin, EnumFacing.WEST,
                            new Vec3d(origin.getX(), origin.getY() + .5, origin.getZ() + .5), EnumHand.MAIN_HAND)
                            == EnumActionResult.SUCCESS, "controller activation failed");
                    phase = Phase.OPEN;
                    return;
                case OPEN:
                    if (!(mc.currentScreen instanceof GuiColonyController)) return;
                    if (screen == null) {
                        screen = (GuiContainer) mc.currentScreen;
                        window = screen.inventorySlots.windowId;
                    }
                    if (draws == 0 || menu(mc).view().routes.size() != 7) return;
                    need(window > 0 && window <= 100 && screen.width == 512 && screen.height == 384
                            && menu(mc).tab() == ContainerColonyController.OVERVIEW, "unexpected native opening window");
                    click(99, 35); // Native Routes tab, not a forced menu page or snapshot.
                    serverTab = server.callFromMainThread(ColonyRouteScrollProbe::checkServerMenu);
                    phase = Phase.SYNC;
                    return;
                case SYNC:
                    if (!serverTab.isDone()) return;
                    int tab = serverTab.get();
                    if (tab != ContainerColonyController.ROUTES) {
                        serverTab = server.callFromMainThread(ColonyRouteScrollProbe::checkServerMenu);
                        return;
                    }
                    List<RouteView> routes = menu(mc).view().routes;
                    need(routes.size() == 7 && menu(mc).tab() == tab && get(screen, "openPicker") == null
                            && number(get(screen, "routes"), "scroll") == 0, "native Routes window/snapshot not ready");
                    for (int i = 1; i <= 7; i++) {
                        RouteView view = routes.get(i - 1);
                        need(view.id.equals(id(i)) && view.source.pos.equals(source(origin, i))
                                && view.destination.pos.equals(source(origin, i).south(2)) && view.enabled == (i != 7)
                                && view.resource == CourierRoute.Resource.ITEM && view.priority == priority(i),
                                "incorrect wire route " + i + ": " + view.id);
                    }
                    row("open", window, screen.width, screen.height, routes.size(), menu(mc).tab(), tab,
                            origin.getX(), origin.getY(), origin.getZ());
                    scrollBottom(get(screen, "routes"));
                    afterDraw(Phase.BEFORE);
                    return;
                case BEFORE:
                    if (draws == priorDraw) return;
                    need(menu(mc).tab() == ContainerColonyController.ROUTES && get(screen, "openPicker") == null,
                            "expected the same unobscured Routes window before opening the picker");
                    summary("before", 1, 29, "000111");
                    clickRow(get(screen, "main"), 1);
                    need(get(screen, "openPicker") != null, "native route selector did not open");
                    scrollBottom(get(screen, "options"));
                    afterDraw(Phase.PICK);
                    return;
                case PICK:
                    if (draws == priorDraw) return;
                    need(menu(mc).tab() == ContainerColonyController.ROUTES && get(screen, "openPicker") != null,
                            "route picker did not remain open");
                    Object options = get(screen, "options");
                    List<?> choices = rows(options);
                    need(choices.size() == 7, "wrong route option count");
                    int offset = number(options, "scroll"), underlying = number(get(screen, "routes"), "scroll");
                    Object last = get(choices.get(6), "label");
                    row("popup", window, choices.size(), offset, underlying, last);
                    need(offset == 44 && underlying == 29 && "Route 7 - ITEM [Disabled]".equals(last), "wrong popup bottom");
                    clickRow(options, 6);
                    afterDraw(Phase.AFTER);
                    return;
                case AFTER:
                    if (draws == priorDraw) return;
                    need(menu(mc).tab() == ContainerColonyController.ROUTES && get(screen, "openPicker") == null,
                            "choosing a route closed or replaced the wrong window");
                    summary("after", 7, 0, "111111");
                    finish(mc, true);
                    return;
                default:
                    return;
            }
        } catch (Exception failure) {
            System.err.println("[controller route scroll] " + phase + ": " + failure);
            failure.printStackTrace(System.err);
            if (profile != null) finish(mc, false);
            else phase = Phase.DONE;
        }
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (ENABLED && phase != Phase.DONE && event.getGui() == screen) draws++;
    }

    private static void afterDraw(Phase next) { priorDraw = draws; phase = next; }

    private static void summary(String phaseName, int route, int limit, String expectedMask) throws Exception {
        Object panel = get(screen, "routes");
        int top = number(panel, "y"), bottom = top + number(panel, "height"), scroll = number(panel, "scroll");
        need(screen.getGuiTop() + top >= 0 && screen.getGuiTop() + bottom <= screen.height, "clipped screen viewport");
        Object selection = get(screen, "selectedRoute");
        List<?> rows = rows(panel);
        need(rows.size() > 6, "missing actual route detail rows");
        StringBuilder mask = new StringBuilder();
        Object[] evidence = new Object[11];
        evidence[0] = phaseName;
        evidence[1] = window;
        evidence[2] = selection;
        evidence[3] = scroll;
        BlockPos from = source(origin, route);
        String[] expected = {"Selected route", route == 7 ? "Status: Disabled" : "Status: Enabled", "Resource: ITEM",
                "Priority: " + priority(route), "Source: " + coords(from), "Destination: " + coords(from.south(2))};
        boolean valid = true;
        for (int i = 0; i < expected.length; i++) {
            Object line = rows.get(i);
            int y = rowY(panel, line);
            mask.append(y >= top && y + number(line, "height") <= bottom ? '1' : '0');
            evidence[i + 5] = get(line, "label");
            valid &= expected[i].equals(evidence[i + 5]);
        }
        evidence[4] = mask;
        row(evidence); // Keep observed rows/offset in the raw trace even for a red control.
        need(id(route).equals(selection) && scroll == limit && mask.toString().equals(expectedMask) && valid,
                "unexpected summary for route " + route + ": selected=" + selection + " scroll=" + scroll + " mask=" + mask);
    }

    private static BlockPos place() {
        EntityPlayerMP actor = actor();
        WorldServer world = actor.getServerWorld();
        BlockPos pos = new BlockPos(actor).east(2);
        need(actor.inventory.isEmpty() && world.isAirBlock(pos), "nonfresh flat setup");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        need(world.setBlockState(pos, ColonyContent.CONTROLLER.getDefaultState())
                && world.getTileEntity(pos) instanceof TileColonyController, "real controller not placed");
        TileColonyController tile = (TileColonyController) world.getTileEntity(pos);
        tile.upgrades().insertItem(TileColonyController.ROUTES_SLOT,
                new ItemStack(ColonyContent.upgrade(TileColonyController.ROUTES_SLOT), 2), false);
        for (int i = 1; i <= 7; i++) {
            BlockPos from = source(pos, i), to = from.south(2);
            need(world.setBlockState(from, Blocks.CHEST.getDefaultState()) && world.setBlockState(to, Blocks.CHEST.getDefaultState()),
                    "could not place real endpoints for route " + i);
            need(tile.addRoute(new CourierRoute(id(i), CourierRoute.Resource.ITEM, new Endpoint(from, EnumFacing.UP),
                    new Endpoint(to, EnumFacing.UP), i != 7, priority(i), CourierRoute.Execution.COURIER, CourierRoute.Filter.NONE)),
                    "server did not accept route " + i);
        }
        return pos;
    }

    private static int checkServerMenu() {
        EntityPlayerMP actor = actor();
        Container open = actor.openContainer;
        need(open instanceof ContainerColonyController && open.windowId == window && open.canInteractWith(actor)
                && !actor.isCreative() && !actor.isSpectator(), "not the corresponding server survival window");
        return ((ContainerColonyController) open).tab();
    }

    private static EntityPlayerMP actor() {
        EntityPlayerMP actor = server.getPlayerList().getPlayerByUUID(owner);
        need(actor != null, "integrated server player missing");
        return actor;
    }

    private static ContainerColonyController menu(Minecraft mc) {
        need(mc.currentScreen == screen && mc.player != null && mc.player.openContainer == screen.inventorySlots
                && screen.inventorySlots instanceof ContainerColonyController && screen.inventorySlots.windowId == window,
                "lost the original native controller window");
        return (ContainerColonyController) screen.inventorySlots;
    }

    private static Path lease(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String pinned = System.getProperty(KEY + "game", "");
        need("14.23.5.2859".equals(ForgeVersion.getVersion()) && !FMLLaunchHandler.isDeobfuscatedEnvironment()
                && RUN.matches("[0-9a-f]{32}") && !pinned.isEmpty() && path.equals(Paths.get(pinned).toRealPath())
                && "client".equals(path.getFileName().toString()) && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-controller-route-scroll")), StandardCharsets.US_ASCII))
                && !Files.exists(path.resolve("saves").resolve(WORLD)), "not a fresh owned stock SRG client");
        return path;
    }

    private static void scrollBottom(Object panel) throws Exception {
        int x = screen.getGuiLeft() + number(panel, "x") + 12, y = screen.getGuiTop() + number(panel, "y") + 6;
        for (int i = 0; i < 12; i++) need((Boolean) wheel.invoke(screen, x, y, -120), "native panel did not consume wheel");
    }

    private static void clickRow(Object panel, int index) throws Exception {
        Object row = rows(panel).get(index);
        int y = rowY(panel, row) + number(row, "height") / 2, top = number(panel, "y");
        need(y >= top && y < top + number(panel, "height"), "target row not in the visible list");
        click(number(panel, "x") + 12, y);
    }

    private static void click(int x, int y) throws Exception {
        x += screen.getGuiLeft();
        y += screen.getGuiTop();
        press.invoke(screen, x, y, 0);
        release.invoke(screen, x, y, 0);
    }

    private static Method entry(String name, Class<?>... args) throws Exception {
        Method method = GuiColonyController.class.getDeclaredMethod(name, args);
        method.setAccessible(true);
        return method;
    }

    private static Object get(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
    private static int number(Object owner, String name) throws Exception { return (int) get(owner, name); }
    private static List<?> rows(Object panel) throws Exception { return (List<?>) get(panel, "rows"); }
    private static int rowY(Object panel, Object row) throws Exception {
        Method position = panel.getClass().getDeclaredMethod("rowY", row.getClass());
        position.setAccessible(true);
        return (int) position.invoke(panel, row);
    }

    private static UUID id(int route) { return new UUID(0xc0, route); }
    private static int priority(int route) { return route == 7 ? 72 : 5; }
    private static BlockPos source(BlockPos pos, int route) { return pos.add(2 * (route - 4), 0, 2); }
    private static String coords(BlockPos pos) { return pos.getX() + ", " + pos.getY() + ", " + pos.getZ(); }

    private static void finish(Minecraft mc, boolean ok) {
        phase = Phase.DONE;
        try {
            Files.write(profile.resolve("controller-route-scroll-actions.tsv"), TRACE.toString().getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
            Files.write(profile.resolve("controller-route-scroll-result.txt"), ((ok ? "COMPLETE" : "FAIL") + "\t" + RUN + "\n")
                    .getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            failure.printStackTrace(System.err);
        } finally { mc.shutdown(); }
    }

    private static void row(Object... values) {
        StringJoiner line = new StringJoiner("\t");
        for (Object value : values) line.add(String.valueOf(value));
        TRACE.append(line).append('\n');
    }

    private static void need(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
