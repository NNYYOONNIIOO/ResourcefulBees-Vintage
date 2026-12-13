package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IGuiIngredientGroup;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeCategory;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;

import java.util.List;

final class BreedingCategory implements IRecipeCategory<BreedingRecipe> {
    static final String UID = ResourcefulBees.MOD_ID + ":breeding";
    private static final String TOOLTIP = "gui.resourcefulbees.jei.breeding.tooltip.";
    private final IDrawable background;
    private final IDrawable icon;

    BreedingCategory(IGuiHelper gui) {
        background = gui.createDrawable(new ResourceLocation(ResourcefulBees.MOD_ID, "textures/gui/jei/breeding.png"),
                0, 0, 150, 118);
        icon = gui.createDrawableIngredient(new ItemStack(BreederContent.BREEDER));
    }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format("gui.resourcefulbees.jei.category.breeding"); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return background; }
    @Override public IDrawable getIcon() { return icon; }

    @Override public void setRecipe(IRecipeLayout layout, BreedingRecipe recipe, IIngredients ingredients) {
        IGuiItemStackGroup items = layout.getItemStacks();
        List<List<ItemStack>> inputs = ingredients.getInputs(VanillaTypes.ITEM);
        // Assign by slot instead of JEI 4's sequential set(IIngredients): an absent parent
        // must not shift the later inputs, and must not create a hoverable ingredient.
        itemSlot(items, 0, true, 0, 10, inputs.get(0));
        itemSlot(items, 1, true, 0, 28, inputs.get(1));
        itemSlot(items, 2, true, 0, 82, inputs.get(2));
        itemSlot(items, 3, true, 0, 100, inputs.get(3));
        itemSlot(items, 4, true, 63, 55, inputs.get(4));
        itemSlot(items, 5, false, 123, 55, ingredients.getOutputs(VanillaTypes.ITEM).get(0));
        items.addTooltipCallback((slot, input, stack, tooltips) -> itemHint(recipe.row, slot, tooltips));

        IGuiIngredientGroup<EntityIngredient> bees = layout.getIngredientsGroup(JEICompat.ENTITY);
        List<List<EntityIngredient>> parents = ingredients.getInputs(JEICompat.ENTITY);
        List<List<EntityIngredient>> children = ingredients.getOutputs(JEICompat.ENTITY);
        entitySlot(bees, 0, true, 22, 20, parents.get(0));
        entitySlot(bees, 1, true, 22, 92, parents.get(1));
        if (!children.isEmpty()) entitySlot(bees, 2, false, 124, 33, children.get(0));
        bees.addTooltipCallback((slot, input, bee, tooltips) -> {
            if (slot == 2) chanceHint(recipe.row, tooltips);
        });
    }

    private static void itemSlot(IGuiItemStackGroup group, int index, boolean input, int x, int y, List<ItemStack> stacks) {
        if (stacks.isEmpty()) return;
        // The JEI 4 item renderer adds one pixel of padding; the entity renderer does not.
        group.init(index, input, x, y);
        group.set(index, stacks);
    }

    private static void entitySlot(IGuiIngredientGroup<EntityIngredient> group, int index, boolean input, int x, int y,
                                   List<EntityIngredient> entries) {
        if (entries.isEmpty()) return;
        group.init(index, input, x, y);
        group.set(index, entries);
    }

    private static void itemHint(BreedingView.Row row, int slot, List<String> tooltip) {
        switch (slot) {
            case 1: feedHint(tooltip, row.first); break;
            case 3: feedHint(tooltip, row.second); break;
            case 4: consumeHint(tooltip, row.optional, 1); break;
            case 5: chanceHint(row, tooltip); break;
            default: break;
        }
    }

    private static void feedHint(List<String> tooltip, BreedingView.Parent parent) {
        consumeHint(tooltip, parent.feed, parent.amount);
        if (!parent.returnItem.isEmpty()) {
            line(tooltip, "returns", parent.amount, parent.returnItem.getDisplayName());
        }
    }

    private static void consumeHint(List<String> tooltip, BreedingView.Input source, int amount) {
        if (!source.capturedBees.isEmpty()) line(tooltip, "captured_bee_preview");
        if (amount == 0) {
            if (source.acceptsBothJars) line(tooltip, "either_jar");
            line(tooltip, "not_consumed");
        } else {
            if (source.acceptsBothJars) line(tooltip, "either_jar_consumed");
            line(tooltip, "consumes", amount);
        }
    }

    private static void chanceHint(BreedingView.Row row, List<String> tooltip) {
        line(tooltip, "selection_weight", number(row.weight), number(row.totalWeight), number(100 * row.selectionShare()));
        line(tooltip, "chance_after_selection", number(100 * row.chance));
    }

    private static String number(double value) {
        String number = Double.toString(value);
        return number.endsWith(".0") ? number.substring(0, number.length() - 2) : number;
    }

    private static void line(List<String> tooltip, String key, Object... args) {
        tooltip.add(TextFormatting.GRAY + I18n.format(TOOLTIP + key, args));
    }
}
