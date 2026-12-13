package local.rb112.r94calming;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiBrewingStand;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.player.inventory.ContainerLocalMenu;
import net.minecraft.inventory.ContainerBrewingStand;
import net.minecraft.inventory.IInventory;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.brewing.PotionBrewEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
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
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static local.rb112.r94calming.NativeBrewer.matches;
import static local.rb112.r94calming.NativeBrewer.state;

/** Opt-in witness run by the existing single-slot stock client host, not a launcher or a production mod. */
@Mod(modid = R94CalmingRuntime.ID, name = "RB R94 Calming Runtime Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight;required-after:jei")
@Mod.EventBusSubscriber(modid = R94CalmingRuntime.ID, value = Side.CLIENT)
public final class R94CalmingRuntime {
    static final String ID = "rbr94calmingruntime";
    private static final String PREFIX = "rb.r94CalmingRuntime.";
    private static final String RUN = System.getProperty(PREFIX + "run", "");
    private static final String WORLD = "rb112-r94-calming";
    private static final String LEASE = ".rb-r94-calming-runtime";
    private static final R94CalmingRuntime PROBE = new R94CalmingRuntime();
    private enum Phase { TITLE, JOIN, OPEN, BREW, JEI, EMPTY, CLOSE, STOP, DONE }

    private Phase phase = Phase.TITLE;
    private long deadline;
    private Path save, evidence;
    private IntegratedServer server;
    private NetworkManager connection;
    private WorldClient world;
    private UUID owner;
    private Future<NativeBrewer> opening;
    private volatile NativeBrewer brewer;
    private Future<?> action;
    private Future<Boolean> removed;
    private GuiBrewingStand gui;
    private ContainerBrewingStand container;
    private int index;
    private final JsonObject trace = new JsonObject();
    private final JsonArray cases = new JsonArray();
    private JsonObject runningDraw, finalDraw, jeiDraw;
    private LiveBrewingJei jei;
    private Throwable failure;
    private volatile boolean stopping, saved;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (RUN.isEmpty() || event.phase != TickEvent.Phase.END || PROBE.phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try { PROBE.tick(mc); }
        catch (Exception | AssertionError error) { PROBE.fail(mc, error); }
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        NativeBrewer active = PROBE.brewer;
        if (active == null || PROBE.stopping || event.world != active.world || event.phase != TickEvent.Phase.END) return;
        try { active.onTick(); }
        catch (RuntimeException error) { active.failure = error; }
    }

    @SubscribeEvent public static void brewed(PotionBrewEvent.Post event) {
        NativeBrewer active = PROBE.brewer;
        if (active != null && !PROBE.stopping) active.onPost(event);
    }

    @SubscribeEvent public static void worldSave(WorldEvent.Save event) {
        NativeBrewer active = PROBE.brewer;
        if (active != null && PROBE.stopping && event.getWorld() == active.world) PROBE.saved = true;
    }

    @SubscribeEvent public static void drawn(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (PROBE.phase != Phase.BREW && PROBE.phase != Phase.JEI) return;
        Minecraft mc = Minecraft.getMinecraft();
        try { PROBE.draw(mc, event.getGui()); }
        catch (Exception | AssertionError error) { PROBE.fail(mc, error); }
    }

