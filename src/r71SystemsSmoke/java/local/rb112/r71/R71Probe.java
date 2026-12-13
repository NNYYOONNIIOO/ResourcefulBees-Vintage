package local.rb112.r71;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Executes independent witnesses in one stock Forge world, without manually ticking its objects. */
@Mod(modid = R71Probe.ID, name = "RB R71 Systems Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = R71Probe.ID, value = Side.CLIENT)
public final class R71Probe {
    static final String ID = "rbr71systemsprobe";
    private static final String KEY = "rb.r71Systems.", NONCE = System.getProperty(KEY + "run", "");
    private static final String WORLD = "rb112-r71-systems";
    private static final long SEED = 9983436L;
    private static final int END = 120, SITE_RISE = 4, SITE_RADIUS = 6;
    private static final ResourceLocation VANILLA_LOOT = new ResourceLocation("minecraft", "chests/simple_dungeon");
    private static final String[] LANES = {"mutation", "courier", "centrifuge", "breeder", "flow", "generator", "hive", "solidification"};
    private static final int[][] SITES = {{-20, -20}, {0, -20}, {20, -20}, {-20, 0}, {20, 0}, {-20, 20}, {0, 20}, {20, 20}};
    private static Path profile;
    private static UUID owner;
    private static long deadline;
    private static boolean finished;
    private static volatile IntegratedServer server;
    private static volatile String result, failure;
    private static Run active;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                Path candidate = mc.mcDataDir.toPath().toRealPath();
                check(candidate.equals(Paths.get(System.getProperty(KEY + "profile", ""))) && NONCE.matches("[0-9a-f]{32}")
                        && "rb-active-instance".equals(candidate.getParent().getFileName().toString()), "Unexpected profile");
                Path marker = candidate.resolve(".rb-r71-systems");
                check(Files.size(marker) == 33 && (NONCE + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))
                        && !Files.exists(candidate.resolve("saves").resolve(WORLD)), "Expected a fresh, owned profile");
                profile = candidate;
                check("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                        && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong runtime");
                for (String[] item : new String[][]{{"resourcefulbees", "resourcefulbees-port.jar"},
                        {"farmers_future_delight", "farmers-future-delight-9983436.jar"}, {ID, "rb-r71-systems.jar"}}) {
                    ModContainer mod = Loader.instance().getIndexedModList().get(item[0]);
                    check(mod != null && Files.isSameFile(mod.getSource().toPath(), profile.resolve("mods").resolve(item[1]))
                            && (!"farmers_future_delight".equals(item[0]) || "1.7.1".equals(mod.getVersion())), "Wrong loaded mod " + item[0]);
                }
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(125);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 4;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
            } else if (failure != null || result != null) {
                finish(mc, failure);
            } else {
                check(System.nanoTime() < deadline, "Timed out waiting for all witness ticks");
                if (server == null && mc.player != null && mc.world != null && mc.currentScreen == null && mc.player.ticksExisted >= 25) {
                    IntegratedServer joined = mc.getIntegratedServer();
                    check(joined != null && mc.getConnection().getNetworkManager().isLocalChannel(), "Expected the integrated client join");
                    owner = mc.player.getUniqueID();
                    server = joined;
                }
            }
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R71 systems] client failed", problem);
            if (profile == null) finished = true;
            else finish(mc, problem.toString());
        }
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        IntegratedServer joined = server;
        if (joined == null || result != null || failure != null || event.side != Side.SERVER || event.phase != TickEvent.Phase.END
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
            FMLLog.log.error("[R71 systems] server failed", problem);
            failure = problem.toString();
        }
    }

    private static boolean loadedSites(WorldServer world, BlockPos origin) {
        for (int[] location : SITES) {
            BlockPos center = origin.add(location[0], 0, location[1]);
            for (int dx : new int[]{-SITE_RADIUS, SITE_RADIUS}) for (int dz : new int[]{-SITE_RADIUS, SITE_RADIUS})
                if (!world.isBlockLoaded(center.add(dx, 0, dz), false)) return false;
        }
        return true;
    }

    private static void prepareFloor(WorldServer world, BlockPos site) {
        // These are controlled machine fixtures, never natural terrain/spawn evidence.
        for (int dx = -SITE_RADIUS; dx <= SITE_RADIUS; dx++) for (int dz = -SITE_RADIUS; dz <= SITE_RADIUS; dz++) {
            BlockPos base = site.add(dx, 0, dz);
            check(world.isBlockLoaded(base, false) && world.isAirBlock(base) && world.isAirBlock(base.down()),
                    "Expected loaded, empty platform space at " + base + ": " + world.getBlockState(base));
        }
        for (int dx = -SITE_RADIUS; dx <= SITE_RADIUS; dx++) for (int dz = -SITE_RADIUS; dz <= SITE_RADIUS; dz++)
            check(world.setBlockState(site.add(dx, -1, dz), Blocks.STONE.getDefaultState(), 2), "Cannot put witness floor at " + site);
    }

    private static void finish(Minecraft mc, String error) {
        finished = true;
        try {
            JsonObject proof = new JsonObject();
            proof.addProperty("schema", "rb-r71-systems/v1");
            proof.addProperty("run", NONCE);
            proof.addProperty("status", error == null ? "COMPLETE" : "FAIL");
            if (result != null) proof.add("server", new JsonParser().parse(result));
            if (error != null) proof.addProperty("error", error);
            Files.write(profile.resolve("r71-systems-proof.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(proof) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception problem) {
            FMLLog.log.error("[R71 systems] cannot archive result", problem);
        } finally {
            mc.shutdown();
        }
    }

    private static final class Run {
        final EntityPlayerMP owner;
        final long start;
        long previous;
        final Map<String, Lane> lanes = new LinkedHashMap<>();

        Run(WorldServer world, EntityPlayerMP player, BlockPos origin) throws Exception {
            owner = player;
            start = previous = world.getTotalWorldTime();
            Set<String> requested = new LinkedHashSet<>(Arrays.asList(System.getProperty(KEY + "lanes", "").split(",", -1)));
            check(!requested.isEmpty() && Arrays.asList(LANES).containsAll(requested), "Unknown witness lane: " + requested);
            check(player.inventory.isEmpty(), "Expected clean player inventory");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.setWorldTime(6000);
            Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/rbr71-systems");
            Files.createDirectories(pack.getParent());
            Files.createDirectory(pack);
            Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1,\"description\":\"R71 Systems\"}}\n"
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            for (String name : LANES) {
                if (!requested.contains(name)) continue;
                Class<?> type = Class.forName("local.rb112.r71.R71" + Character.toUpperCase(name.charAt(0)) + name.substring(1) + "Lane");
                type.getMethod("writeFixtures", Path.class).invoke(null, pack);
                lanes.put(name, new Lane(type));
            }
            LootTable before = world.getLootTableManager().getLootTableFromLocation(VANILLA_LOOT);
            check(world.getMinecraftServer().getCommandManager().executeCommand(world.getMinecraftServer(), "/reload") == 1
                    && world.getLootTableManager().getLootTableFromLocation(VANILLA_LOOT) != before, "Native /reload did not refresh vanilla loot");
            for (int i = 0; i < LANES.length; ++i) {
                Lane lane = lanes.get(LANES[i]);
                if (lane != null) prepareFloor(world, origin.add(SITES[i][0], 0, SITES[i][1]));
            }
            for (int i = 0; i < LANES.length; ++i) {
                Lane lane = lanes.get(LANES[i]);
                if (lane != null) lane.start(world, player, origin.add(SITES[i][0], 0, SITES[i][1]));
            }
        }

        void tick(WorldServer world, EntityPlayerMP player) {
            long now = world.getTotalWorldTime();
            check(owner == player && now == previous + 1, "Nonconsecutive native ticks or owner changed");
            previous = now;
            int offset = (int) (now - start);
            for (Lane lane : lanes.values()) lane.tick(offset);
            if (offset != END) return;
            JsonObject rows = new JsonObject();
            for (Map.Entry<String, Lane> lane : lanes.entrySet()) rows.add(lane.getKey(), lane.getValue().capture());
            JsonObject out = new JsonObject();
            out.addProperty("world", WORLD); out.addProperty("seed", SEED);
            out.addProperty("player", player.getUniqueID().toString());
            out.addProperty("transport", "integrated_local_channel");
            out.addProperty("terrain", "prepared_stone_platforms");
            out.addProperty("start_tick", start); out.addProperty("end_tick", now);
            out.addProperty("native_reload_tick", start); out.addProperty("vanilla_loot_refreshed", true);
            out.add("lanes", rows);
            result = out.toString();
        }
    }

    private static final class Lane {
        final Class<?> type;
        Object target;
        Method tick;
        JsonObject failed;

        Lane(Class<?> type) { this.type = type; }

        void start(WorldServer world, EntityPlayerMP player, BlockPos site) {
            try {
                tick = type.getMethod("tick", int.class);
                target = type.getConstructor(WorldServer.class, EntityPlayerMP.class, BlockPos.class).newInstance(world, player, site);
            } catch (Exception | LinkageError | AssertionError problem) { fail(0, problem); }
        }

        void tick(int offset) {
            if (failed == null) try { tick.invoke(target, offset); }
            catch (Exception | LinkageError | AssertionError problem) { fail(offset, problem); }
        }

        JsonObject capture() {
            if (failed == null) try {
                JsonObject evidence = (JsonObject) type.getMethod("evidence").invoke(target);
                check(evidence != null && evidence.size() > 0, "No witness measurements");
                JsonObject row = new JsonObject();
                row.addProperty("status", "PASS"); row.add("evidence", evidence);
                return row;
            } catch (Exception | LinkageError | AssertionError problem) { fail(END, problem); }
            return failed;
        }

        void fail(int offset, Throwable problem) {
            Throwable cause = problem instanceof InvocationTargetException ? problem.getCause() : problem;
            FMLLog.log.error("[R71 systems] " + type.getSimpleName() + " failed at +" + offset, cause);
            failed = new JsonObject();
            failed.addProperty("status", "FAIL"); failed.addProperty("offset", offset);
            failed.addProperty("error", cause.toString());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("[R71 systems] " + message);
    }
}
