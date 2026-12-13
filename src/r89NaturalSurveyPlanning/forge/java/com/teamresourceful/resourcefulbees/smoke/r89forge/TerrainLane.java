package com.teamresourceful.resourcefulbees.smoke.r89forge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/** Frozen, terrain-only lane logic, separated from Minecraft so it can be cold-replayed offline. */
final class TerrainLane {
    static final String DESIGN_SHA = "2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1";
    static final String PLAINS = "minecraft:plains";
    static final int HEIGHT = 256, MAX_READS = 1272, SCREEN_READS = 792;
    private static final int CELLS = 52, MIN_PLAINS = 39, FINALISTS = 12, COARSE_CELLS = 13, PER_TILE = 2;
    private static final String NS = "rb-r89-natural-survey/";
    private static final Pattern BIOME = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");

    interface Source<C> extends ChunkGate.Access<C> {
        Column surface(C chunk, Point position);
        Feet center(C chunk, Point position);
    }

    interface Seal {
        void write(byte[] screen, byte[] shortlist) throws IOException;
    }

    static final class Design {
        final String lane, seedText;
        final long seed;
        final int index;
        final List<Point> screen, offsets;
        final List<List<Point>> tiles;

        private Design(String lane, String seedText, int index, List<Point> screen,
                       List<Point> offsets, List<List<Point>> tiles) {
            this.lane = lane;
            this.seedText = seedText;
            this.seed = Long.parseLong(seedText);
            this.index = index;
            this.screen = screen;
            this.offsets = offsets;
            this.tiles = tiles;
        }
    }

    static Design request(byte[] raw, String lane) {
        require(raw != null && raw.length == 57295 && DESIGN_SHA.equals(sha(raw)), "Not the frozen R89 design bytes");
        require(lane != null && lane.matches("s0[1-4]-forge"), "Unknown R89 Forge lane");
        // Only parse after checking the exact raw pin. No user-supplied geometry, seed, or world selectors.
        JsonObject plan = new JsonParser().parse(new String(raw, StandardCharsets.US_ASCII)).getAsJsonObject();
        JsonObject wanted = null;
        for (JsonElement item : plan.getAsJsonArray("lanes_in_order")) {
            JsonObject row = item.getAsJsonObject();
            if (lane.equals(row.get("lane").getAsString())) wanted = row;
        }
        require(wanted != null && "forge".equals(wanted.get("side").getAsString()), "Not a frozen Forge lane");
        int index = wanted.get("seed_index").getAsInt();
        String seed = wanted.get("world_seed").getAsString();
        JsonObject cohort = plan.getAsJsonArray("cohorts").get(index - 1).getAsJsonObject();
        require(seed.equals(cohort.get("world_seed").getAsString()) && seed.equals(Long.toString(Long.parseLong(seed))),
                "Mismatched frozen signed seed");
        List<Point> screen = points(cohort.getAsJsonArray("screen_xz"));
        List<Point> offsets = points(plan.getAsJsonObject("confirmation").getAsJsonArray("surface_offsets_xz"));
        List<List<Point>> tiles = new ArrayList<>();
        for (JsonElement tile : cohort.getAsJsonArray("tiles")) {
            tiles.add(points(tile.getAsJsonObject().getAsJsonArray("proposals_xz")));
        }
        require(screen.size() == SCREEN_READS && offsets.size() == CELLS && tiles.size() == 24,
                "Unexpected frozen geometry");
        return new Design(lane, seed, index, screen, offsets, tiles);
    }

    static final class Capture {
        final byte[] exact, trace;

        Capture(byte[] exact, byte[] trace) {
            this.exact = exact;
            this.trace = trace;
        }
    }

