package com.teamresourceful.resourcefulbees.smoke.r89forge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.Pattern;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** Request of this child only; the authoritative frame registration is checked by the outer host. */
final class LaneRequest {
    static final String PROPERTY = "rb.r89.forge.";
    static final String REQUEST = "request.json", DESIGN = "design.json";
    static final int REQUEST_LIMIT = 4096, DESIGN_LENGTH = 57295;
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}");
    private static final String[] KEYS = {"schema", "registration_sha256", "design_sha256", "lane", "run_id",
            "world_seed", "port_sha256", "sidecar_sha256"};

    final TerrainLane.Design design;
    final String run, save, sha, registrationSha, portSha, sidecarSha;

    private LaneRequest(TerrainLane.Design design, String run, String sha, JsonObject json) {
        this.design = design;
        this.run = run;
        this.save = "r89-forge-" + run;
        this.sha = sha;
        this.registrationSha = field(json, "registration_sha256");
        this.portSha = field(json, "port_sha256");
        this.sidecarSha = field(json, "sidecar_sha256");
    }

    static LaneRequest load(Path profile) throws IOException {
        return parse(LaneFiles.readSmall(profile.resolve(REQUEST), REQUEST_LIMIT),
                System.getProperty(PROPERTY + "requestSha"), System.getProperty(PROPERTY + "run"),
                LaneFiles.readSmall(profile.resolve(DESIGN), DESIGN_LENGTH));
    }

    static LaneRequest parse(byte[] raw, String pin, String run, byte[] designRaw) {
        checkSha(pin);
        require(raw.length > 0 && raw.length <= REQUEST_LIMIT && pin.equals(TerrainLane.sha(raw)), "Request digest or size mismatch");
        require(run != null && UUID.matcher(run).matches(), "Noncanonical run ID");
        JsonObject request = new JsonParser().parse(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
        require(request.entrySet().size() == KEYS.length, "Unexpected request fields");
        for (String key : KEYS) field(request, key);
        require("rb-r89-natural-survey/forge-request/v1".equals(field(request, "schema"))
                        && TerrainLane.DESIGN_SHA.equals(field(request, "design_sha256"))
                        && run.equals(field(request, "run_id")), "Wrong request schema, design or run");
        for (String key : new String[] {"registration_sha256", "port_sha256", "sidecar_sha256"}) checkSha(field(request, key));
        TerrainLane.Design design = TerrainLane.request(designRaw, field(request, "lane"));
        require(design.seedText.equals(field(request, "world_seed")), "Wrong frozen lane seed");
        // Gson permits duplicate keys; exact canonical bytes reject them, BOMs, escaping and trailing input.
        require(Arrays.equals(raw, TerrainLane.encode(request)), "Request is not canonical raw JSON/LF");
        return new LaneRequest(design, run, pin, request);
    }

    static void checkSha(String text) {
        require(text != null && SHA.matcher(text).matches(), "Expected lowercase SHA-256");
    }

    private static String field(JsonObject json, String key) {
        JsonElement v = json.get(key);
        require(v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isString(), "Missing/non-string request field: " + key);
        return v.getAsString();
    }
}
