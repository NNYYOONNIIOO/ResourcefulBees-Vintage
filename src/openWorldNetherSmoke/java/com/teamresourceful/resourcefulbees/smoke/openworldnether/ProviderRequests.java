package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import java.util.concurrent.atomic.AtomicInteger;

/** Loaded by the same LaunchClassLoader as ChunkProviderServer, not by the agent. */
public final class ProviderRequests {
    private static final AtomicInteger ENTRIES = new AtomicInteger();

    public static void entered() { ENTRIES.incrementAndGet(); }
    static int count() { return ENTRIES.get(); }

    private ProviderRequests() {}
}
