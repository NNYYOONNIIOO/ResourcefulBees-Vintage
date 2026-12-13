package local.rb112.r89;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraft.world.storage.loot.LootTableList;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = R89CraftingTagProbe.MOD, name = "RB R89 Native Crafting Tag Witness", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = R89CraftingTagProbe.MOD, value = Side.CLIENT)
public final class R89CraftingTagProbe {
    static final String MOD = "rbr89craftingtagsmoke";
    private static final String KEY = "rb.r89CraftingTag.", NONCE = System.getProperty(KEY + "run", "");
    private static final boolean ENABLED = Boolean.getBoolean(KEY + "enabled");
    private static final boolean CHAINS = Boolean.getBoolean(KEY + "chains");
    private static final Path SLOT = Paths.get("D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance");
    private static final String WORLD = "rb112-r89-crafting-tag", TRACE_NAME = "r89-crafting-tag-trace.json";
    private static final String SCHEMA = "rb-r89-crafting-tag-trace/v3";
    private static final String REJECTED = "Resourceful Bees kept the previous server resources:";
    private static final String PROBLEM = "Unresolved or cyclic reference #rb_r89:missing_required in #rb_r89:zzz_invalid";
    private static final String INVALID_PATH = "data/rb_r89/tags/item/zzz_invalid.json";
    private static final long SEED = 89011202L;
    private static final int REJECT_CLIENT_TICKS = 40;
    private static final String[] STAGES = {"baseline", "replace", "empty", "retained"};
    private static final String[] PACKS = {"00-r89-baseline.zip", "10-r89-replace.zip", "20-r89-empty.zip", "30-r89-invalid.zip"};
    private static final JsonObject TRACE = new JsonObject();
    private static final JsonArray STAGE_ROWS = new JsonArray(), RELOADS = new JsonArray();
    private enum Phase { MENU, JOIN, STAGE_SERVER, STAGE_CLIENT, RELOAD_SERVER, RELOAD_CLIENT, STOP, DONE }
    private static Phase phase = Phase.MENU;
    private static Path profile, packs;
    private static IntegratedServer server;
    private static UUID owner;
    private static R89Resources resources;
    private static R89Workbench bench; // Only read and used on the server (including the craft-event callback).
    private static ContainerWorkbench clientTable;
    private static Future<Stage> stageTask;
    private static Future<Reload> reloadTask;
    private static Stage stage;
    private static Reload reload;
    private static long deadline;
    private static int clientTick, rejectTick;
    private static volatile boolean armed, closing;
    private static volatile R89Resources.WireTap wire;
    private static volatile Throwable failure;
    private static volatile int saves;
    private static boolean measured;

    @SubscribeEvent public static void connected(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        NetworkManager manager = event.getManager();
        if (!armed || !manager.isLocalChannel()) return;
        try {
            require(wire == null, "second client connection in one native witness");
            wire = new R89Resources.WireTap(manager, CHAINS);
        } catch (RuntimeException error) {
            failure = error; // Do not interrupt the production handshake.
        }
    }

    @SubscribeEvent public static void crafted(PlayerEvent.ItemCraftedEvent event) {
        if (event.player instanceof EntityPlayerMP && bench != null) bench.crafted(event);
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (closing && event.getWorld() == server.getWorld(0)) saves++;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        clientTick++;
        try {
            if (phase == Phase.STOP) {
                require(System.nanoTime() < deadline, "timeout waiting for integrated server shutdown");
                if (server != null && !server.isServerStopped()) return;
                if (mc.world != null) mc.world.sendQuittingDisconnectingPacket();
                mc.loadWorld(null);
                mc.displayGuiScreen(new GuiMainMenu());
                finish(mc, mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning()
                        && wire != null && !wire.manager.isChannelOpen());
            } else if (phase == Phase.MENU) {
                if (mc.currentScreen instanceof GuiMainMenu) start(mc);
            } else {
                if (failure != null) throw new IllegalStateException("asynchronous observation failed", failure);
                require(System.nanoTime() < deadline, "timeout in " + phase + " (stage " + STAGE_ROWS.size() + ")");
                advance(mc);
            }
        } catch (Exception | AssertionError error) {
            failure = error;
            FMLLog.log.error("R89 native workbench witness: " + phase, error);
            if (profile == null) phase = Phase.DONE; // Never close a foreign client.
            else if (phase == Phase.STOP) finish(mc, false);
            else stop(mc);
        }
    }

