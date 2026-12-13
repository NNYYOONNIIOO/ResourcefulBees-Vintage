package com.teamresourceful.resourcefulbees.smoke.openworldend;

import java.util.Arrays;

/** Pure geometry check, deliberately cannot initialize Minecraft. */
public final class EndFrameCheck {
    public static void main(String[] args) {
        EndFrame.Layer central = EndFrame.Layer.CENTRAL, outer = EndFrame.Layer.OUTER;
        check(central.contains(0, 0) && central.contains(-15, 0) && central.contains(15, 0));
        check(!central.contains(-16, 0) && !central.contains(16, 0) && !central.contains(15, 15) && !central.contains(-16, -16));
        check(outer.contains(80, 0) && !outer.contains(-80, 0) && outer.contains(-84, 0));
        check(!outer.contains(81, 0) && !outer.contains(96, 0) && !outer.contains(0, 0));
        for (EndFrame.Layer layer : EndFrame.Layer.values()) {
            int count = 0;
            for (int z = layer.min; z <= layer.max; z += layer.stride) {
                for (int x = layer.min; x <= layer.max; x += layer.stride) {
                    if (!layer.contains(x, z)) continue;
                    count++;
                    for (int dz = 0; dz < 16; dz++) {
                        for (int dx = 0; dx < 16; dx++) {
                            int bx = x * 16 + dx, bz = z * 16 + dz;
                            int squared = bx * bx + bz * bz;
                            check(squared >= layer.innerRadius * layer.innerRadius && squared <= layer.outerRadius * layer.outerRadius);
                        }
                    }
                }
            }
            System.out.println(layer.id + " geometry candidates = " + count);
        }
        check(EndFrame.localX(3) == 14 && EndFrame.localZ(3) == 2
                && EndFrame.localX(4) == 2 && EndFrame.localZ(4) == 6 && EndFrame.localZ(15) == 14);
        EndFrame.Column[] rows = new EndFrame.Column[16];
        String sky = "minecraft:sky", modern = "minecraft:the_end";
        Arrays.fill(rows, new EndFrame.Column(sky, EndFrame.VOID));
        Arrays.fill(rows, 0, 11, new EndFrame.Column(sky, 55));
        check(!EndFrame.centralEligible(rows, sky));
        rows[11] = new EndFrame.Column(modern, 55);
        check(!EndFrame.centralEligible(rows, sky));
        rows[11] = new EndFrame.Column(sky, 0); // y=0 is a real base block, not void
        check(EndFrame.centralEligible(rows, sky) && !EndFrame.centralEligible(rows, modern));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("End frame contract");
    }
}
