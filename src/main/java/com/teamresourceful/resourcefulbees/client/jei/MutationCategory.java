package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IGuiFluidStackGroup;
import mezz.jei.api.gui.IGuiIngredientGroup;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.IRecipeCategory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;

final class MutationCategory implements IRecipeCategory<MutationRecipe> {
    static final String UID = ResourcefulBees.MOD_ID + ":mutation";
    static final int BEE_X = 17, BEE_Y = 8;
    static final int TARGET_X = 16, TARGET_Y = 53;
    static final int OUTPUT_X = 90, OUTPUT_Y = 48;
    static final int INFO_X = 63, INFO_Y = 8;
    static final int WEIGHT_X = 54, WEIGHT_Y = 34;
    private static final int TARGET_SLOT = 1, OUTPUT_SLOT = 2;
    private static final ResourceLocation ICONS = PortContent.id("textures/gui/jei/icons.png");
    private final IDrawable background;
    private final IDrawable icon;
    private final IDrawable hive;
    private final IDrawable info;

    MutationCategory(IGuiHelper gui) {
        background = gui.createDrawable(PortContent.id("textures/gui/jei/mutation.png"), 0, 0, 117, 75);
        icon = gui.createDrawableIngredient(new ItemStack(BeeBoxContent.REUSABLE));
        hive = gui.createDrawableIngredient(new ItemStack(PortContent.nest(NestMaterial.OAK, HiveTier.ONE)));
        info = info(gui);
    }

    static IDrawable info(IGuiHelper gui) { return gui.createDrawable(ICONS, 16, 0, 9, 9); }
    static IDrawable outputFrame(IGuiHelper gui) { return gui.createDrawable(ICONS, 25, 0, 26, 26); }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format("gui.resourcefulbees.jei.category.mutations"); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return background; }
    @Override public IDrawable getIcon() { return icon; }

    @Override public void drawExtras(Minecraft mc) {
        hive.draw(mc, 65, 10);
        info.draw(mc, INFO_X, INFO_Y);
    }

    @Override public void setRecipe(IRecipeLayout layout, MutationRecipe recipe, IIngredients ingredients) {
        IGuiIngredientGroup<EntityIngredient> entities = layout.getIngredientsGroup(JEICompat.ENTITY);
        entities.init(0, true, BEE_X, BEE_Y);
        entities.set(0, new EntityIngredient(recipe.row.bee));
        slot(layout, recipe.row.input, TARGET_SLOT, true, TARGET_X, TARGET_Y);
        slot(layout, recipe.row.output, OUTPUT_SLOT, false, OUTPUT_X, OUTPUT_Y);

        entities.addTooltipCallback((slot, input, entity, tooltip) -> {
            if (slot == 0) recipe.beeHint(tooltip);
            else recipe.ingredientHint(input, tooltip);
        });
        layout.getItemStacks().addTooltipCallback((slot, input, item, tooltip) -> recipe.ingredientHint(input, tooltip));
        layout.getFluidStacks().addTooltipCallback((slot, input, fluid, tooltip) -> recipe.ingredientHint(input, tooltip));
    }

    private static void slot(IRecipeLayout layout, MutationView.Action action, int slot, boolean input, int x, int y) {
        if (action.entity != null) {
            IGuiIngredientGroup<EntityIngredient> entities = layout.getIngredientsGroup(JEICompat.ENTITY);
            if (action.decoded.hasEntityVariant()) {
                entities.init(slot, input, new MutationEntityRenderer(action.decoded), x, y, 16, 16, 0, 0);
            } else {
                entities.init(slot, input, x, y);
            }
            entities.set(slot, action.entity);
            return;
        }
        FluidStack fluid = action.fluidStack();
        if (fluid != null) {
            IGuiFluidStackGroup fluids = layout.getFluidStacks();
            fluids.init(slot, input, x, y, 16, 16, Fluid.BUCKET_VOLUME, false, null);
            fluids.set(slot, fluid);
            return;
        }
        ItemStack stack = action.itemStack();
        if (!stack.isEmpty()) {
            IGuiItemStackGroup items = layout.getItemStacks();
            items.init(slot, input, x - 1, y - 1); // JEI 4 adds one pixel of item padding.
            items.set(slot, stack);
        }
    }
}