    private static void start(Minecraft mc) throws Exception {
        profile = ownedProfile(mc);
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "wrong stock Forge");
        require("1.8.0_202".equals(System.getProperty("java.version")) && "64".equals(System.getProperty("sun.arch.data.model")),
                "wrong stock Java runtime");
        String ffd = checkMod("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
        checkMod("resourcefulbees", "resourcefulbees-port.jar", null);
        checkMod(MOD, "rb-r89-crafting-tag-srg.jar", null);
        packs = profile.resolve("saves").resolve(WORLD).resolve("datapacks");
        checkPackStack(0);
        resources = new R89Resources(CHAINS);
        TRACE.addProperty("schema", SCHEMA);
        TRACE.addProperty("run", NONCE);
        TRACE.addProperty("chains", CHAINS);
        TRACE.addProperty("world", WORLD);
        TRACE.addProperty("seed", SEED);
        TRACE.addProperty("forge", ForgeVersion.getVersion());
        TRACE.addProperty("ffd", ffd);
        TRACE.add("stages", STAGE_ROWS);
        TRACE.add("reloads", RELOADS);
        mc.gameSettings.pauseOnLostFocus = false;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(200);
        phase = Phase.JOIN;
        armed = true;
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
    }

    private static void advance(Minecraft mc) throws Exception {
        switch (phase) {
            case JOIN:
                if (mc.player == null || mc.world == null || mc.player.ticksExisted <= 20) return;
                server = mc.getIntegratedServer();
                require(server != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel()
                        && !mc.player.isCreative() && !mc.player.isSpectator(), "not an integrated survival client");
                require(wire != null && wire.manager == mc.getConnection().getNetworkManager(), "missed the initial client PLAY tap");
                owner = mc.player.getUniqueID();
                TRACE.addProperty("transport", "integrated-local");
                TRACE.addProperty("player", owner.toString());
                measure(0);
                break;
            case STAGE_SERVER:
                if (!stageTask.isDone()) return;
                stage = stageTask.get();
                if (stage.denied != null) reload.row.getAsJsonObject("open").add("denied", stage.denied);
                phase = Phase.STAGE_CLIENT;
                break;
            case STAGE_CLIENT: {
                JsonObject sample = resources.observeClient(mc, wire, stage.resources, clientTick);
                JsonObject held = clientOpen(mc);
                if (sample == null || !stage.open.equals(held)) return;
                stage.row.getAsJsonObject("open").add("client", held);
                if (stage.index == 3) sample.addProperty("ticks_after_reject", clientTick - rejectTick);
                stage.row.add("client", sample);
                STAGE_ROWS.add(stage.row);
                if (stage.index == STAGES.length - 1) {
                    measured = true;
                    stop(mc);
                } else {
                    Stage previous = stage;
                    reloadTask = server.callFromMainThread(() -> command(previous));
                    phase = Phase.RELOAD_SERVER;
                }
                break;
            }
            case RELOAD_SERVER:
                if (!reloadTask.isDone()) return;
                reload = reloadTask.get();
                RELOADS.add(reload.row);
                if (reload.index == 3) rejectTick = clientTick;
                phase = Phase.RELOAD_CLIENT;
                break;
            case RELOAD_CLIENT: {
                // The untouched server matrix remains in place while both the view and slot packets are installed.
                JsonObject view = resources.observeClient(mc, wire, reload.resources, clientTick);
                JsonObject held = clientOpen(mc);
                if (view == null || !reload.open.equals(held)
                        || (reload.index == 3 && clientTick - rejectTick < REJECT_CLIENT_TICKS)) return;
                reload.row.getAsJsonObject("open").add("client_after", held);
                measure(reload.index);
                break;
            }
            default: throw new AssertionError("unexpected probe phase " + phase);
        }
    }

    private static void measure(int index) {
        Reload previous = reload;
        stageTask = server.callFromMainThread(() -> {
            WorldServer world = server.getWorld(0);
            EntityPlayerMP player = playerIn(world);
            JsonObject denied = null;
            if (index == 0) {
                bench = new R89Workbench(world, player);
            } else {
                require(previous.open.equals(bench.open()), "untouched workbench changed before trial inputs");
                // Do not click, refill or force a slot resync until both logical sides saw the unchanged matrix.
                denied = bench.denyStalePickup();
                require(previous.open.equals(bench.open()), "denied click changed the held workbench");
            }
            R89Resources.Server actual = resources.observeServer(server, index);
            if (previous != null) require(previous.resources.digest.equals(actual.digest), "publication moved between command and trials");
            JsonObject row = new JsonObject();
            row.addProperty("name", STAGES[index]);
            row.addProperty("server_tick", world.getTotalWorldTime());
            row.add("packs", checkPackStack(index));
            row.addProperty("server_snapshot", actual.epoch);
            row.add("server_wax", actual.wax);
            if (CHAINS) row.add("server_chains", actual.chains);
            row.addProperty("server_packet_sha256", actual.digest);
            row.add("recipe_refs", bench.recipeRefs(CHAINS));
            row.add("bench", bench.observe(index, CHAINS));
            JsonObject held = bench.open();
            JsonObject open = new JsonObject();
            open.add("server", held);
            row.add("open", open);
            return new Stage(index, row, held, denied, actual);
        });
        phase = Phase.STAGE_SERVER;
    }

