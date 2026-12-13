package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Read-only display data, never used for production or exposed as a mutable FluidStack. */
public final class FlowHiveDisplay {
    public final ResourceLocation id;
    public final Set<ResourceLocation> bees;
    private final FluidStack output;

    FlowHiveDisplay(ResourceLocation id, Set<ResourceLocation> bees, FluidStack output) {
        this.id = id;
        this.bees = Collections.unmodifiableSet(new LinkedHashSet<>(bees));
        this.output = output.copy();
    }

    public FluidStack output() { return output.copy(); }

    static List<FlowHiveDisplay> from(FlowHiveRecipes.Snapshot recipes) {
        List<FlowHiveDisplay> rows = new ArrayList<>();
        for (FlowHiveRecipes.Recipe rule : recipes.recipes()) {
            FluidStack output = rule.outputStack();
            if (output != null && !rule.bees.isEmpty()) rows.add(new FlowHiveDisplay(rule.id, rule.bees, output));
        }
        return Collections.unmodifiableList(rows);
    }
}
