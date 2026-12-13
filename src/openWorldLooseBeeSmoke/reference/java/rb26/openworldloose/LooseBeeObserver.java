package rb26.openworldloose;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.mojang.logging.LogUtils;
import com.teamresourceful.resourcefulbees.common.config.GeneralConfig;
import com.teamresourceful.resourcefulbees.common.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.StringReader;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

@Mod(value = LooseBeeObserver.ID, dist = Dist.CLIENT)
public final class LooseBeeObserver {
    static final String ID = "rb26_open_world_loose_bee_smoke";
    private static final String PLAN_V1 = "rb26-open-world-loose-bee-plan/v1", PLAN_V2 = "rb26-open-world-loose-bee-plan/v2";
    private static final Set<String> PLAN_V1_FIELDS = Set.of(
            "schema", "protocol_sha256", "scout_sha256", "run_id", "world", "anchor", "survey", "probe_sha256");
    private static final Set<String> PLAN_V2_FIELDS = Set.of(
            "schema", "protocol_sha256", "scout_sha256", "run_id", "world", "anchor", "survey", "probe_sha256",
            "world_seed", "terrain_pair_sha256");
    private static final String PROTOCOL = "f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6";
    private static final String PATCHED = "c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c";
    private static final String NEO = "eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b";
    private static final Map<String, String> MODS = Map.ofEntries(
            Map.entry("minecraft", "26.3"), Map.entry("neoforge", "26.3.0.46-beta"),
            Map.entry("resourcefulbees", "2.0.1-alpha.1"), Map.entry("olympus", "1.9.5"),
            Map.entry("geckolib", "5.5.7"), Map.entry("resourcefullib", "6.0.1"),
            Map.entry("resourcefulconfig", "6.0.1"), Map.entry("jade", "26.3.1+neoforge"),
            Map.entry("pipez", "1.2.33+26.3"), Map.entry("jei", "31.9.0.56"),
            Map.entry("mezz_config", "0.6.6"), Map.entry(ID, "1.0.0"));
    private static final long LEGACY_SEED = 1313166164L;
    private static final int DISTANCE = 10, RADIUS = 128, WARMUP = 1200, SAMPLE = 6000;
    private static final int MAX_JOINS = 4096;
    private static final String PLAINS = "minecraft:plains";
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();

    public LooseBeeObserver(IEventBus modBus) {
        String plan = System.getProperty("rb26.looseBee.plan"), output = System.getProperty("rb26.looseBee.witness");
        if (plan == null && output == null) return;
        try {
            Window window = new Window(plan, output);
            modBus.addListener(FMLLoadCompleteEvent.class, event -> register(window));
        } catch (Exception error) {
            LOG.error("RB26_LOOSE_WINDOW DISABLED", error);
        }
    }

    private static void register(Window window) {
        try {
            // Verify jar origins before any world ticks; the observer never hashes jars inside a window.
            window.proof.put("runtime", identity(window.probeHash, window.worldSeed));
            long pid = window.v2 ? ProcessHandle.current().pid() : 0L;
            var bus = NeoForge.EVENT_BUS;
            bus.addListener(EventPriority.LOWEST, LevelTickEvent.Pre.class, window::pre);
            bus.addListener(EventPriority.LOWEST, LevelTickEvent.Post.class, window::post);
            bus.addListener(EventPriority.LOWEST, true, EntityJoinLevelEvent.class, window::join);
            bus.addListener(EventPriority.LOWEST, LevelEvent.Unload.class, window::unload);
            if (window.v2) LOG.info("RB26_LOOSE_WINDOW PLAN_FROZEN {} {} {}", window.run, window.planHash, pid);
            else LOG.info("RB26_LOOSE_WINDOW PLAN_FROZEN {} {}", window.run, window.planHash);
        } catch (Exception error) {
            LOG.error("RB26_LOOSE_WINDOW DISABLED", error);
        }
    }

