package com.teamresourceful.resourcefulbees.config;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraftforge.common.config.Config;

@Config(modid = ResourcefulBees.MOD_ID, name = "resourcefulbees/bees")
public final class BeeConfig {
    private BeeConfig() {}

    public static boolean beesDieFromSting = true;
    public static boolean beesInflictPoison = true;
    public static boolean beesDieInVoid = true;
    @Config.Name("use_experimental_manual_mode")
    @Config.Comment("Experimental: Resourceful Bees need Honey Dipper orders for block flowers and hives. Entity flowers still auto-search. Uses the experimental idle wander worker.")
    @Config.RequiresMcRestart
    public static boolean manualMode = false;
    @Config.RangeInt(min = 3, max = 20) @Config.RequiresMcRestart
    public static int beeAuraRange = 10;
    @Config.RangeInt(min = 10, max = 1000) @Config.RequiresMcRestart
    public static int beeSculkCharge = 50;
    @Config.RangeInt(min = 5, max = 15)
    public static int auraFrequency = 6;
}
