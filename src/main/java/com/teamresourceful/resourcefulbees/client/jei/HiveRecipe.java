package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.client.Minecraft;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class HiveRecipe implements IRecipeWrapper {
    final HiveView.Row row;
    private final IDrawable background;

    private HiveRecipe(HiveView.Row row, IDrawable background) {
        this.row = row;
        this.background = background;
    }

    static List<HiveRecipe> create(List<HiveDisplay> snapshot, HiveView.Stations stations, IGuiHelper gui) {
        IDrawable nest = HiveCategory.rowBackground(gui, false);
        IDrawable apiary = HiveCategory.rowBackground(gui, true);
        return HiveView.rows(snapshot, stations).stream()
                .map(row -> new HiveRecipe(row, row.apiary ? apiary : nest)).collect(Collectors.toList());
    }

    @Override public void getIngredients(IIngredients ingredients) {
        ingredients.setInput(JEICompat.ENTITY, new EntityIngredient(row.bee));
        ingredients.setInputLists(VanillaTypes.ITEM, Collections.singletonList(row.stations));
        ingredients.setOutput(VanillaTypes.ITEM, row.output);
    }

    @Override public void drawInfo(Minecraft mc, int width, int height, int mouseX, int mouseY) {
        // The two atlas rows are transparent. Draw only the correct one, not one on top of the other.
        background.draw(mc);
    }
}
