package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.flowhive.BlockFlowHive;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.oredict.OreDictionary;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class FlowHiveContent {
    public static final BlockFlowHive FLOW_HIVE = new BlockFlowHive();
    private FlowHiveContent() {}

    public static void registerTile() { GameRegistry.registerTileEntity(TileFlowHive.class, PortContent.id("flow_hive")); }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        FLOW_HIVE.setRegistryName(PortContent.id("flow_hive")).setUnlocalizedName("resourcefulbees.flow_hive");
        event.getRegistry().register(FLOW_HIVE);
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(FLOW_HIVE).setRegistryName(FLOW_HIVE.getRegistryName()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void nestTag(RegistryEvent.Register<Item> event) {
        PortContent.nests().stream().filter(block -> block.tier() == HiveTier.TWO)
                .forEach(block -> OreDictionary.registerOre("blockResourcefulTierTwoNest", block));
    }
}
