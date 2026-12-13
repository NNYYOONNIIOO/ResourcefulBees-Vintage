package com.teamresourceful.resourcefulbees.smoke.r89forge;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Consumer;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** Child-only transaction. The host must independently check the originals, PID and actual exit. */
final class LaneRun {
    static final String BOOTSTRAP = "r89-forge-bootstrap.properties", CACHE = "r89-forge-usercache.json";
    static final String SIDECAR = "r89-forge-terrain-srg.jar";
    static final String SCREEN = "screen.json", SHORTLIST = "shortlist.json", EXACT = "exact.json", PREFIX = "read-prefix.json";
    static final String CHILD = "forge-child.json", MARKER = "RB_R89_FORGE";
    static final String COMPLETE = "TERRAIN_COMPLETE_NOT_OBSERVED", REJECTED = "REJECTED_NOT_OBSERVED";
    static final int PROJECTION_LIMIT = 256 * 1024, CHILD_LIMIT = 16 * 1024;
    private static final String[] SOURCES = {"forge", "vanilla", "launchwrapper", "sidecar", "port", "ffd"};

    enum Phase { INPUTS, BOOTSTRAP, MOD_SOURCES, ABOUT_TO_START, WORLD_INIT, STARTING, BEFORE_READ, SCREEN, SEAL, EXACT, TEARDOWN, PUBLISH }

    @FunctionalInterface interface Work { void collect(LaneRun lane) throws Exception; }
    @FunctionalInterface interface Marker { void write(String line) throws IOException; }

    static final class Boundary {
        final int ticks, serverPlayers, worldPlayers, chunks;
        final long time, totalTime;

        Boundary(int ticks, long time, long totalTime, int serverPlayers, int worldPlayers, int chunks) {
            require(ticks == 0 && time == 0 && totalTime == 0 && serverPlayers == 0 && worldPlayers == 0
                            && chunks >= 0 && chunks <= TerrainLane.MAX_READS, "Outside frozen pre-population phase");
            this.ticks = ticks;
            this.time = time;
            this.totalTime = totalTime;
            this.serverPlayers = serverPlayers;
            this.worldPlayers = worldPlayers;
            this.chunks = chunks;
        }

        JsonObject json() {
            JsonObject row = new JsonObject();
            row.addProperty("server_ticks", ticks);
            row.addProperty("world_time", time);
            row.addProperty("total_world_time", totalTime);
            row.addProperty("server_players", serverPlayers);
            row.addProperty("world_players", worldPlayers);
            row.addProperty("loaded_chunks", chunks);
            return row;
        }
    }

    final Path profile;
    final LaneRequest request;
    private final int pid;
    private final JsonObject sources = new JsonObject(), boundaries = new JsonObject(), files = new JsonObject();
    Phase phase = Phase.INPUTS;
    private boolean used;
    private Marker marker;
    private byte[] exact, prefix;

    LaneRun(Path profile, LaneRequest request, int pid) throws IOException {
        require(pid > 0, "Missing child PID");
        LaneFiles.ordinaryDirectory(profile);
        this.profile = profile;
        this.request = request;
        this.pid = pid;
        needFreshWorld();
        for (String name : Arrays.asList(BOOTSTRAP, CACHE, SCREEN, SHORTLIST, EXACT, PREFIX, CHILD)) {
            LaneFiles.needAbsent(profile.resolve(name));
        }
    }

    void needFreshWorld() {
        for (String name : Arrays.asList(request.save, "world", "saves", "level.dat", "server.properties", "eula.txt")) {
            LaneFiles.needAbsent(profile.resolve(name));
        }
    }

    void source(String name, String sha) {
        require(!sources.has(name) && Arrays.asList(SOURCES).contains(name), "Unexpected child source key");
        LaneRequest.checkSha(sha);
        sources.addProperty(name, sha);
    }

