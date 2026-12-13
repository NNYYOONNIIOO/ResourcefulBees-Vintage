package com.teamresourceful.resourcefulbees.smoke.nextforge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Exact ABI of next_frame.py request. No registration, previous terrain, or defaults at runtime. */
final class NextRequest {
    static final String PROPERTY = "rb.r75.next.";
    static final String FORGE_SHA = "bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d";
    static final String FFD_SHA = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    static final String PHASE = "pre_population_native_chunks";
    static final String PLAINS = "minecraft:plains";
    static final int CENTERS = 24, CELLS = 52, MIN_PLAINS = 39, HEIGHT = 256;
    private static final String NS = "rb-r75-natural-next-frame";
    // build.py generates ScoutFrame from exactly one source-frozen design.
    private static final String FRAME_SHA = ScoutFrame.FRAME_SHA;
    private static final String DESIGN_NAMESPACE = ScoutFrame.DESIGN_NAMESPACE;
    private static final String R50_PORT = "fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf";
    private static final int REQUEST_LIMIT = 8192;
    private static final Gson CANONICAL = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    static final List<Point> OFFSETS = offsets();

    final String requestSha, run, lane, save, rbSha, probeSha;
    final long seed;
    final int maxChunks;
    final List<Point> centers;

    static NextRequest load(Path profile) throws IOException {
        return parse(ScoutFiles.readSmall(profile.resolve("request.json"), REQUEST_LIMIT),
                System.getProperty(PROPERTY + "requestSha"), System.getProperty(PROPERTY + "run"));
    }

    static NextRequest parse(byte[] raw, String digest, String run) throws IOException {
        require(raw.length > 0 && raw.length <= REQUEST_LIMIT, "Request byte limit");
        checkSha(digest);
        String actual = ScoutFiles.sha256(raw);
        require(actual.equals(digest), "Original request SHA-256 mismatch");
        require(run != null && run.length() == 36 && UUID.fromString(run).toString().equals(run),
                "Expected a canonical run UUID");
        for (byte b : raw) require(b >= 0, "Request must be canonical ASCII JSON");

        String lane = null, registrationSha = null, rb = null, probe = null;
        // Read only the four varying fields, without recursively tree-parsing arbitrary input.
        // The whole original byte sequence, including every skipped field, is then checked below.
        try (JsonReader reader = new JsonReader(new StringReader(new String(raw, StandardCharsets.US_ASCII)))) {
            reader.beginObject();
            while (reader.hasNext()) {
                switch (reader.nextName()) {
                    case "lane": lane = string(reader); break;
                    case "registration_sha256": registrationSha = string(reader); break;
                    case "inputs_sha256":
                        reader.beginObject();
                        while (reader.hasNext()) {
                            switch (reader.nextName()) {
                                case "rb": rb = string(reader); break;
                                case "probe": probe = string(reader); break;
                                default: reader.skipValue();
                            }
                        }
                        reader.endObject();
                        break;
                    default: reader.skipValue();
                }
            }
            reader.endObject();
            require(reader.peek() == JsonToken.END_DOCUMENT, "Trailing request content");
        }
        int index = "s01-forge".equals(lane) ? 1 : "s02-forge".equals(lane) ? 2 : 0;
        require(index != 0, "Not a registered Forge lane");
        checkSha(registrationSha);
        checkSha(rb);
        checkSha(probe);
        require(!R50_PORT.equals(rb) && !rb.equals(probe), "Expected distinct next-frame RB and probe pins");
        NextRequest request = new NextRequest(actual, run, lane, index, registrationSha, rb, probe);
        byte[] expected = (CANONICAL.toJson(request.expectedJson(registrationSha)) + "\n")
                .getBytes(StandardCharsets.US_ASCII);
        // Rejects duplicates, alternate spellings/types, extra/missing fields, and changed geometry/seed.
        // Do not hash an object reconstructed by Gson in place of the original input.
        require(Arrays.equals(raw, expected), "Request is not the exact canonical bytes for this frozen lane");
        return request;
    }

    private NextRequest(String requestSha, String run, String lane, int index, String registrationSha,
                        String rbSha, String probeSha) {
        this.requestSha = requestSha;
        this.run = run;
        this.lane = lane;
        this.rbSha = rbSha;
        this.probeSha = probeSha;
        this.save = "r75nf-" + FRAME_SHA.substring(0, 12) + "-" + registrationSha.substring(0, 12) + "-" + lane + "-scout";
        seed = ByteBuffer.wrap(draw("world-seed/" + index)).getLong(); // signed, big-endian
        centers = centers(index);
        // The published request must match the exact footprint of this pinned design's ranked centers.
        maxChunks = prefixChunks(CENTERS).size();
    }

