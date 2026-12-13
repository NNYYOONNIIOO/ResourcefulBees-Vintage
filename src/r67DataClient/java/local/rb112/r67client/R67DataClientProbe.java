package local.rb112.r67client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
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
import org.lwjgl.opengl.Display;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Coordinates three world-side tests and one client-side JEI test in a single opted-in stock profile. */
@Mod(modid = R67DataClientProbe.ID, name = "RB R67 Data Client Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight;required-after:jei")
@Mod.EventBusSubscriber(modid = R67DataClientProbe.ID, value = Side.CLIENT)
public final class R67DataClientProbe {
    static final String ID = "rbr67dataclient";
    static final String WORLD_NAME = "rb112-r67-data-client";
    private static final String PREFIX = "rb.r67DataClient.";
    private static final String RUN = System.getProperty(PREFIX + "run", "");
    private static final long SEED = 9983436L;
    private static final String[] LANES = {"breeder", "centrifuge", "trades"};
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // Client thread; the volatile server reference publishes the established owner to the server thread.
    private static Path gameDir;
    private static UUID owner;
    private static boolean finished;
    private static long deadline;
    private static volatile IntegratedServer joined;

    // World tick thread. Publish immutable JSON across threads; never share a mutable Gson tree.
    private static final JsonObject WORLD = new JsonObject();
    private static long lastWorldTick = -1, startedAt = -1;
    private static int lane;
    private static volatile String progress = "{}";
    private static volatile String core;
    private static volatile boolean worldComplete;
    private static volatile String worldError;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !Boolean.getBoolean(PREFIX + "enabled") || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (gameDir == null) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                gameDir = ownedProfile(mc);
                validateRuntime();
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(155);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD_NAME, WORLD_NAME,
                        new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
                return;
            }
            require(System.nanoTime() < deadline, "Timeout waiting for " + (worldComplete ? "JEI publication" : "native world ticks"));
            if (joined == null) {
                if (mc.world == null || mc.player == null || mc.currentScreen != null || mc.player.ticksExisted < 20) return;
                IntegratedServer server = mc.getIntegratedServer();
                require(server != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel(),
                        "Expected the real local client/server channel");
                owner = mc.player.getUniqueID();
                joined = server;
            } else if (worldError != null) {
                finish(mc, null, worldError);
            } else if (worldComplete) {
                require(mc.getIntegratedServer() == joined && mc.world != null && mc.player != null
                        && owner.equals(mc.player.getUniqueID()), "Client left the witness world before JEI publication");
                JsonObject jei = JeiLane.tick(mc);
                if (jei != null) {
                    require(jei.size() > 0, "JEI lane returned no evidence");
                    finish(mc, jei, null);
                }
            }
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R67 data client] client failure", problem);
            if (gameDir == null) finished = true; // Never close or write an unowned profile.
            else finish(mc, null, describe(problem));
        }
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        IntegratedServer server = joined;
        if (server == null || worldComplete || worldError != null || event.side != Side.SERVER || event.phase != TickEvent.Phase.END
                || !(event.world instanceof WorldServer) || event.world.getMinecraftServer() != server
                || event.world.provider.getDimension() != 0) return;
        WorldServer world = (WorldServer) event.world;
        try {
            EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
            require(player != null && player.world == world && server.getCurrentPlayerCount() == 1
                    && player.interactionManager.getGameType() == GameType.SURVIVAL && world.getWorldType() == WorldType.FLAT
                    && !world.isRemote && world.getSeed() == SEED, "Wrong integrated witness world or player");
            long now = world.getTotalWorldTime();
            require(now > 0 && (lastWorldTick < 0 || now == lastWorldTick + 1), "Nonconsecutive native world clock: " + now);
            lastWorldTick = now;
            String name = LANES[lane];
            if (startedAt < 0) {
                require(Files.isSameFile(world.getSaveHandler().getWorldDirectory().toPath(), gameDir.resolve("saves").resolve(WORLD_NAME)),
                        "Wrong witness save directory");
                startedAt = now;
                FMLLog.log.info("[R67 data client] starting {} at {}", name, now);
                switch (lane) {
                    case 0:
                        core = exposeCoreDefaults(world, player, now).toString();
                        BreederLane.start(world, player, gameDir);
                        break;
                    case 1: CentrifugeLane.start(world, player, gameDir); break;
                    case 2: TradeLane.start(world, player, gameDir); break;
                    default: throw new IllegalStateException("Unexpected world lane");
                }
                return;
            }
            JsonObject observed;
            switch (lane) {
                case 0: observed = BreederLane.tick(world, player); break;
                case 1: observed = CentrifugeLane.tick(world, player); break;
                case 2: observed = TradeLane.tick(world, player); break;
                default: throw new IllegalStateException("Unexpected world lane");
            }
            if (observed == null) return;
            require(observed.size() > 0, "World lane returned no evidence: " + name);
            JsonObject evidence = new JsonObject();
            evidence.addProperty("start", startedAt);
            evidence.addProperty("end", now);
            evidence.add("observed", observed);
            WORLD.add(name, evidence);
            progress = WORLD.toString();
            FMLLog.log.info("[R67 data client] verified {} at {} (+{})", name, now, now - startedAt);
            startedAt = -1;
            worldComplete = ++lane == LANES.length;
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R67 data client] world failure", problem);
            worldError = LANES[lane] + ": " + describe(problem);
        }
    }

    /** Only a real flower predicate with current world states; not a measurement of free-flying AI. */
    private static JsonObject exposeCoreDefaults(WorldServer world, EntityPlayerMP player, long tick) {
        BlockPos poppy = world.getHeight(player.getPosition().north(5));
        BlockPos dandelion = world.getHeight(poppy.east());
        require(world.isBlockLoaded(poppy) && world.isBlockLoaded(dandelion) && world.isAirBlock(poppy)
                && world.isAirBlock(dandelion), "No vacant loaded flower cells");
        IBlockState oldPoppy = world.getBlockState(poppy), oldDandelion = world.getBlockState(dandelion);
        IBlockState poppyState = Blocks.RED_FLOWER.getStateFromMeta(0);
        IBlockState dandelionState = Blocks.YELLOW_FLOWER.getDefaultState();
        JsonObject proof = new JsonObject();
        proof.addProperty("tick", tick);
        try {
            require(world.setBlockState(poppy, poppyState) && world.setBlockState(dandelion, dandelionState)
                    && world.getBlockState(poppy) == poppyState && world.getBlockState(dandelion) == dandelionState,
                    "Couldn't place real world flowers");
            for (String variant : new String[] {"omitted", "empty", "empty_list"}) {
                ResourceLocation id = new ResourceLocation("resourcefulbees", "r67_core_" + variant + "_bee");
                Entity value = EntityList.createEntityByIDFromName(id, world);
                require(value instanceof EntityResourcefulBee && id.equals(EntityList.getKey(value)), "Unregistered fixture bee " + id);
                EntityResourcefulBee bee = (EntityResourcefulBee) value;
                boolean poppyAccepts = bee.isFlower(poppy), dandelionAccepts = bee.isFlower(dandelion);
                require(poppyAccepts == "empty".equals(variant) && !dandelionAccepts, "Wrong live default flower for " + id);
                JsonObject row = new JsonObject();
                row.addProperty("entity_id", id.toString());
                row.addProperty("poppy", poppyAccepts);
                row.addProperty("dandelion", dandelionAccepts);
                proof.add(variant, row);
            }
        } finally {
            world.setBlockState(dandelion, oldDandelion);
            world.setBlockState(poppy, oldPoppy);
        }
        return proof;
    }

    private static Path ownedProfile(Minecraft mc) throws Exception {
        require(RUN.matches("[a-f0-9]{32}"), "Expected fresh runner identity");
        Path requested = Paths.get(System.getProperty(PREFIX + "profile", ""));
        Path current = mc.mcDataDir.toPath().toRealPath();
        require(requested.equals(current) && "client".equals(current.getFileName().toString())
                && "rb-active-instance".equals(current.getParent().getFileName().toString())
                && "run".equals(current.getParent().getParent().getFileName().toString()), "Not the reserved validation client");
        Path marker = current.resolve(".rb-r67-data-client");
        Path save = current.resolve("saves").resolve(WORLD_NAME);
        require(Files.isRegularFile(save.resolve("datapacks/rb-r67-uniform-trades/pack.mcmeta")) && !Files.exists(save.resolve("level.dat"))
                && !Files.exists(save.resolve("level.dat_old")) && !Files.exists(save.resolve("session.lock"))
                && !Files.exists(save.resolve("region")), "Expected a new save with only a pre-staged trade pack");
        require(Files.isRegularFile(marker) && Files.size(marker) == 33
                && (RUN + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)), "Missing owned witness world marker");
        return current;
    }

    private static void requireMod(String id, String version, String artifact) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && Files.isSameFile(mod.getSource().toPath(), gameDir.resolve("mods").resolve(artifact)), "Wrong mod loaded: " + id);
    }

    private static void validateRuntime() throws Exception {
        require("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")) && Display.isCreated(), "Wrong stock client runtime");
        requireMod("farmers_future_delight", "1.7.1", "farmers-future-delight-9983436.jar");
        requireMod("resourcefulbees", null, "resourcefulbees-port.jar");
        requireMod("jei", "4.16.1.1013", "jei_1.12.2-4.16.1.1013.jar");
        requireMod(ID, "1", "rb-r67-data-client.jar");
    }

    private static void finish(Minecraft mc, JsonObject jei, String error) {
        finished = true;
        JsonObject proof = new JsonObject();
        proof.addProperty("schema", "rb-r67-data-client/v1");
        proof.addProperty("run", RUN);
        proof.addProperty("status", error == null ? "COMPLETE" : "FAIL");
        proof.addProperty("world_kind", "integrated-local-survival-flat");
        proof.addProperty("seed", SEED);
        proof.add("world", new JsonParser().parse(progress));
        if (core != null) proof.add("core", new JsonParser().parse(core));
        if (jei != null) proof.add("jei", jei);
        if (error != null) proof.addProperty("error", error);
        try {
            Files.write(gameDir.resolve("r67-data-client-proof.json"), (GSON.toJson(proof) + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (Exception problem) {
            FMLLog.log.error("[R67 data client] evidence write failed", problem);
        } finally {
            mc.shutdown();
        }
    }

    private static String describe(Throwable problem) { return problem.getClass().getName() + ": " + problem.getMessage(); }

    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
