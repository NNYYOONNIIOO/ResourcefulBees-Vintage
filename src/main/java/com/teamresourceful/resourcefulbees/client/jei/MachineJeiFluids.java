package com.teamresourceful.resourcefulbees.client.jei;

import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** One input slot cycling through the decoded Forge fluids, not an item or bucket substitute. */
final class MachineJeiFluids {
    private final List<FluidStack> alternatives;

    MachineJeiFluids(Collection<Fluid> fluids, int amount) {
        alternatives = fluids.stream().sorted(Comparator.comparing(Fluid::getName))
                .map(fluid -> new FluidStack(fluid, amount)).collect(Collectors.toList());
    }

    void setInput(IIngredients ingredients) {
        List<FluidStack> copies = alternatives.stream().map(FluidStack::copy).collect(Collectors.toList());
        ingredients.setInputLists(VanillaTypes.FLUID, Collections.singletonList(copies));
    }
}
