package rb26.r89survey;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Engine-free implementation of the frozen R89 read order and projection wire. */
final class SurveyLane {
    static final String DESIGN_SHA = "2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1";
    static final String PLAINS = "minecraft:plains";
    static final String NOT_OBSERVED = "NOT_OBSERVED_NO_LAUNCH_PLAN";
    static final int MIN_Y = -64, MAX_Y = 319, MAX_READS = 1272;
    private static final int SCREEN = 792, CELLS = 52, COARSE = 13, FINALISTS = 12, MIN_PLAINS = 39;
    private static final String NAMESPACE = "rb-r89-natural-survey/v1/";
    private static final String EVIDENCE = "unattested_terrain_projection";
    private static final Pattern RESOURCE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();

    enum Phase { SCREEN_SURFACE, EXACT_CENTER, EXACT_SURFACE }

    record Xz(int x, int z) implements Comparable<Xz> {
        Xz plus(Xz offset) { return new Xz(x + offset.x, z + offset.z); }
        List<Integer> wire() { return List.of(x, z); }
        List<Integer> at(int y) { return List.of(x, y, z); }
        boolean coarse() { return Math.floorMod(x, 64) == 16 && Math.floorMod(z, 64) == 16; }
        @Override public int compareTo(Xz other) {
            int order = Integer.compare(z, other.z);
            return order != 0 ? order : Integer.compare(x, other.x);
        }
    }

    record Surface(int y, String biome) {
        Surface {
            require(y >= MIN_Y && y <= MAX_Y, "Invalid surface Y");
            checkBiome(biome);
        }
        Map<String, Object> wire(Xz p) { return Map.of("pos", p.at(y), "biome", biome); }
    }

    record Center(int feetY, String biome, boolean dryClear) {
        Center {
            require(feetY > MIN_Y && feetY < MAX_Y, "Invalid feet Y");
            checkBiome(biome);
        }
        Map<String, Object> wire(Xz p, List<Map<String, Object>> cells) {
            return Map.of("feet", p.at(feetY), "biome", biome, "standing", dryClear ? "dry_clear" : "unsafe", "cells", cells);
        }
    }

    interface Reader {
        Surface surface(Phase phase, Xz point);
        Center center(Xz point);
    }

    @FunctionalInterface
    interface Seal {
        /** Must complete (or fail) before another phase begins. */
        void write(String name, byte[] raw) throws IOException;
    }

    record Capture(String screenSha, String shortlistSha, String exactSha, List<Map<String, Object>> rows,
                   int surfaceReads, boolean qualified) {
        int nativeReads() { return surfaceReads + rows.size(); }
    }

    private record Ranked(Xz center, int tile, int score, String tie, List<Xz> cells) { }
    private record Finalist(Ranked rank, List<Xz> misses) {
        Map<String, Object> wire() {
            return Map.of("center_xz", rank.center.wire(), "tile_index", rank.tile, "coarse_plains", rank.score,
                    "surface_xz", rank.cells.stream().map(Xz::wire).toList(),
                    "new_surface_xz", misses.stream().map(Xz::wire).toList());
        }
    }

    final String id;
    final long seed;
    private final int seedIndex;
    private final List<Xz> screen, offsets;
    private final List<List<Xz>> tiles;

    private SurveyLane(String id, int seedIndex, long seed, List<Xz> screen, List<Xz> offsets, List<List<Xz>> tiles) {
        this.id = id;
        this.seedIndex = seedIndex;
        this.seed = seed;
        this.screen = screen;
        this.offsets = offsets;
        this.tiles = tiles;
    }

    static SurveyLane bind(String id, byte[] design) {
        require(id != null && id.matches("s0[1-4]-reference"), "Expected one frozen reference lane");
        require(design != null && design.length == 57_295, "Wrong frozen design length");
        byte[] raw = design.clone();
        require(DESIGN_SHA.equals(sha256(raw)), "Wrong frozen design SHA-256");
        var plan = JsonParser.parseString(new String(raw, StandardCharsets.US_ASCII)).getAsJsonObject();
        var lanes = plan.getAsJsonArray("lanes_in_order");
        for (JsonElement element : lanes) {
            var lane = element.getAsJsonObject();
            if (!id.equals(lane.get("lane").getAsString())) continue;
            int index = lane.get("seed_index").getAsInt();
            long seed = Long.parseLong(lane.get("world_seed").getAsString());
            var cohort = plan.getAsJsonArray("cohorts").get(index - 1).getAsJsonObject();
            var screen = points(cohort.getAsJsonArray("screen_xz"));
            var offsets = points(plan.getAsJsonObject("confirmation").getAsJsonArray("surface_offsets_xz"));
            var tiles = new ArrayList<List<Xz>>();
            for (JsonElement item : cohort.getAsJsonArray("tiles")) {
                tiles.add(points(item.getAsJsonObject().getAsJsonArray("proposals_xz")));
            }
            require(screen.size() == SCREEN && screen.equals(screen.stream().distinct().sorted().toList())
                    && offsets.size() == CELLS && tiles.size() == 24 && tiles.stream().allMatch(p -> p.size() == 9),
                    "Frozen geometry drifted");
            return new SurveyLane(id, index, seed, screen, offsets, List.copyOf(tiles));
        }
        throw new IllegalStateException("Reference lane is absent from the frozen design");
    }

    private static List<Xz> points(JsonArray array) {
        var result = new ArrayList<Xz>();
        for (JsonElement item : array) {
            var pair = item.getAsJsonArray();
            result.add(new Xz(pair.get(0).getAsInt(), pair.get(1).getAsInt()));
        }
        return List.copyOf(result);
    }

