package com.teamresourceful.resourcefulbees.smoke.openworldloosebee;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/** Exercises the production plan reader and pre-open binding without an engine or Loader bootstrap. */
public final class ForgeObserverPlanCases {
    private static final String RUN = "80b78ed5-d809-4157-aba4-871900371fb0", WORLD = "R86-fixture";
    private static final String HASH = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
    private static final long LEGACY = 1313166164L;
    private static final long NEGATIVE = -2960452266623484036L, POSITIVE = 6312290769307609575L;

    public static void main(String[] args) throws Exception {
        Path scratch = Paths.get(args[0]);
        ForgeObserverPlan legacy = read(base("v1", 8, 6) + "}");
        check(legacy.matchesSeed(LEGACY) && legacy.permitsStart(WORLD, LEGACY), "Changed v1 fixed world");
        check(legacy.permitsStart(WORLD, NEGATIVE) && !legacy.matchesSeed(NEGATIVE), "Changed v1 settings abort path");
        check(!legacy.permitsStart("other-save", LEGACY), "v1 admitted wrong save");
        reject("v1 basis below 75%", base("v1", 8, 5) + "}");
        reject("v1 with v2 fields", v2(quote(Long.toString(POSITIVE)), quote(HASH), 52, 39)
                .replace("bee-plan/v2", "bee-plan/v1"));

        for (long seed : new long[]{NEGATIVE, POSITIVE, Long.MIN_VALUE, Long.MAX_VALUE, 0L}) {
            ForgeObserverPlan plan = read(v2(quote(Long.toString(seed)), quote(HASH), 52, 39));
            check(plan.worldSeed == seed && plan.permitsStart(WORLD, seed), "Did not bind signed long " + seed);
            check(plan.matchesSeed(seed) && !plan.matchesSeed(~seed), "Active window lost seed pin");
            check(!plan.permitsStart(WORLD, LEGACY), "v2 admitted legacy seed in intended save");
            check(!plan.permitsStart(WORLD, seed == Long.MAX_VALUE ? seed - 1 : seed + 1), "v2 admitted adjacent long");
            check(!plan.permitsStart("other-save", seed), "v2 admitted right seed in wrong save");
            check(!plan.permitsStart("old-save", LEGACY), "v2 admitted legacy world");
            check(plan.runId.equals(RUN) && plan.x == -104 && plan.y == 64 && plan.z == 24
                    && plan.portHash.equals(HASH) && plan.probeHash.equals(HASH), "Changed legacy plan values");
        }
        String seed = quote(Long.toString(POSITIVE)), pair = quote(HASH);
        String valid = v2(seed, pair, 52, 52);
        read(valid);
        read("{\"world_seed\":" + seed + ",\"terrain_pair_sha256\":" + pair + "," + base("v2", 52, 39).substring(1) + "}");
        for (String token : new String[]{"0", Long.toString(NEGATIVE), "1.25", "null", "true", "[]", "{}", "+1", "01",
                "''", "\"\"", "\" 1\"", "\"1 \"", "\"1\\n\"", "\"-0\"", "\"+1\"", "\"00\"", "\"-01\"",
                "\"1e2\"", "\"1.0\"", "\"\\u0661\"", "\"9223372036854775808\"", "\"-9223372036854775809\""}) {
            reject("seed " + token, v2(token, pair, 52, 39));
        }
        for (String token : new String[]{"null", "true", "[]", "{}", "1234", quote(HASH.substring(1)),
                quote(HASH + "a"), quote(HASH.replace('a', 'A')), quote(HASH.replace('a', 'g')), quote(HASH + " ")}) {
            reject("pair " + token, v2(seed, token, 52, 39));
        }
        reject("insufficient focal cells", v2(seed, pair, 52, 38));
        reject("focal cells exceed cell count", v2(seed, pair, 52, 53));
        reject("extra survey cell", v2(seed, pair, 53, 40));
        reject("missing survey cell", v2(seed, pair, 51, 39));
        reject("string survey count", valid.replace("\"cells\":52", "\"cells\":\"52\""));
        reject("fractional survey count", valid.replace("\"cells\":52", "\"cells\":52.0"));
        reject("missing survey field", valid.replace(",\"focal_cells\":52", ""));
        reject("duplicate survey field", valid.replace("\"cells\":52", "\"cells\":52,\"cells\":52"));
        reject("extra survey field", valid.replace("\"cells\":52", "\"cells\":52,\"extra\":1"));
        reject("duplicate seed", valid.substring(0, valid.length() - 1) + ",\"world_seed\":" + seed + "}");
        reject("duplicate pair", valid.substring(0, valid.length() - 1) + ",\"terrain_pair_sha256\":" + pair + "}");
        reject("extra plan field", valid.substring(0, valid.length() - 1) + ",\"extra\":1}");
        reject("trailing object", valid + "{}");
        reject("wrong schema", valid.replace("bee-plan/v2", "bee-plan/v3"));

        // This exercises the real Window constructor: fail before mod identity lookup/event registration.
        noWitnessForMissingBinding(scratch, "no-seed", base("v2", 52, 39) + ",\"terrain_pair_sha256\":" + pair + "}");
        noWitnessForMissingBinding(scratch, "no-pair", base("v2", 52, 39) + ",\"world_seed\":" + seed + "}");
        noWitnessForMissingBinding(scratch, "no-bindings", base("v2", 52, 39) + "}");
        System.out.println("PASS: signed-long plans, exact v2 fields/survey, v1 retention, stale/wrong start bindings, missing bindings produce no witness");
    }

    private static String base(String version, int cells, int focal) {
        return "{\"schema\":\"rb-forge-open-world-loose-bee-plan/" + version + "\",\"run_id\":" + quote(RUN)
                + ",\"world\":" + quote(WORLD) + ",\"anchor\":[-104,64,24],\"port_sha256\":" + quote(HASH)
                + ",\"probe_sha256\":" + quote(HASH) + ",\"survey\":{\"cells\":" + cells + ",\"focal_cells\":" + focal + "}";
    }

    private static String v2(String seed, String pair, int cells, int focal) {
        return base("v2", cells, focal) + ",\"world_seed\":" + seed + ",\"terrain_pair_sha256\":" + pair + "}";
    }

    private static String quote(String value) { return "\"" + value + "\""; }

    private static byte[] bytes(String raw) { return raw.getBytes(StandardCharsets.UTF_8); }

    private static ForgeObserverPlan read(String raw) throws IOException { return ForgeObserverPlan.read(bytes(raw)); }

    private static void reject(String name, String raw) throws Exception {
        try {
            read(raw);
        } catch (IOException | IllegalStateException | IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Accepted " + name);
    }

    private static void noWitnessForMissingBinding(Path scratch, String name, String raw) throws IOException {
        Path input = scratch.resolve(name + ".json"), output = scratch.resolve(name + ".witness.json");
        Files.write(input, bytes(raw), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try {
            new LooseBeeRecorder.Window(input.toString(), output.toString());
            throw new AssertionError("Window accepted " + name);
        } catch (IllegalStateException expected) {
            check("Wrong fields for plan schema".equals(expected.getMessage()), "Wrong setup failure: " + expected);
        }
        check(Files.notExists(output, LinkOption.NOFOLLOW_LINKS), "Unbound plan created a witness: " + name);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