    private void tick(Minecraft mc) throws Exception {
        if (phase == Phase.TITLE) {
            require(mc.world == null, "missed the fresh title screen");
            if (mc.currentScreen instanceof GuiMainMenu) arm(mc);
            return;
        }
        require(System.nanoTime() - deadline < 0, "timeout during " + phase + " (trial " + index + ')');
        if (phase == Phase.JOIN) {
            if (mc.world != null && mc.player != null && mc.player.ticksExisted > 25 && mc.currentScreen == null) join(mc);
            return;
        }
        if (phase == Phase.STOP) {
            if (mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning()
                    && connection != null && !connection.isChannelOpen()) finish(mc, true);
            return;
        }
        sameSession(mc);
        if (brewer != null && brewer.failure != null) throw brewer.failure;
        switch (phase) {
            case OPEN:
                if (!opening.isDone()) return;
                NativeBrewer nativeBrewer = opening.get();
                if (mc.currentScreen == null) return;
                require(mc.currentScreen.getClass() == GuiBrewingStand.class
                                && mc.player.openContainer.getClass() == ContainerBrewingStand.class,
                        "the real activation did not open a vanilla client brewing GUI/container");
                gui = (GuiBrewingStand) mc.currentScreen;
                container = (ContainerBrewingStand) mc.player.openContainer;
                brewer = nativeBrewer;
                if (!clientInventory(mc, true).isEmpty()) return;
                trace.addProperty("window", nativeBrewer.window);
                trace.addProperty("stand_pos", nativeBrewer.pos.toString());
                startTrial();
                break;
            case BREW:
                clientInventory(mc, true);
                if (!action.isDone()) return;
                action.get();
                NativeBrewer.Outcome result = brewer.outcome;
                if (result == null || result.index != index || finalDraw == null) return;
                require(!brewer.trials[index].brews || runningDraw != null, "native GUI never drew the active timer");
                if (runningDraw != null) result.record.add("client_running_draw", runningDraw);
                result.record.add("client_final_draw", finalDraw);
                cases.add(result.record);
                FMLLog.log.info("R94_CALMING_RUNTIME_TRIAL {} {}", RUN, brewer.trials[index].name);
                if (++index < brewer.trials.length) startTrial();
                else {
                    jei = new LiveBrewingJei(brewer.honey, gui);
                    trace.add("jei_queries", jei.queryAndOpen(mc));
                    enter(Phase.JEI, 10);
                }
                break;
            case JEI:
                clientInventory(mc, false);
                require(mc.currentScreen == jei.screen, "left the live JEI screen before its draw");
                if (jeiDraw == null) return;
                trace.add("jei_layout", jeiDraw);
                jei.screen.close();
                clientInventory(mc, true);
                action = server.addScheduledTask(brewer::empty);
                enter(Phase.EMPTY, 10);
                break;
            case EMPTY:
                if (!action.isDone()) return;
                action.get();
                if (!clientInventory(mc, true).isEmpty()) return;
                mc.player.closeScreen();
                enter(Phase.CLOSE, 10);
                break;
            case CLOSE:
                require(mc.currentScreen == null && mc.player.openContainer == mc.player.inventoryContainer,
                        "vanilla client did not close the stand");
                if (removed == null) removed = server.callFromMainThread(brewer::removeAfterClose);
                if (!removed.isDone()) return;
                if (!removed.get()) { removed = null; return; }
                trace.addProperty("closed_and_removed_fixture", true);
                stop();
                break;
            default: throw new AssertionError(phase);
        }
    }

    private void draw(Minecraft mc, GuiScreen screen) throws Exception {
        if (phase == Phase.JEI && screen == jei.screen && mc.currentScreen == screen && jeiDraw == null) {
            clientInventory(mc, false);
            jeiDraw = jei.drawnLayout();
        } else if (phase == Phase.BREW && screen == gui && mc.currentScreen == gui) {
            IInventory inv = clientInventory(mc, true);
            NativeBrewer.Trial trial = brewer.trials[index];
            int timer = inv.getField(0);
            if (trial.brews && runningDraw == null && timer > 0 && matches(inv, trial.before, timer, trial.fuel)) runningDraw = state(inv);
            NativeBrewer.Outcome result = brewer.outcome;
            if (finalDraw == null && result != null && result.index == index && matches(inv, trial.after, 0, trial.fuel)) finalDraw = state(inv);
        }
    }

    private void startTrial() {
        int trial = index;
        runningDraw = finalDraw = null;
        action = server.addScheduledTask(() -> brewer.seed(trial));
        enter(Phase.BREW, brewer.trials[trial].brews ? 40 : 10);
    }

