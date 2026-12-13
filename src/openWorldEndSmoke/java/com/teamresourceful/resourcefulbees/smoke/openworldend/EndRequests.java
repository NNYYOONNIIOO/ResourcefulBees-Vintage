package com.teamresourceful.resourcefulbees.smoke.openworldend;

import java.util.concurrent.atomic.AtomicInteger;

/** The counters live in the LaunchClassLoader, alongside the observed classes. */
public final class EndRequests {
    private static final AtomicInteger PROVIDER = new AtomicInteger(), GENERATOR = new AtomicInteger();

    public static void provider() { PROVIDER.incrementAndGet(); }
    public static void generator() { GENERATOR.incrementAndGet(); }
    static int providerEntries() { return PROVIDER.get(); }
    static int generatorEntries() { return GENERATOR.get(); }

    private EndRequests() {}
}
