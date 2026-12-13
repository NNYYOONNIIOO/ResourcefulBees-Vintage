package local.rb112.r91honey;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.CPacketClickWindow;
import net.minecraft.network.play.client.CPacketCloseWindow;
import net.minecraft.network.play.server.SPacketConfirmTransaction;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** One opt-in phase in the caller's existing stock integrated world; never launches or shuts down a host. */
@Mod(modid = R91HoneyWorkbenchProbe.ID, name = "RB R91 Honey Workbench Smoke", version = "1",
        clientSideOnly = true, dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = R91HoneyWorkbenchProbe.ID, value = Side.CLIENT)
public final class R91HoneyWorkbenchProbe {
    public static final String ID = "rbr91honeyworkbenchsmoke";
    private static final String PREFIX = "rb.r91Honey.", RUN = System.getProperty(PREFIX + "run", "");
    private static final String WORLD = System.getProperty(PREFIX + "world", "");
    private static final String PORT = "ae549860befd53572424e9413a40a3b977ada475e6d4c6f1caaa79dfef85c088";
    private static final String FFD = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    private static final String LEASE = ".rb-r91-honey-lease", REQUEST = ".rb-r91-honey-request";
    private static final R91HoneyWorkbenchProbe PHASE = new R91HoneyWorkbenchProbe();
    private enum Step { TITLE, REQUEST, OPEN, SEED, TAKE, CLEAN, CLOSE, DONE }
    private Step step = Step.TITLE;
    private Path profile, save, evidence;
    private final JsonObject trace = new JsonObject();
    private final JsonArray trials = new JsonArray();
    private final Set<Integer> actions = new HashSet<>();
    private int index, idlePoll;
    private long deadline;
    private IntegratedServer server;
    private WorldClient world;
    private NetworkManager connection;
    private UUID owner;
    private volatile NativeWorkbench bench;
    private ContainerWorkbench table;
    private Wire wire;
    private Future<NativeWorkbench> opening;
    private Future<JsonObject> serverRead;
    private Future<Boolean> closing;
    private JsonObject trial, expectedAfter;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || RUN.isEmpty() || PHASE.step == Step.DONE) return;
        try {
            PHASE.tick(Minecraft.getMinecraft());
        } catch (Exception | AssertionError error) {
            FMLLog.log.error("R91 honey workbench phase failed in " + PHASE.step, error);
            PHASE.trace.addProperty("failed_step", PHASE.step.name());
            PHASE.trace.addProperty("error", error.toString());
            PHASE.complete("FAILED");
        }
    }

    @SubscribeEvent public static void onCrafted(PlayerEvent.ItemCraftedEvent event) {
        NativeWorkbench current = PHASE.bench;
        if (current != null && !event.player.world.isRemote) current.crafted(event);
    }

    private void tick(Minecraft mc) throws Exception {
        if (step == Step.TITLE) {
            if (mc.world != null) throw new IllegalStateException("missed fresh title-screen gate");
            if (mc.currentScreen instanceof GuiMainMenu) armProfile(mc);
            return;
        }
        if (step == Step.REQUEST) {
            if (mc.world != null && ++idlePoll % 10 == 0 && Files.exists(profile.resolve(REQUEST), LinkOption.NOFOLLOW_LINKS)) start(mc);
            return;
        }
        need(System.nanoTime() - deadline < 0, "60 second phase budget exhausted during trial " + index);
        sameSession(mc);
        switch (step) {
            case OPEN:
                if (!opening.isDone()) return;
                bench = opening.get();
                if (mc.currentScreen == null) return;
                need(mc.currentScreen instanceof GuiCrafting && mc.player.openContainer instanceof ContainerWorkbench,
                        "expected the real vanilla GuiCrafting");
                table = (ContainerWorkbench) mc.player.openContainer;
                if (!clientState(mc).equals(NativeWorkbench.emptyState())) return;
                trace.addProperty("window", bench.window);
                trace.add("registry", bench.registry);
                prepare();
                break;
            case SEED:
                dispatch(mc);
                break;
            case TAKE:
                take(mc);
                break;
            case CLEAN:
                if (!serverRead.isDone() || !clientState(mc).equals(serverRead.get())) return;
                need(wire.size() == NativeWorkbench.TRIALS * 2, "extra clicks before close");
                mc.player.closeScreen();
                step = Step.CLOSE;
                break;
            case CLOSE:
                finish(mc);
                break;
            default:
                throw new AssertionError(step);
        }
    }

    private void prepare() {
        serverRead = server.callFromMainThread(() -> bench.seed(index));
        trial = null;
        step = Step.SEED;
    }

    private void dispatch(Minecraft mc) throws Exception {
        if (!serverRead.isDone()) return;
        if (trial == null) trial = serverRead.get();
        JsonObject before = clientState(mc);
        if (!before.equals(trial.get("server_before"))) return; // Wait for the real server's slot packets.
        need(wire.size() == index * 2, "foreign window transactions before trial " + index);
        expectedAfter = trial.remove("expected_after").getAsJsonObject();
        ClickType mode = index % 2 == 0 ? ClickType.PICKUP : ClickType.QUICK_MOVE;
        trial.add("client_before", before);
        trial.addProperty("mode", mode.name());
        serverRead = null;
        // This is GuiContainer's stock dispatch point. It predicts locally and sends a real CPacketClickWindow.
        mc.playerController.windowClick(table.windowId, 0, 0, mode, mc.player);
        step = Step.TAKE;
    }

    private void take(Minecraft mc) throws Exception {
        int base = index * 2;
        if (wire.size() < base + 2) return;
        need(wire.size() == base + 2, "foreign or repeated transaction in trial " + index);
        JsonObject click = wire.at(base), confirm = wire.at(base + 1);
        int action = click.get("action").getAsInt();
        JsonElement clicked = index % 2 == 0 ? trial.getAsJsonObject("server_before").get("result") : JsonNull.INSTANCE;
        need(kind(click, "click") && kind(confirm, "confirm") && click.get("slot").getAsInt() == 0
                && click.get("button").getAsInt() == 0 && click.get("mode").equals(trial.get("mode"))
                && click.get("clicked").equals(clicked) && confirm.get("action").getAsInt() == action
                && confirm.get("accepted").getAsBoolean(), "native transaction was not accepted: " + click + " / " + confirm);
        if (serverRead == null) {
            need(actions.add(action), "reused action number");
            trial.add("click", click);
            trial.add("confirm", confirm);
            serverRead = server.callFromMainThread(() -> bench.readTake(index, expectedAfter));
        }
        if (!serverRead.isDone()) return;
        JsonObject serverProof = serverRead.get();
        JsonObject client = clientState(mc);
        if (!client.equals(expectedAfter)) return;
        trial.add("client_after", client);
        serverProof.entrySet().forEach(entry -> trial.add(entry.getKey(), entry.getValue()));
        trials.add(trial);
        if (++index < NativeWorkbench.TRIALS) prepare();
        else {
            serverRead = server.callFromMainThread(() -> bench.clean());
            step = Step.CLEAN;
        }
    }

    private void finish(Minecraft mc) throws Exception {
        int count = NativeWorkbench.TRIALS * 2;
        if (wire.size() < count + 1) return;
        JsonObject packet = wire.at(count);
        need(wire.size() == count + 1 && kind(packet, "close") && mc.currentScreen == null
                && mc.player.openContainer == mc.player.inventoryContainer && mc.player.inventory.isEmpty()
                && mc.player.inventory.getItemStack().isEmpty(), "native client did not close the same window cleanly");
        if (closing == null) closing = server.callFromMainThread(() -> bench.finish());
        if (!closing.isDone()) return;
        if (!closing.get()) {
            closing = null;
            return;
        }
        trace.add("close_packet", packet);
        trace.addProperty("same_world_inventory_empty_table_removed", true);
        complete("PHASE_PASS");
    }

    private boolean kind(JsonObject packet, String kind) {
        return kind.equals(packet.get("kind").getAsString()) && packet.get("window").getAsInt() == bench.window;
    }

    private void armProfile(Minecraft mc) throws Exception {
        String game = System.getProperty(PREFIX + "game", "");
        need(RUN.matches("[0-9a-f]{32}") && WORLD.matches("rb112-[a-z0-9_-]{1,52}") && !game.isEmpty(), "bad opt-in args");
        profile = mc.mcDataDir.toPath().toRealPath();
        need(profile.equals(Paths.get(game).toAbsolutePath().normalize()) && profile.equals(mc.mcDataDir.toPath().toAbsolutePath().normalize())
                && profile.endsWith(Paths.get("work", "forge-validation", "run", "rb-active-instance", "client")),
                "not the canonical shared stock client profile");
        save = profile.resolve("saves").resolve(WORLD);
        need(!Files.exists(save, LinkOption.NOFOLLOW_LINKS) && !Files.exists(profile.resolve(REQUEST), LinkOption.NOFOLLOW_LINKS),
                "designated save or trigger already existed at the title screen");
        nonceFile(profile.resolve(LEASE));
        need(!FMLLaunchHandler.isDeobfuscatedEnvironment() && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")) && "64".equals(System.getProperty("sun.arch.data.model")),
                "need stock Forge 2859 and Java 8u202 x64");
        String port = jar("resourcefulbees", "resourcefulbees-port.jar", null);
        String ffd = jar("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
        need(PORT.equals(port) && FFD.equals(ffd), "not frozen R91 and official FFD 1.7.1/9983436");
        trace.addProperty("schema", "rb-r91-honey-workbench/v1");
        trace.addProperty("run", RUN);
        trace.addProperty("forge", ForgeVersion.getVersion());
        trace.addProperty("java", System.getProperty("java.version"));
        trace.addProperty("port_sha256", port);
        trace.addProperty("ffd_sha256", ffd);
        trace.addProperty("sidecar_sha256", jar(ID, "rb-r91-honey-workbench-srg.jar", "1"));
        trace.addProperty("world", WORLD);
        trace.addProperty("transport", "integrated-local");
        trace.addProperty("input", "PlayerControllerMP.windowClick");
        trace.add("trials", trials);
        step = Step.REQUEST;
        FMLLog.log.info("R91_HONEY_WORKBENCH_ARMED {} {}", RUN, WORLD);
    }

    private void start(Minecraft mc) throws Exception {
        nonceFile(profile.resolve(LEASE));
        nonceFile(profile.resolve(REQUEST));
        need(mc.player != null && mc.getConnection() != null && mc.currentScreen == null && !mc.isGamePaused()
                && mc.player.dimension == 0 && mc.player.isEntityAlive() && !mc.player.isCreative() && !mc.player.isSpectator()
                && mc.player.openContainer == mc.player.inventoryContainer && mc.player.inventory.isEmpty()
                && mc.player.inventory.getItemStack().isEmpty(), "request must arrive in a quiet, empty survival Overworld");
        server = mc.getIntegratedServer();
        world = mc.world;
        connection = mc.getConnection().getNetworkManager();
        owner = mc.player.getUniqueID();
        need(server != null && !server.getPublic() && WORLD.equals(server.getFolderName()) && save.equals(save.toRealPath())
                && connection.isLocalChannel() && connection.isChannelOpen(), "request is not in the designated private integrated save");
        Path tmp = profile.getParent().getParent().getParent().resolve("tmp");
        need(tmp.equals(tmp.toRealPath()), "redirected validation tmp");
        evidence = Files.createDirectory(tmp.resolve("r91-honey-native-" + RUN));
        trace.addProperty("owner", owner.toString());
        wire = new Wire();
        need(connection.channel().pipeline().get("packet_handler") == connection, "not the stock PLAY pipeline");
        connection.channel().pipeline().addBefore("packet_handler", ID, wire);
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        opening = server.callFromMainThread(() -> new NativeWorkbench(server, owner, save));
        step = Step.OPEN;
    }

    private void nonceFile(Path file) throws IOException {
        need(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == 33
                && (RUN + "\n").equals(new String(Files.readAllBytes(file), StandardCharsets.US_ASCII)),
                "missing or wrong nonce: " + file.getFileName());
    }

    private void sameSession(Minecraft mc) {
        need(mc.world == world && mc.getIntegratedServer() == server && !server.getPublic()
                && mc.player != null && mc.player.isEntityAlive() && !mc.player.isCreative() && !mc.player.isSpectator()
                && mc.player.dimension == 0 && owner.equals(mc.player.getUniqueID())
                && mc.getConnection() != null && mc.getConnection().getNetworkManager() == connection && connection.isChannelOpen(),
                "private stock session changed during the phase");
    }

    private JsonObject clientState(Minecraft mc) {
        need(mc.currentScreen instanceof GuiCrafting && ((GuiCrafting) mc.currentScreen).inventorySlots == table
                && mc.player.openContainer == table && table.windowId == bench.window, "client workbench/window changed");
        return NativeWorkbench.state(mc.player, table);
    }

    private String jar(String id, String name, String version) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        Path expected = profile.resolve("mods").resolve(name);
        need(mod != null && (version == null || version.equals(mod.getVersion())) && expected.equals(expected.toRealPath())
                && expected.equals(mod.getSource().toPath().toRealPath()), "wrong staged mod source/version: " + id);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream data = Files.newInputStream(expected)) {
            byte[] buffer = new byte[65536];
            for (int count; (count = data.read(buffer)) != -1;) sha.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder(64);
        for (byte b : sha.digest()) result.append(String.format(Locale.ROOT, "%02x", b & 255));
        return result.toString();
    }

    private void complete(String status) {
        step = Step.DONE;
        if (opening != null) opening.cancel(false);
        if (serverRead != null) serverRead.cancel(false);
        if (closing != null) closing.cancel(false);
        if (connection != null && wire != null && connection.channel().pipeline().context(wire) != null) {
            try { connection.channel().pipeline().remove(wire); }
            catch (java.util.NoSuchElementException ignored) { /* channel has already closed */ }
        }
        trace.addProperty("status", status);
        try {
            if (evidence != null) {
                Files.write(evidence.resolve("trace.json"), (new GsonBuilder().serializeNulls().create().toJson(trace) + "\n").getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                FMLLog.log.info("R91_HONEY_WORKBENCH_{} {}", status, evidence);
            }
        } catch (IOException error) {
            FMLLog.log.error("Could not write R91 honey workbench trace", error);
        } finally {
            bench = null;
            table = null;
            connection = null;
            world = null;
            server = null;
            wire = null;
            opening = null;
            serverRead = null;
            closing = null;
        }
    }

    /** Read-only PLAY tap; no packet construction, injection, cancellation, or server-side click shortcut. */
    private static final class Wire extends ChannelDuplexHandler {
        private final List<JsonObject> packets = new ArrayList<>();
        private boolean overflow;

        synchronized int size() {
            need(!overflow, "too many workbench packets");
            return packets.size();
        }

        synchronized JsonObject at(int index) { return packets.get(index); }

        private synchronized void record(JsonObject entry) {
            if (packets.size() < NativeWorkbench.TRIALS * 2 + 1) packets.add(entry);
            else overflow = true;
        }

        private static JsonObject entry(String kind, int window) {
            JsonObject entry = new JsonObject();
            entry.addProperty("kind", kind);
            entry.addProperty("window", window);
            return entry;
        }

        @Override public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) throws Exception {
            if (message instanceof CPacketClickWindow) {
                CPacketClickWindow packet = (CPacketClickWindow) message;
                JsonObject entry = entry("click", packet.getWindowId());
                entry.addProperty("slot", packet.getSlotId());
                entry.addProperty("button", packet.getUsedButton());
                entry.addProperty("action", packet.getActionNumber());
                entry.addProperty("mode", packet.getClickType().name());
                entry.add("clicked", NativeWorkbench.stack(packet.getClickedItem()));
                record(entry);
            } else if (message instanceof CPacketCloseWindow) {
                PacketBuffer bytes = new PacketBuffer(Unpooled.buffer(1));
                try {
                    ((CPacketCloseWindow) message).writePacketData(bytes);
                    record(entry("close", bytes.readUnsignedByte()));
                } finally { bytes.release(); }
            }
            super.write(ctx, message, promise);
        }

        @Override public void channelRead(ChannelHandlerContext ctx, Object message) throws Exception {
            if (message instanceof SPacketConfirmTransaction) {
                SPacketConfirmTransaction packet = (SPacketConfirmTransaction) message;
                JsonObject entry = entry("confirm", packet.getWindowId());
                entry.addProperty("action", packet.getActionNumber());
                entry.addProperty("accepted", packet.wasAccepted());
                record(entry);
            }
            super.channelRead(ctx, message);
        }
    }

    static void need(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("R91 honey workbench: " + message);
    }
}