    int execute(Work work, Marker marker, Consumer<Throwable> report) {
        require(!used, "A lane transaction is single-use");
        used = true;
        this.marker = marker;
        try {
            work.collect(this); // the native work returns only after teardown
            require(phase == Phase.TEARDOWN && exact != null && prefix != null, "Incomplete terrain transaction");
            phase = Phase.PUBLISH;
            require(request.sha.equals(TerrainLane.sha(LaneFiles.readSmall(profile.resolve(LaneRequest.REQUEST), LaneRequest.REQUEST_LIMIT)))
                            && TerrainLane.DESIGN_SHA.equals(TerrainLane.sha(LaneFiles.readSmall(profile.resolve(LaneRequest.DESIGN), LaneRequest.DESIGN_LENGTH))),
                    "Staged request/design changed during collection");
            publish(EXACT, exact);
            publish(PREFIX, prefix);
            line("COMPLETE", writeReport(COMPLETE));
            return 0;
        } catch (Throwable failure) {
            String receipt = "-";
            try { receipt = writeReport(REJECTED); }
            catch (Throwable cannotWrite) { if (cannotWrite != failure) failure.addSuppressed(cannotWrite); }
            try { line("REJECT", phase.name() + " " + receipt); }
            catch (Throwable cannotMark) { if (cannotMark != failure) failure.addSuppressed(cannotMark); }
            report.accept(failure);
            return 1;
        }
    }

    void begin(Boundary at) throws IOException {
        require(phase == Phase.BEFORE_READ && at.chunks == 0 && sources.entrySet().size() == SOURCES.length,
                "Invalid native entry boundary or incomplete sources");
        boundaries.add("before", at.json());
        phase = Phase.SCREEN;
        line("BEGIN", TerrainLane.DESIGN_SHA);
    }

    void seal(byte[] screen, byte[] shortlist, Boundary at) throws IOException {
        require(phase == Phase.SCREEN && at.chunks == TerrainLane.SCREEN_READS, "Invalid screen boundary");
        phase = Phase.SEAL;
        publish(SCREEN, screen);
        publish(SHORTLIST, shortlist);
        boundaries.add("screen", at.json());
        line("SCREEN_SEALED", TerrainLane.sha(screen) + " " + TerrainLane.sha(shortlist));
        phase = Phase.EXACT;
    }

    void captured(byte[] exact, byte[] prefix, Boundary at) {
        require(phase == Phase.EXACT && at.chunks > TerrainLane.SCREEN_READS, "Invalid exact boundary");
        boundaries.add("after", at.json());
        this.exact = exact.clone();
        this.prefix = prefix.clone();
        phase = Phase.TEARDOWN;
    }

    private void publish(String name, byte[] raw) throws IOException {
        LaneFiles.writeNew(profile.resolve(name), raw, PROJECTION_LIMIT);
        JsonObject entry = new JsonObject();
        entry.addProperty("size", raw.length);
        entry.addProperty("sha256", TerrainLane.sha(raw));
        files.add(name, entry);
    }

    private String writeReport(String status) throws IOException {
        JsonObject report = new JsonObject();
        report.addProperty("schema", "rb-r89-natural-survey/forge-child/v1");
        report.addProperty("status", status);
        report.addProperty("observation", "NOT_OBSERVED_NO_LAUNCH_PLAN");
        report.addProperty("phase", phase.name());
        report.addProperty("pid", pid);
        report.addProperty("registration_sha256", request.registrationSha);
        report.addProperty("design_sha256", TerrainLane.DESIGN_SHA);
        report.addProperty("request_sha256", request.sha);
        report.addProperty("lane", request.design.lane);
        report.addProperty("run_id", request.run);
        report.addProperty("world_seed", request.design.seedText);
        report.addProperty("save_name", request.save);
        report.add("loaded_sha256", sources);
        report.add("boundaries", boundaries);
        report.add("files", files);
        byte[] raw = TerrainLane.encode(report);
        LaneFiles.writeNew(profile.resolve(CHILD), raw, CHILD_LIMIT);
        return TerrainLane.sha(raw);
    }

    private void line(String action, String payload) throws IOException {
        marker.write(MARKER + " " + action + " " + request.sha + " " + request.run + " " + request.design.lane + " " + pid + " " + payload);
    }
}
