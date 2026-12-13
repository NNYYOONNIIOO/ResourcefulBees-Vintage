package com.teamresourceful.resourcefulbees.smoke.nextforge;

import com.google.gson.JsonObject;
import net.minecraft.launchwrapper.LaunchClassLoader;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** Pure-Java fixtures against the packaged classes. Does not load any Minecraft world or game class. */
public final class OfflineCases {
    private static final String RUN = "e89ab66a-3fc2-4cef-a044-681fe34d8bfe";
    private static final String PLAINS = NextRequest.PLAINS;
    private static final String MUTATED = "minecraft:mutated_plains";
    private static final String OTHER = "minecraft:forest";

    public static void main(String[] args) throws Exception {
        Path scratch = Paths.get(args[0]);
        Path first = scratch.resolve("s01-forge.request.json"), second = scratch.resolve("s02-forge.request.json");
        byte[] firstRaw = ScoutFiles.readSmall(first, 8192), secondRaw = ScoutFiles.readSmall(second, 8192);
        NextRequest s01 = NextRequest.parse(firstRaw, ScoutFiles.sha256(firstRaw), RUN);
        NextRequest s02 = NextRequest.parse(secondRaw, ScoutFiles.sha256(secondRaw), RUN);
        ok(s01.seed != s02.seed);
        for (String lane : new String[] {s01.lane, s02.lane}) {
            byte[] other = ScoutFiles.readSmall(scratch.resolve(lane + ".other.request.json"), 8192);
            bad(() -> NextRequest.parse(other, ScoutFiles.sha256(other), RUN));
        }
        bad(() -> NextRequest.parse(firstRaw, ScoutFiles.sha256(secondRaw), RUN));
        bad(() -> NextRequest.parse(firstRaw, ScoutFiles.sha256(firstRaw), RUN.toUpperCase(java.util.Locale.ROOT)));
        mutate(firstRaw, "\n", "\r\n");
        mutate(firstRaw, "  \"attempts\": 1,", "  \"attempts\": 1,\n  \"attempts\": 1,");
        mutate(firstRaw, "  \"attempts\": 1,", "  \"attempts\": 1,\n  \"extra\": false,");
        mutate(firstRaw, "\"" + s01.seed + "\"", Long.toString(s01.seed));
        mutate(firstRaw, "\"" + s01.seed + "\"", '"' + Long.toString(s02.seed) + '"');
        mutate(firstRaw, "s01-forge", "s01-reference");
        mutate(firstRaw, "s01-forge", "s02-forge");
        mutate(firstRaw, "\"max_chunks\": " + s01.maxChunks, "\"max_chunks\": " + (s01.maxChunks + 1));
        String firstCenter = "\"candidate_xz\": [\n    [\n      ";
        int firstX = s01.centers.get(0).x;
        mutate(firstRaw, firstCenter + firstX + ",", firstCenter + (firstX + 1) + ",");
        mutate(firstRaw, "    -112,", "    -111,");
        mutate(firstRaw, NextRequest.FFD_SHA, s01.rbSha);
        mutate(firstRaw, "-scout\"", "-scout/../x\"");
        mutate(firstRaw, "\"plains_at_least\": 39", "\"plains_at_least\": 38");
        mutate(firstRaw, "\"rb\": \"", "\"rb\": \"" + s01.rbSha + "\",\n    \"rb\": \"");
        bad(() -> NextRequest.parse(new byte[8193], ScoutFiles.sha256(firstRaw), RUN));
        System.setProperty(NextRequest.PROPERTY + "requestSha", s01.requestSha);
        System.setProperty(NextRequest.PROPERTY + "run", RUN);
        Path request = scratch.resolve("request.json");
        ScoutFiles.writeNew(request, firstRaw, 8192);
        ok(NextRequest.load(scratch).requestSha.equals(s01.requestSha));
        bad(() -> ScoutFiles.writeNew(request, secondRaw, 8192));
        bad(() -> ScoutFiles.readSmall(request, 16));
        bad(() -> ScoutFiles.readSmall(scratch, 8192));
        Path probe = Paths.get(args[1]);
        ok(ScoutFiles.codeSource(NextRequest.class).equals(probe));
        try (LaunchClassLoader isolated = new LaunchClassLoader(new URL[] {probe.toUri().toURL()})) {
            Class<?> wrapped = Class.forName(ScoutFiles.class.getName(), false, isolated);
            ok(wrapped.getClassLoader() == isolated);
            ok("jar".equals(wrapped.getProtectionDomain().getCodeSource().getLocation().getProtocol()));
            ok(ScoutFiles.codeSource(wrapped).equals(probe));
        }
        ok(ScoutFiles.checkJar(Paths.get(args[1]), args[2]).equals(args[2]));
        bad(() -> ScoutFiles.checkJar(Paths.get(args[1]), NextRequest.FFD_SHA));
        ok(Files.size(request) == firstRaw.length);
        ok(ScoutEvidence.surfaceY(240, y -> y > 252) == 252);
        ok(ScoutEvidence.surfaceY(0, y -> y > 0) == 0);
        bad(() -> ScoutEvidence.surfaceY(16, y -> true));
        bad(() -> ScoutEvidence.surfaceY(255, y -> false));
        bad(() -> new ScoutEvidence.Feet(255, PLAINS, true));
        bad(() -> new ScoutEvidence.Column(256, PLAINS));
        bad(() -> new ScoutEvidence.Column(64, "unknown"));
        bad(() -> ScoutEvidence.boundary(1, 0, 0, 0, 0));
        bad(() -> ScoutEvidence.boundary(0, 0, 1, 0, 0));
        bad(() -> ScoutEvidence.boundary(0, 0, 0, 1, 0));
        gateCases(s01);
        gateCases(s02);

        int pid = ScoutEvidence.currentPid();
        System.out.println("PARENT_PID_CHECK\t" + pid);
        fixture(s01, "first", 1, pid);
        fixture(s01, "boundary", 4, pid);
        fixture(s01, "exhausted", 24, pid);
        fixture(s02, "first", 1, pid);
        fixture(s02, "boundary", 4, pid);
        fixture(s02, "exhausted", 24, pid);
    }

