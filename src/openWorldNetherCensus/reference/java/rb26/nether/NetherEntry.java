package rb26.nether;

import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;
import com.teamresourceful.resourcefulbees.common.config.GeneralConfig;
import com.teamresourceful.resourcefulbees.common.config.WorldGenConfig;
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

import java.io.IOException;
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
import java.util.UUID;

/** Observe the actual Nether registered by Normal integrated startup, not an artificial dimension or resolver. */
@Mod(value = "rb26_nether_census", dist = Dist.CLIENT)
public final class NetherEntry {
    private static final String PILOT_PROTOCOL = "7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922";
    private static final long PILOT_SEED = 1313166164L;
    private static final Map<Long, String> PROTOCOL_PINS = Map.of(PILOT_SEED, PILOT_PROTOCOL,
            0L, "919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc",
            -7046029254386353131L, "7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d");
    private static final String WORLD = "RB26 Nether Wastes Census";
    private static final Map<String, String> VERSIONS = Map.of("minecraft", "26.3", "neoforge", "26.3.0.46-beta",
            "resourcefulbees", "2.0.1-alpha.1", "olympus", "1.9.5", "jei", "31.9.0.56", "rb26_nether_census", "1.0.0");
    private volatile Path game;
    private volatile Protocol protocol;
    private volatile boolean created, finished;
    private boolean entered;

    public NetherEntry() {
        if (System.getProperty("rb26.nether.game") == null) return;
        NeoForge.EVENT_BUS.addListener(this::clientTick);
        NeoForge.EVENT_BUS.addListener(this::levelLoad);
        NeoForge.EVENT_BUS.addListener(this::chunkLoad);
    }

    private void clientTick(ClientTickEvent.Post ignored) {
        Minecraft mc = Minecraft.getInstance();
        if (finished) {
            // Let ordinary login finish after the witness, like the fixed Plains launcher. No later tick is observed.
            if (mc.player != null) mc.stop();
            return;
        }
        if (created || !(mc.gui.screen() instanceof TitleScreen title) || mc.gui.overlay() != null) return;
        try {
            Path dir = mc.gameDirectory.toPath().toRealPath();
            need(dir.equals(Path.of(System.getProperty("rb26.nether.game")).toRealPath())
                    && dir.getParent().getFileName().toString().equals("rb-active-instance")
                    && UUID.fromString(runId()).toString().equals(runId())
                    && Files.readString(dir.resolve(".rb26-nether-run")).strip().equals(runId())
                    && (mode().equals("scout") || mode().equals("census")) && emptySaves(dir.resolve("saves")),
                    "Expected a fresh canonical Nether slot");
            Protocol input = bindProtocol(System.getProperty("rb26.nether.world_seed"), System.getProperty("rb26.nether.protocol_sha256"),
                    Files.readAllBytes(dir.resolve("nether.protocol.json")));
            protocol = input;
            game = dir;
            created = true;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, new LevelSettings(WORLD, GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(input.seed(), true, false), lookup -> lookup.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions(), title);
        } catch (RuntimeException | IOException | LinkageError error) {
            log("startup failed: " + error);
            error.printStackTrace(System.out);
            mc.stop();
        }
    }

    record Protocol(long seed, String digest) { }

    private static String seedField(long seed) { return "  \"world_seed\": " + seed + ","; }

    static Protocol bindProtocol(String seedText, String digest, byte[] raw) {
        need(seedText != null && digest != null, "Missing pinned Nether launch seed/SHA");
        long seed = Long.parseLong(seedText);
        need(Long.toString(seed).equals(seedText) && digest.equals(PROTOCOL_PINS.get(seed)), "Wrong pinned Nether launch seed/SHA");
        need(sha(raw).equals(digest), "Staged Nether protocol SHA-256 mismatch");
        // Latin-1 is a lossless byte view: changing the decimal seed must restore the exact pilot bytes.
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        String field = seedField(seed);
        int off = text.indexOf(field);
        need(off >= 0 && off == text.lastIndexOf(field), "Missing or ambiguous Nether protocol seed field");
        byte[] pilot = (text.substring(0, off) + seedField(PILOT_SEED) + text.substring(off + field.length()))
                .getBytes(StandardCharsets.ISO_8859_1);
        need(sha(pilot).equals(PILOT_PROTOCOL), "Nether protocol differs from the pilot outside the seed");
        return new Protocol(seed, digest);
    }

