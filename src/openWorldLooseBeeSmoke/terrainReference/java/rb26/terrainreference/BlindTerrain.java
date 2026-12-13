package rb26.terrainreference;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/** Frozen geometry and stop rule. The only input is native terrain at the requested coordinates. */
final class BlindTerrain {
    static final String SCHEMA = "rb-open-world-loose-bee-terrain/v1";
    static final String SOURCE = "reference_native_surface_and_zoomed_biome";
    static final String PROTOCOL = "f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6";
    static final long SEED = 1313166164L;
    static final int MIN_Y = -64, MAX_Y = 319;
    private static final String PLAINS = "minecraft:plains";
    private static final Pattern BIOME = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final int RADIUS = 128, COVERAGE = 39;
    private static final List<Xz> CANDIDATES = candidates();
    private static final List<Xz> OFFSETS = offsets();

    interface Surface {
        Center center(int x, int z);
        Column column(int x, int z);
    }

    record Center(int feetY, String biome, boolean dryClear) {}
    record Column(int y, String biome) {}
    private record Xz(int x, int z) { int radiusSquared() { return x * x + z * z; } }
    record CenterRow(int[] pos, String biome, String standing) {}
    record CellRow(int[] pos, String biome) {}
    record Candidate(CenterRow center, List<CellRow> cells) {}
    record Survey(List<Candidate> candidates, boolean anchorReady) {
        String status() { return anchorReady ? "ANCHOR_READY" : "UNAVAILABLE"; }
        Map<String, Object> terrain(Map<String, String> artifacts) {
            return Map.of("schema", SCHEMA, "side", "reference", "source", SOURCE, "world_seed", SEED,
                    "protocol_sha256", PROTOCOL, "artifacts", artifacts, "candidates", candidates);
        }
    }

    static Survey collect(Surface surface) {
        var rows = new ArrayList<Candidate>(CANDIDATES.size());
        for (Xz candidate : CANDIDATES) {
            int x = candidate.x(), z = candidate.z();
            Center center = surface.center(x, z);
            require(center != null && center.feetY() > MIN_Y && center.feetY() < MAX_Y
                    && validBiome(center.biome()), "Missing or invalid center at " + candidate);
            var cells = new ArrayList<CellRow>(OFFSETS.size());
            int plains = 0;
            for (Xz offset : OFFSETS) {
                int cx = x + offset.x(), cz = z + offset.z();
                Column column = surface.column(cx, cz);
                require(column != null && column.y() >= MIN_Y && column.y() <= MAX_Y
                        && validBiome(column.biome()), "Missing or invalid column at " + cx + "," + cz);
                cells.add(new CellRow(new int[]{cx, column.y(), cz}, column.biome()));
                if (PLAINS.equals(column.biome())) plains++;
            }
            rows.add(new Candidate(new CenterRow(new int[]{x, center.feetY(), z}, center.biome(),
                    center.dryClear() ? "dry_clear" : "unsafe"), List.copyOf(cells)));
            if (center.dryClear() && PLAINS.equals(center.biome()) && plains >= COVERAGE) {
                return new Survey(List.copyOf(rows), true);
            }
        }
        return new Survey(List.copyOf(rows), false);
    }

    static int surfaceY(IntPredicate isAir) {
        for (int y = MAX_Y; y >= MIN_Y; y--) {
            if (!isAir.test(y)) return y;
        }
        throw new IllegalStateException("Native column has no surface in build height");
    }

    private static List<Xz> candidates() {
        var positions = new ArrayList<Xz>(81);
        for (int z = -256; z <= 256; z += 64) {
            for (int x = -256; x <= 256; x += 64) positions.add(new Xz(x, z));
        }
        positions.sort(Comparator.comparingInt(Xz::radiusSquared).thenComparingInt(Xz::z).thenComparingInt(Xz::x));
        return List.copyOf(positions);
    }

    private static List<Xz> offsets() {
        var offsets = new ArrayList<Xz>(52);
        for (int dz = -112; dz <= 112; dz += 32) {
            for (int dx = -112; dx <= 112; dx += 32) {
                var offset = new Xz(dx, dz);
                if (offset.radiusSquared() <= RADIUS * RADIUS) offsets.add(offset);
            }
        }
        require(offsets.size() == 52 && CANDIDATES.size() == 81, "Blind grid differs from frozen protocol");
        return List.copyOf(offsets);
    }

    private static boolean validBiome(String value) { return value != null && BIOME.matcher(value).matches(); }

    static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException(detail);
    }
}
