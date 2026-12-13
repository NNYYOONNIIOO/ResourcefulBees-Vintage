package com.teamresourceful.resourcefulbees.smoke.nextforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.function.IntPredicate;

import static com.teamresourceful.resourcefulbees.smoke.nextforge.NextRequest.require;

final class ScoutEvidence {
    static final int TERRAIN_LIMIT = 512 * 1024, SOURCE_LIMIT = 8192;
    private static final String MARK = "RB_R75_NEXT_SCOUT";

    interface Reader {
        Feet center(int x, int z);
        Column surface(int x, int z);
    }

    static final class Capture {
        final int candidates;
        final byte[] raw;
        final String sha;
        Capture(int candidates, byte[] raw) {
            this.candidates = candidates;
            this.raw = raw;
            this.sha = ScoutFiles.sha256(raw);
        }
    }

    static Capture read(NextRequest request, Reader nativeReader) {
        JsonObject raw = request.identity("terrain");
        JsonArray candidates = new JsonArray();
        for (NextRequest.Point center : request.centers) {
            Feet feet = nativeReader.center(center.x, center.z);
            JsonObject record = new JsonObject();
            record.add("feet", xyz(center.x, feet.y, center.z));
            record.addProperty("biome", feet.biome);
            record.addProperty("standing", feet.dryClear ? "dry_clear" : "unsafe");
            JsonArray cells = new JsonArray();
            int plains = 0;
            // Read all 52 columns even for unsafe/non-Plains centers or a failed threshold.
            for (NextRequest.Point offset : NextRequest.OFFSETS) {
                int x = center.x + offset.x, z = center.z + offset.z;
                Column data = nativeReader.surface(x, z);
                if (NextRequest.PLAINS.equals(data.biome)) plains++;
                JsonObject cell = new JsonObject();
                cell.add("pos", xyz(x, data.y, z));
                cell.addProperty("biome", data.biome);
                cells.add(cell);
            }
            record.add("cells", cells);
            candidates.add(record);
            if (feet.dryClear && NextRequest.PLAINS.equals(feet.biome) && plains >= NextRequest.MIN_PLAINS) break;
        }
        raw.add("candidates", candidates);
        return new Capture(candidates.size(), jsonBytes(raw));
    }

    static JsonObject boundary(long gameTime, long dayTime, int players, int loaded, int audited) {
        require(gameTime == 0 && dayTime == 0 && players == 0 && loaded == audited,
                "Changed native time, player or loaded chunk boundary");
        JsonObject data = new JsonObject();
        data.addProperty("game_time", gameTime);
        data.addProperty("day_time", dayTime);
        data.addProperty("players", players);
        data.addProperty("loaded_chunks", loaded);
        data.addProperty("populated_chunks", 0); // no initial chunks / confirm() checked every loaded identity
        return data;
    }

    static byte[] source(NextRequest request, long seed, String save, JsonObject actualInputs, JsonObject before,
                         JsonObject after, Capture terrain) {
        require(seed == request.seed && save.equals(request.save), "Wrong native world seed or save");
        JsonObject raw = request.identity("source");
        raw.add("world", NextRequest.worldJson()); // emitted only after validating the native WorldInfo / provider
        raw.addProperty("save", save);
        raw.addProperty("seed", Long.toString(seed));
        raw.addProperty("phase", NextRequest.PHASE);
        raw.add("inputs_sha256", actualInputs);
        raw.add("before", before);
        raw.add("after", after);
        raw.addProperty("terrain_sha256", terrain.sha);
        return jsonBytes(raw);
    }

    static int currentPid() {
        // This scout requires HotSpot JDK 8u202; its RuntimeMXBean name starts with the native PID.
        // The host must still match this value to the real subprocess PID.
        String name = ManagementFactory.getRuntimeMXBean().getName();
        int sep = name.indexOf('@');
        require(sep > 0 && name.substring(0, sep).matches("[1-9][0-9]*"), "Could not read HotSpot PID");
        return Integer.parseInt(name.substring(0, sep));
    }

    static String begin(NextRequest request, int pid) {
        return marker("BEGIN", request, pid) + ' ' + request.requestSha;
    }

    static String complete(NextRequest request, int pid, Capture terrain, byte[] source) {
        return marker("COMPLETE", request, pid) + ' ' + terrain.sha + ' ' + ScoutFiles.sha256(source);
    }

    private static String marker(String stage, NextRequest request, int pid) {
        require(pid > 0, "Invalid native process ID");
        return MARK + ' ' + stage + ' ' + request.lane + ' ' + request.run + ' ' + pid;
    }

    static int surfaceY(int topSectionBase, IntPredicate airAt) {
        require(topSectionBase >= 0 && topSectionBase <= NextRequest.HEIGHT - 16 && (topSectionBase & 15) == 0,
                "Invalid native top-filled section");
        for (int y = topSectionBase + 15; y >= 0; y--) {
            if (!airAt.test(y)) return y;
        }
        throw new IllegalStateException("No trustworthy native surface in column");
    }

    static class Column {
        final int y;
        final String biome;
        Column(int y, String biome) {
            require(y >= 0 && y < NextRequest.HEIGHT && biome != null && biome.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"),
                    "Untrustworthy native height or biome");
            this.y = y;
            this.biome = biome;
        }
    }

    static final class Feet extends Column {
        final boolean dryClear;
        Feet(int y, String biome, boolean dryClear) {
            super(y, biome);
            require(y > 0 && y + 1 < NextRequest.HEIGHT, "Cannot read native feet and head");
            this.dryClear = dryClear;
        }
    }

    private static JsonArray xyz(int x, int y, int z) {
        JsonArray values = new JsonArray();
        values.add(x);
        values.add(y);
        values.add(z);
        return values;
    }

    private static byte[] jsonBytes(JsonObject object) {
        return (object.toString() + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private ScoutEvidence() {}
}
