package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;

import javax.annotation.Nullable;

/** Namespaced 26.3 fluid IDs bound to the corresponding Forge 1.12 fluid, if present. */
public final class LegacyFluidIds {
    static final ResourceLocation EMPTY = new ResourceLocation("minecraft", "empty");

    private LegacyFluidIds() {}

    /** Upgrade old machine/courier saves without registering a second JEI fluid. */
    public static NBTTagCompound migrateHoney(NBTTagCompound stack) {
        if (!"resourcefulbees_honey".equals(stack.getString("FluidName"))) return stack;
        NBTTagCompound migrated = stack.copy();
        migrated.setString("FluidName", "honey");
        return migrated;
    }

    static boolean isRegistered(ResourceLocation id) { return EMPTY.equals(id) || resolve(id) != null; }

    @Nullable public static Fluid resolve(ResourceLocation id) {
        Fluid fluid = HoneyContent.fromUpstream(id);
        if (fluid != null) return fluid;
        if (id.getResourceDomain().equals("minecraft")) {
            switch (id.getResourcePath()) {
                case "water": case "flowing_water": return FluidRegistry.WATER;
                case "lava": case "flowing_lava": return FluidRegistry.LAVA;
                default: break;
            }
        }
        fluid = FluidRegistry.getFluid(id.toString());
        if (fluid != null) return fluid;
        fluid = FluidRegistry.getFluid(id.getResourcePath());
        // Forge also has short global names; do not match a fluid in the wrong namespace.
        return fluid != null && id.toString().equals(FluidRegistry.getDefaultFluidName(fluid)) ? fluid : null;
    }
}
