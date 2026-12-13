package local.rb112.r72;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import javax.imageio.ImageIO;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Independent server fixtures and sequential GUI witnesses in one pinned Forge world. */
@Mod(modid = R72Probe.ID, name = "RB R72 Parity Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight;required-after:jei")
@Mod.EventBusSubscriber(modid = R72Probe.ID, value = Side.CLIENT)
public final class R72Probe {
    static final String ID = "rbr72parityprobe";
    private static final String KEY = "rb.r72Parity.", NONCE = System.getProperty(KEY + "run", "");
    private static final String WORLD = "rb112-r72-parity";
    private static final long SEED = 9983436L;
    private static final int NATIVE_END = 400, CLIENT_LIMIT = 240, SITE_RISE = 4, SITE_RADIUS = 6;
    private static final int WIDTH = 1024, HEIGHT = 768;
    private static final ResourceLocation VANILLA_LOOT = new ResourceLocation("minecraft", "chests/simple_dungeon");
    private static final String[] LANES = {"courier", "centrifuge", "beebox", "apiary", "honeypot", "beepedia", "locator", "hivebreak"};
    private static final String[] CLIENT_LANES = {"centrifuge", "beepedia"};
    private static final int[][] SITES = {{0, -36}, {0, 20}, {-20, -12}, {20, -12}, {-20, 8}, {0, 0}, {20, 8}, {-20, 28}};
    private static final String[][] MODS = {{"resourcefulbees", "resourcefulbees-port.jar"},
            {"farmers_future_delight", "farmers-future-delight-9983436.jar"},
            {"jei", "jei_1.12.2-4.16.1.1013.jar"}, {ID, "rb-r72-parity.jar"}};

