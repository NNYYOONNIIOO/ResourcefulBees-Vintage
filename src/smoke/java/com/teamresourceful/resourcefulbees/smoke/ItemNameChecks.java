package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.translation.I18n;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class ItemNameChecks {
    private ItemNameChecks() {}

    static void verify() {
        // An empty jar intentionally has a state-specific name rather than its registry label.
        verifyName(new ItemStack(BeeContainers.jar()), "item.resourcefulbees.bee_jar_empty.name");
        verifyName(new ItemStack(WaxContent.wax()), "item.resourcefulbees.wax.name");
        verifyName(new ItemStack(ColonyContent.CONTROLLER), "tile.resourcefulbees.colony_controller.name");
        String[] upgrades = {"radius", "route", "bee"};
        for (int slot = 0; slot < upgrades.length; slot++) {
            verifyName(new ItemStack(ColonyContent.upgrade(slot)), "item.resourcefulbees.colony_" + upgrades[slot] + "_upgrade.name");
        }

        int checked = 0;
        for (Item item : ForgeRegistries.ITEMS) {
            if (item == BeeContainers.jar() || !ResourcefulBees.MOD_ID.equals(item.getRegistryName().getResourceDomain())) continue;
            ItemStack stack = new ItemStack(item);
            String key = item.getUnlocalizedName(stack);
            // These are the items vulnerable to the vanilla double-lookup bug.
            if (!I18n.canTranslate(key) || !I18n.canTranslate(key + ".name")) continue;
            verifyName(stack, key + ".name");
            ++checked;
        }
        require(checked > 10, "Expected the actual Forge client language to have loaded the paired item keys");
        FMLLog.log.info("[item names smoke] Verified beeswax, colony controller and three upgrades; audited {} paired item name keys", checked);
    }

    private static void verifyName(ItemStack stack, String key) {
        require(!stack.isEmpty() && I18n.canTranslate(key), "Missing item name: " + key);
        String expected = I18n.translateToLocal(key);
        String display = stack.getDisplayName();
        require(expected.equals(display), stack.getItem().getRegistryName() + ": expected " + expected + ", observed " + display);
    }
}
