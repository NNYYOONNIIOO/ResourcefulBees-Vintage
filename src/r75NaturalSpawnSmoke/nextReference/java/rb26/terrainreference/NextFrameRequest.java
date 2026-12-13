package rb26.terrainreference;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** The reference lane wire checks and scan order; no Minecraft types or access to the other side. */
final class NextFrameRequest {
    static final String FRAME_SHA = "@FRAME_SHA256@";
    static final String FRAME_RESOURCE = "META-INF/rb-r75-next-frame.json";
    static final String PHASE = "pre_initialization_noise_column";
    static final String MARK = "RB_R75_NEXT_SCOUT";
    static final int REQUEST_LIMIT = 16 * 1024, FRAME_LIMIT = 64 * 1024;
    static final Gson JSON = new GsonBuilder().disableHtmlEscaping().setStrictness(Strictness.STRICT).create();
    private static final Gson PRETTY = JSON.newBuilder().setPrettyPrinting().create();
    private static final String NS = "rb-r75-natural-next-frame/", PLAINS = "minecraft:plains";
    private static final int CENTERS = 24, CELLS = 52, REQUIRED_PLAINS = 39;

    final String sha, lane, run, save;
    final long seed;
    final Map<String, String> inputs;
    private final JsonObject world;
    private final List<Xz> centers, offsets;

    private NextFrameRequest(String sha, String lane, String run, String save, long seed, JsonObject world,
                             Map<String, String> inputs, List<Xz> centers, List<Xz> offsets) {
        this.sha = sha;
        this.lane = lane;
        this.run = run;
        this.save = save;
        this.seed = seed;
        this.world = world;
        this.inputs = Map.copyOf(inputs);
        this.centers = centers;
        this.offsets = offsets;
    }

    static NextFrameRequest read(byte[] raw, String expectedSha, String run, byte[] frozen) {
        require(raw.length > 0 && raw.length <= REQUEST_LIMIT && isSha(expectedSha)
                && sha256(raw).equals(expectedSha), "Request bytes do not match the JVM pin");
        require(run != null && run.length() == 36 && UUID.fromString(run).toString().equals(run), "Noncanonical run UUID");
        require(frozen.length <= FRAME_LIMIT && sha256(frozen).equals(FRAME_SHA), "Wrong embedded next frame bytes");
        var frame = JSON.fromJson(new String(frozen, StandardCharsets.US_ASCII), JsonObject.class);
        var supplied = JSON.fromJson(new String(raw, StandardCharsets.US_ASCII), JsonObject.class);
        require(supplied != null, "Expected a request object");
        String lane = text(supplied, "lane");
        int seedIndex = switch (lane) {
            case "s01-reference" -> 1;
            case "s02-reference" -> 2;
            default -> throw new IllegalStateException("Not a scheduled reference lane");
        };
        String registration = text(supplied, "registration_sha256");
        String probe = text(supplied.getAsJsonObject("inputs_sha256"), "probe");
        require(isSha(registration) && isSha(probe), "Invalid registration or scout SHA-256");
        var cohort = frame.getAsJsonArray("cohorts").get(seedIndex - 1).getAsJsonObject();
        var geometry = frame.getAsJsonObject("geometry");
        var world = frame.getAsJsonObject("world");
        var source = frame.getAsJsonObject("platforms").getAsJsonObject("reference");
        var inputs = source.getAsJsonObject("fixed_sha256").deepCopy();
        inputs.addProperty("probe", probe);
        String save = "r75nf-" + FRAME_SHA.substring(0, 12) + "-" + registration.substring(0, 12) + "-" + lane + "-scout";
        String seed = text(cohort, "seed");

        // Rebuild exactly the CLI object. Raw equality also rejects duplicate keys, changed
        // representations (e.g. numeric seed, bool for int), CRLF/BOM and extra/omitted fields.
        var expected = new JsonObject();
        expected.addProperty("schema", schema("request"));
        expected.addProperty("frame_sha256", FRAME_SHA);
        expected.addProperty("registration_sha256", registration);
        expected.addProperty("lane", lane);
        expected.addProperty("side", "reference");
        expected.addProperty("seed", seed);
        expected.add("world", world);
        expected.addProperty("scout_save", save);
        expected.add("candidate_xz", cohort.get("centers_xz"));
        expected.add("survey_offsets_xz", geometry.get("survey_offsets_xz"));
        expected.add("inputs_sha256", inputs);
        expected.add("phase", source.get("phase"));
        expected.add("max_wall_ms", frame.getAsJsonObject("budget").get("ms_per_scout"));
        expected.addProperty("attempts", 1);
        expected.addProperty("plains_at_least", REQUIRED_PLAINS);
        expected.addProperty("max_candidates", CENTERS);
        expected.addProperty("max_chunks", 0);
        require(Arrays.equals(raw, canonical(expected)), "Request differs from the frozen canonical CLI bytes");
        var hashes = new TreeMap<String, String>();
        inputs.entrySet().forEach(entry -> hashes.put(entry.getKey(), entry.getValue().getAsString()));
        return new NextFrameRequest(expectedSha, lane, run, save, Long.parseLong(seed), world, hashes,
                points(cohort.getAsJsonArray("centers_xz"), CENTERS), points(geometry.getAsJsonArray("survey_offsets_xz"), CELLS));
    }

