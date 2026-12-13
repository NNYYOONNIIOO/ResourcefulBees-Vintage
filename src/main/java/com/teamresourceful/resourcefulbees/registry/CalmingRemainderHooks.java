package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.data.BrewingRecipeRuntime;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityBrewingStand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.common.brewing.IBrewingRecipe;
import net.minecraftforge.fml.common.FMLCommonHandler;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** The native stand owns preview, events, consumption and the first nonempty Forge result. */
public final class CalmingRemainderHooks {
    private static final int REAGENT_SLOT = 3;
    private static final Map<TileEntityBrewingStand, ResourceLocation> LAST_RECIPE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<StandCall> ACTIVE = new ThreadLocal<>();

    private CalmingRemainderHooks() {}

    public static boolean canBrew(NonNullList<ItemStack> stacks, ItemStack reagent, int[] outputSlots, TileEntityBrewingStand stand) {
        StandCall previous = ACTIVE.get();
        ACTIVE.set(new StandCall(stacks, reagent, stand, false));
        try {
            return BrewingRecipeRegistry.canBrew(stacks, reagent, outputSlots);
        } finally {
            restore(previous);
        }
    }

    /** Called once, after Forge Pre and before the native shrink. */
    public static ItemStack brewAndCapture(NonNullList<ItemStack> stacks, ItemStack reagent, int[] outputSlots, TileEntityBrewingStand stand) {
        StandCall previous = ACTIVE.get();
        StandCall applied = new StandCall(stacks, reagent, stand, !reagent.isEmpty() && reagent.getCount() == 1);
        ACTIVE.set(applied);
        try {
            BrewingRecipeRegistry.brewPotions(stacks, reagent, outputSlots);
        } finally {
            restore(previous);
        }
        if (!applied.won || !isOriginalSingleton(stacks, reagent)) return ItemStack.EMPTY;

        Item item = reagent.getItem();
        if (!item.hasContainerItem(reagent)) return ItemStack.EMPTY;
        ItemStack saved = item.getContainerItem(reagent);
        return !saved.isEmpty() && isOriginalSingleton(stacks, reagent) ? saved.copy() : ItemStack.EMPTY;
    }

    /** Interpose on the real Forge receiver, without a second recipe lookup or nested hint/ownership reports. */
    public static ItemStack dispatchAndObserve(IBrewingRecipe recipe, ItemStack input, ItemStack reagent) {
        StandCall scope = ACTIVE.get();
        if (scope == null) return recipe.getOutput(input, reagent);
        boolean inside = scope.insideRecipe;
        boolean wasDirect = scope.directAdapter;
        boolean direct = !inside && reagent == scope.reagent && CalmingContent.ownsBrewingRecipe(recipe);
        scope.insideRecipe = true;
        scope.directAdapter = direct;
        try {
            ItemStack result = recipe.getOutput(input, reagent);
            if (direct && scope.captureRemainder && !result.isEmpty()) scope.won = true;
            return result;
        } finally {
            scope.insideRecipe = inside;
            scope.directAdapter = wasDirect;
        }
    }

    static ItemStack brewingOutput(ItemStack input, ItemStack reagent) {
        StandCall scope = ACTIVE.get();
        boolean standLookup = scope != null && scope.directAdapter;
        if (standLookup) {
            // Forge also visits slot 4 for other recipes. Only the three bottle slots belong to RB data brewing.
            if (input != scope.stacks.get(0) && input != scope.stacks.get(1) && input != scope.stacks.get(2)) return ItemStack.EMPTY;
        } else if (!FMLCommonHandler.instance().getEffectiveSide().isServer()) {
            // The client receives admission and display data, not server match predicates.
            return ItemStack.EMPTY;
        }
        ResourceLocation hint = standLookup ? LAST_RECIPE.get(scope.stand) : null;
        BrewingRecipeRuntime.Match match = BrewingRecipeRuntime.server().lookup(input, reagent, hint);
        if (match == null) return ItemStack.EMPTY;
        if (standLookup) LAST_RECIPE.put(scope.stand, match.id);
        return match.output;
    }

    /** Use the existing slot-3 write; never replace a nonempty stock remainder. */
    public static ItemStack preferSavedRemainder(ItemStack stock, ItemStack saved) {
        return stock.isEmpty() && !saved.isEmpty() ? saved : stock;
    }

    private static boolean isOriginalSingleton(NonNullList<ItemStack> stacks, ItemStack reagent) {
        return stacks.get(REAGENT_SLOT) == reagent && !reagent.isEmpty() && reagent.getCount() == 1;
    }

    private static void restore(StandCall previous) {
        if (previous == null) ACTIVE.remove();
        else ACTIVE.set(previous);
    }

    private static final class StandCall {
        final NonNullList<ItemStack> stacks;
        final ItemStack reagent;
        final TileEntityBrewingStand stand;
        final boolean captureRemainder;
        boolean insideRecipe;
        boolean directAdapter;
        boolean won;

        StandCall(NonNullList<ItemStack> stacks, ItemStack reagent, TileEntityBrewingStand stand, boolean captureRemainder) {
            this.stacks = stacks;
            this.reagent = reagent;
            this.stand = stand;
            this.captureRemainder = captureRemainder;
        }
    }
}