    private static Reload command(Stage previous) throws Exception {
        WorldServer world = server.getWorld(0);
        playerIn(world);
        int index = previous.index + 1;
        JsonObject before = bench.open();
        require(previous.open.equals(before), "held workbench changed before /reload");
        checkPackStack(index - 1);
        Files.write(packs.resolve(PACKS[index]), embeddedPack(index), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        checkPackStack(index);
        LootTable loot = world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
        ReloadSender sender = new ReloadSender(world);
        long tick = world.getTotalWorldTime();
        int count = server.getCommandManager().executeCommand(sender, "/reload");
        // Crucially, read the original result before any trial or matrix callback by the probe.
        JsonObject after = bench.open();
        require(before.get("window").equals(after.get("window")) && before.get("grid").equals(after.get("grid"))
                && after.get("result").isJsonNull(), "native /reload left a stale result or changed the original matrix: " + after);
        boolean refreshed = loot != world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
        boolean accepted = index < 3;
        require(refreshed == accepted && (accepted ? count == 1 && sender.diagnostic.isEmpty()
                : sender.diagnostic.startsWith(REJECTED) && sender.diagnostic.contains(PROBLEM)
                && sender.diagnostic.contains(PACKS[index]) && sender.diagnostic.contains(INVALID_PATH)),
                "wrong native /reload outcome: " + sender.diagnostic);
        R89Resources.Server actual = resources.observeServer(server, index);
        require(actual.digest.equals(previous.resources.digest) != accepted, "server packet digest did not track commit/rollback");
        JsonObject open = new JsonObject();
        open.add("before", before);
        open.add("after", after);
        JsonObject row = new JsonObject();
        row.addProperty("pack", PACKS[index]);
        row.addProperty("tick", tick);
        row.addProperty("command_count", count);
        row.addProperty("vanilla_loot_refreshed", refreshed);
        row.addProperty("diagnostic", sender.diagnostic);
        row.add("open", open);
        return new Reload(index, row, after, actual);
    }

    private static EntityPlayerMP playerIn(WorldServer world) {
        require(server.isCallingFromMinecraftThread() && world != null && !world.isRemote, "not a native server sample");
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
        require(player != null && player.world == world && player.connection.getNetworkManager().isLocalChannel(),
                "lost the same local survival player");
        return player;
    }

    private static JsonObject clientOpen(Minecraft mc) {
        require(mc.player != null && mc.world != null && mc.world.isRemote, "lost the client world");
        if (clientTable == null && !(mc.player.openContainer instanceof ContainerWorkbench)) return null;
        if (clientTable == null) clientTable = (ContainerWorkbench) mc.player.openContainer;
        require(mc.player.openContainer == clientTable && mc.currentScreen instanceof GuiCrafting, "lost the original vanilla GUI");
        return R89Workbench.open(clientTable);
    }

    private static void stop(Minecraft mc) {
        phase = Phase.STOP;
        armed = false;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35);
        if (server == null) server = mc.getIntegratedServer();
        if (server == null) { finish(mc, false); return; }
        mc.displayGuiScreen(null);
        server.addScheduledTask(() -> { closing = true; server.initiateShutdown(); });
    }

