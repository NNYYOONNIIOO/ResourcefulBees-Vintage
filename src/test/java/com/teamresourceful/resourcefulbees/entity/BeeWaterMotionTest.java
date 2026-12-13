package com.teamresourceful.resourcefulbees.entity;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BeeWaterMotionTest {
    @Test public void beeJumpAddsOneHundredthPerRequest() {
        assertEquals(0.01D, BeeWaterMotion.jumpVelocity(0D), 0D);
        assertEquals(0.04D, BeeWaterMotion.jumpVelocity(0.03D), 0D);
    }

    @Test public void waterGravityUsesTheMotionRemainingAfterCollision() {
        assertEquals(-0.005D, BeeWaterMotion.verticalAfterMove(0.2D, 0D, 0.08D, false), 0D);
        assertEquals(0.01D * (double) 0.8F - 0.005D,
                BeeWaterMotion.verticalAfterMove(0.01D, 0.01D, 0.08D, false), 0D);
        assertEquals(0.01D * (double) 0.8F, BeeWaterMotion.verticalAfterMove(0.01D, 0.01D, 0D, false), 0D);
        assertEquals(0.01D * (double) 0.8F, BeeWaterMotion.verticalAfterMove(0.01D, 0.01D, 0.08D, true), 0D);
    }

    @Test public void fallingBandUsesTheVelocityBeforeInputAndLeavesRisingEntriesAlone() {
        assertEquals(-0.003D, BeeWaterMotion.verticalAfterMove(0D, 0.00125D, 0.01D, false), 0D);
        assertEquals(0.00125D * (double) 0.8F - 0.01D / 16D,
                BeeWaterMotion.verticalAfterMove(0.0001D, 0.00125D, 0.01D, false), 0D);
        assertEquals(-0.008D, BeeWaterMotion.verticalAfterMove(-0.01D, -0.00375D, 0.08D, false), 1e-9D);
    }
}
