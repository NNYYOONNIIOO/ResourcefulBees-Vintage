package com.teamresourceful.resourcefulbees.config;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraftforge.common.config.Config;

@Config(modid = ResourcefulBees.MOD_ID, name = "resourcefulbees/ender_beecon")
public final class BeeconConfig {
    private BeeconConfig() {}

    // Retained source settings; the pinned implementation chooses effect costs from the fluid data,
    // not from these four historical multipliers.
    @Config.RangeDouble(min = 1, max = 128) public static double beeconCalmingValue = 2D;
    @Config.RangeDouble(min = 1, max = 128) public static double beeconWaterBreathingValue = 1.5D;
    @Config.RangeDouble(min = 1, max = 128) public static double beeconFireResistanceValue = 2D;
    @Config.RangeDouble(min = 1, max = 128) public static double beeconRegenerationValue = 2.5D;
    @Config.RangeDouble(min = 0, max = 2) public static double beeconRangeMultiplier = 0.33D;
    @Config.RangeInt(min = 1, max = 128) public static int beeconBaseDrain = 1;
    @Config.RangeInt(min = 1, max = 16000) public static int beeconPullAmount = 250;
}
