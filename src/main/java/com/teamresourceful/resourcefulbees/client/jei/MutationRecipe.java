package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.FluidStack;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import static com.teamresourceful.resourcefulbees.client.jei.MutationCategory.*;

final class MutationRecipe implements IRecipeWrapper {
    final MutationView.Row row;
    private final Art art;
    private final String inputPercent;
    private final String outputPercent;

    private MutationRecipe(MutationView.Row row, Art art) {
        this.row = row;
        this.art = art;
        inputPercent = percent(row.input.decoded.chance);
        outputPercent = percent(row.afterInput());
    }

    static List<MutationRecipe> create(List<MutationView.Row> rows, Art art) {
        // The Bee Box is an icon, not a catalyst. The 26.3 plugin has no Mutations catalyst.
        return rows.stream().map(row -> new MutationRecipe(row, art)).collect(Collectors.toList());
    }

    @Override public void getIngredients(IIngredients ingredients) {
        EntityIngredient bee = new EntityIngredient(row.bee);
        ingredients.setInputs(JEICompat.ENTITY, row.input.entity == null
                ? Collections.singletonList(bee) : Arrays.asList(bee, row.input.entity));
        if (row.output.entity != null) ingredients.setOutput(JEICompat.ENTITY, row.output.entity);

        ItemStack itemIn = row.input.itemStack(), itemOut = row.output.itemStack();
        if (!itemIn.isEmpty()) ingredients.setInput(VanillaTypes.ITEM, itemIn);
        if (!itemOut.isEmpty()) ingredients.setOutput(VanillaTypes.ITEM, itemOut);
        FluidStack fluidIn = row.input.fluidStack(), fluidOut = row.output.fluidStack();
        if (fluidIn != null) ingredients.setInput(VanillaTypes.FLUID, fluidIn);
        if (fluidOut != null) ingredients.setOutput(VanillaTypes.FLUID, fluidOut);
    }

    @Override public void drawInfo(Minecraft mc, int width, int height, int mouseX, int mouseY) {
        if (row.input.entity == null) art.slot.draw(mc, TARGET_X - 1, TARGET_Y - 1);
        if (row.output.entity == null) art.output.draw(mc, OUTPUT_X - 5, OUTPUT_Y - 5);
        if (!row.input.hasIngredient()) drawCentered(mc, "?", TARGET_X + 8, TARGET_Y + 4);
        if (!row.output.hasIngredient()) drawCentered(mc, "?", OUTPUT_X + 8, OUTPUT_Y + 4);
        if (row.afterInput() < 1D) {
            art.info.draw(mc, WEIGHT_X, WEIGHT_Y);
            drawCentered(mc, outputPercent, 76, 35);
        }
        if (row.input.decoded.chance < 1D) drawCentered(mc, inputPercent, 48, 66);
    }

    @Override public List<String> getTooltipStrings(int x, int y) {
        List<String> tooltip = new ArrayList<>();
        if (within(x, y, INFO_X, INFO_Y, 9, 9) || within(x, y, 65, 10, 16, 16)) {
            beeHint(tooltip);
        } else if (row.afterInput() < 1D && within(x, y, WEIGHT_X, WEIGHT_Y, 41, 9)) {
            resultChances(tooltip);
        } else if (row.input.decoded.chance < 1D && within(x, y, 30, 65, 36, 10)) {
            inputChance(tooltip);
        } else if (!row.input.hasIngredient() && within(x, y, TARGET_X, TARGET_Y, 16, 16)) {
            ingredientHint(true, tooltip);
        } else if (!row.output.hasIngredient() && within(x, y, OUTPUT_X, OUTPUT_Y, 16, 16)) {
            ingredientHint(false, tooltip);
        }
        return tooltip;
    }

    void beeHint(List<String> tooltip) {
        line(tooltip, "requires_nectar");
        line(tooltip, "limit", row.limit);
    }

    void ingredientHint(boolean input, List<String> tooltip) {
        MutationView.Action action = input ? row.input : row.output;
        ActionView decoded = action.decoded;
        if (!action.hasIngredient()) line(tooltip, "missing_preview", decoded.id);
        switch (decoded.type) {
            case BLOCK:
                if (!input) line(tooltip, "places_block");
                if (input && decoded.exactState) line(tooltip, "exact_stone");
                if (decoded.lootTable != null) line(tooltip, "loot_table", decoded.lootTable);
                break;
            case FLUID:
                boolean flowingHoney = decoded.state != null && decoded.state.getBlock() instanceof BlockHoneyLiquid
                        && decoded.state.getValue(BlockFluidBase.LEVEL) != 0;
                if (!input) line(tooltip, flowingHoney ? "places_flowing_fluid" : "places_fluid");
                else if (flowingHoney) line(tooltip, "flowing_fluid_only");
                else if (decoded.state != null && decoded.state.getBlock() == Blocks.WATER) line(tooltip, "water_source");
                else line(tooltip, "fluid_source_only");
                break;
            case ITEM:
                if (!input) line(tooltip, "drops_item");
                else if (decoded.itemPredicateCount == 0) line(tooltip, "empty_stack");
                else if (decoded.itemPredicateCount > 0) line(tooltip, "exact_stack", decoded.itemPredicateCount);
                else line(tooltip, "any_stack");
                break;
            case ENTITY:
                if (decoded.brownMooshroom) line(tooltip, "brown_mooshroom");
                NBTTagCompound state = decoded.entityData();
                if (state != null) tooltip.add(TextFormatting.DARK_PURPLE + (GuiScreen.isShiftKeyDown()
                        ? state.toString() : I18n.format("gui.resourcefulbees.jei.tooltip.show_nbt")));
                break;
        }
        if (input) {
            inputChance(tooltip);
            line(tooltip, "consumes_input");
        } else resultChances(tooltip);
    }

    private void inputChance(List<String> tooltip) { line(tooltip, "input_roll", inputPercent); }

    private void resultChances(List<String> tooltip) {
        line(tooltip, "weight", number(row.output.decoded.weight), number(row.totalWeight), percent(row.selectionShare()));
        line(tooltip, "chance_after_selection", percent(row.output.decoded.chance));
        line(tooltip, "combined_roll", outputPercent);
    }

    private static boolean within(int x, int y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    private static void drawCentered(Minecraft mc, String text, int x, int y) {
        mc.fontRenderer.drawString(text, x - mc.fontRenderer.getStringWidth(text) / 2, y, 0x808080);
    }

    private static String percent(double chance) {
        if (chance > 0D && chance < 0.0001D) return "<0.01%";
        if (chance < 1D && chance > 0.9999D) return ">99.99%";
        NumberFormat format = NumberFormat.getPercentInstance(Locale.ROOT);
        format.setMaximumFractionDigits(2);
        return format.format(chance);
    }

    private static String number(double weight) {
        String text = Double.toString(weight);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }

    private static void line(List<String> tooltip, String key, Object... args) {
        tooltip.add(TextFormatting.GRAY + I18n.format("gui.resourcefulbees.jei.mutation." + key, args));
    }

    static final class Art {
        final IDrawable slot;
        final IDrawable output;
        final IDrawable info;

        Art(IGuiHelper gui) {
            slot = gui.getSlotDrawable();
            output = MutationCategory.outputFrame(gui);
            info = MutationCategory.info(gui);
        }
    }
}
