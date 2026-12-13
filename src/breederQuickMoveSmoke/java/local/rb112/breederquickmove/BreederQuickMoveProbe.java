package local.rb112.breederquickmove;

import com.teamresourceful.resourcefulbees.breeder.ContainerBreeder;
import com.teamresourceful.resourcefulbees.client.GuiBreeder;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.client.CPacketClickWindow;
import net.minecraft.network.play.server.SPacketConfirmTransaction;
import net.minecraft.server.integrated.IntegratedServer;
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
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = BreederQuickMoveProbe.ID, name = "RB Breeder Quick Move Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = BreederQuickMoveProbe.ID, value = Side.CLIENT)
public final class BreederQuickMoveProbe {
    static final String ID = "rbbreederquickmovesmoke";
    private static final String SCHEMA = "rb-breeder-quick-move/v1", WORLD = "rb112-breeder-quick-move";
    private static final String KEY = "rb.breederQuickMove.", RUN = System.getProperty(KEY + "run", "");
    private static final boolean ENABLED = Boolean.getBoolean(KEY + "enabled");
    private static final String[] CASES = {"blocked-main", "blocked-hotbar", "partial-main", "fits-main"};
    private static final int[] SOURCES = {29, 56, 29, 29};
    private static final Tap TAP = new Tap();
    private static final StringBuilder TRACE = new StringBuilder();
    private enum Phase { MENU, JOIN, PLACING, OPEN, READY, ACK, AFTER, DONE }
    private static Phase phase = Phase.MENU;
    private static Path profile;
    private static long deadline;
    private static IntegratedServer server;
    private static UUID owner;
    private static BlockPos pos;
    private static ChannelPipeline pipeline;
    private static Future<BlockPos> placing;
    private static Future<Sample> sampling;
    private static ContainerBreeder serverMenu; // Server thread only.
    private static GuiContainer screen;
    private static Sample before;
    private static int lane, frames, minFrame, lastAction;

