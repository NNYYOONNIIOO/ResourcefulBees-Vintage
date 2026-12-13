package rb26.r89survey;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static rb26.r89survey.SurveyLane.require;

/** One host-sealed request. Geometry, seed, and thresholds cannot be supplied by the host. */
record ReferenceRequest(SurveyLane lane, String run, String sha) {
    static final int MAX_BYTES = 2048;
    private static final Pattern RUN = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final String SCHEMA = "rb-r89-natural-survey/reference-request/v1";

    static ReferenceRequest bind(byte[] supplied, String sha, byte[] frozenDesign) {
        require(supplied != null && supplied.length > 0 && supplied.length <= MAX_BYTES, "Wrong request size");
        byte[] raw = supplied.clone();
        require(SurveyLane.sha256(raw).equals(sha), "Wrong raw request hash");
        var request = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
        require(request.keySet().equals(Set.of("schema", "design_sha256", "lane", "run_id"))
                && Arrays.equals(raw, SurveyLane.canonical(request)), "Expected canonical request with exactly four fields");
        require(SCHEMA.equals(text(request.get("schema"))) && SurveyLane.DESIGN_SHA.equals(text(request.get("design_sha256"))),
                "Wrong reference request schema/design");
        String run = text(request.get("run_id"));
        require(RUN.matcher(run).matches(), "Expected canonical run UUID");
        return new ReferenceRequest(SurveyLane.bind(text(request.get("lane")), frozenDesign), run, sha);
    }

    String saveId() { return "rb-r89-" + run; }

    Map<String, Object> identity(String part, long pid) {
        return Map.of("schema", "rb-r89-natural-survey/reference-" + part + "/v1",
                "design_sha256", SurveyLane.DESIGN_SHA, "request_sha256", sha, "lane", lane.id, "run_id", run,
                "world_seed", Long.toString(lane.seed), "save_id", saveId(), "pid", pid);
    }

    private static String text(JsonElement value) {
        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(), "Expected a string request field");
        return value.getAsString();
    }
}
