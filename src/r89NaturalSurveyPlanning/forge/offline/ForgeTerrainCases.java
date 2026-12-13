package com.teamresourceful.resourcefulbees.smoke.r89forge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.*;

/** Isolated procedural fixtures, run without any Minecraft or FFD classes on the classpath. */
public final class ForgeTerrainCases {
    private static final String FOREST = "minecraft:forest";
    private static final Point A = new Point(-64, 64), B = new Point(-32, 64);
    private static final ChunkGate.Read A_READ = new ChunkGate.Read(A, false), B_READ = new ChunkGate.Read(B, false);
    private static int failuresChecked;

    private static final class Chunk {
        final int x, z;
        boolean populated;
        Chunk(int x, int z) { this.x = x; this.z = z; }
    }

    private static final class Fake implements TerrainLane.Source<Chunk> {
        final Map<Point, Chunk> loaded = new HashMap<>();
        final Set<Point> surfaces = new HashSet<>();
        final Set<Point> plains = new HashSet<>();
        final Map<Point, Feet> centers = new HashMap<>();
        boolean sealed, wrong, extra, populated, ticked, populateFirstOnRead;
        int calls, centerCalls;

        @Override public void checkPhase() { require(!ticked, "Fabricated tick/phase drift"); }
        @Override public int loadedCount() { return loaded.size(); }
        @Override public Chunk loaded(int x, int z) { return loaded.get(new Point(x, z)); }
        @Override public Chunk provide(int x, int z) {
            calls++;
            if (populateFirstOnRead) loaded.get(new Point(A_READ.cx(), A_READ.cz())).populated = true;
            Chunk c = new Chunk(wrong ? x + 1 : x, z);
            c.populated = populated;
            require(loaded.put(new Point(x, z), c) == null, "Synthetic fixture saw duplicate native load");
            if (extra) loaded.put(new Point(x + 1, z), new Chunk(x + 1, z));
            return c;
        }
        @Override public boolean isNativeAt(Chunk c, int x, int z) { return c.x == x && c.z == z; }
        @Override public boolean isPopulated(Chunk c) { return c.populated; }
        @Override public Column surface(Chunk chunk, Point pos) {
            require((pos.x >> 4) == chunk.x && (pos.z >> 4) == chunk.z && surfaces.add(pos), "Unauthorized surface sample");
            require(sealed || ((pos.x & 63) == 16 && (pos.z & 63) == 16), "Non-coarse sample before seal");
            return new Column(63 + ((pos.x + pos.z) >> 4 & 3), plains.contains(pos) ? PLAINS : FOREST);
        }
        @Override public Feet center(Chunk chunk, Point pos) {
            require(sealed && (pos.x >> 4) == chunk.x && (pos.z >> 4) == chunk.z, "Center read before seal or outside chunk");
            centerCalls++;
            return centers.getOrDefault(pos, new Feet(64, FOREST, true));
        }
    }

    public static void main(String[] args) throws Exception {
        byte[] frozen = Files.readAllBytes(Paths.get(args[0]));
        sanity(frozen);
        for (String lane : Arrays.asList("s01-forge", "s02-forge", "s03-forge", "s04-forge")) {
            Design spec = request(frozen, lane);
            for (String scenario : Arrays.asList("ties-exhausted", "coarse-target-39", "threshold-and-standing")) {
                run(spec, scenario);
            }
        }
        System.out.println("SYNTHETIC_NEGATIVE_CASES\t" + failuresChecked);
    }