    static <C> Capture collect(Design lane, Source<C> source, Seal seal) throws IOException {
        require(seal != null, "A synchronous screen/shortlist seal is required");
        ChunkGate<C> gate = new ChunkGate<>(source);
        Map<Point, Column> cache = new HashMap<>();
        List<ChunkGate.Read> screenReads = new ArrayList<>();
        for (Point position : lane.screen) screenReads.add(new ChunkGate.Read(position, false));
        gate.admit(screenReads);
        JsonArray columns = new JsonArray();
        for (ChunkGate.Read read : screenReads) {
            Column value = readSurface(gate, source, read, cache);
            columns.add(value.json(read.pos));
        }
        gate.confirm();
        JsonObject screen = identity(lane, "screen-projection");
        screen.add("columns", columns);
        byte[] screenRaw = encode(screen);
        List<Finalist> finals = rank(lane, cache);
        byte[] shortlistRaw = shortlist(lane, screenRaw, finals);
        // Synchronous: no exact coordinate is admitted unless the host seal returns.
        seal.write(screenRaw.clone(), shortlistRaw.clone());
        byte[] exactRaw = confirm(lane, source, gate, cache, finals, shortlistRaw);
        return new Capture(exactRaw, readTrace(lane, gate.confirmedReads(), screenRaw, shortlistRaw, exactRaw));
    }

    private static List<Finalist> rank(Design lane, Map<Point, Column> cache) {
        List<Ranked> ranks = new ArrayList<>();
        for (int i = 0; i < lane.tiles.size(); i++) {
            for (Point point : lane.tiles.get(i)) {
                List<Point> cells = new ArrayList<>();
                int coarse = 0, plains = 0;
                for (Point offset : lane.offsets) {
                    Point pos = new Point(point.x + offset.x, point.z + offset.z);
                    cells.add(pos);
                    if ((pos.x & 63) != 16 || (pos.z & 63) != 16) continue;
                    Column prior = cache.get(pos);
                    require(prior != null, "Missing native coarse reading");
                    coarse++;
                    if (PLAINS.equals(prior.biome)) plains++;
                }
                require(coarse == COARSE_CELLS, "Wrong coarse footprint");
                ranks.add(new Ranked(lane, i + 1, point, cells, plains));
            }
        }
        ranks.sort(Comparator.comparingInt((Ranked r) -> -r.score).thenComparing(r -> r.tie)
                .thenComparingInt(r -> r.center.z).thenComparingInt(r -> r.center.x));
        int[] counts = new int[lane.tiles.size() + 1];
        Set<Point> seen = new HashSet<>(cache.keySet());
        List<Finalist> result = new ArrayList<>();
        for (Ranked ranking : ranks) {
            if (counts[ranking.tile] == PER_TILE) continue;
            counts[ranking.tile]++;
            List<Point> fresh = new ArrayList<>();
            for (Point pos : ranking.cells) if (seen.add(pos)) fresh.add(pos);
            result.add(new Finalist(ranking, fresh));
            if (result.size() == FINALISTS) break;
        }
        require(result.size() == FINALISTS && seen.size() + result.size() <= MAX_READS, "Shortlist exceeded budget");
        return result;
    }

    private static byte[] shortlist(Design lane, byte[] screen, List<Finalist> ordered) {
        JsonObject out = identity(lane, "shortlist");
        out.addProperty("screen_sha256", sha(screen));
        out.addProperty("observation", "NOT_OBSERVED_NO_LAUNCH_PLAN");
        JsonArray entries = new JsonArray();
        int reads = SCREEN_READS;
        for (Finalist row : ordered) {
            Ranked ranked = row.ranked;
            JsonObject entry = new JsonObject();
            entry.add("center_xz", ranked.center.xz());
            entry.addProperty("tile_index", ranked.tile);
            entry.addProperty("coarse_plains", ranked.score);
            entry.add("surface_xz", xzs(ranked.cells));
            entry.add("new_surface_xz", xzs(row.fresh));
            entries.add(entry);
            reads += 1 + row.fresh.size();
        }
        out.addProperty("max_native_reads_if_shortlist_completed", reads);
        out.add("finalists", entries);
        return encode(out);
    }

