package rb26.r89survey;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import rb26.r89survey.SurveyLane.Phase;

import static rb26.r89survey.SurveyLane.PLAINS;

/** Only synthetic values, run with no Minecraft, NeoForge, or mod JARs on the JVM classpath. */
public final class SurveyLaneFixture {
    private static final String OTHER = "minecraft:forest";
    private static final List<String> SEALS = List.of(".screen.json", ".shortlist.json", ".exact.json");

    private static final class Fake implements SurveyLane.Reader {
        final int profile;
        final List<Object> reads = new ArrayList<>();
        int seals, centers;
        boolean firstMiss;

        Fake(int profile) { this.profile = profile; }

        @Override
        public SurveyLane.Surface surface(Phase phase, SurveyLane.Xz p) {
            check(phase == Phase.SCREEN_SURFACE ? seals == 0 : phase == Phase.EXACT_SURFACE && seals == 2,
                    "Surface read crossed an unsealed boundary");
            reads.add(List.of(phase.name(), p.wire()));
            boolean plains = switch (profile) {
                case 1 -> true;
                case 2 -> Math.floorMod(p.x() / 16 + 3 * (p.z() / 16), 7) < 3;
                case 3 -> !p.coarse();
                case 4 -> !p.coarse() && !firstMiss;
                default -> throw new AssertionError("Unknown fixture profile");
            };
            if (phase == Phase.EXACT_SURFACE) firstMiss = false;
            return new SurveyLane.Surface(-64 + Math.floorMod(p.x() * 23 - p.z() * 31, 384), plains ? PLAINS : OTHER);
        }

        @Override
        public SurveyLane.Center center(SurveyLane.Xz p) {
            check(seals == 2, "Center read before the shortlist was sealed");
            reads.add(List.of(Phase.EXACT_CENTER.name(), p.wire()));
            centers++;
            firstMiss = true;
            return new SurveyLane.Center(64, profile == 1 && centers == 2 ? OTHER : PLAINS, profile != 1 || centers != 1);
        }
    }

    public static void main(String[] args) throws IOException {
        byte[] design = Files.readAllBytes(Path.of(args[0]));
        Path scratch = Path.of(args[1]);
        for (int i = 1; i <= 4; i++) {
            String name = "s0" + i + "-reference";
            var lane = SurveyLane.bind(name, design);
            var fake = new Fake(i);
            Path output = Files.createDirectory(scratch.resolve(name));
            var result = lane.read(fake, (filename, raw) -> {
                check(filename.equals(name + SEALS.get(fake.seals)), "Wrong seal order");
                Files.write(output.resolve(filename), raw, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                fake.seals++;
            });
            check(fake.seals == 3 && result.nativeReads() == fake.reads.size() && result.rows().size() == fake.centers,
                    "Wrong read or output counts");
            check(result.qualified() == (i == 1 || i == 3) && fake.centers == switch (i) {
                case 1 -> 3;
                case 3 -> 1;
                default -> 12;
            }, "Unexpected prefix end");
            Files.write(output.resolve("reads.fixture.json"), SurveyLane.canonical(fake.reads));
        }

        byte[] changed = design.clone();
        changed[23] ^= 1;
        rejected(() -> SurveyLane.bind("s01-reference", changed));
        rejected(() -> SurveyLane.bind("s01-reference", Arrays.copyOf(design, design.length - 1)));
        rejected(() -> SurveyLane.bind("s01-forge", design));
        rejectFailedSeal(design, 0);
        rejectFailedSeal(design, 1);
        System.out.println("FIXTURE_ONLY: 4 lane profiles, 3 design/lane rejections, 2 pre-exact seal failures");
    }

    private static void rejectFailedSeal(byte[] design, int failAt) {
        var fake = new Fake(1);
        try {
            SurveyLane.bind("s01-reference", design).read(fake, (filename, raw) -> {
                if (fake.seals == failAt) throw new IOException("synthetic seal failure");
                fake.seals++;
            });
            throw new AssertionError("Unsealed artifact was accepted");
        } catch (IOException expected) {
            check(fake.seals == failAt && fake.reads.size() == 792 && fake.centers == 0, "Failed seal allowed an exact read");
        }
    }

    private static void rejected(Runnable operation) {
        try {
            operation.run();
            throw new AssertionError("Wrong design or lane was accepted");
        } catch (IllegalStateException expected) {
            // Exact failure is not counted as a terrain result.
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
