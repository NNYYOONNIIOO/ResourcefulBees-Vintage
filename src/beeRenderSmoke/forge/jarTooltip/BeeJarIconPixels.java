package local.rb112.jarTooltip;

import java.awt.image.BufferedImage;

/** Pixel contract shared by the live capture and the offline positive/negative. */
final class BeeJarIconPixels {
    static final int SIDE = 16, TRANSPARENT = -1;
    private static final int RGB = 0xffffff;

    private BeeJarIconPixels() {}

    static int[][] frames(BufferedImage image, int count) {
        if (image == null || image.getWidth() != SIDE || image.getHeight() != count * SIDE) {
            throw new IllegalArgumentException("wrong source strip dimensions");
        }
        int[][] frames = new int[count][];
        for (int i = 0; i < count; i++) frames[i] = image.getRGB(0, i * SIDE, SIDE, SIDE, null, 0, SIDE);
        return frames;
    }

    static int[] composite(int[] base, int[] face, int tint) {
        int[] expected = new int[SIDE * SIDE];
        for (int i = 0; i < expected.length; i++) {
            int lower = base[i];
            int upper = face == null ? 0 : face[i];
            if (!binary(lower) || !binary(upper) || (lower >>> 24 != 0 && upper >>> 24 != 0)) {
                throw new IllegalArgumentException("expected disjoint opaque layers");
            }
            expected[i] = upper >>> 24 != 0 ? multiply(upper, tint)
                    : lower >>> 24 != 0 ? lower & RGB : TRANSPARENT;
        }
        return expected;
    }

    private static boolean binary(int argb) {
        return argb >>> 24 == 0 || argb >>> 24 == 255;
    }

    private static int multiply(int color, int tint) {
        int result = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int channel = ((color >> shift & 255) * (tint >> shift & 255) + 127) / 255;
            result |= channel << shift;
        }
        return result;
    }

    static int differences(BufferedImage actual, BufferedImage blankSlot, int[] expected) {
        int n = 0;
        for (int i = 0; i < expected.length; i++) {
            int x = i % SIDE, y = i / SIDE;
            int want = expected[i] == TRANSPARENT ? blankSlot.getRGB(x, y) : expected[i];
            int got = actual.getRGB(x, y);
            for (int shift = 0; shift <= 16; shift += 8) {
                if (Math.abs((want >> shift & 255) - (got >> shift & 255)) <= 2) continue;
                n++;
                break;
            }
        }
        return n;
    }

    static int matchingFrame(BufferedImage actual, BufferedImage background, int[][] expected) {
        int frame = -1;
        for (int i = 0; i < expected.length; i++) {
            if (differences(actual, background, expected[i]) != 0) continue;
            if (frame >= 0) throw new IllegalStateException("ambiguous jar display frame");
            frame = i;
        }
        return frame;
    }
}
