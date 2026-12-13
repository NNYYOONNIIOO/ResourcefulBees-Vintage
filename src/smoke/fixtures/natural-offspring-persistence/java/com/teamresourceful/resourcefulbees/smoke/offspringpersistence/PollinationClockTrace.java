package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

/** Shared observer of actual goal fields, independent of the game version. */
public final class PollinationClockTrace {
    private final int threshold;
    private int startAge = -1, lastChange, lastAge = -1;
    int firstDwellAt = -1, thresholdAt = -1, clearedAt = -1, stoppedAt = -1;
    int updates, minUpdateGap, maxUpdateGap, dwell, searchAtStart, searchAtStop, cooldownAtStop;
    boolean awarded, flowerRetained, hitWall, resolveSeen;

    public PollinationClockTrace(int threshold) { this.threshold = threshold; }

    public boolean observe(int age, boolean active, boolean hasFlower, boolean hasNectar, int elapsed, int hover,
                           int search, int cooldown, boolean collision, boolean assisted) {
        if (isDone() || startAge < 0 && !active) return isDone();
        if (startAge < 0) {
            if (!hasFlower || hasNectar) throw new IllegalStateException("Expected an unrewarded natural visit");
            startAge = age;
            searchAtStart = search;
        } else if (age != lastAge + 1) throw new IllegalStateException("Lost a living tick during the visit");
        lastAge = age;
        int tick = age - startAge + 1;
        hitWall |= collision;
        resolveSeen |= assisted;
        if (!hasFlower && clearedAt < 0) clearedAt = tick;
        if (!active) {
            stoppedAt = tick;
            awarded = hasNectar;
            flowerRetained = hasFlower;
            searchAtStop = search;
            cooldownAtStop = cooldown;
            return true;
        }
        if (elapsed != updates) {
            if (elapsed != updates + 1) throw new IllegalStateException("Unexpected goal clock jump: " + elapsed);
            if (lastChange != 0) {
                int gap = tick - lastChange;
                minUpdateGap = minUpdateGap == 0 ? gap : Math.min(minUpdateGap, gap);
                maxUpdateGap = Math.max(maxUpdateGap, gap);
            }
            updates = elapsed;
            lastChange = tick;
        }
        dwell = hover;
        if (hover > 0 && firstDwellAt < 0) firstDwellAt = tick;
        if (hover > threshold && thresholdAt < 0) thresholdAt = tick;
        return false;
    }

    public boolean isDone() { return stoppedAt >= 0; }
}
