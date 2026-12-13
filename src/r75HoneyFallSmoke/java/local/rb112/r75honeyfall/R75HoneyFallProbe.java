package local.rb112.r75honeyfall;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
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

/** Client launcher and server-thread observers for the reserved, controlled world witness. */
@Mod(modid = R75HoneyFallProbe.ID, name = "RB R75 Honey Fall Distance Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = R75HoneyFallProbe.ID, value = Side.CLIENT)
public final class R75HoneyFallProbe {
    static final String ID = "rbr75honeyfallprobe";
    private static final String KEY = "rb.r75HoneyFall.", RUN = System.getProperty(KEY + "run", "");
    private static final String WORLD = "rb112-r75-honey-fall", SCHEMA = "rb-r75-honey-fall-distance/v2";
    private static final long SEED = 9983436L;
    private static Path profile;
    private static UUID owner;
    private static long deadline;
    private static boolean finished;
    // Client publishes owner/profile through server; server publishes immutable evidence through proof.
    private static volatile IntegratedServer server;
    private static volatile JsonObject proof;
    private static R75HoneyFallTrial trial; // Accessed only on the integrated-server thread.

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (mc.currentScreen instanceof GuiMainMenu) start(mc);
                return;
            }
            if (proof != null) { finish(mc, proof); return; }
            require(System.nanoTime() < deadline, "Timed out waiting for the native base ticks and movement witness");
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
        require(candidate.equals(Paths.get(System.getProperty(KEY + "profile", ""))) && RUN.matches("[a-f0-9]{32}")
                && "client".equals(candidate.getFileName().toString())
                && "rb-active-instance".equals(candidate.getParent().getFileName().toString()), "Not the reserved profile");
        Path marker = candidate.resolve(".rb-r75-honey-fall");
        require(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && Files.size(marker) == 33
                && (RUN + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)), "Wrong run marker");
        profile = candidate;
        require("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong Minecraft, Forge or Java version");
        requireMod("resourcefulbees", "resourcefulbees-port.jar", null);
        requireMod("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
        requireMod(ID, "rb-r75-honey-fall.jar", "1");
        require(!Files.exists(profile.resolve("saves").resolve(WORLD), LinkOption.NOFOLLOW_LINKS), "Expected a new save");
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.renderDistanceChunks = 4;
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
    }

    private static void requireMod(String id, String jar, String version) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && Files.isSameFile(mod.getSource().toPath(), profile.resolve("mods").resolve(jar))
                && (version == null || version.equals(mod.getVersion())), "Wrong staged mod or version: " + id);
    }

    @SubscribeEvent
    public static void worldTick(TickEvent.WorldTickEvent event) {
        IntegratedServer joined = server;
        if (joined == null || proof != null || event.phase != TickEvent.Phase.END || event.side != Side.SERVER
                || !(event.world instanceof WorldServer) || event.world.getMinecraftServer() != joined
                || event.world.provider.getDimension() != 0) return;
        try {
            WorldServer world = (WorldServer) event.world;
            require(joined.isCallingFromMinecraftThread(), "Not the world thread");
            if (trial == null) {
                EntityPlayerMP player = joined.getPlayerList().getPlayerByUUID(owner);
                require(player != null && player.world == world && joined.getCurrentPlayerCount() == 1
                        && world.getWorldType() == WorldType.FLAT && world.getSeed() == SEED
                        && Files.isSameFile(world.getSaveHandler().getWorldDirectory().toPath(), profile.resolve("saves").resolve(WORLD)),
                        "Wrong native test world or player");
                trial = new R75HoneyFallTrial(world, new BlockPos(player));
            } else if (trial.endTick()) {
                JsonObject result = envelope("MEASURED");
                result.addProperty("world", WORLD);
                result.addProperty("dimension", world.provider.getDimension());
                result.addProperty("forge", ForgeVersion.mcVersion + "-" + ForgeVersion.getVersion());
                result.addProperty("ffd_version", Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion());
                result.addProperty("ffd_file", 9983436);
                result.addProperty("path", "native-world-tick-stationary");
                result.addProperty("entity", "minecraft:pig");
                result.addProperty("fall_events", trial.fallEvents);
                result.add("rounds", trial.rounds);
                result.add("airborne", trial.measureAirborne());
                proof = result;
            }
        } catch (Exception | LinkageError | AssertionError problem) { proof = failure(problem); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void beforeUpdate(LivingUpdateEvent event) {
        if (proof != null || event.getEntityLiving().world.isRemote || trial == null) return;
        try {
            // Forge invokes this event before EntityLivingBase delegates to the base update.
            trial.beginUpdate(event.getEntityLiving(), event.isCanceled());
        } catch (Exception | LinkageError | AssertionError problem) { proof = failure(problem); }
    }

    @SubscribeEvent(receiveCanceled = true)
    public static void unexpectedFall(LivingFallEvent event) {
        if (proof == null && !event.getEntityLiving().world.isRemote && trial != null) trial.observeFall(event.getEntityLiving());
    }

    private static JsonObject envelope(String status) {
        JsonObject data = new JsonObject();
        data.addProperty("schema", SCHEMA);
        data.addProperty("run", RUN);
        data.addProperty("status", status);
        return data;
    }

    private static JsonObject failure(Throwable problem) {
        FMLLog.log.error("[R75 honey fall] probe failed", problem);
        JsonObject data = envelope("FAIL");
        data.addProperty("error", problem.toString());
        return data;
    }

    private static void finish(Minecraft mc, JsonObject data) {
        finished = true;
        try {
            String json = new GsonBuilder().setPrettyPrinting().create().toJson(data) + "\n";
            Files.write(profile.resolve("r75-honey-fall.json"), json.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception problem) { FMLLog.log.error("[R75 honey fall] cannot write trace", problem); }
        finally { mc.shutdown(); }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("[R75 honey fall] " + message);
    }
}
