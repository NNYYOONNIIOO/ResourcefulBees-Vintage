package rb26.endscout;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.common.config.WorldGenConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.TheEndBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Blind reads of the live Normal End's native noise and quart biome source. */
@Mod(value = EndScoutEntry.MOD_ID, dist = Dist.CLIENT)
public final class EndScoutEntry {
    static final String MOD_ID = "rb26_end_blind_scout";
    private static final String PREFIX = "rb26.endscout.";
    private static final String WORLD = "RB26 End Blind Scout";
    private static final String PLATFORM = "rb-26.3";
    private static final Map<String, String> VERSIONS = Map.of("minecraft", "26.3", "neoforge", "26.3.0.46-beta",
            "resourcefulbees", "2.0.1-alpha.1", "olympus", "1.9.5", "jei", "31.9.0.56", MOD_ID, "1.0.0");
    private static final Gson JSON = new Gson();

    private volatile Path game;
    private volatile EndProtocol protocol;
    private volatile boolean closed;

    public EndScoutEntry() {
        if (System.getProperty(PREFIX + "game") == null) return;
        NeoForge.EVENT_BUS.addListener(this::clientTick);
        NeoForge.EVENT_BUS.addListener(this::levelLoad);
        NeoForge.EVENT_BUS.addListener(this::chunkLoad);
    }

    private void clientTick(ClientTickEvent.Post ignored) {
        Minecraft mc = Minecraft.getInstance();
        if (closed) {
            // Finish ordinary login and shut down normally. Those later ticks are outside the scout.
            if (mc.player != null) mc.stop();
            return;
        }
        if (game != null || !(mc.gui.screen() instanceof TitleScreen title) || mc.gui.overlay() != null) return;
        try {
            Path dir = mc.gameDirectory.toPath().toRealPath();
            require(dir.equals(Path.of(System.getProperty(PREFIX + "game")).toRealPath())
                    && dir.getParent().getFileName().toString().equals("rb-active-instance")
                    && UUID.fromString(runId()).toString().equals(runId())
                    && Files.readString(dir.resolve(".rb26-end-scout")).strip().equals(runId()), "Wrong shared slot or run marker");
            Path saves = dir.resolve("saves");
            if (Files.exists(saves)) {
                try (var entries = Files.list(saves)) {
                    require(entries.findAny().isEmpty(), "Expected a fresh save root");
                }
            }
            protocol = EndProtocol.read(dir, System.getProperty(PREFIX + "protocol.sha256"));
            game = dir;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, new LevelSettings(WORLD, GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(seed(), true, false), lookup -> lookup.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions(), title);
        } catch (Exception error) {
            log("STARTUP_FAILED " + runId() + " " + error);
            error.printStackTrace(System.out);
            mc.stop();
        }
    }

