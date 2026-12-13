package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.init.Items;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLLog;

import java.util.List;

/** Client fixture uses the same catalog entries and details as the Beepedia screen. */
public final class BeepediaCatalogSmoke {
    private BeepediaCatalogSmoke() {}

    public static void verify() {
        checkIcon("sculk", "farmers_future_delight:sculk_catalyst");
        checkIcon("wither", "farmers_future_delight:wither_rose");
        checkIcon("spider", "minecraft:web");
        checkIcon("healer", "minecraft:speckled_melon");
        ItemStack defaultIcon = trait("archive_ward").icon;
        if (defaultIcon.getItem() != Items.NETHER_STAR) throw new IllegalStateException("Missing original trait icon default");
        if (BeeContent.devBeesEnabled()) {
            ItemStack bed = trait("kitten").icon;
            if (bed.getItem() != Items.BED || bed.getMetadata() != EnumDyeColor.RED.getMetadata()) {
                throw new IllegalStateException("Kitten's icon did not resolve to the red bed state");
            }
        }
        BeepediaCatalog.Entry bottle = find(BeepediaCatalog.Category.HONEY, "meadow_tea");
        if (bottle.icon.isEmpty() || bottle.honey == null || bottle.honey.definition == null
                || bottle.honey.definition.solid != null || bottle.honey.definition.liquid != null
                || bottle.honey.solidItem() != null || bottle.honey.bucket() != null) {
            throw new IllegalStateException("Bottle-only honey exposed an unavailable form");
        }
        FMLLog.log.info("[beepedia catalog smoke] Verified native FFD trait icons, legacy item aliases and bottle-only details");
    }

    public static void verifyReloaded(ResourceLocation id, ResourceLocation marker, boolean overlaid) {
        List<BeepediaCatalog.Entry> traits = BeepediaCatalog.entries(BeepediaCatalog.Category.TRAITS);
        BeepediaCatalog.Entry page = traits.stream().filter(entry -> id.equals(entry.id)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing reload fixture trait " + id));
        ResourceLocation expected = new ResourceLocation(overlaid ? "farmers_future_delight:sculk_catalyst" : "minecraft:shield");
        if (!expected.equals(page.icon.getItem().getRegistryName()) || overlaid != traits.stream().anyMatch(entry -> marker.equals(entry.id))) {
            throw new IllegalStateException("Beepedia did not use the server trait catalog: " + expected);
        }
    }

    private static BeepediaCatalog.Entry trait(String path) { return find(BeepediaCatalog.Category.TRAITS, path); }

    private static BeepediaCatalog.Entry find(BeepediaCatalog.Category category, String path) {
        ResourceLocation id = PortContent.id(path);
        return BeepediaCatalog.entries(category).stream().filter(entry -> entry.id.equals(id)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing Beepedia entry " + id));
    }

    private static void checkIcon(String name, String expectedId) {
        ItemStack icon = trait(name).icon;
        if (icon.isEmpty() || !new ResourceLocation(expectedId).equals(icon.getItem().getRegistryName())) {
            throw new IllegalStateException("Wrong Beepedia icon: " + name + " = " + icon + ", expected " + expectedId);
        }
    }
}
