package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.generator.BlockHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.item.LegacyNamedItem;
import net.minecraft.block.Block;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.oredict.OreDictionary;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class GeneratorContent {
    public static final BlockHoneyGenerator GENERATOR = new BlockHoneyGenerator();
    private static final String[] UPGRADE_IDS = {"honey_cap_upgrade", "energy_cap_upgrade", "energy_xfer_upgrade", "energy_fill_upgrade"};
    private static final Item[] UPGRADES = new Item[4];

    private GeneratorContent() {}

    public static Item upgrade(int slot) { return UPGRADES[slot]; }
    public static void registerTile() { GameRegistry.registerTileEntity(TileHoneyGenerator.class, PortContent.id("honey_generator")); }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        GENERATOR.setRegistryName(PortContent.id("honey_generator")).setUnlocalizedName("resourcefulbees.honey_generator");
        event.getRegistry().register(GENERATOR);
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(GENERATOR).setRegistryName(GENERATOR.getRegistryName()));
        for (int i = 0; i < UPGRADES.length; i++) {
            String name = UPGRADE_IDS[i];
            Item item = new LegacyNamedItem().setMaxStackSize(PortConfig.honeyGenerator.upgradeStackLimit).setCreativeTab(CreativeTabs.REDSTONE)
                    .setRegistryName(PortContent.id(name)).setUnlocalizedName("resourcefulbees." + name);
            UPGRADES[i] = item;
            event.getRegistry().register(item);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void recipeTags(RegistryEvent.Register<Item> event) {
        for (HoneyContent.Variant variant : HoneyContent.variants()) {
            if (variant.bucket() != null) OreDictionary.registerOre("bucketHoney", variant.bucket());
        }
    }
}
