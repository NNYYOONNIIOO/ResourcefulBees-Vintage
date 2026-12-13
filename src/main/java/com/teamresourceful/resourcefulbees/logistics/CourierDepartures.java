package com.teamresourceful.resourcefulbees.logistics;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.util.Constants.NBT;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Persist courier death/departure even if its controller's chunk is unloaded. */
public final class CourierDepartures extends WorldSavedData {
    private static final String KEY = "resourcefulbees_courier_departures";
    private final List<Notice> notices = new ArrayList<>();

    public CourierDepartures(String name) { super(name); }

    static CourierDepartures get(WorldServer world) {
        MapStorage storage = world.getMapStorage(); // Shared by loaded dimensions in Forge.
        CourierDepartures data = (CourierDepartures) storage.getOrLoadData(CourierDepartures.class, KEY);
        if (data == null) {
            data = new CourierDepartures(KEY);
            storage.setData(KEY, data);
        }
        return data;
    }

    void record(int dimension, UUID colony, BlockPos controller, UUID bee) {
        if (notices.stream().anyMatch(notice -> notice.matches(dimension, colony, controller) && notice.bee.equals(bee))) return;
        notices.add(new Notice(dimension, colony, controller, bee));
        markDirty();
    }

    void process(int dimension, UUID colony, BlockPos controller, Consumer<UUID> remove) {
        for (Iterator<Notice> it = notices.iterator(); it.hasNext();) {
            Notice notice = it.next();
            if (!notice.matches(dimension, colony, controller)) continue;
            remove.accept(notice.bee);
            it.remove();
            markDirty();
        }
    }

    @Override public void readFromNBT(NBTTagCompound nbt) {
        notices.clear();
        NBTTagList list = nbt.getTagList("Departures", NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); ++i) {
            NBTTagCompound tag = list.getCompoundTagAt(i);
            if (tag.hasUniqueId("Bee") && tag.hasUniqueId("Colony") && tag.hasKey("Controller", NBT.TAG_LONG) && tag.hasKey("Dimension", NBT.TAG_INT)) {
                notices.add(new Notice(tag.getInteger("Dimension"), tag.getUniqueId("Colony"), BlockPos.fromLong(tag.getLong("Controller")), tag.getUniqueId("Bee")));
            }
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound nbt) {
        NBTTagList list = new NBTTagList();
        notices.forEach(notice -> {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setInteger("Dimension", notice.dimension);
            tag.setUniqueId("Bee", notice.bee);
            tag.setUniqueId("Colony", notice.colony);
            tag.setLong("Controller", notice.controller.toLong());
            list.appendTag(tag);
        });
        nbt.setTag("Departures", list);
        return nbt;
    }

    private static final class Notice {
        final int dimension;
        final UUID colony, bee;
        final BlockPos controller;
        Notice(int dimension, UUID colony, BlockPos controller, UUID bee) {
            this.dimension = dimension; this.colony = colony; this.controller = controller.toImmutable(); this.bee = bee;
        }
        boolean matches(int dimension, UUID colony, BlockPos controller) {
            return this.dimension == dimension && this.colony.equals(colony) && this.controller.equals(controller);
        }
    }
}
