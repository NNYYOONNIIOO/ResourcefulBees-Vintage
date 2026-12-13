package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;
import java.util.Random;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.*;

public class BeeFamiliesTest {
    private final BundledDefaults defaults = BundledDefaults.load();

    public BeeFamiliesTest() throws IOException { }

    @Test
    public void stockCrossSpeciesPairIsUnorderedAndChanceIsSeparateFromWeight() {
        BeeFamilies families = load(() -> new Rolls(0.0D, 0.9D));
        ResourceLocation wither = id("wither_bee"), ender = id("ender_bee");
        assertTrue(families.canBreed(wither, ender));
        assertTrue(families.canBreed(ender, wither));
        assertFalse(families.canBreed(ender, id("coal_bee")));
        assertFalse(families.canBreed(id("netherite_bee"), id("netherite_bee")));
        BeeFamilies.Offspring chosen = families.choose(ender, wither).get();
        assertEquals(id("dragon_bee"), chosen.definition().id());
        assertEquals(chosen, families.choose(wither, ender).get());
        assertTrue(chosen.hatches(at(0.25F)));
        assertFalse(chosen.hatches(at(Math.nextUp(0.25F))));
    }

    @Test
    public void bothEquallyWeightedBeeperChildrenCanBePicked() {
        BeeFamilies families = load(() -> new Rolls(0.0D, 0.499D, 0.5D, 0.999D));
        ResourceLocation beeper = id("beeper_bee");
        ResourceLocation first = families.choose(beeper, beeper).get().definition().id();
        assertEquals(first, families.choose(beeper, beeper).get().definition().id());
        ResourceLocation second = families.choose(beeper, beeper).get().definition().id();
        assertEquals(second, families.choose(beeper, beeper).get().definition().id());
        assertEquals(Stream.of(beeper, id("courier_bee")).collect(Collectors.toSet()),
                Stream.of(first, second).collect(Collectors.toSet()));
    }

    @Test
    public void eachPairOwnsItsRollsAndTheReversedPairContinuesTheSameSequence() {
        Rolls shared = new Rolls(0.0D, Math.nextDown(0.25D), 0.25D, Math.nextDown(1.0D));
        Rolls other = new Rolls(0.75D);
        Queue<Random> sources = new ArrayDeque<>(Arrays.asList(shared, other));
        BeeFamilies families = new BeeFamilies(Arrays.asList(bee("a"), bee("b"), bee("c"),
                bee("first", family("a", "b", 1.0D, 0.0D)),
                bee("second", family("b", "a", 3.0D, 1.0D)),
                bee("single", family("a", "c", 7.0D, 1.0D))), sources::remove);
        assertTrue(sources.isEmpty());
        assertChild(families, "a", "b", "first");
        assertFalse(families.choose(id("b"), id("c")).isPresent());
        assertChild(families, "a", "c", "single");
        assertChild(families, "b", "a", "first");
        assertChild(families, "b", "a", "second");
        assertChild(families, "a", "b", "second");
        assertEquals(4, shared.used);
        assertEquals(1, other.used); // Even a singleton consumes its own pool's draw.
    }

    @Test
    public void roundedCumulativeKeyKeepsTheLaterChildAndUsesAStrictBoundary() {
        Rolls rolls = new Rolls(0.0D, Math.nextDown(0.5D), 0.5D);
        BeeFamilies families = new BeeFamilies(Arrays.asList(bee("a"), bee("b"),
                bee("before", family("a", "b", 1.0D, 1.0D)),
                bee("same_cutoff", family("b", "a", 0x1.0p-54, 1.0D)),
                bee("after", family("a", "b", 1.0D, 1.0D))), () -> rolls);
        assertChild(families, "a", "b", "same_cutoff");
        assertChild(families, "a", "b", "same_cutoff");
        assertChild(families, "a", "b", "after");
    }

