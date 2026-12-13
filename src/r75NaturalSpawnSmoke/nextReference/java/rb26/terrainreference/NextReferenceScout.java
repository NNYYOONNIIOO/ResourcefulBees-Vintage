package rb26.terrainreference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.JarFile;

import static rb26.terrainreference.NextFrameRequest.require;

/** One fresh reference world per JVM; collect only at the native Overworld pre-init load event. */
@Mod(value = NextReferenceScout.ID, dist = Dist.CLIENT)
public final class NextReferenceScout {
    static final String ID = "rb_r75_next_reference", PROBE_JAR = "rb-r75-next-reference.jar";
    private static final String REQUEST_SHA = "rb.r75.next.requestSha", RUN = "rb.r75.next.run";
    private static final String TERRAIN = "terrain.json", SOURCE = "source.json", RUNTIME = "runtime.json";

    private boolean opening;
    private volatile Armed armed;
    private volatile boolean finished;
    private final AtomicBoolean captured = new AtomicBoolean();

    public NextReferenceScout() {
        if (System.getProperty(REQUEST_SHA) == null && System.getProperty(RUN) == null) return;
        NeoForge.EVENT_BUS.addListener(this::clientTick);
        NeoForge.EVENT_BUS.addListener(this::levelLoad);
    }

    private void clientTick(ClientTickEvent.Post ignored) {
        if (opening) return;
        Minecraft mc = Minecraft.getInstance();
        if (finished) {
            mc.stop();
            return;
        }
        if (armed != null || !(mc.gui.screen() instanceof TitleScreen title) || mc.gui.overlay() != null) return;
        opening = true;
        try {
            Armed fresh = prepare(mc);
            armed = fresh; // publish before createFreshLevel can start the integrated server
            var req = fresh.request();
            mc.createWorldOpenFlows().createFreshLevel(req.save, new LevelSettings(req.save, GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(req.seed, true, false), registry -> registry.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions(), title);
        } catch (Exception | LinkageError failure) {
            fail(failure);
        } finally {
            opening = false;
        }
        if (finished) mc.stop();
    }

    private static Armed prepare(Minecraft mc) throws IOException, URISyntaxException {
        Path game = mc.gameDirectory.toPath().toAbsolutePath().normalize();
        require(LoadedInputs.plainDirectory(game) && game.equals(Path.of("").toRealPath())
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().equals("rb-active-instance")
                && !mc.hasSingleplayerServer() && mc.player == null, "Expected untouched working game root in the single slot");
        Path saves = game.resolve("saves");
        if (!Files.notExists(saves, LinkOption.NOFOLLOW_LINKS)) {
            require(LoadedInputs.plainDirectory(saves), "Expected unlinked fresh saves directory");
            try (var entries = Files.list(saves)) {
                require(entries.findAny().isEmpty(), "Expected absent or empty saves directory");
            }
        }
        for (String file : new String[]{TERRAIN, SOURCE, RUNTIME}) {
            require(Files.notExists(game.resolve(file), LinkOption.NOFOLLOW_LINKS), "Refusing to overwrite " + file);
        }
        Path request = game.resolve("request.json");
        LoadedInputs.regular(request);
        byte[] raw, frozen;
        try (var stream = Files.newInputStream(request, LinkOption.NOFOLLOW_LINKS)) {
            raw = bounded(stream, Files.size(request), NextFrameRequest.REQUEST_LIMIT, "request");
        }
        Path probe = LoadedInputs.probe(game);
        try (var jar = new JarFile(probe.toFile())) {
            var entry = jar.getJarEntry(NextFrameRequest.FRAME_RESOURCE);
            require(entry != null && !entry.isDirectory(), "Missing frozen frame in the loaded probe");
            try (var stream = jar.getInputStream(entry)) {
                frozen = bounded(stream, entry.getSize(), NextFrameRequest.FRAME_LIMIT, "frame");
            }
        }
        var req = NextFrameRequest.read(raw, System.getProperty(REQUEST_SHA), System.getProperty(RUN), frozen);
        LoadedInputs.measured(probe, req.inputs.get("probe"));
        return new Armed(game, probe, req);
    }

    private static byte[] bounded(InputStream stream, long size, int limit, String label) throws IOException {
        require(size > 0 && size <= limit, "Invalid " + label + " size");
        byte[] bytes = stream.readNBytes(limit + 1);
        require(bytes.length == size, "Changed " + label + " size");
        return bytes;
    }

    private void levelLoad(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(Level.OVERWORLD)) return;
        try {
            Armed fresh = armed;
            require(fresh != null && !finished && captured.compareAndSet(false, true), "Unexpected/duplicate native Overworld load");
            collect(fresh, level);
        } catch (Exception | LinkageError failure) {
            fail(failure);
        } finally {
            finished = true;
        }
    }

