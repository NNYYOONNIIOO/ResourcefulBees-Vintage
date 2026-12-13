package local.rb112.colonyoffhand;

import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.client.CPacketClickWindow;
import net.minecraft.network.play.server.SPacketConfirmTransaction;
import net.minecraft.network.play.server.SPacketSetSlot;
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
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.input.Keyboard;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = ColonyOffhandProbe.ID, name = "RB Controller Offhand Mouse Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = ColonyOffhandProbe.ID, value = Side.CLIENT)
public final class ColonyOffhandProbe {
    static final String ID = "rbcolonyoffhandmousesmoke";
    private static final String KEY = "rb.colonyOffhandMouse.", RUN = System.getProperty(KEY + "run", "");
    private static final String SCHEMA = "rb-controller-offhand-mouse/v1", WORLD = "rb112-controller-offhand-mouse";
    private static final boolean ENABLED = Boolean.getBoolean(KEY + "enabled");
    private static final int TARGET = 30, DECOY = 31, OFFHAND = 40, MOUSE_BUTTON = 3, MOUSE_KEY = MOUSE_BUTTON - 100;
    private static final String[] LANES = {"mouse-stale-hover", "pick-priority", "keyboard-f"};
    private static final StringBuilder TRACE = new StringBuilder();
    private static final Tap TAP = new Tap();
    private enum Phase { MENU, JOIN, PLACE, OPEN, SEED, DRAW, ACK, AFTER, DONE }
    private static Phase phase = Phase.MENU;
    private static Path profile;
    private static MinecraftServer server;
    private static UUID owner;
    private static BlockPos pos;
    private static Future<BlockPos> placing;
    private static Future<Sample> sample;
    private static ChannelPipeline pipeline;
    private static GuiContainer screen;
    private static ContainerColonyController serverMenu; // accessed only on the server thread
    private static Method press, release, key;
    private static long deadline, actionDeadline;
    private static int lane, frame, lastTransaction;
    private static Sample before;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || phase == Phase.DONE || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (TAP.stray != null) throw new IllegalStateException(TAP.stray);
            if (phase != Phase.MENU) require(System.nanoTime() < deadline, "world/GUI deadline: " + phase);
            switch (phase) {
                case MENU:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    profile = lease(mc);
                    row(SCHEMA, RUN);
                    press = srg("func_73864_a", int.class, int.class, int.class);
                    release = srg("func_146286_b", int.class, int.class, int.class);
                    key = srg("func_73869_a", char.class, int.class);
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
                            "not a survival integrated client");
                    NetworkManager network = mc.getConnection().getNetworkManager();
                    require(network.isLocalChannel(), "client is not on the real integrated PLAY connection");
                    pipeline = network.channel().pipeline();
                    require(pipeline.get("packet_handler") == network, "missing native packet handler");
                    pipeline.addBefore("packet_handler", ID, TAP);
                    row("runtime", "srg", "integrated-local", "survival", "GuiColonyController", "ContainerColonyController");
                    owner = mc.player.getUniqueID();
                    placing = server.callFromMainThread(ColonyOffhandProbe::place);
                    phase = Phase.PLACE;
                    return;
                case PLACE:
                    if (!placing.isDone()) return;
                    pos = placing.get();
                    if (mc.world.getBlockState(pos).getBlock() != ColonyContent.CONTROLLER
                            || !(mc.world.getTileEntity(pos) instanceof TileColonyController)) return;
                    require(mc.player.getHeldItemMainhand().isEmpty() && !mc.player.isSneaking(), "right click must be empty hand");
                    require(mc.playerController.processRightClickBlock(mc.player, mc.world, pos, EnumFacing.WEST,
                            new Vec3d(pos.getX(), pos.getY() + .5, pos.getZ() + .5), EnumHand.MAIN_HAND)
                            == EnumActionResult.SUCCESS, "production controller activation did not succeed");
                    phase = Phase.OPEN;
                    return;
                case OPEN:
                    if (!(mc.currentScreen instanceof GuiColonyController)) return;
                    screen = (GuiContainer) mc.currentScreen;
                    require(mc.player.openContainer == screen.inventorySlots && !clientMenu().upgradesVisible(),
                            "expected the original controller overview");
                    // Center of the fourth tab in R60's logical canvas (x=184..237, y=25..44).
                    click(screen.getGuiLeft() + 211, screen.getGuiTop() + 35, 0);
                    require(clientMenu().upgradesVisible(), "actual Upgrades tab did not open on the client");
                    sample = server.callFromMainThread(ColonyOffhandProbe::seedWhenUpgrades);
                    phase = Phase.SEED;
                    return;
                case SEED:
                    window(mc);
                    if (!sample.isDone()) return;
                    before = sample.get();
                    if (before == null) {
                        sample = server.callFromMainThread(ColonyOffhandProbe::seedWhenUpgrades);
                        return;
                    }
                    phase = Phase.DRAW;
                    return;
                case DRAW:
                    window(mc); // The only action entry is the real screen render callback below.
                    return;
                case ACK:
                    window(mc);
                    checkAction();
                    if (!TAP.click.accepted) return;
                    sample = server.callFromMainThread(() -> serverSample(player()));
                    phase = Phase.AFTER;
                    return;
                case AFTER:
                    window(mc);
                    checkAction();
                    if (!sample.isDone()) return;
                    Sample after = sample.get();
                    require(after.window == before.window, "server window changed after input");
                    if (after.tick <= before.tick) {
                        sample = server.callFromMainThread(() -> serverSample(player()));
                        return;
                    }
                    Click click = TAP.click;
                    String client = slots(screen.inventorySlots, mc.player.inventory);
                    if (!after.slots.equals(client)) return; // Wait for the actual inbound inventory updates.
                    require(after.slots.equals(expected(lane != 2)), "unexpected after state: " + after.slots);
                    require(click.sent == 1 && click.confirmed == 1 && click.action > lastTransaction
                            && (lane == 1 ? "-".equals(click.targetSync) && "-".equals(click.handSync)
                            : (lane == 0 ? "D7" : "B3").equals(click.targetSync)
                            && (lane == 0 ? "B3" : "D7").equals(click.handSync)), "incorrect transfer or inventory sync");
                    row("after", LANES[lane], after.window, after.tick, click.wid, click.slot, click.button, click.type,
                            click.action, click.ackWindow, click.ackAction, click.sent, click.confirmed,
                            click.targetSync, click.handSync, after.slots, client);
                    lastTransaction = click.action;
                    TAP.click = null;
                    before = after; // No refilling or manipulating results between actions.
                    if (++lane == LANES.length) finish(mc, null);
                    else phase = Phase.DRAW;
                    return;
                default: throw new IllegalStateException("unexpected phase " + phase);
            }
        } catch (Throwable error) { failed(mc, error); }
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (!ENABLED || phase != Phase.DRAW || event.getGui() != screen) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            window(mc);
            String client = slots(screen.inventorySlots, mc.player.inventory);
            require(before.slots.equals(expected(lane != 0)) && before.window == screen.inventorySlots.windowId,
                    "wrong server before state/window: " + before.slots);
            if (!before.slots.equals(client)) return; // Initial native menu/offhand synchronization.
            Slot target = slot(mc.player, TARGET, 0), hovered = lane == 2 ? target : slot(mc.player, DECOY, 1);
            int x = screen.getGuiLeft() + target.xPos + 8, y = screen.getGuiTop() + target.yPos + 8;
            int hoverX = screen.getGuiLeft() + hovered.xPos + 8, hoverY = screen.getGuiTop() + hovered.yPos + 8;
            require(inScreen(x, y) && inScreen(hoverX, hoverY) && (lane == 2 || Math.abs(x - hoverX) == 18),
                    "fixture slot centers are not visible and distinct");
            KeyBinding swap = mc.gameSettings.keyBindSwapHands, pick = mc.gameSettings.keyBindPickBlock;
            swap.setKeyModifierAndCode(KeyModifier.NONE, lane == 2 ? Keyboard.KEY_F : MOUSE_KEY);
            pick.setKeyModifierAndCode(KeyModifier.NONE, lane == 1 ? MOUSE_KEY : -98);
            KeyBinding.resetKeyBindingArrayAndHash();
            boolean pickActive = pick.isActiveAndMatches(MOUSE_KEY);
            require(pickActive == (lane == 1) && swap.getKeyConflictContext() == KeyConflictContext.IN_GAME
                    && !mc.gameSettings.touchscreen, "not the expected stock binding context");
            // This is a real draw, not an injected hover field; the subsequent press uses independent coordinates.
            screen.drawScreen(hoverX, hoverY, event.getRenderPartialTicks());
            Slot drawn = screen.getSlotUnderMouse();
            require(drawn == hovered, "actual rendered hover disagreed with slot " + hovered.slotNumber);
            row("input", LANES[lane], before.window, before.tick, ++frame, drawn.slotNumber, target.slotNumber,
                    swap.getKeyCode(), pick.getKeyCode(), pickActive ? 1 : 0, before.slots, client);
            TAP.click = new Click(before.window, lane == 1 ? ClickType.CLONE : ClickType.SWAP,
                    lane == 1 ? MOUSE_BUTTON : OFFHAND);
            actionDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
            phase = Phase.ACK;
            if (lane == 2) key.invoke(screen, 'f', Keyboard.KEY_F);
            else click(x, y, MOUSE_BUTTON);
        } catch (Throwable error) { failed(mc, error); }
    }

    private static BlockPos place() {
        EntityPlayerMP player = player();
        WorldServer world = player.getServerWorld();
        BlockPos dst = new BlockPos(player).east(2);
        require(player.inventory.isEmpty() && world.isAirBlock(dst), "obstructed or nonfresh flat setup");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        require(world.setBlockState(dst, ColonyContent.CONTROLLER.getDefaultState())
                && world.getTileEntity(dst) instanceof TileColonyController, "could not place native controller");
        return dst;
    }

    private static Sample seedWhenUpgrades() {
        EntityPlayerMP player = player();
        require(player.openContainer instanceof ContainerColonyController && player.world.getBlockState(pos).getBlock() == ColonyContent.CONTROLLER,
                "production server menu did not open");
        ContainerColonyController menu = (ContainerColonyController) player.openContainer;
        if (!menu.upgradesVisible()) return null; // Wait for the production tab packet, not a forced selectTab.
        require(serverMenu == null && player.inventory.isEmpty() && player.inventory.getItemStack().isEmpty(), "inventory no longer fresh");
        serverMenu = menu;
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.BRICK, 3));
        player.inventory.setInventorySlotContents(1, new ItemStack(Items.EMERALD, 11));
        player.inventory.setInventorySlotContents(OFFHAND, new ItemStack(Items.DIAMOND, 7));
        player.openContainer.detectAndSendChanges();
        // The initial seed is outside the controller window. Result packets come only from production.
        player.connection.sendPacket(new SPacketSetSlot(-2, OFFHAND, player.inventory.getStackInSlot(OFFHAND).copy()));
        return serverSample(player);
    }

    private static Sample serverSample(EntityPlayerMP player) {
        require(serverMenu == player.openContainer && serverMenu.upgradesVisible() && serverMenu.canInteractWith(player),
                "left the authoritative controller window/Upgrades tab");
        return new Sample(serverMenu.windowId, player.world.getTotalWorldTime(), slots(serverMenu, player.inventory));
    }

    private static EntityPlayerMP player() {
        EntityPlayerMP p = server.getPlayerList().getPlayerByUUID(owner);
        require(p != null && server.getCurrentPlayerCount() == 1 && p.interactionManager.getGameType() == GameType.SURVIVAL,
                "lost the only integrated survival player");
        return p;
    }

    private static ContainerColonyController clientMenu() { return (ContainerColonyController) screen.inventorySlots; }
    private static void window(Minecraft mc) {
        require(mc.currentScreen == screen && mc.player != null && mc.player.openContainer == screen.inventorySlots
                && clientMenu().upgradesVisible() && !mc.player.isCreative() && !mc.player.isSpectator(),
                "left the original client controller Upgrades window");
    }

    private static Slot slot(EntityPlayer player, int windowSlot, int inventoryIndex) {
        Slot slot = screen.inventorySlots.getSlot(windowSlot);
        require(slot.isEnabled() && slot.inventory == player.inventory && slot.slotNumber == windowSlot
                && slot.getSlotIndex() == inventoryIndex, "unexpected hotbar slot mapping for " + windowSlot);
        return slot;
    }

    private static String slots(Container menu, InventoryPlayer inventory) {
        require(menu.inventorySlots.size() == 39, "not the controller's 39 slots");
        StringJoiner out = new StringJoiner(",");
        for (int i = 0; i < 39; ++i) out.add(stack(menu.getSlot(i).getStack()));
        for (int i = 36; i <= OFFHAND; ++i) out.add(stack(inventory.getStackInSlot(i)));
        return out.add(stack(inventory.getItemStack())).toString();
    }

    private static String expected(boolean swapped) {
        StringJoiner out = new StringJoiner(",");
        for (int i = 0; i < 45; ++i) out.add(i == TARGET ? (swapped ? "D7" : "B3")
                : i == DECOY ? "E11" : i == 43 ? (swapped ? "B3" : "D7") : "-");
        return out.toString();
    }

    private static String stack(ItemStack item) {
        if (item.isEmpty()) return "-";
        String id = item.getItem() == Items.DIAMOND ? "D" : item.getItem() == Items.BRICK ? "B"
                : item.getItem() == Items.EMERALD ? "E" : "?";
        return item.getMetadata() == 0 && !item.hasTagCompound() ? id + item.getCount() : "?meta-or-tag";
    }

    private static boolean inScreen(int x, int y) { return x >= 0 && x < screen.width && y >= 0 && y < screen.height; }
    private static Method srg(String name, Class<?>... args) throws Exception {
        Method method = GuiColonyController.class.getDeclaredMethod(name, args);
        method.setAccessible(true);
        return method;
    }
    private static void click(int x, int y, int button) throws Exception {
        require(inScreen(x, y), "click outside the viewport");
        press.invoke(screen, x, y, button);
        release.invoke(screen, x, y, button);
    }
    private static void checkAction() {
        Click click = TAP.click;
        require(click != null, "not tracking an action");
        require(click.failure == null, click.failure);
        require(System.nanoTime() < actionDeadline, "native click/sync deadline: sent=" + click.sent
                + " confirms=" + click.confirmed + " slot=" + click.targetSync + " offhand=" + click.handSync);
    }

    private static Path lease(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String pinned = System.getProperty(KEY + "game", "");
        require("14.23.5.2859".equals(ForgeVersion.getVersion()) && !FMLLaunchHandler.isDeobfuscatedEnvironment()
                && RUN.matches("[0-9a-f]{32}") && !pinned.isEmpty() && path.equals(Paths.get(pinned).toRealPath())
                && "client".equals(path.getFileName().toString()) && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-controller-offhand-mouse")), StandardCharsets.US_ASCII))
                && !Files.exists(path.resolve("saves").resolve(WORLD)), "not a fresh owned stock SRG client");
        return path;
    }

    private static void failed(Minecraft mc, Throwable error) {
        FMLLog.log.error("[controller offhand mouse] " + phase + " lane " + lane, error);
        if (profile != null) finish(mc, error);
        else phase = Phase.DONE; // Do not act on an unowned instance.
    }
    private static void finish(Minecraft mc, Throwable error) {
        phase = Phase.DONE;
        try {
            if (pipeline != null && pipeline.get(ID) != null) pipeline.remove(ID);
            Files.write(profile.resolve("controller-offhand-mouse-actions.tsv"), TRACE.toString().getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
            String verdict = error == null && lane == LANES.length && TAP.stray == null ? "COMPLETE" : "FAIL";
            Files.write(profile.resolve("controller-offhand-mouse-result.txt"), (verdict + "\t" + RUN + "\n").getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            FMLLog.log.error("[controller offhand mouse] unable to preserve evidence", failure);
        } finally { mc.shutdown(); }
    }
    private static void row(Object... values) {
        StringJoiner out = new StringJoiner("\t");
        for (Object value : values) out.add(value.toString());
        TRACE.append(out).append('\n');
    }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }

    private static final class Sample {
        final int window;
        final long tick;
        final String slots;
        Sample(int window, long tick, String slots) { this.window = window; this.tick = tick; this.slots = slots; }
    }
    private static final class Click {
        final int window, expectedButton;
        final ClickType expectedType;
        volatile int sent, confirmed, wid, slot, button, action, ackWindow, ackAction;
        volatile ClickType type;
        volatile boolean accepted;
        volatile String failure, targetSync = "-", handSync = "-";
        Click(int window, ClickType expectedType, int expectedButton) {
            this.window = window; this.expectedType = expectedType; this.expectedButton = expectedButton;
        }
    }
    // Passive local PLAY tap. Never modifies, drops, or synthesizes packets.
    private static final class Tap extends ChannelDuplexHandler {
        volatile Click click;
        volatile String stray;
        @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (msg instanceof CPacketClickWindow) {
                Click active = click;
                CPacketClickWindow packet = (CPacketClickWindow) msg;
                if (active == null) stray = "unarmed native ClickWindow: " + packet.getSlotId() + " " + packet.getClickType();
                else {
                    ++active.sent;
                    active.wid = packet.getWindowId(); active.slot = packet.getSlotId(); active.button = packet.getUsedButton();
                    active.type = packet.getClickType(); active.action = packet.getActionNumber();
                    if (active.sent != 1 || active.wid != active.window || active.slot != TARGET || active.action <= 0
                            || active.type != active.expectedType || active.button != active.expectedButton)
                        active.failure = "unexpected native ClickWindow: n=" + active.sent + " window=" + active.wid
                                + " slot=" + active.slot + " " + active.type + "/" + active.button + " tx=" + active.action;
                }
            }
            super.write(ctx, msg, promise);
        }
        @Override public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
            Click active = click;
            if (active != null && msg instanceof SPacketSetSlot) {
                SPacketSetSlot packet = (SPacketSetSlot) msg;
                if (packet.getWindowId() == -2 && (packet.getSlot() == 0 || packet.getSlot() == OFFHAND)) {
                    boolean target = packet.getSlot() == 0;
                    if (active.expectedType != ClickType.SWAP || active.sent != 1
                            || !"-".equals(target ? active.targetSync : active.handSync)) active.failure = "unexpected native raw-index sync";
                    String value = stack(packet.getStack()); // Freeze a value before vanilla handles the packet.
                    if (target) active.targetSync = value;
                    else active.handSync = value;
                }
            } else if (msg instanceof SPacketConfirmTransaction) {
                SPacketConfirmTransaction packet = (SPacketConfirmTransaction) msg;
                if (active == null) stray = "unarmed native ConfirmTransaction: " + packet.getActionNumber();
                else {
                    active.ackWindow = packet.getWindowId(); active.ackAction = packet.getActionNumber();
                    if (++active.confirmed != 1 || active.wid != active.ackWindow || active.action != active.ackAction
                            || !packet.wasAccepted()) active.failure = "missing, duplicate or rejected native confirmation";
                    else active.accepted = true;
                }
            }
            super.channelRead(ctx, msg);
        }
    }
}
