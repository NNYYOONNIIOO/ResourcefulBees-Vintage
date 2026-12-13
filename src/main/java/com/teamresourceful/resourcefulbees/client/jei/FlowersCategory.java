package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IGuiFluidStackGroup;
import mezz.jei.api.gui.IGuiIngredientGroup;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeCategory;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

final class FlowersCategory implements IRecipeCategory<FlowersRecipe> {
    static final String UID = ResourcefulBees.MOD_ID + ":bee_pollination_flowers";
    private static final int SLOT_X = 41;
    private static final int BEE_Y = 10;
    private static final int FLOWER_Y = 55;

    private final IDrawable background;
    private final IDrawable icon;

    FlowersCategory(IGuiHelper gui) {
        background = gui.createDrawable(new ResourceLocation(ResourcefulBees.MOD_ID, "textures/gui/jei/flowers.png"),
                0, 0, 100, 75);
        Item rose = ForgeRegistries.ITEMS.getValue(new ResourceLocation(ResourcefulBees.MOD_ID, "gold_rose_bush"));
        icon = gui.createDrawableIngredient(new ItemStack(rose));
    }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format("gui.resourcefulbees.jei.category.bee_pollination_flowers"); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return background; }
    @Override public IDrawable getIcon() { return icon; }

    @Override
    public void setRecipe(IRecipeLayout layout, FlowersRecipe recipe, IIngredients ingredients) {
        IGuiIngredientGroup<EntityIngredient> entities = layout.getIngredientsGroup(JEICompat.ENTITY);
        entities.init(0, true, SLOT_X, BEE_Y);
        if (ingredients.getInputs(JEICompat.ENTITY).size() > 1) entities.init(1, true, SLOT_X, FLOWER_Y);
        entities.set(ingredients);

        if (!ingredients.getInputs(VanillaTypes.ITEM).isEmpty()) {
            IGuiItemStackGroup flowers = layout.getItemStacks();
            flowers.init(0, true, SLOT_X - 1, FLOWER_Y - 1); // JEI 4 puts one pixel of padding around items.
            flowers.set(ingredients);
        } else if (!ingredients.getInputs(VanillaTypes.FLUID).isEmpty()) {
            IGuiFluidStackGroup flowers = layout.getFluidStacks();
            flowers.init(0, true, SLOT_X, FLOWER_Y, 16, 16, Fluid.BUCKET_VOLUME, false, null);
            flowers.set(ingredients);
        }
    }
}
