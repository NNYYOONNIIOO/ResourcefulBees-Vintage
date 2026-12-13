package com.teamresourceful.resourcefulbees.centrifuge;

import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** Resolved recipe information for display, with no dependency on JEI, JSON, or the active recipe table. */
public final class CentrifugeDisplay {
    private final ResourceLocation id;
    private final List<ItemStack> inputs;
    private final List<Pool<ItemStack>> itemPools;
    private final List<Pool<FluidStack>> fluidPools;

    public CentrifugeDisplay(ResourceLocation id, List<ItemStack> inputs,
                             List<Pool<ItemStack>> itemPools, List<Pool<FluidStack>> fluidPools) {
        this.id = Objects.requireNonNull(id, "id");
        this.inputs = copyStacks(inputs, ItemStack::copy, stack -> !stack.isEmpty());
        this.itemPools = immutable(itemPools);
        this.fluidPools = immutable(fluidPools);
        if (this.inputs.isEmpty() || (this.itemPools.isEmpty() && this.fluidPools.isEmpty())
                || this.itemPools.size() > CentrifugeRecipe.POOL_LIMIT || this.fluidPools.size() > CentrifugeRecipe.POOL_LIMIT) {
            throw new IllegalArgumentException("Expected input and at least one output (at most three pools per kind) for " + id);
        }
    }

    public ResourceLocation id() { return id; }
    /** Each alternative includes the required input count. */
    public List<ItemStack> inputs() { return copyStacks(inputs, ItemStack::copy, stack -> !stack.isEmpty()); }
    /** The 26.3 JEI page only shows its first input holder. */
    public ItemStack previewInput() { return inputs.get(0).copy(); }
    public List<Pool<ItemStack>> itemPools() { return itemPools; }
    public List<Pool<FluidStack>> fluidPools() { return fluidPools; }

    private static <T> List<T> immutable(List<T> values) {
        List<T> result = new ArrayList<>(values.size());
        for (T value : values) result.add(Objects.requireNonNull(value));
        return Collections.unmodifiableList(result);
    }

    private static <T> List<T> copyStacks(List<T> source, UnaryOperator<T> copy, Predicate<T> valid) {
        List<T> result = new ArrayList<>(source.size());
        for (T stack : source) {
            if (!valid.test(Objects.requireNonNull(stack))) throw new IllegalArgumentException("Empty display stack");
            result.add(copy.apply(stack));
        }
        return Collections.unmodifiableList(result);
    }

    /** One independent pool roll. Entry weights are relative to other entries in this pool only. */
    public static final class Pool<T> {
        private final double chance;
        private final double total;
        private final List<T> stacks;
        private final List<Double> weights;
        private final UnaryOperator<T> copy;
        private final BiPredicate<T, T> sameOutcome;

        private Pool(double chance, List<T> stacks, List<Double> weights, UnaryOperator<T> copy,
                     Predicate<T> valid, BiPredicate<T, T> sameOutcome) {
            this.stacks = copyStacks(stacks, copy, valid);
            this.weights = immutable(weights);
            if (!(chance >= 0 && chance <= 1) || this.stacks.isEmpty() || this.stacks.size() != this.weights.size()) {
                throw new IllegalArgumentException("Invalid display pool chance or entries");
            }
            double total = 0;
            for (double weight : this.weights) {
                if (!(weight > 0) || !Double.isFinite(weight)) throw new IllegalArgumentException("Invalid display weight");
                total += weight;
            }
            if (!Double.isFinite(total)) throw new IllegalArgumentException("Invalid total display weight");
            this.total = total;
            this.chance = chance;
            this.copy = copy;
            this.sameOutcome = sameOutcome;
        }

        public static Pool<ItemStack> items(double chance, List<ItemStack> stacks, List<Double> weights) {
            return new Pool<>(chance, stacks, weights, ItemStack::copy, stack -> !stack.isEmpty(), ItemStack::areItemStacksEqual);
        }

        public static Pool<FluidStack> fluids(double chance, List<FluidStack> stacks, List<Double> weights) {
            return new Pool<>(chance, stacks, weights, FluidStack::copy, stack -> stack.amount > 0,
                    (a, b) -> a.amount == b.amount && a.isFluidEqual(b));
        }

        public double chance() { return chance; }
        public List<T> stacks() {
            List<T> result = new ArrayList<>(stacks.size());
            for (T stack : stacks) result.add(copy.apply(stack));
            return Collections.unmodifiableList(result);
        }
        /** Raw weights, in the same order as {@link #stacks()}. */
        public List<Double> weights() { return weights; }

        /** Conditional weight, or zero if the displayed stack is not an outcome of this pool. */
        public double weightOf(T stack) {
            double weight = 0;
            for (int i = 0; i < stacks.size(); i++) {
                if (sameOutcome.test(stacks.get(i), stack)) weight += weights.get(i);
            }
            return weight / total;
        }
    }
}
