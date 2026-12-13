package com.teamresourceful.resourcefulbees.smoke.hivebreaknested.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Stock dedicated-side transforms, without the normal server entry point. */
public final class NestedHiveBreakTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.hivebreaknested.NestedHiveBreakProbe";
    }
}
