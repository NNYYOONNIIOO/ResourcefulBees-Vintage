package rb26.terrainreference;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

/** Synthetic byte/selection checks only. The JVM classpath has no Minecraft, NeoForge or RB. */
public final class RequestWireCheck {
    private static final String RUN = "00000000-0000-0000-0000-00000000000a";
    private static final String PLAINS = "minecraft:plains", VARIANT = "minecraft:sunflower_plains";

    public static void main(String[] args) throws Exception {
        byte[] frame;
        try (var resource = NextFrameRequest.class.getClassLoader().getResourceAsStream(NextFrameRequest.FRAME_RESOURCE)) {
            frame = resource.readAllBytes();
        }
        byte[] first = Files.readAllBytes(Path.of(args[0]));
        byte[] second = Files.readAllBytes(Path.of(args[1]));
        invalid(() -> NextFrameRequest.read(first, "0".repeat(64), RUN, frame));
        invalid(() -> NextFrameRequest.read(first, NextFrameRequest.sha256(first), RUN.toUpperCase(), frame));
        byte[] otherFrame = Files.readAllBytes(Path.of(args[2]));
        byte[] otherRequest = Files.readAllBytes(Path.of(args[3]));
        invalid(() -> read(otherRequest, frame));
        invalid(() -> read(otherRequest, otherFrame));
        invalid(() -> read(first, otherFrame));
        byte[] changedFrame = Arrays.copyOf(frame, frame.length + 1);
        changedFrame[frame.length] = '\n';
        invalid(() -> read(first, changedFrame));
        String canonical = new String(first, StandardCharsets.US_ASCII);
        invalid(() -> read(canonical.replace("\n", "\r\n").getBytes(StandardCharsets.US_ASCII), frame));
        invalid(() -> read(canonical.replace("\"attempts\": 1,", "\"attempts\": 1,\n  \"attempts\": 1,")
                .getBytes(StandardCharsets.US_ASCII), frame));
        var numericSeed = NextFrameRequest.JSON.fromJson(canonical, com.google.gson.JsonObject.class);
        numericSeed.addProperty("seed", Long.parseLong(args[4]));
        invalid(() -> read(NextFrameRequest.canonical(numericSeed), frame));
        invalid(() -> read(canonical.replace("\"preset\": \"normal\"", "\"preset\": \"large_biomes\"")
                .getBytes(StandardCharsets.US_ASCII), frame));
        var reordered = NextFrameRequest.JSON.fromJson(canonical, com.google.gson.JsonObject.class);
        var coords = reordered.getAsJsonArray("candidate_xz");
        var zero = coords.get(0);
        coords.set(0, coords.get(1));
        coords.set(1, zero);
        invalid(() -> read(NextFrameRequest.canonical(reordered), frame));

        check(read(first, frame), Long.parseLong(args[4]), true, 4);
        check(read(second, frame), Long.parseLong(args[5]), false, 24);
        System.out.println("FIXTURE_ONLY invalid wire forms rejected");
    }

    private static NextFrameRequest read(byte[] raw, byte[] frame) {
        return NextFrameRequest.read(raw, NextFrameRequest.sha256(raw), RUN, frame);
    }

    private static void check(NextFrameRequest request, long seed, boolean anchor, int expected) {
        if (request.seed != seed) throw new AssertionError("Did not preserve the signed 64-bit seed");
        var samples = new SyntheticReader(anchor);
        var capture = request.scan(samples);
        if (samples.centers != expected || samples.columns != expected * 52 || capture.centerCount() != expected)
            throw new AssertionError("Unexpected native callback count");
        invalid(() -> request.scan(new SyntheticReader(anchor) {
            @Override public NextFrameRequest.Column column(int x, int z) {
                if (columns == 51) throw new IllegalStateException("unreadable native fixture column");
                return super.column(x, z);
            }
        }));
        var before = Map.<String, Object>of("game_time", 0L, "server_tick", 0, "chunk_holders", 0, "initialized", false);
        String terrainSha = NextFrameRequest.sha256(capture.bytes());
        var source = request.source(seed, request.inputs, before, before, terrainSha);
        var fixture = new String[]{b64(capture.bytes()), b64(source), b64((request.begin(101) + "\n"
                + request.complete(101, terrainSha, NextFrameRequest.sha256(source)) + "\n").getBytes(StandardCharsets.US_ASCII))};
        System.out.println("FIXTURE_ONLY " + String.join(" ", fixture));
    }

    private static String b64(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }

    private static void invalid(Runnable call) {
        try { call.run(); }
        catch (RuntimeException expected) { return; }
        throw new AssertionError("Invalid wire or unreadable column was accepted");
    }

    private static class SyntheticReader implements NextFrameRequest.Reader {
        final boolean anchor;
        int centers, columns;
        SyntheticReader(boolean anchor) { this.anchor = anchor; }
        @Override public NextFrameRequest.Center center(int x, int z) {
            if (columns != centers * 52) throw new AssertionError("Skipped cells before advancing a center");
            ++centers;
            return new NextFrameRequest.Center(64, anchor && centers == 2 ? VARIANT : PLAINS, !anchor || centers != 1);
        }
        @Override public NextFrameRequest.Column column(int x, int z) {
            if (centers * 52 <= columns) throw new AssertionError("Overread a candidate before advancing the center");
            int cell = columns++ % 52;
            int exact = anchor && centers <= 2 ? 52 : anchor && centers == 4 ? 39 : 38;
            return new NextFrameRequest.Column(cell == 0 ? -64 : cell == 51 ? 319 : 63, cell < exact ? PLAINS : VARIANT);
        }
    }
}
