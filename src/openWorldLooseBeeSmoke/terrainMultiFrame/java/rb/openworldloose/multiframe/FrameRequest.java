package rb.openworldloose.multiframe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Frozen terrain requests and pure selection. Native API, provenance and lifecycle belong to adapters. */
public final class FrameRequest {
    public static final String FRAME_SCHEMA = "rb-open-world-loose-bee-multiframe/v1";
    public static final String TERRAIN_SCHEMA = "rb-open-world-loose-bee-multiframe-terrain/v1";
    public static final String SOURCE_SCHEMA = "rb-open-world-loose-bee-multiframe-source/v1";
    public static final String RESOURCE = "META-INF/rb-loose-bee-multiframe.json";
    public static final String FRAME_SHA256 = "2eecb8dcbe725fae3374546b052364b08062f4b968b19b2b347b1499b9f1bb89";
    public static final String BASE_PROTOCOL_SHA256 = "f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6";
    public static final String LOG_PREFIX = "RB_LOOSE_MULTI_TERRAIN";
    private static final String PLAINS = "minecraft:plains";
    private static final Pattern BIOME = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private static final int[] GRID = {-112, -80, -48, -16, 16, 48, 80, 112};
    private static final int RADIUS = 128, CELLS = 52, MIN_PLAINS = 39, CANDIDATES = 12;
    private static final int MAX_FRAME_BYTES = 32768;

    public final String side, seedText, band;
    public final int seedIndex;
    public final long seed;
    private final List<int[]> centers;
    private final Set<Long> centerKeys = new HashSet<>(), columnKeys = new HashSet<>();
    private final int chunkLimit;

    public interface Reader {
        Center center(int x, int z);
        Column column(int x, int z);
    }

    public static final class Center {
        public final int feetY;
        public final String biome;
        public final boolean dryClear;

        public Center(int feetY, String biome, boolean dryClear) {
            this.feetY = feetY;
            this.biome = biome;
            this.dryClear = dryClear;
        }
    }

    public static final class Column {
        public final int surfaceY;
        public final String biome;

        public Column(int surfaceY, String biome) {
            this.surfaceY = surfaceY;
            this.biome = biome;
        }
    }

    public static final class Capture {
        public final String status, terrainSha256;
        public final int candidateCount, columnCount;
        private final FrameRequest request;
        private final String runId;
        private final byte[] raw;

        private Capture(FrameRequest request, String runId, boolean ready, int count, byte[] raw) {
            this.request = request;
            this.runId = runId;
            status = ready ? "ANCHOR_READY" : "UNAVAILABLE";
            candidateCount = count;
            columnCount = count * CELLS;
            this.raw = raw;
            terrainSha256 = sha256(raw);
        }

        public byte[] terrainBytes() { return raw.clone(); }
    }

