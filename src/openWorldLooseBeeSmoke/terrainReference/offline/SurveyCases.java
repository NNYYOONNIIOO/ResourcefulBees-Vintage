package rb26.terrainreference;

import com.google.gson.Gson;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/** JDK/Gson fixture checks. No native game objects are constructed. */
public final class SurveyCases {
    private static final String PLAINS = "minecraft:plains", FOREST = "minecraft:forest";

    public static void main(String[] args) throws Exception {
        Path tmp = Path.of(args[0]);
        Map<String, String> artifacts = Map.of("rb", args[1], "patched", args[2], "neoforge", args[3], "olympus", args[4]);
        var first = new Fixture(false);
        var survey = BlindTerrain.collect(first);
        check(survey.anchorReady() && survey.candidates().size() == 4 && first.reads == 4 * 52,
                "38 Plains, a wrong biome, and unsafe geometry must each lose before the first 39-cell match");
        check(Arrays.equals(survey.candidates().getLast().center().pos(), new int[]{64, 70, 0}), "Tie order changed");
        Files.writeString(tmp.resolve("fixture-first.json"), new Gson().toJson(survey.terrain(artifacts)));

        var all = new Fixture(true);
        survey = BlindTerrain.collect(all);
        check(!survey.anchorReady() && all.reads == 81 * 52 && survey.candidates().size() == 81,
                "Even a known wrong center biome requires every raw column");
        Files.writeString(tmp.resolve("fixture-exhausted.json"), new Gson().toJson(survey.terrain(artifacts)));

        rejects(() -> BlindTerrain.collect(new Fixture(false) {
            @Override public BlindTerrain.Column column(int x, int z) {
                return reads == 51 ? null : super.column(x, z);
            }
        }), "Missing last cell cannot complete a row");
        rejects(() -> BlindTerrain.collect(new Fixture(false) {
            @Override public BlindTerrain.Center center(int x, int z) { return new BlindTerrain.Center(319, PLAINS, false); }
        }), "Out-of-bounds head cannot be represented by a clamped center");
        rejects(() -> BlindTerrain.collect(new Fixture(false) {
            @Override public BlindTerrain.Column column(int x, int z) { return new BlindTerrain.Column(-65, PLAINS); }
        }), "Out-of-bounds native surface cannot be published");
        rejects(() -> BlindTerrain.collect(new Fixture(false) {
            @Override public BlindTerrain.Column column(int x, int z) { return new BlindTerrain.Column(65, null); }
        }), "Missing native biome cannot be replaced");
        check(BlindTerrain.surfaceY(y -> y > 65 || y == 64) == 65, "Top block is the highest non-air state");
        check(BlindTerrain.surfaceY(y -> y != -64) == -64, "Minimum build height may contain a surface block");
        rejects(() -> BlindTerrain.surfaceY(y -> true), "All air has no surface to record");
        System.out.println("Blind terrain Java fixtures passed (surveys, bounds and missing evidence)");
    }

    private static class Fixture implements BlindTerrain.Surface {
        final boolean all;
        int row = -1, cells, reads;

        Fixture(boolean all) { this.all = all; }

        @Override public BlindTerrain.Center center(int x, int z) {
            check(row == -1 || cells == 52, "Candidate changed before all of its cells were read");
            row++;
            cells = 0;
            check(all || row <= 3, "Read past the first match");
            return new BlindTerrain.Center(70, all || row == 1 ? FOREST : PLAINS, row != 2);
        }

        @Override public BlindTerrain.Column column(int x, int z) {
            int plains = all ? 52 : switch (row) { case 0 -> 38; case 3 -> 39; default -> 52; };
            reads++;
            return new BlindTerrain.Column(69, cells++ < plains ? PLAINS : FOREST);
        }
    }

    private static void rejects(Runnable test, String detail) {
        try { test.run(); }
        catch (IllegalStateException expected) { return; }
        throw new AssertionError(detail);
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
