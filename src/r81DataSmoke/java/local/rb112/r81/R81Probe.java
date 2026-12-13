package local.rb112.r81;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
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
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Mod(modid = R81Probe.MOD, name = "RB R81 Data Witness", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = R81Probe.MOD, value = Side.CLIENT)
public final class R81Probe {
    static final String MOD = "rbr81datasmoke";
    private static final String KEY = "rb.r81Data.", NONCE = System.getProperty(KEY + "run", "");
    private static final String WORLD = "rb112-r81-data", REJECTED = "Resourceful Bees kept the previous server resources:";
    private static final long SEED = 81011202L;
    private static final JsonObject TRACE = new JsonObject();
    private static final JsonArray SPAWN = new JsonArray(), RELOADS = new JsonArray();
    private enum Phase { MENU, JOIN, RUN, STOP, DONE }
    private static Phase phase = Phase.MENU;
    private static Path profile;
    private static long deadline;
    private static IntegratedServer server;
    private static volatile UUID owner;
    private static volatile Throwable failure;
    private static volatile boolean measured, closing;
    private static volatile int saves;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase == Phase.STOP) {
                if (server != null && !server.isServerStopped()) return;
                mc.loadWorld(null);
                mc.displayGuiScreen(new GuiMainMenu());
                boolean detached = mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning();
                TRACE.addProperty("detached", detached);
                finish(mc, detached);
                return;
            }
            if (phase == Phase.MENU) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                profile = ownedProfile(mc);
                require("14.23.5.2859".equals(ForgeVersion.getVersion()), "wrong Forge");
                checkMod("resourcefulbees", "resourcefulbees-port.jar", null);
                checkMod("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
                checkMod(MOD, "rb-r81-data-srg.jar", null);
                TRACE.addProperty("run", NONCE);
                TRACE.addProperty("world", WORLD);
                TRACE.addProperty("seed", SEED);
                TRACE.addProperty("forge", ForgeVersion.getVersion());
                TRACE.addProperty("ffd", Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion());
                TRACE.add("spawn", SPAWN);
                TRACE.add("reloads", RELOADS);
                mc.gameSettings.pauseOnLostFocus = false;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
                phase = Phase.JOIN;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.DEFAULT));
                return;
            }
            require(System.nanoTime() < deadline, "timeout in " + phase);
            if (failure != null || measured) { stop(mc); return; }
            if (phase == Phase.JOIN && mc.player != null && mc.world != null && mc.player.ticksExisted > 20) {
                server = mc.getIntegratedServer();
                require(server != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel()
                        && !mc.player.isCreative() && !mc.player.isSpectator(), "not an integrated survival client");
                TRACE.addProperty("transport", "integrated-local");
                TRACE.addProperty("player", mc.player.getUniqueID().toString());
                phase = Phase.RUN;
                owner = mc.player.getUniqueID(); // Publishes the server, profile and client-side trace before worldTick.
            }
        } catch (Throwable error) {
            failure = error;
            FMLLog.log.error("R81 data witness: " + phase, error);
            if (profile == null) phase = Phase.DONE; // Never close a foreign client.
            else if (phase != Phase.STOP) stop(mc);
            else finish(mc, false);
        }
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || owner == null || failure != null || measured
                || event.world.isRemote || event.world != server.getWorld(0)) return;
        try {
            WorldServer world = (WorldServer) event.world;
            EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
            require(player != null && player.world == world && server.isCallingFromMinecraftThread(), "wrong server observation thread");
            observeSpawn(world, "baseline");
            TRACE.add("content", R81CombAndHoney.observe(world, player));
            reload(world, "10-r81-accepted.zip", true);
            observeSpawn(world, "accepted");
            reload(world, "20-r81-rejected.zip", false);
            observeSpawn(world, "retained");
            measured = true;
        } catch (Throwable error) {
            FMLLog.log.error("R81 native data assertions", error);
            failure = error;
        }
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (closing && server != null && event.getWorld() == server.getWorld(0)) saves++;
    }

    private static void observeSpawn(WorldServer world, String stage) throws Exception {
        JsonObject line = new JsonObject();
        line.addProperty("stage", stage);
        line.add("candidates", R81Spawn.observe(world, stage));
        SPAWN.add(line);
    }

    private static void reload(WorldServer world, String file, boolean expected) throws Exception {
        Path target = profile.resolve("saves").resolve(WORLD).resolve("datapacks").resolve(file);
        try (InputStream input = R81Probe.class.getResourceAsStream("packs/" + file)) {
            require(input != null, "missing frozen fixture " + file);
            Files.copy(input, target);
        }
        LootTable before = world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
        ReloadSender sender = new ReloadSender(world);
        int count = server.getCommandManager().executeCommand(sender, "/reload");
        boolean refreshed = before != world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
        require(refreshed == expected && (expected ? count == 1 && sender.diagnostic.isEmpty() : sender.diagnostic.startsWith(REJECTED)),
                "unexpected /reload outcome: " + sender.diagnostic);
        JsonObject row = new JsonObject();
        row.addProperty("pack", file);
        row.addProperty("command_count", count);
        row.addProperty("vanilla_loot_refreshed", refreshed);
        row.addProperty("diagnostic", sender.diagnostic);
        RELOADS.add(row);
    }

    private static final class ReloadSender implements ICommandSender {
        private final WorldServer world;
        private String diagnostic = "";
        ReloadSender(WorldServer world) { this.world = world; }
        @Override public String getName() { return "R81DataWitness"; }
        @Override public boolean canUseCommand(int level, String command) { return server.canUseCommand(level, command); }
        @Override public World getEntityWorld() { return world; }
        @Override public MinecraftServer getServer() { return server; }
        @Override public void sendMessage(ITextComponent message) {
            String text = message.getUnformattedText();
            if (text.startsWith(REJECTED)) diagnostic = text;
            server.sendMessage(message);
        }
    }

    private static Path ownedProfile(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty(KEY + "profile", "");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && NONCE.matches("[0-9a-f]{32}") && !expected.isEmpty()
                && path.equals(Paths.get(expected).toRealPath()) && "client".equals(path.getFileName().toString())
                && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (NONCE + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-r81-data")), StandardCharsets.US_ASCII)), "wrong R81 runtime lease");
        Path saved = path.resolve("saves").resolve(WORLD);
        require(Files.isRegularFile(saved.resolve("datapacks/00-r81-baseline.zip")) && !Files.exists(saved.resolve("level.dat")),
                "expected the staged baseline pack in a fresh world");
        return path;
    }

    private static void checkMod(String id, String file, String version) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().toPath().toRealPath().equals(profile.resolve("mods").resolve(file).toRealPath()), "wrong loaded mod: " + id);
    }

    private static void stop(Minecraft mc) {
        phase = Phase.STOP;
        if (server == null) server = mc.getIntegratedServer();
        if (server == null) { finish(mc, false); return; }
        mc.displayGuiScreen(null);
        server.addScheduledTask(() -> { closing = true; server.initiateShutdown(); });
    }

    private static void finish(Minecraft mc, boolean detached) {
        phase = Phase.DONE;
        try {
            boolean complete = failure == null && measured && detached && saves > 0;
            TRACE.addProperty("saves", saves);
            TRACE.addProperty("status", complete ? "COMPLETE" : "FAIL");
            if (!complete) TRACE.addProperty("error", failure == null ? "missing observations/close/save" : failure.toString());
            Files.write(profile.resolve("r81-data-trace.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(TRACE) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception error) { FMLLog.log.error("Could not preserve R81 evidence", error); }
        mc.shutdown();
    }

    private static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("R81: " + detail);
    }
}
