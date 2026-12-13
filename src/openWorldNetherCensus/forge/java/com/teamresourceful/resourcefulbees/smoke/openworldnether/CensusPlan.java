package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure draw/halo arithmetic over the raw frame produced in this JVM; no world access. */
final class CensusPlan {
    static final String PROTOCOL_SHA = "7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922";
    static final String PLAN = "nether-census.plan.json";
    static final int HEIGHT = 256;
    static final Comparator<Cell> PROVIDER_ORDER = Comparator.comparingInt((Cell c) -> c.z).thenComparingInt(c -> c.x);
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final Pattern PINNED_SEED = Pattern.compile("(?m)^  \"world_seed\": (1313166164|0|-7046029254386353131),$");
    final String protocolSha;
    final List<Cell> targets, requests;
    final Set<Long> requestKeys;
    final JsonObject json;

    CensusPlan(String id, String protocolSha, JsonObject scout, JsonObject rules) {
        this.protocolSha = protocolSha;
        require(protocolSha.equals(scout.get("protocol_sha256").getAsString()), "Raw scout protocol does not match the census plan");
        long seed = rules.get("draw_seed").getAsLong();
        int count = rules.get("draw_count").getAsInt();
        int halo = rules.get("minimum_request_halo_chebyshev").getAsInt();
        int limit = rules.get("max_direct_requests").getAsInt();
        List<Cell> ranked = new ArrayList<>();
        Set<Long> unique = new HashSet<>();
        for (JsonElement item : scout.getAsJsonArray("frame")) {
            JsonArray pair = item.getAsJsonArray();
            Cell cell = new Cell(pair.get(0).getAsInt(), pair.get(1).getAsInt(), seed);
            require(unique.add(cell.key()), "Duplicate frame cell " + cell);
            ranked.add(cell);
        }
        ranked.sort(Comparator.comparing((Cell c) -> c.rank).thenComparingInt(c -> c.x).thenComparingInt(c -> c.z));
        List<Cell> draw = ranked.size() < count ? Collections.emptyList() : ranked.subList(0, count);
        targets = Collections.unmodifiableList(new ArrayList<>(draw));
        TreeSet<Cell> union = new TreeSet<>(PROVIDER_ORDER);
        for (Cell center : targets) {
            for (int dz = -halo; dz <= halo; dz++) {
                for (int dx = -halo; dx <= halo; dx++) union.add(new Cell(center.x + dx, center.z + dz));
            }
        }
        require(union.size() <= limit, "Provider union exceeds frozen limit");
        requests = Collections.unmodifiableList(new ArrayList<>(union));
        Set<Long> keys = new HashSet<>();
        requests.forEach(cell -> keys.add(cell.key()));
        requestKeys = Collections.unmodifiableSet(keys);
        json = record("plan", id, protocolSha);
        json.addProperty("draw_seed", seed);
        json.addProperty("draw_count", count);
        json.addProperty("halo", halo);
        json.add("scout", scout);
        json.add("targets", cells(targets));
        json.add("provider_requests", cells(requests));
    }

    static JsonObject validateProtocol(byte[] raw, String expectedSha) {
        require(expectedSha.matches("[0-9a-f]{64}") && expectedSha.equals(sha(raw)), "Wrong frozen Nether protocol SHA-256");
        String text = new String(raw, StandardCharsets.UTF_8);
        Matcher seed = PINNED_SEED.matcher(text);
        require(seed.find(), "Missing a pre-frozen Nether world seed");
        String pilot = text.substring(0, seed.start(1)) + "1313166164" + text.substring(seed.end(1));
        require(PROTOCOL_SHA.equals(sha(pilot.getBytes(StandardCharsets.UTF_8))), "Nether protocol differs from the pilot outside world_seed");
        return new JsonParser().parse(text).getAsJsonObject();
    }

    static JsonObject record(String kind, String id, String protocolSha) {
        JsonObject row = new JsonObject();
        row.addProperty("schema", "rb-open-world-forge/nether-census-" + kind + "-v1");
        row.addProperty("run_id", id);
        row.addProperty("protocol_sha256", protocolSha);
        return row;
    }

    static JsonArray cells(Iterable<Cell> cells) {
        JsonArray result = new JsonArray();
        for (Cell cell : cells) result.add(cell.json());
        return result;
    }

    static JsonArray coords(int... coordinates) {
        JsonArray array = new JsonArray();
        for (int coordinate : coordinates) array.add(coordinate);
        return array;
    }

    static String writeNew(String name, JsonObject json) throws IOException {
        Path path = Paths.get(name);
        byte[] bytes = (GSON.toJson(json) + "\n").getBytes(StandardCharsets.UTF_8);
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
        return sha(bytes);
    }

    static void verifyPlan(String frozen) throws IOException {
        require(frozen.equals(sha(Files.readAllBytes(Paths.get(PLAN)))), "Frozen plan bytes changed");
    }

    static String sha(byte[] bytes) {
        try {
            StringBuilder result = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                result.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    static final class Cell {
        final int x, z;
        final String rank;
        Cell(int x, int z) { this(x, z, null); }
        private Cell(int x, int z, long seed) { this(x, z, sha(("rb-world-distribution/v1/census/" + seed + "/" + x + "/" + z)
                .getBytes(StandardCharsets.US_ASCII))); }
        private Cell(int x, int z, String rank) { this.x = x; this.z = z; this.rank = rank; }
        long key() { return key(x, z); }
        static long key(int x, int z) { return (x & 0xffffffffL) | (long) z << 32; }
        JsonArray json() { return coords(x, z); }
        @Override public String toString() { return x + "," + z; }
    }
}