    Capture scan(Reader reader) {
        var rows = new JsonArray();
        for (var point : centers) {
            var center = reader.center(point.x(), point.z());
            require(center.y() >= -64 && center.y() <= 318, "Native feet outside reference build height");
            var row = new JsonObject();
            row.add("feet", xyz(point.x(), center.y(), point.z()));
            row.addProperty("biome", biome(center.biome()));
            row.addProperty("standing", center.dryClear() ? "dry_clear" : "unsafe");
            var cells = new JsonArray();
            int plains = 0;
            for (var offset : offsets) {
                int x = point.x() + offset.x(), z = point.z() + offset.z();
                var column = reader.column(x, z);
                require(column.y() >= -64 && column.y() <= 319, "Native surface outside reference build height");
                var cell = new JsonObject();
                cell.add("pos", xyz(x, column.y(), z));
                cell.addProperty("biome", biome(column.biome()));
                cells.add(cell);
                if (PLAINS.equals(column.biome())) ++plains;
            }
            row.add("cells", cells);
            rows.add(row);
            if (center.dryClear() && PLAINS.equals(center.biome()) && plains >= REQUIRED_PLAINS) break;
        }
        var terrain = identity("terrain");
        terrain.add("candidates", rows);
        return new Capture(canonical(terrain), rows.size());
    }

    byte[] source(long actualSeed, Map<String, String> actualInputs, Map<String, Object> before,
                  Map<String, Object> after, String terrainSha) {
        require(seed == actualSeed && inputs.equals(actualInputs), "Loaded reference inputs or seed changed");
        var source = identity("source");
        source.add("world", world);
        source.addProperty("save", save);
        source.addProperty("seed", Long.toString(actualSeed));
        source.addProperty("phase", PHASE);
        source.add("inputs_sha256", JSON.toJsonTree(actualInputs));
        source.add("before", JSON.toJsonTree(before));
        source.add("after", JSON.toJsonTree(after));
        source.addProperty("terrain_sha256", terrainSha);
        return canonical(source);
    }

    JsonObject identity(String part) {
        var object = new JsonObject();
        object.addProperty("schema", schema(part));
        object.addProperty("request_sha256", sha);
        object.addProperty("run_id", run);
        return object;
    }

    String begin(long pid) {
        return MARK + " BEGIN " + lane + " " + run + " " + pid + " " + sha;
    }

    String complete(long pid, String terrainSha, String sourceSha) {
        return MARK + " COMPLETE " + lane + " " + run + " " + pid + " " + terrainSha + " " + sourceSha;
    }

    private static String schema(String part) { return NS + part + "/v1"; }

    private static String text(JsonObject object, String name) {
        JsonElement field = object == null ? null : object.get(name);
        require(field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString(), "Expected text " + name);
        return field.getAsString();
    }

    private static List<Xz> points(JsonArray array, int count) {
        require(array.size() == count, "Wrong embedded geometry size");
        var points = new ArrayList<Xz>(count);
        for (var entry : array) {
            var pair = entry.getAsJsonArray();
            points.add(new Xz(pair.get(0).getAsInt(), pair.get(1).getAsInt()));
        }
        return List.copyOf(points);
    }

    private static String biome(String key) {
        require(key != null && key.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"), "Invalid native biome key");
        return key;
    }

    private static JsonArray xyz(int x, int y, int z) {
        var array = new JsonArray(3);
        array.add(x);
        array.add(y);
        array.add(z);
        return array;
    }

    /** json.dumps(indent=2,sort_keys=True) for the frozen ASCII request and common evidence. */
    static byte[] canonical(JsonElement element) {
        return (PRETTY.toJson(sorted(element)) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static JsonElement sorted(JsonElement value) {
        if (value.isJsonObject()) {
            var result = new JsonObject();
            new TreeMap<>(value.getAsJsonObject().asMap()).forEach((name, child) -> result.add(name, sorted(child)));
            return result;
        }
        if (value.isJsonArray()) {
            var result = new JsonArray(value.getAsJsonArray().size());
            value.getAsJsonArray().forEach(child -> result.add(sorted(child)));
            return result;
        }
        return value;
    }

    static boolean isSha(String hash) { return hash != null && hash.matches("[0-9a-f]{64}"); }
    static String sha256(byte[] bytes) { return HexFormat.of().formatHex(digest().digest(bytes)); }

    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    record Xz(int x, int z) { }
    record Center(int y, String biome, boolean dryClear) { }
    record Column(int y, String biome) { }
    record Capture(byte[] bytes, int centerCount) { }
    interface Reader {
        Center center(int x, int z);
        Column column(int x, int z);
    }
}
