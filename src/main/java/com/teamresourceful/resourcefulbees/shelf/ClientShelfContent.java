package com.teamresourceful.resourcefulbees.shelf;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.ShelfContent;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.statemap.StateMap;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class ClientShelfContent {
    private ClientShelfContent() {}

    @SubscribeEvent public static void models(ModelRegistryEvent event) {
        ModelLoader.setCustomStateMapper(ShelfContent.SHELF,
                new StateMap.Builder().ignore(BlockWaxedShelf.WATERLOGGED).build());
        ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(ShelfContent.SHELF), 0,
                new ModelResourceLocation(ShelfContent.ID, "inventory"));
        ClientRegistry.bindTileEntitySpecialRenderer(TileWaxedShelf.class, new RenderWaxedShelf());
    }
}
