package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Frozen outer-ring candidates and exact native-reader admission sets. */
final class RingFrame {
    static final String RESOURCE = "META-INF/rb-loose-bee-outer-ring.json";
    static final String SHA = "0db0327e3b5af1fdf43c44e53d292e2df0953a5f26ac26855f4cc94cef24c6c8";

    private static final Frame FRAME = load();

    static List<int[]> centers() {
        List<int[]> result = new ArrayList<>(FRAME.centers.size());
        for (int[] center : FRAME.centers) result.add(center.clone());
        return result;
    }

    static boolean includes(int x, int z, boolean center) {
        return (center ? FRAME.centerKeys : FRAME.columnKeys).contains(key(x, z));
    }

    static int chunkLimit() {
        return FRAME.centerKeys.size() + FRAME.columnKeys.size();
    }

    // Key exact block coordinates, not just the containing chunk.
    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static Frame load() {
        try (InputStream input = RingFrame.class.getResourceAsStream("/" + RESOURCE)) {
            BlindTerrain.require(input != null, "Missing independent outer-ring frame");
            ByteArrayOutputStream collect = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int n;
            while ((n = input.read(buffer)) != -1) {
                BlindTerrain.require(collect.size() + n <= 8192, "Outer-ring frame too large");
                collect.write(buffer, 0, n);
            }
            byte[] raw = collect.toByteArray();
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
            StringBuilder hex = new StringBuilder(64);
            for (byte value : digest) {
                hex.append(Character.forDigit((value >>> 4) & 15, 16));
                hex.append(Character.forDigit(value & 15, 16));
            }
            BlindTerrain.require(SHA.contentEquals(hex), "Outer-ring frame bytes changed");
            JsonObject frame = new JsonParser().parse(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            BlindTerrain.require(BlindTerrain.PROTOCOL.equals(frame.get("base_protocol_sha256").getAsString())
                            && frame.get("world_seed").getAsLong() == BlindTerrain.SEED,
                    "Outer-ring parent protocol or seed differs");
            JsonArray table = frame.getAsJsonArray("centers_xz");
            BlindTerrain.require(table.size() == 40, "Wrong outer-ring candidate count");
            JsonObject survey = frame.getAsJsonObject("survey");
            JsonArray offsetTable = survey.getAsJsonArray("grid_offsets");
            int radius = survey.get("horizontal_block_radius").getAsInt();
            BlindTerrain.require(offsetTable.size() == 8 && radius == 128
                            && survey.get("cells_per_candidate").getAsInt() == 52,
                    "Wrong outer-ring survey shape");
            int[] offsets = new int[offsetTable.size()];
            for (int i = 0; i < offsets.length; ++i) {
                offsets[i] = offsetTable.get(i).getAsInt();
                BlindTerrain.require((offsets[i] & 31) == 16 && Math.abs(offsets[i]) < radius,
                        "Outside the odd-chunk survey grid");
            }
            List<int[]> result = new ArrayList<>(table.size());
            Set<Long> centerKeys = new HashSet<>();
            Set<Long> columnKeys = new HashSet<>();
            table.forEach(point -> {
                JsonArray pos = point.getAsJsonArray();
                BlindTerrain.require(pos.size() == 2, "Expected X/Z center");
                int x = pos.get(0).getAsInt(), z = pos.get(1).getAsInt();
                BlindTerrain.require(x % 64 == 0 && z % 64 == 0 && Math.max(Math.abs(x), Math.abs(z)) == 320,
                        "Center outside the frozen outer ring");
                BlindTerrain.require(centerKeys.add(key(x, z)), "Duplicate outer-ring center");
                result.add(new int[] {x, z});
                Set<Long> local = new HashSet<>();
                for (int dz : offsets) {
                    for (int dx : offsets) {
                        if (dx * dx + dz * dz <= radius * radius) local.add(key(x + dx, z + dz));
                    }
                }
                BlindTerrain.require(local.size() == 52, "Incorrect circular column membership");
                columnKeys.addAll(local);
            });
            // Each admitted column is at the origin of its own chunk. Overlap between
            // different candidates intentionally reuses a requested chunk.
            BlindTerrain.require(centerKeys.size() == 40 && columnKeys.size() == 628,
                    "Unexpected unique outer-ring footprint");
            return new Frame(result, centerKeys, columnKeys);
        } catch (Exception error) {
            throw new IllegalStateException("Could not load the frozen outer ring", error);
        }
    }

    private static final class Frame {
        final List<int[]> centers;
        final Set<Long> centerKeys;
        final Set<Long> columnKeys;

        Frame(List<int[]> centers, Set<Long> centerKeys, Set<Long> columnKeys) {
            this.centers = centers;
            this.centerKeys = centerKeys;
            this.columnKeys = columnKeys;
        }
    }

    private RingFrame() {}
}