    private IInventory clientInventory(Minecraft mc, boolean showStand) {
        require((!showStand || mc.currentScreen == gui) && gui.inventorySlots == container
                        && mc.player.openContainer == container && container.windowId == brewer.window
                        && container.inventorySlots.size() == 41 && mc.player.inventory.isEmpty()
                        && mc.player.inventory.getItemStack().isEmpty(), "changed native client stand/window or carried inventory");
        IInventory inv = container.getSlot(0).inventory;
        require(inv.getClass() == ContainerLocalMenu.class && inv.getSizeInventory() == 5,
                "client brewing inventory is not the native packet-backed menu");
        for (int i = 1; i < 5; i++) require(container.getSlot(i).inventory == inv, "client slot is not backed by the native menu");
        return inv;
    }

    private void join(Minecraft mc) {
        IntegratedServer candidate = mc.getIntegratedServer();
        require(candidate != null && WORLD.equals(candidate.getFolderName()) && !candidate.getPublic()
                && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel(), "not the owned integrated save");
        server = candidate;
        connection = mc.getConnection().getNetworkManager();
        world = mc.world;
        owner = mc.player.getUniqueID();
        sameSession(mc);
        trace.addProperty("player", owner.toString());
        opening = server.callFromMainThread(() -> new NativeBrewer(server, owner, save));
        enter(Phase.OPEN, 15);
    }

    private void sameSession(Minecraft mc) {
        require(mc.getIntegratedServer() == server && !server.getPublic() && mc.world == world && mc.player != null
                        && mc.player.isEntityAlive() && mc.player.dimension == 0 && !mc.player.isCreative() && !mc.player.isSpectator()
                        && mc.player.getUniqueID().equals(owner) && !mc.isGamePaused() && mc.getConnection() != null
                        && mc.getConnection().getNetworkManager() == connection && connection.isLocalChannel() && connection.isChannelOpen(),
                "lost the private unpaused integrated client session");
    }

    private void arm(Minecraft mc) throws Exception {
        require(RUN.matches("[0-9a-f]{32}") && "1.8.0_202".equals(System.getProperty("java.version"))
                        && "64".equals(System.getProperty("sun.arch.data.model")) && !FMLLaunchHandler.isDeobfuscatedEnvironment()
                        && "14.23.5.2859".equals(ForgeVersion.getVersion()), "need the pinned stock Forge 2859 / Java 8u202 host");
        Path profile = mc.mcDataDir.toPath().toAbsolutePath().normalize();
        require(profile.equals(profile.toRealPath()) && profile.equals(Paths.get(System.getProperty(PREFIX + "profile", "")))
                        && profile.endsWith(Paths.get("work", "forge-validation", "run", "rb-active-instance", "client")),
                "not the canonical single-slot client profile");
        Path marker = profile.resolve(LEASE);
        require(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && Files.size(marker) == 33
                        && (RUN + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)), "bad opt-in marker");
        Path saves = profile.resolve("saves");
        save = saves.resolve(WORLD);
        require((!Files.exists(saves, LinkOption.NOFOLLOW_LINKS) || saves.equals(saves.toRealPath()))
                        && !Files.exists(save, LinkOption.NOFOLLOW_LINKS), "refusing an existing or redirected test save");
        Properties pins = new Properties();
        try (InputStream file = R94CalmingRuntime.class.getResourceAsStream("input-pins.properties")) {
            require(file != null, "missing frozen sidecar inputs");
            pins.load(file);
        }
        JsonObject hashes = new JsonObject();
        hashes.addProperty("port", checkJar(profile, "resourcefulbees", "resourcefulbees-port.jar", pins.getProperty("port")));
        hashes.addProperty("ffd", checkJar(profile, "farmers_future_delight", "farmers-future-delight-9983436.jar", pins.getProperty("ffd")));
        hashes.addProperty("jei", checkJar(profile, "jei", "jei_1.12.2-4.16.1.1013.jar", pins.getProperty("jei")));
        hashes.addProperty("probe", checkJar(profile, ID, "rb-r94-calming-runtime-srg.jar", System.getProperty(PREFIX + "probeSha")));
        Path scratch = profile.getParent().getParent().getParent().resolve("tmp/r94-calming-runtime");
        require(scratch.getParent().equals(scratch.getParent().toRealPath()), "redirected validation tmp");
        if (!Files.exists(scratch, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(scratch);
        require(scratch.equals(scratch.toRealPath()), "redirected R94 smoke scratch");
        evidence = Files.createDirectory(scratch.resolve("native-" + RUN));
        trace.add("inputs_sha256", hashes);
        trace.addProperty("schema", "rb-r94-calming-runtime/v1");
        trace.addProperty("run", RUN);
        trace.addProperty("world", WORLD);
        trace.addProperty("forge", ForgeVersion.getVersion());
        trace.addProperty("java", System.getProperty("java.version"));
        trace.add("trials", cases);
        FMLLog.log.info("R94_CALMING_RUNTIME_ARMED {} {}", RUN, WORLD);
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.renderDistanceChunks = 4;
        enter(Phase.JOIN, 90);
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(941122L, GameType.SURVIVAL, false, false, WorldType.FLAT));
    }

