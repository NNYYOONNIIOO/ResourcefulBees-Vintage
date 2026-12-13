package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import com.google.gson.JsonObject;
import rb.openworldloose.multiframe.FrameRequest;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

import static com.teamresourceful.resourcefulbees.smoke.terrainforge.BlindTerrain.require;

/** Lane-only binding for the existing headless Forge lifecycle; no fallback to the old scout. */
final class MultiFrameLane {
    static final String PROPERTY = "rb.forgeTerrainMulti.";
    private static final Path TERRAIN = Paths.get("terrain.json");
    private static final Path SOURCE = Paths.get("terrain-source.json");
    static final Path PROBE = Paths.get("rb-open-world-loose-bee-multiframe-forge.jar");
    static final String PORT_SHA = "6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149";

    final FrameRequest request;
    final String run, world;

    static MultiFrameLane load(String run) throws IOException {
        String index = System.getProperty(PROPERTY + "seedIndex");
        require(index != null && index.matches("[1-4]"), "Expected an explicit multiframe seed index 1-4");
        return new MultiFrameLane(run, FrameRequest.load("forge", Integer.parseInt(index), System.getProperty(PROPERTY + "band")));
    }

    private MultiFrameLane(String run, FrameRequest request) {
        this.request = request;
        this.run = run;
        this.world = FrameRequest.worldName(run);
    }

    void requireFresh() {
        for (Path path : Arrays.asList(Paths.get(world), Paths.get("saves"), Paths.get("server.properties"),
                Paths.get("eula.txt"), TERRAIN, SOURCE)) {
            require(Files.notExists(path, LinkOption.NOFOLLOW_LINKS), "Expected a fresh profile: " + path);
        }
    }

    static JsonObject boundary(long gameTime, long dayTime, int players, int loaded, int expected) {
        require(gameTime == 0 && dayTime == 0 && players == 0 && loaded == expected,
                "Changed native pre-population boundary");
        JsonObject data = new JsonObject();
        data.addProperty("game_time", gameTime);
        data.addProperty("day_time", dayTime);
        data.addProperty("players", players);
        data.addProperty("loaded_chunks", loaded);
        data.addProperty("populated_chunks", 0); // zero preload / NativeSurface's per-chunk population audit
        return data;
    }

    byte[] source(FrameRequest.Capture capture, JsonObject before, JsonObject after,
                  String rb, String forge, String ffd, String probe) {
        JsonObject evidence = request.identity(run);
        evidence.addProperty("schema", FrameRequest.SOURCE_SCHEMA);
        evidence.addProperty("world", world);
        evidence.addProperty("dimension", "minecraft:overworld");
        evidence.addProperty("preset", "normal");
        evidence.addProperty("phase", "pre_population_native_chunks");
        evidence.addProperty("terrain_sha256", capture.terrainSha256);
        JsonObject loaded = new JsonObject();
        loaded.addProperty("rb", rb);
        loaded.addProperty("forge", forge);
        loaded.addProperty("ffd", ffd);
        loaded.addProperty("probe", probe);
        evidence.add("loaded_sha256", loaded);
        evidence.add("before", before);
        evidence.add("after", after);
        return (evidence + "\n").getBytes(StandardCharsets.UTF_8);
    }

    String publish(FrameRequest.Capture capture, byte[] sourceRaw) throws IOException {
        // Check binding before writes, then report completion only when both original files are durable.
        String complete = request.completeMarker(run, capture, sourceRaw);
        write(TERRAIN, capture.terrainBytes());
        write(SOURCE, sourceRaw);
        return complete;
    }

    private static void write(Path path, byte[] raw) throws IOException {
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(raw);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
    }
}