    // Profile, owner and lane selection are published to the server thread via server.
    private static Path profile;
    private static UUID owner;
    private static final List<String> selected = new ArrayList<>();
    private static final List<String> clientLanes = new ArrayList<>();
    private static long deadline;
    private static boolean finished;
    private static volatile IntegratedServer server;
    private static volatile String failure;
    private static volatile JsonObject serverProof;
    private static Run active; // server thread only
    private static final JsonObject clientProof = new JsonObject();
    private static int clientIndex, clientTicks, renderWait;
    private static Method clientTick;
    private static GuiScreen pendingScreen;
    private static JsonObject pendingEvidence;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (mc.currentScreen instanceof GuiMainMenu) startClient(mc);
                return;
            }
            if (failure != null) { finish(mc, failure); return; }
            check(System.nanoTime() < deadline, "Timed out waiting for native ticks or GUI evidence");
            if (server == null && mc.player != null && mc.world != null && mc.currentScreen == null && mc.player.ticksExisted >= 25) {
                IntegratedServer joined = mc.getIntegratedServer();
                check(joined != null && mc.getConnection().getNetworkManager().isLocalChannel(), "Expected integrated local channel");
                owner = mc.player.getUniqueID();
                server = joined;
            }
            if (serverProof != null) runClientLane(mc);
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R72 parity] client failed", problem);
            if (profile == null) { finished = true; mc.shutdown(); }
            else finish(mc, problem.toString());
        }
    }

    private static void startClient(Minecraft mc) throws Exception {
        Path candidate = mc.mcDataDir.toPath().toRealPath();
        check(candidate.equals(Paths.get(System.getProperty(KEY + "profile", ""))) && NONCE.matches("[0-9a-f]{32}")
                && "rb-active-instance".equals(candidate.getParent().getFileName().toString()), "Unexpected private profile");
        Path marker = candidate.resolve(".rb-r72-parity");
        check(Files.size(marker) == 33 && (NONCE + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))
                && !Files.exists(candidate.resolve("saves").resolve(WORLD)), "Expected an owned, fresh profile");
        profile = candidate;
        check("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong runtime");
        for (String[] item : MODS) {
            ModContainer mod = Loader.instance().getIndexedModList().get(item[0]);
            check(mod != null && Files.isSameFile(mod.getSource().toPath(), profile.resolve("mods").resolve(item[1]))
                    && (!"farmers_future_delight".equals(item[0]) || "1.7.1".equals(mod.getVersion()))
                    && (!"jei".equals(item[0]) || "4.16.1.1013".equals(mod.getVersion())), "Wrong loaded mod " + item[0]);
        }
        String[] requested = System.getProperty(KEY + "lanes", "").split(",", -1);
        Set<String> unique = new LinkedHashSet<>(Arrays.asList(requested));
        check(requested.length == unique.size() && Arrays.asList(LANES).containsAll(unique), "Unknown or duplicate lane: " + unique);
        for (String lane : LANES) if (unique.contains(lane)) selected.add(lane);
        for (String lane : CLIENT_LANES) if (unique.contains(lane)) clientLanes.add(lane);
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(300);
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.renderDistanceChunks = 4;
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
    }

    private static void runClientLane(Minecraft mc) {
        if (clientIndex == clientLanes.size()) { finish(mc, null); return; }
        if (pendingEvidence != null) return; // Wait for the render thread to complete the frame.
        String name = clientLanes.get(clientIndex);
        try {
            check(mc.player != null && mc.world != null && mc.getIntegratedServer() == server, "Lost the integrated client");
            check(clientTicks < CLIENT_LIMIT, "No real screen observation within " + CLIENT_LIMIT + " client ticks");
            if (clientTick == null) clientTick = laneType(name, "Client").getMethod("tick", Minecraft.class, int.class);
            Object evidence = clientTick.invoke(null, mc, clientTicks++);
            if (evidence == null) return;
            check(evidence instanceof JsonObject && ((JsonObject) evidence).size() > 0 && mc.currentScreen != null,
                    "Expected evidence from an open native screen: " + name);
            pendingScreen = mc.currentScreen;
            pendingEvidence = (JsonObject) evidence;
            renderWait = 0;
        } catch (Exception | LinkageError | AssertionError problem) {
            clientProof.add(name, failed(name, clientTicks, problem));
            nextClientLane(mc);
        }
    }

    @SubscribeEvent public static void render(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || pendingEvidence == null || finished || ++renderWait < 2) return;
        Minecraft mc = Minecraft.getMinecraft();
        String name = clientLanes.get(clientIndex);
        try {
            check(mc.currentScreen == pendingScreen && mc.displayWidth == WIDTH && mc.displayHeight == HEIGHT
                    && mc.getFramebuffer().framebufferWidth == WIDTH && mc.getFramebuffer().framebufferHeight == HEIGHT,
                    "Native screen/framebuffer changed before capture: " + name);
            String filename = "r72-" + name + ".png";
            try (OutputStream out = Files.newOutputStream(profile.resolve(filename), StandardOpenOption.CREATE_NEW)) {
                check(ImageIO.write(ScreenShotHelper.createScreenshot(WIDTH, HEIGHT, mc.getFramebuffer()), "png", out), "No PNG encoder");
            }
            JsonObject row = passed(pendingEvidence);
            row.addProperty("screen", pendingScreen.getClass().getName());
            row.addProperty("screenshot", filename);
            row.addProperty("client_ticks", clientTicks);
            clientProof.add(name, row);
        } catch (Exception | LinkageError | AssertionError problem) {
            clientProof.add(name, failed(name, clientTicks, problem));
        }
        nextClientLane(mc);
    }

    private static void nextClientLane(Minecraft mc) {
        mc.displayGuiScreen(null);
        clientIndex++;
        clientTicks = 0;
        clientTick = null;
        pendingScreen = null;
        pendingEvidence = null;
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        IntegratedServer joined = server;
        if (joined == null || failure != null || serverProof != null || event.side != Side.SERVER || event.phase != TickEvent.Phase.END
                || !(event.world instanceof WorldServer) || event.world.provider.getDimension() != 0
                || event.world.getMinecraftServer() != joined) return;
        try {
            WorldServer world = (WorldServer) event.world;
            EntityPlayerMP player = joined.getPlayerList().getPlayerByUUID(owner);
            check(player != null && player.world == world && joined.getCurrentPlayerCount() == 1
                    && player.interactionManager.getGameType() == GameType.SURVIVAL && world.getWorldType() == WorldType.FLAT
                    && world.getSeed() == SEED && Files.isSameFile(world.getSaveHandler().getWorldDirectory().toPath(),
                    profile.resolve("saves").resolve(WORLD)), "Unexpected world/player");
            if (active == null) {
                BlockPos origin = player.getPosition().up(SITE_RISE);
                if (loadedSites(world, origin)) active = new Run(world, player, origin);
            } else active.tick(world, player);
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R72 parity] server failed", problem);
            failure = problem.toString();
        }
    }

    private static BlockPos site(BlockPos origin, String name) {
        int[] offset = SITES[Arrays.asList(LANES).indexOf(name)];
        return origin.add(offset[0], 0, offset[1]);
    }

    private static boolean loadedSites(WorldServer world, BlockPos origin) {
        for (String name : selected) {
            BlockPos center = site(origin, name);
            for (int dx : new int[]{-SITE_RADIUS, SITE_RADIUS}) for (int dz : new int[]{-SITE_RADIUS, SITE_RADIUS})
                if (!world.isBlockLoaded(center.add(dx, 0, dz), false)) return false;
        }
        return true;
    }

    private static void prepareFloor(WorldServer world, BlockPos center) {
        for (int dx = -SITE_RADIUS; dx <= SITE_RADIUS; dx++) for (int dz = -SITE_RADIUS; dz <= SITE_RADIUS; dz++) {
            BlockPos base = center.add(dx, 0, dz);
            check(world.isBlockLoaded(base, false) && world.isAirBlock(base) && world.isAirBlock(base.down()),
                    "Expected clear fixture area at " + base + ": " + world.getBlockState(base));
        }
        for (int dx = -SITE_RADIUS; dx <= SITE_RADIUS; dx++) for (int dz = -SITE_RADIUS; dz <= SITE_RADIUS; dz++)
            check(world.setBlockState(center.add(dx, -1, dz), Blocks.STONE.getDefaultState(), 2), "Cannot prepare floor at " + center);
    }

    private static Class<?> laneType(String name, String suffix) throws ClassNotFoundException {
        return Class.forName("local.rb112.r72.R72" + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1) + suffix);
    }

    private static JsonObject passed(JsonObject evidence) {
        JsonObject row = new JsonObject();
        row.addProperty("status", "PASS");
        row.add("evidence", evidence);
        return row;
    }

    private static JsonObject failed(String name, int offset, Throwable problem) {
        Throwable cause = problem instanceof InvocationTargetException ? problem.getCause() : problem;
        FMLLog.log.error("[R72 parity] " + name + " failed at +" + offset, cause);
        JsonObject row = new JsonObject();
        row.addProperty("status", "FAIL");
        row.addProperty("offset", offset);
        row.addProperty("error", cause.toString());
        return row;
    }

    private static void finish(Minecraft mc, String error) {
        if (finished) return;
        finished = true;
        try {
            JsonObject proof = new JsonObject();
            proof.addProperty("schema", "rb-r72-parity/v1");
            proof.addProperty("run", NONCE);
            proof.addProperty("status", error == null ? "COMPLETE" : "FAIL");
            if (serverProof != null) proof.add("server", serverProof);
            proof.add("client", clientProof);
            if (error != null) proof.addProperty("error", error);
            Files.write(profile.resolve("r72-parity-proof.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(proof) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception problem) {
            FMLLog.log.error("[R72 parity] cannot archive result", problem);
        } finally {
            mc.shutdown();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("[R72 parity] " + message);
    }

    private static final class Run {
        final EntityPlayerMP owner;
        final long start;
        long previous;
        final Map<String, Lane> lanes = new LinkedHashMap<>();

        Run(WorldServer world, EntityPlayerMP player, BlockPos origin) throws Exception {
            owner = player;
            start = previous = world.getTotalWorldTime();
            check(player.inventory.isEmpty(), "Expected empty survival inventory");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.setWorldTime(6000);
            Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/rbr72-parity");
            Files.createDirectories(pack.getParent());
            Files.createDirectory(pack);
            Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1,\"description\":\"R72 parity\"}}\n"
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            for (String name : selected) {
                Lane lane = new Lane(name);
                lanes.put(name, lane);
                lane.fixtures(pack);
            }
            LootTable before = world.getLootTableManager().getLootTableFromLocation(VANILLA_LOOT);
            check(world.getMinecraftServer().getCommandManager().executeCommand(world.getMinecraftServer(), "/reload") == 1
                    && world.getLootTableManager().getLootTableFromLocation(VANILLA_LOOT) != before, "Native /reload did not complete");
            for (String name : selected) prepareFloor(world, site(origin, name));
            for (Lane lane : lanes.values()) lane.start(world, player, site(origin, lane.name));
        }

        void tick(WorldServer world, EntityPlayerMP player) {
            long now = world.getTotalWorldTime();
            check(owner == player && now == previous + 1, "Nonconsecutive native ticks or owner changed");
            previous = now;
            int offset = (int) (now - start);
            for (Lane lane : lanes.values()) lane.tick(offset);
            if (offset != NATIVE_END) return;
            JsonObject rows = new JsonObject();
            for (Lane lane : lanes.values()) rows.add(lane.name, lane.capture());
            JsonObject result = new JsonObject();
            result.addProperty("world", WORLD);
            result.addProperty("seed", SEED);
            result.addProperty("player", player.getUniqueID().toString());
            result.addProperty("transport", "integrated_local_channel");
            result.addProperty("terrain", "prepared_stone_platforms");
            result.addProperty("start_tick", start);
            result.addProperty("end_tick", now);
            result.addProperty("native_reload_tick", start);
            result.addProperty("vanilla_loot_refreshed", true);
            result.add("lanes", rows);
            serverProof = result;
        }
    }

    private static final class Lane {
        final String name;
        Class<?> type;
        Object fixture;
        Method tick;
        JsonObject error;
        Lane(String name) { this.name = name; }
        void fixtures(Path pack) {
            try {
                type = laneType(name, "Lane");
                Method fixtures;
                try { fixtures = type.getMethod("writeFixtures", Path.class); }
                catch (NoSuchMethodException ignored) { return; }
                fixtures.invoke(null, pack);
            } catch (Exception | LinkageError | AssertionError problem) { error = failed(name, 0, problem); }
        }
        void start(WorldServer world, EntityPlayerMP player, BlockPos pos) {
            if (error != null) return;
            try {
                fixture = type.getConstructor(WorldServer.class, EntityPlayerMP.class, BlockPos.class).newInstance(world, player, pos);
                tick = type.getMethod("tick", int.class);
            } catch (Exception | LinkageError | AssertionError problem) { error = failed(name, 0, problem); }
        }
        void tick(int offset) {
            if (error != null) return;
            try { tick.invoke(fixture, offset); }
            catch (Exception | LinkageError | AssertionError problem) { error = failed(name, offset, problem); }
        }
        JsonObject capture() {
            if (error != null) return error;
            try {
                Object evidence = type.getMethod("evidence").invoke(fixture);
                check(evidence instanceof JsonObject && ((JsonObject) evidence).size() > 0, "No server measurements: " + name);
                return passed((JsonObject) evidence);
            } catch (Exception | LinkageError | AssertionError problem) { return failed(name, NATIVE_END, problem); }
        }
    }
}
