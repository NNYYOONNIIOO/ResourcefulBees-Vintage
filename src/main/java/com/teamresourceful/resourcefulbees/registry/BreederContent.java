package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.breeder.BlockBreeder;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.item.LegacyNamedItem;
import net.minecraft.block.Block;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BreederContent {
    public static final BlockBreeder BREEDER = new BlockBreeder();
    public static final Item TIME_UPGRADE = new LegacyNamedItem().setMaxStackSize(8).setCreativeTab(CreativeTabs.MATERIALS);

    private BreederContent() {}

    public static void registerTile() { GameRegistry.registerTileEntity(TileBreeder.class, PortContent.id("breeder")); }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        BREEDER.setRegistryName(PortContent.id("breeder")).setUnlocalizedName("resourcefulbees.breeder");
        event.getRegistry().register(BREEDER);
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        TIME_UPGRADE.setRegistryName(PortContent.id("breed_time_upgrade")).setUnlocalizedName("resourcefulbees.breed_time_upgrade");
        event.getRegistry().registerAll(new ItemBlock(BREEDER).setRegistryName(BREEDER.getRegistryName()), TIME_UPGRADE);
    }
}
