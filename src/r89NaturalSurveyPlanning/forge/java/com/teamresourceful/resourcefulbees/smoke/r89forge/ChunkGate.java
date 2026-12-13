package com.teamresourceful.resourcefulbees.smoke.r89forge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.MAX_READS;
import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** R85's native identity/loading guard, with one R89 phase or exact row authorized at a time. */
final class ChunkGate<C> {
    interface Access<C> {
        void checkPhase();
        int loadedCount();
        C loaded(int cx, int cz);
        C provide(int cx, int cz);
        boolean isNativeAt(C chunk, int cx, int cz);
        boolean isPopulated(C chunk);
    }

    static final class Read {
        final TerrainLane.Point pos;
        final boolean center;

        Read(TerrainLane.Point pos, boolean center) {
            this.pos = pos;
            this.center = center;
        }

        int cx() { return pos.x >> 4; }
        int cz() { return pos.z >> 4; }
        long key() { return (cx() & 0xffffffffL) | ((long) cz() << 32); }
    }

    private final Access<C> access;
    private final Map<Read, C> chunks = new LinkedHashMap<>();
    private final Set<Long> keys = new HashSet<>();
    private List<Read> pending = Collections.emptyList();
    private int cursor;

    ChunkGate(Access<C> access) {
        this.access = access;
        boundary(); // includes the empty provider requirement
    }

    void admit(List<Read> next) {
        confirm(); // no advancing a partly read row or changed native prefix
        require(!next.isEmpty() && next.size() <= MAX_READS - chunks.size(), "Native chunk budget exceeded");
        Set<Long> newKeys = new HashSet<>();
        for (Read read : next) {
            require((read.pos.x & 15) == 0 && (read.pos.z & 15) == 0 && (read.cx() & 1) == (read.cz() & 1)
                            && newKeys.add(read.key()) && !keys.contains(read.key()),
                    "Non-checkerboard, repeated or aliased native chunk");
        }
        pending = new ArrayList<>(next);
        cursor = 0;
    }

    C read(Read requested) {
        require(cursor < pending.size(), "No further native read authorized");
        Read next = pending.get(cursor);
        require(next.center == requested.center && next.pos.equals(requested.pos), "Native coordinate/role out of order");
        boundary();
        int cx = next.cx(), cz = next.cz();
        require(access.loaded(cx, cz) == null, "Native chunk is unexpectedly already loaded");
        C chunk = access.provide(cx, cz); // the only provider load in the adapter
        require(chunk != null && access.isNativeAt(chunk, cx, cz), "Wrong/missing native chunk identity");
        chunks.put(next, chunk);
        keys.add(next.key());
        boundary();
        cursor++;
        return chunk;
    }

    void confirm() {
        require(cursor == pending.size(), "Incomplete native read prefix");
        boundary();
    }

    List<Read> confirmedReads() {
        confirm();
        return new ArrayList<>(chunks.keySet());
    }

    private void boundary() {
        access.checkPhase();
        require(access.loadedCount() == chunks.size(), "Native provider loaded outside the exact prefix");
        // Cardinality alone misses swaps and population of earlier chunks. Check every member
        // before and after each native load, as well as at the seal and exact row boundaries.
        for (Map.Entry<Read, C> previous : chunks.entrySet()) {
            Read read = previous.getKey();
            checkChunk(previous.getValue(), read.cx(), read.cz());
        }
    }

    private void checkChunk(C chunk, int cx, int cz) {
        require(access.loaded(cx, cz) == chunk && access.isNativeAt(chunk, cx, cz) && !access.isPopulated(chunk),
                "Missing, replaced or populated native chunk");
    }
}
