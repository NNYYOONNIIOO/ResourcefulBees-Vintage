import rb.openworldloose.multiframe.FrameRequest;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/** Synthetic readers only. No Minecraft classes, disk receipts, or generated worlds. */
public final class FrameRequestCheck {
    private static final String ID = "00000000-0000-0000-0000-00000000000a";
    private static final String PROBE = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PLAINS = "minecraft:plains", OTHER = "minecraft:sunflower_plains";
    private static final byte[] SOURCE_STUB = "synthetic-only\n".getBytes(StandardCharsets.UTF_8);

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "bad-resource".equals(args[0])) {
            rejects(() -> FrameRequest.load("forge", 1, "N"), "embedded frame bytes");
            return;
        }
        rejects(() -> FrameRequest.load("forge", 0, "N"), "seed index");
        rejects(() -> FrameRequest.load("forge", 1, "n"), "band");
        rejects(() -> FrameRequest.load("modern", 1, "N"), "side");
        rejects(() -> FrameRequest.worldName("00000000-0-0-0-a"), "UUID");
        check(FrameRequest.worldName(ID).equals("rb-loose-multi-" + ID), "Wrong world ID");
        long[] seeds = {-2960452266623484036L, -3416699907921264141L, -434787031781739061L, 6312290769307609575L};
        Set<Long> observed = new HashSet<>();
        for (int i = 1; i <= 4; ++i) {
            for (String band : new String[]{"N", "M", "F"}) {
                FrameRequest forge = FrameRequest.load("forge", i, band);
                FrameRequest modern = FrameRequest.load("reference", i, band);
                check(forge.seed == seeds[i - 1] && forge.seedText.equals(Long.toString(seeds[i - 1])) && forge.seed == modern.seed,
                        "Long seed changed between platforms");
                observed.add(forge.seed);
                check(forge.forgeChunkLimit() == modern.forgeChunkLimit() && forge.forgeChunkLimit() <= 636, "Unexpected geometry");
            }
        }
        check(observed.size() == 4, "Reused seeds");
        FrameRequest forge = FrameRequest.load("forge", 1, "N");
        check(forge.forgeChunkLimit() == 558 && forge.allows(-576, -320, true) && !forge.allows(-576, -320, false), "First center role");
        check(forge.allows(-624, -432, false) && !forge.allows(-624, -432, true) && !forge.allows(0, 0, true), "Exact first column role");
        Probe hitsOnFourth = new Probe(forge, true);
        FrameRequest.Capture hit = forge.scan(ID, hitsOnFourth);
        check(hitsOnFourth.centers == 4 && hitsOnFourth.columns == 208 && hit.candidateCount == 4 && hit.columnCount == 208
                && "ANCHOR_READY".equals(hit.status), "Threshold/first qualifying center changed");
        FrameRequest modern = FrameRequest.load("reference", 4, "F");
        Probe noHit = new Probe(modern, false);
        FrameRequest.Capture exhausted = modern.scan(ID, noHit);
        check(noHit.centers == 12 && noHit.columns == 624 && exhausted.candidateCount == 12 && exhausted.columnCount == 624
                && "UNAVAILABLE".equals(exhausted.status), "Non-Plains footprint must exhaust");
        rejects(() -> modern.completeMarker(ID, hit, SOURCE_STUB), "Mismatched capture");
        rejects(() -> forge.scan(ID, new FrameRequest.Reader() {
            public FrameRequest.Center center(int x, int z) { return new FrameRequest.Center(50, OTHER, false); }
            public FrameRequest.Column column(int x, int z) { return null; }
        }), "Missing native column");
        printFixture(forge, hit);
        printFixture(modern, exhausted);
    }

    private static final class Probe implements FrameRequest.Reader {
        final FrameRequest request;
        final boolean accept;
        int centers, columns;
        Probe(FrameRequest request, boolean accept) { this.request = request; this.accept = accept; }

        public FrameRequest.Center center(int x, int z) {
            check(request.allows(x, z, true) && !request.allows(x, z, false), "Wrong center request");
            check(columns == centers * 52, "Center inspected before all columns of previous row");
            ++centers;
            return new FrameRequest.Center(70, centers == 3 ? OTHER : PLAINS, centers != 2);
        }

        public FrameRequest.Column column(int x, int z) {
            check(!request.allows(x, z, true) && request.allows(x, z, false), "Wrong column request");
            if (columns == 0 && "forge".equals(request.side)) check(x == -624 && z == -432, "Wrong negative order");
            int at = columns++ % 52;
            int plains = !accept || centers == 1 ? 38 : centers == 4 ? 39 : 52;
            return new FrameRequest.Column(69, at < plains ? PLAINS : OTHER);
        }
    }

    private static void printFixture(FrameRequest request, FrameRequest.Capture result) {
        // An explicitly synthetic witness to the byte contract, on stdout only.
        System.out.println("FIXTURE_ONLY " + Base64.getEncoder().encodeToString(result.terrainBytes()));
        System.out.println(request.beginMarker(ID, PROBE));
        System.out.println(request.completeMarker(ID, result, SOURCE_STUB));
    }

    private interface Checked { void run() throws Exception; }
    private static void rejects(Checked op, String detail) throws Exception {
        try { op.run(); }
        catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains(detail), "Unexpected fault " + expected);
            return;
        }
        throw new AssertionError("Accepted " + detail);
    }

    private static void check(boolean test, String detail) { if (!test) throw new AssertionError(detail); }
}