    private void levelLoad(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(Level.NETHER)) return;
        Protocol input = protocol;
        need(created && game != null && input != null && !entered && !finished, "Unexpected second or out-of-slot Nether load");
        entered = true;
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schema", "rb26-nether-wastes/source-v1");
        report.put("mode", mode());
        report.put("run_id", runId());
        report.put("protocol_sha256", input.digest());
        report.put("world_seed", level.getSeed());
        report.put("world", "rb26-nether-" + runId());
        try {
            collect(level, report, input);
        } catch (Unavailable e) {
            report.put("status", "unavailable");
            report.put("reason", e.reason);
            log("unavailable " + e.reason + ": " + e.getMessage());
        } catch (Exception | LinkageError failure) {
            report.put("status", "failed");
            report.put("reason", failure.toString());
            failure.printStackTrace(System.out);
        } finally {
            NetherPopulation.close();
        }
        try {
            durable(game.resolve("nether-source.json"), report);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot publish native Nether observer source", failure);
        }
        log("CLOSED " + runId() + " " + mode() + " " + report.get("status"));
        finished = true;
    }

    private void chunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level) NetherFence.load(level, event.getChunk(), event.isNewChunk());
    }

    private void collect(ServerLevel level, Map<String, Object> report, Protocol input) throws Exception {
        verifyIdentity(level, report, input);
        var cache = level.getChunkSource();
        var source = cache.getGenerator().getBiomeSource();
        var random = cache.randomState();
        var resolver = level.uncachedBiomeResolver();
        var book = NetherFence.book(level);
        emptyFence(level, book, report, "before");

        // The pinned constructor binds this exact uncached resolver to cache.randomState().
        // Preserve the level's zoom seed and use block XYZ, never the holder-facing biome resolver.
        var zoom = level.getBiomeManager().withDifferentSource(level::getUncachedNoiseBiome);
        NetherPlan plan = new NetherPlan(zoom, mode().equals("census"));
        emptyFence(level, book, report, "after_scout");
        need(cache == level.getChunkSource() && source == cache.getGenerator().getBiomeSource()
                && random == cache.randomState() && resolver == level.uncachedBiomeResolver(), "Native world source changed during scout");
        String digest = durable(game.resolve("nether-plan.json"), plan.json(mode(), input));
        report.put("plan_sha256", digest);
        log("PLAN_FROZEN " + runId() + " " + digest + " eligible=" + plan.frame.size() + " targets=" + plan.targets.size()
                + " requests=" + plan.requests.size());
        emptyFence(level, book, report, "after_freeze");
        if (plan.frame.size() < NetherPlan.COUNT) throw new Unavailable("short_frame", "Fewer than 128 predefined candidates");
        if (mode().equals("scout")) {
            report.put("status", "scouted");
            return;
        }
        NetherPopulation.collect(level, book, plan, report);
    }

    private void verifyIdentity(ServerLevel level, Map<String, Object> report, Protocol input) throws Exception {
        var server = level.getServer();
        var cache = level.getChunkSource();
        var data = server.getWorldData();
        var options = server.getWorldGenSettings().options();
        need(server instanceof IntegratedServer && server.isSameThread() && server.getLevel(Level.NETHER) == level && server.overworld() != null
                && data.overworldData().isInitialized() && WORLD.equals(data.getLevelName()) && !data.isDebugWorld() && !data.isFlatWorld()
                && level.getSeed() == input.seed() && options.seed() == input.seed() && options.generateStructures() && !options.generateBonusChest()
                && data.getGameType() == GameType.SURVIVAL && data.getDifficulty() == Difficulty.NORMAL
                && server.getGameRules().get(GameRules.SPAWN_MOBS), "Wrong live Normal integrated Nether context/options");
        var liveStem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(LevelStem.NETHER);
        need(liveStem != null && liveStem.generator() == cache.getGenerator() && liveStem.type() == level.dimensionTypeRegistration()
                && level.dimensionTypeRegistration().is(BuiltinDimensionTypes.NETHER) && level.dimensionType().hasCeiling()
                && level.getMinY() == 0 && level.getHeight() == 256 && level.getLogicalHeight() == 128,
                "Not the actual registered Normal Nether stem/height");
        need(cache.getGenerator() instanceof NoiseBasedChunkGenerator generator && generator.stable(NoiseGeneratorSettings.NETHER)
                && generator.generatorSettings().value().noiseSettings().minY() == 0
                && generator.generatorSettings().value().noiseSettings().height() == 128
                && generator.getBiomeSource() instanceof MultiNoiseBiomeSource multi && multi.stable(MultiNoiseBiomeSourceParameterLists.NETHER)
                && cache.randomState() != null && cache.getGeneratorState().randomState() == cache.randomState() && level.uncachedBiomeResolver() != null,
                "Wrong live Nether noise, multi_noise preset or RandomState");
        need(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2 && GeneralConfig.enableDevBees
                && GeneralConfig.enableSupporterBees, "Wrong native RB generation config");
        Map<String, String> versions = new LinkedHashMap<>();
        VERSIONS.keySet().stream().sorted().forEach(id -> versions.put(id,
                ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion().toString()));
        need(versions.equals(VERSIONS), "Unexpected loaded versions: " + versions);
        report.put("versions", versions);
        report.put("code_sources", Map.of("engine", sourcePath(ServerLevel.class, "engine"),
                "rb", sourcePath(WorldGenConfig.class, "rb"), "neoforge", sourcePath(NeoForge.class, "neoforge"),
                "sidecar", sourcePath(NetherEntry.class, "sidecar")));
        report.put("effective_world", Map.ofEntries(Map.entry("dimension", "minecraft:the_nether"), Map.entry("preset", "normal"),
                Map.entry("fresh", true), Map.entry("game_mode", "survival"), Map.entry("difficulty", "normal"), Map.entry("structures", true),
                Map.entry("bonus_chest", false), Map.entry("do_mob_spawning", true), Map.entry("natural_nests", true),
                Map.entry("natural_nest_occupant_cap", WorldGenConfig.hiveMaxBees), Map.entry("optional_dev_bees", GeneralConfig.enableDevBees),
                Map.entry("optional_supporter_bees", GeneralConfig.enableSupporterBees), Map.entry("noise_settings", "minecraft:nether"),
                Map.entry("biome_source", "minecraft:multi_noise/minecraft:nether"), Map.entry("same_live_random_state", true),
                Map.entry("min_y", 0), Map.entry("build_height", 256), Map.entry("logical_height", 128), Map.entry("noise_height", 128)));
    }

    record Snapshot(Map<String, Number> clock, @SerializedName("provider_visible") int providerVisible,
                    Map<String, Integer> holders, Map<String, Integer> events) {
        void requireZeroClock(String phase) {
            if (clock.values().stream().anyMatch(n -> n.longValue() != 0)) {
                throw new Unavailable("missed_zero_tick_window", phase + ": " + clock);
            }
        }

        void requireEmpty(String phase) {
            requireZeroClock(phase);
            if (providerVisible != 0 || holders.values().stream().anyMatch(n -> n != 0)
                    || events.values().stream().anyMatch(n -> n != 0)) {
                throw new Unavailable("preloaded_or_requested", phase + ": " + this);
            }
        }
    }

    static Snapshot snapshot(ServerLevel level, NetherFence.Book book) {
        var cache = level.getChunkSource();
        need(cache instanceof NetherFence.CacheHook && cache.chunkMap instanceof NetherFence.HolderView, "Missing live Nether provider/holder mixins");
        return new Snapshot(clock(level), cache.getLoadedChunksCount(),
                ((NetherFence.HolderView) cache.chunkMap).rb26Nether$holderCounts(), book.counts());
    }

    private static Map<String, Number> clock(ServerLevel level) {
        var server = level.getServer();
        return Map.of("server_tick", server.getTickCount(), "game_time", level.getGameTime(),
                "overworld_game_time", server.overworld().getGameTime(), "players", level.players().size(), "all_players", server.getPlayerCount());
    }

    private static void emptyFence(ServerLevel level, NetherFence.Book book, Map<String, Object> report, String phase) {
        Snapshot state = snapshot(level, book);
        report.put(phase, state);
        state.requireEmpty(phase);
    }

    private static String sourcePath(Class<?> owner, String key) throws Exception {
        var origin = owner.getProtectionDomain().getCodeSource();
        need(origin != null && origin.getLocation().getProtocol().equals("file"), "Invalid pinned " + key + " code source");
        Path path = Path.of(origin.getLocation().toURI()).toRealPath();
        need(path.equals(Path.of(System.getProperty("rb26.nether.source." + key)).toRealPath()), "Wrong pinned " + key + " origin: " + path);
        return path.toString();
    }

    private static boolean emptySaves(Path saves) throws IOException {
        if (Files.notExists(saves)) return true;
        try (var files = Files.list(saves)) { return files.findAny().isEmpty(); }
    }

    static String runId() { return System.getProperty("rb26.nether.id"); }
    private static String mode() { return System.getProperty("rb26.nether.mode", ""); }
    static void log(String text) { System.out.println("RB26NETHER " + text); }
    static void need(boolean ok, String detail) { if (!ok) throw new IllegalStateException(detail); }

    static String durable(Path path, Map<String, Object> value) throws IOException {
        byte[] raw = (new GsonBuilder().create().toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
        try (var file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer bytes = ByteBuffer.wrap(raw);
            while (bytes.hasRemaining()) file.write(bytes);
            file.force(true);
        }
        return sha(raw);
    }

    static String sha(byte[] raw) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static final class Unavailable extends IllegalStateException {
        final String reason;
        Unavailable(String reason, String message) { super(message); this.reason = reason; }
    }
}
