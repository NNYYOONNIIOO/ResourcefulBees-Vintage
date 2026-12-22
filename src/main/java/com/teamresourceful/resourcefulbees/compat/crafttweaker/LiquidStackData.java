package com.teamresourceful.resourcefulbees.compat.crafttweaker;

import crafttweaker.annotations.ZenRegister;
import crafttweaker.api.data.DataString;
import crafttweaker.api.data.IData;
import crafttweaker.api.liquid.ILiquidStack;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import stanhebben.zenscript.annotations.ZenCaster;
import stanhebben.zenscript.annotations.ZenExpansion;

/** Allow bracket expressions in nested IData literals; the recipe tuple supplies the amount. */
@ZenRegister
@ZenExpansion("crafttweaker.liquid.ILiquidStack")
public final class LiquidStackData {
    private LiquidStackData() {}

    @ZenCaster
    public static IData asData(ILiquidStack stack) {
        String name = stack.getName();
        if ("honey".equals(name)) return new DataString("resourcefulbees:honey_fluid_source");
        Fluid fluid = FluidRegistry.getFluid(name);
        if (fluid == null) throw new IllegalArgumentException("Unknown Forge fluid: " + name);
        return new DataString(name.contains(":") ? name : FluidRegistry.getDefaultFluidName(fluid));
    }
}