    private static void fixture(NextRequest request, String scenario, int expected, int pid) {
        Provider provider = new Provider();
        NativeChunkGate<FakeChunk> gate = new NativeChunkGate<>(request, provider);
        JsonObject before = ScoutEvidence.boundary(0, 0, 0, provider.loadedCount(), 0);
        int[] seen = {0, 0};
        ScoutEvidence.Capture result = ScoutEvidence.read(request, new ScoutEvidence.Reader() {
            @Override public ScoutEvidence.Feet center(int x, int z) {
                gate.read(true, x, z);
                seen[0]++;
                seen[1] = 0;
                boolean dryClear = !"boundary".equals(scenario) || seen[0] != 1;
                String biome = "boundary".equals(scenario) && seen[0] == 2 ? MUTATED : PLAINS;
                return new ScoutEvidence.Feet(64, biome, dryClear);
            }

            @Override public ScoutEvidence.Column surface(int x, int z) {
                gate.read(false, x, z);
                int col = ++seen[1];
                int plains = "first".equals(scenario) ? 39
                        : "exhausted".equals(scenario) || seen[0] == 3 ? 38 : 39;
                return new ScoutEvidence.Column(col % 2 == 0 ? 63 : 64, col <= plains ? PLAINS : OTHER);
            }
        });
        ok(result.candidates == expected && seen[0] == expected && seen[1] == NextRequest.CELLS);
        int nativeCount = gate.confirm(result.candidates);
        ok(provider.loadedCount() == nativeCount && provider.generates == nativeCount);
        JsonObject after = ScoutEvidence.boundary(0, 0, 0, provider.loadedCount(), nativeCount);
        JsonObject fakePins = new JsonObject();
        fakePins.addProperty("ffd", NextRequest.FFD_SHA);
        fakePins.addProperty("forge", NextRequest.FORGE_SHA);
        fakePins.addProperty("probe", request.probeSha);
        fakePins.addProperty("rb", request.rbSha);
        byte[] source = ScoutEvidence.source(request, request.seed, request.save, fakePins, before, after, result);
        bad(() -> ScoutEvidence.source(request, 1313166164L, request.save, fakePins, before, after, result));
        bad(() -> ScoutEvidence.source(request, request.seed, request.save + "x", fakePins, before, after, result));
        String log = ScoutEvidence.begin(request, pid) + "\n" + ScoutEvidence.complete(request, pid, result, source) + "\n";
        // Base64 fixture transport only, so this offline stdout is plainly not the scout's JVM log.
        System.out.println(String.join("\t", "FIXTURE", request.lane, scenario, Integer.toString(nativeCount),
                b64(result.raw), b64(source), b64(log.getBytes(StandardCharsets.US_ASCII))));
    }

