package com.teamresourceful.resourcefulbees.breeder;

import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Objects;

/** One positive-weight child of a decoded breeder recipe. Safe to hand to a remote display adapter. */
public final class BreederDisplay {
    public final ResourceLocation recipe;
    public final Parent first;
    public final Parent second;
    /** Required in 1.12 even when the recipe omits "optional"; consumed on success. */
    public final ResolvedIngredient extra;
    /** Actual releasable jar species, not a recipe's decorative entity hint. */
    @Nullable public final ResourceLocation childBee;
    /** Optional child JSON "entity" declaration, independent of the emitted stack and childBee. */
    @Nullable public final ResourceLocation childDisplayEntity;
    public final double weight;
    public final double totalWeight;
    /** Configured second roll, conditional on selection; not the selection share. */
    public final double chance;
    private final ItemStack child;

    public BreederDisplay(ResourceLocation recipe, Parent first, Parent second, ResolvedIngredient extra,
                          ItemStack child, @Nullable ResourceLocation childBee, double weight, double totalWeight, double chance) {
        this(recipe, first, second, extra, child, childBee, weight, totalWeight, chance, null);
    }

    public BreederDisplay(ResourceLocation recipe, Parent first, Parent second, ResolvedIngredient extra,
                          ItemStack child, @Nullable ResourceLocation childBee, double weight, double totalWeight, double chance,
                          @Nullable ResourceLocation childDisplayEntity) {
        if (child.isEmpty() || child.getCount() != 1 || extra.amount != 1
                || !Double.isFinite(totalWeight) || !(weight > 0 && weight <= totalWeight) || !(chance >= 0 && chance <= 1)) {
            throw new IllegalArgumentException("Invalid breeder display row: " + recipe);
        }
        this.recipe = Objects.requireNonNull(recipe, "recipe");
        this.first = Objects.requireNonNull(first, "first");
        this.second = Objects.requireNonNull(second, "second");
        this.extra = extra;
        this.child = child.copy();
        this.childBee = childBee;
        this.childDisplayEntity = childDisplayEntity;
        this.weight = weight;
        this.totalWeight = totalWeight;
        this.chance = chance;
    }

    public ItemStack child() { return child.copy(); }

    public double selectionShare() { return weight / totalWeight; }

    public static final class Parent {
        /** Not consumed; a captured-bee exemplar is a type-only preview. */
        public final ResolvedIngredient jar;
        /** Consumes feed.amount on success; zero still requires one matching item to be present. */
        public final ResolvedIngredient feed;
        /** Optional parent JSON "displayEntity" declaration, independent of jar matching. */
        @Nullable public final ResourceLocation displayEntity;
        private final ItemStack returnItem;

        /** returnItem is empty, or already sized to the amount actually returned on success. */
        public Parent(ResolvedIngredient jar, ResolvedIngredient feed, ItemStack returnItem) {
            this(jar, feed, returnItem, null);
        }

        public Parent(ResolvedIngredient jar, ResolvedIngredient feed, ItemStack returnItem,
                      @Nullable ResourceLocation displayEntity) {
            if (jar.amount != 1 || (!returnItem.isEmpty() && returnItem.getCount() != feed.amount)) {
                throw new IllegalArgumentException("Invalid breeder parent display");
            }
            this.jar = jar;
            this.feed = feed;
            this.returnItem = returnItem.copy();
            this.displayEntity = displayEntity;
        }

        public ItemStack returnItem() { return returnItem.copy(); }
    }
}
