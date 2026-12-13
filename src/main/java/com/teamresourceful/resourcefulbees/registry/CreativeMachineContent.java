package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.creative.BlockCreativeMachine;
import com.teamresourceful.resourcefulbees.creative.TileAccelerator;
import com.teamresourceful.resourcefulbees.creative.TileCreativeGenerator;
import net.minecraft.block.Block;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

/** The 26.3 registry defines both of these as command-placeable blocks without item forms. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class CreativeMachineContent {
    public static final Block GENERATOR = new BlockCreativeMachine(TileCreativeGenerator::new);
    public static final Block ACCELERATOR = new BlockCreativeMachine(TileAccelerator::new);

    private CreativeMachineContent() {}

    public static void registerTiles() {
        GameRegistry.registerTileEntity(TileCreativeGenerator.class, PortContent.id("creative_gen"));
        GameRegistry.registerTileEntity(TileAccelerator.class, PortContent.id("accelerator"));
    }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        event.getRegistry().registerAll(named(GENERATOR, "creative_gen"), named(ACCELERATOR, "accelerator"));
    }

    private static Block named(Block block, String path) {
        return block.setRegistryName(PortContent.id(path)).setUnlocalizedName("resourcefulbees." + path);
    }
}
