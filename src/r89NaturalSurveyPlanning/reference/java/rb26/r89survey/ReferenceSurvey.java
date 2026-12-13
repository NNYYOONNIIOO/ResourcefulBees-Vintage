package rb26.r89survey;

import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static rb26.r89survey.SurveyLane.MAX_Y;
import static rb26.r89survey.SurveyLane.MIN_Y;
import static rb26.r89survey.SurveyLane.require;

/** Fixed 26.3 terrain reader; only the native checkpoint driver may enter it. */
final class ReferenceSurvey {
    private static final int HEIGHT = MAX_Y - MIN_Y + 1;
    private static final String TERRAIN = "terrain.json";
    private static final AtomicBoolean ATTEMPTED = new AtomicBoolean();

    private final SurveyLane lane;
    private final Path save, archive;

    /** The future host must reserve a fresh save and a disjoint, private lane archive. */
    ReferenceSurvey(SurveyLane lane, Path expectedSave, Path laneArchive) {
        this.lane = lane;
        this.save = expectedSave;
        this.archive = laneArchive;
        require(absolute(save) && absolute(archive) && !save.startsWith(archive) && !archive.startsWith(save),
                "Expected disjoint absolute paths for the fresh save and lane archive");
    }

    /** Call only at the fixed post-Load, pre-spawn checkpoint. Returns the raw terrain hash, not a receipt. */
    String capture(ServerLevel level) throws IOException {
        require(ATTEMPTED.compareAndSet(false, true), "Only one reference lane attempt per JVM/class loader");
        PreInitFence.check();
        require(level.dimension().equals(Level.OVERWORLD), "Expected the native Overworld");
        var server = level.getServer();
        require(server instanceof IntegratedServer integrated && server.isSameThread() && !integrated.isPublished()
                && server.overworld() == level && !level.isDebug(), "Expected the fresh private integrated Overworld on its own thread");

        require(plainDirectory(save) && plainDirectory(archive)
                && server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(save),
                "Wrong native save or lane archive");
        for (String name : List.of(lane.id + ".screen.json", lane.id + ".shortlist.json", lane.id + ".exact.json", TERRAIN)) {
            require(Files.notExists(archive.resolve(name), LinkOption.NOFOLLOW_LINKS), "Refusing to overwrite " + name);
        }

        var data = server.getWorldData();
        var worldgen = server.getWorldGenSettings();
        var options = worldgen.options();
        long optionsSeed = options.seed(), levelSeed = level.getSeed();
        require(save.getFileName().toString().equals(data.getLevelName()) && levelSeed == lane.seed && optionsSeed == lane.seed
                && level.getSeedOverride().isEmpty() && options.generateStructures() && !options.generateBonusChest()
                && !data.isHardcore() && !data.isAllowCommands() && data.getGameType() == GameType.SURVIVAL
                && data.getDifficulty() == Difficulty.NORMAL && level.getMinY() == MIN_Y && level.getMaxY() == MAX_Y,
                "Wrong native world identity/settings");

        var registries = server.registryAccess();
        var normal = WorldPresets.createNormalWorldDimensions(registries);
        var loaded = registries.lookupOrThrow(Registries.LEVEL_STEM);
        require(worldgen.dimensions().equals(normal) && loaded.registryKeySet().equals(normal.dimensions().keySet()),
                "Expected the registered Normal preset dimensions");
        for (var key : normal.dimensions().keySet()) {
            // Fresh Normal bakes these very stems into the live registry. Reject dimension/datapack overrides.
            require(loaded.getOrThrow(key).value() == normal.get(key).orElseThrow(), "Live dimension is not the Normal stem: " + key);
        }
        var stem = loaded.getOrThrow(LevelStem.OVERWORLD).value();
        ServerChunkCache cache = level.getChunkSource();
        require(level.dimensionTypeRegistration() == stem.type() && stem.type().is(BuiltinDimensionTypes.OVERWORLD)
                && stem.seedOverride().isEmpty() && cache.getGenerator() == stem.generator()
                && cache.getGenerator().getClass() == NoiseBasedChunkGenerator.class, "Wrong live Overworld dimension/generator");
        var generator = (NoiseBasedChunkGenerator) cache.getGenerator();
        require(generator.stable(NoiseGeneratorSettings.OVERWORLD)
                && generator.getBiomeSource() instanceof MultiNoiseBiomeSource biomes
                && biomes.stable(MultiNoiseBiomeSourceParameterLists.OVERWORLD), "Wrong live Normal noise or biome parameters");
        var random = cache.randomState();
        long randomSeed = readNativeSeed(random);
        require(randomSeed == lane.seed, "Wrong native RandomState seed");

        var before = boundary(level, cache, generator, random);
        var reader = new NativeTerrain(level, cache, generator, random);
        var result = lane.read(reader, (name, raw) -> writeNew(archive.resolve(name), raw));
        var after = boundary(level, cache, generator, random);
        require(reader.reads.size() == result.nativeReads(), "Read trace and exact prefix disagree");

        // Retain the original native payload separately from the Python replay projections.
        var terrain = new TreeMap<String, Object>();
        terrain.put("schema", "rb-r89-natural-survey/reference-preinit-terrain/v1");
        terrain.put("evidence", "local_capture_requires_host_attestation");
        terrain.put("observation", SurveyLane.NOT_OBSERVED);
        terrain.put("design_sha256", SurveyLane.DESIGN_SHA);
        terrain.put("lane", lane.id);
        terrain.put("world_seed", Long.toString(lane.seed));
        terrain.put("pid", ProcessHandle.current().pid());
        terrain.put("world", Map.of("save", data.getLevelName(), "dimension", level.dimension().identifier().toString(),
                "preset", WorldPresets.NORMAL.identifier().toString(), "structures", options.generateStructures(),
                "bonus_chest", options.generateBonusChest(), "height_bounds", List.of(level.getMinY(), level.getMaxY()),
                "seed_readback", Map.of("options", Long.toString(optionsSeed), "level", Long.toString(levelSeed),
                        "random_state", Long.toString(randomSeed))));
        terrain.put("phase", "pre_initialization_noise_column");
        terrain.put("checkpoint", ReferenceEntry.CHECKPOINT);
        terrain.put("before", before.wire());
        terrain.put("after", after.wire());
        terrain.put("reads", reader.reads.stream().map(Read::wire).toList());
        terrain.put("surface_reads", result.surfaceReads());
        terrain.put("center_reads", result.rows().size());
        terrain.put("screen_sha256", result.screenSha());
        terrain.put("shortlist_sha256", result.shortlistSha());
        terrain.put("exact_sha256", result.exactSha());
        terrain.put("candidates", result.rows());
        terrain.put("qualified", result.qualified());
        byte[] raw = SurveyLane.canonical(terrain);
        require(raw.length <= 512 * 1024, "Native payload exceeds its archive bound");
        writeNew(archive.resolve(TERRAIN), raw);
        boundary(level, cache, generator, random);
        return SurveyLane.sha256(raw);
    }

