package com.teamresourceful.resourcefulbees.hive;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.function.DoubleSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HiveHarvestTest {
    @Test public void bulkHarvestRollsOnceAfterFirstDropAndCopiesOnlyThatEntry() {
        Harvest hive = new Harvest("coal#3", "gold#1", "iron#2");
        hive.extract(false, true, () -> Math.nextDown(0.20D));
        assertEquals(Arrays.asList("drop coal#3", "roll", "copy coal#3", "drop one of coal#3", "drop gold#1", "drop iron#2"), hive.trace);
        assertTrue(hive.queue.isEmpty());
    }

    @Test public void exactlyTwentyPercentMissesAndLaterEntriesDoNotRetry() {
        Harvest hive = new Harvest("coal", "gold");
        hive.extract(false, true, () -> 0.20D);
        assertEquals(Arrays.asList("drop coal", "roll", "drop gold"), hive.trace);
    }

    @Test public void ineligibleAndEmptyExtractionsDoNotConsumeBonusRandomness() {
        DoubleSupplier unexpected = () -> { throw new AssertionError("unexpected bonus draw"); };
        Harvest hive = new Harvest("coal");
        hive.extract(false, false, unexpected);
        assertTrue(hive.queue.isEmpty());
        hive.extract(true, true, unexpected);
        assertEquals(Collections.singletonList("drop coal"), hive.trace);
    }

    @Test public void eachScrapeGetsItsOwnRollAndNeitherBonusEntersTheQueue() {
        Harvest hive = new Harvest("coal", "gold", "iron");
        hive.extract(true, true, () -> 0.01D);
        assertEquals(Arrays.asList("gold", "iron"), new ArrayList<>(hive.queue));
        hive.extract(true, true, () -> 0.01D);
        assertEquals(Arrays.asList("drop coal", "roll", "copy coal", "drop one of coal",
                "drop gold", "roll", "copy gold", "drop one of gold"), hive.trace);
        assertEquals(Collections.singletonList("iron"), new ArrayList<>(hive.queue));
    }

    @Test public void rollUsesTheWorldDoubleAfterTheThreeBasePositionDoubles() {
        // Seed 6 wins at the donor position but loses before the drop or after Forge's three floats.
        Random world = new Random(6L);
        Random donor = new Random(6L);
        Harvest hive = new Harvest("coal", "gold");
        List<String> drops = new ArrayList<>();
        HiveHarvest.dropCombs(hive.queue, false, true, world::nextDouble, comb -> {
            for (int i = 0; i < 3; i++) HiveHarvest.dropOffset(world);
            drops.add(comb);
        }, comb -> "one " + comb);
        for (int i = 0; i < 10; i++) donor.nextDouble(); // Three positions, one roll, two more sets of positions.
        assertEquals(Arrays.asList("coal", "one coal", "gold"), drops);
        assertEquals(donor.nextLong(), world.nextLong());
    }

    private static final class Harvest {
        final Queue<String> queue = new ArrayDeque<>();
        final List<String> trace = new ArrayList<>();

        Harvest(String... combs) { queue.addAll(Arrays.asList(combs)); }

        void extract(boolean scrape, boolean resolve, DoubleSupplier random) {
            HiveHarvest.dropCombs(queue, scrape, resolve, () -> {
                trace.add("roll");
                return random.getAsDouble();
            }, comb -> trace.add("drop " + comb), comb -> {
                trace.add("copy " + comb);
                return "one of " + comb;
            });
        }
    }
}
