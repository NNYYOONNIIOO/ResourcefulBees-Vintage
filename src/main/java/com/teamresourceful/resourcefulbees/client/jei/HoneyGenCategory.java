package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IDrawableAnimated;
import mezz.jei.api.gui.IDrawableStatic;
import mezz.jei.api.gui.IGuiFluidStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalLong;

final class HoneyGenCategory implements IRecipeCategory<HoneyGenCategory.Recipe> {
    static final String UID = "resourcefulbees:honey_gen";
    private static final ResourceLocation TEXTURE = new ResourceLocation("resourcefulbees", "textures/gui/jei/honey_gen.png");
    private static final String TOOLTIP = "gui.resourcefulbees.jei.category.generator.";
    private static final int ENERGY_X = 80;
    private static final int FRAME_Y = 3;
    private static final int FRAME_HEIGHT = 56;
    private static final int ENERGY_WIDTH = 14;

    private final IDrawable background, icon, tank, tankOverlay, energyFrame, energyBar;

    HoneyGenCategory(IGuiHelper gui) {
        background = gui.createBlankDrawable(120, 60);
        icon = gui.createDrawableIngredient(catalyst());
        tank = gui.createDrawable(TEXTURE, 0, 0, 18, FRAME_HEIGHT);
        tankOverlay = gui.createDrawable(TEXTURE, 44, 0, 18, FRAME_HEIGHT);
        energyFrame = gui.createDrawable(TEXTURE, 18, 0, ENERGY_WIDTH, FRAME_HEIGHT);
        IDrawableStatic bar = gui.createDrawable(TEXTURE, 32, 0, 12, 54);
        energyBar = gui.createAnimatedDrawable(bar, 400, IDrawableAnimated.StartDirection.BOTTOM, false);
    }

    static ItemStack catalyst() { return new ItemStack(GeneratorContent.GENERATOR); }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format("gui.resourcefulbees.honey_generator"); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return background; }
    @Override public IDrawable getIcon() { return icon; }

    @Override public void drawExtras(Minecraft minecraft) {
        tank.draw(minecraft, 20, FRAME_Y);
        energyFrame.draw(minecraft, ENERGY_X, FRAME_Y);
        energyBar.draw(minecraft, ENERGY_X + 1, FRAME_Y + 1);
    }

    @Override public void setRecipe(IRecipeLayout layout, Recipe recipe, IIngredients ingredients) {
        IGuiFluidStackGroup fluids = layout.getFluidStacks();
        fluids.init(0, true, 21, 4, 16, 54, Fluid.BUCKET_VOLUME, false, tankOverlay);
        fluids.addTooltipCallback((slot, input, stack, tooltip) -> tooltip.add(I18n.format(TOOLTIP + "drain_rate", recipe.drain)));
        fluids.set(ingredients);
    }

    /** Base per-tick rates from a prepared fuel, not the stats of a particular upgraded tile. */
    static final class Recipe implements IRecipeWrapper {
        private final MachineJeiFluids inputs;
        private final int energy, drain;

        Recipe(MachineDisplays.HoneyFuel value) {
            this.inputs = new MachineJeiFluids(value.fluids, value.drain);
            this.energy = value.energy;
            this.drain = value.drain;
        }

        @Override public void getIngredients(IIngredients ingredients) { inputs.setInput(ingredients); }

        OptionalLong energyPerBucket() {
            // The original truncates to whole ticks. A zero-drain fuel has no finite bucket yield.
            return drain == 0 ? OptionalLong.empty() : OptionalLong.of((long) (Fluid.BUCKET_VOLUME / drain) * energy);
        }

        @Override public List<String> getTooltipStrings(int mouseX, int mouseY) {
            if (mouseX < ENERGY_X || mouseX > ENERGY_X + ENERGY_WIDTH || mouseY < FRAME_Y || mouseY > FRAME_Y + FRAME_HEIGHT) {
                return Collections.emptyList();
            }
            List<String> tooltip = new ArrayList<>(2);
            energyPerBucket().ifPresent(rf -> tooltip.add(I18n.format(TOOLTIP + "energy", rf)));
            tooltip.add(I18n.format(TOOLTIP + "fill_rate", energy));
            return tooltip;
        }
    }
}
