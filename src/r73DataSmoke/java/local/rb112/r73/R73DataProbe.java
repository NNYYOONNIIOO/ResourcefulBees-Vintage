package local.rb112.r73;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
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

/** Runs only in the owned stock Forge slot; all gameplay observations come from the integrated server. */
@Mod(modid = R73DataProbe.ID, name = "RB R73 Data Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = R73DataProbe.ID, value = Side.CLIENT)
public final class R73DataProbe {
    static final String ID = "rbr73dataprobe";
    private static final String WORLD = "rb112-r73-data", SCHEMA = "rb-r73-data/v1";
    private static final String KEY = "rb.r73Data.", NONCE = System.getProperty(KEY + "run", "");
    private static final String PHASE = System.getProperty(KEY + "phase", "");
    private static final long SEED = 9983436L, MAX_WRITE_PROOF = 512 * 1024;
    private static final String[][] MODS = {{"resourcefulbees", "resourcefulbees-port.jar"},
            {"farmers_future_delight", "farmers-future-delight-9983436.jar"}, {ID, "rb-r73-data.jar"}};

    // The volatile server reference publishes the profile, bookended phase and owner to the server thread.
    private static Path profile;
    private static UUID owner;
    private static JsonObject previous;
    private static long deadline;
    private static boolean finished;
    private static volatile IntegratedServer server;
    private static volatile JsonObject result;
    private static volatile String failure;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (mc.currentScreen instanceof GuiMainMenu) start(mc);
                return;
            }
            if (failure != null || result != null) { finish(mc, failure); return; }
            require(System.nanoTime() < deadline, "Timed out waiting for the native " + PHASE + " witness");
            if (server == null && mc.world != null && mc.player != null && mc.currentScreen == null && mc.player.ticksExisted >= 25) {
                IntegratedServer joined = mc.getIntegratedServer();
                require(joined != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel(),
                        "Expected an integrated local connection");
                owner = mc.player.getUniqueID();
                server = joined;
            }
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R73 data] client failure", problem);
            if (profile == null) finished = true;
            else finish(mc, problem.toString());
        }
    }

    private static void start(Minecraft mc) throws Exception {
        require("write".equals(PHASE) || "read".equals(PHASE), "Expected the write or read phase");
        Path candidate = mc.mcDataDir.toPath().toRealPath();
        require(candidate.equals(Paths.get(System.getProperty(KEY + "profile", ""))) && NONCE.matches("[0-9a-f]{32}")
                && "client".equals(candidate.getFileName().toString())
                && "rb-active-instance".equals(candidate.getParent().getFileName().toString()), "Not the reserved profile");
        Path marker = candidate.resolve(".rb-r73-data");
        require(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && Files.size(marker) == 33
                && (NONCE + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)), "Wrong phase marker");
        profile = candidate;
        require("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong game, Forge or Java version");
        for (String[] item : MODS) {
            ModContainer mod = Loader.instance().getIndexedModList().get(item[0]);
            require(mod != null && Files.isSameFile(mod.getSource().toPath(), profile.resolve("mods").resolve(item[1]))
                    && (!"farmers_future_delight".equals(item[0]) || "1.7.1".equals(mod.getVersion())), "Wrong loaded mod " + item[0]);
        }
        Path saved = profile.resolve("saves").resolve(WORLD);
        Path level = saved.resolve("level.dat");
        Path writer = profile.resolve("r73-data-write.json");
        require(!Files.isSymbolicLink(saved), "World must stay in the owned profile");
        if ("read".equals(PHASE)) {
            require(Files.isRegularFile(level, LinkOption.NOFOLLOW_LINKS) && Files.size(level) > 0,
                    "Reader must open the writer's native world");
            require(Files.isRegularFile(writer, LinkOption.NOFOLLOW_LINKS) && Files.size(writer) <= MAX_WRITE_PROOF,
                    "Missing the original write proof");
            previous = new JsonParser().parse(new String(Files.readAllBytes(writer), StandardCharsets.UTF_8)).getAsJsonObject();
            require(SCHEMA.equals(previous.get("schema").getAsString()) && NONCE.equals(previous.get("run").getAsString())
                    && "write".equals(previous.get("phase").getAsString()) && "COMPLETE".equals(previous.get("status").getAsString())
                    && WORLD.equals(previous.get("world").getAsString()) && previous.get("world_tick").getAsLong() > 0,
                    "Read phase did not receive this run's original write proof");
        } else require(!Files.exists(level, LinkOption.NOFOLLOW_LINKS) && !Files.exists(saved.resolve("level.dat_old"), LinkOption.NOFOLLOW_LINKS)
                && !Files.exists(saved.resolve("region"), LinkOption.NOFOLLOW_LINKS) && !Files.exists(writer, LinkOption.NOFOLLOW_LINKS),
                "Writer requires an unused world (apart from its provisioned packs)");
        require(!Files.exists(profile.resolve("r73-data-read.json"), LinkOption.NOFOLLOW_LINKS), "Read proof already exists");
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.renderDistanceChunks = 4;
        mc.launchIntegratedServer(WORLD, WORLD, previous == null
                ? new WorldSettings(SEED, GameType.SURVIVAL, true, false, WorldType.DEFAULT) : null);
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        IntegratedServer joined = server;
        if (joined == null || result != null || failure != null || event.phase != TickEvent.Phase.END || event.side != Side.SERVER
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
            if (previous != null) require(owner.toString().equals(previous.get("player").getAsString())
                    && tick > previous.get("world_tick").getAsLong(), "Reader did not resume the same player's saved world clock");
            JsonObject lanes = new JsonObject();
            lanes.add("worldgen", capture("worldgen", world, player, R73WorldgenLane::capture));
            lanes.add("crafting", capture("crafting", world, player, R73CraftingLane::capture));
            JsonObject proof = envelope("COMPLETE");
            proof.addProperty("world", WORLD);
            proof.addProperty("player", player.getUniqueID().toString());
            proof.addProperty("world_tick", tick);
            proof.add("lanes", lanes);
            result = proof;
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R73 data] server failure", problem);
            failure = problem.toString();
        }
    }

    private static JsonObject capture(String name, WorldServer world, EntityPlayerMP player, Witness witness) {
        JsonObject row = new JsonObject();
        try {
            JsonObject evidence = null;
            if (previous != null) {
                JsonObject written = previous.getAsJsonObject("lanes").getAsJsonObject(name);
                require("PASS".equals(written.get("status").getAsString()), "No successful write phase for " + name);
                evidence = written.getAsJsonObject("evidence");
            }
            JsonObject measured = witness.capture(world, player, PHASE, evidence);
            require(measured != null && measured.size() > 0, "No native measurements for " + name);
            row.addProperty("status", "PASS");
            row.add("evidence", measured);
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R73 data] " + name + "/" + PHASE + " failed", problem);
            row.addProperty("status", "FAIL");
            row.addProperty("error", problem.toString());
        }
        return row;
    }

    private static JsonObject envelope(String status) {
        JsonObject proof = new JsonObject();
        proof.addProperty("schema", SCHEMA);
        proof.addProperty("run", NONCE);
        proof.addProperty("phase", PHASE);
        proof.addProperty("status", status);
        return proof;
    }

    private static void finish(Minecraft mc, String error) {
        finished = true;
        try {
            JsonObject proof = result;
            if (error != null) {
                proof = envelope("FAIL");
                proof.addProperty("error", error);
            }
            Files.write(profile.resolve("r73-data-" + PHASE + ".json"), (new GsonBuilder().setPrettyPrinting().create().toJson(proof) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception problem) {
            FMLLog.log.error("[R73 data] cannot record the native result", problem);
        } finally {
            mc.shutdown();
        }
    }

    private static void require(boolean okay, String message) {
        if (!okay) throw new IllegalStateException("[R73 data] " + message);
    }

    @FunctionalInterface private interface Witness {
        JsonObject capture(WorldServer world, EntityPlayerMP player, String phase, JsonObject write) throws Exception;
    }
}
