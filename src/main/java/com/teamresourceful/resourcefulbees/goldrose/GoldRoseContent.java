package com.teamresourceful.resourcefulbees.goldrose;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.terraingen.DecorateBiomeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class GoldRoseContent {
    static final ResourceLocation ID = new ResourceLocation(ResourcefulBees.MOD_ID, "gold_rose_bush");
    static final BlockGoldRoseBush BLOCK = new BlockGoldRoseBush();

    private GoldRoseContent() {}

    @SubscribeEvent
    public static void registerBlock(RegistryEvent.Register<Block> event) {
        BLOCK.setRegistryName(ID).setUnlocalizedName("resourcefulbees.gold_rose_bush");
        event.getRegistry().register(BLOCK);
    }

    @SubscribeEvent
    public static void registerItem(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemGoldRoseBush(BLOCK).setRegistryName(ID));
    }

    @SubscribeEvent
    public static void decorate(DecorateBiomeEvent.Post event) {
        if (event.getWorld().isRemote) return;
        // The pinned FFD's modern generators call vanilla decoration inside their legacy-height scope.
        try (FFDHeightHooks.WorldgenHeightScope ignored = FFDHeightHooks.enterExtendedWorldgenHeight()) {
            GoldRoseGeneration.generate(event.getWorld(), event.getChunkPos(),
                    GoldRoseGeneration.randomFor(event.getWorld().getSeed(), event.getChunkPos()));
        }
    }

    @Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
    public static final class ClientModels {
        private ClientModels() {}

        @SubscribeEvent
        public static void register(ModelRegistryEvent event) {
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(BLOCK), 0, new ModelResourceLocation(ID, "inventory"));
        }
    }
}
