package com.teamresourceful.resourcefulbees.beecon;

import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.potion.Potion;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The source stores the pair, not just the effect ID: one honey can offer multiple costs for the same potion. */
public final class BeeconEffect {
    public final Potion potion;
    public final float cost;

    BeeconEffect(Potion potion, float cost) {
        this.potion = potion;
        this.cost = cost;
    }

    static List<BeeconEffect> forFluid(@Nullable FluidStack fluid) {
        if (fluid == null) return Collections.emptyList();
        HoneyContent.Variant honey = HoneyTransfers.variant(fluid.getFluid());
        // Any stored fluid other than a custom honey uses the donor's Calming fallback.
        if (honey == null || honey.definition == null) {
            return Collections.singletonList(new BeeconEffect(CalmingContent.CALMING, 10F));
        }
        Set<BeeconEffect> result = new LinkedHashSet<>();
        for (HoneyDefinition.BeeconCost pair : honey.definition.liquid.beeconCosts) {
            Potion potion = Potion.REGISTRY.getObject(pair.effect);
            if (potion != null && Float.isFinite(pair.drainAmount)) result.add(new BeeconEffect(potion, pair.drainAmount));
        }
        return Collections.unmodifiableList(new ArrayList<>(result));
    }

    ResourceLocation id() { return potion.getRegistryName(); }

    @Override public boolean equals(Object other) {
        if (!(other instanceof BeeconEffect)) return false;
        BeeconEffect effect = (BeeconEffect) other;
        return potion == effect.potion && Float.compare(cost, effect.cost) == 0;
    }

    @Override public int hashCode() { return 31 * potion.hashCode() + Float.floatToIntBits(cost); }
}
