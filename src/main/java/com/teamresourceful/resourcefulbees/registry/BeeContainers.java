package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeContainers {
    private static ItemBeeJar jar;

    private BeeContainers() {}

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<Item> event) {
        jar = new ItemBeeJar();
        jar.setRegistryName(PortContent.id("bee_jar")).setUnlocalizedName("resourcefulbees.bee_jar").setCreativeTab(CreativeTabs.TOOLS);
        event.getRegistry().register(jar);
    }

    public static ItemBeeJar jar() { return jar; }
}
