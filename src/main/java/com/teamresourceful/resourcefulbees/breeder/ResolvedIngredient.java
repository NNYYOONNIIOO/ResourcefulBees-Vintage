package com.teamresourceful.resourcefulbees.breeder;

import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/** A finite, already-resolved set of display alternatives. Not a machine matcher. */
public final class ResolvedIngredient {
    public enum JarMatch {
        NONE,
        /** An ordinary item alternative: empty, type-only, and captured jars all work. */
        ANY_JAR,
        /** Requires captured entity data and one specific species. */
        EXACT_CAPTURE,
        /** Requires captured entity data, with no species restriction. */
        ANY_CAPTURE
    }

    /** Recipe amount; for a zero-cost feed the matching exemplars still have count one. */
    public final int amount;
    public final JarMatch jarMatch;
    /** Server-resolved species for capture-only alternatives, in display order. */
    public final List<ResourceLocation> capturedBees;
    private final List<ItemStack> stacks;

    public ResolvedIngredient(int amount, Collection<ItemStack> stacks, JarMatch jarMatch,
                              Collection<ResourceLocation> capturedBees) {
        if (amount < 0 || amount > 64) throw new IllegalArgumentException("Invalid breeder input amount: " + amount);
        this.amount = amount;
        this.jarMatch = Objects.requireNonNull(jarMatch, "jarMatch");
        this.capturedBees = Collections.unmodifiableList(new ArrayList<>(new LinkedHashSet<>(capturedBees)));
        if (this.capturedBees.contains(null) || (!requiresCapture() && !this.capturedBees.isEmpty())
                || (jarMatch == JarMatch.EXACT_CAPTURE && this.capturedBees.size() > 1)) {
            throw new IllegalArgumentException("Invalid breeder input species for " + jarMatch);
        }
        List<ItemStack> copies = new ArrayList<>(stacks.size());
        int count = exampleCount(amount);
        for (ItemStack stack : stacks) {
            if (stack.isEmpty() || stack.getCount() != count) throw new IllegalArgumentException("Invalid breeder input stack");
            copies.add(stack.copy());
        }
        this.stacks = Collections.unmodifiableList(copies);
    }

    static int exampleCount(int amount) { return Math.max(1, amount); }

    public boolean requiresCapture() { return jarMatch == JarMatch.EXACT_CAPTURE || jarMatch == JarMatch.ANY_CAPTURE; }

    public boolean isEmpty() { return stacks.isEmpty(); }

    /** Copies include stack count, damage and NBT. A capture-only exemplar has no stored entity. */
    public List<ItemStack> stacks() {
        List<ItemStack> copies = new ArrayList<>(stacks.size());
        for (ItemStack stack : stacks) copies.add(stack.copy());
        return Collections.unmodifiableList(copies);
    }
}
