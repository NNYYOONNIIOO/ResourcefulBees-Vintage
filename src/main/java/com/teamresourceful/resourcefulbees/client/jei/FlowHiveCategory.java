package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IGuiFluidStackGroup;
import mezz.jei.api.gui.IGuiIngredientGroup;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.IRecipeCategory;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

final class FlowHiveCategory implements IRecipeCategory<FlowHiveRecipe> {
    static final String UID = ResourcefulBees.MOD_ID + ":flow_hive";
    private final IDrawable background;
    private final IDrawable icon;

    FlowHiveCategory(IGuiHelper gui) {
        background = gui.createDrawable(new ResourceLocation(ResourcefulBees.MOD_ID, "textures/gui/jei/honeycomb.png"),
                0, 52, 160, 26);
        icon = gui.createDrawableIngredient(hive());
    }

    static ItemStack hive() { return new ItemStack(FlowHiveContent.FLOW_HIVE); }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format("gui.resourcefulbees.jei.category.flowhive"); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return background; }
    @Override public IDrawable getIcon() { return icon; }

    @Override public void setRecipe(IRecipeLayout layout, FlowHiveRecipe recipe, IIngredients ingredients) {
        IGuiIngredientGroup<EntityIngredient> entities = layout.getIngredientsGroup(JEICompat.ENTITY);
        entities.init(0, true, 11, 3);
        entities.set(ingredients);

        IGuiItemStackGroup items = layout.getItemStacks();
        items.init(0, true, 62, 4); // JEI 4 adds its own one-pixel item padding.
        items.set(ingredients);

        IGuiFluidStackGroup fluids = layout.getFluidStacks();
        fluids.init(0, false, 139, 5, 16, 16, recipe.fluidAmount(), false, null);
        fluids.set(ingredients);
    }
}
