package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.item.LegacyNamedItem;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.lang.reflect.Field;
import java.util.Arrays;

/** Adds the original sherds without re-registering or replacing Farmer's Future Delight's pot. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class PotteryContent {
    public static final Item BEE = sherd("bee");
    public static final Item HONEYCOMB = sherd("honeycomb");

    private PotteryContent() {}

    private static Item sherd(String pattern) {
        return new LegacyNamedItem().setRegistryName(PortContent.id(pattern + "_pottery_sherd"))
                .setUnlocalizedName(ResourcefulBees.MOD_ID + "." + pattern + "_pottery_sherd").setCreativeTab(CreativeTabs.MATERIALS);
    }

    @SubscribeEvent public static void register(RegistryEvent.Register<Item> event) {
        event.getRegistry().registerAll(BEE, HONEYCOMB);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void extendFfdDecorations(RegistryEvent.Register<IRecipe> event) {
        if (!FFDItems.isItemRegistered(FFDItems.DECORATED_POT)) return;
        // Forge fires ModelRegistryEvent before recipe registration; FFD's model scan assumes all
        // sherds in this array use its namespace. Append after that scan, but before FFD's normal-
        // priority recipe listener snapshots the array into RecipeDecoratedPot's Ingredient.
        Item[] original = FFDItems.POTTERY_SHERDS;
        if (FFDItems.isPotterySherd(BEE) && FFDItems.isPotterySherd(HONEYCOMB)) return;
        Item[] combined = Arrays.copyOf(original, original.length + 2);
        combined[original.length] = BEE;
        combined[original.length + 1] = HONEYCOMB;
        try {
            // javac sees the untransformed final third-party field. Forge's FMLAT removes final on launch.
            Field list = FFDItems.class.getField("POTTERY_SHERDS");
            list.set(null, combined);
        } catch (ReflectiveOperationException invalid) {
            throw new IllegalStateException("The FFD pottery access transformer did not apply (verified against 1.7.1)", invalid);
        }
    }
}