    private static void gateCases(NextRequest request) {
        NextRequest.Point center = request.centers.get(0);
        NextRequest.Point offset = NextRequest.OFFSETS.get(0);
        Provider p = new Provider();
        NativeChunkGate<FakeChunk> gate = new NativeChunkGate<>(request, p);
        bad(() -> gate.read(false, center.x, center.z));
        bad(() -> gate.read(true, center.x + 1, center.z)); // same chunk, but not the original column
        bad(() -> gate.read(true, center.x + 64, center.z));
        ok(p.generates == 0);
        gate.read(true, center.x, center.z);
        bad(() -> gate.read(true, center.x, center.z));
        bad(() -> gate.read(false, center.x + offset.x, center.z + offset.z + 1));
        bad(() -> gate.confirm(1));
        ok(p.generates == 1);
        p.loaded.get(key(center.x >> 4, center.z >> 4)).populated = true;
        for (NextRequest.Point cell : NextRequest.OFFSETS) gate.read(false, center.x + cell.x, center.z + cell.z);
        bad(() -> gate.confirm(1));
        p.loaded.put(key(center.x >> 4, center.z >> 4), new FakeChunk(center.x >> 4, center.z >> 4));
        bad(() -> gate.confirm(1)); // same coordinates, replaced identity
        bad(() -> new NativeChunkGate<>(request, p)); // preload
        Provider spill = new Provider() {
            @Override public FakeChunk provide(int x, int z) {
                super.provide(x + 1, z);
                return super.provide(x, z);
            }
        };
        NativeChunkGate<FakeChunk> excess = new NativeChunkGate<>(request, spill);
        bad(() -> excess.read(true, center.x, center.z));
    }

    private static String b64(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }

    private static void mutate(byte[] bytes, String from, String to) throws Exception {
        String text = new String(bytes, StandardCharsets.US_ASCII);
        ok(text.contains(from));
        byte[] raw = text.replace(from, to).getBytes(StandardCharsets.US_ASCII);
        bad(() -> NextRequest.parse(raw, ScoutFiles.sha256(raw), RUN)); // must fail even under a fresh SHA
    }

    private static void ok(boolean condition) { if (!condition) throw new AssertionError("offline assertion failed"); }

    private interface Checked { void run() throws Exception; }

    private static void bad(Checked caseToReject) {
        try { caseToReject.run(); }
        catch (IOException | IllegalArgumentException | IllegalStateException expected) { return; }
        catch (Exception unexpected) { throw new AssertionError(unexpected); }
        throw new AssertionError("expected rejection");
    }

    private static long key(int cx, int cz) { return ((long) cz << 32) | (cx & 0xffffffffL); }

    private static class Provider implements NativeChunkGate.Access<FakeChunk> {
        final Map<Long, FakeChunk> loaded = new HashMap<>();
        int generates;
        @Override public int loadedCount() { return loaded.size(); }
        @Override public FakeChunk loaded(int cx, int cz) { return loaded.get(key(cx, cz)); }
        @Override public FakeChunk provide(int cx, int cz) {
            generates++;
            FakeChunk fixed = new FakeChunk(cx, cz);
            ok(loaded.put(key(cx, cz), fixed) == null);
            return fixed;
        }
        @Override public boolean isNativeAt(FakeChunk chunk, int cx, int cz) { return chunk.cx == cx && chunk.cz == cz; }
        @Override public boolean isPopulated(FakeChunk chunk) { return chunk.populated; }
    }

    private static final class FakeChunk {
        final int cx, cz;
        boolean populated;
        FakeChunk(int cx, int cz) { this.cx = cx; this.cz = cz; }
    }
}
