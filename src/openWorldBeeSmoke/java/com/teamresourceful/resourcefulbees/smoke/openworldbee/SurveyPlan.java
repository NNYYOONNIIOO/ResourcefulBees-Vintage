package com.teamresourceful.resourcefulbees.smoke.openworldbee;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.init.Biomes;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

final class SurveyPlan {
    private static final long PILOT_SEED = 1313166164L;
    private static final String PILOT_SHA = "597621378f9ddf9f038525973e5654708912db5e8dadadae6a25844bb5085f01";
    private static final String MS01_SHA = "339c22a14b556367804fa0b33375506b05c883b4e61373adb8e6eb50f93c377f";
    private static final String MS02_SHA = "73cb65b248220a11c06abdd55ad2ee14cbd7409efff2c14a6312d52e1ab59cba";
    static final long DRAW_SEED = 0x52424652414d45L;
    static final int LOW = -48, HIGH = 47, DRAW_COUNT = 128, MIN_PLAINS = 12, HALO = 1;
    static final int[] OFFSETS = {2, 6, 10, 14};
    static final int MAX_LOADED = 4096;
    static final Comparator<Cell> PROVIDER_ORDER = Comparator.comparingInt((Cell c) -> c.z).thenComparingInt(c -> c.x);
    private static final Comparator<Cell> HASH_TIE = Comparator.comparingInt((Cell c) -> c.x).thenComparingInt(c -> c.z);
    final JsonArray masks = new JsonArray();
    final Map<Long, Integer> eligibleMasks = new HashMap<>();
    final List<Cell> frame = new ArrayList<>();
    final List<Cell> selected = new ArrayList<>();
    final List<Cell> requests;

    SurveyPlan(BiomeProvider provider) {
        // Native 2-D column biome index, same layer as ChunkGeneratorOverworld's
        // stored biome array. No chunk loader, structures, climate RNG or block reads.
        Biome[] biomes = null;
        Map<Cell, String> rank = new HashMap<>();
        for (int z = LOW; z <= HIGH; z++) {
            for (int x = LOW; x <= HIGH; x++) {
                biomes = provider.getBiomes(biomes, x << 4, z << 4, 16, 16, false);
                int mask = mask(biomes);
                masks.add(mask);
                if (Integer.bitCount(mask) < MIN_PLAINS) continue;
                Cell cell = new Cell(x, z);
                eligibleMasks.put(cell.key(), mask);
                frame.add(cell);
                String salt = "rb-world-distribution/v1/census/" + DRAW_SEED + "/" + x + "/" + z;
                rank.put(cell, sha(salt.getBytes(StandardCharsets.US_ASCII)));
            }
        }
        TreeSet<Cell> requestSet = new TreeSet<>(PROVIDER_ORDER);
        if (frame.size() >= DRAW_COUNT) {
            List<Cell> ranked = new ArrayList<>(frame);
            ranked.sort(Comparator.comparing((Cell c) -> rank.get(c)).thenComparing(HASH_TIE));
            selected.addAll(ranked.subList(0, DRAW_COUNT));
            for (Cell cell : selected) {
                for (int dz = -HALO; dz <= HALO; dz++) {
                    for (int dx = -HALO; dx <= HALO; dx++) requestSet.add(new Cell(cell.x + dx, cell.z + dz));
                }
            }
        }
        requests = Collections.unmodifiableList(new ArrayList<>(requestSet));
    }

    static final class Protocol {
        final long seed;
        final String digest;
        private Protocol(long seed, String digest) { this.seed = seed; this.digest = digest; }
    }

    private static String seedField(long seed) { return "  \"world_seed\": " + seed + ","; }

    static Protocol bindProtocol(String seedText, String digest, byte[] raw) {
        OpenWorldBeeProbe.require(seedText != null && digest != null, "Missing pinned Plains launch seed/SHA");
        long seed = Long.parseLong(seedText);
        String pin = seed == PILOT_SEED ? PILOT_SHA : seed == 0L ? MS01_SHA : seed == -7046029254386353131L ? MS02_SHA : null;
        OpenWorldBeeProbe.require(Long.toString(seed).equals(seedText) && digest.equals(pin), "Wrong pinned Plains launch seed/SHA");
        OpenWorldBeeProbe.require(sha(raw).equals(digest), "Staged Plains protocol SHA-256 mismatch");
        String text = new String(raw, StandardCharsets.ISO_8859_1);  // Lossless byte view.
        String field = seedField(seed);
        int off = text.indexOf(field);
        OpenWorldBeeProbe.require(off >= 0 && off == text.lastIndexOf(field), "Missing or ambiguous Plains seed field");
        byte[] pilot = (text.substring(0, off) + seedField(PILOT_SEED) + text.substring(off + field.length()))
                .getBytes(StandardCharsets.ISO_8859_1);
        OpenWorldBeeProbe.require(sha(pilot).equals(PILOT_SHA), "Plains protocol differs from the pilot outside the seed");
        return new Protocol(seed, digest);
    }

    JsonObject json(String runId, Protocol protocol) {
        JsonObject plan = new JsonObject();
        plan.addProperty("schema", "rb-open-world-forge/plains-plan-v1");
        plan.addProperty("run_id", runId);
        plan.addProperty("protocol_sha256", protocol.digest);
        plan.addProperty("world_seed", protocol.seed);
        plan.addProperty("scout_source", "native_overworld_biome_index_without_chunk_load");
        plan.add("plains_masks", masks);
        plan.add("frame", cells(frame));
        plan.addProperty("draw_seed", DRAW_SEED);
        plan.addProperty("draw_count", DRAW_COUNT);
        plan.add("selected", cells(selected));
        plan.add("provider_requests", cells(requests));
        return plan;
    }

    static int mask(Biome[] biomes) {
        int mask = 0, bit = 0;
        for (int z : OFFSETS) {
            for (int x : OFFSETS) {
                OpenWorldBeeProbe.require(biomes[z * 16 + x] != null, "Null scout/census biome");
                if (biomes[z * 16 + x] == Biomes.PLAINS) mask |= 1 << bit;
                bit++;
            }
        }
        return mask;
    }

    static JsonArray cells(Iterable<Cell> cells) {
        JsonArray array = new JsonArray();
        for (Cell cell : cells) array.add(cell.json());
        return array;
    }

    static JsonArray xyz(int x, int y, int z) {
        JsonArray array = new JsonArray();
        array.add(x);
        array.add(y);
        array.add(z);
        return array;
    }

    static String writeNew(Path path, JsonObject json) throws IOException {
        byte[] bytes = (new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(json) + "\n").getBytes(StandardCharsets.UTF_8);
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
        return sha(bytes);
    }

    static String sha(byte[] input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input);
            StringBuilder out = new StringBuilder();
            for (byte b : hash) {
                out.append(Character.forDigit((b >>> 4) & 15, 16));
                out.append(Character.forDigit(b & 15, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static final class Cell {
        final int x, z;
        Cell(int x, int z) { this.x = x; this.z = z; }
        long key() { return key(x, z); }
        static long key(int x, int z) { return (x & 0xffffffffL) | (long) z << 32; }
        JsonArray json() {
            JsonArray result = new JsonArray();
            result.add(x);
            result.add(z);
            return result;
        }
        @Override public String toString() { return x + "," + z; }
    }
}
