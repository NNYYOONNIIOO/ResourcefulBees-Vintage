package local.rb112.r90focus;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.client.GuiBeepedia;
import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import local.rb112.r72.R72BeepediaLane;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.CPacketCloseWindow;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** One private, stock integrated world. UI dispatch and observations are in FocusJourney. */
@Mod(modid = R90FocusProbe.ID, name = "RB R90 Native Focus Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = R90FocusProbe.ID, value = Side.CLIENT)
public final class R90FocusProbe {
    static final String ID = "rbr90focussmoke", WORLD = "rb112-r90-focus";
    static final ResourceLocation BEE = new ResourceLocation("resourcefulbees:wither_bee");
    private static final long SEED = 90112289L;
    private static final String PREFIX = "rb.r90Focus.", RUN = System.getProperty(PREFIX + "run", "");
    private static final boolean ENABLED = Boolean.getBoolean(PREFIX + "enabled");
    private static final String R90 = "8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b";
    private static final String FFD = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    private static final Gson GSON = new Gson();
    private enum Phase { TITLE, JOIN, BOOK_ITEM, BOOK_SCREEN, BOOK_KEYS, PLACE, COLONY_SCREEN, COLONY_KEYS, STOP, DONE }
    private static Phase phase = Phase.TITLE;
    private static Path evidence;
    private static final JsonObject TRACE = new JsonObject();
    private static IntegratedServer server;
    private static World clientWorld;
    private static NetworkManager connection;
    private static UUID owner;
    private static Future<Long> discovery;
    private static Future<Fixture> placement;
    private static Fixture fixture;
    private static long deadline;
    private static int clientTick;
    private static Throwable failure;
    private static volatile boolean closing;
    private static volatile int saves;
    private static FocusJourney journey;
    private static final CloseTap CLOSE = new CloseTap();

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        ++clientTick;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            need(phase == Phase.TITLE || System.nanoTime() - deadline < 0, "deadline in " + phase);
            if (failure != null && phase != Phase.STOP) throw new IllegalStateException("draw failed", failure);
            switch (phase) {
                case TITLE:
                    if (mc.currentScreen instanceof GuiMainMenu) start(mc);
                    break;
                case JOIN:
                    if (mc.world == null || mc.player == null || mc.currentScreen != null || mc.getConnection() == null) break;
                    clientWorld = mc.world;
                    owner = mc.player.getUniqueID();
                    server = mc.getIntegratedServer();
                    connection = mc.getConnection().getNetworkManager();
                    need(server != null && connection.isLocalChannel() && connection.isChannelOpen()
                            && mc.player.dimension == 0 && !mc.player.isCreative() && !mc.player.isSpectator(),
                            "not an integrated survival login");
                    need(connection.channel().pipeline().get("packet_handler") == connection, "unexpected PLAY pipeline");
                    connection.channel().pipeline().addBefore("packet_handler", ID, CLOSE);
                    TRACE.addProperty("owner", owner.toString());
                    TRACE.addProperty("transport", "integrated-local");
                    discovery = server.callFromMainThread(R90FocusProbe::discover);
                    phase = Phase.BOOK_ITEM;
                    break;
                case BOOK_ITEM:
                    sameSession(mc);
                    if (!discovery.isDone() || mc.player.getHeldItemMainhand().isEmpty()) break;
                    long seen = discovery.get();
                    ItemStack held = mc.player.getHeldItemMainhand();
                    need(BeepediaContent.SURVIVAL.equals(held.getItem().getRegistryName()), "not the synced survival book");
                    if (BeepediaDiscovery.get(mc.player).when(BEE).orElse(0L) != seen) break;
                    TRACE.addProperty("discovery", seen);
                    need(mc.playerController.processRightClick(mc.player, mc.world, EnumHand.MAIN_HAND)
                            == EnumActionResult.SUCCESS, "survival book right-click failed");
                    phase = Phase.BOOK_SCREEN;
                    break;
                case BOOK_SCREEN:
                    sameSession(mc);
                    if (!(mc.currentScreen instanceof GuiBeepedia)) break;
                    journey = new FocusJourney(mc, TRACE);
                    journey.book(mc.currentScreen);
                    phase = Phase.BOOK_KEYS;
                    break;
                case BOOK_KEYS:
                    sameSession(mc);
                    if (journey.bookTick(clientTick)) {
                        need(mc.currentScreen == null && CLOSE.count() == 0, "book Escape did not return to the same world");
                        placement = server.callFromMainThread(R90FocusProbe::place);
                        phase = Phase.PLACE;
                    }
                    break;
                case PLACE:
                    sameSession(mc);
                    if (!placement.isDone()) break;
                    fixture = placement.get();
                    if (!mc.player.getHeldItemMainhand().isEmpty()
                            || !(mc.world.getTileEntity(fixture.pos) instanceof TileColonyController)) break;
                    need(!mc.player.isSneaking() && mc.currentScreen == null, "not an empty-hand activation");
                    BlockPos p = fixture.pos;
                    need(mc.playerController.processRightClickBlock(mc.player, mc.world, p, EnumFacing.WEST,
                            new Vec3d(p.getX(), p.getY() + .5, p.getZ() + .5), EnumHand.MAIN_HAND)
                            == EnumActionResult.SUCCESS, "real controller activation failed");
                    phase = Phase.COLONY_SCREEN;
                    break;
                case COLONY_SCREEN:
                    sameSession(mc);
                    if (!(mc.currentScreen instanceof GuiColonyController)) break;
                    journey.colony((GuiColonyController) mc.currentScreen, server, fixture.courier, CLOSE);
                    phase = Phase.COLONY_KEYS;
                    break;
                case COLONY_KEYS:
                    sameSession(mc);
                    if (journey.colonyTick(clientTick)) stop(mc);
                    break;
                case STOP:
                    if (server != null && (!server.isServerStopped() || (failure == null && saves == 0))) break;
                    if (mc.world != null) mc.world.sendQuittingDisconnectingPacket();
                    mc.loadWorld(null);
                    mc.displayGuiScreen(new GuiMainMenu());
                    finish(mc);
                    break;
                default: break;
            }
        } catch (Exception | AssertionError error) {
            failure = error;
            FMLLog.log.error("R90 native focus witness: " + phase, error);
            if (evidence == null) phase = Phase.DONE; // Do not close an unowned client.
            else if (phase == Phase.STOP) finish(mc);
            else stop(mc);
        }
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (failure != null || (phase != Phase.BOOK_KEYS && phase != Phase.COLONY_KEYS)) return;
        try { journey.draw(event.getGui(), event.getMouseX(), event.getMouseY(), evidence); }
        catch (Exception | AssertionError error) { failure = error; }
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (closing && server != null && event.getWorld() == server.getWorld(0)) ++saves;
    }

    private static void start(Minecraft mc) throws Exception {
        Path profile = mc.mcDataDir.toPath().toRealPath(), slot = profile.getParent(), run = slot.getParent();
        Path marker = profile.resolve(".rb-r90-focus");
        String game = System.getProperty(PREFIX + "game", "");
        need(RUN.matches("[0-9a-f]{32}") && !game.isEmpty() && profile.equals(Paths.get(game).toRealPath())
                && profile.endsWith("client") && slot.endsWith("rb-active-instance") && run.endsWith("run")
                && Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && Files.size(marker) == 33
                && (RUN + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))
                && !Files.exists(profile.resolve("saves").resolve(WORLD), LinkOption.NOFOLLOW_LINKS),
                "not a fresh nonce-owned private client");
        need(!FMLLaunchHandler.isDeobfuscatedEnvironment() && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version"))
                && "64".equals(System.getProperty("sun.arch.data.model")) && mc.gameSettings.guiScale == 2
                && !mc.gameSettings.touchscreen, "wrong stock host");
        String port = loadedJar(profile, "resourcefulbees", "resourcefulbees-port.jar");
        String ffd = loadedJar(profile, "farmers_future_delight", "farmers-future-delight-9983436.jar");
        need(R90.equals(port) && FFD.equals(ffd), "need frozen R90 and official FFD 1.7.1 / 9983436 bytes");
        String sidecar = loadedJar(profile, ID, "rb-r90-focus-srg.jar");
        Path tmp = run.getParent().resolve("tmp");
        need(tmp.equals(tmp.toRealPath()), "validation tmp redirected");
        evidence = Files.createDirectory(tmp.resolve("r90-focus-native-" + RUN));
        TRACE.addProperty("schema", "rb-r90-focus/v1");
        TRACE.addProperty("input", "lwjgl2-gui-queue");
        TRACE.addProperty("run", RUN);
        TRACE.addProperty("forge", ForgeVersion.getVersion());
        TRACE.addProperty("java", System.getProperty("java.version"));
        TRACE.addProperty("port_sha256", port);
        TRACE.addProperty("ffd_sha256", ffd);
        TRACE.addProperty("sidecar_sha256", sidecar);
        TRACE.addProperty("world", WORLD);
        TRACE.addProperty("seed", SEED);
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.renderDistanceChunks = 3;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
        phase = Phase.JOIN;
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
    }

    private static String loadedJar(Path profile, String id, String file) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        Path expected = profile.resolve("mods").resolve(file);
        need(mod != null && expected.equals(expected.toRealPath()) && expected.equals(mod.getSource().toPath().toRealPath()),
                "not the staged mod: " + id);
        return digest(expected);
    }

    private static long discover() {
        EntityPlayerMP player = player();
        WorldServer world = player.getServerWorld();
        need(world.getWorldInfo().getWorldName().equals(WORLD) && world.getSeed() == SEED && player.inventory.isEmpty(),
                "unexpected native fixture save");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        // This archived R72 constructor uses the registered book's actual entity interaction on the server.
        // Do not run its 400-tick save lane; this sidecar only needs the native discovery sync.
        new R72BeepediaLane(world, player, new BlockPos(player));
        player.inventory.setInventorySlotContents(player.inventory.currentItem,
                new ItemStack(ForgeRegistries.ITEMS.getValue(BeepediaContent.SURVIVAL)));
        player.inventoryContainer.detectAndSendChanges();
        return BeepediaDiscovery.get(player).when(BEE).orElseThrow(() -> new IllegalStateException("missing discovery"));
    }

    private static Fixture place() {
        EntityPlayerMP player = player();
        WorldServer world = player.getServerWorld();
        need(BeepediaContent.SURVIVAL.equals(player.getHeldItemMainhand().getItem().getRegistryName()), "book missing on server");
        player.inventory.setInventorySlotContents(player.inventory.currentItem, ItemStack.EMPTY);
        player.inventoryContainer.detectAndSendChanges();
        // R76 real block/place/activate path and ColonyMenuChecks real spawn/recruit/store path.
        BlockPos pos = new BlockPos(player).east(2);
        need(world.isAirBlock(pos) && world.setBlockState(pos, ColonyContent.CONTROLLER.getDefaultState())
                && world.getTileEntity(pos) instanceof TileColonyController, "native controller placement failed");
        TileColonyController tile = (TileColonyController) world.getTileEntity(pos);
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(
                new ResourceLocation("resourcefulbees:courier_bee"), world);
        need(bee != null && bee.hasCourierAbility(), "registered courier missing");
        bee.setNoAI(true);
        bee.setNoGravity(true);
        bee.setPosition(pos.getX() + 1.5, pos.getY() + .5, pos.getZ() + .5);
        UUID id = bee.getUniqueID();
        need(world.spawnEntity(bee) && tile.couriers().recruitOrTransfer(bee) && tile.couriers().store(bee)
                && tile.couriers().setScheduling(id, true, null), "native manual roster setup failed");
        return new Fixture(pos, id);
    }

    static int serverTab(int window, boolean manual) {
        EntityPlayerMP player = player();
        WorldServer world = player.getServerWorld();
        need(world.getTileEntity(fixture.pos) instanceof TileColonyController, "fixture tile disappeared");
        TileColonyController tile = (TileColonyController) world.getTileEntity(fixture.pos);
        List<CourierSnapshot> rows = tile.couriers().snapshots(world);
        need(rows.size() == 1 && rows.get(0).id.equals(fixture.courier) && rows.get(0).route == null
                && rows.get(0).preferred == null && rows.get(0).location == CourierSnapshot.Location.STORED,
                "server roster changed");
        if (rows.get(0).manual != manual) return -2; // Wait for the real mode packet on this menu.
        if (player.openContainer == player.inventoryContainer) return -1;
        need(player.openContainer instanceof ContainerColonyController && player.openContainer.windowId == window
                && player.openContainer.canInteractWith(player), "not the original live server container");
        return ((ContainerColonyController) player.openContainer).tab();
    }

    private static EntityPlayerMP player() {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
        need(server.isCallingFromMinecraftThread() && player != null && player.dimension == 0
                && player.getServerWorld() == server.getWorld(0) && !player.isCreative(), "not the same native owner/world");
        return player;
    }

    private static void sameSession(Minecraft mc) {
        need(mc.world == clientWorld && mc.getIntegratedServer() == server && mc.player != null
                && mc.player.getUniqueID().equals(owner) && mc.player.dimension == 0 && mc.getConnection() != null
                && mc.getConnection().getNetworkManager() == connection && connection.isChannelOpen(),
                "changed native session between the screens");
    }

    private static void stop(Minecraft mc) {
        phase = Phase.STOP;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35);
        if (server == null) server = mc.getIntegratedServer();
        if (server == null) { finish(mc); return; }
        mc.displayGuiScreen(null);
        server.addScheduledTask(() -> { closing = true; server.initiateShutdown(); });
    }

    private static void finish(Minecraft mc) {
        phase = Phase.DONE;
        boolean detached = mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning()
                && connection != null && !connection.isChannelOpen();
        TRACE.addProperty("saves", saves);
        TRACE.addProperty("detached", detached);
        TRACE.addProperty("status", failure == null && detached && saves > 0 ? "COMPLETE" : "FAIL");
        if (failure != null) TRACE.addProperty("failure", failure.toString());
        try {
            Files.write(evidence.resolve("trace.json"), (GSON.toJson(TRACE) + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception error) { FMLLog.log.error("R90 trace write failed", error); }
        finally { mc.shutdown(); }
    }

    static String digest(Path file) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = Files.newInputStream(file)) {
            byte[] data = new byte[65536];
            for (int n; (n = stream.read(data)) != -1;) hash.update(data, 0, n);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : hash.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    static void need(boolean value, String message) { if (!value) throw new IllegalStateException(message); }

    private static final class Fixture {
        final BlockPos pos;
        final UUID courier;
        Fixture(BlockPos pos, UUID courier) { this.pos = pos; this.courier = courier; }
    }

    // R76 packet witness: do not cancel, mutate, replace, or create a close packet.
    static final class CloseTap extends ChannelOutboundHandlerAdapter {
        private volatile int count, window = -1;
        int count() { return count; }
        int window() { return window; }
        @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (msg instanceof CPacketCloseWindow) {
                PacketBuffer bytes = new PacketBuffer(Unpooled.buffer(1));
                try {
                    ((CPacketCloseWindow) msg).writePacketData(bytes);
                    window = bytes.readableBytes() == 1 ? bytes.readUnsignedByte() : -1;
                } finally { bytes.release(); }
                ++count;
            }
            super.write(ctx, msg, promise);
        }
    }
}
