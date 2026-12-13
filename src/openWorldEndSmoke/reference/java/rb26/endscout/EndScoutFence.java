package rb26.endscout;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Observe the real End from its construction, including entries before LevelEvent.Load. */
public final class EndScoutFence {
    public interface CacheHook {}
    public interface HolderView {
        Map<String, Long> rb26End$holders();
    }

    private static final Map<ServerLevel, Counts> ENDS = new ConcurrentHashMap<>();

    private static Counts watched(ServerLevel level) {
        return level != null && Level.END.equals(level.dimension()) && System.getProperty("rb26.endscout.id") != null
                ? ENDS.computeIfAbsent(level, ignored -> new Counts()) : null;
    }

    public static void provider(ServerLevel level) {
        var end = watched(level);
        if (end != null) end.provider.incrementAndGet();
    }

    public static void ticket(ServerLevel level) {
        var end = watched(level);
        if (end != null) end.ticket.incrementAndGet();
    }

    public static void schedule(ServerLevel level) {
        var end = watched(level);
        if (end != null) end.schedule.incrementAndGet();
    }

    public static void diskData(ServerLevel level) {
        var end = watched(level);
        if (end != null) end.disk.incrementAndGet();
    }

    static void chunkLoad(ServerLevel level) {
        var end = watched(level);
        if (end != null) end.load.incrementAndGet();
    }

    static Map<String, Long> counters(ServerLevel level) {
        var end = watched(level);
        if (end == null) throw new IllegalStateException("Cannot observe End level");
        return Map.of("provider_entries", end.provider.get(), "ticket_entries", end.ticket.get(),
                "holder_scheduling_entries", end.schedule.get(), "chunk_load_events", end.load.get(), "disk_data_reads", end.disk.get());
    }

    private static final class Counts {
        final AtomicLong provider = new AtomicLong();
        final AtomicLong ticket = new AtomicLong();
        final AtomicLong schedule = new AtomicLong();
        final AtomicLong disk = new AtomicLong();
        final AtomicLong load = new AtomicLong();
    }

    private EndScoutFence() {}
}
