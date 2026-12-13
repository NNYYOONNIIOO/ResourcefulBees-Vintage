package com.teamresourceful.resourcefulbees.smoke.r89forge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** Transaction and lifecycle fixtures only; no Forge, Minecraft, FFD or launcher classpath. */
public final class LaneEntryCases {
    private static final String RUN = "00000000-0000-4000-8000-000000000089";
    private static final int PID = 44089;
    private static final String[] CASES = {"anchor", "exhaustion", "sources", "no-seal", "seal-io", "teardown", "mutated-request", "lost-complete"};
    private static int rejections;

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        for (String name : CASES) transaction(name, root.resolve(name), root);
        Path dirty = root.resolve("dirty");
        byte[] original = bytes("preexisting output");
        Files.write(dirty.resolve(LaneRun.CHILD), original);
        LaneRequest request = request(dirty);
        reject(() -> new LaneRun(dirty, request, PID), "Expected absent");
        require(java.util.Arrays.equals(original, Files.readAllBytes(dirty.resolve(LaneRun.CHILD))), "Moved or replaced preexisting receipt");
        Path stale = root.resolve("stale");
        Files.write(stale.resolve("world"), original); // a file, not a game save
        reject(() -> new LaneRun(stale, request(stale), PID), "Expected absent");
        malformed(dirty);
        lifecycle();
        System.out.println("SYNTHETIC_ENTRY " + CASES.length + " " + rejections);
    }

    private static LaneRequest request(Path home) throws IOException {
        byte[] raw = Files.readAllBytes(home.resolve(LaneRequest.REQUEST));
        String property = LaneRequest.PROPERTY;
        System.setProperty(property + "requestSha", TerrainLane.sha(raw));
        System.setProperty(property + "run", RUN);
        try {
            return LaneRequest.load(home);
        } finally {
            System.clearProperty(property + "requestSha");
            System.clearProperty(property + "run");
        }
    }

    private static void transaction(String name, Path home, Path root) throws Exception {
        boolean complete = name.equals("anchor") || name.equals("exhaustion");
        String template = name.equals("exhaustion") ? "exhausted-input" : "anchor-input";
        Path input = root.resolve(template);
        byte[] screen = Files.readAllBytes(input.resolve(LaneRun.SCREEN));
        byte[] shortlist = Files.readAllBytes(input.resolve(LaneRun.SHORTLIST));
        byte[] exact = Files.readAllBytes(input.resolve(LaneRun.EXACT));
        byte[] prefix = Files.readAllBytes(input.resolve(LaneRun.PREFIX));
        int loaded = json(prefix).get("after_loaded_chunks").getAsInt();
        LaneRun lane = new LaneRun(home, request(home), PID);
        List<Throwable> errors = new ArrayList<>();
        List<String> markers = new ArrayList<>();
        int exit = lane.execute(run -> {
            run.phase = LaneRun.Phase.MOD_SOURCES;
            if (name.equals("sources")) throw new IllegalStateException("mock wrong sources");
            json(Files.readAllBytes(input.resolve("sources.json"))).entrySet()
                    .forEach(entry -> run.source(entry.getKey(), entry.getValue().getAsString()));
            run.phase = LaneRun.Phase.BEFORE_READ;
            run.begin(boundary(0));
            if (name.equals("no-seal")) run.captured(exact, prefix, boundary(loaded));
            if (name.equals("seal-io")) Files.write(home.resolve(LaneRun.SHORTLIST), bytes("foreign file"));
            run.seal(screen, shortlist, boundary(TerrainLane.SCREEN_READS));
            run.captured(exact, prefix, boundary(loaded));
            if (name.equals("teardown")) throw new IOException("mock unload failed");
            if (name.equals("mutated-request")) Files.write(home.resolve(LaneRequest.REQUEST), bytes("changed"));
        }, line -> {
            if (name.equals("lost-complete") && line.startsWith("RB_R89_FORGE COMPLETE ")) throw new IOException("mock stdout failure");
            markers.add(line);
        }, errors::add);
        require(exit == (complete ? 0 : 1) && errors.size() == (complete ? 0 : 1), "Wrong synthetic child exit: " + name);
        Files.write(home.resolve("synthetic.log"), bytes(String.join("\n", markers) + "\n"));
        if (!complete) require(!markers.get(markers.size() - 1).startsWith("RB_R89_FORGE COMPLETE "), "Rejected lane completed");
        reject(() -> lane.execute(run -> { throw new AssertionError("repeat native work"); }, markers::add, errors::add), "single-use");
    }

    private static void malformed(Path home) throws Exception {
        byte[] raw = Files.readAllBytes(home.resolve(LaneRequest.REQUEST));
        byte[] design = Files.readAllBytes(home.resolve(LaneRequest.DESIGN));
        reject(() -> LaneRequest.parse(raw, TerrainLane.DESIGN_SHA, RUN, design), "Request digest");
        reject(() -> LaneRequest.parse(raw, TerrainLane.sha(raw), "../bad", design), "Noncanonical run ID");
        byte[] duplicate = bytes("{\"lane\":\"s01-forge\"," + new String(raw, StandardCharsets.US_ASCII).substring(1));
        reject(() -> LaneRequest.parse(duplicate, TerrainLane.sha(duplicate), RUN, design), "canonical raw JSON");
        JsonObject bad = json(raw);
        bad.addProperty("extra", "no");
        reject(() -> parse(bad, design), "request fields");
        bad.remove("extra");
        bad.addProperty("lane", "s01-reference");
        reject(() -> parse(bad, design), "Unknown R89 Forge lane");
        bad.addProperty("lane", "s01-forge");
        bad.addProperty("world_seed", "1");
        reject(() -> parse(bad, design), "Wrong frozen lane seed");
        bad.addProperty("run_id", "10000000-0000-4000-8000-000000000089");
        reject(() -> parse(bad, design), "Wrong request schema, design or run");
    }

    private static void lifecycle() throws Exception {
        int[] stage = {0};
        try (LaneLifecycle ignored = new LaneLifecycle(() -> false, () -> false, () -> stage[0]++, () -> stage[0]++)) {
            require(stage[0] == 0, "Unexpected early cleanup");
        }
        require(stage[0] == 0, "Aborted startup dispatched illegal stop events");
        try (LaneLifecycle ok = new LaneLifecycle(() -> stage[0] == 0, () -> stage[0] == 1,
                () -> stage[0]++, () -> stage[0]++)) {
            ok.fullyStarted();
        }
        require(stage[0] == 2, "Missing ordered FML stop events");
        LaneLifecycle impossible = new LaneLifecycle(() -> false, () -> false, () -> {}, () -> {});
        reject(impossible::fullyStarted, "SERVER_STARTED");
        LaneLifecycle noTransition = new LaneLifecycle(() -> true, () -> false, () -> {}, () -> stage[0]++);
        noTransition.fullyStarted();
        reject(noTransition::close, "SERVER_STOPPING");
        require(stage[0] == 2, "Failed transition dispatched serverStopped");
        IOException original = new IOException("body");
        try (LaneLifecycle throwsStopping = new LaneLifecycle(() -> true, () -> false,
                () -> { throw new IOException("stop"); }, () -> stage[0]++)) {
            throwsStopping.fullyStarted();
            throw original;
        } catch (IOException actual) {
            require(actual == original && actual.getSuppressed().length == 1 && stage[0] == 2,
                    "Teardown masked primary exception or forced serverStopped");
        }
    }

    private static LaneRun.Boundary boundary(int chunks) { return new LaneRun.Boundary(0, 0, 0, 0, 0, chunks); }
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.US_ASCII); }
    private static JsonObject json(byte[] value) { return new JsonParser().parse(new String(value, StandardCharsets.US_ASCII)).getAsJsonObject(); }
    private static void parse(JsonObject json, byte[] design) {
        byte[] raw = TerrainLane.encode(json);
        LaneRequest.parse(raw, TerrainLane.sha(raw), RUN, design);
    }

    @FunctionalInterface private interface Check { void run() throws Exception; }
    private static void reject(Check check, String message) throws Exception {
        try { check.run(); }
        catch (IllegalStateException | IOException failure) {
            require(failure.getMessage().contains(message), "Wrong synthetic rejection: " + failure);
            rejections++;
            return;
        }
        throw new AssertionError("Expected rejection: " + message);
    }
}