    @SuppressWarnings("deprecation") // The fixed 26.3 accessor is read-only; do not construct a replacement RandomState.
    private static long readNativeSeed(RandomState random) { return random.seed(); }

    record Boundary(int serverTick, long gameTime, int players, boolean initialized, int visibleHolders, boolean chunkWork) {
        Map<String, Object> wire() {
            return Map.of("server_tick", serverTick, "game_time", gameTime, "players", players, "initialized", initialized,
                    "visible_holders", visibleHolders, "chunk_work", chunkWork);
        }
    }

    static Boundary boundary(ServerLevel level) {
        var cache = level.getChunkSource();
        return boundary(level, cache, (NoiseBasedChunkGenerator) cache.getGenerator(), cache.randomState());
    }

    private static Boundary boundary(ServerLevel level, ServerChunkCache cache, NoiseBasedChunkGenerator generator, RandomState random) {
        PreInitFence.check();
        var server = level.getServer();
        require(server.isSameThread() && server.overworld() == level && level.getChunkSource() == cache
                && cache.getGenerator() == generator && cache.randomState() == random, "Pre-init native source changed");
        // The count only sees visible holders. In fixed 26.3 hasWork() also rejects updating and pending-unload maps.
        var state = new Boundary(server.getTickCount(), level.getGameTime(), server.getPlayerList().getPlayerCount(),
                server.getWorldData().overworldData().isInitialized(), cache.getLoadedChunksCount(), cache.chunkMap.hasWork());
        require(state.serverTick == 0 && state.gameTime == 0 && state.players == 0 && !state.initialized
                && state.visibleHolders == 0 && !state.chunkWork, "Missed/lost native pre-initialization boundary: " + state);
        return state;
    }

    private static boolean absolute(Path path) { return path != null && path.isAbsolute() && path.equals(path.normalize()); }