    @SubscribeEvent public static void drawn(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (screen != null && screen == event.getGui()) ++frames;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || phase == Phase.DONE || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase != Phase.MENU) require(System.nanoTime() < deadline, "timed out in " + phase + " case " + lane);
            switch (phase) {
                case MENU:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    profile = lease(mc);
                    row(SCHEMA, RUN);
                    mc.gameSettings.pauseOnLostFocus = false;
                    mc.gameSettings.renderDistanceChunks = 3;
                    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
                    phase = Phase.JOIN;
                    mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(690305L, GameType.SURVIVAL, false, false, WorldType.FLAT));
                    return;
                case JOIN:
                    if (mc.player == null || mc.world == null || mc.player.ticksExisted < 20 || mc.currentScreen != null) return;
                    server = mc.getIntegratedServer();
                    NetworkManager network = mc.getConnection().getNetworkManager();
                    require(server != null && network.isLocalChannel() && !mc.player.isCreative() && !mc.player.isSpectator(),
                            "not a real integrated survival connection");
                    owner = mc.player.getUniqueID();
                    pipeline = network.channel().pipeline();
                    require(pipeline.get("packet_handler") == network, "missing native local PLAY packet handler");
                    pipeline.addBefore("packet_handler", ID, TAP);
                    row("runtime", "srg", "integrated-local", "survival", "GuiBreeder", "ContainerBreeder");
                    placing = server.callFromMainThread(BreederQuickMoveProbe::place);
                    phase = Phase.PLACING;
                    return;
                case PLACING:
                    if (!placing.isDone()) return;
                    pos = placing.get();
                    if (mc.world.getBlockState(pos).getBlock() != BreederContent.BREEDER) return;
                    require(mc.player.getHeldItemMainhand().isEmpty(), "nonempty main hand before opening breeder");
                    require(mc.playerController.processRightClickBlock(mc.player, mc.world, pos, EnumFacing.WEST,
                            new Vec3d(pos.getX(), pos.getY() + .5, pos.getZ() + .5), EnumHand.MAIN_HAND)
                            == EnumActionResult.SUCCESS, "native breeder right click did not succeed");
                    phase = Phase.OPEN;
                    return;
                case OPEN:
                    if (!(mc.currentScreen instanceof GuiBreeder)) return;
                    screen = (GuiContainer) mc.currentScreen;
                    prepare();
                    return;
                case READY:
                    window(mc);
                    if (!sampling.isDone() || frames < minFrame) return;
                    before = sampling.get();
                    require(before.window == screen.inventorySlots.windowId, "client and server window IDs differ");
                    String state = slots(screen.inventorySlots), cursor = stack(mc.player.inventory.getItemStack());
                    if (!before.slots.equals(state) || !before.cursor.equals(cursor)) return;
                    row("before", CASES[lane], before.window, before.tick, frames, SOURCES[lane], before.slots, state, before.cursor, cursor);
                    TAP.click = new Click(before.window, SOURCES[lane]);
                    phase = Phase.ACK;
                    mc.playerController.windowClick(before.window, SOURCES[lane], 0, ClickType.QUICK_MOVE, mc.player);
                    return;
                case ACK:
                    window(mc);
                    Click click = TAP.click;
                    if (click.failure != null) throw new IllegalStateException(click.failure);
                    if (!click.accepted) return;
                    require(click.action > lastAction, "non-increasing native action number");
                    sampling = server.callFromMainThread(() -> sample(player()));
                    phase = Phase.AFTER;
                    return;
                case AFTER:
                    window(mc);
                    if (!sampling.isDone()) return;
                    Sample after = sampling.get();
                    if (after.tick <= before.tick) {
                        sampling = server.callFromMainThread(() -> sample(player()));
                        return;
                    }
                    Click acknowledged = TAP.click;
                    require(after.window == before.window && acknowledged.failure == null && acknowledged.accepted,
                            "not one acknowledged native breeder window");
                    row("after", CASES[lane], after.window, after.tick, SOURCES[lane], "QUICK_MOVE", 0,
                            acknowledged.action, acknowledged.ack, 1, after.slots, slots(screen.inventorySlots),
                            after.cursor, stack(mc.player.inventory.getItemStack()));
                    lastAction = acknowledged.action;
                    TAP.click = null;
                    if (++lane == CASES.length) finish(mc, null);
                    else prepare();
                    return;
                default: throw new IllegalStateException("unexpected state");
            }
        } catch (Throwable error) {
            FMLLog.log.error("[breeder quick move] " + phase + " case " + lane, error);
            if (profile != null) finish(mc, error);
            else phase = Phase.DONE; // No changes to an unowned instance.
        }
    }

    private static BlockPos place() {
        EntityPlayerMP p = player();
        WorldServer world = p.getServerWorld();
        require(p.inventory.isEmpty(), "fixture needs an empty fresh player");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        BlockPos dst = new BlockPos(p).east(2);
        require(world.isAirBlock(dst) && world.isAirBlock(dst.up()), "flat placement target was obstructed");
        require(world.setBlockState(dst, BreederContent.BREEDER.getDefaultState())
                && world.setBlockState(dst.up(), BeeHouseContent.ROOF.getDefaultState()), "could not place breeder and roof");
        return dst;
    }

    private static EntityPlayerMP player() {
        EntityPlayerMP p = server.getPlayerList().getPlayerByUUID(owner);
        require(p != null && server.getCurrentPlayerCount() == 1 && p.interactionManager.getGameType() == GameType.SURVIVAL,
                "lost the single survival player");
        return p;
    }

    private static void prepare() {
        int index = lane;
        minFrame = frames + 1;
        sampling = server.callFromMainThread(() -> {
            EntityPlayerMP p = player();
            require(p.openContainer instanceof ContainerBreeder, "server did not open the breeder menu");
            if (serverMenu == null) serverMenu = (ContainerBreeder) p.openContainer;
            require(serverMenu == p.openContainer && serverMenu.tile() == p.world.getTileEntity(pos), "wrong server menu/tile");
            require(p.inventory.getItemStack().isEmpty(), "nonempty carried cursor before preparation");
            // Fixture writes the before state only; all after changes must come through the native click packet.
            for (int i = 0; i < 29; ++i) {
                ItemStack item = i == 0 || i >= 11 || (i == 10 && index == 3) ? ItemStack.EMPTY
                        : i == 10 && index == 2 ? new ItemStack(Items.DIAMOND, 62) : new ItemStack(Items.BRICK, 64);
                serverMenu.tile().items().setStackInSlot(i, item);
            }
            for (int i = 0; i < 36; ++i) {
                p.inventory.setInventorySlotContents(i, i == (index == 1 ? 0 : 9) ? new ItemStack(Items.DIAMOND, 7) : ItemStack.EMPTY);
            }
            serverMenu.detectAndSendChanges();
            return sample(p);
        });
        phase = Phase.READY;
    }

    private static Sample sample(EntityPlayerMP p) {
        require(serverMenu == p.openContainer && serverMenu.tile() == p.world.getTileEntity(pos), "server GUI was replaced");
        return new Sample(serverMenu.windowId, p.world.getTotalWorldTime(), slots(serverMenu), stack(p.inventory.getItemStack()));
    }

    private static void window(Minecraft mc) {
        require(mc.currentScreen == screen && screen.inventorySlots == mc.player.openContainer,
                "client left its original breeder window");
    }

    private static String slots(Container menu) {
        require(menu.inventorySlots.size() == 65, "unexpected breeder slot count");
        StringJoiner result = new StringJoiner(",");
        for (int i = 0; i < 65; ++i) result.add(stack(menu.getSlot(i).getStack()));
        return result.toString();
    }

    private static String stack(ItemStack item) {
        if (item.isEmpty()) return "-";
        require(item.getMetadata() == 0 && !item.hasTagCompound() && item.getCount() > 0 && item.getCount() <= 64,
                "unexpected fixture stack metadata, tag or count");
        if (item.getItem() == Items.DIAMOND) return "D" + item.getCount();
        if (item.getItem() == Items.BRICK) return "B" + item.getCount();
        throw new IllegalStateException("unexpected item " + item);
    }

    private static Path lease(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String pinned = System.getProperty(KEY + "game", "");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && RUN.matches("[0-9a-f]{32}") && !pinned.isEmpty()
                && path.equals(Paths.get(pinned).toRealPath()) && "client".equals(path.getFileName().toString())
                && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-breeder-quick-move")), StandardCharsets.US_ASCII))
                && !Files.exists(path.resolve("saves").resolve(WORLD)), "not a fresh owned stock SRG slot");
        return path;
    }

    private static void finish(Minecraft mc, Throwable error) {
        phase = Phase.DONE;
        screen = null;
        try {
            if (pipeline != null && pipeline.get(ID) != null) pipeline.remove(ID);
            Files.write(profile.resolve("breeder-quick-move-actions.tsv"), TRACE.toString().getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
            String verdict = error == null && lane == CASES.length ? "COMPLETE\t" + RUN : "FAIL\t" + RUN;
            Files.write(profile.resolve("breeder-quick-move-result.txt"), (verdict + "\n").getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            FMLLog.log.error("[breeder quick move] failed to preserve trace", failure);
        } finally { mc.shutdown(); }
    }

    private static void row(Object... values) {
        StringJoiner line = new StringJoiner("\t");
        for (Object value : values) line.add(value.toString());
        TRACE.append(line).append('\n');
    }
    private static void require(boolean ok, String problem) { if (!ok) throw new IllegalStateException(problem); }

    private static final class Sample {
        final int window;
        final long tick;
        final String slots, cursor;
        Sample(int window, long tick, String slots, String cursor) {
            this.window = window; this.tick = tick; this.slots = slots; this.cursor = cursor;
        }
    }

    // Passive local PLAY tap: never modify, delay or synthesize either packet.
    private static final class Tap extends ChannelDuplexHandler {
        volatile Click click;
        @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            Click probe = click;
            if (probe != null && msg instanceof CPacketClickWindow) {
                CPacketClickWindow packet = (CPacketClickWindow) msg;
                if (probe.action != 0 || packet.getWindowId() != probe.window || packet.getSlotId() != probe.slot
                        || packet.getActionNumber() <= 0 || packet.getUsedButton() != 0 || packet.getClickType() != ClickType.QUICK_MOVE) {
                    probe.failure = "unexpected native ClickWindow packet";
                } else probe.action = packet.getActionNumber();
            }
            super.write(ctx, msg, promise);
        }
        @Override public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
            Click probe = click;
            if (probe != null && msg instanceof SPacketConfirmTransaction) {
                SPacketConfirmTransaction packet = (SPacketConfirmTransaction) msg;
                if (probe.accepted || probe.action == 0 || packet.getWindowId() != probe.window
                        || packet.getActionNumber() != probe.action || !packet.wasAccepted()) {
                    probe.failure = "missing or rejected native ConfirmTransaction";
                } else {
                    probe.ack = packet.getActionNumber();
                    probe.accepted = true;
                }
            }
            super.channelRead(ctx, msg);
        }
    }

    private static final class Click {
        final int window, slot;
        volatile int action, ack;
        volatile boolean accepted;
        volatile String failure;
        Click(int window, int slot) { this.window = window; this.slot = slot; }
    }
}
