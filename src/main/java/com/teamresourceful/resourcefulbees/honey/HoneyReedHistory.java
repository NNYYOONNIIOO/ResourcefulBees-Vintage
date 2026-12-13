package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.util.Constants.NBT;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/** Per-dimension history for actual honey-backed cane, including committed quiet changes and pending checks. */
public final class HoneyReedHistory extends WorldSavedData {
    private static final String KEY = "resourcefulbees_honey_reed_timing";
    private static final long NOT_SCHEDULED = -1;
    private final Map<BlockPos, Entry> roots = new HashMap<>();
    private final TreeMap<Long, Set<BlockPos>> deadlines = new TreeMap<>();
    private final Set<BlockPos> unloaded = new LinkedHashSet<>();
    private boolean chunkLoaded;
    BlockPos removing, randomCheck;

    public HoneyReedHistory(String name) { super(name); }

    static HoneyReedHistory get(WorldServer world) {
        MapStorage storage = world.getPerWorldStorage();
        HoneyReedHistory data = (HoneyReedHistory) storage.getOrLoadData(HoneyReedHistory.class, KEY);
        if (data == null) {
            data = new HoneyReedHistory(KEY);
            storage.setData(KEY, data);
        }
        return data;
    }

    Entry get(BlockPos pos) { return roots.get(pos); }

    void observe(BlockPos pos, boolean soil, int honey, int nativeDonors, boolean lost) {
        Entry previous = roots.get(pos);
        long due = previous == null ? NOT_SCHEDULED : previous.due;
        if ((!soil || honey == 0) && !lost && due == NOT_SCHEDULED) {
            forget(pos);
        } else if (previous == null || previous.soil != soil || previous.honey != honey
                || previous.nativeDonors != nativeDonors || previous.lost != lost) {
            roots.put(pos.toImmutable(), new Entry(soil, honey, nativeDonors, lost, due));
            markDirty();
        }
    }

    void forget(BlockPos pos) {
        Entry previous = roots.remove(pos);
        if (previous == null) return;
        unqueue(pos, previous.due);
        markDirty();
    }

    void finish(BlockPos pos) {
        Entry entry = roots.get(pos);
        if (entry == null || entry.due == NOT_SCHEDULED) return;
        unqueue(pos, entry.due);
        entry.due = NOT_SCHEDULED;
        markDirty();
    }

    void schedule(BlockPos pos, long due) {
        Entry entry = roots.get(pos);
        if (entry == null || entry.due != NOT_SCHEDULED) return;
        entry.due = due;
        queue(pos, due);
        markDirty();
    }

    private void queue(BlockPos pos, long due) {
        deadlines.computeIfAbsent(due, ignored -> new LinkedHashSet<>()).add(pos.toImmutable());
    }

    private void unqueue(BlockPos pos, long due) {
        Set<BlockPos> group = deadlines.get(due);
        if (group != null && group.remove(pos) && group.isEmpty()) deadlines.remove(due);
        unloaded.remove(pos);
    }

    void wakeOnNextTick() { chunkLoaded = true; }

    void runDue(long now, Predicate<BlockPos> check) {
        if (chunkLoaded && !unloaded.isEmpty()) {
            for (BlockPos pos : unloaded) queue(pos, roots.get(pos).due);
            unloaded.clear();
        }
        chunkLoaded = false;
        while (!deadlines.isEmpty() && deadlines.firstKey() <= now) {
            Map.Entry<Long, Set<BlockPos>> group = deadlines.pollFirstEntry();
            for (BlockPos pos : group.getValue()) {
                Entry entry = roots.get(pos);
                if (entry != null && entry.due == group.getKey() && !check.test(pos)) unloaded.add(pos);
            }
        }
    }

    @Override public void readFromNBT(NBTTagCompound nbt) {
        roots.clear();
        deadlines.clear();
        unloaded.clear();
        NBTTagList list = nbt.getTagList("roots", NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound row = list.getCompoundTagAt(i);
            if (!row.hasKey("pos", NBT.TAG_LONG) || !row.hasKey("due", NBT.TAG_LONG)) continue;
            BlockPos pos = BlockPos.fromLong(row.getLong("pos"));
            long due = row.getLong("due");
            if (roots.containsKey(pos) || due < NOT_SCHEDULED) continue;
            Entry root = new Entry(row.getBoolean("soil"), row.getByte("honey") & 15,
                    row.getByte("native") & 15, row.getBoolean("lost"), due);
            roots.put(pos, root);
            if (due != NOT_SCHEDULED) queue(pos, due);
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound nbt) {
        NBTTagList list = new NBTTagList();
        roots.forEach((pos, entry) -> {
            NBTTagCompound row = new NBTTagCompound();
            row.setLong("pos", pos.toLong());
            row.setBoolean("soil", entry.soil);
            row.setByte("honey", (byte) entry.honey);
            row.setByte("native", (byte) entry.nativeDonors);
            row.setBoolean("lost", entry.lost);
            row.setLong("due", entry.due);
            list.appendTag(row);
        });
        nbt.setTag("roots", list);
        return nbt;
    }

    static final class Entry {
        final boolean soil, lost;
        final int honey, nativeDonors;
        private long due;

        Entry(boolean soil, int honey, int nativeDonors, boolean lost, long due) {
            this.soil = soil;
            this.honey = honey;
            this.nativeDonors = nativeDonors;
            this.lost = lost;
            this.due = due;
        }

        boolean onlyHoney() { return soil && honey != 0 && nativeDonors == 0; }
        int donor(int bit) {
            return (nativeDonors & bit) != 0 ? HoneyReedTiming.NATIVE
                    : (honey & bit) != 0 ? HoneyReedTiming.HONEY : HoneyReedTiming.NONE;
        }
    }
}
