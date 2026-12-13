package com.teamresourceful.resourcefulbees.data;

import net.minecraft.util.ResourceLocation;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/** A family is declared by its child, not its parents; parent order has no effect. */
public final class BeeFamilies {
    private final Map<List<ResourceLocation>, Pool> pairs = new LinkedHashMap<>();

    public BeeFamilies(Collection<BeeDefinition> bees) {
        this(bees, Random::new);
    }

    BeeFamilies(Collection<BeeDefinition> bees, Supplier<Random> randomFactory) {
        Set<ResourceLocation> species = new HashSet<>();
        bees.forEach(bee -> species.add(bee.id()));
        for (BeeDefinition bee : bees) {
            for (BeeDefinition.Family family : bee.families()) {
                if (!species.contains(family.first()) || !species.contains(family.second())) continue;
                // A valid declaration creates the pair even when its weight contributes no entry.
                pairs.computeIfAbsent(pair(family.first(), family.second()), key -> new Pool(randomFactory.get()))
                        .add(new Offspring(bee, family.weight(), family.chance()));
            }
        }
    }

    public boolean canBreed(ResourceLocation first, ResourceLocation second) { return pairs.containsKey(pair(first, second)); }

    public Optional<Offspring> choose(ResourceLocation first, ResourceLocation second) {
        Pool pool = pairs.get(pair(first, second));
        return pool == null ? Optional.empty() : pool.choose();
    }

    private static List<ResourceLocation> pair(ResourceLocation first, ResourceLocation second) {
        return first.compareTo(second) <= 0 ? Arrays.asList(first, second) : Arrays.asList(second, first);
    }

    /** The pinned registry owns one Java RNG and cumulative weight table per unordered pair. */
    private static final class Pool {
        private final NavigableMap<Double, Offspring> cutoffs = new TreeMap<>();
        private final Random random;
        private double total;

        private Pool(Random random) { this.random = random; }

        private void add(Offspring child) {
            if (child.weight <= 0.0D) return;
            total += child.weight;
            // ResourcefulLib stores cumulative keys and replaces an equal key (e.g. after rounding).
            cutoffs.put(Math.min(total, Double.MAX_VALUE), child);
        }

        private Optional<Offspring> choose() {
            Map.Entry<Double, Offspring> entry = cutoffs.higherEntry(random.nextDouble() * total);
            // No child is selectable from an empty/overflowed table. Do not take a fallback child.
            return entry == null ? Optional.empty() : Optional.of(entry.getValue());
        }
    }

    public static final class Offspring {
        private final BeeDefinition definition;
        private final double weight;
        private final double chance;

        private Offspring(BeeDefinition definition, double weight, double chance) {
            this.definition = definition;
            this.weight = weight;
            this.chance = chance;
        }

        public BeeDefinition definition() { return definition; }

        /** This second roll comes from the world, as a float, after the breeding event. */
        public boolean hatches(Random random) { return chance >= random.nextFloat(); }
    }
}