    private static void run(Design spec, String scenario) throws IOException {
        Fake source = new Fake();
        Point target = spec.tiles.get(23).get(8);
        if (scenario.equals("coarse-target-39")) {
            source.centers.put(target, new Feet(64, PLAINS, true));
            int remaining = 26;
            for (Point off : spec.offsets) {
                Point pt = new Point(target.x + off.x, target.z + off.z);
                if ((pt.x & 63) == 16 && (pt.z & 63) == 16) source.plains.add(pt);
                else if (remaining > 0) {
                    source.plains.add(pt);
                    remaining--;
                }
            }
            require(source.plains.size() == 39, "Fixture not exactly at threshold");
        }
        byte[][] sealed = new byte[2][];
        Capture out = collect(spec, source, (screen, shortlist) -> {
            require(!source.sealed && source.calls == SCREEN_READS && source.surfaces.size() == SCREEN_READS
                    && source.centerCalls == 0, "Seal did not land between phases");
            sealed[0] = screen.clone();
            sealed[1] = shortlist.clone();
            source.sealed = true;
            JsonArray entries = new JsonParser().parse(new String(shortlist, StandardCharsets.US_ASCII))
                    .getAsJsonObject().getAsJsonArray("finalists");
            if (scenario.equals("coarse-target-39")) {
                require(point(entries.get(0).getAsJsonObject().getAsJsonArray("center_xz")).equals(target),
                        "Synthetic coarse target not first");
            } else if (scenario.equals("threshold-and-standing")) {
                // Find three distinct tiles so the scripted 38/39 column assignments can coexist.
                // Stop at the third such tile, leaving any intervening non-target centers non-Plains.
                int selected = 0;
                Set<Integer> tiles = new HashSet<>();
                for (JsonElement item : entries) {
                    JsonObject row = item.getAsJsonObject();
                    if (!tiles.add(row.get("tile_index").getAsInt())) continue;
                    Point center = point(row.getAsJsonArray("center_xz"));
                    source.centers.put(center, new Feet(64, PLAINS, selected != 1));
                    int misses = selected == 0 ? 38 : 39;
                    for (JsonElement cell : row.getAsJsonArray("surface_xz")) {
                        Point p = point(cell.getAsJsonArray());
                        if (!source.surfaces.contains(p) && misses > 0) {
                            source.plains.add(p);
                            misses--;
                        }
                    }
                    require(misses == 0, "Synthetic exact support mismatch");
                    if (++selected == 3) break;
                }
                require(selected == 3, "Missing third synthetic tile");
            }
            // A callback cannot invalidate the module's bytes by mutating its copies.
            screen[0] = '!';
            shortlist[0] = '!';
        });
        require(source.calls == source.surfaces.size() + source.centerCalls && source.calls <= MAX_READS,
                "Synthetic trace/physical reads diverged");
        System.out.println("SYNTHETIC\t" + spec.lane + "\t" + scenario + "\t" + b64(sealed[0]) + "\t" + b64(sealed[1])
                + "\t" + b64(out.exact) + "\t" + b64(out.trace));
    }

    private static Point point(JsonArray row) { return new Point(row.get(0).getAsInt(), row.get(1).getAsInt()); }
    private static String b64(byte[] raw) { return Base64.getEncoder().encodeToString(raw); }

    private interface Check { void call() throws Exception; }

    private static void rejects(Check invoke, String message) throws Exception {
        try { invoke.call(); }
        catch (IllegalStateException | IOException missing) {
            require(missing.getMessage().contains(message), "Wrong offline exception: " + missing.getMessage());
            failuresChecked++;
            return;
        }
        throw new AssertionError("Unexpected synthetic acceptance: " + message);
    }

