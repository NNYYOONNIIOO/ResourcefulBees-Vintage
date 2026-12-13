package com.teamresourceful.resourcefulbees.config;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraftforge.common.config.Config;

@Config(modid = ResourcefulBees.MOD_ID)
public final class PortConfig {
    private PortConfig() {}

    @Config.Comment("Register the bundled Kitten, Oreo, Starry and Yeti developers' bees and products (client and server must agree).")
    @Config.RequiresMcRestart
    public static boolean enableDevBees = true;

    @Config.Comment("Copy and overwrite the bundled default data JSON on startup. Set false after generation to edit or remove defaults.")
    @Config.RequiresMcRestart
    public static boolean generateDefaults = true;

    @Config.Comment("Register the bundled AbBee supporter bee (client and server must agree).")
    @Config.RequiresMcRestart
    public static boolean enableSupporterBees = true;

    @Config.Comment("Allow shears to harvest full resource nests.")
    public static boolean allowShears = true;

    @Config.Comment("Maximum smoker durability (restart to apply).")
    @Config.RangeInt(min = 128, max = 4096)
    @Config.RequiresMcRestart
    public static int smokerDurability = 256;

    @Config.Comment("Consume a nest upgrade after a successful upgrade.")
    public static boolean consumeHiveUpgrade = true;

    @Config.Comment("Apply an extra hive occupation step every N game ticks near a player with Beekeeper's Resolve.")
    @Config.RangeInt(min = 1, max = 40)
    public static int beekeeperHiveAcceleration = 10;

    @Config.Comment("Ticks before a bee near Beekeeper's Resolve retries a failed flower search.")
    @Config.RangeInt(min = 50, max = 400)
    public static int beekeeperCooldown = 200;

    @Config.Comment("Source setting retained for compatibility. The pinned pollination goal hardcodes the assisted threshold at 200 ticks.")
    @Config.RangeInt(min = 50, max = 300)
    public static int beekeeperPollinateTicks = 200;

    @Config.Comment("Default recipe time for centrifuge recipes without an explicit time.")
    @Config.RangeInt(min = 100, max = 2400)
    @Config.RequiresMcRestart
    public static int defaultCentrifugeRecipeTime = 200;

    @Config.Comment("Default energy per tick for centrifuge recipes. The hand crank does not consume RF.")
    @Config.RangeInt(min = 2, max = 1000)
    @Config.RequiresMcRestart
    public static int centrifugeRfPerTick = 10;

    @Config.Name("honeycomb")
    public static final Honeycomb honeycomb = new Honeycomb();

    public static final class Honeycomb {
        @Config.RequiresMcRestart public boolean honeycombsEdible = true;
        @Config.RangeInt(min = 0, max = 8) @Config.RequiresMcRestart public int honeycombHunger = 1;
        @Config.RangeDouble(min = 0, max = 8) @Config.RequiresMcRestart public double honeycombSaturation = 0.6D;
    }

    @Config.Name("apiary")
    public static final Apiary apiary = new Apiary();

    public enum ApiaryOutput { COMB, BLOCK }

    public static final class Apiary {
        public ApiaryOutput tierOneApiaryOutput = ApiaryOutput.COMB;
        @Config.RangeInt(min = 1, max = 64) public int tierOneApiaryQuantity = 8;
        public ApiaryOutput tierTwoApiaryOutput = ApiaryOutput.COMB;
        @Config.RangeInt(min = 1, max = 64) public int tierTwoApiaryQuantity = 16;
        public ApiaryOutput tierThreeApiaryOutput = ApiaryOutput.BLOCK;
        @Config.RangeInt(min = 1, max = 64) public int tierThreeApiaryQuantity = 4;
        public ApiaryOutput tierFourApiaryOutput = ApiaryOutput.BLOCK;
        @Config.RangeInt(min = 1, max = 64) public int tierFourApiaryQuantity = 8;
    }

    @Config.Name("honey_generator")
    public static final HoneyGenerator honeyGenerator = new HoneyGenerator();

    public static final class HoneyGenerator {
        @Config.RangeInt(min = 50, max = 500) @Config.RequiresMcRestart
        public int energyTransferAmount = 100;
        @Config.RangeInt(min = 10_000, max = 1_000_000) @Config.RequiresMcRestart
        public int maxEnergyCapacity = 100_000;
        @Config.RangeInt(min = 1_000, max = 256_000) @Config.RequiresMcRestart
        public int maxTankCapacity = 64_000;
        @Config.RangeInt(min = 1, max = 64) @Config.RequiresMcRestart
        public int upgradeStackLimit = 16;
        @Config.RangeDouble(min = 0.01, max = 2.0)
        public double tankCapacityUpgradeBonus = 0.5;
        @Config.RangeDouble(min = 0.01, max = 4.0)
        public double energyCapacityUpgradeBonus = 2.25;
        @Config.RangeDouble(min = 0.01, max = 4.0)
        public double honeyConsumptionUpgradePenalty = 2.75;
        @Config.RangeDouble(min = 1.0, max = 2.0)
        public double energyFillUpgradeBonus = 1.25;
        @Config.RangeDouble(min = 1.0, max = 2.0)
        public double energyTransferUpgradeBonus = 1.5;
    }
}
