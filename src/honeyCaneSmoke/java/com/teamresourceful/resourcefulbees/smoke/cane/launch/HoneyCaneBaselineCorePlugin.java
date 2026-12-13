package com.teamresourceful.resourcefulbees.smoke.cane.launch;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

import java.util.Map;

/** Negative control only: keep the production boat transformer without registering cane. */
@IFMLLoadingPlugin.Name("Resourceful Bees cane smoke baseline")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(1100)
@IFMLLoadingPlugin.TransformerExclusions({"com.teamresourceful.resourcefulbees.core",
        "com.teamresourceful.resourcefulbees.smoke.cane.launch"})
public final class HoneyCaneBaselineCorePlugin implements IFMLLoadingPlugin {
    @Override public String[] getASMTransformerClass() {
        return new String[]{"com.teamresourceful.resourcefulbees.core.HoneyBoatTransformer"};
    }

    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public String getAccessTransformerClass() { return null; }
}