    private JsonObject expectedJson(String registrationSha) {
        // Lexicographic keys and sorted nested object keys reproduce the CLI's ASCII pretty JSON.
        JsonObject request = new JsonObject();
        request.addProperty("attempts", 1);
        request.add("candidate_xz", pairs(centers));
        request.addProperty("frame_sha256", FRAME_SHA);
        JsonObject pins = new JsonObject();
        pins.addProperty("ffd", FFD_SHA);
        pins.addProperty("forge", FORGE_SHA);
        pins.addProperty("probe", probeSha);
        pins.addProperty("rb", rbSha);
        request.add("inputs_sha256", pins);
        request.addProperty("lane", lane);
        request.addProperty("max_candidates", CENTERS);
        request.addProperty("max_chunks", maxChunks);
        request.addProperty("max_wall_ms", 300000);
        request.addProperty("phase", PHASE);
        request.addProperty("plains_at_least", MIN_PLAINS);
        request.addProperty("registration_sha256", registrationSha);
        request.addProperty("schema", schema("request"));
        request.addProperty("scout_save", save);
        request.addProperty("seed", Long.toString(seed));
        request.addProperty("side", "forge");
        request.add("survey_offsets_xz", pairs(OFFSETS));
        request.add("world", worldJson());
        return request;
    }

    static JsonObject worldJson() {
        JsonObject world = new JsonObject();
        world.addProperty("bonus_chest", false);
        world.addProperty("dimension", "minecraft:overworld");
        world.addProperty("preset", "normal");
        world.addProperty("structures", true);
        return world;
    }

    JsonObject identity(String type) {
        JsonObject result = new JsonObject();
        result.addProperty("schema", schema(type));
        result.addProperty("request_sha256", requestSha);
        result.addProperty("run_id", run);
        return result;
    }

    Set<Long> prefixChunks(int count) {
        require(count >= 1 && count <= CENTERS, "Unexpected candidate prefix size");
        Set<Long> chunks = new HashSet<>();
        for (Point center : centers.subList(0, count)) {
            chunks.add(chunkKey(center.x, center.z));
            for (Point offset : OFFSETS) chunks.add(chunkKey(center.x + offset.x, center.z + offset.z));
        }
        return chunks;
    }

    static long chunkKey(int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        // All chunks have both indices odd or both even; no cardinal neighbor can be in the set.
        require((x & 15) == 0 && (z & 15) == 0 && (cx & 1) == (cz & 1), "Unsafe population geometry");
        return ((long) cz << 32) | (cx & 0xffffffffL);
    }

    private static List<Point> offsets() {
        List<Point> points = new ArrayList<>();
        for (int z = -112; z <= 112; z += 32) {
            for (int x = -112; x <= 112; x += 32) {
                if (x * x + z * z <= 128 * 128) points.add(new Point(x, z));
            }
        }
        require(points.size() == CELLS, "Unexpected survey geometry");
        return Collections.unmodifiableList(points);
    }

    private static List<Point> centers(int index) {
        List<RankedPoint> pool = new ArrayList<>();
        for (int z = -ScoutFrame.OUTER; z <= ScoutFrame.OUTER; z += 64) {
            for (int x = -ScoutFrame.OUTER; x <= ScoutFrame.OUTER; x += 64) {
                if (Math.max(Math.abs(x), Math.abs(z)) >= 384) {
                    pool.add(new RankedPoint(new Point(x, z), ScoutFiles.hex(draw("center/" + index + "/" + x + "/" + z))));
                }
            }
        }
        // Lowercase hex comparison equals unsigned lexicographic comparison of the 32 digest bytes.
        pool.sort(Comparator.comparing((RankedPoint value) -> value.rank)
                .thenComparingInt(value -> value.point.z).thenComparingInt(value -> value.point.x));
        int[] quadrant = new int[4];
        List<Point> picked = new ArrayList<>(CENTERS);
        for (RankedPoint value : pool) {
            Point p = value.point;
            int q = (p.x >= 0 ? 2 : 0) + (p.z >= 0 ? 1 : 0);
            if (quadrant[q] == CENTERS / 4) continue;
            boolean separated = true;
            for (Point earlier : picked) {
                if (Math.max(Math.abs(p.x - earlier.x), Math.abs(p.z - earlier.z)) < ScoutFrame.MIN_CENTER_SEPARATION) {
                    separated = false;
                    break;
                }
            }
            if (!separated) continue;
            quadrant[q]++;
            picked.add(p);
            if (picked.size() == CENTERS) break;
        }
        require(picked.size() == CENTERS, "Unexpected center geometry");
        return Collections.unmodifiableList(picked);
    }

    private static byte[] draw(String suffix) {
        return ScoutFiles.digest().digest((DESIGN_NAMESPACE + "/" + suffix).getBytes(StandardCharsets.US_ASCII));
    }

    private static String schema(String type) { return NS + '/' + type + "/v1"; }

    private static JsonArray pairs(List<Point> values) {
        JsonArray result = new JsonArray();
        for (Point p : values) {
            JsonArray pair = new JsonArray();
            pair.add(p.x);
            pair.add(p.z);
            result.add(pair);
        }
        return result;
    }

    private static String string(JsonReader reader) throws IOException {
        require(reader.peek() == JsonToken.STRING, "Expected a request string");
        return reader.nextString();
    }

    static void checkSha(String value) {
        require(value != null && value.matches("[0-9a-f]{64}"), "Expected lowercase SHA-256");
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    static final class Point {
        final int x, z;
        Point(int x, int z) { this.x = x; this.z = z; }
    }

    private static final class RankedPoint {
        final Point point;
        final String rank;
        RankedPoint(Point point, String rank) { this.point = point; this.rank = rank; }
    }
}
