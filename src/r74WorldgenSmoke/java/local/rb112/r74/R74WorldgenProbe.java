package local.rb112.r74;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Runs the location and reload witness on the original integrated-server thread. */
@Mod(modid = R74WorldgenProbe.ID, name = "RB R74 Worldgen Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = R74WorldgenProbe.ID, value = Side.CLIENT)
public final class R74WorldgenProbe {
    static final String ID = "rbr74worldgenprobe";
    static final String WORLD = "rb112-r74-worldgen";
    private static final String SCHEMA = "rb-r74-location-smoke/v1";
    private static final String KEY = "rb.r74Worldgen.", NONCE = System.getProperty(KEY + "run", "");
    static final long SEED = 9983436L;
    private static final boolean R76 = Boolean.getBoolean(KEY + "r76Data");
    private static final String[][] MODS = {{"resourcefulbees", "resourcefulbees-port.jar"},
            {"farmers_future_delight", "farmers-future-delight-9983436.jar"}, {ID, "rb-r74-worldgen.jar"}};
    private static Path profile;
    private static UUID owner;
    private static long deadline;
    private static boolean finished;
    // The server reference publishes the owner, profile and identity to the world tick thread.
    private static volatile IntegratedServer server;
    private static volatile JsonObject proof;

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (!R76 && Boolean.getBoolean(KEY + "enabled")) MinecraftForge.EVENT_BUS.register(R74WorldgenLane.class);
    }

    @Mod.EventHandler public void serverStarting(FMLServerStartingEvent event) {
        if (!R76 && profile != null && event.getServer() instanceof IntegratedServer) {
            R74WorldgenLane.closeEarlyWindow(event.getServer());
        }
    }

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (mc.currentScreen instanceof GuiMainMenu) start(mc);
                return;
            }
            if (proof != null) { finish(mc, proof); return; }
            require(System.nanoTime() < deadline, "Timed out waiting for the native spawn-location witness");
            if (server == null && mc.world != null && mc.player != null && mc.currentScreen == null && mc.player.ticksExisted >= 25) {
                IntegratedServer joined = mc.getIntegratedServer();
                require(joined != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel(),
                        "Expected the private integrated local connection");
                owner = mc.player.getUniqueID();
                server = joined;
            }
        } catch (Exception | LinkageError | AssertionError problem) {
            if (profile == null) { finished = true; failure(problem); }
            else finish(mc, failure(problem));
        }
    }

    private static void start(Minecraft mc) throws Exception {
        Path candidate = mc.mcDataDir.toPath().toRealPath();
        require(candidate.equals(Paths.get(System.getProperty(KEY + "profile", ""))) && NONCE.matches("[0-9a-f]{32}")
                && "client".equals(candidate.getFileName().toString())
                && "rb-active-instance".equals(candidate.getParent().getFileName().toString()), "Not the reserved profile");
        Path marker = candidate.resolve(".rb-r74-worldgen");
        require(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && Files.size(marker) == 33
                && (NONCE + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)), "Wrong run marker");
        profile = candidate;
        require("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong game, Forge or Java version");
        for (String[] item : MODS) {
            ModContainer mod = Loader.instance().getIndexedModList().get(item[0]);
            require(mod != null && Files.isSameFile(mod.getSource().toPath(), profile.resolve("mods").resolve(item[1]))
                    && (!"farmers_future_delight".equals(item[0]) || "1.7.1".equals(mod.getVersion())), "Wrong load for " + item[0]);
        }
        Path save = profile.resolve("saves").resolve(WORLD);
        require(!Files.isSymbolicLink(save) && !Files.exists(save.resolve("level.dat"), LinkOption.NOFOLLOW_LINKS)
                && !Files.exists(save.resolve("level.dat_old"), LinkOption.NOFOLLOW_LINKS)
                && !Files.exists(save.resolve("region"), LinkOption.NOFOLLOW_LINKS), "Expected a new world with only fixture datapacks");
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.renderDistanceChunks = 4;
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, true, false, WorldType.DEFAULT));
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        IntegratedServer joined = server;
        if (joined == null || proof != null || event.phase != TickEvent.Phase.END || event.side != Side.SERVER
                || !(event.world instanceof WorldServer) || event.world.getMinecraftServer() != joined
                || event.world.provider.getDimension() != 0) return;
        try {
            WorldServer world = (WorldServer) event.world;
            EntityPlayerMP player = joined.getPlayerList().getPlayerByUUID(owner);
            long tick = world.getTotalWorldTime();
            require(player != null && player.world == world && joined.getCurrentPlayerCount() == 1
                    && player.interactionManager.getGameType() == GameType.SURVIVAL && world.getWorldType() == WorldType.DEFAULT
                    && world.getSeed() == SEED && tick > 0 && Files.isSameFile(world.getSaveHandler().getWorldDirectory().toPath(),
                    profile.resolve("saves").resolve(WORLD)), "Unexpected runtime world or player");
            JsonObject evidence = R76 ? R76WorldgenDataLane.capture(world, profile) : R74WorldgenLane.capture(world, player, profile);
            require(evidence != null && evidence.size() > 0, "No worldgen measurements");
            JsonObject measured = envelope("MEASURED");
            measured.addProperty("world", WORLD);
            measured.addProperty("player", owner.toString());
            measured.addProperty("world_tick", tick);
            measured.add(R76 ? "data" : "location", evidence);
            proof = measured;
        } catch (Exception | LinkageError | AssertionError problem) {
            proof = failure(problem);
        }
    }

    private static JsonObject envelope(String status) {
        JsonObject json = new JsonObject();
        json.addProperty("schema", R76 ? "rb-r76-data-smoke/v1" : SCHEMA);
        json.addProperty("run", NONCE);
        json.addProperty("status", status);
        return json;
    }

    private static JsonObject failure(Throwable problem) {
        FMLLog.log.error("[R74 worldgen] failure", problem);
        JsonObject data = envelope("FAIL");
        data.addProperty("error", problem.toString());
        return data;
    }

    private static void finish(Minecraft mc, JsonObject data) {
        finished = true;
        try {
            GsonBuilder json = new GsonBuilder().setPrettyPrinting();
            if (R76) json.serializeNulls(); // Empty tank readings and the absent species gate are explicit nulls.
            Files.write(profile.resolve("r74-worldgen.json"), (json.create().toJson(data) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception problem) {
            FMLLog.log.error("[R74 worldgen] cannot write the native proof", problem);
        } finally {
            mc.shutdown();
        }
    }

    private static void require(boolean okay, String message) {
        if (!okay) throw new IllegalStateException("[R74 worldgen] " + message);
    }
}
