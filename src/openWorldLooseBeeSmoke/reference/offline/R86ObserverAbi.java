package rb26.openworldloose;

import com.google.gson.Gson;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/** Opens only synthetic plan files; never registers listeners, starts a level, or publishes a witness. */
public final class R86ObserverAbi {
    private static final String V1 = "rb26-open-world-loose-bee-plan/v1", V2 = "rb26-open-world-loose-bee-plan/v2";
    private static final String PROTOCOL = "f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6";
    private static final String SCOUT = "a1".repeat(32), PAIR = "b2".repeat(32), PROBE = "c3".repeat(32);
    private static final long FIRST = -4643745385026951088L, SECOND = 1496651921087552050L;
    private static final long LEGACY = 1313166164L;
    private static int accepted, rejected;

    public static void main(String[] args) throws Exception {
        Path scratch = Path.of(args[0]);
        Path input = scratch.resolve("synthetic-plan.json"), unused = scratch.resolve("must-not-be-written.json");
        var window = Class.forName("rb26.openworldloose.LooseBeeObserver$Window");
        var parse = window.getDeclaredConstructor(String.class, String.class);
        parse.setAccessible(true);

        // These are the two frozen r85-spread seeds, not observations; the XYZ/survey/hashes are fixtures.
        for (long seed : new long[]{FIRST, SECOND, 0, Long.MIN_VALUE, Long.MAX_VALUE, LEGACY}) {
            boolean v2 = seed != LEGACY;
            var plan = fixture(v2);
            if (v2) plan.addProperty("world_seed", Long.toString(seed));
            var bytes = (" \n" + plan + "\r\n").getBytes(StandardCharsets.UTF_8);
            Files.write(input, bytes);
            // On the unmodified baseline, the first (otherwise valid) v2 plan stops here.
            var state = parse.newInstance(input.toString(), unused.toString());
            checkSeed(state, seed, seed == FIRST ? SECOND : FIRST, scratch);
            var proof = (Map<?, ?>) field(window, state, "proof");
            check("rb26-open-world-loose-bee-witness/v1".equals(proof.get("schema")), "Changed witness schema");
            check(PROTOCOL.equals(proof.get("protocol_sha256")) && SCOUT.equals(proof.get("scout_sha256")), "Changed protocol/scout binding");
            var rawHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            check(rawHash.equals(proof.get("plan_sha256")) && !proof.containsKey("terrain_pair_sha256")
                    && !proof.containsKey("world_seed"), "Plan binding must cover raw bytes without new witness fields");
            ++accepted;
        }

        var v2 = fixture(true);
        for (String seed : new String[]{" 1", "1 ", "+1", "01", "-01", "-0", "", "1.0", "1e3", "\uFF11",
                "9223372036854775808", "-9223372036854775809"}) {
            var bad = v2.deepCopy();
            bad.addProperty("world_seed", seed);
            reject(parse, input, unused, bad.toString(), "seed " + new JsonPrimitive(seed));
        }
        for (var nonString : new String[]{Long.toString(FIRST), "true", "null", "[\"1\"]", "{}"}) {
            var bad = v2.deepCopy();
            bad.add("world_seed", JsonParser.parseString(nonString));
            reject(parse, input, unused, bad.toString(), "non-string seed " + nonString);
        }
        for (String hash : new String[]{"B2".repeat(32), "g".repeat(64), "a".repeat(63), "a".repeat(65), " " + PAIR}) {
            var bad = v2.deepCopy();
            bad.addProperty("terrain_pair_sha256", hash);
            reject(parse, input, unused, bad.toString(), "invalid terrain-pair hash");
        }
        for (String missing : v2.keySet()) {
            var bad = v2.deepCopy();
            bad.remove(missing);
            reject(parse, input, unused, bad.toString(), "missing v2 " + missing);
        }
        String raw = v2.toString();
        reject(parse, input, unused, raw.replace('"' + PAIR + '"', PAIR), "unquoted hash");
        reject(parse, input, unused, raw.replace('"' + Long.toString(FIRST) + '"', "0"), "number zero seed");
        reject(parse, input, unused, raw.replace(PROTOCOL, PROBE), "wrong protocol");
        reject(parse, input, unused, raw.replace(SCOUT, SCOUT.toUpperCase(Locale.ROOT)), "wrong scout hash syntax");
        reject(parse, input, unused, raw.replace("1536,64,-384", "1600,64,-384"), "out-of-range v2 anchor");
        reject(parse, input, unused, raw.replace("1536,64,-384", "1535,64,-384"), "off-lattice v2 anchor");
        reject(parse, input, unused, raw.replace("1536,64,-384", "1536,319,-384"), "out-of-range Y");
        reject(parse, input, unused, raw.replace("\"focal_cells\":39", "\"focal_cells\":38"), "insufficient Plains cells");
        reject(parse, input, unused, raw.replace("\"OfflineR86\"", "true"), "wrong world token type");
        reject(parse, input, unused, raw.replace("1536,64,-384", "1536,\"64\",-384"), "string anchor Y");
        reject(parse, input, unused, raw.replace("1536,64,-384", "1536,6.4e1,-384"), "fraction/exponent anchor Y");
        reject(parse, input, unused, raw.replace("\"cells\":52", "\"cells\":[52]"), "array survey count");
        reject(parse, input, unused, raw.replace("\"focal_cells\":39", "\"focal_cells\":39,\"focal_cells\":39"), "duplicate survey field");
        reject(parse, input, unused, raw.replaceFirst(".$", ",\"world_seed\":\"1\"}"), "duplicate seed");
        reject(parse, input, unused, raw.replaceFirst(".$", ",\"unexpected\":true}"), "extra v2 key");
        var badPairType = v2.deepCopy();
        badPairType.add("terrain_pair_sha256", JsonNull.INSTANCE);
        reject(parse, input, unused, badPairType.toString(), "null terrain-pair hash");
        var v1 = fixture(false);
        var legacyRaw = v1.toString();
        reject(parse, input, unused, legacyRaw.replace("0,64,0", "384,64,0"), "legacy anchor still within +/-256");
        for (String extra : new String[]{"world_seed", "terrain_pair_sha256"}) {
            var bad = v1.deepCopy();
            bad.add(extra, v2.get(extra));
            reject(parse, input, unused, bad.toString(), "v1 extra " + extra);
        }
        check(Files.notExists(unused), "Test produced a witness");
        System.out.printf("PASS: R86 Java-only observer ABI (%d accepted, %d rejected; no witness written)%n", accepted, rejected);
    }

