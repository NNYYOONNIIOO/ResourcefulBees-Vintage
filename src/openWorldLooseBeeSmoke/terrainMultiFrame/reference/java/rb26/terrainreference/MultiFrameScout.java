package rb26.terrainreference;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import earth.terrarium.olympus.client.components.Widgets;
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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import rb.openworldloose.multiframe.FrameRequest;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

import static rb26.terrainreference.BlindTerrain.require;

/** One diagnostic fresh world, exactly one approved multiframe lane; no player joins or tick sampling. */
@Mod(value = MultiFrameScout.ID, dist = Dist.CLIENT)
public final class MultiFrameScout {
    static final String ID = "rb26_loose_bee_multiframe";
    private static final String PROPERTY = "rb26.multiTerrain.";
    private static final String SCOUT_JAR = "rb26-open-world-loose-bee-multiframe-terrain.jar";
    private static final String RUNTIME_SCHEMA = "rb26-loose-multiframe-runtime/v1";
    private static final String PHASE = "pre_initialization_noise_column";
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Map<String, String> PINS = Map.of(
            "olympus", "ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e",
            "patched", "c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c",
            "neoforge", "eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b");
    private static final Map<String, String> MODS = Map.ofEntries(
            Map.entry("minecraft", "26.3"), Map.entry("neoforge", "26.3.0.46-beta"),
            Map.entry("resourcefulbees", "2.0.1-alpha.1"), Map.entry("olympus", "1.9.5"),
            Map.entry("resourcefullib", "6.0.1"), Map.entry("geckolib", "5.5.7"),
            Map.entry("resourcefulconfig", "6.0.1"), Map.entry("jade", "26.3.1+neoforge"),
            Map.entry("pipez", "1.2.33+26.3"), Map.entry("jei", "31.9.0.56"),
            Map.entry("mezz_config", "0.6.6"), Map.entry(ID, "1.0.0"));

    private Path game;
    private String runId, world, probeSha;
    private FrameRequest request;
    private boolean opening;
    private volatile boolean created, finished;

    public MultiFrameScout() {
        if (System.getProperty(PROPERTY + "game") == null) return;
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
        if (created || !(mc.gui.screen() instanceof TitleScreen title) || mc.gui.overlay() != null) return;
        opening = true;
        try {
            prepare(mc);
            created = true;
            mc.createWorldOpenFlows().createFreshLevel(world, new LevelSettings(world, GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(request.seed, true, false), registry -> registry.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions(), title);
        } catch (Exception error) {
            fail(error);
        } finally {
            opening = false;
        }
        if (finished) mc.stop();
    }

    private void prepare(Minecraft mc) throws IOException {
        game = mc.gameDirectory.toPath().toRealPath();
        runId = System.getProperty(PROPERTY + "run");
        probeSha = System.getProperty(PROPERTY + "probeSha");
        String seedIndex = System.getProperty(PROPERTY + "seedIndex");
        require(seedIndex != null && seedIndex.matches("[1-4]") && probeSha != null && probeSha.matches("[0-9a-f]{64}"),
                "Missing lane, run, or pinned probe arguments");
        request = FrameRequest.load("reference", Integer.parseInt(seedIndex), System.getProperty(PROPERTY + "band"));
        world = FrameRequest.worldName(runId);
        Path guard = game.resolve(".rb26-loose-multiframe");
        String stamp = runId + "\n" + FrameRequest.FRAME_SHA256 + "\n" + seedIndex + " " + request.band + " " + request.seedText + "\n" + probeSha + "\n";
        require(game.equals(Path.of(System.getProperty(PROPERTY + "game")).toRealPath())
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().equals("rb-active-instance")
                && Files.isRegularFile(guard, LinkOption.NOFOLLOW_LINKS) && Files.size(guard) == stamp.length()
                && Files.readString(guard).equals(stamp)
                && fileHash(game.getParent().resolve("protocol.json")).equals(FrameRequest.BASE_PROTOCOL_SHA256)
                && fileHash(game.getParent().resolve("frame.json")).equals(FrameRequest.FRAME_SHA256)
                && emptySaves(game.resolve("saves")), "Expected the staged one-lane protocol/frame and empty canonical slot");
        for (String name : new String[]{"terrain.json", "terrain-source.json", "terrain-runtime.json"}) {
            require(Files.notExists(game.resolve(name), LinkOption.NOFOLLOW_LINKS), "Refusing to overwrite terrain evidence");
        }
    }

    private void levelLoad(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(Level.OVERWORLD)) return;
        try {
            require(created && !finished, "Unexpected Overworld load");
            collect(level);
        } catch (Exception error) {
            fail(error);
        } finally {
            finished = true;
        }
    }

