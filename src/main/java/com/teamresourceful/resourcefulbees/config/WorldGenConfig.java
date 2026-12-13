package com.teamresourceful.resourcefulbees.config;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraftforge.common.config.Config;

@Config(modid = ResourcefulBees.MOD_ID, name = "resourcefulbees/worldgen")
public final class WorldGenConfig {
    private WorldGenConfig() {}

    @Config.Comment("Generate tier-one nests in new chunks, only in biomes with default Resourceful Bee spawns.")
    public static boolean generateBeeNests = true;

    @Config.Comment("Maximum number of occupants in a generated nest; zero creates empty nests.")
    @Config.RangeInt(min = 0, max = 2)
    public static int hiveMaxBees = 2;
}