    private static JsonObject fixture(boolean v2) {
        return JsonParser.parseString("""
                {"schema":"%s","protocol_sha256":"%s","scout_sha256":"%s",
                 "run_id":"66de6bff-ead7-4bbc-9a01-d8eb79b47b77","world":"OfflineR86",
                 "anchor":[%s],"survey":{"cells":52,"focal_cells":39},"probe_sha256":"%s"%s}
                """.formatted(v2 ? V2 : V1, PROTOCOL, SCOUT, v2 ? "1536,64,-384" : "0,64,0", PROBE,
                v2 ? ",\"world_seed\":\"" + FIRST + "\",\"terrain_pair_sha256\":\"" + PAIR + "\"" : "")).getAsJsonObject();
    }

    private static void checkSeed(Object state, long seed, long other, Path scratch) throws Exception {
        long loaded = (Long) field(state.getClass(), state, "worldSeed");
        check(loaded == seed, "Plan seed was truncated or replaced");
        var observer = LooseBeeObserver.class;
        var match = observer.getDeclaredMethod("seedsMatch", long.class, long.class, long.class);
        match.setAccessible(true);
        check((Boolean) match.invoke(null, loaded, seed, seed), "Matching level/options seeds rejected");
        check(!(Boolean) match.invoke(null, loaded, other, seed), "Wrong level seed accepted");
        check(!(Boolean) match.invoke(null, loaded, seed, other), "Wrong world-options seed accepted");
        check(!(Boolean) match.invoke(null, loaded, other, other), "Agreement alone bypassed the plan seed");
        var runtime = observer.getDeclaredMethod("runtimeProof", long.class, Map.class, Map.class, Path.class);
        runtime.setAccessible(true);
        var proof = (Map<?, ?>) runtime.invoke(null, loaded, Map.of(), Map.of(), scratch);
        var gson = (Gson) field(observer, null, "JSON");
        var seedToken = JsonParser.parseString(gson.toJson(proof)).getAsJsonObject().getAsJsonPrimitive("seed");
        check(proof.get("seed") instanceof Long && seedToken.isNumber() && seedToken.toString().equals(Long.toString(seed)),
                "witness/v1 runtime.seed must be an exact JSON integer backed by Gson Long");
    }

    private static Object field(Class<?> owner, Object instance, String name) throws Exception {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static void reject(java.lang.reflect.Constructor<?> parse, Path input, Path output, String raw, String label) throws Exception {
        Files.writeString(input, raw, StandardCharsets.UTF_8);
        try {
            parse.newInstance(input.toString(), output.toString());
        } catch (InvocationTargetException failure) {
            Throwable error = failure.getCause();
            if (!(error instanceof IllegalStateException || error instanceof IllegalArgumentException
                    || error instanceof JsonParseException || error instanceof IOException)) throw failure;
            ++rejected;
            return;
        }
        throw new AssertionError("Accepted " + label);
    }

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }
}
