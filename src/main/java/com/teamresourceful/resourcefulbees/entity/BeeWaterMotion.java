package com.teamresourceful.resourcefulbees.entity;

/** The inherited 26.3 Bee jump and water drag, independent of fluid detection and collision. */
final class BeeWaterMotion {
    private BeeWaterMotion() {}

    static double jumpVelocity(double motionY) {
        return motionY + 0.01D;
    }

    static double verticalAfterMove(double beforeTravelY, double afterMoveY, double effectiveGravity, boolean sprinting) {
        double dragY = afterMoveY * (double) 0.8F;
        if (effectiveGravity == 0D || sprinting) return dragY;

        double fallingY = dragY - effectiveGravity / 16D;
        if (beforeTravelY <= 0D && Math.abs(dragY - 0.005D) >= 0.003D && Math.abs(fallingY) < 0.003D) {
            return -0.003D;
        }
        return fallingY;
    }
}
