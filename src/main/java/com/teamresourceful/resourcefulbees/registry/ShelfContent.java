package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf;
import com.teamresourceful.resourcefulbees.shelf.TileWaxedShelf;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class ShelfContent {
    public static final ResourceLocation ID = new ResourceLocation(ResourcefulBees.MOD_ID, "waxed_shelf");
    public static final BlockWaxedShelf SHELF = new BlockWaxedShelf();

    private ShelfContent() {}

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        SHELF.setRegistryName(ID).setUnlocalizedName("resourcefulbees.waxed_shelf");
        event.getRegistry().register(SHELF);
        GameRegistry.registerTileEntity(TileWaxedShelf.class, ID);
        WaterloggedBlockApi.registerRenderedBlock(SHELF);
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        // The pinned mod registers a block item, but no crafting recipe or creative-tab entry.
        event.getRegistry().register(new ItemBlock(SHELF).setRegistryName(ID));
    }

    @SubscribeEvent public static void fuel(FurnaceFuelBurnTimeEvent event) {
        Item item = event.getItemStack().getItem();
        if (item instanceof ItemBlock && ((ItemBlock) item).getBlock() == SHELF) event.setBurnTime(0);
    }
}
