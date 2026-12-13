package com.teamresourceful.resourcefulbees.core;

import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import net.minecraftforge.fml.relauncher.Side;

import java.util.Arrays;
import java.util.Map;

@IFMLLoadingPlugin.Name("Resourceful Bees boat fluid compatibility")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(1100) // Match SRG names after FML's deobfuscating transformer.
@IFMLLoadingPlugin.TransformerExclusions("com.teamresourceful.resourcefulbees.core")
public final class HoneyBoatCorePlugin implements IFMLLoadingPlugin {
    @Override
    public String[] getASMTransformerClass() {
        String[] common = {
                "com.teamresourceful.resourcefulbees.core.HoneyBoatTransformer",
                "com.teamresourceful.resourcefulbees.core.HoneyCurrentTransformer",
                "com.teamresourceful.resourcefulbees.core.HoneyFallTransformer",
                "com.teamresourceful.resourcefulbees.core.R99HoneyContactTransformer",
                "com.teamresourceful.resourcefulbees.core.HoneyHorizontalTransformer",
                "com.teamresourceful.resourcefulbees.core.BeeMovementCollisionTransformer",
                "com.teamresourceful.resourcefulbees.core.LooseBeeSpawnerTransformer",
                "com.teamresourceful.resourcefulbees.core.HoneyItemTransformer",
                "com.teamresourceful.resourcefulbees.core.HoneyReedTransformer",
                "com.teamresourceful.resourcefulbees.core.HoneyFallingConcreteTransformer",
                "com.teamresourceful.resourcefulbees.core.HoneySpongeTransformer",
                "com.teamresourceful.resourcefulbees.core.HiveBreakPoolTransformer",
                "com.teamresourceful.resourcefulbees.core.FfdBeekeeperWorkstationTransformer",
                "com.teamresourceful.resourcefulbees.core.FfdBeekeeperVillageTransformer",
                "com.teamresourceful.resourcefulbees.core.FfdBeekeeperMerchantTransformer",
                "com.teamresourceful.resourcefulbees.core.FfdBeekeeperSaleTransformer",
                "com.teamresourceful.resourcefulbees.core.BeekeeperAppearanceTransformer",
                "com.teamresourceful.resourcefulbees.core.CalmingRemainderTransformer",
                "com.teamresourceful.resourcefulbees.core.R94CalmingCarrierTransformer",
                "com.teamresourceful.resourcefulbees.core.R95InventoryChangeTransformer"
        };
        if (FMLLaunchHandler.side() != Side.CLIENT) return common;
        String[] client = Arrays.copyOf(common, common.length + 2);
        client[common.length] = "com.teamresourceful.resourcefulbees.core.HoneyScreenOverlayTransformer";
        client[common.length + 1] = "com.teamresourceful.resourcefulbees.core.FfdArchaeologyJeiTransformer";
        return client;
    }

    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public String getAccessTransformerClass() { return null; }
}
