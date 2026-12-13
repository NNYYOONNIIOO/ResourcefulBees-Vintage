package com.teamresourceful.resourcefulbees.beehouse;

import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;

/** Original six boxes, split across the two block positions for 1.12 collision lookups. */
final class BeeHouseShape {
    private static final AxisAlignedBB[] BASE = {box(1, 0, 1, 15, 13, 15), box(0, 13, 0, 16, 16, 16)};
    private static final AxisAlignedBB[] ROOF = {box(1, 0, 0, 15, 2, 16), box(3, 2, 0, 13, 4, 16),
            box(5, 4, 0, 11, 6, 16), box(7, 6, -1, 9, 8, 17)};
    private static final AxisAlignedBB[] ROTATED_ROOF = swapAxes(ROOF);
    private static final AxisAlignedBB Z_BOUNDS = box(0, 0, -1, 16, 24, 17);
    private static final AxisAlignedBB X_BOUNDS = box(-1, 0, 0, 17, 24, 16);

    private BeeHouseShape() {}

    static AxisAlignedBB bounds(EnumFacing face) { return face.getAxis() == EnumFacing.Axis.Z ? Z_BOUNDS : X_BOUNDS; }
    static AxisAlignedBB[] boxes(EnumFacing face, boolean roof) {
        return roof ? face.getAxis() == EnumFacing.Axis.Z ? ROOF : ROTATED_ROOF : BASE;
    }

    private static AxisAlignedBB[] swapAxes(AxisAlignedBB[] boxes) {
        AxisAlignedBB[] result = new AxisAlignedBB[boxes.length];
        for (int i = 0; i < boxes.length; i++) {
            AxisAlignedBB b = boxes[i];
            result[i] = new AxisAlignedBB(b.minZ, b.minY, b.minX, b.maxZ, b.maxY, b.maxX);
        }
        return result;
    }

    private static AxisAlignedBB box(int x0, int y0, int z0, int x1, int y1, int z1) {
        return new AxisAlignedBB(x0 / 16D, y0 / 16D, z0 / 16D, x1 / 16D, y1 / 16D, z1 / 16D);
    }
}
