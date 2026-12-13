package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import rb.openworldloose.multiframe.FrameRequest;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** Synthetic fixture: invokes packed SRG admission against the old inert provider, never worldgen. */
public final class OfflineCases {
    private static final String GEOMETRY = "Unexpected blind column geometry";
    private static final String PLAINS = "minecraft:plains", OTHER = "minecraft:forest";

    private interface Action { void run() throws Exception; }

    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    private static void rejects(String expected, Action test) throws Exception {
        try {
            test.run();
            throw new AssertionError("Expected rejection: " + expected);
        } catch (IllegalStateException error) {
            if (!expected.equals(error.getMessage())) throw error;
        }
    }

    private static Chunk access(Method chunk, NativeSurface terrain, int x, int z, boolean isCenter) {
        try {
            return (Chunk) chunk.invoke(terrain, x, z, isCenter);
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof RuntimeException) throw (RuntimeException) error.getCause();
            throw new AssertionError(error.getCause());
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void denied(Method method, NativeSurface reader, ChunkProviderServer provider, int x, int z, boolean center)
            throws Exception {
        int touches = provider.touches;
        rejects(GEOMETRY, () -> access(method, reader, x, z, center));
        check(provider.touches == touches, "Rejected geometry touched the provider");
    }

    public static void main(String[] args) throws Exception {
        URL artifact = Paths.get(args[0]).toUri().toURL();
        try (LaunchClassLoader launch = new LaunchClassLoader(new URL[]{artifact, Paths.get(args[7]).toUri().toURL()})) {
            Class<?> type = Class.forName(FrameRequest.class.getName(), false, launch);
            check(type.getClassLoader() == launch && launch.findResource(FrameRequest.RESOURCE) != null,
                    "LaunchWrapper cannot resolve the packed resource in the diagnostic JAR");
            check(type.getMethod("load", String.class, int.class, String.class).invoke(null, "forge", 1, "N") != null,
                    "LaunchWrapper could not read the exact embedded frame");
        }
        String run = args[2], probe = args[3];
        rejects("Expected an explicit multiframe seed index 1-4", () -> MultiFrameLane.load(run));
        System.setProperty(MultiFrameLane.PROPERTY + "seedIndex", "01");
        rejects("Expected an explicit multiframe seed index 1-4", () -> MultiFrameLane.load(run));
        System.setProperty(MultiFrameLane.PROPERTY + "seedIndex", "1");
        try {
            MultiFrameLane.load(run);
            throw new AssertionError("No default band is allowed");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("band"), "Wrong failure for missing band");
        }
        Method chunk = NativeSurface.class.getDeclaredMethod("chunk", int.class, int.class, boolean.class);
        chunk.setAccessible(true);
        List<String> table = Files.readAllLines(Paths.get(args[1]), StandardCharsets.US_ASCII);
        final int rows = 12, requestsPerRow = 53, laneSize = 1 + rows * requestsPerRow;
        check(table.size() == 12 * laneSize, "Incomplete fixtures");
        int negativeCoordinates = 0;
        for (int start = 0; start < table.size(); start += laneSize) {
            String[] header = table.get(start).split("\t");
            int index = Integer.parseInt(header[0]);
            String band = header[1];
            System.setProperty(MultiFrameLane.PROPERTY + "seedIndex", header[0]);
            System.setProperty(MultiFrameLane.PROPERTY + "band", band);
            MultiFrameLane lane = MultiFrameLane.load(run);
            FrameRequest request = lane.request;
            int limit = Integer.parseInt(header[3]);
            check(request.seed == Long.parseLong(header[2]) && request.seedText.equals(header[2]) && request.forgeChunkLimit() == limit,
                    "Wrong native long seed or footprint");
            ChunkProviderServer provider = new ChunkProviderServer();
            NativeSurface reader = new NativeSurface(provider, request);
            denied(chunk, reader, provider, 0, 0, true); // old pilot, not in this lane
            denied(chunk, reader, provider, Integer.MIN_VALUE, 0, false);
            int x = 0, z = 0;
            for (int sequence = 1; sequence < laneSize; ++sequence) {
                String[] record = table.get(start + sequence).split("\t");
                boolean center = "C".equals(record[0]);
                check(center == ((sequence - 1) % requestsPerRow == 0), "Wrong center/column order");
                x = Integer.parseInt(record[1]);
                z = Integer.parseInt(record[2]);
                if (x < 0 || z < 0) negativeCoordinates++;
                denied(chunk, reader, provider, x, z, !center);
                denied(chunk, reader, provider, x + 1, z, center); // same chunk is not the authorized column
                Chunk measured = access(chunk, reader, x, z, center);
                check(measured.field_76635_g == (x >> 4) && measured.field_76647_h == (z >> 4), "Wrong signed chunk conversion");
            }
            check(reader.confirmPrePopulation() == limit && provider.provisions == limit, "Wrong deduplicated full-lane footprint");
            int cx = x >> 4, cz = z >> 4;
            Chunk resident = provider.func_186026_b(cx, cz);
            resident.populated = true;
            rejects("Requested terrain no longer isolated and pre-population", reader::confirmPrePopulation);
            final int lastX = x, lastZ = z;
            rejects("Missing/replaced chunk or unexpected population", () -> access(chunk, reader, lastX, lastZ, false));
            resident.populated = false;
            provider.replace(cx, cz); // stable count cannot legitimize a replaced chunk
            rejects("Requested terrain no longer isolated and pre-population", reader::confirmPrePopulation);
            provider.func_186025_d(500, 500);
            rejects("Native chunk footprint changed while reading", reader::confirmPrePopulation);
            rejects("Unexpected preload before the blind scout", () -> new NativeSurface(provider, request));

            ChunkProviderServer fixtureProvider = new ChunkProviderServer();
            NativeSurface fixtureReader = new NativeSurface(fixtureProvider, request);
            int target = index == 1 && "N".equals(band) ? 1 : index == 2 && "M".equals(band) ? 3 : -1;
            FrameRequest.Capture capture = request.scan(run, new FrameRequest.Reader() {
                int row, col;
                public FrameRequest.Center center(int x, int z) {
                    access(chunk, fixtureReader, x, z, true);
                    ++row;
                    col = 0;
                    return new FrameRequest.Center(64, PLAINS, true);
                }
                public FrameRequest.Column column(int x, int z) {
                    access(chunk, fixtureReader, x, z, false);
                    return new FrameRequest.Column(63, ++col <= (row == target ? 39 : 38) ? PLAINS : OTHER);
                }
            });
            int prefixChunks = fixtureReader.confirmPrePopulation();
            byte[] source = lane.source(capture, MultiFrameLane.boundary(0, 0, 0, 0, 0),
                    MultiFrameLane.boundary(0, 0, 0, prefixChunks, prefixChunks), args[4], args[5], args[6], probe);
            System.out.println(index + "\t" + band + "\t" + limit + "\t" + json(capture.terrainBytes()) + "\t" + json(source) +
                    "\t" + request.beginMarker(run, probe) + "\t" + request.completeMarker(run, capture, source));
        }
        check(negativeCoordinates > 0, "Signed coordinate fixtures did not run");
        rejects("Changed native pre-population boundary", () -> MultiFrameLane.boundary(0, 1, 0, 0, 0));
        rejects("Changed native pre-population boundary", () -> MultiFrameLane.boundary(0, 0, 1, 0, 0));
        rejects("Changed native pre-population boundary", () -> MultiFrameLane.boundary(0, 0, 0, 1, 0));
    }

    private static String json(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        check(text.endsWith("\n"), "Original raw bytes must have the terminal newline");
        return text.substring(0, text.length() - 1);
    }
}
