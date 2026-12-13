package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IGuiFluidStackGroup;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;


final class SolidificationCategory implements IRecipeCategory<SolidificationCategory.Recipe> {
    static final String UID = "resourcefulbees:solidification";
    private static final ResourceLocation TEXTURE = new ResourceLocation("resourcefulbees", "textures/gui/jei/solidification.png");

    private final IDrawable background;
    private final IDrawable icon;

    SolidificationCategory(IGuiHelper gui) {
        background = gui.createDrawable(TEXTURE, 0, 0, 46, 61);
        icon = gui.createDrawableIngredient(catalyst());
    }

    static ItemStack catalyst() { return new ItemStack(SolidificationContent.CHAMBER); }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format("gui.resourcefulbees.jei.category.solidification"); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return background; }
    @Override public IDrawable getIcon() { return icon; }

    @Override public void setRecipe(IRecipeLayout layout, Recipe recipe, IIngredients ingredients) {
        IGuiFluidStackGroup fluids = layout.getFluidStacks();
        fluids.init(0, true, 1, 1, 16, 16, recipe.amount, false, null);
        fluids.set(ingredients);

        IGuiItemStackGroup items = layout.getItemStacks();
        // JEI 4 ItemStack slots add one pixel of padding to the visible (29, 44) origin.
        items.init(0, false, 28, 43);
        items.set(ingredients);
    }

    /** Display of a prepared recipe, including the already resolved output (e.g. FFD honey block). */
    static final class Recipe implements IRecipeWrapper {
        private final MachineJeiFluids inputs;
        private final int amount;
        private final ItemStack result;

        Recipe(MachineDisplays.Solidification value) {
            this.inputs = new MachineJeiFluids(value.fluids, value.amount);
            this.amount = value.amount;
            this.result = value.result();
        }

        @Override public void getIngredients(IIngredients ingredients) {
            inputs.setInput(ingredients);
            ingredients.setOutput(VanillaTypes.ITEM, result.copy());
        }
    }
}
