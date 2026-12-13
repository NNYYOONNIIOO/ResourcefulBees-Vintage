package com.teamresourceful.resourcefulbees.smoke.openworldend;

/** Geometry and frame policy only; no world, chunks, targets or seed-dependent selection. */
final class EndFrame {
    static final int BIOME_Y = 64;
    static final int POINTS = 16;
    static final int MIN_HITS = 12;
    static final int MIN_CENTRAL_FRAME = 64;
    static final int VOID = -1;
    static final int MAX_BASE_Y = 127;

    enum Layer {
        CENTRAL("central_end", -16, 15, 1, 0, 256),
        OUTER("outer_geometry", -96, 96, 4, 1280, 1536);

        final String id;
        final int min, max, stride, innerRadius, outerRadius;

        Layer(String id, int min, int max, int stride, int innerRadius, int outerRadius) {
            this.id = id;
            this.min = min;
            this.max = max;
            this.stride = stride;
            this.innerRadius = innerRadius;
            this.outerRadius = outerRadius;
        }

        boolean contains(int cx, int cz) {
            if (cx < min || cx > max || cz < min || cz > max || cx % stride != 0 || cz % stride != 0) {
                return false;
            }
            int x = cx << 4, z = cz << 4;
            int farX = Math.max(Math.abs(x), Math.abs(x + 15));
            int farZ = Math.max(Math.abs(z), Math.abs(z + 15));
            return farX * farX + farZ * farZ <= outerRadius * outerRadius
                    && nearAxis(x) * nearAxis(x) + nearAxis(z) * nearAxis(z) >= innerRadius * innerRadius;
        }
    }

    static final class Column {
        final String biome;
        final int top;

        Column(String biome, int top) {
            if (biome == null || top < VOID || top > MAX_BASE_Y) throw new IllegalArgumentException("Invalid base column");
            this.biome = biome;
            this.top = top;
        }
    }

    static int localX(int i) { return 2 + (i % 4) * 4; }
    static int localZ(int i) { return 2 + (i / 4) * 4; }

    static boolean centralEligible(Column[] columns, String centralBiome) {
        if (columns.length != POINTS) throw new IllegalArgumentException("Wrong column sample count");
        int hits = 0;
        for (Column col : columns) {
            if (col.top != VOID && centralBiome.equals(col.biome)) hits++;
        }
        return hits >= MIN_HITS;
    }

    private static int nearAxis(int origin) {
        return origin > 0 ? origin : Math.max(0, -(origin + 15));
    }

    private EndFrame() {}
}
