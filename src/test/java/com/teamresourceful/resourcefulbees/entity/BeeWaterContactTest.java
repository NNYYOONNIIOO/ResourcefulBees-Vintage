package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.util.math.AxisAlignedBB;
import org.junit.Test;

import static com.teamresourceful.resourcefulbees.entity.BeeWaterContact.Cell.EMPTY;
import static com.teamresourceful.resourcefulbees.entity.BeeWaterContact.Cell.SOURCE;
import static com.teamresourceful.resourcefulbees.entity.BeeWaterContact.Cell.UNSUPPORTED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BeeWaterContactTest {
    private static final double SURFACE = (double) (8F / 9F);
    private static final BeeWaterContact.Cells POOL = (x, y, z) -> x == 0 && z == 0 && (y == 0 || y == -1) ? SOURCE : EMPTY;

    @Test
    public void measuresFromFeetForTheR0SurfaceBreachAndLipCases() {
        assertDepth(1.1388888955116272D, at(-0.25D));
        assertDepth(0.23888889551162684D, at(0.65D));
        assertDepth(0.01D, at(SURFACE - 0.01D));
        assertDry(at(SURFACE + 0.01D));
        assertDepth(0.28888889551162755D, at(0.60D));
        assertDry(at(0.97D));
        assertDepth(0.3888888955116272D, at(0.5D));
        assertDepth(0.08888888359069824D, at(0.5D + (double) 0.3F));
    }

    @Test
    public void usesAnInclusiveInsetTestButDoesNotSubtractItFromDepth() {
        assertDepth(0.001D, at(SURFACE - 0.001D));
        assertDry(at(SURFACE - 0.0005D));
    }

    @Test
    public void samplesCellsByInsetFootprintAndFloorsNegativeCoordinates() {
        BeeWaterContact.Cells side = (x, y, z) -> x == 1 && y == 0 && z == 0 ? SOURCE : EMPTY;
        assertDry(BeeWaterContact.sample(box(0.3D, 0.65D, 1.0005D, 0.6F), side));
        assertDepth(SURFACE - 0.65D, BeeWaterContact.sample(box(0.3D, 0.65D, 1.002D, 0.6F), side));
        BeeWaterContact.Cells negative = (x, y, z) -> x == -1 && y == -2 && z == 0 ? SOURCE : EMPTY;
        assertDepth(SURFACE - 0.65D, BeeWaterContact.sample(box(-0.85D, -1.35D, -0.15D, 0.6F), negative));
    }

    @Test
    public void waterAboveFillsTheLowerCellEvenWhenThatUpperCellDoesNotIntersect() {
        BeeWaterContact.Cells stacked = (x, y, z) -> x == 0 && z == 0 && (y == 0 || y == 1) ? SOURCE : EMPTY;
        AxisAlignedBB box = box(0.15D, 0.1D, 0.85D, 0.6F);
        assertDepth(0.9D, BeeWaterContact.sample(box, stacked));
        BeeWaterContact.Cells unknownAbove = (x, y, z) -> y == 0 ? SOURCE : UNSUPPORTED;
        assertUnsupported(BeeWaterContact.sample(box, unknownAbove));
    }

    @Test
    public void defersWhenAnyIntersectedCellOrLegacyOnlyCellCouldBeHooked() {
        AxisAlignedBB mixed = box(0.65D, 0.65D, 1.35D, 0.6F);
        BeeWaterContact.Cells mixedCells = (x, y, z) -> x == 1 ? UNSUPPORTED : y == 0 ? SOURCE : EMPTY;
        assertUnsupported(BeeWaterContact.sample(mixed, mixedCells));

        // Y=0 is outside the child's inset body but inside the reordered Forge scan.
        AxisAlignedBB child = box(0.325D, 1.05D, 0.675D, 0.3F);
        BeeWaterContact.Cells legacyOnly = (x, y, z) -> y == 0 ? UNSUPPORTED : y == 1 ? SOURCE : EMPTY;
        assertUnsupported(BeeWaterContact.sample(child, legacyOnly));
    }

    @Test
    public void missingChunkAtTheInclusiveCeilBoundDefersBeforeReadingCells() {
        AxisAlignedBB edge = box(15.3D, 0.65D, 16D, 0.6F);
        assertUnsupported(BeeWaterContact.sample(edge, new BeeWaterContact.Cells() {
            @Override
            public boolean isAreaLoaded(int minX, int minY, int minZ, int endX, int endY, int endZ) {
                assertEquals(15, minX);
                assertEquals(16, endX);
                return false;
            }

            @Override
            public BeeWaterContact.Cell at(int x, int y, int z) {
                throw new AssertionError("An unavailable chunk must not be read");
            }
        }));
    }

    @Test
    public void collapsedInsetDefersWithoutReadingCells() {
        AxisAlignedBB tooSmall = box(0.5D, 0.65D, 0.501D, 0.6F);
        assertUnsupported(BeeWaterContact.sample(tooSmall, (x, y, z) -> {
            throw new AssertionError("Collapsed footprint must not read a cell");
        }));
    }

    private static BeeWaterContact at(double feet) {
        return BeeWaterContact.sample(box(0.15D, feet, 0.85D, 0.6F), POOL);
    }

    private static AxisAlignedBB box(double minX, double feet, double maxX, float height) {
        return new AxisAlignedBB(minX, feet, 0.15D, maxX, feet + (double) height, 0.85D);
    }

    private static void assertDepth(double expected, BeeWaterContact contact) {
        assertTrue(contact.isKnown());
        assertTrue(contact.isWet());
        assertEquals(expected, contact.depth(), 1e-12D);
    }

    private static void assertDry(BeeWaterContact contact) {
        assertTrue(contact.isKnown());
        assertFalse(contact.isWet());
        assertEquals(0D, contact.depth(), 0D);
    }

    private static void assertUnsupported(BeeWaterContact contact) {
        assertFalse(contact.isKnown());
        assertFalse(contact.isWet());
        assertTrue(Double.isNaN(contact.depth()));
    }
}
