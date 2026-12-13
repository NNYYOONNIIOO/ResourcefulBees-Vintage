package com.teamresourceful.resourcefulbees.entity;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ResourcefulBeeLookHelperTest {
    @Test public void verticallyAlignedTargetOnlyChangesPitch() {
        assertEquals(31F, ResourcefulBeeLookHelper.nextHeadYaw(31F, 0D, 0D, 10F), 0F);
        assertEquals(40F, ResourcefulBeeLookHelper.nextPitch(0F, 0D, -0.51000005D, 0D, 40F), 0F);
        assertEquals(80F, ResourcefulBeeLookHelper.nextPitch(40F, 0D, -0.51000005D, 0D, 40F), 0F);
        assertEquals(Math.nextUp(-90F), ResourcefulBeeLookHelper.nextPitch(-80F, 0D, 1D, 0D, 40F), 0F);
        assertEquals(81F, ResourcefulBeeLookHelper.nextPitch(81F, 1.0E-6D, 0D, 0D, 40F), 0F);
    }

    @Test public void yawTakesShortestArcAndBodyLimitsHeadOnlyAtItsCallSite() {
        assertEquals(190F, ResourcefulBeeLookHelper.nextHeadYaw(180F, 0.2D, -1D, 10F), 0F);
        assertEquals(90F, ResourcefulBeeLookHelper.clampHead(160F, 15F), 0F);
        assertEquals(179F, ResourcefulBeeLookHelper.clampHead(-181F, 180F), 0F);
    }
}
