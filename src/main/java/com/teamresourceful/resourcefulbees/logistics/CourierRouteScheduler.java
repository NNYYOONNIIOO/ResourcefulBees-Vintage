package com.teamresourceful.resourcefulbees.logistics;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** One route per interval. Highest priority first, round-robin by UUID at that priority. */
public final class CourierRouteScheduler {
    public static final int DEFAULT_INTERVAL = 20;
    public static final int DEFAULT_ITEM_LIMIT = 16;
    public static final int DEFAULT_FLUID_LIMIT = 1000;
    public static final int DEFAULT_ENERGY_LIMIT = 1000;
    private static final Comparator<CourierRoute> ORDER = Comparator.comparingInt((CourierRoute route) -> route.priority)
            .reversed().thenComparing(route -> route.id);

    private int interval = DEFAULT_INTERVAL;
    private long nextExecution;
    private UUID lastRoute;
    private int lastPriority;

    public void tick(Collection<CourierRoute> routes, long now, Predicate<CourierRoute> eligible, Consumer<CourierRoute> execute) {
        if (now < nextExecution) return;
        nextExecution = now + interval;
        List<CourierRoute> candidates = new ArrayList<>();
        for (CourierRoute route : routes) if (route.enabled && eligible.test(route)) candidates.add(route);
        if (candidates.isEmpty()) {
            lastRoute = null;
            return;
        }
        candidates.sort(ORDER);
        CourierRoute selected = candidates.get(0);
        if (lastRoute != null && selected.priority == lastPriority) {
            for (CourierRoute route : candidates) {
                if (route.priority != lastPriority) break;
                if (route.id.compareTo(lastRoute) > 0) { selected = route; break; }
            }
        }
        // Update before executing. A failed route must not monopolize the next interval.
        lastRoute = selected.id;
        lastPriority = selected.priority;
        execute.accept(selected);
    }

    public void setInterval(int ticks) { interval = Math.max(1, ticks); }
    public void reset() { nextExecution = 0L; lastRoute = null; }
}
