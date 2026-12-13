package com.teamresourceful.resourcefulbees.locator;

import net.minecraft.util.math.BlockPos;

import javax.annotation.Nullable;

/** Lazy iteration of the fixed worker's square rings, in the same order as its queue. */
final class LocatorScan {
    private final int chunkX, chunkZ, range;
    private int radius, index;

    LocatorScan(BlockPos origin, int range) {
        this.chunkX = origin.getX() >> 4;
        this.chunkZ = origin.getZ() >> 4;
        this.range = range;
    }

    @Nullable BlockPos next(int y) {
        if (radius >= range) return null;
        if (radius == 0) {
            radius = 1;
            return center(0, y, 0);
        }
        int r = radius, edges = 4 * r + 2;
        int side = (index & 1) == 0 ? -r : r;
        BlockPos result = index < edges
                ? center(index / 2 - r, y, side)
                : center(side, y, (index - edges) / 2 - r + 1);
        if (++index == 8 * r) {
            radius++;
            index = 0;
        }
        return result;
    }

    private BlockPos center(int dx, int y, int dz) {
        return new BlockPos(((chunkX + dx) << 4) + 8, y, ((chunkZ + dz) << 4) + 8);
    }
}