    private void levelLoad(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !Level.END.equals(level.dimension())) return;
        require(game != null && !closed, "Unexpected End Load");
        var report = new LinkedHashMap<String, Object>();
        report.put("schema", "rb26-end-scout-witness/v1");
        report.put("run_id", runId());
        report.put("protocol_sha256", protocol.digest());
        report.put("world_seed", level.getSeed());
        try {
            collect(level, report);
        } catch (Exception error) {
            report.put("status", "FAIL");
            report.put("reason", error.toString());
            error.printStackTrace(System.out);
        }
        try {
            String digest = publish(game.resolve("end-witness.json"), report);
            log("SCOUT_CLOSED " + runId() + " " + report.get("status") + " " + digest);
        } catch (IOException error) {
            throw new IllegalStateException("Could not publish End witness", error);
        } finally {
            closed = true;
        }
    }

    private void chunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level) EndScoutFence.chunkLoad(level);
    }

    private void collect(ServerLevel level, Map<String, Object> report) throws Exception {
        var server = level.getServer();
        var cache = level.getChunkSource();
        var options = server.getWorldGenSettings().options();
        var data = server.getWorldData();
        require(server instanceof IntegratedServer && server.isSameThread() && server.getLevel(Level.END) == level
                && server.overworld() != null && data.overworldData().isInitialized() && WORLD.equals(data.getLevelName())
                && !data.isDebugWorld() && !data.isFlatWorld() && level.getSeed() == seed() && options.seed() == seed()
                && options.generateStructures() && !options.generateBonusChest() && data.getGameType() == GameType.SURVIVAL
                && data.getDifficulty() == Difficulty.NORMAL && server.getGameRules().get(GameRules.SPAWN_MOBS),
                "Wrong fresh Normal integrated End world/options");
        var stem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(LevelStem.END);
        var generator = cache.getGenerator();
        require(stem != null && stem.generator() == generator && stem.type() == level.dimensionTypeRegistration()
                && level.dimensionTypeRegistration().is(BuiltinDimensionTypes.END), "End is not the actual registered stem");
        require(generator.getClass() == NoiseBasedChunkGenerator.class
                && generator.getBiomeSource().getClass() == TheEndBiomeSource.class, "Unexpected End generator or biome source");
        var noise = (NoiseBasedChunkGenerator) generator;
        var settings = noise.generatorSettings().value();
        RandomState randomState = cache.randomState();
        require(noise.stable(NoiseGeneratorSettings.END) && noise.getMinY() == 0 && noise.getGenDepth() == 128
                && level.getMinY() == 0 && level.getHeight() >= 128 && settings.defaultBlock().is(Blocks.END_STONE)
                && settings.defaultFluid().isAir() && randomState != null && cache.getGeneratorState().randomState() == randomState,
                "Unexpected native End noise bounds, material or RandomState");
        var versions = new HashMap<String, String>();
        for (String id : VERSIONS.keySet()) {
            versions.put(id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion().toString());
        }
        require(versions.equals(VERSIONS), "Unexpected loaded versions: " + versions);
        report.put("versions", versions);
        report.put("code_sources", Map.of("engine", origin(ServerLevel.class, "engine"),
                "rb", origin(WorldGenConfig.class, "rb"), "neoforge", origin(NeoForge.class, "neoforge"),
                "sidecar", origin(EndScoutEntry.class, "sidecar")));
        report.put("world", Map.ofEntries(Map.entry("dimension", "minecraft:the_end"), Map.entry("preset", "normal"),
                Map.entry("fresh", true), Map.entry("game_mode", "survival"), Map.entry("difficulty", "normal"),
                Map.entry("structures", true), Map.entry("bonus_chest", false), Map.entry("mob_spawning", true),
                Map.entry("generator", generator.getClass().getName()), Map.entry("noise_settings", "minecraft:end"),
                Map.entry("biome_source", generator.getBiomeSource().getClass().getName()), Map.entry("min_y", 0),
                Map.entry("noise_height", 128), Map.entry("same_registered_stem_and_random_state", true)));
        checkBoundary(level, report, "before");
        log("SCOUT_OPEN " + runId());
        BiomeResolver biomes = generator.getBiomeSource().createUncachedResolver(randomState);
        var columns = protocol.rules().getAsJsonObject("columns");
        int[] offsets = columns.getAsJsonArray("offsets_xz").asList().stream().mapToInt(value -> value.getAsInt()).toArray();
        int quartY = QuartPos.fromBlock(columns.get("native_biome_y").getAsInt());
        int minimumHits = columns.get("minimum_joint_hits_of_16").getAsInt();
        var layers = protocol.rules().getAsJsonObject("layers");
        var centralRules = layers.getAsJsonObject("central_end");
        String centralBiome = centralRules.getAsJsonObject("central_native_biomes").get(PLATFORM).getAsString();
        var frame = new ArrayList<int[]>();
        var reads = new Columns(level, noise, randomState, biomes, offsets, quartY, minimumHits);
        var central = reads.scan(centralRules, centralBiome, frame);
        var outer = reads.scan(layers.getAsJsonObject("outer_geometry"), null, null);
        require(cache == level.getChunkSource() && generator == cache.getGenerator() && randomState == cache.randomState(),
                "Live End native source changed during scout");
        checkBoundary(level, report, "after");
        String rawHash = publish(game.resolve("end-raw.json"), Map.of(
                "schema", "rb-end-blind-scout/v1", "platform", PLATFORM, "run_id", runId(), "protocol_sha256", protocol.digest(),
                "world_seed", level.getSeed(), "central_end", Map.of("rows", central, "frame", frame),
                "outer_geometry", Map.of("rows", outer)));
        report.put("raw_sha256", rawHash);
        report.put("central_frame_chunks", frame.size());
        report.put("native_column_reads", (central.size() + outer.size()) * offsets.length * offsets.length);
        boolean adequate = frame.size() >= centralRules.get("minimum_frame_chunks").getAsInt();
        report.put("status", adequate ? "SCOUTED" : "UNAVAILABLE");
        if (!adequate) report.put("reason", "short_central_frame");
    }

    private record Columns(ServerLevel level, NoiseBasedChunkGenerator generator, RandomState randomState,
                           BiomeResolver biomes, int[] offsets, int quartY, int minimumHits) {
        List<Object> scan(JsonObject layer, String centralBiome, List<int[]> frame) {
            JsonArray bounds = layer.getAsJsonArray("chunk_axis_bounds_inclusive");
            int low = bounds.get(0).getAsInt(), high = bounds.get(1).getAsInt(), stride = layer.get("chunk_stride").getAsInt();
            int inner = layer.get("min_block_radius").getAsInt(), outer = layer.get("max_block_radius").getAsInt();
            var rows = new ArrayList<Object>();
            for (int cz = low; cz <= high; cz += stride) {
                for (int cx = low; cx <= high; cx += stride) {
                    if (!EndProtocol.fits(cx, cz, inner, outer)) continue;
                    var points = new ArrayList<List<Object>>();
                    int hits = 0;
                    for (int oz : offsets) {
                        for (int ox : offsets) {
                            int x = cx * 16 + ox, z = cz * 16 + oz;
                            String biome = biomes.getNoiseBiome(QuartPos.fromBlock(x), quartY, QuartPos.fromBlock(z))
                                    .unwrapKey().orElseThrow().identifier().toString();
                            int top = top(x, z);
                            points.add(List.of(biome, top));
                            if (top >= 0 && biome.equals(centralBiome)) hits++;
                        }
                    }
                    rows.add(List.of(cx, cz, points));
                    if (frame != null && hits >= minimumHits) frame.add(new int[]{cx, cz});
                }
            }
            return rows;
        }

        private int top(int x, int z) {
            var column = generator.getBaseColumn(x, z, level, randomState);
            for (int y = 127; y >= 0; y--) {
                var state = column.getBlock(y);
                if (state.isAir()) continue;
                require(state.is(Blocks.END_STONE), "Unexpected highest block at " + x + "," + y + "," + z + ": " + state);
                return y;
            }
            return -1;
        }
    }

    private static void checkBoundary(ServerLevel level, Map<String, Object> report, String phase) {
        var server = level.getServer();
        var cache = level.getChunkSource();
        require(cache instanceof EndScoutFence.CacheHook && cache.chunkMap instanceof EndScoutFence.HolderView,
                "End counter mixins absent");
        var snapshot = new LinkedHashMap<String, Long>();
        snapshot.put("server_tick", (long) server.getTickCount());
        snapshot.put("overworld_game_time", server.overworld().getGameTime());
        snapshot.put("end_game_time", level.getGameTime());
        snapshot.put("end_players", (long) level.players().size());
        snapshot.put("server_players", (long) server.getPlayerCount());
        snapshot.put("loaded_chunks", (long) cache.getLoadedChunksCount());
        snapshot.putAll(((EndScoutFence.HolderView) cache.chunkMap).rb26End$holders());
        snapshot.putAll(EndScoutFence.counters(level));
        report.put(phase, snapshot);
        require(snapshot.values().stream().allMatch(count -> count == 0), "Nonzero End scout boundary: " + phase + " " + snapshot);
    }

    private static String origin(Class<?> type, String key) throws Exception {
        var source = type.getProtectionDomain().getCodeSource();
        require(source != null && "file".equals(source.getLocation().getProtocol()), "Invalid " + key + " code source");
        Path live = Path.of(source.getLocation().toURI()).toRealPath();
        require(live.equals(Path.of(System.getProperty(PREFIX + "source." + key)).toRealPath()), "Wrong " + key + " code source: " + live);
        return live.toString();
    }

    private static String publish(Path path, Map<String, Object> value) throws IOException {
        byte[] bytes = (JSON.toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
        try (var file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
        return EndProtocol.sha(bytes);
    }

    private long seed() { return protocol.seed(); }
    private static String runId() { return System.getProperty(PREFIX + "id"); }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
    private static void log(String text) { System.out.println("RB26ENDSCOUT " + text); }
}