    public static FrameRequest load(String side, int seedIndex, String band) throws IOException {
        require("forge".equals(side) || "reference".equals(side), "Unknown side");
        require(seedIndex >= 1 && seedIndex <= 4, "Unexpected seed index");
        int stratum = "N".equals(band) ? 0 : "M".equals(band) ? 1 : "F".equals(band) ? 2 : -1;
        require(stratum >= 0, "Unknown band");
        byte[] raw = resource();
        require(FRAME_SHA256.equals(sha256(raw)), "Unexpected embedded frame bytes");
        JsonObject frame = new JsonParser().parse(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
        require(FRAME_SCHEMA.equals(frame.get("schema").getAsString()) &&
                BASE_PROTOCOL_SHA256.equals(frame.get("base_protocol_sha256").getAsString()), "Wrong frame schema or parent protocol");
        JsonObject seedRow = frame.getAsJsonArray("seeds").get(seedIndex - 1).getAsJsonObject();
        JsonObject limits = frame.getAsJsonArray("bands").get(stratum).getAsJsonObject();
        JsonObject group = seedRow.getAsJsonArray("strata").get(stratum).getAsJsonObject();
        require(seedRow.get("seed_index").getAsInt() == seedIndex && band.equals(group.get("band").getAsString())
                && band.equals(limits.get("band").getAsString()), "Lost frame schedule order");
        return new FrameRequest(side, seedIndex, seedRow.get("seed").getAsString(), band, group,
                limits.get("min_radius").getAsInt(), limits.get("max_radius").getAsInt());
    }

    private FrameRequest(String side, int seedIndex, String seedText, String band, JsonObject group, int low, int high) {
        this.side = side;
        this.seedIndex = seedIndex;
        this.seedText = seedText;
        this.seed = Long.parseLong(seedText);
        require(seed != 0 && Long.toString(seed).equals(seedText), "Expected signed decimal long seed");
        this.band = band;
        JsonArray raw = group.getAsJsonArray("centers_xz");
        require(raw.size() == CANDIDATES, "Unexpected center count");
        centers = new ArrayList<>(raw.size());
        Set<Long> chunks = new HashSet<>();
        for (int i = 0; i < raw.size(); ++i) {
            JsonArray point = raw.get(i).getAsJsonArray();
            require(point.size() == 2, "Expected XZ center");
            int x = point.get(0).getAsInt(), z = point.get(1).getAsInt();
            int r = Math.max(Math.abs(x), Math.abs(z));
            require((x & 63) == 0 && (z & 63) == 0 && r >= low && r <= high && centerKeys.add(key(x, z)),
                    "Duplicate or out-of-band center");
            centers.add(new int[]{x, z});
            addChunk(chunks, x, z);
            int count = 0;
            for (int dz : GRID) for (int dx : GRID) {
                if (dx * dx + dz * dz > RADIUS * RADIUS) continue;
                columnKeys.add(key(x + dx, z + dz));
                addChunk(chunks, x + dx, z + dz);
                ++count;
            }
            require(count == CELLS, "Unexpected survey geometry");
        }
        chunkLimit = chunks.size();
        require(chunkLimit <= CANDIDATES * (CELLS + 1) && chunkLimit == group.get("forge_chunk_limit").getAsInt(),
                "Wrong native chunk footprint");
    }

    private static byte[] resource() throws IOException {
        try (InputStream input = FrameRequest.class.getResourceAsStream("/" + RESOURCE)) {
            if (input == null) throw new IOException("Missing embedded multiframe");
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) != -1; ) {
                if (data.size() + n > MAX_FRAME_BYTES) throw new IOException("Oversized embedded multiframe");
                data.write(buffer, 0, n);
            }
            return data.toByteArray();
        }
    }

    private static long key(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }

    private static void addChunk(Set<Long> chunks, int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        require((x & 15) == 0 && (z & 15) == 0 && (cx & 1) == (cz & 1)
                && Math.abs(cx) <= 103 && Math.abs(cz) <= 103, "Invalid native chunk geometry");
        chunks.add(key(cx, cz));
    }

    public boolean allows(int x, int z, boolean center) {
        return (center ? centerKeys : columnKeys).contains(key(x, z));
    }

    public int forgeChunkLimit() { return chunkLimit; }

    public static String worldName(String runId) { return "rb-loose-multi-" + checkedRun(runId); }

    public JsonObject identity(String runId) {
        JsonObject root = new JsonObject();
        root.addProperty("frame_sha256", FRAME_SHA256);
        root.addProperty("side", side);
        root.addProperty("run_id", checkedRun(runId));
        root.addProperty("seed_index", seedIndex);
        root.addProperty("seed", seedText);
        root.addProperty("band", band);
        return root;
    }

    public Capture scan(String runId, Reader reader) {
        JsonObject terrain = identity(runId);
        terrain.addProperty("schema", TERRAIN_SCHEMA);
        terrain.addProperty("source", "forge".equals(side) ? "forge_native_surface_and_column_biome" :
                "reference_native_surface_and_zoomed_biome");
        JsonArray rows = new JsonArray();
        terrain.add("candidates", rows);
        int minY = "forge".equals(side) ? 0 : -64, maxY = "forge".equals(side) ? 255 : 319;
        boolean ready = false;
        for (int[] point : centers) {
            int x = point[0], z = point[1];
            Center center = reader.center(x, z);
            require(center != null, "Missing native center");
            JsonObject row = new JsonObject();
            JsonObject feet = position(x, center.feetY, z, center.biome, minY, maxY - 1);
            feet.addProperty("standing", center.dryClear ? "dry_clear" : "unsafe");
            row.add("center", feet);
            JsonArray columns = new JsonArray();
            int plains = 0;
            for (int dz : GRID) for (int dx : GRID) {
                if (dx * dx + dz * dz > RADIUS * RADIUS) continue;
                Column cell = reader.column(x + dx, z + dz);
                require(cell != null, "Missing native column");
                columns.add(position(x + dx, cell.surfaceY, z + dz, cell.biome, minY, maxY));
                if (PLAINS.equals(cell.biome)) ++plains;
            }
            row.add("cells", columns);
            rows.add(row);
            ready = center.dryClear && PLAINS.equals(center.biome) && plains >= MIN_PLAINS;
            if (ready) break;
        }
        return new Capture(this, runId, ready, rows.size(), (terrain + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private static JsonObject position(int x, int y, int z, String biome, int minY, int maxY) {
        require(y >= minY && y <= maxY && biome != null && biome.length() <= 256 && BIOME.matcher(biome).matches(),
                "Invalid native height or biome ID");
        JsonArray pos = new JsonArray();
        pos.add(x);
        pos.add(y);
        pos.add(z);
        JsonObject placed = new JsonObject();
        placed.add("pos", pos);
        placed.addProperty("biome", biome);
        return placed;
    }

    public String beginMarker(String runId, String probeSha256) {
        require(probeSha256 != null && SHA.matcher(probeSha256).matches(), "Invalid probe hash");
        return LOG_PREFIX + " BEGIN " + side + " " + checkedRun(runId) + " " + FRAME_SHA256 + " " + probeSha256 +
                " " + seedIndex + " " + seedText + " " + band;
    }

    public String completeMarker(String runId, Capture capture, byte[] sourceRaw) {
        require(capture.request == this && capture.runId.equals(runId) && sourceRaw.length > 0, "Mismatched capture, run or source");
        return LOG_PREFIX + " COMPLETE " + side + " " + checkedRun(runId) + " " + FRAME_SHA256 + " " +
                capture.terrainSha256 + " " + sha256(sourceRaw) + " " + capture.status + " " + capture.candidateCount + " " + capture.columnCount;
    }

    public static String sha256(byte[] raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
            char[] hex = new char[digest.length * 2];
            String digits = "0123456789abcdef";
            for (int i = 0; i < digest.length; ++i) {
                hex[2 * i] = digits.charAt((digest[i] & 255) >>> 4);
                hex[2 * i + 1] = digits.charAt(digest[i] & 15);
            }
            return new String(hex);
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    private static String checkedRun(String id) {
        require(id != null && id.equals(UUID.fromString(id).toString()), "Expected canonical run UUID");
        return id;
    }

    private static void require(boolean okay, String reason) { if (!okay) throw new IllegalArgumentException(reason); }
}
