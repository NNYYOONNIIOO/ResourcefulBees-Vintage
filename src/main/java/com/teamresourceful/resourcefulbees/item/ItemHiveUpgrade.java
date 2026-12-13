package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.hive.HiveTier;
import net.minecraft.creativetab.CreativeTabs;

public final class ItemHiveUpgrade extends LegacyNamedItem {
    private final HiveTier source;
    private final HiveTier target;

    public ItemHiveUpgrade(HiveTier source, HiveTier target) {
        this.source = source;
        this.target = target;
        setMaxStackSize(16);
        setCreativeTab(CreativeTabs.MATERIALS);
    }

    public HiveTier source() { return source; }
    public HiveTier target() { return target; }
}