    Capture read(Reader reader, Seal seal) throws IOException {
        var cache = new HashMap<Xz, Surface>();
        var screenRows = new ArrayList<Map<String, Object>>(SCREEN);
        for (Xz p : screen) screenRows.add(readSurface(reader, Phase.SCREEN_SURFACE, cache, p).wire(p));
        var screenDoc = identity("screen-projection");
        screenDoc.put("columns", screenRows);
        String screenSha = seal(seal, id + ".screen.json", screenDoc);

        List<Finalist> finalists = rank(cache);
        var shortlist = identity("shortlist");
        shortlist.put("screen_sha256", screenSha);
        shortlist.put("observation", NOT_OBSERVED);
        shortlist.put("max_native_reads_if_shortlist_completed",
                SCREEN + FINALISTS + finalists.stream().mapToInt(row -> row.misses.size()).sum());
        shortlist.put("finalists", finalists.stream().map(Finalist::wire).toList());
        String shortlistSha = seal(seal, id + ".shortlist.json", shortlist);

        var rows = new ArrayList<Map<String, Object>>(FINALISTS);
        boolean qualified = false;
        for (Finalist finalist : finalists) {
            var pick = finalist.rank;
            Center center = reader.center(pick.center);
            for (Xz p : finalist.misses) readSurface(reader, Phase.EXACT_SURFACE, cache, p);
            var cells = new ArrayList<Map<String, Object>>(CELLS);
            int plains = 0;
            for (Xz p : pick.cells) {
                Surface column = cache.get(p);
                cells.add(column.wire(p));
                if (PLAINS.equals(column.biome)) plains++;
            }
            rows.add(center.wire(pick.center, List.copyOf(cells)));
            if (center.dryClear && PLAINS.equals(center.biome) && plains >= MIN_PLAINS) {
                qualified = true;
                break;
            }
        }
        var exact = identity("exact-projection");
        exact.put("shortlist_sha256", shortlistSha);
        exact.put("candidates", rows);
        String exactSha = seal(seal, id + ".exact.json", exact);
        return new Capture(screenSha, shortlistSha, exactSha, List.copyOf(rows), cache.size(), qualified);
    }

    private List<Finalist> rank(Map<Xz, Surface> cache) {
        var ranked = new ArrayList<Ranked>();
        for (int i = 0; i < tiles.size(); i++) {
            for (Xz center : tiles.get(i)) {
                var cells = offsets.stream().map(center::plus).toList();
                var proxies = cells.stream().filter(Xz::coarse).toList();
                require(proxies.size() == COARSE, "Wrong proxy footprint");
                int score = (int) proxies.stream().filter(p -> PLAINS.equals(cache.get(p).biome)).count();
                String tie = sha256((NAMESPACE + "rank/" + seedIndex + "/" + center.x + "/" + center.z)
                        .getBytes(StandardCharsets.US_ASCII));
                ranked.add(new Ranked(center, i + 1, score, tie, cells));
            }
        }
        ranked.sort(Comparator.comparingInt(Ranked::score).reversed().thenComparing(Ranked::tie).thenComparing(Ranked::center));
        var seen = new HashSet<>(cache.keySet());
        var result = new ArrayList<Finalist>(FINALISTS);
        int[] perTile = new int[tiles.size() + 1];
        for (Ranked pick : ranked) {
            if (perTile[pick.tile] == 2) continue;
            perTile[pick.tile]++;
            var misses = new ArrayList<Xz>();
            for (Xz p : pick.cells) if (seen.add(p)) misses.add(p);
            result.add(new Finalist(pick, List.copyOf(misses)));
            if (result.size() == FINALISTS) break;
        }
        require(result.size() == FINALISTS && seen.size() - SCREEN <= FINALISTS * (CELLS - COARSE)
                && seen.size() + FINALISTS <= MAX_READS, "Shortlist exceeds the frozen native read budget");
        return result;
    }

    private static Surface readSurface(Reader reader, Phase phase, Map<Xz, Surface> cache, Xz p) {
        require(!cache.containsKey(p), "Repeated native surface read: " + p);
        Surface surface = reader.surface(phase, p);
        cache.put(p, surface);
        return surface;
    }

    private TreeMap<String, Object> identity(String part) {
        return new TreeMap<>(Map.of("schema", "rb-r89-natural-survey/" + part + "/v1", "design_sha256", DESIGN_SHA,
                "lane", id, "world_seed", Long.toString(seed), "evidence", EVIDENCE));
    }

    private static String seal(Seal sink, String name, Map<String, Object> doc) throws IOException {
        byte[] raw = canonical(doc);
        require(raw.length <= 256 * 1024, "Projection exceeds the frozen wire bound");
        String digest = sha256(raw);
        sink.write(name, raw);
        return digest;
    }

    static byte[] canonical(Object value) {
        return (JSON.toJson(sortedJson(JSON.toJsonTree(value))) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static JsonElement sortedJson(JsonElement value) {
        if (value.isJsonObject()) {
            var result = new JsonObject();
            new TreeMap<>(value.getAsJsonObject().asMap()).forEach((name, child) -> result.add(name, sortedJson(child)));
            return result;
        }
        if (value.isJsonArray()) {
            var result = new JsonArray();
            value.getAsJsonArray().forEach(child -> result.add(sortedJson(child)));
            return result;
        }
        return value;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static void checkBiome(String biome) {
        require(biome != null && biome.length() <= 128 && RESOURCE.matcher(biome).matches(), "Invalid native biome ID");
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
