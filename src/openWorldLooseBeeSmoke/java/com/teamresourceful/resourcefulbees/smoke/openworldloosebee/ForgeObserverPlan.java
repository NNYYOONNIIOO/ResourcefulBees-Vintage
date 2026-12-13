package com.teamresourceful.resourcefulbees.smoke.openworldloosebee;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Frozen input ABI. The host, not the observer, verifies the terrain-pair archive. */
final class ForgeObserverPlan {
    private static final String V1 = "rb-forge-open-world-loose-bee-plan/v1";
    private static final String V2 = "rb-forge-open-world-loose-bee-plan/v2";
    private static final long LEGACY_SEED = 1313166164L;

    final String runId, worldId, portHash, probeHash;
    final int x, y, z;
    final long worldSeed;
    private final boolean v2;

    private ForgeObserverPlan(String runId, String worldId, String portHash, String probeHash, int[] anchor,
                              long worldSeed, boolean v2) {
        this.runId = runId;
        this.worldId = worldId;
        this.portHash = portHash;
        this.probeHash = probeHash;
        this.x = anchor[0];
        this.y = anchor[1];
        this.z = anchor[2];
        this.worldSeed = worldSeed;
        this.v2 = v2;
    }

    static ForgeObserverPlan read(byte[] bytes) throws IOException {
        // A strict reader is important: lenient Gson can interpret an unquoted literal as a string.
        String raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        try (JsonReader input = new JsonReader(new StringReader(raw))) {
            String schema = null, run = null, world = null, port = null, probe = null;
            int[] anchor = null, survey = null;
            long seed = LEGACY_SEED;
            Set<String> fields = new HashSet<>();
            input.beginObject();
            while (input.hasNext()) {
                String field = input.nextName();
                require(fields.add(field), "Duplicate plan field: " + field);
                switch (field) {
                    case "schema": schema = string(input); break;
                    case "run_id": run = string(input); break;
                    case "world": world = string(input); break;
                    case "port_sha256": port = digest(input); break;
                    case "probe_sha256": probe = digest(input); break;
                    case "anchor": anchor = anchor(input); break;
                    case "survey": survey = survey(input); break;
                    case "world_seed":
                        String text = string(input);
                        seed = Long.parseLong(text);
                        require(Long.toString(seed).equals(text), "Noncanonical world_seed");
                        break;
                    case "terrain_pair_sha256": digest(input); break;
                    default: throw new IllegalStateException("Unexpected plan field: " + field);
                }
            }
            input.endObject();
            require(input.peek() == JsonToken.END_DOCUMENT, "Trailing plan contents");
            boolean v2 = V2.equals(schema);
            require(v2 || V1.equals(schema), "Wrong plan schema");
            Set<String> expected = new HashSet<>(Arrays.asList(
                    "schema", "run_id", "world", "anchor", "survey", "port_sha256", "probe_sha256"));
            if (v2) expected.addAll(Arrays.asList("world_seed", "terrain_pair_sha256"));
            require(fields.equals(expected), "Wrong fields for plan schema");
            require(UUID.fromString(run).toString().equals(run) && world.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}"),
                    "Invalid run or world identity");
            require(survey[1] <= survey[0], "Survey focal cells exceed cells");
            if (v2) {
                require(survey[0] == 52 && survey[1] >= 39, "Expected 39 to 52 Plains cells out of 52");
            } else {
                require(4 * survey[1] >= 3 * survey[0], "Anchor survey below 75% Plains");
            }
            return new ForgeObserverPlan(run, world, port, probe, anchor, seed, v2);
        }
    }

    boolean permitsStart(String actualWorldId, long actualSeed) {
        // v1 keeps its existing readiness/settings abort path; v2 never opens on a mismatched save or seed.
        return worldId.equals(actualWorldId) && (!v2 || matchesSeed(actualSeed));
    }

    boolean matchesSeed(long actualSeed) {
        return actualSeed == worldSeed;
    }

    private static int[] anchor(JsonReader input) throws IOException {
        input.beginArray();
        int[] xyz = {integer(input, -29999872, 29999872), integer(input, 0, 255), integer(input, -29999872, 29999872)};
        input.endArray();
        return xyz;
    }

    private static int[] survey(JsonReader input) throws IOException {
        int cells = 0, focal = 0;
        input.beginObject();
        while (input.hasNext()) {
            String field = input.nextName();
            if ("cells".equals(field) && cells == 0) cells = integer(input, 1, 65536);
            else if ("focal_cells".equals(field) && focal == 0) focal = integer(input, 1, 65536);
            else throw new IllegalStateException("Unexpected or duplicate survey field: " + field);
        }
        input.endObject();
        require(cells > 0 && focal > 0, "Missing survey field");
        return new int[]{cells, focal};
    }

    private static int integer(JsonReader input, int min, int max) throws IOException {
        require(input.peek() == JsonToken.NUMBER, "Expected a JSON number");
        String text = input.nextString();
        require(text.matches("-?(0|[1-9][0-9]*)"), "Invalid plan integer");
        int result = Integer.parseInt(text);
        require(result >= min && result <= max, "Plan integer outside bounds");
        return result;
    }

    private static String string(JsonReader input) throws IOException {
        require(input.peek() == JsonToken.STRING, "Expected a JSON string");
        return input.nextString();
    }

    private static String digest(JsonReader input) throws IOException {
        String value = string(input);
        require(value.matches("[0-9a-f]{64}"), "Expected a lowercase SHA-256");
        return value;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
