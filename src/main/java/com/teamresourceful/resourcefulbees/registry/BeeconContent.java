package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beecon.BlockBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeconContent {
    public static final BlockBeecon BEECON = new BlockBeecon();

    private BeeconContent() {}

    public static void registerTile() { GameRegistry.registerTileEntity(TileBeecon.class, PortContent.id("ender_beecon")); }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        BEECON.setRegistryName(PortContent.id("ender_beecon")).setUnlocalizedName("resourcefulbees.ender_beecon");
        event.getRegistry().register(BEECON);
        WaterloggedBlockApi.registerRenderedBlock(BEECON);
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(BEECON).setRegistryName(BEECON.getRegistryName()));
    }
}
