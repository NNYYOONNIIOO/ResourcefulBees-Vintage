package com.teamresourceful.resourcefulbees.smoke.courierrecovery;

import com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.Bee;
import com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.Snapshot;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.common.util.Constants.NBT;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.InflaterInputStream;

import static com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.*;

/** Targeted read-only variant of the committed natural-offspring SavedBrood Anvil check. */
final class CourierCheckpointAnvil {
    private static final int SECTOR = 4096;

    static Snapshot inspect(Path world, String name, long seed, CourierRecoveryScenario scenario, Snapshot writer) throws IOException {
        NBTTagCompound level;
        try (InputStream input = Files.newInputStream(world.resolve("level.dat"))) {
            level = CompressedStreamTools.readCompressed(input).getCompoundTag("Data");
        }
        require(name.equals(level.getString("LevelName")) && seed == level.getLong("RandomSeed")
                && level.hasKey("Time", NBT.TAG_LONG) && level.getLong("Time") == writer.worldTick,
                "level.dat does not describe the exact explicit writer checkpoint");
        double[] before = writer.bee.position;
        Map<Long, NBTTagCompound> chunks = new LinkedHashMap<>();
        for (BlockPos pos : new BlockPos[]{HOME, SOURCE.pos, OLD.pos, EDITED.pos,
                new BlockPos(MathHelper.floor(before[0]), 100, MathHelper.floor(before[2]))}) {
            int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
            long key = ((long) cx << 32) | (cz & 0xffffffffL);
            if (!chunks.containsKey(key)) chunks.put(key, chunk(world, cx, cz));
        }
        Bee savedBee = null;
        Map<BlockPos, NBTTagCompound> tiles = new LinkedHashMap<>();
        for (NBTTagCompound chunk : chunks.values()) {
            NBTTagList entities = chunk.getTagList("Entities", NBT.TAG_COMPOUND);
            for (int i = 0; i < entities.tagCount(); i++) {
                NBTTagCompound tag = entities.getCompoundTagAt(i);
                if (!SPECIES.toString().equals(tag.getString("id")) && !WORKER.equals(tag.getUniqueId("UUID"))) continue;
                require(savedBee == null && SPECIES.toString().equals(tag.getString("id"))
                        && tag.hasUniqueId("UUID") && WORKER.equals(tag.getUniqueId("UUID")) && !tag.getBoolean("NoAI"),
                        "Unexpected, replaced, duplicated or AI-disabled courier in the shipment chunks");
                NBTTagList position = tag.getTagList("Pos", NBT.TAG_DOUBLE);
                require(position.tagCount() == 3, "Missing courier coordinates in Anvil");
                savedBee = scenario.readBee(WORKER, new double[]{position.getDoubleAt(0), position.getDoubleAt(1), position.getDoubleAt(2)},
                        tag.getCompoundTag("Courier"));
            }
            NBTTagList blockEntities = chunk.getTagList("TileEntities", NBT.TAG_COMPOUND);
            for (int i = 0; i < blockEntities.tagCount(); i++) {
                NBTTagCompound tag = blockEntities.getCompoundTagAt(i);
                BlockPos pos = tilePosition(tag);
                if (pos.equals(HOME) || pos.equals(SOURCE.pos) || pos.equals(OLD.pos) || pos.equals(EDITED.pos)) {
                    require(tiles.put(pos, tag) == null, "Duplicate Anvil tile at " + pos);
                }
            }
        }
        require(savedBee != null && tiles.size() == 4 && "resourcefulbees:colony_controller".equals(tiles.get(HOME).getString("id")),
                "The checkpoint lacks its live worker, controller or endpoints");
        for (BlockPos pos : new BlockPos[]{SOURCE.pos, OLD.pos, EDITED.pos}) {
            require(CourierRecoveryProbe.PORT_ID.toString().equals(tiles.get(pos).getString("id")), "Unexpected saved capability port at " + pos);
        }
        return new Snapshot(level.getLong("Time"), savedBee, scenario.readController(tiles.get(HOME)),
                scenario.readPort(tiles.get(SOURCE.pos), CourierRecoveryPort.Role.SOURCE, SOURCE.pos),
                scenario.readPort(tiles.get(OLD.pos), CourierRecoveryPort.Role.OLD, OLD.pos),
                scenario.readPort(tiles.get(EDITED.pos), CourierRecoveryPort.Role.EDITED, EDITED.pos));
    }

    private static NBTTagCompound chunk(Path world, int cx, int cz) throws IOException {
        Path path = world.resolve("region").resolve("r." + (cx >> 5) + "." + (cz >> 5) + ".mca");
        require(Files.isRegularFile(path) && !Files.isSymbolicLink(path), "Missing or linked Anvil region " + path);
        int slot = (cx & 31) + (cz & 31) * 32;
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            file.seek(slot * 4L);
            int address = file.readInt(), sectors = address & 255;
            long offset = (address >>> 8) * (long) SECTOR;
            require(offset >= 2 * SECTOR && sectors > 0 && offset + sectors * SECTOR <= file.length(),
                    "Missing or truncated sector for chunk " + cx + "," + cz);
            file.seek(offset);
            int size = file.readInt(), codec = file.readUnsignedByte();
            require(codec == 2 && size > 1 && size <= sectors * SECTOR - 4, "Bad stock 1.12 Anvil payload");
            byte[] compressed = new byte[size - 1];
            file.readFully(compressed);
            try (DataInputStream input = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed)))) {
                NBTTagCompound level = CompressedStreamTools.read(input, new NBTSizeTracker(8L << 20)).getCompoundTag("Level");
                require(level.hasKey("xPos", NBT.TAG_INT) && level.hasKey("zPos", NBT.TAG_INT)
                        && level.getInteger("xPos") == cx && level.getInteger("zPos") == cz, "Chunk coordinates disagree with its slot");
                return level;
            }
        }
    }
}
