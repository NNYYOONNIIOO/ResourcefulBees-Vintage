package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.centrifuge.BlockCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.BlockCentrifugeCrank;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifugeCrank;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class CentrifugeContent {
    public static final BlockCentrifuge CENTRIFUGE = new BlockCentrifuge();
    public static final BlockCentrifugeCrank CRANK = new BlockCentrifugeCrank();

    private CentrifugeContent() {}

    public static void registerTiles() {
        GameRegistry.registerTileEntity(TileCentrifuge.class, PortContent.id("centrifuge"));
        GameRegistry.registerTileEntity(TileCentrifugeCrank.class, PortContent.id("centrifuge_crank"));
    }

    @SubscribeEvent
    public static void registerBlocks(RegistryEvent.Register<Block> event) {
        CENTRIFUGE.setRegistryName(PortContent.id("centrifuge")).setUnlocalizedName("resourcefulbees.centrifuge");
        CRANK.setRegistryName(PortContent.id("centrifuge_crank")).setUnlocalizedName("resourcefulbees.centrifuge_crank");
        event.getRegistry().registerAll(CENTRIFUGE, CRANK);
    }

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<Item> event) {
        event.getRegistry().registerAll(new ItemBlock(CENTRIFUGE).setRegistryName(CENTRIFUGE.getRegistryName()),
                new ItemBlock(CRANK).setRegistryName(CRANK.getRegistryName()));
    }
}