    private static void sanity(byte[] frozen) throws Exception {
        rejects(() -> request(Arrays.copyOf(frozen, frozen.length + 1), "s01-forge"), "frozen");
        byte[] altered = frozen.clone();
        altered[0] ^= 1;
        rejects(() -> request(altered, "s01-forge"), "frozen");
        rejects(() -> request(frozen, "s01-reference"), "Unknown");
        Design spec = request(frozen, "s01-forge");
        Fake sealFailure = new Fake();
        rejects(() -> collect(spec, sealFailure, (screen, shortlist) -> { throw new IOException("seal failed"); }), "seal failed");
        require(sealFailure.calls == SCREEN_READS && sealFailure.centerCalls == 0, "Exact read leaked after failed seal");
        Fake tickAfterSeal = new Fake();
        rejects(() -> collect(spec, tickAfterSeal, (screen, shortlist) -> { tickAfterSeal.ticked = true; }), "phase drift");
        require(tickAfterSeal.calls == SCREEN_READS && tickAfterSeal.centerCalls == 0, "Exact read leaked after tick");

        require(surfaceY(64, y -> y > 63) == 63, "Native scan failed to cross section boundary");
        require(surfaceY(240, y -> false) == 255, "Expected legal topmost surface");
        rejects(() -> surfaceY(63, y -> false), "top-filled");
        rejects(() -> surfaceY(0, y -> true), "No trustworthy");
        rejects(() -> new Feet(255, PLAINS, true), "feet and head");
        rejects(() -> new Column(64, "unknown"), "Untrustworthy");

        Fake warm = new Fake();
        warm.provide(-4, 4);
        rejects(() -> new ChunkGate<>(warm), "outside the exact prefix");
        Fake ordered = new Fake();
        ChunkGate<Chunk> gate = new ChunkGate<>(ordered);
        rejects(() -> gate.admit(Collections.singletonList(new ChunkGate.Read(new Point(-48, 64), false))), "Non-checkerboard");
        rejects(() -> gate.admit(Arrays.asList(A_READ, new ChunkGate.Read(new Point(-63, 64), false))), "aliased");
        rejects(() -> gate.admit(Arrays.asList(A_READ, new ChunkGate.Read(A, true))), "aliased");
        gate.admit(Arrays.asList(A_READ, B_READ));
        rejects(() -> gate.read(new ChunkGate.Read(A, true)), "role out of order");
        rejects(() -> gate.read(B_READ), "role out of order");
        rejects(() -> gate.admit(Collections.singletonList(A_READ)), "Incomplete");
        require(ordered.calls == 0, "Unauthorized reads reached provider");
        gate.read(A_READ);
        gate.read(B_READ);
        rejects(() -> gate.read(A_READ), "No further");
        rejects(() -> gate.admit(Collections.singletonList(A_READ)), "repeated");
        ordered.loaded.put(new Point(A_READ.cx(), A_READ.cz()), new Chunk(A_READ.cx(), A_READ.cz()));
        rejects(gate::confirm, "replaced");

        Fake replacedBetweenReads = new Fake();
        ChunkGate<Chunk> before = new ChunkGate<>(replacedBetweenReads);
        before.admit(Arrays.asList(A_READ, B_READ));
        before.read(A_READ);
        replacedBetweenReads.loaded.put(new Point(A_READ.cx(), A_READ.cz()), new Chunk(A_READ.cx(), A_READ.cz()));
        rejects(() -> before.read(B_READ), "replaced");
        require(replacedBetweenReads.calls == 1, "Second read reached a changed prefix");

        Fake populatedDuringRead = new Fake();
        ChunkGate<Chunk> after = new ChunkGate<>(populatedDuringRead);
        after.admit(Arrays.asList(A_READ, B_READ));
        after.read(A_READ);
        populatedDuringRead.populateFirstOnRead = true;
        rejects(() -> after.read(B_READ), "populated");
        require(populatedDuringRead.calls == 2, "Did not exercise previous chunk population during provide");

        for (String failure : Arrays.asList("wrong", "extra", "populated", "late-populated")) {
            Fake nativeAccess = new Fake();
            ChunkGate<Chunk> isolated = new ChunkGate<>(nativeAccess);
            isolated.admit(Collections.singletonList(A_READ));
            nativeAccess.wrong = failure.equals("wrong");
            nativeAccess.extra = failure.equals("extra");
            nativeAccess.populated = failure.equals("populated");
            switch (failure) {
                case "wrong": rejects(() -> isolated.read(A_READ), "identity"); break;
                case "extra": rejects(() -> isolated.read(A_READ), "outside the exact prefix"); break;
                case "populated": rejects(() -> isolated.read(A_READ), "populated"); break;
                default:
                    isolated.read(A_READ).populated = true;
                    rejects(isolated::confirm, "populated");
            }
        }
    }
}
