package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntPredicate;

/** Frozen v1 framing and encoding; the Source supplies measured terrain, never a fallback. */
final class BlindTerrain {
    static final long SEED = 1313166164L;
    static final String PROTOCOL = "f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6";
    static final String FORGE = "bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d";
    static final String FFD = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    static final int HEIGHT = 256;
    private static final String PLAINS = "minecraft:plains";
    private static final int[] GRID = {-112, -80, -48, -16, 16, 48, 80, 112};

    interface Source {
        Center center(int x, int z);
        Column surface(int x, int z);
    }

    static class Column {
        final int y;
        final String biome;

        Column(int y, String biome) {
            require(y >= 0 && y < HEIGHT, "Unrepresentable column Y: " + y);
            require(biome != null && biome.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"), "Missing/invalid column biome");
            this.y = y;
            this.biome = biome;
        }

        JsonObject json(int x, int z) {
            JsonObject result = new JsonObject();
            JsonArray pos = new JsonArray();
            pos.add(x);
            pos.add(y);
            pos.add(z);
            result.add("pos", pos);
            result.addProperty("biome", biome);
            return result;
        }
    }

    static final class Center extends Column {
        final boolean dryClear;

        Center(int y, String biome, boolean dryClear) {
            super(y, biome);
            require(y + 1 < HEIGHT, "Center feet/head outside the fixed height");
            this.dryClear = dryClear;
        }

        @Override JsonObject json(int x, int z) {
            JsonObject result = super.json(x, z);
            result.addProperty("standing", dryClear ? "dry_clear" : "unsafe");
            return result;
        }
    }

    static JsonObject collect(Source terrain, String rb, String forge, String ffd) {
        require(rb != null && rb.matches("[a-f0-9]{64}") && FORGE.equals(forge) && FFD.equals(ffd),
                "Invalid terrain artifact hashes");
        JsonObject root = new JsonObject();
        root.addProperty("schema", "rb-open-world-loose-bee-terrain/v1");
        root.addProperty("side", "forge");
        root.addProperty("source", "forge_native_surface_and_column_biome");
        root.addProperty("protocol_sha256", PROTOCOL);
        root.addProperty("world_seed", SEED);
        JsonObject files = new JsonObject();
        files.addProperty("rb", rb);
        files.addProperty("forge", forge);
        files.addProperty("ffd", ffd);
        root.add("artifacts", files);
        JsonArray candidates = new JsonArray();
        root.add("candidates", candidates);
        for (int[] candidate : lattice()) {
            int x = candidate[0], z = candidate[1];
            Center center = terrain.center(x, z);
            require(center != null, "Missing native center: " + x + "," + z);
            JsonObject row = new JsonObject();
            row.add("center", center.json(x, z));
            JsonArray cells = new JsonArray();
            int plains = 0;
            for (int dz : GRID) {
                for (int dx : GRID) {
                    if (dx * dx + dz * dz > 128 * 128) continue;
                    Column cell = terrain.surface(x + dx, z + dz);
                    require(cell != null, "Missing native cell: " + (x + dx) + "," + (z + dz));
                    cells.add(cell.json(x + dx, z + dz));
                    if (PLAINS.equals(cell.biome)) plains++;
                }
            }
            require(cells.size() == 52, "Broken v1 circular grid");
            row.add("cells", cells);
            candidates.add(row);
            if (center.dryClear && PLAINS.equals(center.biome) && plains >= 39) break;
        }
        return root;
    }

    private static List<int[]> lattice() {
        List<int[]> centers = new ArrayList<>(81);
        for (int z = -256; z <= 256; z += 64) {
            for (int x = -256; x <= 256; x += 64) centers.add(new int[] {x, z});
        }
        centers.sort(Comparator.<int[]>comparingInt(p -> p[0] * p[0] + p[1] * p[1])
                .thenComparingInt(p -> p[1]).thenComparingInt(p -> p[0]));
        return centers;
    }

    // Scan the actual column (not the light/precipitation heightmap, which can ignore non-air blocks).
    static int surfaceY(int sectionBase, IntPredicate isAir) {
        require(sectionBase >= 0 && sectionBase < HEIGHT && sectionBase % 16 == 0, "Invalid top section");
        for (int y = sectionBase + 15; y >= 0; y--) {
            if (!isAir.test(y)) return y;
        }
        throw new IllegalStateException("Native Normal column has no surface");
    }

    static void require(boolean condition, String error) {
        if (!condition) throw new IllegalStateException(error);
    }

    private BlindTerrain() {}
}
