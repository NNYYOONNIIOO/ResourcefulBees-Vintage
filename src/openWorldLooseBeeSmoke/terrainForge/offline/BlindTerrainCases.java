package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import com.google.gson.JsonObject;
import net.minecraft.launchwrapper.LaunchClassLoader;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Geometry, encoding and CodeSource cases. No Minecraft classes or world on the test classpath. */
public final class BlindTerrainCases {
    private static final String RB = "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef";
    private static final String PLAINS = "minecraft:plains";
    private static final String FOREST = "minecraft:forest";

    public static void main(String[] args) throws Exception {
        checkJarSource(Paths.get(args[0]).toRealPath());
        verify(BlindTerrain.surfaceY(64, y -> y != 70) == 70, "Read the top non-air, even above the first layer");
        verify(BlindTerrain.surfaceY(64, y -> y != 63) == 63, "Search down past an empty top segment in the column");
        verify(BlindTerrain.surfaceY(240, y -> y != 255) == 255, "The last build-height block is measurable");
        rejects(() -> BlindTerrain.surfaceY(64, y -> true));
        rejects(() -> BlindTerrain.surfaceY(65, y -> false));
        rejects(() -> new BlindTerrain.Center(255, PLAINS, false));
        rejects(() -> new BlindTerrain.Column(-1, PLAINS));
        rejects(() -> new BlindTerrain.Column(63, null));
        rejects(() -> BlindTerrain.collect(new Fixture("missing-center"), RB, BlindTerrain.FORGE, BlindTerrain.FFD));
        rejects(() -> BlindTerrain.collect(new Fixture("missing-cell"), RB, BlindTerrain.FORGE, BlindTerrain.FFD));
        rejects(() -> BlindTerrain.collect(new Fixture("first"), RB, RB, BlindTerrain.FFD));

        emit("first", 1);
        emit("boundary", 4);
        emit("exhausted", 81);
    }

    private static void checkJarSource(Path jar) throws Exception {
        URL[] urls = {jar.toUri().toURL()};
        String name = LocalJar.class.getName();
        try (URLClassLoader ordinary = new URLClassLoader(urls, null);
             LaunchClassLoader launch = new LaunchClassLoader(urls)) {
            Class<?> direct = Class.forName(name, false, ordinary);
            Class<?> wrapped = Class.forName(name, false, launch);
            verify(direct.getClassLoader() == ordinary && wrapped.getClassLoader() == launch,
                    "Fixture did not come from both real loaders");
            verify("file".equals(direct.getProtectionDomain().getCodeSource().getLocation().getProtocol()), "Need a file CodeSource");
            verify("jar".equals(wrapped.getProtectionDomain().getCodeSource().getLocation().getProtocol()), "Need a LaunchWrapper jar CodeSource");
            verify(LocalJar.codeSource(direct).toRealPath().equals(jar) && LocalJar.codeSource(wrapped).toRealPath().equals(jar),
                    "Both code sources must resolve to the actual local archive");
        }
    }

    private static void emit(String scenario, int expectedCandidates) {
        Fixture source = new Fixture(scenario);
        JsonObject result = BlindTerrain.collect(source, RB, BlindTerrain.FORGE, BlindTerrain.FFD);
        verify(source.candidates == expectedCandidates && source.cells == expectedCandidates * 52,
                "Expected a complete prefix and no reading after the first qualifying row: " + scenario);
        System.out.println(scenario + "\t" + result);
    }

    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("Expected missing or unrepresentable input to fail collection");
    }

    private static void verify(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Fixture implements BlindTerrain.Source {
        final String scenario;
        int candidates;
        int cells;
        int indexInRow;

        Fixture(String scenario) {
            this.scenario = scenario;
        }

        @Override public BlindTerrain.Center center(int x, int z) {
            verify(candidates * 52 == cells, "Skipped cells before the next center");
            candidates++;
            indexInRow = 0;
            if ("missing-center".equals(scenario)) return null;
            String biome = "boundary".equals(scenario) && candidates == 3 ? FOREST : PLAINS;
            boolean dryClear = !"boundary".equals(scenario) || candidates != 2;
            return new BlindTerrain.Center(64, biome, dryClear);
        }

        @Override public BlindTerrain.Column surface(int x, int z) {
            cells++;
            indexInRow++;
            if ("missing-cell".equals(scenario) && indexInRow == 51) return null;
            int plains;
            if ("boundary".equals(scenario)) {
                plains = candidates == 1 ? 38 : candidates == 4 ? 39 : 52;
            } else {
                plains = "exhausted".equals(scenario) ? 38 : 39;
            }
            return new BlindTerrain.Column(63, indexInRow <= plains ? PLAINS : FOREST);
        }
    }

    private BlindTerrainCases() {}
}
