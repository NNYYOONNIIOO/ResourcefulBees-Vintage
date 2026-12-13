package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouseTop;
import net.minecraft.block.Block;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeHouseContent {
    public static final BlockBeeHouseTop ROOF = new BlockBeeHouseTop();

    private BeeHouseContent() {}

    @SubscribeEvent public static void register(RegistryEvent.Register<Block> event) {
        ROOF.setRegistryName(PortContent.id("beehouse_top")).setUnlocalizedName("resourcefulbees.beehouse_top");
        event.getRegistry().register(ROOF);
    }
}
