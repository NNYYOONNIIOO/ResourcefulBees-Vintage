package com.teamresourceful.resourcefulbees.smoke.beekeeperworldtrade.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

public final class BeekeeperWorldTradeTweaker extends FMLServerTweaker {
    @Override
    public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.beekeeperworldtrade.BeekeeperWorldTradeProbe";
    }
}
