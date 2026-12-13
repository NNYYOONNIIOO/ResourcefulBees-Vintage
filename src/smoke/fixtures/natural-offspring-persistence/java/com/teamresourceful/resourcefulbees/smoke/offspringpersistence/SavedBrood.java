package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants.NBT;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.SPECIES;
import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Read-only inspection of the final 1.12 Anvil files, before the verifier opens the world. */
final class SavedBrood {
    private static final int SECTOR = 4096;
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    final BroodSnapshot snapshot;
    final Map<String, ChunkWitness> chunks = new TreeMap<>();
    int regionsScanned, chunksScanned;
    CourierClockWitness.Stored courier;

    private SavedBrood(long tick) { snapshot = new BroodSnapshot(tick); }

    static SavedBrood inspect(Path world, String name, long seed, BroodSnapshot written,
                              CourierClockWitness.Stored writtenCourier) throws IOException {
        NBTTagCompound level;
        try (InputStream input = Files.newInputStream(world.resolve("level.dat"))) {
            level = CompressedStreamTools.readCompressed(input).getCompoundTag("Data");
        }
        require(name.equals(level.getString("LevelName")) && seed == level.getLong("RandomSeed")
                && level.hasKey("Time", NBT.TAG_LONG), "Unexpected level.dat metadata");
        SavedBrood saved = new SavedBrood(level.getLong("Time"));
        long ticks = saved.snapshot.worldTick - written.worldTick;
        require(ticks >= 0 && ticks <= 40, "Explicit save to shutdown advanced " + ticks + " world ticks (expected 0..40)");
        Map<String, String> roles = written.rolesByUuid();
        try (DirectoryStream<Path> regions = Files.newDirectoryStream(world.resolve("region"), "r.*.*.mca")) {
            for (Path region : regions) saved.readRegion(region, roles, writtenCourier);
        }
        require(saved.snapshot.bees.keySet().equals(written.bees.keySet()), "Anvil is missing tracked brood members: "
                + saved.snapshot.bees.keySet());
        saved.snapshot.bees.forEach((role, bee) -> bee.expectAfter(written.bees.get(role), ticks, "Final Anvil " + role));
        if (writtenCourier != null) {
            require(saved.courier != null, "Anvil is missing the stored courier");
            saved.courier.expectFrom(writtenCourier, ticks, "Final Anvil courier");
        }
        return saved;
    }

    private void readRegion(Path path, Map<String, String> roles,
                            CourierClockWitness.Stored writtenCourier) throws IOException {
        require(++regionsScanned <= 32 && !Files.isSymbolicLink(path), "Unexpected private Anvil region layout");
        String name = path.getFileName().toString();
        Matcher region = REGION.matcher(name);
        require(region.matches(), "Invalid region name " + name);
        int rx = Integer.parseInt(region.group(1)), rz = Integer.parseInt(region.group(2));
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            for (int slot = 0; slot < 1024; slot++) {
                file.seek(slot * 4L);
                int address = file.readInt();
                if (address == 0) continue;
                require(++chunksScanned <= 2048, "Private world's Anvil scan exceeded 2048 chunks");
                long offset = (address >>> 8) * (long) SECTOR;
                int sectors = address & 255;
                require(offset >= 2 * SECTOR && sectors > 0 && offset + sectors * SECTOR <= file.length(),
                        "Bad Anvil sector address in " + name);
                file.seek(offset);
                int size = file.readInt();
                int codec = file.readUnsignedByte();
                // The stock 1.12 chunk writer uses zlib (type 2).
                require(size > 1 && size <= sectors * SECTOR - 4 && codec == 2, "Bad Anvil payload in " + name);
                byte[] compressed = new byte[size - 1];
                file.readFully(compressed);
                try (DataInputStream input = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed)))) {
                    NBTTagCompound level = CompressedStreamTools.read(input, new NBTSizeTracker(8L << 20)).getCompoundTag("Level");
                    readChunk(level, name, rx * 32 + slot % 32, rz * 32 + slot / 32, roles, writtenCourier);
                }
            }
        }
    }

    private void readChunk(NBTTagCompound level, String region, int x, int z, Map<String, String> roles,
                           CourierClockWitness.Stored writtenCourier) {
        if (writtenCourier != null && x == (writtenCourier.x >> 4) && z == (writtenCourier.z >> 4)) {
            NBTTagList tiles = level.getTagList("TileEntities", NBT.TAG_COMPOUND);
            for (int n = 0; n < tiles.tagCount(); n++) {
                NBTTagCompound tag = tiles.getCompoundTagAt(n);
                if (tag.getInteger("x") == writtenCourier.x && tag.getInteger("y") == writtenCourier.y
                        && tag.getInteger("z") == writtenCourier.z) {
                    long lastUpdate = level.getLong("LastUpdate");
                    require(courier == null && level.getInteger("xPos") == x && level.getInteger("zPos") == z
                                    && lastUpdate == snapshot.worldTick,
                            "Courier tile duplicated or saved at a different tick");
                    courier = CourierClockWitness.Stored.read(tag);
                    chunks.put("storedCourier", new ChunkWitness(region, x, z, lastUpdate));
                }
            }
        }
        NBTTagList entities = level.getTagList("Entities", NBT.TAG_COMPOUND);
        for (int n = 0; n < entities.tagCount(); n++) {
            NBTTagCompound tag = entities.getCompoundTagAt(n);
            String uuid = tag.hasUniqueId("UUID") ? tag.getUniqueId("UUID").toString() : null;
            require(writtenCourier == null || !writtenCourier.bee.uuid.equals(uuid),
                    "The stored courier was also saved as a world entity");
            String role = uuid == null ? null : roles.get(uuid);
            if (role == null && !SPECIES.contains(tag.getString("id"))) continue;
            require(role != null, "Unexpected saved brood species without a tracked UUID: " + tag.getString("id"));
            BroodSnapshot.Bee bee = BroodSnapshot.Bee.disk(tag);
            long lastUpdate = level.getLong("LastUpdate");
            require(level.getInteger("xPos") == x && level.getInteger("zPos") == z && lastUpdate == snapshot.worldTick,
                    "Bee chunk coordinates or LastUpdate disagree with final level time: " + bee.species);
            require(snapshot.bees.putIfAbsent(role, bee) == null, "Duplicate saved " + role);
            chunks.put(role, new ChunkWitness(region, x, z, lastUpdate));
        }
    }

    private static final class ChunkWitness {
        final String region;
        final int x, z;
        final long lastUpdate;

        ChunkWitness(String region, int x, int z, long lastUpdate) {
            this.region = region;
            this.x = x;
            this.z = z;
            this.lastUpdate = lastUpdate;
        }
    }
}
