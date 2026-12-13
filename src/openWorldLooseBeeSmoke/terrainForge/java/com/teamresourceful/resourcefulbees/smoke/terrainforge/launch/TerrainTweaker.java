package com.teamresourceful.resourcefulbees.smoke.terrainforge.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

public final class TerrainTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.terrainforge.ForgeTerrainScout";
    }
}
