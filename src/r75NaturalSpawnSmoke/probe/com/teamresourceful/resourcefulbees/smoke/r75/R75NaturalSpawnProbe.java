package com.teamresourceful.resourcefulbees.smoke.r75;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityBat;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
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
import net.minecraftforge.common.util.Constants;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Passive R75 observer for native 1.12.2 ambient joins and already-loaded nests. */
@Mod(modid = R75NaturalSpawnProbe.ID, name = "R75 Natural Spawn Observer", version = "1",
        clientSideOnly = true, acceptedMinecraftVersions = "[1.12.2]",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
public final class R75NaturalSpawnProbe {
    static final String ID = "rb_r75_natural_spawn_smoke";
    private static final String PREFIX = "rb.r75NaturalSpawn.";
    private static final String PLAN = "rb-r75-natural-spawn-plan/v1";
    private static final String WITNESS = "rb-r75-natural-spawn-witness/v1";
    private static final String FORGE = "14.23.5.2859";
    private static final String FFD_SHA = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    private static final String PROTOCOL_SHA = "f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6";
    private static final String PLAINS = "minecraft:plains";
    private static final long SEED = 1313166164L;
    private static final int RADIUS = 128, DISTANCE = 10, WARMUP = 1200, OBSERVED = 6000, CENSUS = 200;
    private static final int MAX_JOINS = 4096, MAX_CHUNKS = 1024, MAX_BEE_ROWS = 4096, MAX_NESTS = 2048;
    private static final int MAX_WITNESS_BYTES = 24 * 1024 * 1024;
    private static final Logger LOG = LogManager.getLogger(ID);
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();

    @Mod.EventHandler
    public void install(FMLPostInitializationEvent ignored) {
        String plan = System.getProperty(PREFIX + "plan");
        String output = System.getProperty(PREFIX + "witness");
        if (plan == null && output == null) return;
        try {
            Window window = new Window(plan, output);
            String pid = ManagementFactory.getRuntimeMXBean().getName().split("@", 2)[0];
            require(pid.matches("[1-9][0-9]*"), "Missing Java 8 client PID");
            MinecraftForge.EVENT_BUS.register(window);
            LOG.info("RB_R75 PLAN_FROZEN {} {} {}", window.runId, window.planHash, pid);
        } catch (Exception failure) {
            LOG.error("RB_R75 DISABLED: no evidence will be published", failure);
        }
    }

    public static final class Window {
        private final Path output;
        private final String runId, worldId, planHash;
        private final BlockPos anchor;
        private final JsonObject proof = new JsonObject();
        private final JsonArray ticks = new JsonArray(), joins = new JsonArray(), samples = new JsonArray();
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
                    && Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && Files.size(input) <= 16384
                    && Files.isDirectory(output.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(output, LinkOption.NOFOLLOW_LINKS), "Use an absolute plan and a new witness path");
            byte[] bytes = Files.readAllBytes(input);
            require(bytes.length <= 16384, "Plan too large");
            planHash = hex(sha256().digest(bytes));
            JsonObject plan = new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            require(PLAN.equals(text(plan, "schema")) && PROTOCOL_SHA.equals(text(plan, "protocol_sha256")), "Wrong R75/common plan");
            require(integer(plan.get("seed"), 0, Integer.MAX_VALUE) == SEED, "Wrong fixed seed");
            runId = text(plan, "run_id");
            worldId = text(plan, "world");
            String pairId = text(plan, "pair_id");
            String portHash = text(plan, "port_sha256");
            String probeHash = text(plan, "probe_sha256");
            require(UUID.fromString(runId).toString().equals(runId)
                    && worldId.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}")
                    && pairId.matches("[0-9a-f]{64}"), "Invalid plan identity");
            digest(portHash);
            digest(probeHash);
            JsonArray xyz = plan.getAsJsonArray("anchor");
            require(xyz != null && xyz.size() == 3, "Expected XYZ anchor");
            anchor = new BlockPos(integer(xyz.get(0), -29999872, 29999872), integer(xyz.get(1), 0, 254),
                    integer(xyz.get(2), -29999872, 29999872));
            JsonObject window = plan.getAsJsonObject("window");
            require(window != null && integer(window.get("radius"), RADIUS, RADIUS) == RADIUS
                    && integer(window.get("warmup_ticks"), WARMUP, WARMUP) == WARMUP
                    && integer(window.get("observed_ticks"), OBSERVED, OBSERVED) == OBSERVED
                    && integer(window.get("census_period"), CENSUS, CENSUS) == CENSUS
                    && integer(window.get("view_distance"), DISTANCE, DISTANCE) == DISTANCE, "Wrong observation bounds");
            proof.addProperty("schema", WITNESS);
            proof.addProperty("plan_sha256", planHash);
            proof.addProperty("pair_id", pairId);
            proof.addProperty("run_id", runId);
            proof.addProperty("world", worldId);
            proof.add("runtime", identity(portHash, probeHash));
            proof.add("ticks", ticks);
            proof.add("joins", joins);
            proof.add("samples", samples);
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void tick(TickEvent.WorldTickEvent event) {
            if (finished || event.side != Side.SERVER || !(event.world instanceof WorldServer)) return;
            WorldServer current = (WorldServer) event.world;
            if (current.provider.getDimension() != 0 || !current.isCallingFromMinecraftThread()
                    || !(current.getMinecraftServer() instanceof IntegratedServer) || (world != null && current != world)) return;
            try {
                if (world == null) {
                    if (event.phase != TickEvent.Phase.START || !worldId.equals(current.getSaveHandler().getWorldDirectory().getName())) return;
                    EntityPlayerMP ready = availablePlayer(current);
                    long day = Math.floorMod(current.getWorldTime(), 24000L);
                    if (ready == null || !ready.onGround || day >= 1000 || current.isRaining() || current.isThundering()
                            || current.getWorldInfo().isRaining() || current.getWorldInfo().isThundering()) return;
                    require(settings(current), "World/config is not the fixed normal Overworld");
                    require(PLAINS.equals(loadedBiome(current, anchor)), "Anchor is not a known loaded Plains column");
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
                    LOG.info("RB_R75 WINDOW_START {} {}", runId, current.getTotalWorldTime());
                }
                require(settings(current) && availablePlayer(current) == player
                        && player.posX == x && player.posY == y && player.posZ == z,
                        "Player, readiness, view distance or world controls changed");
                long now = current.getTotalWorldTime();
                if (event.phase == TickEvent.Phase.START) {
                    require(now >= 0 && opened == -1 && (next == -1 || now == next), "Nonconsecutive world tick START");
                    opened = now;
                } else {
                    require(opened >= 0 && now > opened && now - opened == 1, "Missing or invalid world tick END");
                    for (Candidate candidate : pending) joins.add(candidate.finish(current));
                    pending.clear();
                    JsonArray span = new JsonArray();
                    span.add(opened);
                    span.add(now);
                    ticks.add(span);
                    next = now;
                    opened = -1;
                    int completed = ticks.size();
                    if (completed == WARMUP) proof.addProperty("warmup_residents", residents(current));
                    if (completed > WARMUP && (completed - WARMUP) % CENSUS == 0) {
                        samples.add(census(current, completed - WARMUP, now));
                    }
                    if (completed == WARMUP + OBSERVED) publish(null);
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
                require(joins.size() + pending.size() < MAX_JOINS && seen.add(uuid), "Duplicate native join UUID or join limit exceeded");
                require(!entity.forceSpawn && entity.world == world && world.getEntityFromUuid(uuid) == null,
                        "Expected a not-yet-inserted, non-forced native spawn");
                String biome = loadedBiome(world, pos);
                require(biome != null, "Native join has no initialized loaded column biome");
                String species = bee ? ((EntityResourcefulBee) entity).definition().id().toString() : "minecraft:bat";
                JsonObject row = new JsonObject();
                row.addProperty("tick", opened);
                row.addProperty("uuid", uuid.toString());
                row.add("pos", position(pos.getX(), pos.getY(), pos.getZ()));
                row.addProperty("biome", biome);
                row.addProperty("species", species);
                row.add("stack", JSON.toJsonTree(stack));
                pending.add(new Candidate(uuid, entity, event, row));
            } catch (RuntimeException failure) {
                publish(failure);
            }
        }

        @SubscribeEvent
        public void unload(WorldEvent.Unload event) {
            if (!finished && event.getWorld() == world) publish(new IllegalStateException("Observed world unloaded before completion"));
        }

        private JsonObject census(WorldServer current, int observedTick, long worldTime) {
            List<Chunk> loaded = new ArrayList<>();
            for (Chunk chunk : current.getChunkProvider().getLoadedChunks()) {
                if (chunk != null && chunkIntersects(chunk.x, chunk.z)) loaded.add(chunk);
            }
            Collections.sort(loaded, Comparator.comparingInt((Chunk c) -> c.x).thenComparingInt(c -> c.z));
            require(loaded.size() <= MAX_CHUNKS, "Loaded-chunk census limit exceeded");
            JsonArray chunkRows = new JsonArray();
            List<NestRow> nestsFound = new ArrayList<>();
            for (Chunk chunk : loaded) {
                JsonArray chunkPos = new JsonArray();
                chunkPos.add(chunk.x);
                chunkPos.add(chunk.z);
                chunkRows.add(chunkPos);
                for (TileEntity tile : chunk.getTileEntityMap().values()) {
                    if (!(tile instanceof TileResourcefulNest) || tile.isInvalid()) continue;
                    BlockPos pos = tile.getPos();
                    if (!inside(pos)) continue;
                    Block block = chunk.getBlockState(pos).getBlock();
                    require(block instanceof BlockResourcefulNest && block.getRegistryName() != null,
                            "Unexpected block at loaded nest tile");
                    require(nestsFound.size() < MAX_NESTS, "Nest census limit exceeded");
                    nestsFound.add(nest((TileResourcefulNest) tile, pos, block.getRegistryName()));
                }
            }
            Collections.sort(nestsFound, Comparator.comparingInt((NestRow n) -> n.pos.getX())
                    .thenComparingInt(n -> n.pos.getY()).thenComparingInt(n -> n.pos.getZ()));
            JsonArray nestRows = new JsonArray();
            for (NestRow nest : nestsFound) nestRows.add(nest.json);

            List<JsonObject> beesFound = new ArrayList<>();
            for (Entity entity : current.loadedEntityList) {
                if (!(entity instanceof EntityResourcefulBee) || entity.world != current || !entity.isEntityAlive()
                        || !entity.addedToChunk || !inBeeCensus(entity)) continue;
                require(beesFound.size() < MAX_BEE_ROWS, "Live-bee census limit exceeded");
                JsonObject bee = new JsonObject();
                bee.addProperty("uuid", entity.getUniqueID().toString());
                bee.addProperty("species", ((EntityResourcefulBee) entity).definition().id().toString());
                bee.add("pos", position(entity.posX, entity.posY, entity.posZ));
                beesFound.add(bee);
            }
            Collections.sort(beesFound, Comparator.comparing(b -> b.get("uuid").getAsString()));
            JsonArray beeRows = new JsonArray();
            for (JsonObject bee : beesFound) beeRows.add(bee);

            JsonObject sample = new JsonObject();
            sample.addProperty("observed_tick", observedTick);
            sample.addProperty("world_time", worldTime);
            sample.addProperty("day_time", Math.floorMod(current.getWorldTime(), 24000L));
            sample.addProperty("raining", current.isRaining());
            sample.addProperty("thundering", current.isThundering());
            sample.add("chunks", chunkRows);
            sample.add("bees", beeRows);
            sample.add("nests", nestRows);
            return sample;
        }

        private NestRow nest(TileResourcefulNest tile, BlockPos pos, ResourceLocation blockId) {
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            require(saved.hasKey("Bees", Constants.NBT.TAG_LIST), "Loaded nest did not serialize Bees");
            NBTTagList stored = saved.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
            require(stored.tagCount() <= 64, "Nest occupant census limit exceeded");
            JsonArray occupants = new JsonArray();
            for (int i = 0; i < stored.tagCount(); ++i) {
                NBTTagCompound row = stored.getCompoundTagAt(i);
                require(row.hasKey("EntityData", Constants.NBT.TAG_COMPOUND)
                        && row.hasKey("TicksInHive", Constants.NBT.TAG_INT)
                        && row.hasKey("MinOccupationTicks", Constants.NBT.TAG_INT), "Malformed saved nest occupant");
                NBTTagCompound data = row.getCompoundTag("EntityData");
                JsonObject occupant = new JsonObject();
                String id = data.getString("id");
                occupant.addProperty("species", id.isEmpty() ? "unknown" : id);
                occupant.addProperty("ticks_in_hive", row.getInteger("TicksInHive"));
                occupant.addProperty("min_occupation_ticks", row.getInteger("MinOccupationTicks"));
                occupants.add(occupant);
            }
            JsonObject json = new JsonObject();
            json.add("pos", position(pos.getX(), pos.getY(), pos.getZ()));
            json.addProperty("block", blockId.toString());
            json.add("occupants", occupants);
            return new NestRow(pos, json);
        }

        private boolean chunkIntersects(int cx, int cz) {
            int minX = cx << 4, minZ = cz << 4, maxX = minX + 15, maxZ = minZ + 15;
            long dx = anchor.getX() < minX ? (long) minX - anchor.getX() : anchor.getX() > maxX ? (long) anchor.getX() - maxX : 0;
            long dz = anchor.getZ() < minZ ? (long) minZ - anchor.getZ() : anchor.getZ() > maxZ ? (long) anchor.getZ() - maxZ : 0;
            return dx * dx + dz * dz <= (long) RADIUS * RADIUS;
        }

        private boolean inside(BlockPos pos) {
            long dx = (long) pos.getX() - anchor.getX(), dz = (long) pos.getZ() - anchor.getZ();
            return Math.abs(dx) <= RADIUS && Math.abs(dz) <= RADIUS && dx * dx + dz * dz <= (long) RADIUS * RADIUS;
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

        private boolean inBeeCensus(Entity entity) {
            BlockPos pos = block(entity);
            return pos.getY() >= 0 && pos.getY() < 256 && inside(pos);
        }

        private int residents(WorldServer current) {
            int count = 0;
            for (Entity entity : current.loadedEntityList) {
                if (entity instanceof EntityResourcefulBee && entity.world == current && entity.isEntityAlive()
                        && entity.addedToChunk && inBeeCensus(entity)) ++count;
            }
            return count;
        }

        private void publish(RuntimeException failure) {
            if (finished) return;
            finished = true;
            proof.addProperty("status", failure == null ? "COMPLETE" : "ABORTED");
            proof.addProperty("error", failure == null ? null : failure.toString());
            try {
                byte[] bytes = (JSON.toJson(proof) + "\n").getBytes(StandardCharsets.UTF_8);
                require(bytes.length <= MAX_WITNESS_BYTES, "Witness exceeds offline byte limit");
                Files.write(output, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                LOG.info("RB_R75 {} {} {}", failure == null ? "WINDOW_COMPLETE" : "WINDOW_ABORTED", runId, hex(sha256().digest(bytes)));
            } catch (IOException | RuntimeException writeFailure) {
                LOG.error("RB_R75 could not publish witness; no evidence may be replayed", writeFailure);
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

        JsonObject finish(WorldServer world) {
            Entity found = world.getEntityFromUuid(uuid);
            // Final cancellation state, not the state at this listener's dispatch priority.
            row.addProperty("cancelled", event.isCanceled());
            row.addProperty("end", found == null ? "missing" : found != entity ? "different"
                    : entity.world == world && uuid.equals(entity.getUniqueID()) && entity.isEntityAlive() && entity.addedToChunk
                    ? "same_alive" : "not_live");
            return row;
        }
    }

    private static final class NestRow {
        final BlockPos pos;
        final JsonObject json;
        NestRow(BlockPos pos, JsonObject json) { this.pos = pos; this.json = json; }
    }

    private static boolean settings(WorldServer world) {
        return world.getSeed() == SEED && world.provider.getDimensionType() == DimensionType.OVERWORLD
                && world.getWorldInfo().getTerrainType() == WorldType.DEFAULT && world.getActualHeight() == 256
                && world.getWorldInfo().getGeneratorOptions().isEmpty() && world.getWorldInfo().isMapFeaturesEnabled()
                && !world.getWorldInfo().isHardcoreModeEnabled() && !world.getWorldInfo().areCommandsAllowed()
                && world.getWorldInfo().getGameType() == GameType.SURVIVAL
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

    private static JsonObject identity(String portHash, String probeHash) throws IOException {
        Loader loader = Loader.instance();
        TreeSet<String> mods = new TreeSet<>();
        for (ModContainer mod : loader.getActiveModList()) mods.add(mod.getModId());
        Set<String> required = new HashSet<>(Arrays.asList("farmers_future_delight", "resourcefulbees", ID));
        Set<String> builtins = new HashSet<>(Arrays.asList("FML", "forge", "mcp", "minecraft"));
        require(mods.containsAll(required) && (required.size() + builtins.size() >= mods.size())
                && unionContainsAll(required, builtins, mods), "Unexpected active mods: " + mods);
        ModContainer ffd = loader.getIndexedModList().get("farmers_future_delight");
        require(FORGE.equals(ForgeVersion.getVersion()) && ffd != null && "1.7.1".equals(ffd.getVersion()), "Wrong Forge or FFD version");
        require(FFD_SHA.equals(hashSource(ffd)), "FFD is not official Curse 9983436");
        require(portHash.equals(hashSource(loader.getIndexedModList().get("resourcefulbees"))), "Port differs from frozen plan");
        require(probeHash.equals(hashSource(loader.getIndexedModList().get(ID))), "Probe differs from frozen plan");
        JsonObject data = new JsonObject();
        data.addProperty("forge", FORGE);
        data.addProperty("ffd_version", "1.7.1");
        data.addProperty("ffd_curse_file", "9983436");
        data.addProperty("ffd_sha256", FFD_SHA);
        data.addProperty("port_sha256", portHash);
        data.addProperty("probe_sha256", probeHash);
        data.add("active_mods", JSON.toJsonTree(mods));
        data.addProperty("host", "integrated");
        data.addProperty("seed", SEED);
        data.addProperty("dimension", 0);
        data.addProperty("preset", "normal");
        return data;
    }

    private static boolean unionContainsAll(Set<String> required, Set<String> builtins, Set<String> mods) {
        Set<String> allowed = new HashSet<>(required);
        allowed.addAll(builtins);
        return allowed.containsAll(mods);
    }

    private static String hashSource(ModContainer mod) throws IOException {
        require(mod != null && mod.getSource() != null, "Missing mod source JAR");
        Path source = mod.getSource().toPath();
        require(Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS), "Expected release JAR for " + mod.getModId());
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(source)) {
            byte[] buffer = new byte[32768];
            for (int n; (n = in.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return hex(digest.digest());
    }

    private static int integer(JsonElement value, int min, int max) {
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                && value.getAsString().matches("-?(0|[1-9][0-9]*)"), "Invalid plan integer");
        int result = Integer.parseInt(value.getAsString());
        require(result >= min && result <= max, "Plan integer outside bounds");
        return result;
    }

    private static String text(JsonObject object, String key) {
        JsonElement value = object.get(key);
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(), "Missing plan text: " + key);
        return value.getAsString();
    }

    private static void digest(String value) { require(value.matches("[0-9a-f]{64}"), "Invalid SHA-256"); }
    private static BlockPos block(Entity entity) { return new BlockPos(entity.posX, entity.posY, entity.posZ); }

    private static JsonArray position(Number x, Number y, Number z) {
        JsonArray xyz = new JsonArray();
        xyz.add(x);
        xyz.add(y);
        xyz.add(z);
        return xyz;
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

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