    private static final class Window {
        private final String run, world, planHash, probeHash;
        private final boolean v2;
        private final long worldSeed;
        private final BlockPos anchor;
        private final Path output;
        private final Map<String, Object> proof = new LinkedHashMap<>();
        private final List<long[]> ticks = new ArrayList<>();
        private final List<Map<String, Object>> joins = new ArrayList<>();
        private final List<Candidate> pending = new ArrayList<>();
        private final Set<UUID> seen = new HashSet<>();
        private ServerLevel level;
        private ServerPlayer player;
        private BiomeManager biomes;
        private double x, y, z;
        private long opened = -1, next = -1;
        private boolean finished;

        Window(String planFile, String witnessFile) throws IOException {
            require(planFile != null && witnessFile != null, "Supply both plan and witness properties");
            Path plan = Path.of(planFile).normalize();
            output = Path.of(witnessFile).normalize();
            require(plan.isAbsolute() && output.isAbsolute() && !plan.equals(output)
                    && Files.isRegularFile(plan, LinkOption.NOFOLLOW_LINKS) && Files.size(plan) <= 8192
                    && Files.isDirectory(output.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(output, LinkOption.NOFOLLOW_LINKS), "Expected a frozen plan and a new absolute witness path");
            var raw = Files.readAllBytes(plan);
            require(raw.length <= 8192, "Plan too large");
            planHash = sha256(raw);
            String text = new String(raw, StandardCharsets.UTF_8);
            var json = JsonParser.parseString(text).getAsJsonObject();
            v2 = json.get("schema") instanceof JsonPrimitive version && version.isString() && PLAN_V2.equals(version.getAsString());
            if (v2) json = strictPlan(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString());
            require(json.keySet().equals(v2 ? PLAN_V2_FIELDS : PLAN_V1_FIELDS)
                    && (v2 || PLAN_V1.equals(json.get("schema").getAsString()))
                    && PROTOCOL.equals(planText(json, "protocol_sha256", v2)), "Wrong plan schema or protocol");
            if (v2) {
                String seed = planString(json, "world_seed");
                require(seed.matches("0|-?[1-9][0-9]{0,18}"), "Expected canonical signed decimal world_seed");
                worldSeed = Long.parseLong(seed);
                require(planString(json, "terrain_pair_sha256").matches("[0-9a-f]{64}"), "Invalid terrain pair hash");
            } else {
                worldSeed = LEGACY_SEED;
            }
            run = planText(json, "run_id", v2);
            world = planText(json, "world", v2);
            var scoutHash = planText(json, "scout_sha256", v2);
            probeHash = planText(json, "probe_sha256", v2);
            require(run.equals(UUID.fromString(run).toString()) && world.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}")
                    && scoutHash.matches("[0-9a-f]{64}") && probeHash.matches("[0-9a-f]{64}"), "Invalid plan identity");
            var pos = json.getAsJsonArray("anchor");
            require(pos.size() == 3, "Expected a single feet-block XYZ");
            // v2 covers the R85 spread lattice; host replay still binds the exact selected anchor to the pair.
            int bound = v2 ? 1536 : 256;
            anchor = new BlockPos(number(pos.get(0), -bound, bound, v2), number(pos.get(1), -64, 318, v2),
                    number(pos.get(2), -bound, bound, v2));
            require(anchor.getX() % 64 == 0 && anchor.getZ() % 64 == 0, "Anchor outside blind lattice");
            JsonObject scout = json.getAsJsonObject("survey");
            require(scout.keySet().equals(Set.of("cells", "focal_cells")) && number(scout.get("cells"), 52, 52, v2) == 52,
                    "Wrong anchor cell count");
            number(scout.get("focal_cells"), 39, 52, v2);
            proof.put("schema", "rb26-open-world-loose-bee-witness/v1");
            proof.put("run_id", run);
            proof.put("world", world);
            proof.put("plan_sha256", planHash);
            proof.put("protocol_sha256", PROTOCOL);
            proof.put("scout_sha256", scoutHash);
            proof.put("ticks", ticks);
            proof.put("joins", joins);
        }

        private void pre(LevelTickEvent.Pre event) { tick(event.getLevel(), true); }
        private void post(LevelTickEvent.Post event) { tick(event.getLevel(), false); }

