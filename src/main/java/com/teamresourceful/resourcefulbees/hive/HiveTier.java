package com.teamresourceful.resourcefulbees.hive;

/** Defaults from 26.3 DefaultBeehiveTiers. The thresholds are not the wall-clock duration. */
public enum HiveTier {
    ONE(1, 2, 4, 2.0), TWO(2, 4, 8, 1.6), THREE(3, 6, 16, 1.3), FOUR(4, 8, 32, 1.0);

    private final int number;
    private final int maxBees;
    private final int maxCombs;
    private final double timeMultiplier;

    HiveTier(int number, int maxBees, int maxCombs, double timeMultiplier) {
        this.number = number;
        this.maxBees = maxBees;
        this.maxCombs = maxCombs;
        this.timeMultiplier = timeMultiplier;
    }

    public int number() { return number; }
    public int maxBees() { return maxBees; }
    public int maxCombs() { return maxCombs; }

    public int minimumOccupation(int speciesTicks, boolean nectar) {
        return nectar ? (int) (speciesTicks * timeMultiplier) : 600;
    }

    public int honeyLevel(int combs) {
        return Math.max(0, Math.min(5, 5 * Math.min(combs, maxCombs) / maxCombs));
    }
}
