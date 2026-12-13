package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.Vec3d;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class BeeStepCollisionTest {
    private static final AxisAlignedBB START = new AxisAlignedBB(.485, 0, .485, .835, .30, .835);
    private static final AxisAlignedBB LOW = new AxisAlignedBB(1, 0, 0, 2, .0625, 1);
    private static final AxisAlignedBB HIGH = new AxisAlignedBB(1, 0, 1, 2, .50, 2);
    private static final double GAP = LOW.minX - START.maxX;
    private static final double FLAT = GAP * GAP + .38 * .38;

    @Test
    public void takesTheFirstImprovementInsteadOfTheHighestOrFarthest() {
        Vec3d small = BeeMovementCollision.firstImprovingStep(START, Arrays.asList(HIGH, HIGH, LOW), .6F,
                0F, .64, .38, FLAT);
        assertStep(small, .64, .0625, .165);
    }

    @Test
    public void skipsThePreviousYAndAcceptsTheNextImprovingBoundary() {
        Vec3d large = BeeMovementCollision.firstImprovingStep(START, Arrays.asList(LOW, HIGH), .6F,
                .0625F, .64, .38, FLAT);
        assertStep(large, .64, .5, .38);
    }

    @Test
    public void keepsTheFlatResultUnderLowCeilingsOrAboveTheStepLimit() {
        AxisAlignedBB slab = new AxisAlignedBB(1, 0, 0, 2, .5, 1);
        AxisAlignedBB ceiling = new AxisAlignedBB(0, .5, 0, 1, 1, 1);
        AxisAlignedBB tall = new AxisAlignedBB(1, 0, 0, 2, .9375, 1);
        assertNull(BeeMovementCollision.firstImprovingStep(START, Arrays.asList(slab, ceiling), .6F, 0, .64, 0, GAP * GAP));
        assertNull(BeeMovementCollision.firstImprovingStep(START, Collections.singletonList(tall), .6F, 0, .64, 0, GAP * GAP));
        assertNull(BeeMovementCollision.firstImprovingStep(START, Collections.emptyList(), .6F, 0, .64, 0, 0));
    }

    @Test
    public void dropsTinyClippedPositionOnlyIfTheCollisionCostsSignificantMotion() {
        assertTrue(BeeMovementCollision.discardClippedPosition(0.0162, 9.65E-8));
        assertTrue(BeeMovementCollision.discardClippedPosition(2E-7, 1E-7));
        assertFalse(BeeMovementCollision.discardClippedPosition(0.0162, Math.nextUp(1E-7)));
        assertFalse(BeeMovementCollision.discardClippedPosition(Math.nextDown(1E-7), 0D));
        assertFalse(BeeMovementCollision.discardClippedPosition(9.65E-8, 9.65E-8));
    }

    private static void assertStep(Vec3d step, double x, double y, double z) {
        assertNotNull(step);
        assertEquals(x, step.x, 1e-12);
        assertEquals(y, step.y, 1e-12);
        assertEquals(z, step.z, 1e-12);
    }
}
