package rb26.terrainreference;

import java.util.function.IntPredicate;

/** ABI for the two pinned native reader classes only; no single-board selector, seed or geometry. */
final class BlindTerrain {
    static final int MIN_Y = -64, MAX_Y = 319;

    interface Surface {
        Center center(int x, int z);
        Column column(int x, int z);
    }

    record Center(int feetY, String biome, boolean dryClear) {}
    record Column(int y, String biome) {}

    static int surfaceY(IntPredicate isAir) {
        for (int y = MAX_Y; y >= MIN_Y; y--) {
            if (!isAir.test(y)) return y;
        }
        throw new IllegalStateException("Native column has no surface in build height");
    }

    static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException(detail);
    }
}
