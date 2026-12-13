package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemModelMesher;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;

import java.nio.file.Files;
import java.nio.file.Paths;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class CustomCombChecks {
    private CustomCombChecks() {}

    static void verify(Minecraft client) {
        require(Files.isRegularFile(Paths.get("config", "resourcefulbees", "honeycombs", "Coal.json")), "No generated default comb JSON");
        ResourceLocation id = new ResourceLocation("smokepack", "orchard/third_party_honeycomb");
        Item item = ForgeRegistries.ITEMS.getValue(id);
        require(item != null && id.equals(item.getRegistryName()) && !(item instanceof ItemFood)
                        && !ForgeRegistries.BLOCKS.containsKey(new ResourceLocation("smokepack", "orchard/third_party_honeycomb_block")),
                "Wrong external comb ID or unwanted food/block form");
        ItemStack stack = new ItemStack(item);
        ItemModelMesher models = client.getRenderItem().getItemModelMesher();
        require(models.getItemModel(stack) != models.getModelManager().getMissingModel() && item.hasEffect(stack)
                        && client.getItemColors().colorMultiplier(stack, 0) == 0xA24D37,
                "Unbaked or untinted external glint comb");
        require(OreDictionary.containsMatch(false, OreDictionary.getOres("itemHoneycomb"), stack), "External comb is not in the honeycomb tag projection");
        ResourceLocation variation = BeeContent.definition(new ResourceLocation("smokepack", "orchard/third_party_bee"))
                .honeycomb().orElseThrow(() -> new IllegalStateException("Missing external bee variation"));
        require(variation.equals(new ResourceLocation("smokepack", "orchard/late_summer")), "Bee linked a filename rather than a variation");
        output(PortContent.nestOutput(variation, HiveTier.ONE), item, 1);
        output(PortContent.nestOutput(variation, HiveTier.TWO), Items.COAL, 3);
        output(PortContent.nestOutput(variation, HiveTier.FOUR), Items.COAL, 3);
        output(PortContent.apiaryOutput(variation, ApiaryTier.ONE), item, ApiaryTier.ONE.quantity());
        output(PortContent.apiaryOutput(variation, ApiaryTier.TWO), item, ApiaryTier.ONE.quantity());
        output(PortContent.apiaryOutput(variation, ApiaryTier.FOUR), Items.GOLD_INGOT, 7);
        ResourceLocation spare = new ResourceLocation("smokepack", "orchard/spare");
        output(PortContent.nestOutput(spare, HiveTier.ONE), Items.IRON_INGOT, 1);
        output(PortContent.apiaryOutput(spare, ApiaryTier.FOUR), Item.getItemFromBlock(Blocks.IRON_BLOCK), ApiaryTier.FOUR.quantity());
        FMLLog.log.info("[custom comb smoke] Verified external item, model/tint/glint, two variants and hive/apiary outputs");
    }

    private static void output(ItemStack stack, Item item, int count) {
        require(!stack.isEmpty() && stack.getItem() == item && stack.getCount() == count, "Incorrect honeycomb output " + stack);
    }
}
