package com.teamresourceful.resourcefulbees.hive;

import java.util.Queue;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.UnaryOperator;

/** The fixed donor supplies one first-party Resolve roll per tiered-hive extraction. */
final class HiveHarvest {
    private HiveHarvest() {}

    static <T> void dropCombs(Queue<T> queue, boolean scrape, boolean resolve, DoubleSupplier nextDouble,
                             Consumer<T> drop, UnaryOperator<T> copyOne) {
        boolean roll = resolve;
        while (!queue.isEmpty()) {
            T comb = queue.remove();
            drop.accept(comb);
            if (roll && nextDouble.getAsDouble() < 0.20D) drop.accept(copyOne.apply(comb));
            roll = false;
            if (scrape) break;
        }
    }

    static double dropOffset(Random random) { return random.nextDouble() * 0.5D - 0.25D; }
}
