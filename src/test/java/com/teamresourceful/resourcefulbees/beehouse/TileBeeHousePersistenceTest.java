package com.teamresourceful.resourcefulbees.beehouse;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.Assert.assertEquals;

public class TileBeeHousePersistenceTest {
    @Test public void damagedAndDuplicateEntriesDoNotHideLaterSavedBees() throws IOException {
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("00000000-0000-0000-0000-000000000002");
        NBTTagList occupants = new NBTTagList();
        occupants.appendTag(occupant(first, null));
        occupants.appendTag(occupant(first, "resourcefulbees:first_bee"));
        occupants.appendTag(occupant(first, "resourcefulbees:first_bee"));
        occupants.appendTag(occupant(second, "resourcefulbees:second_bee"));
        NBTTagCompound interruptedSave = new NBTTagCompound();
        interruptedSave.setTag("Bees", occupants);
        interruptedSave = compressedRoundTrip(interruptedSave);

        TestBeeHouse restored = new TestBeeHouse();
        restored.readFromNBT(interruptedSave);

        assertEquals(Arrays.asList(first, second), Arrays.asList(restored.bees().get(0).id(), restored.bees().get(1).id()));
        assertEquals(2, restored.bees().size());
        assertEquals(120, ApiaryOccupant.read(restored.bees().get(0).write()).ticks());
        assertEquals(120, ApiaryOccupant.read(restored.bees().get(1).write()).ticks());
    }

    private static NBTTagCompound occupant(UUID id, String entityType) {
        NBTTagCompound entity = new NBTTagCompound();
        entity.setUniqueId("UUID", id);
        if (entityType == null) entity.setInteger("id", 17);
        else entity.setString("id", entityType);
        NBTTagCompound occupant = new NBTTagCompound();
        occupant.setTag("EntityData", entity);
        occupant.setString("DisplayName", "{\"text\":\"Stored bee\"}");
        occupant.setInteger("MinOccupationTicks", 600);
        occupant.setInteger("TicksInHive", 120);
        return occupant;
    }

    private static NBTTagCompound compressedRoundTrip(NBTTagCompound tag) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(tag, bytes);
        return CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static final class TestBeeHouse extends TileBeeHouse {
        @Override protected int capacity() { return 2; }
        @Override protected int maxSavedOccupants() { return 2; }
        @Override protected int occupationTime(EntityResourcefulBee bee) { return 600; }
        @Override protected void deliverNectar(EntityResourcefulBee bee) { }
    }
}
