package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.nbt.NBTTagCompound;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertEquals;

public class BeeInContainerTest {
    @Test public void portableCourtshipLosesOneIntervalAndKeepsAttribution() {
        UUID player = new UUID(4L, 2L);
        NBTTagCompound bee = new NBTTagCompound();
        bee.setInteger("InLove", 600);
        bee.setInteger("FeedCount", 4);
        bee.setUniqueId("LoveCause", player);
        BeeInContainer.advanceOccupantClocks(bee, 300);
        assertEquals(300, bee.getInteger("InLove"));
        BeeInContainer.advanceOccupantClocks(bee, 299);
        assertEquals(1, bee.getInteger("InLove"));
        BeeInContainer.advanceOccupantClocks(bee, 2);
        assertEquals(0, bee.getInteger("InLove"));
        assertEquals(4, bee.getInteger("FeedCount"));
        assertEquals(player, bee.getUniqueId("LoveCause"));
    }

    @Test public void ageTicksOnlyReachZeroAndLegacyJarLocksStillWork() {
        NBTTagCompound child = new NBTTagCompound();
        child.setInteger("Age", -50);
        NBTTagCompound parent = new NBTTagCompound();
        parent.setInteger("Age", 50);
        BeeInContainer.advanceOccupantClocks(child, 20);
        BeeInContainer.advanceOccupantClocks(parent, 20);
        assertEquals(-30, child.getInteger("Age"));
        assertEquals(30, parent.getInteger("Age"));
        child.setBoolean("AgeLocked", true);
        BeeInContainer.advanceOccupantClocks(child, 600);
        BeeInContainer.advanceOccupantClocks(parent, 600);
        assertEquals(-30, child.getInteger("Age"));
        assertEquals(0, parent.getInteger("Age"));
    }
}