    static boolean plainDirectory(Path path) throws IOException {
        return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath());
    }

    static void writeNew(Path path, byte[] raw) throws IOException {
        try (var output = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var bytes = ByteBuffer.wrap(raw);
            while (bytes.hasRemaining()) output.write(bytes);
            output.force(true);
        }
    }

    private record Read(SurveyLane.Phase phase, List<Integer> xz, Boundary before, Boundary after) {
        Map<String, Object> wire() { return Map.of("phase", phase.name(), "xz", xz, "before", before.wire(), "after", after.wire()); }
    }

    private static final class NativeTerrain implements SurveyLane.Reader {
        private final ServerLevel level;
        private final ServerChunkCache cache;
        private final NoiseBasedChunkGenerator generator;
        private final RandomState random;
        private final BiomeManager biomes;
        private final LevelHeightAccessor height = LevelHeightAccessor.create(MIN_Y, HEIGHT);
        private final List<Read> reads = new ArrayList<>();

        NativeTerrain(ServerLevel level, ServerChunkCache cache, NoiseBasedChunkGenerator generator, RandomState random) {
            this.level = level;
            this.cache = cache;
            this.generator = generator;
            this.random = random;
            var settings = generator.generatorSettings().value().noiseSettings().clampToHeightAccessor(height);
            require(settings.minY() == MIN_Y && settings.height() == HEIGHT, "Noise column does not span Normal build height");
            biomes = level.getBiomeManager().withDifferentSource(level::getUncachedNoiseBiome);
        }

        @Override
        public SurveyLane.Surface surface(SurveyLane.Phase phase, SurveyLane.Xz p) {
            return read(phase, p, () -> {
                int y = surfaceY(baseColumn(p));
                return new SurveyLane.Surface(y, biome(new BlockPos(p.x(), y, p.z())));
            });
        }

        @Override
        public SurveyLane.Center center(SurveyLane.Xz p) {
            return read(SurveyLane.Phase.EXACT_CENTER, p, () -> {
                NoiseColumn column = baseColumn(p);
                int y = surfaceY(column);
                require(y <= MAX_Y - 2, "Native floor has no two in-bounds body cells: " + p);
                var floor = new BlockPos(p.x(), y, p.z());
                var feet = floor.above();
                var head = feet.above();
                var local = new ColumnView(floor, state(column, y), state(column, y + 1), state(column, y + 2));
                boolean dryClear = local.support.getFluidState().isEmpty()
                        && local.support.isCollisionShapeFullBlock(local, floor)
                        && clear(local, feet) && clear(local, head);
                return new SurveyLane.Center(feet.getY(), biome(feet), dryClear);
            });
        }

        private <T> T read(SurveyLane.Phase phase, SurveyLane.Xz p, Supplier<T> sample) {
            require(reads.size() < SurveyLane.MAX_READS, "Exceeded the frozen native read budget");
            var before = boundary(level, cache, generator, random);
            T row = sample.get();
            var after = boundary(level, cache, generator, random);
            reads.add(new Read(phase, p.wire(), before, after));
            return row;
        }

        private NoiseColumn baseColumn(SurveyLane.Xz p) {
            NoiseColumn column = generator.getBaseColumn(p.x(), p.z(), height, random);
            require(column != null, "Missing native noise column: " + p);
            return column;
        }

        private static int surfaceY(NoiseColumn column) {
            for (int y = MAX_Y; y >= MIN_Y; y--) if (!state(column, y).isAir()) return y;
            throw new IllegalStateException("Native column has no in-bounds floor");
        }

        private static BlockState state(NoiseColumn column, int y) {
            require(y >= MIN_Y && y <= MAX_Y, "NoiseColumn#getBlock would fall back to out-of-bounds air");
            BlockState state = column.getBlock(y);
            require(state != null, "Missing native noise state at y=" + y);
            return state;
        }

        private String biome(BlockPos pos) { return biomes.getBiome(pos).unwrapKey().orElseThrow().identifier().toString(); }

        private static boolean clear(ColumnView local, BlockPos pos) {
            BlockState state = local.getBlockState(pos);
            return state.isAir() && state.getFluidState().isEmpty() && state.getCollisionShape(local, pos).isEmpty();
        }
    }

    /** Only the three actual native noise states; no fallback to a world, neighbor column, or block entity. */
    private record ColumnView(BlockPos floor, BlockState support, BlockState feet, BlockState head) implements BlockGetter {
        @Override public int getMinY() { return MIN_Y; }
        @Override public int getHeight() { return HEIGHT; }
        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            throw new IllegalStateException("Terrain shape needs block entity context");
        }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public BlockState getBlockState(BlockPos pos) {
            require(pos.getX() == floor.getX() && pos.getZ() == floor.getZ(), "Terrain shape needs an unmeasured column");
            return switch (pos.getY() - floor.getY()) {
                case 0 -> support;
                case 1 -> feet;
                case 2 -> head;
                default -> throw new IllegalStateException("Terrain shape needs an unmeasured Y");
            };
        }
    }
}