        private void tick(Level candidate, boolean pre) {
            if (finished || !(candidate instanceof ServerLevel current) || !current.dimension().equals(Level.OVERWORLD)
                    || !(current.getServer() instanceof IntegratedServer server) || !server.isSameThread()
                    || (level != null && level != current)) return;
            try {
                if (level == null) {
                    if (!pre || !world.equals(server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString())) return;
                    var ready = available(current);
                    long day = Math.floorMod(current.getDefaultClockTime(), 24000L);
                    if (ready == null || !ready.onGround() || day >= 1000 || current.isRaining() || current.isThundering()
                            || server.getWeatherData().isRaining() || server.getWeatherData().isThundering()) return;
                    require(settings(current, server, worldSeed), "Unexpected normal-world controls");
                    level = current;
                    biomes = current.getBiomeManager().withDifferentSource(this::quartFromVisibleChunk);
                    require(PLAINS.equals(biome(anchor)), "Frozen anchor is not loaded Plains at feet Y");
                    player = ready;
                    x = player.getX(); y = player.getY(); z = player.getZ();
                    proof.put("player", Map.of("uuid", player.getUUID().toString(), "position", List.of(x, y, z),
                            "view_distance", DISTANCE, "simulation_distance", DISTANCE, "biome", PLAINS));
                    proof.put("start_day_tick", day);
                    LOG.info("RB26_LOOSE_WINDOW WINDOW_START {} {}", run, level.getGameTime());
                }
                require(settings(current, server, worldSeed) && available(current) == player
                                && player.getX() == x && player.getY() == y && player.getZ() == z,
                        "Player, anchor, effective distances or world controls changed");
                long now = current.getGameTime();
                if (pre) {
                    require(now >= 0 && opened == -1 && (next == -1 || next == now), "Nonconsecutive world tick PRE");
                    opened = now;
                } else {
                    require(opened >= 0 && now > opened && now - opened == 1, "Missing or invalid world tick POST");
                    for (Candidate row : pending) row.finish(current);
                    pending.clear();
                    ticks.add(new long[]{opened, now});
                    next = now;
                    opened = -1;
                    if (ticks.size() == WARMUP) proof.put("warmup_residents", residents());
                    if (ticks.size() == WARMUP + SAMPLE) publish(null);
                }
            } catch (Exception error) {
                publish(error);
            }
        }

        private ServerPlayer available(ServerLevel current) {
            var list = current.getServer().getPlayerList();
            var online = list.getPlayers();
            if (list.getViewDistance() != DISTANCE || list.getSimulationDistance() != DISTANCE
                    || online.size() != 1 || current.players().size() != 1) return null;
            var one = online.getFirst();
            return !(one instanceof FakePlayer) && one.level() == current && current.players().getFirst() == one
                    && one.connection != null && one.connection.getConnection().isMemoryConnection()
                    && one.connection.getConnection().isConnected() && current.getEntities().get(one.getUUID()) == one
                    && one.isAlive() && !one.isRemoved() && !one.isPassenger() && !one.isSleeping()
                    && one.gameMode() == GameType.SURVIVAL && anchor.equals(one.blockPosition())
                    && current.getChunkSource().chunkMap.isChunkTracked(one, anchor.getX() >> 4, anchor.getZ() >> 4) ? one : null;
        }

        private Holder<Biome> quartFromVisibleChunk(int qx, int qy, int qz) {
            var holder = level.getChunkSource().chunkMap.getVisibleChunkIfPresent(ChunkPos.pack(qx >> 2, qz >> 2));
            if (holder != null && holder.getChunkIfPresent(ChunkStatus.FULL) instanceof LevelChunk chunk)
                return chunk.getNoiseBiome(qx, qy, qz);
            throw new IllegalStateException("Required biome quart not already FULL: " + qx + "/" + qy + "/" + qz);
        }

        private String biome(BlockPos position) {
            return biomes.getBiome(position).unwrapKey().orElseThrow().identifier().toString();
        }

