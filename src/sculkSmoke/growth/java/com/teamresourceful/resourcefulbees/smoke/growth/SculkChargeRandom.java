package com.teamresourceful.resourcefulbees.smoke.growth;

import java.util.Random;
import java.util.function.BooleanSupplier;

/** Preserve the seeded bee stream, substituting only the real Resourceful Bees Sculk reward draw. */
final class SculkChargeRandom extends Random {
    private static final String REWARD_CLASS = "com.teamresourceful.resourcefulbees.entity.BeeAbilities";
    private final BooleanSupplier hasNectar;
    private final Random reward;
    private int draws;
    private int uncontrolledCharge;
    private int controlledCharge;

    SculkChargeRandom(long beeSeed, long rewardSeed, BooleanSupplier hasNectar) {
        super(beeSeed);
        this.reward = new Random(rewardSeed);
        this.hasNectar = hasNectar;
    }

    @Override public int nextInt(int bound) {
        // The Goal sets nectar immediately before invoking the trait callback.
        if (hasNectar.getAsBoolean()) {
            StackTraceElement caller = new Throwable().getStackTrace()[1];
            if (REWARD_CLASS.equals(caller.getClassName()) && "pollinationComplete".equals(caller.getMethodName())) {
                if (bound != 9 || ++draws != 1) {
                    throw new AssertionError("Expected exactly one production Sculk reward with bound 9; got " + bound);
                }
                // Still consume the normal draw, and record what the old spawn-only seed would yield.
                uncontrolledCharge = 1 + super.nextInt(bound);
                int roll = reward.nextInt(bound);
                controlledCharge = 1 + roll;
                return roll;
            }
        }
        return super.nextInt(bound);
    }

    int draws() { return draws; }
    int uncontrolledCharge() { return uncontrolledCharge; }
    int controlledCharge() { return controlledCharge; }
}
