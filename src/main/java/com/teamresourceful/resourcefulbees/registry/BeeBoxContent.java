package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beebox.BlockBeeBox;
import com.teamresourceful.resourcefulbees.beebox.TileBeeBox;
import com.teamresourceful.resourcefulbees.item.ItemBeeBox;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeBoxContent {
    public static final BlockBeeBox REUSABLE = new BlockBeeBox(false);
    public static final BlockBeeBox TEMPORARY = new BlockBeeBox(true);

    private BeeBoxContent() {}

    public static void registerTile() { GameRegistry.registerTileEntity(TileBeeBox.class, PortContent.id("bee_box")); }

    @SubscribeEvent public static void registerBlocks(RegistryEvent.Register<Block> event) {
        REUSABLE.setRegistryName(PortContent.id("bee_box")).setUnlocalizedName("resourcefulbees.bee_box");
        TEMPORARY.setRegistryName(PortContent.id("bee_box_temp")).setUnlocalizedName("resourcefulbees.bee_box_temp");
        event.getRegistry().registerAll(REUSABLE, TEMPORARY);
    }

    @SubscribeEvent public static void registerItems(RegistryEvent.Register<Item> event) {
        event.getRegistry().registerAll(new ItemBeeBox(REUSABLE, false).setRegistryName(REUSABLE.getRegistryName()),
                new ItemBeeBox(TEMPORARY, true).setRegistryName(TEMPORARY.getRegistryName()));
    }
}
