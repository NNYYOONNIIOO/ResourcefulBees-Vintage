package rb26.endscout;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.common.config.GeneralConfig;
import com.teamresourceful.resourcefulbees.common.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.common.lib.tags.ModBlockTags;
import com.teamresourceful.resourcefulbees.common.world.gen.BeeNestFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.TheEndBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import rb26.openworld.EndNestRows;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Mod(value = EndCensusEntry.MOD_ID, dist = Dist.CLIENT)
public final class EndCensusEntry {
    static final String MOD_ID = "rb26_end_nest_census";
    private static final String PREFIX = "rb26.endscout."; // Reuse the pinned scout launch properties and End fence.
    private static final String WORLD = "RB26 End Central Nest Census";
    private static final String PLACED = "resourcefulbees:end_nests";
    private static final String CONFIGURED = "resourcefulbees:configured_end_nests";
    private static final Map<String, String> VERSIONS = Map.of("minecraft", "26.3", "neoforge", "26.3.0.46-beta",
            "resourcefulbees", "2.0.1-alpha.1", "olympus", "1.9.5", "jei", "31.9.0.56", MOD_ID, "1.0.0");
    private static final Gson JSON = new Gson();
    private static final Comparator<ChunkPos> ORDER = Comparator.comparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x);

    private final Map<ChunkPos, LevelChunk> fresh = new HashMap<>();
    private volatile Path game;
    private volatile JsonObject plan;
    private volatile EndProtocol protocol;
    private volatile boolean closed;

    public EndCensusEntry() {
        if (property("census.plan_sha256") == null) return;
        NeoForge.EVENT_BUS.addListener(this::clientTick);
        NeoForge.EVENT_BUS.addListener(this::onEndLoad);
        NeoForge.EVENT_BUS.addListener(this::onChunkLoad);
    }

    private void clientTick(ClientTickEvent.Post ignored) {
        Minecraft client = Minecraft.getInstance();
        if (closed) {
            if (client.player != null) client.stop();
            return;
        }
        if (game != null || !(client.gui.screen() instanceof TitleScreen title) || client.gui.overlay() != null) return;
        try {
            Path dir = client.gameDirectory.toPath().toRealPath();
            require(dir.equals(Path.of(property("game")).toRealPath()) && dir.getParent().getFileName().toString().equals("rb-active-instance")
                    && Files.readString(dir.resolve(".rb26-end-census")).strip().equals(property("id")), "Wrong census runtime");
            Path saves = dir.resolve("saves");
            if (Files.exists(saves)) {
                try (var entries = Files.list(saves)) {
                    require(entries.findAny().isEmpty(), "Census requires a fresh save root");
                }
            }
            protocol = EndProtocol.read(dir, property("protocol.sha256"));
            byte[] bytes = Files.readAllBytes(dir.resolve("end-plan.json"));
            require(EndProtocol.sha(bytes).equals(property("census.plan_sha256")), "Frozen End plan bytes changed");
            plan = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            require(plan.get("schema").getAsString().equals("rb26-end-central-nest-plan/v1")
                    && plan.get("run_id").getAsString().equals(property("id"))
                    && protocol.digest().equals(plan.get("protocol_sha256").getAsString())
                    && EndProtocol.integer(plan.get("world_seed")) == protocol.seed(), "Wrong frozen End plan identity");
            game = dir;
            client.createWorldOpenFlows().createFreshLevel(WORLD, new LevelSettings(WORLD, GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(seed(), true, false), lookup -> lookup.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions(), title);
        } catch (Exception error) {
            error.printStackTrace(System.out);
            client.stop();
        }
    }

    private void onChunkLoad(ChunkEvent.Load event) {
        if (closed || !(event.getLevel() instanceof ServerLevel level) || !Level.END.equals(level.dimension())) return;
        EndScoutFence.chunkLoad(level);
        require(level.getServer().isSameThread() && event.isNewChunk(), "Unexpected nonfresh/asynchronous End chunk load");
        LevelChunk chunk = event.getChunk();
        require(fresh.putIfAbsent(chunk.getPos(), chunk) == null, "Duplicate End full load " + chunk.getPos());
    }

    private void onEndLoad(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !Level.END.equals(level.dimension())) return;
        require(game != null && !closed, "Unexpected End level load");
        var report = new LinkedHashMap<String, Object>();
        report.put("schema", "rb26-end-central-nest-source/v1");
        report.put("run_id", property("id"));
        report.put("plan_sha256", property("census.plan_sha256"));
        report.put("world_seed", level.getSeed());
        report.put("dimension", level.dimension().identifier().toString());
        try {
            census(level, report);
        } catch (Exception | LinkageError error) {
            report.put("status", "FAIL");
            report.put("error", error.toString());
            error.printStackTrace(System.out);
        }
        try {
            byte[] bytes = (JSON.toJson(report) + "\n").getBytes(StandardCharsets.UTF_8);
            try (var out = FileChannel.open(game.resolve("end-nests.json"), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                var buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) out.write(buffer);
                out.force(true);
            }
            log("CLOSED " + property("id") + " " + report.get("status") + " " + EndProtocol.sha(bytes));
        } catch (Exception error) {
            throw new IllegalStateException("Could not publish native End census", error);
        } finally {
            closed = true;
        }
    }

    private void census(ServerLevel level, Map<String, Object> report) throws Exception {
        checkWorld(level, report);
        var targets = plan.getAsJsonArray("targets").asList().stream().map(value -> {
            var values = value.getAsJsonArray();
            require(values.size() == 2, "Wrong target coordinate shape");
            return position(values);
        }).toList();
        var requests = plan.getAsJsonArray("requests").asList().stream().map(value -> Request.parse(value.getAsJsonArray())).toList();
        require(requests.equals(requestsFor(targets)), "Unexpected ordered End census target/halo requests");
        var before = snapshot(level);
        report.put("before", before);
        require(fresh.isEmpty() && before.values().stream().allMatch(n -> n == 0), "End was touched before the frozen requests: " + before);
        log("PLAN_FROZEN " + property("id") + " " + property("census.plan_sha256") + " targets=" + targets.size() + " requests=" + requests.size());

        var cache = level.getChunkSource();
        var completed = new HashMap<ChunkPos, ChunkAccess>();
        var returned = new ArrayList<String>();
        report.put("returned_statuses", returned);
        try (var rows = new EndNestRows(level, targets)) {
            for (Request request : requests) {
                var cell = request.cell();
                var want = request.full() ? ChunkStatus.FULL : ChunkStatus.FEATURES;
                ChunkAccess got = cache.getChunk(cell.x(), cell.z(), want, true);
                require(got != null && got.getPos().equals(cell) && got.getPersistedStatus().isOrAfter(want), "Incomplete native request " + cell);
                require(!request.full() || fresh.get(cell) == got, "No matching firsthand FULL event for " + cell);
                require(completed.putIfAbsent(cell, got) == null, "Repeated census request " + cell);
                returned.add(got.getPersistedStatus().getName());
                if (returned.size() % 48 == 0) log("NATIVE_REQUESTS " + returned.size() + "/" + requests.size());
            }
            report.put("new_full_targets", targets.stream().filter(fresh::containsKey).map(EndCensusEntry::coords).toList());
            var beforeRead = snapshot(level);
            report.put("before_read", beforeRead);
            require(beforeRead.get("disk_data_reads") == 0 && beforeRead.get("chunk_load_events") >= targets.size()
                    && beforeRead.get("provider_entries") >= requests.size() && beforeRead.get("holder_scheduling_entries") > 0,
                    "Native generation evidence is incomplete: " + beforeRead);
            rows.read(level, targets, completed, report);
            var after = snapshot(level);
            report.put("after_read", after);
            require(after.equals(beforeRead), "New chunk activity during census read");
            require(((List<?>) report.get("unattributed")).isEmpty(), "A resulting nest lacks native placement provenance");
            report.put("status", "OBSERVED");
        }
    }

    private void checkWorld(ServerLevel level, Map<String, Object> report) throws Exception {
        var server = level.getServer();
        var data = server.getWorldData();
        var options = server.getWorldGenSettings().options();
        require(server instanceof IntegratedServer && server.isSameThread() && server.getLevel(Level.END) == level
                && data.overworldData().isInitialized() && WORLD.equals(data.getLevelName()) && !data.isDebugWorld() && !data.isFlatWorld()
                && level.getSeed() == seed() && options.seed() == seed() && options.generateStructures() && !options.generateBonusChest()
                && data.getGameType() == GameType.SURVIVAL && data.getDifficulty() == Difficulty.NORMAL
                && server.getGameRules().get(GameRules.SPAWN_MOBS), "Wrong fresh Normal integrated End");
        var cache = level.getChunkSource();
        var stem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(LevelStem.END);
        var generator = cache.getGenerator();
        require(stem != null && stem.generator() == generator && stem.type() == level.dimensionTypeRegistration()
                && level.dimensionTypeRegistration().is(BuiltinDimensionTypes.END) && level.getMinY() == 0 && level.getHeight() == 256
                && generator instanceof NoiseBasedChunkGenerator noise && noise.stable(NoiseGeneratorSettings.END)
                && noise.getMinY() == 0 && noise.getGenDepth() == 128 && generator.getBiomeSource() instanceof TheEndBiomeSource
                && cache.randomState() != null && cache.getGeneratorState().randomState() == cache.randomState(),
                "Wrong live End generator, stem or RandomState");
        var versions = new HashMap<String, String>();
        for (String id : VERSIONS.keySet()) {
            versions.put(id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion().toString());
        }
        require(versions.equals(VERSIONS), "Wrong loaded versions: " + versions);
        require(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2
                && GeneralConfig.enableDevBees && GeneralConfig.enableSupporterBees, "Wrong loaded RB nest config");
        report.put("versions", versions);
        report.put("code_sources", Map.of("engine", source(ServerLevel.class, "engine"), "rb", source(BeeNestFeature.class, "rb"),
                "neoforge", source(NeoForge.class, "neoforge"), "sidecar", source(EndCensusEntry.class, "sidecar")));
        var biome = level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.THE_END);
        var placement = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE)
                .getOrThrow(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.parse(PLACED))).value();
        var configured = placement.feature();
        require(configured.unwrapKey().orElseThrow().identifier().toString().equals(CONFIGURED)
                && configured.value() instanceof BeeNestFeature && generator.getBiomeGenerationSettings(biome).hasFeature(placement),
                "Native End nests are not bound to the central biome");
        require(Blocks.END_STONE.defaultBlockState().is(ModBlockTags.NEST_PLACEABLE_ON), "End stone is missing from the native nest substrate tag");
        report.put("native_binding", Map.of("biome", "minecraft:the_end", "placed", PLACED, "configured", CONFIGURED,
                "end_stone_placeable", true));
    }

    private static Map<String, Long> snapshot(ServerLevel level) {
        var server = level.getServer();
        var cache = level.getChunkSource();
        require(server.isSameThread() && server.getTickCount() == 0 && level.getGameTime() == 0
                && server.overworld().getGameTime() == 0 && level.players().isEmpty() && server.getPlayerCount() == 0,
                "Missed the pre-tick, pre-player End census window");
        require(cache instanceof EndScoutFence.CacheHook && cache.chunkMap instanceof EndScoutFence.HolderView, "End fence mixins absent");
        var counts = new LinkedHashMap<>(((EndScoutFence.HolderView) cache.chunkMap).rb26End$holders());
        counts.putAll(EndScoutFence.counters(level));
        counts.put("loaded_chunks", (long) cache.getLoadedChunksCount());
        counts.put("server_tick", (long) server.getTickCount());
        counts.put("overworld_game_time", server.overworld().getGameTime());
        counts.put("end_game_time", level.getGameTime());
        counts.put("end_players", (long) level.players().size());
        counts.put("server_players", (long) server.getPlayerCount());
        return counts;
    }

    private List<Request> requestsFor(List<ChunkPos> targets) {
        var central = protocol.rules().getAsJsonObject("layers").getAsJsonObject("central_end");
        var bounds = central.getAsJsonArray("chunk_axis_bounds_inclusive");
        int low = bounds.get(0).getAsInt(), high = bounds.get(1).getAsInt();
        int inner = central.get("min_block_radius").getAsInt(), outer = central.get("max_block_radius").getAsInt();
        require(targets.size() >= central.get("minimum_frame_chunks").getAsInt() && targets.size() <= 736,
                "Central frame outside the admitted target count");
        var cells = Set.copyOf(targets);
        require(targets.equals(cells.stream().sorted(ORDER).toList()) && targets.stream().allMatch(cell ->
                cell.x() >= low && cell.x() <= high && cell.z() >= low && cell.z() <= high
                && EndProtocol.fits(cell.x(), cell.z(), inner, outer)), "Wrong ordered central target geometry");
        var halo = new HashSet<ChunkPos>();
        for (ChunkPos cell : targets) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) halo.add(new ChunkPos(cell.x() + dx, cell.z() + dz));
            }
        }
        return halo.stream().sorted(ORDER).map(cell -> new Request(cell, cells.contains(cell))).toList();
    }

    private record Request(ChunkPos cell, boolean full) {
        static Request parse(JsonArray values) {
            require(values.size() == 3 && values.get(2).isJsonPrimitive() && values.get(2).getAsJsonPrimitive().isString(),
                    "Wrong census request shape");
            String status = values.get(2).getAsString();
            require(status.equals("minecraft:full") || status.equals("minecraft:features"), "Unexpected census request status");
            return new Request(position(values), status.equals("minecraft:full"));
        }
    }

    private static ChunkPos position(JsonArray values) {
        return new ChunkPos(Math.toIntExact(EndProtocol.integer(values.get(0))), Math.toIntExact(EndProtocol.integer(values.get(1))));
    }
    private static int[] coords(ChunkPos cell) { return new int[]{cell.x(), cell.z()}; }
    private static String property(String key) { return System.getProperty(PREFIX + key); }
    private long seed() { return protocol.seed(); }
    private static void log(String text) { System.out.println("RB26ENDCENSUS " + text); }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }

    private static String source(Class<?> owner, String key) throws Exception {
        var codeSource = owner.getProtectionDomain().getCodeSource();
        require(codeSource != null && codeSource.getLocation().getProtocol().equals("file"), "Missing " + key + " origin");
        Path live = Path.of(codeSource.getLocation().toURI()).toRealPath();
        require(live.equals(Path.of(property("source." + key)).toRealPath()), "Wrong " + key + " origin " + live);
        return live.toString();
    }
}