    private static <C> byte[] confirm(Design lane, Source<C> source, ChunkGate<C> gate, Map<Point, Column> cache,
                                      List<Finalist> ordered, byte[] shortlist) {
        JsonArray candidates = new JsonArray();
        for (Finalist row : ordered) {
            Point center = row.ranked.center;
            ChunkGate.Read atFeet = new ChunkGate.Read(center, true);
            List<ChunkGate.Read> reads = new ArrayList<>();
            reads.add(atFeet);
            for (Point pt : row.fresh) reads.add(new ChunkGate.Read(pt, false));
            gate.admit(reads);
            Feet feet = source.center(gate.read(atFeet), center);
            for (int i = 1; i < reads.size(); i++) readSurface(gate, source, reads.get(i), cache);
            gate.confirm();
            JsonArray cells = new JsonArray();
            int plains = 0;
            for (Point pt : row.ranked.cells) {
                Column sample = cache.get(pt);
                require(sample != null, "Exact logical column was not measured in this lane");
                cells.add(sample.json(pt));
                if (PLAINS.equals(sample.biome)) plains++;
            }
            JsonObject candidate = new JsonObject();
            candidate.add("feet", center.xyz(feet.y));
            candidate.addProperty("biome", feet.biome);
            candidate.addProperty("standing", feet.dryClear ? "dry_clear" : "unsafe");
            candidate.add("cells", cells);
            candidates.add(candidate);
            // Always validate the full 52-column row, even when the center cannot qualify.
            if (feet.dryClear && PLAINS.equals(feet.biome) && plains >= MIN_PLAINS) break;
        }
        JsonObject exact = identity(lane, "exact-projection");
        exact.addProperty("shortlist_sha256", sha(shortlist));
        exact.add("candidates", candidates);
        return encode(exact);
    }

    private static <C> Column readSurface(ChunkGate<C> gate, Source<C> source, ChunkGate.Read read,
                                          Map<Point, Column> cache) {
        require(!read.center && !cache.containsKey(read.pos), "Unexpected duplicate native surface read");
        Column value = source.surface(gate.read(read), read.pos);
        require(value != null, "Missing surface data");
        cache.put(read.pos, value);
        return value;
    }

    private static byte[] readTrace(Design lane, List<ChunkGate.Read> reads, byte[] screen, byte[] shortlist, byte[] exact) {
        JsonObject out = identity(lane, "forge-read-prefix");
        out.addProperty("screen_sha256", sha(screen));
        out.addProperty("shortlist_sha256", sha(shortlist));
        out.addProperty("exact_sha256", sha(exact));
        out.addProperty("before_loaded_chunks", 0);
        out.addProperty("after_loaded_chunks", reads.size());
        JsonArray entries = new JsonArray();
        for (ChunkGate.Read read : reads) {
            JsonObject row = new JsonObject();
            row.addProperty("role", read.center ? "center" : "surface");
            row.add("xz", read.pos.xz());
            row.add("chunk", new Point(read.cx(), read.cz()).xz());
            entries.add(row);
        }
        out.add("reads", entries);
        return encode(out);
    }

    static int surfaceY(int topSectionBase, IntPredicate airAt) {
        // Extracted from R85 ScoutEvidence: do not use a client or generator heightmap substitute.
        require(topSectionBase >= 0 && topSectionBase <= HEIGHT - 16 && (topSectionBase & 15) == 0,
                "Invalid native top-filled section");
        for (int y = topSectionBase + 15; y >= 0; y--) if (!airAt.test(y)) return y;
        throw new IllegalStateException("No trustworthy native surface in column");
    }

    static class Column {
        final int y;
        final String biome;

