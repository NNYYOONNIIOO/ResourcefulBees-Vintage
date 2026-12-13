package com.teamresourceful.resourcefulbees.apiary;

import com.teamresourceful.resourcefulbees.config.PortConfig;

public enum ApiaryTier {
    ONE(8, .8, .6, 2), TWO(12, .7, .4, 4), THREE(16, .6, .5, 4), FOUR(20, .5, .5, 8);

    private final int capacity;
    private final double time;
    private final double pollenChance;
    private final int pollenRolls;

    ApiaryTier(int capacity, double time, double pollenChance, int pollenRolls) {
        this.capacity = capacity;
        this.time = time;
        this.pollenChance = pollenChance;
        this.pollenRolls = pollenRolls;
    }

    public int number() { return ordinal() + 1; }
    public int capacity() { return capacity; }
    int timeModificationPercent() { return (int) (time * 100) - 100; }
    public int duration(int speciesMax, boolean nectar) { return (int) ((nectar ? 600 : speciesMax) * time); }
    public double pollenChance() { return pollenChance; }
    public int pollenRolls() { return pollenRolls; }

    public boolean outputsBlock() {
        PortConfig.Apiary config = PortConfig.apiary;
        switch (this) {
            case ONE: return config.tierOneApiaryOutput == PortConfig.ApiaryOutput.BLOCK;
            case TWO: return config.tierTwoApiaryOutput == PortConfig.ApiaryOutput.BLOCK;
            case THREE: return config.tierThreeApiaryOutput == PortConfig.ApiaryOutput.BLOCK;
            default: return config.tierFourApiaryOutput == PortConfig.ApiaryOutput.BLOCK;
        }
    }

    public int quantity() {
        PortConfig.Apiary config = PortConfig.apiary;
        switch (this) {
            case ONE: return config.tierOneApiaryQuantity;
            case TWO: return config.tierTwoApiaryQuantity;
            case THREE: return config.tierThreeApiaryQuantity;
            default: return config.tierFourApiaryQuantity;
        }
    }
}
