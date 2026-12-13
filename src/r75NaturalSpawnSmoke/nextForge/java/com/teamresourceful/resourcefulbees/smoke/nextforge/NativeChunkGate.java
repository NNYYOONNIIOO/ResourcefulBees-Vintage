package com.teamresourceful.resourcefulbees.smoke.nextforge;

import java.util.HashMap;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.nextforge.NextRequest.require;

/** Admit only the next frozen column, before any native provider call. No coordinate/chunk alias. */
final class NativeChunkGate<C> {
    interface Access<C> {
        int loadedCount();
        C loaded(int cx, int cz);
        C provide(int cx, int cz);
        boolean isNativeAt(C chunk, int cx, int cz);
        boolean isPopulated(C chunk);
    }

    private final NextRequest request;
    private final Access<C> access;
    private final Map<Long, C> chunks = new HashMap<>();
    private int completed, column; // column 0 is the center, then 1..52 are the ordered offsets

    NativeChunkGate(NextRequest request, Access<C> access) {
        this.request = request;
        this.access = access;
        require(access.loadedCount() == 0, "Unexpected native chunks before reading");
    }

    C read(boolean center, int x, int z) {
        require(completed < request.centers.size() && center == (column == 0), "Wrong request prefix or column role");
        NextRequest.Point point = request.centers.get(completed);
        NextRequest.Point offset = center ? null : NextRequest.OFFSETS.get(column - 1);
        require(x == point.x + (center ? 0 : offset.x) && z == point.z + (center ? 0 : offset.z),
                "Off-grid or out-of-order native column");
        long key = NextRequest.chunkKey(x, z);
        int cx = x >> 4, cz = z >> 4;
        require(access.loadedCount() == chunks.size(), "Unexpected loaded native footprint");
        C chunk = chunks.get(key);
        if (chunk == null) {
            require(chunks.size() < request.maxChunks && access.loaded(cx, cz) == null,
                    "Unexpected prior chunk or chunk budget exceeded");
            chunk = access.provide(cx, cz);
            require(chunk != null && access.isNativeAt(chunk, cx, cz), "Missing/wrong native Normal chunk");
            chunks.put(key, chunk);
            require(access.loadedCount() == chunks.size(), "Native provider loaded outside the request prefix");
        }
        require(access.loaded(cx, cz) == chunk && !access.isPopulated(chunk),
                "Missing, replaced or populated native chunk");
        if (++column > NextRequest.CELLS) {
            completed++;
            column = 0;
        }
        return chunk;
    }

    int confirm(int candidates) {
        require(column == 0 && completed == candidates && chunks.keySet().equals(request.prefixChunks(candidates)),
                "Native requests did not cover exactly the published prefix");
        require(access.loadedCount() == chunks.size(), "Native footprint changed during the read");
        for (Map.Entry<Long, C> item : chunks.entrySet()) {
            long key = item.getKey();
            C chunk = item.getValue();
            int cx = (int) key, cz = (int) (key >> 32);
            require(access.loaded(cx, cz) == chunk && access.isNativeAt(chunk, cx, cz) && !access.isPopulated(chunk),
                    "Native chunk identity or pre-population boundary changed during the read");
        }
        return chunks.size();
    }
}
