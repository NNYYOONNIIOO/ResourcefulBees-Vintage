package local.rb112.beerender;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;

/** No Forge, Minecraft, or GPU: submit the runner's real static plan and malformed variations. */
public final class BeeDisplayPlanTest {
    private static final String SCHEMA = "BEE_DISPLAY_PLAN_SCHEMA ";
    private static final String PROTOCOL = "BEE_DISPLAY_PLAN_PROTOCOL ";
    private static int rejected;

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Pass the runner's ASSETS_PASS JSON receipt");
        JsonObject receipt;
        try (Reader input = Files.newBufferedReader(Paths.get(args[0]), StandardCharsets.UTF_8)) {
            receipt = new JsonParser().parse(input).getAsJsonObject();
        }
        require("ASSETS_PASS".equals(receipt.get("status").getAsString()), "Need a successful static asset receipt");
        String valid = receipt.getAsJsonObject("plan").toString();
        BeeDisplayPlan accepted = BeeDisplayPlan.parse(new StringReader(valid));
        require(accepted.rows == 70 && accepted.bees.size() == 25 && accepted.watchedTextures.size() == 55,
                "Unexpected 26.3 evidence matrix coverage");
        Set<String> registry = new LinkedHashSet<>();
        receipt.getAsJsonObject("plan").getAsJsonArray("registered_ids").forEach(id -> registry.add(id.getAsString()));
        accepted.verifyRegistered(registry);
        try {
            accepted.verifyRegistered(Collections.singleton("resourcefulbees:unexpected_bee"));
            throw new AssertionError("Registry mismatch accepted");
        } catch (BeeDisplayPlan.InvalidPlan invalid) {
            diagnose(invalid, "BEE_DISPLAY_PLAN_CATALOG $.registered_ids:");
        }

        rejects(valid, plan -> plan.remove("protocol"), PROTOCOL + "$.protocol:");
        rejects(valid, plan -> plan.addProperty("protocol", "rb112-bee-display-plan/v999"), PROTOCOL + "$.protocol:");
        rejects(valid, plan -> plan.add("protocol", JsonNull.INSTANCE), PROTOCOL + "$.protocol:");
        rejects(valid, plan -> plan.add("default_ids", plan.remove("registered_ids")), SCHEMA + "$.registered_ids:");
        rejects(valid, plan -> plan.addProperty("registered_ids", "resourcefulbees:iron_bee"), SCHEMA + "$.registered_ids:");
        rejects(valid, plan -> {
            JsonArray ids = plan.getAsJsonArray("registered_ids");
            ids.add(ids.get(0));
        }, SCHEMA + "$.registered_ids[30]:");
        rejects(valid, plan -> plan.add("watched_textures", JsonNull.INSTANCE), SCHEMA + "$.watched_textures:");
        rejects(valid, plan -> first(plan).addProperty("id", "resourcefulbees:unexpected_bee"), SCHEMA + "$.bees[0].id:");
        rejects(valid, plan -> plan.getAsJsonArray("bees").add(first(plan)), SCHEMA + "$.bees[25].id:");
        rejects(valid, plan -> first(plan).addProperty("jar_color", "#123"), SCHEMA + "$.bees[0].jar_color:");
        rejects(valid, plan -> first(plan).addProperty("time_dependent", "false"), SCHEMA + "$.bees[0].time_dependent:");
        rejects(valid, plan -> first(plan).getAsJsonArray("variants").add("not_a_case"), SCHEMA + "$.bees[0].variants[");
        rejects(valid, plan -> first(plan).getAsJsonArray("variants").add("calm"), SCHEMA + "$.bees[0].variants[");
        rejects(valid, plan -> first(plan).getAsJsonArray("variants").add(BeeDisplayPlan.UV_CONTROL), SCHEMA + "$.bees[0].variants:");
        rejects(valid, plan -> first(plan).addProperty("calm", "not/in/watched"), SCHEMA + "$.bees[0].calm:");
        rejects("{\"protocol\":null,\"protocol\":null}", SCHEMA + "$.protocol:");
        rejects(valid + "{}", "BEE_DISPLAY_PLAN_JSON $");
        rejects("{protocol: 'not JSON'}", "BEE_DISPLAY_PLAN_JSON $");
        System.out.println("PASS: 26.3 runner plan (70 rows) and " + rejected + " coded preflight rejections");
    }

    private static JsonObject first(JsonObject plan) {
        return plan.getAsJsonArray("bees").get(0).getAsJsonObject();
    }

    private static void rejects(String valid, Consumer<JsonObject> mutation, String prefix) throws Exception {
        JsonObject document = new JsonParser().parse(valid).getAsJsonObject();
        mutation.accept(document);
        rejects(document.toString(), prefix);
    }

    private static void rejects(String data, String prefix) throws Exception {
        try {
            BeeDisplayPlan.parse(new StringReader(data));
            throw new AssertionError("Malformed plan accepted; expected " + prefix);
        } catch (BeeDisplayPlan.InvalidPlan invalid) {
            diagnose(invalid, prefix);
        }
    }

    private static void diagnose(BeeDisplayPlan.InvalidPlan invalid, String prefix) {
        require(invalid.getMessage().startsWith(prefix), "Expected " + prefix + ", got " + invalid.getMessage());
        rejected++;
    }

    private static void require(boolean correct, String detail) {
        if (!correct) throw new AssertionError(detail);
    }
}