    private static void collect(Armed fresh, ServerLevel level) throws IOException, URISyntaxException {
        var req = fresh.request();
        Path expectedSave = fresh.game().resolve("saves").resolve(req.save);
        var server = level.getServer();
        var cache = level.getChunkSource();
        var options = server.getWorldGenSettings().options();
        var data = server.getWorldData();
        long levelSeed = level.getSeed(), optionsSeed = options.seed();
        require(server instanceof IntegratedServer integrated && server.isSameThread() && !integrated.isPublished()
                && req.save.equals(data.getLevelName()) && levelSeed == req.seed && optionsSeed == req.seed
                && expectedSave.equals(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize())
                && LoadedInputs.plainDirectory(expectedSave)
                && options.generateStructures() && !options.generateBonusChest() && !data.isHardcore()
                && !data.isAllowCommands() && data.getGameType() == GameType.SURVIVAL && data.getDifficulty() == Difficulty.NORMAL
                && level.getMinY() == BlindTerrain.MIN_Y && level.getMaxY() == BlindTerrain.MAX_Y, "Wrong native fresh-world identity/settings");
        require(cache.getGenerator().getClass() == NoiseBasedChunkGenerator.class, "Unexpected Overworld generator class");
        var generator = (NoiseBasedChunkGenerator) cache.getGenerator();
        require(generator.stable(NoiseGeneratorSettings.OVERWORLD)
                && generator.getBiomeSource() instanceof MultiNoiseBiomeSource biomes
                && biomes.stable(MultiNoiseBiomeSourceParameterLists.OVERWORLD), "Expected Normal Overworld and biome source");
        var inputs = LoadedInputs.audit(fresh.probe(), req.inputs);
        var before = boundary(level);
        long pid = ProcessHandle.current().pid();
        var reader = new NativeReader(new NativeTerrain(level, generator, cache.randomState()));
        log(req.begin(pid));
        var terrain = req.scan(reader);
        var after = boundary(level);
        require(reader.centers == terrain.centerCount() && reader.columns == terrain.centerCount() * 52,
                "Native reader did not collect the entire candidate prefix");

        String terrainSha = NextFrameRequest.sha256(terrain.bytes());
        byte[] source = req.source(levelSeed, inputs.hashes(), before, after, terrainSha);
        String sourceSha = NextFrameRequest.sha256(source);
        var runtime = req.identity("reference-runtime");
        runtime.addProperty("pid", pid);
        runtime.addProperty("terrain_sha256", terrainSha);
        runtime.addProperty("source_sha256", sourceSha);
        runtime.add("active_mods", NextFrameRequest.JSON.toJsonTree(inputs.versions()));
        runtime.add("code_sources", NextFrameRequest.JSON.toJsonTree(inputs.paths()));
        runtime.add("seed_readback", NextFrameRequest.JSON.toJsonTree(Map.of("level", Long.toString(levelSeed), "options", Long.toString(optionsSeed))));
        runtime.add("reader_counts", NextFrameRequest.JSON.toJsonTree(Map.of("centers", reader.centers, "columns", reader.columns)));
        byte[] runtimeRaw = NextFrameRequest.canonical(runtime);
        require(terrain.bytes().length <= 512 * 1024 && source.length <= 8192 && runtimeRaw.length <= 8192,
                "Raw reference evidence exceeds archive size bounds");
        writeNew(fresh.game().resolve(TERRAIN), terrain.bytes());
        writeNew(fresh.game().resolve(SOURCE), source);
        writeNew(fresh.game().resolve(RUNTIME), runtimeRaw);
        log(req.complete(pid, terrainSha, sourceSha));
    }

    private static Map<String, Object> boundary(ServerLevel level) {
        var server = level.getServer();
        int tick = server.getTickCount(), holders = level.getChunkSource().getLoadedChunksCount();
        long time = level.getGameTime();
        boolean initialized = server.getWorldData().overworldData().isInitialized();
        require(tick == 0 && time == 0 && holders == 0 && !initialized && server.getPlayerList().getPlayerCount() == 0,
                "Missed the native pre-initialization boundary");
        return Map.of("server_tick", tick, "game_time", time, "chunk_holders", holders, "initialized", initialized);
    }

    private static void writeNew(Path path, byte[] bytes) throws IOException {
        try (var file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
    }

    private record Armed(Path game, Path probe, NextFrameRequest request) { }

    private static final class NativeReader implements NextFrameRequest.Reader {
        private final NativeTerrain terrain;
        private int centers, columns;

        NativeReader(NativeTerrain terrain) { this.terrain = terrain; }

        @Override public NextFrameRequest.Center center(int x, int z) {
            var sample = terrain.center(x, z);
            ++centers;
            return new NextFrameRequest.Center(sample.feetY(), sample.biome(), sample.dryClear());
        }

        @Override public NextFrameRequest.Column column(int x, int z) {
            var sample = terrain.column(x, z);
            ++columns;
            return new NextFrameRequest.Column(sample.y(), sample.biome());
        }
    }

    private void fail(Throwable failure) {
        System.err.println("RB_R75_REFERENCE_ERROR (no usable capture):");
        failure.printStackTrace(System.err);
        System.err.flush();
        finished = true;
    }

    private static void log(String line) { System.out.println(line); System.out.flush(); }
}
