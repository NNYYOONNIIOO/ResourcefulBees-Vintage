package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.math.BlockPos;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import static com.teamresourceful.resourcefulbees.smoke.R75BeekeeperRestockProbe.*;

/** Read the normal shutdown checkpoint independently of the loaded entities, without opening it for writing. */
final class R75Anvil {
    private static final String TICKETS = "data/farmers_future_delight_workstations.dat";

    private R75Anvil() {}

    static JsonObject inspect(Path save, JsonObject writer) throws IOException {
        UUID owner = UUID.fromString(writer.get("villager").getAsString());
        BlockPos site = position(writer.getAsJsonArray("site"));
        BlockPos lastPos = position(writer.getAsJsonArray("entity_pos"));
        int cx = lastPos.getX() >> 4, cz = lastPos.getZ() >> 4;
        String region = "region/r." + (cx >> 5) + "." + (cz >> 5) + ".mca";
        NBTTagCompound chunk = readChunk(save.resolve(region), cx, cz).getCompoundTag("Level");
        require(chunk.getInteger("xPos") == cx && chunk.getInteger("zPos") == cz, "Wrong saved chunk");
        NBTTagList entities = chunk.getTagList("Entities", 10);
        NBTTagCompound raw = null;
        for (int i = 0; i < entities.tagCount(); i++) {
            NBTTagCompound row = entities.getCompoundTagAt(i);
            if (!row.hasUniqueId("UUID") || !owner.equals(row.getUniqueId("UUID"))) continue;
            require(raw == null && "minecraft:villager".equals(row.getString("id")), "Wrong or duplicate stored villager");
            raw = row;
        }
        require(raw != null, "The writer villager is not in the actual Anvil payload");
        require(raw.hasKey(MODERN, 10)
                && raw.getCompoundTag(MODERN).equals(raw.getCompoundTag("ForgeData").getCompoundTag(MODERN)),
                "FFD's two serialized modern trade compounds disagree");
        NBTTagList tickets = readCompressed(save.resolve(TICKETS)).getCompoundTag("data").getTagList("Claims", 10);
        int hits = 0;
        for (int i = 0; i < tickets.tagCount(); i++) {
            NBTTagCompound row = tickets.getCompoundTagAt(i);
            if (!site.equals(new BlockPos(row.getInteger("X"), row.getInteger("Y"), row.getInteger("Z")))) continue;
            require(owner.equals(new UUID(row.getLong("Most"), row.getLong("Least"))), "Wrong disk ticket owner");
            hits++;
        }
        require(hits == 1, "Expected exactly one persisted FFD ticket for the station");
        NBTTagCompound level = level(save);
        require(level.hasKey("Time", 4) && level.getLong("DayTime") == IDLE_TIME && level.getLong("RandomSeed") == SEED,
                "Wrong checkpoint world clocks or seed");
        JsonObject proof = new JsonObject();
        proof.addProperty("tick", level.getLong("Time"));
        proof.addProperty("day_time", level.getLong("DayTime"));
        proof.addProperty("seed", level.getLong("RandomSeed"));
        proof.addProperty("region", region);
        proof.addProperty("ticket_owner", owner.toString());
        proof.add("ticket_site", position(site));
        proof.add("state", state(raw));
        return proof;
    }

    static JsonObject state(NBTTagCompound entity) {
        NBTTagCompound data = entity.getCompoundTag("ForgeData");
        NBTTagCompound modern = data.getCompoundTag(MODERN);
        JsonObject proof = new JsonObject();
        proof.addProperty("villager", entity.getUniqueId("UUID").toString());
        proof.addProperty("xp", modern.getInteger("experience"));
        proof.addProperty("rank", modern.getInteger("level"));
        proof.addProperty("career_level", entity.getInteger("CareerLevel"));
        proof.addProperty("last_worked", data.getLong(WORKED));
        proof.add("binding", nbt(data.getCompoundTag(BINDING)));
        proof.add("modern_trades", nbt(modern));
        proof.add("offers", nbt(entity.getCompoundTag("Offers").getTagList("Recipes", 10)));
        return proof;
    }

    // Use JSON objects/lists for structural equality; non-string leaves preserve their SNBT type suffix.
    private static JsonElement nbt(NBTBase tag) {
        if (tag instanceof NBTTagCompound) {
            NBTTagCompound compound = (NBTTagCompound) tag;
            JsonObject row = new JsonObject();
            for (String key : compound.getKeySet()) row.add(key, nbt(compound.getTag(key)));
            return row;
        }
        if (tag instanceof NBTTagList) {
            NBTTagList list = (NBTTagList) tag;
            JsonArray row = new JsonArray();
            for (int i = 0; i < list.tagCount(); i++) row.add(nbt(list.get(i)));
            return row;
        }
        return new JsonPrimitive(tag instanceof NBTTagString ? ((NBTTagString) tag).getString() : tag.toString());
    }

    static JsonArray position(BlockPos pos) {
        JsonArray xyz = new JsonArray();
        xyz.add(pos.getX()); xyz.add(pos.getY()); xyz.add(pos.getZ());
        return xyz;
    }

    static BlockPos position(JsonArray xyz) { return new BlockPos(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt()); }

    static NBTTagCompound level(Path save) throws IOException { return readCompressed(save.resolve("level.dat")).getCompoundTag("Data"); }

    private static NBTTagCompound readCompressed(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) { return CompressedStreamTools.readCompressed(in); }
    }

    private static NBTTagCompound readChunk(Path path, int cx, int cz) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            require(file.length() > 8192 && file.length() % 4096 == 0, "Incomplete Anvil region");
            file.seek(4L * ((cx & 31) + 32 * (cz & 31)));
            int entry = file.readInt();
            long offset = 4096L * (entry >>> 8);
            int sectors = entry & 255;
            require(offset >= 8192 && sectors > 0 && offset + 4096L * sectors <= file.length(), "Invalid Anvil chunk offset");
            file.seek(offset);
            int length = file.readInt();
            require(length > 1 && length <= 4096 * sectors - 4, "Invalid Anvil chunk size");
            int compression = file.readUnsignedByte();
            require(compression == 1 || compression == 2, "Unknown Anvil compression");
            byte[] bytes = new byte[length - 1];
            file.readFully(bytes);
            InputStream payload = new ByteArrayInputStream(bytes);
            try (DataInputStream in = new DataInputStream(compression == 1 ? new GZIPInputStream(payload) : new InflaterInputStream(payload))) {
                return CompressedStreamTools.read(in);
            }
        }
    }
}
