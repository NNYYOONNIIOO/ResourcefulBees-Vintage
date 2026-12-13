package com.teamresourceful.resourcefulbees.smoke.generatorruntime.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Uses stock dedicated-side FML without invoking the network server bootstrap. */
public final class GeneratorRuntimeTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.generatorruntime.GeneratorRuntimeProbe";
    }
}
