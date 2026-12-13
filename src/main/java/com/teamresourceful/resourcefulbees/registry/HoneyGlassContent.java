package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyGlass;
import com.teamresourceful.resourcefulbees.item.ItemPlayerHoneyGlass;
import net.minecraft.block.Block;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.oredict.OreDictionary;
import xy177.farmersfuturedelight.common.registry.FFDItems;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HoneyGlassContent {
    public static final BlockHoneyGlass BEES = new BlockHoneyGlass(true);
    public static final BlockHoneyGlass PLAYERS = new BlockHoneyGlass(false);

    private HoneyGlassContent() {}

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        event.getRegistry().registerAll(named(BEES, "honey_glass"), named(PLAYERS, "honey_glass_player"));
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(BEES).setRegistryName(BEES.getRegistryName()));
        event.getRegistry().register(new ItemPlayerHoneyGlass(PLAYERS).setRegistryName(PLAYERS.getRegistryName()));
    }

    public static void registerIngredients() {
        // The fixed c:glass_blocks tag: clear glass, all 16 stained variants and FFD's modern tinted glass.
        String tag = "blockResourcefulHoneyGlassIngredient";
        OreDictionary.registerOre(tag, Blocks.GLASS);
        for (int color = 0; color < 16; color++) OreDictionary.registerOre(tag, new ItemStack(Blocks.STAINED_GLASS, 1, color));
        ItemStack tinted = FFDItems.effectiveStack(FFDItems.TINTED_GLASS);
        if (!tinted.isEmpty()) OreDictionary.registerOre(tag, tinted);
    }

    private static Block named(Block block, String id) {
        return block.setRegistryName(PortContent.id(id)).setUnlocalizedName("resourcefulbees." + id)
                .setCreativeTab(CreativeTabs.BUILDING_BLOCKS);
    }
}
