package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IGuiIngredientGroup;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.IRecipeCategory;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

final class HiveCategory implements IRecipeCategory<HiveRecipe> {
    static final String UID = ResourcefulBees.MOD_ID + ":hive";
    private static final int WIDTH = 160;
    private static final int HEIGHT = 26;
    private static final ResourceLocation TEXTURE = PortContent.id("textures/gui/jei/honeycomb.png");
    private final IDrawable bounds;
    private final IDrawable icon;

    HiveCategory(IGuiHelper gui) {
        bounds = gui.createBlankDrawable(WIDTH, HEIGHT);
        icon = gui.createDrawableIngredient(new ItemStack(PortContent.nest(NestMaterial.OAK, HiveTier.ONE)));
    }

    static IDrawable rowBackground(IGuiHelper gui, boolean apiary) {
        return gui.createDrawable(TEXTURE, 0, apiary ? HEIGHT : 0, WIDTH, HEIGHT);
    }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format("gui.resourcefulbees.jei.category.hive"); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return bounds; }
    @Override public IDrawable getIcon() { return icon; }

    @Override public void setRecipe(IRecipeLayout layout, HiveRecipe recipe, IIngredients ingredients) {
        IGuiIngredientGroup<EntityIngredient> bees = layout.getIngredientsGroup(JEICompat.ENTITY);
        bees.init(0, true, 11, 3);
        bees.set(ingredients);

        IGuiItemStackGroup items = layout.getItemStacks();
        items.init(0, true, 62, 4); // One pixel of JEI 4 item padding.
        items.init(1, false, 138, 4);
        items.set(ingredients);
    }
}