        private void join(EntityJoinLevelEvent event) {
            if (finished || level == null || level != event.getLevel() || !level.getServer().isSameThread()
                    || opened < 0 || ticks.size() < WARMUP || event.loadedFromDisk()) return;
            Entity entity = event.getEntity();
            if (!(entity instanceof ResourcefulBee) && entity.getClass() != Bat.class) return;
            if (entity.isPassenger() || !inside(entity.blockPosition())) return;
            var stack = NativeJoinPath.capture();
            if (stack.isEmpty()) return;
            try {
                UUID uuid = entity.getUUID();
                require(entity.level() == level && !entity.isAddedToLevel() && level.getEntities().get(uuid) == null
                        && !player.getUUID().equals(uuid) && joins.size() < MAX_JOINS && seen.add(uuid), "Duplicate or pre-existing native join");
                var pos = entity.blockPosition();
                var row = new LinkedHashMap<String, Object>();
                row.put("tick", opened);
                row.put("uuid", uuid.toString());
                row.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
                row.put("biome", biome(pos));
                row.put("species", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
                row.put("stack", stack);
                joins.add(row);
                pending.add(new Candidate(uuid, entity, event, row));
            } catch (RuntimeException error) {
                publish(error);
            }
        }

        private boolean inside(BlockPos pos) {
            long dx = (long) pos.getX() - anchor.getX(), dz = (long) pos.getZ() - anchor.getZ();
            return Math.abs(dx) <= RADIUS && Math.abs(dz) <= RADIUS && dx * dx + dz * dz <= RADIUS * RADIUS;
        }

        private int residents() {
            int result = 0;
            for (Entity entity : level.getEntities().getAll()) {
                if (entity instanceof ResourcefulBee && entity.level() == level && entity.isAddedToLevel()
                        && entity.isAlive() && !entity.isRemoved() && inside(entity.blockPosition())) ++result;
            }
            return result;
        }

        private void unload(LevelEvent.Unload event) {
            if (!finished && level != null && event.getLevel() == level && level.getServer().isSameThread())
                publish(new IllegalStateException("Overworld unloaded before the window completed"));
        }

        private void publish(Exception failure) {
            finished = true;
            proof.put("status", failure == null ? "COMPLETE" : "ABORTED");
            proof.put("error", failure == null ? null : failure.toString());
            try {
                byte[] bytes = (JSON.toJson(proof) + "\n").getBytes(StandardCharsets.UTF_8);
                Files.write(output, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                if (failure != null) {
                    LOG.info("RB26_LOOSE_WINDOW WINDOW_ABORTED {}", run);
                    LOG.warn("RB26_LOOSE_WINDOW no accepted evidence", failure);
                } else if (v2) {
                    LOG.info("RB26_LOOSE_WINDOW WINDOW_COMPLETE {} {}", run, sha256(bytes));
                } else {
                    LOG.info("RB26_LOOSE_WINDOW WINDOW_COMPLETE {}", run);
                }
            } catch (IOException | RuntimeException writeError) {
                LOG.error("RB26_LOOSE_WINDOW could not publish a new witness", writeError);
            } finally {
                pending.clear(); seen.clear(); level = null; biomes = null; player = null;
            }
        }
    }

    private record Candidate(UUID uuid, Entity entity, EntityJoinLevelEvent event, Map<String, Object> row) {
        void finish(ServerLevel level) {
            Entity found = level.getEntities().get(uuid);
            row.put("cancelled", event.isCanceled());
            row.put("end", found == null ? "missing" : found != entity ? "different" :
                    entity.level() == level && uuid.equals(entity.getUUID()) && entity.isAddedToLevel()
                    && entity.isAlive() && !entity.isRemoved() ? "same_alive" : "not_live");
        }
    }

    private static boolean settings(ServerLevel level, IntegratedServer server, long worldSeed) {
        var data = server.getWorldData();
        var options = server.getWorldGenSettings().options();
        var generator = level.getChunkSource().getGenerator();
        var rules = level.getGameRules();
        return seedsMatch(worldSeed, level.getSeed(), options.seed()) && options.generateStructures() && !options.generateBonusChest()
                && !data.isHardcore() && !data.isAllowCommands() && !data.isDebugWorld() && !data.isFlatWorld() && !server.isPublished()
                && data.getDifficulty() == Difficulty.NORMAL && data.getGameType() == GameType.SURVIVAL
                && level.getMinY() == -64 && level.getHeight() == 384
                && generator instanceof NoiseBasedChunkGenerator noise && noise.stable(NoiseGeneratorSettings.OVERWORLD)
                && noise.getBiomeSource() instanceof MultiNoiseBiomeSource biomes && biomes.stable(MultiNoiseBiomeSourceParameterLists.OVERWORLD)
                && WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2
                && GeneralConfig.enableDevBees && GeneralConfig.enableSupporterBees
                && rules.get(GameRules.SPAWN_MOBS) && rules.get(GameRules.ADVANCE_TIME) && rules.get(GameRules.ADVANCE_WEATHER)
                && !server.tickRateManager().isFrozen() && server.tickRateManager().tickrate() == 20F;
    }

    private static boolean seedsMatch(long worldSeed, long levelSeed, long optionsSeed) {
        return levelSeed == worldSeed && optionsSeed == worldSeed;
    }

    private static Map<String, Object> identity(String probeHash, long worldSeed) throws IOException, URISyntaxException {
        var actual = new TreeMap<String, String>();
        for (var info : ModList.get().getMods()) actual.put(info.getModId(), info.getVersion().toString());
        require(MODS.equals(actual), "Unexpected active mod versions: " + actual);
        var hashes = Map.of("patched", hashSource(NaturalSpawner.class), "neoforge", hashSource(NeoForge.class),
                "probe", hashSource(LooseBeeObserver.class));
        require(hashes.equals(Map.of("patched", PATCHED, "neoforge", NEO, "probe", probeHash)), "Loaded jar differs from plan/pins");
        var rb = source(ResourcefulBee.class);
        require(Files.isDirectory(rb) && rb.equals(source(WorldGenConfig.class)), "RB must come from audited exploded classes");
        return runtimeProof(worldSeed, actual, hashes, rb);
    }

    private static Map<String, Object> runtimeProof(long worldSeed, Map<String, String> actual, Map<String, String> hashes, Path rb) {
        return Map.of("baseline", "source-rebuild-26.3", "seed", worldSeed, "dimension", "minecraft:overworld", "preset", "normal",
                "host", "integrated", "active_mods", actual, "loaded_sha256", hashes, "rb_code_source", rb.toUri().toString());
    }

    private static Path source(Class<?> type) throws URISyntaxException, IOException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    }