    private void collect(ServerLevel level) throws IOException, URISyntaxException {
        var server = level.getServer();
        var cache = level.getChunkSource();
        var options = server.getWorldGenSettings().options();
        var data = server.getWorldData();
        long levelSeed = level.getSeed(), optionsSeed = options.seed();
        require(server instanceof IntegratedServer integrated && server.isSameThread() && !integrated.isPublished()
                && world.equals(data.getLevelName()) && levelSeed == request.seed && optionsSeed == request.seed
                && options.generateStructures() && !options.generateBonusChest() && !data.isHardcore()
                && !data.isAllowCommands() && data.getGameType() == GameType.SURVIVAL && data.getDifficulty() == Difficulty.NORMAL
                && level.getMinY() == BlindTerrain.MIN_Y && level.getMaxY() == BlindTerrain.MAX_Y, "Wrong native fresh-world identity/settings");
        require(cache.getGenerator().getClass() == NoiseBasedChunkGenerator.class, "Unexpected Overworld generator class");
        var generator = (NoiseBasedChunkGenerator) cache.getGenerator();
        require(generator.stable(NoiseGeneratorSettings.OVERWORLD)
                && generator.getBiomeSource() instanceof MultiNoiseBiomeSource biomes
                && biomes.stable(MultiNoiseBiomeSourceParameterLists.OVERWORLD), "Expected Normal Overworld and biome source");
        var before = boundary(level);
        var versions = new TreeMap<String, String>();
        for (var info : ModList.get().getMods()) versions.put(info.getModId(), info.getVersion().toString());
        require(MODS.equals(versions), "Unexpected active mod versions: " + versions);
        var sources = Map.of("rb_classes", source(ResourcefulBees.class), "patched", source(NoiseBasedChunkGenerator.class),
                "neoforge", source(NeoForge.class), "olympus", source(Widgets.class), "probe", source(MultiFrameScout.class));
        require(Files.isDirectory(sources.get("rb_classes"), LinkOption.NOFOLLOW_LINKS)
                && sources.get("probe").equals(game.resolve("mods").resolve(SCOUT_JAR).toRealPath()), "Wrong loaded RB or scout code source");
        var hashes = new TreeMap<String, String>();
        hashes.put("probe", measured(sources.get("probe"), probeSha));
        for (var pin : PINS.entrySet()) hashes.put(pin.getKey(), measured(sources.get(pin.getKey()), pin.getValue()));

        var nativeReader = new NativeReader(request, new NativeTerrain(level, generator, cache.randomState()));
        log(request.beginMarker(runId, hashes.get("probe")));
        var capture = request.scan(runId, nativeReader);
        var after = boundary(level);
        require(nativeReader.centers == capture.candidateCount && nativeReader.columns == capture.columnCount,
                "Native reader counts differ from the complete raw prefix");
        var proof = request.identity(runId);
        proof.addProperty("schema", FrameRequest.SOURCE_SCHEMA);
        proof.addProperty("world", world);
        proof.addProperty("dimension", "minecraft:overworld");
        proof.addProperty("preset", "normal");
        proof.addProperty("phase", PHASE);
        proof.addProperty("terrain_sha256", capture.terrainSha256);
        proof.addProperty("rb_code_source", sources.get("rb_classes").toString());
        proof.add("loaded_sha256", JSON.toJsonTree(hashes));
        proof.add("before", JSON.toJsonTree(before));
        proof.add("after", JSON.toJsonTree(after));
        byte[] sourceRaw = bytes(proof);

        var runtime = request.identity(runId);
        runtime.addProperty("schema", RUNTIME_SCHEMA);
        runtime.addProperty("source_sha256", FrameRequest.sha256(sourceRaw));
        runtime.addProperty("terrain_sha256", capture.terrainSha256);
        runtime.addProperty("status", capture.status);
        runtime.add("active_mods", JSON.toJsonTree(versions));
        var paths = new TreeMap<String, String>();
        sources.forEach((key, path) -> paths.put(key, path.toString()));
        runtime.add("code_sources", JSON.toJsonTree(paths));
        runtime.add("seed_readback", JSON.toJsonTree(Map.of("level", Long.toString(levelSeed), "options", Long.toString(optionsSeed))));
        runtime.add("reader_counts", JSON.toJsonTree(Map.of("centers", nativeReader.centers, "columns", nativeReader.columns)));
        byte[] runtimeRaw = bytes(runtime);
        writeNew(game.resolve("terrain.json"), capture.terrainBytes());
        writeNew(game.resolve("terrain-source.json"), sourceRaw);
        writeNew(game.resolve("terrain-runtime.json"), runtimeRaw);
        log("RB26_MULTI_TERRAIN_RUNTIME " + runId + " " + FrameRequest.sha256(runtimeRaw));
        log(request.completeMarker(runId, capture, sourceRaw));
    }

