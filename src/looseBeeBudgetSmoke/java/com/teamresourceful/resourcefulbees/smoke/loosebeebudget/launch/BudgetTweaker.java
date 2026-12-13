package com.teamresourceful.resourcefulbees.smoke.loosebeebudget.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

public final class BudgetTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.loosebeebudget.BudgetMain";
    }
}
