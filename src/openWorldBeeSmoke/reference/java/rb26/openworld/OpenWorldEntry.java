package rb26.openworld;

import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.common.blockentities.TieredBeehiveBlockEntity;
import com.teamresourceful.resourcefulbees.common.config.GeneralConfig;
import com.teamresourceful.resourcefulbees.common.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.common.lib.records.HiveType;
import com.teamresourceful.resourcefulbees.common.world.gen.BeeNestFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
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

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntBinaryOperator;
import java.util.stream.Collectors;

/** A normal integrated Overworld. Only scout reads and native chunk-status requests precede the census. */
@Mod(value = "rb26_open_world_census", dist = Dist.CLIENT)
public final class OpenWorldEntry {
    private static final String WORLD = "RB26 Plains Census";
    private static final long PILOT_SEED = 1313166164L, DRAW = 0x52424652414d45L;
    private static final String PILOT_SHA = "597621378f9ddf9f038525973e5654708912db5e8dadadae6a25844bb5085f01";
    private static final Map<Long, String> PROTOCOL_PINS = Map.of(PILOT_SEED, PILOT_SHA,
            0L, "339c22a14b556367804fa0b33375506b05c883b4e61373adb8e6eb50f93c377f",
            -7046029254386353131L, "73cb65b248220a11c06abdd55ad2ee14cbd7409efff2c14a6312d52e1ab59cba");
    private static final int LOW = -48, HIGH = 47, MIN = 12, COUNT = 128, HALO = 1;
    private static final int[] OFFSETS = {2, 6, 10, 14};
    private static final Map<String, String> VERSIONS = Map.of("minecraft", "26.3", "neoforge", "26.3.0.46-beta",
            "resourcefulbees", "2.0.1-alpha.1", "olympus", "1.9.5", "jei", "31.9.0.56");
    private static final Comparator<ChunkPos> Z_X = Comparator.comparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x);
    private volatile Path game;
    private volatile Protocol input;
    private volatile boolean created, finished;
    private ServerLevel censusLevel;
    private final Map<Long, LevelChunk> newFullChunks = new HashMap<>();

    public OpenWorldEntry() {
        if (System.getProperty("rb26.openworld.game") == null) return;
        NeoForge.EVENT_BUS.addListener(this::clientTick);
        NeoForge.EVENT_BUS.addListener(this::levelLoad);
        NeoForge.EVENT_BUS.addListener(this::chunkLoad);
    }

    private void clientTick(ClientTickEvent.Post ignored) {
        Minecraft mc = Minecraft.getInstance();
        if (finished) {
            // Ordinary startup can finish after the census; its ticks are not observations.
            if (mc.player != null) mc.stop();
            return;
        }
        if (created || !(mc.gui.screen() instanceof TitleScreen title) || mc.gui.overlay() != null) return;
        try {
            Path dir = mc.gameDirectory.toPath().toRealPath();
            require(dir.equals(Path.of(System.getProperty("rb26.openworld.game")).toRealPath())
                            && dir.getParent().getFileName().toString().equals("rb-active-instance")
                            && Files.readString(dir.resolve(".rb26-open-world")).strip().equals(runId())
                            && emptySaves(dir.resolve("saves")), "Expected the fresh canonical slot game directory");
            Protocol protocol = bindProtocol(System.getProperty("rb26.openworld.seed"), System.getProperty("rb26.openworld.protocol"),
                    Files.readAllBytes(dir.resolve("plains.protocol.json")));
            input = protocol;
            game = dir;
            created = true;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, new LevelSettings(WORLD, GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(protocol.seed(), true, false), lookup -> lookup.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions(), title);
        } catch (Exception error) {
            log("startup failed: " + error);
            error.printStackTrace(System.out);
            mc.stop();
        }
    }

    record Protocol(long seed, String digest) { }

    private static String seedField(long seed) { return "  \"world_seed\": " + seed + ","; }

    static Protocol bindProtocol(String seedText, String digest, byte[] raw) {
        require(seedText != null && digest != null, "Missing pinned Plains launch seed/SHA");
        long seed = Long.parseLong(seedText);
        require(Long.toString(seed).equals(seedText) && digest.equals(PROTOCOL_PINS.get(seed)), "Wrong pinned Plains launch seed/SHA");
        require(sha(raw).equals(digest), "Staged Plains protocol SHA-256 mismatch");
        String text = new String(raw, StandardCharsets.ISO_8859_1);  // Lossless byte view.
        String field = seedField(seed);
        int off = text.indexOf(field);
        require(off >= 0 && off == text.lastIndexOf(field), "Missing or ambiguous Plains seed field");
        byte[] pilot = (text.substring(0, off) + seedField(PILOT_SEED) + text.substring(off + field.length()))
                .getBytes(StandardCharsets.ISO_8859_1);
        require(sha(pilot).equals(PILOT_SHA), "Plains protocol differs from the pilot outside the seed");
        return new Protocol(seed, digest);
    }

    private void levelLoad(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(Level.OVERWORLD)) return;
        Protocol protocol = input;
        require(created && game != null && protocol != null && censusLevel == null && !finished, "Unexpected Overworld load");
        var report = new LinkedHashMap<String, Object>();
        report.put("schema", "rb26-open-world/plains-source-v1");
        report.put("run_id", runId());
        report.put("protocol_sha256", protocol.digest());
        report.put("world_seed", level.getSeed());
        report.put("world", "rb26-plains-" + runId());
        try {
            censusLevel = level;
            collect(level, report, protocol);
        } catch (Exception error) {
            report.put("status", "failed");
            report.put("reason", error.toString());
            error.printStackTrace(System.out);
        } finally {
            NativeNestTrace.close();
            censusLevel = null;
            newFullChunks.clear();
        }
        try {
            durable(game.resolve("plains-source.json"), report);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot publish the census source", error);
        }
        log("CENSUS_CLOSED " + report.get("status"));
        finished = true;
    }

    private void chunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() == censusLevel && censusLevel != null && event.getChunk() instanceof LevelChunk chunk) {
            require(censusLevel.getServer().isSameThread() && event.isNewChunk(), "Not a freshly generated LevelChunk");
            require(newFullChunks.putIfAbsent(chunk.getPos().pack(), chunk) == null, "Duplicate full chunk event");
        }
    }

    private void collect(ServerLevel level, Map<String, Object> report, Protocol protocol) throws IOException {
        var server = level.getServer();
        var cache = level.getChunkSource();
        var options = server.getWorldGenSettings().options();
        var data = server.getWorldData();
        require(server instanceof IntegratedServer && server.isSameThread() && WORLD.equals(data.getLevelName())
                        && level.getSeed() == protocol.seed() && options.seed() == protocol.seed() && options.generateStructures()
                        && !options.generateBonusChest() && data.getGameType() == GameType.SURVIVAL
                        && data.getDifficulty() == Difficulty.NORMAL && level.getMinY() == -64 && level.getHeight() == 384, "Wrong world seed/options");
        require(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2
                        && GeneralConfig.enableDevBees && GeneralConfig.enableSupporterBees, "Wrong loaded RB generation config");
        require(cache.getGenerator() instanceof NoiseBasedChunkGenerator noise && noise.stable(NoiseGeneratorSettings.OVERWORLD)
                        && noise.getBiomeSource() instanceof MultiNoiseBiomeSource biomes
                        && biomes.stable(MultiNoiseBiomeSourceParameterLists.OVERWORLD), "Not the normal Overworld generator");
        beforeTicks(level);
        require(cache.getLoadedChunksCount() == 0, "Overworld already has chunk holders before scout");
        var versions = new LinkedHashMap<String, String>();
        VERSIONS.keySet().stream().sorted().forEach(id -> versions.put(id,
                ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion().toString()));
        require(VERSIONS.equals(versions), "Unexpected loaded mod versions: " + versions);
        report.put("versions", versions);
        report.put("code_sources", Map.of("population", source(WorldGenRegion.class), "rb_feature", source(BeeNestFeature.class),
                "neoforge", source(NeoForge.class), "sidecar", source(OpenWorldEntry.class)));
        report.put("effective_world", Map.of("preset", "normal", "fresh", true, "difficulty", "normal", "structures", true,
                "natural_nests", true, "natural_nest_occupant_cap", WorldGenConfig.hiveMaxBees,
                "optional_dev_bees", GeneralConfig.enableDevBees, "optional_supporter_bees", GeneralConfig.enableSupporterBees));
        report.put("before", clock(level));

        // Same zoom seed, but a resolver guaranteed not to query the chunk provider.
        var scout = level.getBiomeManager().withDifferentSource(level::getUncachedNoiseBiome);
        var generator = cache.getGenerator();
        var randomState = cache.randomState();
        Plan plan = new Plan((x, z) -> plains(scout, x,
                generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, randomState) - 1, z));
        beforeTicks(level);
        require(cache.getLoadedChunksCount() == 0 && newFullChunks.isEmpty(), "Scout loaded chunks");
        String planSha = durable(game.resolve("plains-plan.json"), plan.json(protocol));
        report.put("plan_sha256", planSha);
        log("PLAN_FROZEN " + planSha + " eligible=" + plan.frame.size() + " targets=" + plan.selected.size()
                + " requests=" + plan.requests.size());
        if (plan.selected.isEmpty()) {
            report.put("after", clock(level));
            report.put("status", "unavailable");
            report.put("reason", "short_frame");
            return;
        }

        Set<Block> nestBlocks = HiveType.values().stream().map(HiveType::tierOneNest).collect(Collectors.toUnmodifiableSet());
        require(!nestBlocks.isEmpty() && nestBlocks.stream().allMatch(block -> BuiltInRegistries.BLOCK.getKey(block)
                .getNamespace().equals("resourcefulbees")), "Expected RB tier-one nest registry entries");
        Set<Long> targets = plan.selected.stream().map(ChunkPos::pack).collect(Collectors.toUnmodifiableSet());
        var trace = NativeNestTrace.open(level, targets, nestBlocks);
        Map<Long, ChunkAccess> completed = new HashMap<>();
        List<Map<String, Object>> requests = new ArrayList<>();
        for (ChunkPos cell : plan.requests) {
            ChunkStatus wanted = targets.contains(cell.pack()) ? ChunkStatus.FULL : ChunkStatus.FEATURES;
            ChunkAccess chunk = cache.getChunk(cell.x(), cell.z(), wanted, true);
            require(chunk != null && chunk.getPos().equals(cell) && chunk.getPersistedStatus().isOrAfter(wanted),
                    "Incomplete native request " + cell + " to " + wanted);
            if (wanted == ChunkStatus.FULL) require(newFullChunks.get(cell.pack()) == chunk, "Missing new LevelChunk event " + cell);
            completed.put(cell.pack(), chunk);
            requests.add(Map.of("chunk", coords(cell), "requested", wanted.getName(), "returned", chunk.getPersistedStatus().getName()));
            if (requests.size() % 64 == 0) log("NATIVE_REQUESTS " + requests.size() + "/" + plan.requests.size());
        }
        beforeTicks(level);
        report.put("requests", requests);
        report.put("new_full_events", plan.selected.stream().filter(p -> newFullChunks.containsKey(p.pack())).map(OpenWorldEntry::coords).toList());
        require(trace.sawRegionWrite(), "Passive WorldGenRegion write observation never ran");
        // No late reads through the provider, including the neighboring quart used by biome zoom.
        var actualBiomes = level.getBiomeManager().withDifferentSource((qx, qy, qz) -> {
            ChunkAccess chunk = completed.get(ChunkPos.pack(qx >> 2, qz >> 2));
            require(chunk != null, "Biome lookup escaped recorded request halo");
            return chunk.getNoiseBiome(qx, qy, qz);
        });
        List<Map<String, Object>> chunks = new ArrayList<>(), origins = new ArrayList<>();
        List<Map<String, Object>> excludedStructures = new ArrayList<>(), unattributed = new ArrayList<>();
        for (ChunkPos cell : plan.selected) {
            LevelChunk chunk = (LevelChunk) completed.get(cell.pack());
            List<Map<String, Object>> nests = new ArrayList<>();
            var sections = chunk.getSections();
            for (int index = 0; index < sections.length; ++index) {
                var section = sections[index];
                if (!section.maybeHas(state -> nestBlocks.contains(state.getBlock()))) continue;
                int baseY = chunk.getSectionYFromSectionIndex(index) << 4;
                for (int y = 0; y < 16; ++y) for (int z = 0; z < 16; ++z) for (int x = 0; x < 16; ++x) {
                    var state = section.getBlockState(x, y, z);
                    if (!nestBlocks.contains(state.getBlock())) continue;
                    var pos = new BlockPos((cell.x() << 4) + x, baseY + y, (cell.z() << 4) + z);
                    String material = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    var tile = chunk.getBlockEntities().get(pos);
                    var stamp = trace.find(pos);
                    if (stamp == null || stamp.state() != state || stamp.entity() != tile
                            || !(tile instanceof TieredBeehiveBlockEntity hive) || hive.isRemoved()) {
                        unattributed.add(Map.of("pos", coords(pos), "material", material));
                        continue;
                    }
                    if (stamp.origin() == NativeNestTrace.Origin.STRUCTURE) {
                        excludedStructures.add(Map.of("pos", coords(pos), "material", material, "writer_chunk", coords(stamp.center())));
                        continue;
                    }
                    List<String> occupants = hive.getBees().stream().map(bee -> BuiltInRegistries.ENTITY_TYPE
                            .getKey(bee.toOccupant().entityData().type()).toString()).toList();
                    require(occupants.size() <= 2 && occupants.stream().allMatch(id -> id.startsWith("resourcefulbees:")),
                            "Unexpected initial occupants at " + pos + ": " + occupants);
                    String biome = actualBiomes.getBiome(pos).unwrapKey().orElseThrow().identifier().toString();
                    nests.add(Map.of("pos", coords(pos), "biome", biome, "material", material, "occupants", occupants));
                    origins.add(Map.of("pos", coords(pos), "feature_chunk", coords(stamp.center())));
                }
            }
            chunks.add(Map.of("chunk", coords(cell), "nests", nests)); // Empty rows are measured, too.
        }
        beforeTicks(level);
        report.put("after", clock(level));
        report.put("native_write_trace", Map.of("observer_ran", true, "feature_writes", trace.writeCount(),
                "structure_writes", trace.structureWriteCount(), "origins", origins));
        report.put("excluded_structures", excludedStructures);
        report.put("unattributed", unattributed);
        if (unattributed.isEmpty()) {
            report.put("status", "observed");
            report.put("chunks", chunks);
        } else {
            report.put("status", "unavailable");
            report.put("reason", "unattributed_tier_one_nest");
        }
    }

    private static boolean emptySaves(Path saves) throws IOException {
        if (Files.notExists(saves)) return true;
        try (var files = Files.list(saves)) { return files.findAny().isEmpty(); }
    }

    private static void beforeTicks(ServerLevel level) {
        require(level.getServer().getTickCount() == 0 && level.getGameTime() == 0 && level.players().isEmpty()
                        && !level.getServer().getWorldData().overworldData().isInitialized(), "Missed pre-spawn, pre-tick boundary");
    }

    private static Map<String, Object> clock(ServerLevel level) {
        return Map.of("game_time", level.getGameTime(), "server_tick", level.getServer().getTickCount(), "players", level.players().size());
    }

    private static String source(Class<?> type) { return type.getProtectionDomain().getCodeSource().getLocation().toString(); }
    private static int plains(BiomeManager manager, int x, int y, int z) { return manager.getBiome(x, y, z).is(Biomes.PLAINS) ? 1 : 0; }
    private static int[] coords(ChunkPos pos) { return new int[] {pos.x(), pos.z()}; }
    private static int[] coords(BlockPos pos) { return new int[] {pos.getX(), pos.getY(), pos.getZ()}; }
    private static String runId() { return System.getProperty("rb26.openworld.id"); }

    private static final class Plan {
        final List<Integer> masks = new ArrayList<>();
        final List<ChunkPos> frame = new ArrayList<>();
        final List<ChunkPos> selected, requests;

        Plan(IntBinaryOperator sample) {
            Map<ChunkPos, String> rank = new HashMap<>();
            for (int cz = LOW; cz <= HIGH; ++cz) for (int cx = LOW; cx <= HIGH; ++cx) {
                int mask = 0, bit = 0;
                for (int dz : OFFSETS) for (int dx : OFFSETS) mask |= sample.applyAsInt((cx << 4) + dx, (cz << 4) + dz) << bit++;
                masks.add(mask);
                if (Integer.bitCount(mask) < MIN) continue;
                var cell = new ChunkPos(cx, cz);
                frame.add(cell);
                rank.put(cell, sha(("rb-world-distribution/v1/census/" + DRAW + "/" + cx + "/" + cz).getBytes(StandardCharsets.US_ASCII)));
            }
            selected = frame.size() < COUNT ? List.of() : frame.stream()
                    .sorted(Comparator.comparing((ChunkPos cell) -> rank.get(cell)).thenComparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z))
                    .limit(COUNT).toList();
            var set = new TreeSet<>(Z_X);
            for (ChunkPos cell : selected) for (int dz = -HALO; dz <= HALO; ++dz) for (int dx = -HALO; dx <= HALO; ++dx)
                set.add(new ChunkPos(cell.x() + dx, cell.z() + dz));
            requests = List.copyOf(set);
        }

        Map<String, Object> json(Protocol protocol) {
            return Map.ofEntries(Map.entry("schema", "rb26-open-world/plains-plan-v1"), Map.entry("run_id", runId()),
                    Map.entry("protocol_sha256", protocol.digest()), Map.entry("world_seed", protocol.seed()),
                    Map.entry("scout_source", "native_noise_surface_wg_and_uncached_zoomed_biome_without_chunk_load"),
                    Map.entry("plains_masks", masks), Map.entry("frame", frame.stream().map(OpenWorldEntry::coords).toList()),
                    Map.entry("draw_seed", DRAW), Map.entry("draw_count", COUNT), Map.entry("selected", selected.stream().map(OpenWorldEntry::coords).toList()),
                    Map.entry("provider_requests", requests.stream().map(OpenWorldEntry::coords).toList()));
        }
    }

    private static String durable(Path path, Map<String, Object> value) throws IOException {
        byte[] raw = (new GsonBuilder().setPrettyPrinting().create().toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
        try (var file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var buffer = ByteBuffer.wrap(raw);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
        return sha(raw);
    }

    private static String sha(byte[] raw) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static void require(boolean ok, String detail) { if (!ok) throw new IllegalStateException(detail); }
    private static void log(String line) { System.out.println("RB26OPENWORLD " + line); }
}
