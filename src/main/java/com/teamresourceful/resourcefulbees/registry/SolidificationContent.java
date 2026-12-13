package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.solidification.BlockSolidificationChamber;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.oredict.OreDictionary;
import xy177.farmersfuturedelight.common.registry.FFDItems;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class SolidificationContent {
    public static final BlockSolidificationChamber CHAMBER = new BlockSolidificationChamber();

    private SolidificationContent() {}

    public static void registerTile() { GameRegistry.registerTileEntity(TileSolidificationChamber.class, PortContent.id("solidification_chamber")); }

    public static void registerRecipeMaterials() {
        // The 26.3 tag contains exactly cobblestone, blackstone and cobbled deepslate.
        OreDictionary.registerOre("blockResourcefulStoneToolMaterial", Blocks.COBBLESTONE);
        for (Item item : new Item[]{FFDItems.BLACKSTONE, FFDItems.COBBLED_DEEPSLATE}) {
            ItemStack stack = FFDItems.effectiveStack(item);
            if (!stack.isEmpty()) OreDictionary.registerOre("blockResourcefulStoneToolMaterial", stack);
        }
    }

    @SubscribeEvent public static void registerBlock(RegistryEvent.Register<Block> event) {
        CHAMBER.setRegistryName(PortContent.id("solidification_chamber")).setUnlocalizedName("resourcefulbees.solidification_chamber");
        event.getRegistry().register(CHAMBER);
    }

    @SubscribeEvent public static void registerItem(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(CHAMBER).setRegistryName(CHAMBER.getRegistryName()));
    }
}
