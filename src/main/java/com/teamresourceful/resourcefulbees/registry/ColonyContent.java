package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.logistics.BlockColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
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
public final class ColonyContent {
    public static final BlockColonyController CONTROLLER = new BlockColonyController();
    private static final String[] UPGRADES = {"colony_radius_upgrade", "colony_route_upgrade", "colony_bee_upgrade"};
    private static final Item[] ITEMS = new Item[UPGRADES.length];

    private ColonyContent() {}

    public static Item upgrade(int slot) { return ITEMS[slot]; }
    public static int upgradeCount() { return ITEMS.length; }
    public static void registerTile() { GameRegistry.registerTileEntity(TileColonyController.class, PortContent.id("colony_controller")); }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        CONTROLLER.setRegistryName(PortContent.id("colony_controller")).setUnlocalizedName("resourcefulbees.colony_controller");
        event.getRegistry().register(CONTROLLER);
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(CONTROLLER).setRegistryName(CONTROLLER.getRegistryName()));
        for (int i = 0; i < UPGRADES.length; ++i) {
            String name = UPGRADES[i];
            ITEMS[i] = new LegacyNamedItem().setMaxStackSize(TileColonyController.MAX_UPGRADES).setCreativeTab(CreativeTabs.REDSTONE)
                    .setRegistryName(PortContent.id(name)).setUnlocalizedName("resourcefulbees." + name);
            event.getRegistry().register(ITEMS[i]);
        }
    }
}
