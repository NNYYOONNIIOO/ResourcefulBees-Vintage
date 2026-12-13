package rb26.nether;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Read-only counters. Keep them per real ServerLevel, including calls before LevelEvent.Load. */
public final class NetherFence {
    public interface CacheHook {} // Mixin marker; absent instrumentation is not a clean zero.
    public interface HolderView {
        Map<String, Integer> rb26Nether$holderCounts();
    }

    private static final Map<ServerLevel, Book> BOOKS = new ConcurrentHashMap<>();

    static Book book(ServerLevel level) {
        return BOOKS.computeIfAbsent(level, ignored -> new Book());
    }

    private static boolean watch(ServerLevel level) {
        return level != null && Level.NETHER.equals(level.dimension()) && System.getProperty("rb26.nether.id") != null;
    }

    public static void providerEntry(ServerLevel level) {
        if (watch(level)) book(level).entries.incrementAndGet();
    }

    public static void holderEntry(ServerLevel level, long pos) {
        if (watch(level)) {
            Book b = book(level);
            b.holderEntries.incrementAndGet();
            b.holderPositions.add(pos);
        }
    }

    static void load(ServerLevel level, LevelChunk chunk, boolean isNew) {
        if (watch(level)) {
            Book b = book(level);
            b.loadEvents.incrementAndGet();
            if (!isNew) b.nonfresh.incrementAndGet();
            else if (b.newFull.putIfAbsent(chunk.getPos().pack(), chunk) != null) b.duplicateFull.incrementAndGet();
        }
    }

    public static void disk(ServerLevel level) {
        if (watch(level)) book(level).diskEvents.incrementAndGet();
    }

    static final class Book {
        final Map<Long, LevelChunk> newFull = new ConcurrentHashMap<>();
        final Set<Long> holderPositions = ConcurrentHashMap.newKeySet();
        final AtomicInteger entries = new AtomicInteger(), holderEntries = new AtomicInteger(), loadEvents = new AtomicInteger(),
                diskEvents = new AtomicInteger(), nonfresh = new AtomicInteger(), duplicateFull = new AtomicInteger();

        Map<String, Integer> counts() {
            return Map.of("provider_entries", entries.get(), "holder_entries", holderEntries.get(), "chunk_load_events", loadEvents.get(),
                    "disk_load_events", diskEvents.get(), "nonfresh_full_events", nonfresh.get(), "duplicate_full_events", duplicateFull.get());
        }
    }

    private NetherFence() {}
}
