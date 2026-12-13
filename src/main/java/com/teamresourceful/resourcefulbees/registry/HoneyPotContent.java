package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import net.minecraft.block.Block;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.oredict.OreDictionary;
import xy177.farmersfuturedelight.common.registry.FFDItems;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HoneyPotContent {
    public static final BlockHoneyPot POT = new BlockHoneyPot();
    public static final ItemHoneyDipper DIPPER = new ItemHoneyDipper();

    private HoneyPotContent() {}

    public static void registerTile() { GameRegistry.registerTileEntity(TileHoneyPot.class, PortContent.id("honey_pot")); }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        POT.setRegistryName(PortContent.id("honey_pot")).setUnlocalizedName("resourcefulbees.honey_pot");
        event.getRegistry().register(POT);
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        DIPPER.setRegistryName(PortContent.id("honey_dipper")).setUnlocalizedName("resourcefulbees.honey_dipper").setCreativeTab(CreativeTabs.TOOLS);
        event.getRegistry().registerAll(new ItemBlock(POT).setRegistryName(POT.getRegistryName()), DIPPER);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void honeyBottles(RegistryEvent.Register<Item> event) {
        ItemStack normal = FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE);
        if (!normal.isEmpty()) OreDictionary.registerOre("bottleHoney", normal);
        for (HoneyContent.Variant variant : HoneyContent.variants()) {
            if (variant.definition != null) OreDictionary.registerOre("bottleHoney", variant.bottle());
        }
    }
}
