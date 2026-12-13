package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.nbt.NBTTagCompound;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HiveOccupantTest {
    @Test
    public void keepsBothUpstreamIncrementsAndTheStrictReleaseCheck() {
        int[] thresholds = {1200, 960, 780, 600};
        int[] releaseTicks = {602, 482, 392, 302};
        for (HiveTier tier : HiveTier.values()) {
            int threshold = tier.minimumOccupation(600, true);
            assertEquals(thresholds[tier.ordinal()], threshold);
            assertEquals(600, tier.minimumOccupation(600, false));
            HiveOccupant occupant = new HiveOccupant(new NBTTagCompound(), threshold);
            for (int tick = 1; tick < releaseTicks[tier.ordinal()]; tick++) stepNotReleased(occupant);
            assertTrue(occupant.startTick());
        }
    }

    @Test
    public void elapsedTimeAndBeeIdentitySurviveSerialization() {
        NBTTagCompound data = new NBTTagCompound();
        data.setString("id", "resourcefulbees:coal_bee");
        data.setString("CustomName", "Coal Tester");
        data.setBoolean("HasNectar", true);
        data.setInteger("Age", -1000);
        HiveOccupant occupant = new HiveOccupant(data, 600);
        for (int i = 0; i < 200; i++) stepNotReleased(occupant);
        HiveOccupant loaded = HiveOccupant.read(occupant.write());
        assertTrue(loaded.hasNectar());
        assertEquals("resourcefulbees:coal_bee", loaded.type().toString());
        assertEquals("Coal Tester", loaded.releaseData(true).getString("CustomName"));
        assertEquals(-600, loaded.releaseData(true).getInteger("Age"));
        assertFalse(loaded.releaseData(true).hasKey("FlowerSearchCooldown"));
        assertFalse(loaded.releaseData(false).hasKey("FlowerSearchCooldown"));
        for (int i = 0; i < 101; i++) stepNotReleased(loaded);
        assertTrue(loaded.startTick());
    }

    @Test
    public void ageLockAndTypeSpecificCourtshipSurviveSerialization() {
        NBTTagCompound data = new NBTTagCompound();
        data.setInteger("Age", -6);
        data.setInteger("InLove", 100);
        NBTTagCompound forgeData = new NBTTagCompound();
        forgeData.setBoolean("ffdAgeLocked", true);
        data.setTag("ForgeData", forgeData);
        HiveOccupant occupant = new HiveOccupant(data, 600);
        for (int tick = 0; tick < 12; tick++) stepNotReleased(occupant);
        HiveOccupant loaded = HiveOccupant.read(occupant.write());
        NBTTagCompound resourceful = loaded.releaseData(true);
        NBTTagCompound nativeBee = loaded.releaseData(false);
        assertEquals(-6, resourceful.getInteger("Age"));
        assertEquals(-6, nativeBee.getInteger("Age"));
        assertEquals(100, resourceful.getInteger("InLove"));
        assertEquals(76, nativeBee.getInteger("InLove"));
        assertTrue(resourceful.getCompoundTag("ForgeData").getBoolean("ffdAgeLocked"));
        assertEquals(100, loaded.write().getCompoundTag("EntityData").getInteger("InLove"));
    }

    @Test
    public void releaseDoesNotApplyAnOldResourcefulBeeSearchClock() {
        NBTTagCompound data = new NBTTagCompound();
        data.setInteger("FlowerSearchCooldown", 347);
        HiveOccupant occupant = new HiveOccupant(data, 600);
        for (int tick = 0; tick < 12; tick++) stepNotReleased(occupant);
        HiveOccupant loaded = HiveOccupant.read(occupant.write());
        assertFalse(loaded.releaseData(true).hasKey("FlowerSearchCooldown"));
        // Leave unknown/native occupant data alone, rather than decrementing the extra tag.
        assertEquals(347, loaded.releaseData(false).getInteger("FlowerSearchCooldown"));
    }

    @Test
    public void comparatorTracksQueueSize() {
        for (HiveTier tier : HiveTier.values()) {
            assertEquals(0, tier.honeyLevel(0));
            assertEquals(tier == HiveTier.ONE ? 3 : 4, tier.honeyLevel(tier.maxCombs() - 1));
            assertEquals(5, tier.honeyLevel(tier.maxCombs()));
        }
        assertEquals(2, HiveTier.ONE.maxBees());
        assertEquals(8, HiveTier.FOUR.maxBees());
    }

    private static void stepNotReleased(HiveOccupant occupant) {
        assertFalse(occupant.startTick());
        occupant.advanceTick();
    }
}