    private static void finish(Minecraft mc, boolean detached) {
        phase = Phase.DONE;
        boolean complete = measured && detached && saves > 0 && failure == null;
        JsonArray close = new JsonArray();
        close.add(saves);
        close.add(detached);
        TRACE.add("close", close);
        TRACE.addProperty("status", complete ? "COMPLETE" : "FAIL");
        if (!complete) TRACE.addProperty("error", failure == null ? "missing measurement/save/detach" : failure.toString());
        try {
            require(profile.equals(profile.toRealPath()), "private profile redirected before result");
            Files.write(profile.resolve(TRACE_NAME), (new GsonBuilder().serializeNulls().create().toJson(TRACE) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException | RuntimeException error) {
            FMLLog.log.error("Could not write the R89 witness trace", error);
        }
        mc.shutdown();
    }

    private static Path ownedProfile(Minecraft mc) throws IOException {
        Path stated = Paths.get(System.getProperty(KEY + "profile", ""));
        Path expected = SLOT.resolve("client").toAbsolutePath().normalize();
        Path path = mc.mcDataDir.toPath().toRealPath();
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && NONCE.matches("[0-9a-f]{32}")
                && stated.isAbsolute() && path.equals(expected) && path.equals(stated.normalize()), "not the authorized stock profile");
        Path marker = path.resolve(".rb-r89-crafting-tag");
        require(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && marker.toRealPath().equals(marker)
                && Files.size(marker) == 33 && (NONCE + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))
                && Files.notExists(path.resolve(TRACE_NAME), LinkOption.NOFOLLOW_LINKS), "missing lease or prior trace exists");
        Path saves = path.resolve("saves"), world = saves.resolve(WORLD);
        require(saves.toRealPath().equals(saves) && world.toRealPath().equals(world), "world root redirected");
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(world)) {
            int count = 0;
            for (Path entry : entries) {
                require(entry.equals(world.resolve("datapacks")), "expected no save data before launch");
                count++;
            }
            require(count == 1, "expected the staged baseline directory");
        }
        return path;
    }

    private static String checkMod(String id, String file, String version) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        Path path = profile.resolve("mods").resolve(file);
        require(mod != null && (version == null || version.equals(mod.getVersion())) && path.equals(path.toRealPath())
                && path.equals(mod.getSource().toPath().toRealPath()), "wrong loaded mod file or version: " + id);
        return mod.getVersion();
    }

    private static JsonArray checkPackStack(int index) throws IOException {
        require(packs.toRealPath().equals(packs), "world pack directory redirected");
        Set<Path> names = new HashSet<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(packs)) {
            for (Path entry : entries) names.add(entry);
        }
        JsonArray ordered = new JsonArray();
        for (int i = 0; i <= index; i++) {
            Path file = packs.resolve(PACKS[i]);
            byte[] expected = embeddedPack(i);
            require(names.remove(file) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.equals(file.toRealPath())
                    && Files.size(file) == expected.length && Arrays.equals(Files.readAllBytes(file), expected),
                    "missing, redirected or changed pack: " + PACKS[i]);
            ordered.add(PACKS[i]);
        }
        require(names.isEmpty(), "foreign pack in private world");
        return ordered;
    }

    private static byte[] embeddedPack(int index) throws IOException {
        String directory = CHAINS && (index == 1 || index == 3) ? "chain-packs/" : "packs/";
        try (InputStream input = R89CraftingTagProbe.class.getResourceAsStream(directory + PACKS[index]);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            require(input != null, "sidecar missing embedded " + PACKS[index]);
            byte[] buffer = new byte[1024];
            for (int n; (n = input.read(buffer)) != -1;) {
                require(bytes.size() + n <= 32 * 1024, "oversize fixture pack");
                bytes.write(buffer, 0, n);
            }
            return bytes.toByteArray();
        }
    }

    private static final class ReloadSender implements ICommandSender {
        final WorldServer world;
        String diagnostic = "";
        ReloadSender(WorldServer world) { this.world = world; }
        @Override public String getName() { return "R89CraftingTagWitness"; }
        @Override public boolean canUseCommand(int level, String command) { return server.canUseCommand(level, command); }
        @Override public World getEntityWorld() { return world; }
        @Override public MinecraftServer getServer() { return server; }
        @Override public void sendMessage(ITextComponent message) {
            String text = message.getUnformattedText();
            if (text.startsWith(REJECTED)) diagnostic = text;
            server.sendMessage(message);
        }
    }

    private static final class Stage {
        final int index;
        final JsonObject row, open, denied;
        final R89Resources.Server resources;
        Stage(int index, JsonObject row, JsonObject open, JsonObject denied, R89Resources.Server resources) {
            this.index = index;
            this.row = row;
            this.open = open;
            this.denied = denied;
            this.resources = resources;
        }
    }

    private static final class Reload {
        final int index;
        final JsonObject row, open;
        final R89Resources.Server resources;
        Reload(int index, JsonObject row, JsonObject open, R89Resources.Server resources) {
            this.index = index;
            this.row = row;
            this.open = open;
            this.resources = resources;
        }
    }

    static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("R89 crafting tag witness: " + detail);
    }
}
