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

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static rb26.terrainreference.BlindTerrain.PROTOCOL;
import static rb26.terrainreference.BlindTerrain.SEED;
import static rb26.terrainreference.BlindTerrain.require;

/** A single fresh integrated Overworld, sampled in the native Load event before initialization. */
@Mod(value = TerrainScout.ID, dist = Dist.CLIENT)
public final class TerrainScout {
    static final String ID = "rb26_loose_bee_terrain";
    private static final String PROPERTY = "rb26.blindTerrain.";
    private static final String PHASE = "pre_initialization_noise_column";
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Map<String, String> ARTIFACTS = Map.of(
            "rb", "c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7",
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
    private boolean opening;
    private volatile boolean created, finished;

    public TerrainScout() {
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
            game = mc.gameDirectory.toPath().toRealPath();
            runId = System.getProperty(PROPERTY + "run");
            probeSha = System.getProperty(PROPERTY + "probeSha");
            require(runId != null && UUID.fromString(runId).toString().equals(runId)
                    && probeSha != null && probeSha.matches("[0-9a-f]{64}"), "Invalid scout arguments");
            require(game.equals(Path.of(System.getProperty(PROPERTY + "game")).toRealPath())
                    && game.getFileName().toString().equals("game")
                    && game.getParent().getFileName().toString().equals("rb-active-instance")
                    && Files.readString(game.resolve(".rb26-blind-terrain")).equals(runId + "\n")
                    && fileHash(game.getParent().resolve("protocol.json")).equals(PROTOCOL)
                    && emptySaves(game.resolve("saves")), "Expected staged protocol and empty canonical slot");
            world = "rb26-loose-terrain-" + runId;
            created = true;
            mc.createWorldOpenFlows().createFreshLevel(world, new LevelSettings(world, GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(SEED, true, false), registry -> registry.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions(), title);
        } catch (Exception error) {
            fail(error);
        } finally {
            opening = false;
        }
        if (finished) mc.stop();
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
        require(server instanceof IntegratedServer integrated && server.isSameThread() && !integrated.isPublished()
                && world.equals(data.getLevelName()) && level.getSeed() == SEED && options.seed() == SEED
                && options.generateStructures() && !options.generateBonusChest() && !data.isHardcore()
                && !data.isAllowCommands() && data.getGameType() == GameType.SURVIVAL && data.getDifficulty() == Difficulty.NORMAL
                && level.getMinY() == BlindTerrain.MIN_Y && level.getMaxY() == BlindTerrain.MAX_Y, "Wrong fresh world options");
        require(cache.getGenerator().getClass() == NoiseBasedChunkGenerator.class, "Unexpected Overworld generator class");
        var generator = (NoiseBasedChunkGenerator) cache.getGenerator();
        require(generator.stable(NoiseGeneratorSettings.OVERWORLD)
                && generator.getBiomeSource() instanceof MultiNoiseBiomeSource biomes
                && biomes.stable(MultiNoiseBiomeSourceParameterLists.OVERWORLD), "Expected Normal Overworld terrain and biome source");
        Map<String, Object> before = boundary(level);
        Map<String, String> versions = new TreeMap<>();
        for (var info : ModList.get().getMods()) versions.put(info.getModId(), info.getVersion().toString());
        require(MODS.equals(versions), "Unexpected active mod versions: " + versions);
        var sources = Map.of("rb_classes", source(ResourcefulBees.class), "patched", source(NoiseBasedChunkGenerator.class),
                "neoforge", source(NeoForge.class), "olympus", source(Widgets.class), "probe", source(TerrainScout.class));
        var hashes = Map.of("patched", fileHash(sources.get("patched")), "neoforge", fileHash(sources.get("neoforge")),
                "olympus", fileHash(sources.get("olympus")), "probe", fileHash(sources.get("probe")));
        require(Files.isDirectory(sources.get("rb_classes")) && hashes.equals(Map.of("patched", ARTIFACTS.get("patched"),
                "neoforge", ARTIFACTS.get("neoforge"), "olympus", ARTIFACTS.get("olympus"), "probe", probeSha)),
                "Loaded inputs differ from the fixed source-rebuild launch");
        log("BEGIN " + runId + " " + probeSha);
        var survey = BlindTerrain.collect(new NativeTerrain(level, generator, cache.randomState()));
        Map<String, Object> after = boundary(level);

        String terrainHash = write(game.resolve("terrain.json"), survey.terrain(ARTIFACTS));
        var provenance = new LinkedHashMap<String, Object>();
        provenance.put("schema", "rb26-open-world-loose-bee-terrain-source/v1");
        provenance.put("run_id", runId);
        provenance.put("world", world);
        provenance.put("seed", level.getSeed());
        provenance.put("dimension", "minecraft:overworld");
        provenance.put("preset", "normal");
        provenance.put("phase", PHASE);
        provenance.put("protocol_sha256", PROTOCOL);
        provenance.put("status", survey.status());
        provenance.put("candidate_count", survey.candidates().size());
        provenance.put("terrain_sha256", terrainHash);
        provenance.put("before", before);
        provenance.put("after", after);
        provenance.put("active_mods", versions);
        provenance.put("loaded_sha256", hashes);
        var paths = new TreeMap<String, String>();
        sources.forEach((key, path) -> paths.put(key, path.toString()));
        provenance.put("code_sources", paths);
        write(game.resolve("terrain-source.json"), provenance);
        log("COMPLETE " + runId + " " + terrainHash + " " + survey.status() + " " + survey.candidates().size());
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
        if (Files.notExists(saves)) return true;
        try (var entries = Files.list(saves)) { return entries.findAny().isEmpty(); }
    }

    private static Path source(Class<?> type) throws URISyntaxException, IOException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    }

    private static String fileHash(Path path) throws IOException {
        require(Files.isRegularFile(path), "Expected a code source JAR or protocol file: " + path);
        var md = digest();
        try (var stream = Files.newInputStream(path)) {
            byte[] bytes = new byte[32768];
            for (int n; (n = stream.read(bytes)) != -1; ) md.update(bytes, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }

    private static String write(Path path, Object value) throws IOException {
        byte[] raw = (JSON.toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
        try (var channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var buffer = ByteBuffer.wrap(raw);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
        return HexFormat.of().formatHex(digest().digest(raw));
    }

    private void fail(Exception error) {
        log("FAIL " + runId + " " + error);
        error.printStackTrace(System.out);
        finished = true;
    }

    private static void log(String body) { System.out.println("RB26_BLIND_TERRAIN " + body); }
}
