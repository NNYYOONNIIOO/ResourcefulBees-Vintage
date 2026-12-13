package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Runs the packed NativeSurface.chunk method against a fail-fast inert SRG provider. */
public final class NativeGeometryCases {
    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static void rejects(Method method, NativeSurface reader, String reason, Object... args) throws Exception {
        try {
            method.invoke(reader, args);
            throw new AssertionError("Expected rejection: " + reason);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (!(cause instanceof IllegalStateException) || !reason.equals(cause.getMessage())) throw error;
        }
    }

    private static void deniesWithoutTouch(Method chunk, NativeSurface reader, ChunkProviderServer provider,
                                            Object... args) throws Exception {
        int touches = provider.touches;
        rejects(chunk, reader, "Unexpected blind column geometry", args);
        check(provider.touches == touches, "A geometry rejection touched the native provider");
    }

    public static void main(String[] args) throws Exception {
        List<String> requests = Files.readAllLines(Paths.get(args[1]), StandardCharsets.US_ASCII);
        check(requests.get(0).equals("C\t0\t-320") && requests.get(1).equals("S\t-48\t-432"), "Wrong first ring requests");
        ChunkProviderServer provider = new ChunkProviderServer();
        NativeSurface reader = new NativeSurface(provider);
        if ("legacy".equals(args[0])) {
            Method chunk = NativeSurface.class.getDeclaredMethod("chunk", int.class, int.class);
            chunk.setAccessible(true);
            chunk.invoke(reader, 0, -320);
            deniesWithoutTouch(chunk, reader, provider, -48, -432);
            check(provider.provisions == 1, "Legacy control reached the provider for the first column");
            System.out.println("legacy_denies_first_ring_column");
            return;
        }
        check("ring".equals(args[0]), "Unknown fixture lane");
        Method chunk = NativeSurface.class.getDeclaredMethod("chunk", int.class, int.class, boolean.class);
        chunk.setAccessible(true);
        Set<Long> centers = new HashSet<>(), columns = new HashSet<>();
        int centerCalls = 0, columnCalls = 0;
        for (String req : requests) {
            String[] input = req.split("\t", -1);
            int x = Integer.parseInt(input[1]), z = Integer.parseInt(input[2]);
            boolean center = input[0].equals("C");
            Chunk result = (Chunk) chunk.invoke(reader, x, z, center);
            check(result.field_76635_g == (x >> 4) && result.field_76647_h == (z >> 4), "Wrong SRG chunk returned");
            if (center) {
                centerCalls++;
                centers.add(key(x, z));
            } else {
                columnCalls++;
                columns.add(key(x, z));
            }
        }
        check(centerCalls == 40 && columnCalls == 2080 && centers.size() == 40 && columns.size() == 628,
                "Incomplete survey request table");
        check(provider.provisions == 668 && reader.confirmPrePopulation() == 668, "Wrong unique-chunk limit/reuse");
        // Includes wrong role, unused in-bounds positions, mixed parity, inner lattice,
        // and one aligned but unrequested margin on each edge. Chunk aliases fail too.
        for (int cz = -28; cz <= 28; ++cz) {
            for (int cx = -28; cx <= 28; ++cx) {
                int x = cx << 4, z = cz << 4;
                if (!centers.contains(key(x, z))) deniesWithoutTouch(chunk, reader, provider, x, z, true);
                if (!columns.contains(key(x, z))) deniesWithoutTouch(chunk, reader, provider, x, z, false);
            }
        }
        deniesWithoutTouch(chunk, reader, provider, -47, -432, false);
        deniesWithoutTouch(chunk, reader, provider, 0, -319, true);
        deniesWithoutTouch(chunk, reader, provider, Integer.MIN_VALUE, Integer.MAX_VALUE & ~15, false);
        check(provider.provisions == 668, "Extra chunks reached the provider");
        Chunk first = (Chunk) chunk.invoke(reader, -48, -432, false);
        first.populated = true;
        rejects(chunk, reader, "Missing/replaced chunk or unexpected population", -48, -432, false);
        Method sweep = NativeSurface.class.getDeclaredMethod("confirmPrePopulation");
        rejects(sweep, reader, "Requested terrain no longer isolated and pre-population");
        System.out.println("ring_40_centers_2080_columns_668_chunks");
    }
}
