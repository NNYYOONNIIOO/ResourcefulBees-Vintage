package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.util.math.AxisAlignedBB;
import org.junit.Test;

import static com.teamresourceful.resourcefulbees.entity.BeeWaterContact.Cell.EMPTY;
import static com.teamresourceful.resourcefulbees.entity.BeeWaterContact.Cell.SOURCE;
import static com.teamresourceful.resourcefulbees.entity.BeeWaterContact.Cell.UNSUPPORTED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BeeFloatingGoalTest {
    private static final float ADULT_EYE = 0.6F * 0.85F;

    @Test
    public void adultUsesStrictPointFourThreshold() {
        // The upper source fills Y=0 to Y=1, but must not intersect this short fixture.
        // Pass adult eye height separately so this test isolates the adult depth threshold.
        double fixtureHeight = 0.20D;
        BeeWaterContact.Cells stacked = (x, y, z) -> y == 0 || y == 1 ? SOURCE : EMPTY;
        BeeWaterContact exact = BeeWaterContact.sample(box(0.60D, fixtureHeight), stacked);
        assertEquals(0.4D, exact.depth(), 0D);
        assertFalse(BeeFloatingGoal.eligibleWhileWet(exact, ADULT_EYE));
        assertTrue(BeeFloatingGoal.eligibleWhileWet(BeeWaterContact.sample(box(0.59D, fixtureHeight), stacked), ADULT_EYE));
        assertFalse(BeeFloatingGoal.eligibleWhileWet(BeeWaterContact.sample(box(0.61D, fixtureHeight), stacked), ADULT_EYE));
    }

    @Test
    public void smallEyeHeightAllowsShallowWetContact() {
        BeeWaterContact shallow = BeeWaterContact.sample(box(0.65D), (x, y, z) -> y == 0 ? SOURCE : EMPTY);
        assertTrue(shallow.isWet());
        assertFalse(BeeFloatingGoal.eligibleWhileWet(shallow, ADULT_EYE));
        assertTrue(BeeFloatingGoal.eligibleWhileWet(shallow, 0.3F * 0.85F));
        assertTrue(BeeFloatingGoal.eligibleWhileWet(shallow, Math.nextDown(0.4F)));
        assertFalse(BeeFloatingGoal.eligibleWhileWet(shallow, 0.4F));
    }

    @Test
    public void stockWetIsKeptWhenNoNativeSourceWasProven() {
        assertTrue(BeeFloatingGoal.eligibleWhileWet(BeeWaterContact.sample(box(0.65D), (x, y, z) -> UNSUPPORTED), ADULT_EYE));
        assertTrue(BeeFloatingGoal.eligibleWhileWet(BeeWaterContact.sample(box(0.65D), (x, y, z) -> EMPTY), ADULT_EYE));
    }

    private static AxisAlignedBB box(double feet) {
        return box(feet, 0.6F);
    }

    private static AxisAlignedBB box(double feet, double height) {
        return new AxisAlignedBB(0.15D, feet, 0.15D, 0.85D, feet + height, 0.85D);
    }
}
