package com.teamresourceful.resourcefulbees.hive;

import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;

final class HiveOccupant {
    private final NBTTagCompound bee;
    private final int threshold;
    private int ticks;

    HiveOccupant(NBTTagCompound bee, int threshold) {
        this(bee, threshold, 0);
    }

    private HiveOccupant(NBTTagCompound bee, int threshold, int ticks) {
        this.bee = bee.copy();
        this.threshold = Math.max(0, threshold);
        this.ticks = Math.max(0, ticks);
    }

    boolean startTick() {
        // Mojang 26.3 BeeData.tick() tests ticksInHive++ > minTicksInHive. Resourceful Bees'
        // TieredBeehiveBlockEntity.tickOccupants adds another tick after the release attempt.
        boolean release = ticks > threshold;
        advanceTick();
        return release;
    }

    void advanceTick() { if (ticks < Integer.MAX_VALUE) ticks++; }
    boolean hasNectar() { return bee.getBoolean("HasNectar"); }

    ResourceLocation type() { return new ResourceLocation(bee.getString("id")); }

    NBTTagCompound releaseData(boolean resourceful) {
        NBTTagCompound tag = bee.copy();
        BeeInContainer.advanceStoredAge(tag, ticks);
        // The donor tiered nest uses vanilla BeeData, which only invokes Bee.setInLoveTime.
        // The custom override is a no-op; it does not change the saved custom timer.
        if (!resourceful) BeeInContainer.advanceStoredLove(tag, ticks);
        // Older ports aged this extra NBT tag in the hive. Re-created Resourceful Bees
        // use the fresh constructor clock, independent of stored time.
        if (resourceful) tag.removeTag("FlowerSearchCooldown");
        return tag;
    }

    NBTTagCompound write() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("EntityData", bee.copy());
        tag.setInteger("MinOccupationTicks", threshold);
        tag.setInteger("TicksInHive", ticks);
        return tag;
    }

    static HiveOccupant read(NBTTagCompound tag) {
        return new HiveOccupant(tag.getCompoundTag("EntityData"), tag.getInteger("MinOccupationTicks"), tag.getInteger("TicksInHive"));
    }
}