    private static String checkJar(Path profile, String id, String file, String expectedSha) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        Path jar = profile.resolve("mods").resolve(file);
        require(expectedSha != null && expectedSha.matches("[0-9a-f]{64}") && mod != null
                        && jar.equals(jar.toRealPath()) && jar.equals(mod.getSource().toPath().toRealPath()), "wrong staged mod " + id);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream data = Files.newInputStream(jar)) {
            byte[] buffer = new byte[64 * 1024];
            for (int n; (n = data.read(buffer)) != -1;) sha.update(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : sha.digest()) hex.append(String.format(Locale.ROOT, "%02x", value & 255));
        require(expectedSha.contentEquals(hex), "SHA-256 mismatch for " + id);
        return hex.toString();
    }

    private void enter(Phase next, int seconds) {
        phase = next;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }

    private void stop() {
        enter(Phase.STOP, 35);
        server.addScheduledTask(() -> { stopping = true; server.initiateShutdown(); });
    }

    private void fail(Minecraft mc, Throwable error) {
        FMLLog.log.error("R94_CALMING_RUNTIME_FAILED " + RUN + " " + phase, error);
        if (failure == null) {
            failure = error;
            trace.addProperty("failed_phase", phase.name());
            trace.addProperty("error", error.toString());
            if (phase != Phase.STOP && server != null && mc.getIntegratedServer() == server && !server.getPublic()) {
                stop();
                return;
            }
        }
        finish(mc, false);
    }

    private void finish(Minecraft mc, boolean detached) {
        phase = Phase.DONE;
        if (evidence == null) return; // Wrong lease: do not close an unrelated client.
        boolean complete = failure == null && detached && saved && brewer != null && cases.size() == brewer.trials.length && jeiDraw != null
                && trace.has("closed_and_removed_fixture");
        trace.addProperty("detached", detached);
        trace.addProperty("save_event", saved);
        trace.addProperty("status", complete ? "COMPLETE" : "FAILED");
        try {
            Files.write(evidence.resolve("trace.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(trace) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            FMLLog.log.info("R94_CALMING_RUNTIME_{} {} {}", complete ? "COMPLETE" : "FAILED", RUN, evidence);
        } catch (Exception error) { FMLLog.log.error("Could not write the native R94 trace", error); }
        if (mc.world == null || (server != null && mc.getIntegratedServer() == server && !server.getPublic())) mc.shutdown();
    }

    static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException(reason);
    }
}