        Column(int y, String biome) {
            require(y >= 0 && y < HEIGHT && biome != null && biome.length() <= 128 && BIOME.matcher(biome).matches(),
                    "Untrustworthy native height or biome");
            this.y = y;
            this.biome = biome;
        }

        JsonObject json(Point pos) {
            JsonObject row = new JsonObject();
            row.add("pos", pos.xyz(y));
            row.addProperty("biome", biome);
            return row;
        }
    }

    static final class Feet extends Column {
        final boolean dryClear;

        Feet(int y, String biome, boolean dryClear) {
            super(y, biome);
            require(y > 0 && y + 1 < HEIGHT, "Cannot read native feet and head");
            this.dryClear = dryClear;
        }
    }

    static final class Point {
        final int x, z;
        Point(int x, int z) { this.x = x; this.z = z; }
        @Override public int hashCode() { return 31 * x + z; }
        @Override public boolean equals(Object other) {
            return other instanceof Point && x == ((Point) other).x && z == ((Point) other).z;
        }
        JsonArray xz() {
            JsonArray a = new JsonArray();
            a.add(x);
            a.add(z);
            return a;
        }
        JsonArray xyz(int y) {
            JsonArray a = new JsonArray();
            a.add(x);
            a.add(y);
            a.add(z);
            return a;
        }
    }

    private static final class Ranked {
        final int tile, score;
        final Point center;
        final List<Point> cells;
        final String tie;
        Ranked(Design lane, int tile, Point center, List<Point> cells, int score) {
            this.tile = tile;
            this.center = center;
            this.cells = cells;
            this.score = score;
            this.tie = sha((NS + "v1/rank/" + lane.index + "/" + center.x + "/" + center.z)
                    .getBytes(StandardCharsets.US_ASCII));
        }
    }

    private static final class Finalist {
        final Ranked ranked;
        final List<Point> fresh;
        Finalist(Ranked ranked, List<Point> fresh) { this.ranked = ranked; this.fresh = fresh; }
    }

    private static List<Point> points(JsonArray array) {
        List<Point> out = new ArrayList<>();
        for (JsonElement pair : array) {
            JsonArray a = pair.getAsJsonArray();
            out.add(new Point(a.get(0).getAsInt(), a.get(1).getAsInt()));
        }
        return out;
    }

    private static JsonArray xzs(List<Point> points) {
        JsonArray out = new JsonArray();
        for (Point point : points) out.add(point.xz());
        return out;
    }

    private static JsonObject identity(Design lane, String part) {
        JsonObject o = new JsonObject();
        o.addProperty("schema", NS + part + "/v1");
        o.addProperty("design_sha256", DESIGN_SHA);
        o.addProperty("lane", lane.lane);
        o.addProperty("world_seed", lane.seedText);
        o.addProperty("evidence", "unattested_terrain_projection");
        return o;
    }

    private static JsonElement sorted(JsonElement e) {
        if (e.isJsonObject()) {
            Map<String, JsonElement> keys = new TreeMap<>();
            for (Map.Entry<String, JsonElement> entry : e.getAsJsonObject().entrySet()) {
                keys.put(entry.getKey(), entry.getValue());
            }
            JsonObject sorted = new JsonObject();
            keys.forEach((k, v) -> sorted.add(k, sorted(v)));
            return sorted;
        }
        if (e.isJsonArray()) {
            JsonArray sorted = new JsonArray();
            for (JsonElement value : e.getAsJsonArray()) sorted.add(sorted(value));
            return sorted;
        }
        return e; // only ASCII resource IDs/digests/literals and decimal integers are emitted
    }

    static byte[] encode(JsonObject o) {
        return (sorted(o).toString() + "\n").getBytes(StandardCharsets.US_ASCII);
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    static String sha(byte[] raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
            char[] text = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                text[2 * i] = HEX[(digest[i] & 255) >>> 4];
                text[2 * i + 1] = HEX[digest[i] & 15];
            }
            return new String(text);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private TerrainLane() {}
}