    private static String hashSource(Class<?> type) throws IOException, URISyntaxException {
        var path = source(type);
        require(Files.isRegularFile(path), "Expected a fixed source JAR: " + path);
        var md = digest();
        try (var stream = Files.newInputStream(path)) {
            byte[] bytes = new byte[32768];
            for (int n; (n = stream.read(bytes)) != -1; ) md.update(bytes, 0, n);
        }
        return hex(md.digest());
    }

    private static JsonObject strictPlan(String text) throws IOException {
        // Keep the legacy read path for v1; v2 must not promote unquoted tokens to strings or shadow fields.
        try (var reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            var json = readPlanObject(reader);
            require(reader.peek() == JsonToken.END_DOCUMENT, "Trailing plan data");
            return json;
        }
    }

    private static JsonObject readPlanObject(JsonReader reader) throws IOException {
        var json = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            require(!json.has(name), "Duplicate plan field: " + name);
            json.add(name, reader.peek() == JsonToken.BEGIN_OBJECT ? readPlanObject(reader) : JsonParser.parseReader(reader));
        }
        reader.endObject();
        return json;
    }

    private static String planString(JsonObject json, String name) {
        if (json.get(name) instanceof JsonPrimitive value && value.isString()) return value.getAsString();
        throw new IllegalStateException("Expected a JSON string: " + name);
    }

    private static String planText(JsonObject json, String name, boolean v2) {
        return v2 ? planString(json, name) : json.get(name).getAsString();
    }

    private static int number(JsonElement token, int low, int high, boolean v2) {
        require(!v2 || token instanceof JsonPrimitive value && value.isNumber(), "Expected a JSON number");
        String value = token.getAsString();
        require(value.matches("-?(0|[1-9][0-9]*)"), "Expected integer");
        int number = Integer.parseInt(value);
        require(number >= low && number <= high, "Integer outside plan bounds");
        return number;
    }

    private static String sha256(byte[] bytes) { return hex(digest().digest(bytes)); }
    private static String hex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static void require(boolean test, String detail) { if (!test) throw new IllegalStateException(detail); }
}
