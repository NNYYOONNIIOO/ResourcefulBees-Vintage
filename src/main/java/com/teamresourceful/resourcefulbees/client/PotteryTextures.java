package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.PotteryContent;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.client.render.RenderDecoratedPot;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.lang.reflect.Field;
import java.util.Map;

/** Keep the FFD pot model and wobble; allow a Resourceful Bees sprite on each of its existing faces. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class PotteryTextures {
    private PotteryTextures() {}

    @SubscribeEvent public static void register(ModelRegistryEvent event) {
        for (Item item : new Item[]{PotteryContent.BEE, PotteryContent.HONEYCOMB}) {
            ModelLoader.setCustomModelResourceLocation(item, 0, new ModelResourceLocation(item.getRegistryName(), "inventory"));
        }
        if (!FFDItems.isItemRegistered(FFDItems.DECORATED_POT)) return;
        Map<Item, ResourceLocation> patterns = patterns();
        patterns.put(PotteryContent.BEE, pattern("bee"));
        patterns.put(PotteryContent.HONEYCOMB, pattern("honeycomb"));
    }

    private static ResourceLocation pattern(String name) {
        return PortContent.id("textures/entity/decorated_pot/" + name + "_pottery_pattern.png");
    }

    @SuppressWarnings("unchecked")
    private static Map<Item, ResourceLocation> patterns() {
        try {
            Field field = RenderDecoratedPot.class.getDeclaredField("PATTERNS");
            field.setAccessible(true);
            return (Map<Item, ResourceLocation>) field.get(null);
        } catch (ReflectiveOperationException invalid) {
            throw new IllegalStateException("FFD decorated pot pattern cache is unavailable (verified against 1.7.1)", invalid);
        }
    }
}
