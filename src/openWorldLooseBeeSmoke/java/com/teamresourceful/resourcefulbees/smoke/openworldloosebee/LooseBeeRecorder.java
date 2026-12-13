package com.teamresourceful.resourcefulbees.smoke.openworldloosebee;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityBat;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import xy177.farmersfuturedelight.common.FFDConfig;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Opt-in observer for one normal integrated-server world. No engine edits or agent. */
@Mod(modid = LooseBeeRecorder.ID, name = "RB Open World Loose Bee Observer", version = "1",
        clientSideOnly = true, acceptedMinecraftVersions = "[1.12.2]",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
public final class LooseBeeRecorder {
    public static final String ID = "rb_open_world_loose_bee_smoke";
    private static final String PREFIX = "rb.openWorldLooseBee.";
    private static final String WITNESS = "rb-forge-open-world-loose-bee-witness/v1";
    private static final String FFD = "farmers_future_delight";
    private static final String RB = "resourcefulbees";
    private static final String FORGE = "14.23.5.2859";
    private static final String FFD_SHA = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    private static final String PLAINS = "minecraft:plains";
    private static final Logger LOG = LogManager.getLogger(ID);
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final int RADIUS = 128, DISTANCE = 10, WARMUP = 1200, OBSERVED = 6000, MAX_JOINS = 4096;

    @Mod.EventHandler public void install(FMLPostInitializationEvent ignored) {
        String plan = System.getProperty(PREFIX + "plan"), output = System.getProperty(PREFIX + "witness");
        if (plan == null && output == null) return;
        try {
            Window window = new Window(plan, output);
            // Bind the visible host's retained process handle without recording the machine name.
            String pid = ManagementFactory.getRuntimeMXBean().getName().split("@", 2)[0];
            require(pid.matches("[1-9][0-9]*"), "Missing Java 8 client PID");
            MinecraftForge.EVENT_BUS.register(window);
            LOG.info("RB_LOOSE_WINDOW PLAN_FROZEN {} {} {}", window.plan.runId, window.planHash, pid);
        } catch (Exception failure) {
            LOG.error("RB_LOOSE_WINDOW DISABLED: no evidence will be published", failure);
        }
    }

    public static final class Window {
        private final Path output;
        private final ForgeObserverPlan plan;
        private final String planHash;
        private final BlockPos anchor;
        private final JsonObject proof = new JsonObject();
        private final JsonArray ticks = new JsonArray(), joins = new JsonArray();
        private final List<Candidate> pending = new ArrayList<>();
        private final Set<UUID> seen = new HashSet<>();
        private WorldServer world;
        private EntityPlayerMP player;
        private double x, y, z;
        private long opened = -1, next = -1;
        private boolean finished;

        Window(String planPath, String outputPath) throws IOException {
            require(planPath != null && outputPath != null, "Supply both plan and witness properties");
            Path input = Paths.get(planPath).normalize();
            output = Paths.get(outputPath).normalize();
            require(input.isAbsolute() && output.isAbsolute() && !input.equals(output)
                    && Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && Files.size(input) <= 8192
                    && Files.isDirectory(output.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(output, LinkOption.NOFOLLOW_LINKS), "Use an absolute plan and a new output path");
            byte[] bytes = Files.readAllBytes(input);
            require(bytes.length <= 8192, "Plan too large");
            planHash = hex(sha256().digest(bytes));
            plan = ForgeObserverPlan.read(bytes);
            anchor = new BlockPos(plan.x, plan.y, plan.z);
            proof.add("runtime", identity(plan.portHash, plan.probeHash, plan.worldSeed));
            proof.addProperty("schema", WITNESS);
            proof.addProperty("plan_sha256", planHash);
            proof.addProperty("run_id", plan.runId);
            proof.addProperty("world", plan.worldId);
            proof.add("ticks", ticks);
            proof.add("joins", joins);
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void tick(TickEvent.WorldTickEvent event) {
            if (finished || event.side != Side.SERVER || !(event.world instanceof WorldServer)) return;
            WorldServer current = (WorldServer) event.world;
            if (current.provider.getDimension() != 0 || !current.isCallingFromMinecraftThread()
                    || !(current.getMinecraftServer() instanceof IntegratedServer) || (world != null && current != world)) return;
            try {
                if (world == null) {
                    if (event.phase != TickEvent.Phase.START || !plan.permitsStart(
                            current.getSaveHandler().getWorldDirectory().getName(), current.getSeed())) return;
                    EntityPlayerMP ready = availablePlayer(current);
                    long day = Math.floorMod(current.getWorldTime(), 24000L);
                    if (ready == null || !ready.onGround || day >= 1000 || current.isRaining() || current.isThundering()
                            || current.getWorldInfo().isRaining() || current.getWorldInfo().isThundering()) return;
                    require(settings(current, plan), "World/config is not the fixed normal Overworld");
                    require(PLAINS.equals(loadedBiome(current, anchor)), "Frozen anchor is not in a known loaded Plains column");
                    world = current;
                    player = ready;
                    x = ready.posX;
                    y = ready.posY;
                    z = ready.posZ;
                    JsonObject who = new JsonObject();
                    who.addProperty("uuid", ready.getUniqueID().toString());
                    who.add("position", position(x, y, z));
                    who.addProperty("view_distance", DISTANCE);
                    who.addProperty("biome", PLAINS);
                    proof.add("player", who);
                    proof.addProperty("start_day_tick", day);
                    LOG.info("RB_LOOSE_WINDOW WINDOW_START {} {}", plan.runId, current.getTotalWorldTime());
                }
                require(settings(current, plan) && availablePlayer(current) == player
                        && player.posX == x && player.posY == y && player.posZ == z,
                        "Player, anchor, readiness, effective view distance or world controls changed");
                long now = current.getTotalWorldTime();
                if (event.phase == TickEvent.Phase.START) {
                    require(now >= 0 && opened == -1 && (next == -1 || now == next), "Nonconsecutive world tick START");
                    opened = now;
                } else {
                    require(opened >= 0 && now > opened && now - opened == 1, "Missing or invalid world tick END");
                    for (Candidate candidate : pending) candidate.finish(current);
                    pending.clear();
                    JsonArray span = new JsonArray();
                    span.add(opened);
                    span.add(now);
                    ticks.add(span);
                    next = now;
                    opened = -1;
                    if (ticks.size() == WARMUP) proof.addProperty("warmup_residents", residents(current));
                    if (ticks.size() == WARMUP + OBSERVED) publish(null);
                }
            } catch (RuntimeException failure) {
                publish(failure);
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
        public void join(EntityJoinWorldEvent event) {
            if (finished || world == null || event.getWorld() != world || !world.isCallingFromMinecraftThread()
                    || opened < 0 || ticks.size() < WARMUP) return;
            Entity entity = event.getEntity();
            boolean bee = entity instanceof EntityResourcefulBee;
            if (!bee && entity.getClass() != EntityBat.class) return;
            BlockPos pos = block(entity);
            if (!inside(pos)) return;
            List<String> stack = NativeJoinPath.match(Thread.currentThread().getStackTrace());
            if (stack.isEmpty()) return;
            try {
                UUID uuid = entity.getUniqueID();
                require(joins.size() < MAX_JOINS && seen.add(uuid), "Duplicate native join UUID or join limit exceeded");
                require(!entity.forceSpawn && entity.world == world && world.getEntityFromUuid(uuid) == null,
                        "Expected a not-yet-loaded, non-forced spawn candidate");
                String biome = loadedBiome(world, pos);
                require(biome != null, "Native join has no initialized loaded column biome");
                String species = bee ? ((EntityResourcefulBee) entity).definition().id().toString() : "minecraft:bat";
                require(!bee || species.matches("resourcefulbees:[a-z0-9_./-]+"), "Unexpected RB species ID");
                JsonObject row = new JsonObject();
                row.addProperty("tick", opened);
                row.addProperty("uuid", uuid.toString());
                row.add("pos", position(pos.getX(), pos.getY(), pos.getZ()));
                row.addProperty("biome", biome);
                row.addProperty("species", species);
                row.add("stack", JSON.toJsonTree(stack));
                pending.add(new Candidate(uuid, entity, event, row));
                joins.add(row);
            } catch (RuntimeException failure) {
                publish(failure);
            }
        }

        @SubscribeEvent public void unload(WorldEvent.Unload event) {
            if (!finished && world != null && event.getWorld() == world && world.isCallingFromMinecraftThread())
                publish(new IllegalStateException("Observed world unloaded before window completion"));
        }

        private EntityPlayerMP availablePlayer(WorldServer current) {
            IntegratedServer server = (IntegratedServer) current.getMinecraftServer();
            List<EntityPlayerMP> online = server.getPlayerList().getPlayers();
            if (server.getPublic() || online.size() != 1 || current.playerEntities.size() != 1
                    || server.getPlayerList().getViewDistance() != DISTANCE) return null;
            EntityPlayerMP one = online.get(0);
            return !(one instanceof FakePlayer) && one.world == current && current.playerEntities.get(0) == one
                    && one.connection != null && one.connection.netManager.isLocalChannel() && one.connection.netManager.isChannelOpen()
                    && current.getEntityFromUuid(one.getUniqueID()) == one && one.isEntityAlive() && !one.isSpectator()
                    && !one.isRiding() && !one.isPlayerSleeping() && one.interactionManager.getGameType() == GameType.SURVIVAL
                    && anchor.equals(block(one))
                    && current.getPlayerChunkMap().isPlayerWatchingChunk(one, anchor.getX() >> 4, anchor.getZ() >> 4) ? one : null;
        }

        private boolean inside(BlockPos pos) {
            long dx = (long) pos.getX() - anchor.getX(), dz = (long) pos.getZ() - anchor.getZ();
            return Math.abs(dx) <= RADIUS && Math.abs(dz) <= RADIUS && dx * dx + dz * dz <= RADIUS * RADIUS;
        }

        private int residents(WorldServer current) {
            int count = 0;
            for (Entity entity : current.loadedEntityList) {
                if (entity instanceof EntityResourcefulBee && entity.world == current && entity.isEntityAlive()
                        && entity.addedToChunk && inside(block(entity))) ++count;
            }
            return count;
        }

        private void publish(RuntimeException failure) {
            finished = true; // Never re-arm, even after failure. The host owns the game lifecycle.
            proof.addProperty("status", failure == null ? "COMPLETE" : "ABORTED");
            proof.addProperty("error", failure == null ? null : failure.toString());
            try {
                byte[] bytes = (JSON.toJson(proof) + "\n").getBytes(StandardCharsets.UTF_8);
                Files.write(output, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                if (failure == null) {
                    LOG.info("RB_LOOSE_WINDOW WINDOW_COMPLETE {} {}", plan.runId, hex(sha256().digest(bytes)));
                } else {
                    LOG.info("RB_LOOSE_WINDOW WINDOW_ABORTED {}", plan.runId);
                    LOG.warn("RB_LOOSE_WINDOW no accepted evidence", failure);
                }
            } catch (IOException | RuntimeException writeFailure) {
                LOG.error("RB_LOOSE_WINDOW could not publish witness; no run may be accepted", writeFailure);
            } finally {
                pending.clear();
                seen.clear();
                world = null;
                player = null;
            }
        }
    }

    private static final class Candidate {
        final UUID uuid;
        final Entity entity;
        final EntityJoinWorldEvent event;
        final JsonObject row;

        Candidate(UUID uuid, Entity entity, EntityJoinWorldEvent event, JsonObject row) {
            this.uuid = uuid;
            this.entity = entity;
            this.event = event;
            this.row = row;
        }

        void finish(WorldServer world) {
            Entity found = world.getEntityFromUuid(uuid);
            // Inspect final cancellation after dispatch, not this listener's priority-time snapshot.
            row.addProperty("cancelled", event.isCanceled());
            row.addProperty("end", found == null ? "missing" : found != entity ? "different"
                    : entity.world == world && uuid.equals(entity.getUniqueID()) && entity.isEntityAlive() && entity.addedToChunk ? "same_alive" : "not_live");
        }
    }

    private static boolean settings(WorldServer world, ForgeObserverPlan plan) {
        return plan.matchesSeed(world.getSeed()) && world.provider.getDimensionType() == DimensionType.OVERWORLD
                && world.getWorldInfo().getTerrainType() == WorldType.DEFAULT && world.getActualHeight() == 256
                && world.getWorldInfo().getGeneratorOptions().isEmpty() && world.getWorldInfo().isMapFeaturesEnabled()
                && world.getDifficulty() == EnumDifficulty.NORMAL && WorldGenConfig.generateBeeNests
                && WorldGenConfig.hiveMaxBees == 2 && FFDConfig.modernVillageGeneration
                && BeeContent.devBeesEnabled() && BeeContent.supporterBeesEnabled()
                && world.getGameRules().getBoolean("doMobSpawning") && world.getGameRules().getBoolean("doDaylightCycle")
                && world.getGameRules().getBoolean("doWeatherCycle");
    }

    private static String loadedBiome(WorldServer world, BlockPos pos) {
        for (Chunk chunk : world.getChunkProvider().getLoadedChunks()) {
            if (chunk.x != (pos.getX() >> 4) || chunk.z != (pos.getZ() >> 4)) continue;
            int index = ((pos.getZ() & 15) << 4) | (pos.getX() & 15);
            int id = chunk.getBiomeArray()[index] & 255;
            Biome biome = id == 255 ? null : Biome.getBiome(id);
            return biome == null || biome.getRegistryName() == null ? null : biome.getRegistryName().toString();
        }
        return null;
    }

    private static JsonObject identity(String portHash, String probeHash, long worldSeed) throws IOException {
        Loader loader = Loader.instance();
        TreeSet<String> mods = new TreeSet<>();
        for (ModContainer mod : loader.getActiveModList()) mods.add(mod.getModId());
        require(Arrays.asList("FML", "forge", "mcp", "minecraft", FFD, RB, ID).containsAll(mods)
                && mods.containsAll(Arrays.asList(FFD, RB, ID)), "Unexpected active mods: " + mods);
        ModContainer ffd = loader.getIndexedModList().get(FFD);
        require(FORGE.equals(ForgeVersion.getVersion()) && "1.7.1".equals(ffd.getVersion()), "Wrong Forge or FFD version");
        require(FFD_SHA.equals(hashSource(ffd)), "FFD is not official file 9983436");
        require(portHash.equals(hashSource(loader.getIndexedModList().get(RB))), "Port differs from frozen plan");
        require(probeHash.equals(hashSource(loader.getIndexedModList().get(ID))), "Observer differs from frozen plan");
        JsonObject data = new JsonObject();
        data.addProperty("forge", FORGE);
        data.addProperty("ffd_sha256", FFD_SHA);
        data.addProperty("port_sha256", portHash);
        data.addProperty("probe_sha256", probeHash);
        data.add("active_mods", JSON.toJsonTree(mods));
        data.addProperty("host", "integrated");
        data.addProperty("seed", worldSeed);
        data.addProperty("dimension", 0);
        data.addProperty("preset", "normal");
        return data;
    }

    private static String hashSource(ModContainer mod) throws IOException {
        Path source = mod.getSource().toPath();
        require(Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS), "Expected a release JAR for " + mod.getModId());
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(source)) {
            byte[] buffer = new byte[32768];
            for (int n; (n = in.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return hex(digest.digest());
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(2 * bytes.length);
        for (byte b : bytes) text.append(Character.forDigit((b & 255) >> 4, 16)).append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    private static BlockPos block(Entity entity) { return new BlockPos(entity.posX, entity.posY, entity.posZ); }

    private static JsonArray position(Number x, Number y, Number z) {
        JsonArray xyz = new JsonArray();
        xyz.add(x);
        xyz.add(y);
        xyz.add(z);
        return xyz;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