    @Test
    public void registeredZeroWeightAndMissingParentsAreNotTheSameAsValidOutputs() {
        BeeFamilies families = new BeeFamilies(Arrays.asList(bee("a"), bee("b"), bee("c"),
                bee("zero", family("a", "b", 0.0D, 1.0D), family("a", "c", 0.0D, 1.0D)),
                bee("positive", family("c", "a", 3.0D, 1.0D)),
                bee("unregistered", family("b", "missing", 1.0D, 1.0D))), () -> new Rolls(0.0D));
        assertTrue(families.canBreed(id("a"), id("b")));
        assertFalse(families.choose(id("b"), id("a")).isPresent());
        assertFalse(families.canBreed(id("b"), id("missing")));
        assertFalse(families.choose(id("b"), id("missing")).isPresent());
        assertChild(families, "a", "c", "positive");
    }

    @Test
    public void overflowDoesNotSelectAFallbackChild() {
        BeeFamilies families = new BeeFamilies(Arrays.asList(bee("a"), bee("b"),
                bee("first", family("a", "b", Double.MAX_VALUE, 1.0D)),
                bee("second", family("a", "b", Double.MAX_VALUE, 1.0D))), () -> new Rolls(0.0D, 0.5D));
        assertTrue(families.canBreed(id("a"), id("b")));
        assertFalse(families.choose(id("a"), id("b")).isPresent());
        assertFalse(families.choose(id("b"), id("a")).isPresent());
    }

    @Test
    public void chanceIsInclusiveAndComparesADoubleChanceAgainstAWorldFloat() {
        BeeFamilies families = new BeeFamilies(Arrays.asList(bee("a"), bee("b"), bee("c"),
                bee("zero", family("a", "b", 1.0D, 0.0D)),
                bee("near_half", family("a", "c", 1.0D, Math.nextDown(0.5D)))), () -> new Rolls(0.0D));
        BeeFamilies.Offspring zero = families.choose(id("a"), id("b")).get();
        assertTrue(zero.hatches(at(0.0F)));
        assertFalse(zero.hatches(at(0x1.0p-24F)));
        BeeFamilies.Offspring nearHalf = families.choose(id("a"), id("c")).get();
        assertTrue(nearHalf.hatches(at(Math.nextDown(0.5F))));
        assertFalse(nearHalf.hatches(at(0.5F)));
    }

    private BeeFamilies load(Supplier<Random> random) {
        return new BeeFamilies(defaults.ids(BundledDefaults.Kind.BEE).stream()
                .map(id -> BeeDefinition.load(defaults, id)).collect(Collectors.toList()), random);
    }

    private BeeDefinition bee(String name, JsonObject... families) {
        JsonArray choices = new JsonArray();
        for (JsonObject family : families) choices.add(family);
        JsonObject breeding = new JsonObject();
        breeding.add("families", choices);
        JsonObject raw = new JsonObject();
        raw.add("resourcefulbees:breeding/v1", breeding);
        return BeeDefinition.decode(defaults, id(name), raw);
    }

    private static JsonObject family(String first, String second, double weight, double chance) {
        JsonObject raw = new JsonObject();
        raw.addProperty("parent1", id(first).toString());
        raw.addProperty("parent2", id(second).toString());
        raw.addProperty("weight", weight);
        raw.addProperty("chance", chance);
        return raw;
    }

    private static void assertChild(BeeFamilies families, String first, String second, String expected) {
        assertEquals(id(expected), families.choose(id(first), id(second)).get().definition().id());
    }

    private static Random at(float value) {
        return new Random(0) {
            @Override public double nextDouble() { throw new AssertionError("hatch must draw a float"); }
            @Override public float nextFloat() { return value; }
        };
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }

    private static final class Rolls extends Random {
        private final double[] values;
        private int used;

        private Rolls(double... values) {
            super(0);
            this.values = values;
        }

        @Override public double nextDouble() {
            assertTrue("unexpected pool draw", used < values.length);
            return values[used++];
        }

        @Override public float nextFloat() { throw new AssertionError("selection must draw a double"); }
    }
}