    private static final class NativeReader implements FrameRequest.Reader {
        private final FrameRequest request;
        private final NativeTerrain nativeTerrain;
        private int centers, columns;

        NativeReader(FrameRequest request, NativeTerrain nativeTerrain) { this.request = request; this.nativeTerrain = nativeTerrain; }

        @Override public FrameRequest.Center center(int x, int z) {
            require(request.allows(x, z, true), "Unexpected native center request");
            var center = nativeTerrain.center(x, z);
            ++centers;
            return new FrameRequest.Center(center.feetY(), center.biome(), center.dryClear());
        }

        @Override public FrameRequest.Column column(int x, int z) {
            require(request.allows(x, z, false), "Unexpected native column request");
            var column = nativeTerrain.column(x, z);
            ++columns;
            return new FrameRequest.Column(column.y(), column.biome());
        }
    }

    private static Map<String, Object> boundary(ServerLevel level) {
        var server = level.getServer();
        int tick = server.getTickCount(), holders = level.getChunkSource().getLoadedChunksCount();
        long time = level.getGameTime();
        boolean initialized = server.getWorldData().overworldData().isInitialized();
        require(tick == 0 && time == 0 && holders == 0 && !initialized, "Missed untouched pre-initialization boundary");
        return Map.of("server_tick", tick, "game_time", time, "chunk_holders", holders, "initialized", initialized);
    }

    private static boolean emptySaves(Path saves) throws IOException {
        if (Files.notExists(saves, LinkOption.NOFOLLOW_LINKS)) return true;
        if (!Files.isDirectory(saves, LinkOption.NOFOLLOW_LINKS)) return false;
        try (var entries = Files.list(saves)) { return entries.findAny().isEmpty(); }
    }

    private static Path source(Class<?> type) throws URISyntaxException, IOException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    }

    private static String measured(Path path, String expected) throws IOException {
        String actual = fileHash(path);
        require(actual.equals(expected), "Unexpected loaded input hash: " + path);
        return actual;
    }

    private static String fileHash(Path path) throws IOException {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS), "Expected a real pinned input file");
        try {
            var md = MessageDigest.getInstance("SHA-256");
            try (var stream = Files.newInputStream(path)) {
                byte[] buffer = new byte[32768];
                for (int n; (n = stream.read(buffer)) != -1; ) md.update(buffer, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static byte[] bytes(Object json) { return (JSON.toJson(json) + "\n").getBytes(StandardCharsets.UTF_8); }

    private static void writeNew(Path path, byte[] bytes) throws IOException {
        try (var handle = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) handle.write(buffer);
            handle.force(true);
        }
    }

    private void fail(Exception error) {
        log("RB26_MULTI_TERRAIN_ERROR " + runId + " " + error);
        finished = true;
    }

    private static void log(String line) { System.out.println(line); System.out.flush(); }
}
