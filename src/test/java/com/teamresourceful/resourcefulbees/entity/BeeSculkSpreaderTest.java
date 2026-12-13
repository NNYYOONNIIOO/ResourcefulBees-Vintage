package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.util.Constants.NBT;
import org.junit.Test;
import xy177.farmersfuturedelight.common.vibration.SculkSpread.Cursor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class BeeSculkSpreaderTest {
    private static final String KEY = "ResourcefulSculkCursors";
    private static final BlockPos FLOWER_ABOVE = new BlockPos(-52, -26, 89);
    private static final BlockPos BEE = new BlockPos(-30, -13, 79);

    @Test public void capsPollinationAndSavedQueuesAtThirtyTwo() {
        BeeSculkSpreader spreader = new BeeSculkSpreader();
        NBTTagList saved = new NBTTagList();
        for (int i = 0; i < 40; i++) {
            BlockPos pos = FLOWER_ABOVE.up(i);
            spreader.addCharge(pos, i + 1);
            saved.appendTag(new Cursor(pos, i + 1).write());
        }
        NBTTagList queued = entries(save(spreader));
        assertEquals(32, queued.tagCount());
        for (int i = 0; i < 32; i++) assertEquals(saved.getCompoundTagAt(i), queued.getCompoundTagAt(i));
        assertEquals(queued, entries(save(load(saved))));
    }

    @Test public void readsAndWritesOldNativeNbtIncludingBothTimersAndUnknownVersusEmptyFaces() {
        NBTTagList original = new NBTTagList();
        original.appendTag(entry(FLOWER_ABOVE, 999, -1, 1, 1));
        original.appendTag(entry(FLOWER_ABOVE.east(), 1, 0, 0, 0));
        original.appendTag(entry(FLOWER_ABOVE.west(), 1000, 63, 1, 0));
        BeeSculkSpreader reloaded = load(original);
        NBTTagList roundTrip = entries(save(reloaded));
        assertEquals(original, roundTrip);
        for (int i = 0; i < roundTrip.tagCount(); i++) {
            NBTTagCompound legacy = original.getCompoundTagAt(i);
            assertEquals(legacy, Cursor.read(roundTrip.getCompoundTagAt(i)).write());
        }
        reloaded.tick(BEE, (cursor, origin) -> assertEquals(FLOWER_ABOVE.getY(), cursor.pos.getY()), (pos, data) -> {});
        reloaded.read(new NBTTagCompound());
        assertFalse(save(reloaded).hasKey(KEY));
    }

    @Test public void rejectsMissingFieldsWrongTypesAndInvalidNativeCharges() {
        NBTTagList list = new NBTTagList();
        for (String key : new String[] {"Pos", "Charge", "Faces", "Delay", "Life"}) {
            NBTTagCompound incomplete = entry(FLOWER_ABOVE, 1, -1, 0, 1);
            incomplete.removeTag(key);
            list.appendTag(incomplete);
        }
        NBTTagCompound wrongType = entry(FLOWER_ABOVE, 1, -1, 0, 1);
        wrongType.setInteger("Pos", 42);
        list.appendTag(wrongType);
        list.appendTag(entry(FLOWER_ABOVE, 0, 0, 0, 0));
        list.appendTag(entry(FLOWER_ABOVE, 1001, 0, 0, 0));
        NBTTagCompound valid = entry(FLOWER_ABOVE, 1000, 63, 1, 0);
        list.appendTag(valid);
        NBTTagList recovered = entries(save(load(list)));
        assertEquals(1, recovered.tagCount());
        assertEquals(valid, recovered.getCompoundTagAt(0));
    }

    @Test public void advancesEachCursorThenMergesChargeAndDelayAndReportsExpiry() {
        BlockPos from = FLOWER_ABOVE.east();
        BlockPos expired = FLOWER_ABOVE.north();
        NBTTagList list = new NBTTagList();
        list.appendTag(entry(FLOWER_ABOVE, 600, 3, 1, 1));
        list.appendTag(entry(from, 400, 16, 0, 0));
        list.appendTag(entry(expired, 17, 8, 0, 1));
        BeeSculkSpreader spreader = load(list);
        Map<BlockPos, Integer> effects = new HashMap<>();
        spreader.tick(BEE, (cursor, origin) -> {
            assertEquals(BEE, origin);
            if (cursor.pos.equals(from)) cursor.pos = FLOWER_ABOVE;
            if (cursor.pos.equals(expired)) cursor.charge = 0;
        }, effects::put);

        NBTTagList remaining = entries(save(spreader));
        assertEquals(1, remaining.tagCount());
        assertEquals(entry(FLOWER_ABOVE, 1000, 3, 0, 1), remaining.getCompoundTagAt(0));
        assertEquals(2, effects.size());
        assertEquals(Integer.valueOf(4 << 6 | 3), effects.get(FLOWER_ABOVE));
        assertEquals(Integer.valueOf(0), effects.get(expired));
    }

    @Test public void overflowKeepsSeparateCursorsAndUnknownFacesDoNotBroadcast() {
        BlockPos unknown = FLOWER_ABOVE.down();
        BlockPos empty = FLOWER_ABOVE.up();
        NBTTagList list = new NBTTagList();
        list.appendTag(entry(FLOWER_ABOVE, 700, 1, 0, 1));
        list.appendTag(entry(FLOWER_ABOVE, 500, 8, 0, 1));
        list.appendTag(entry(FLOWER_ABOVE, 300, 16, 0, 1));
        list.appendTag(entry(unknown, 10, -1, 0, 1));
        list.appendTag(entry(empty, 1, 0, 0, 1));
        BeeSculkSpreader spreader = load(list);
        Map<BlockPos, Integer> effects = new HashMap<>();
        spreader.tick(BEE, (cursor, origin) -> {}, effects::put);

        NBTTagList remaining = entries(save(spreader));
        assertEquals(4, remaining.tagCount());
        assertEquals(700, remaining.getCompoundTagAt(0).getInteger("Charge"));
        assertEquals(800, remaining.getCompoundTagAt(1).getInteger("Charge"));
        assertEquals(Integer.valueOf(4 << 6 | 8), effects.get(FLOWER_ABOVE));
        assertEquals(Integer.valueOf(1 << 6), effects.get(empty));
        assertFalse(effects.containsKey(unknown));
    }

    @Test public void dropsUnreasonablePositionsWithoutTickingOrReportingExpiry() {
        // Chebyshev distance: the far corner is valid although its Euclidean distance exceeds 1024.
        BlockPos edge = BEE.add(1024, 0, -1024);
        BlockPos verticalEdge = BEE.up(1024);
        BlockPos exhausted = BEE.east(1);
        NBTTagList list = new NBTTagList();
        for (BlockPos pos : new BlockPos[] {BEE.east(1025), BEE.down(1025), BEE.north(1025), edge, verticalEdge, exhausted}) {
            list.appendTag(entry(pos, 6, 1, 0, 1));
        }
        BeeSculkSpreader spreader = load(list);
        List<BlockPos> advanced = new ArrayList<>();
        Map<BlockPos, Integer> effects = new HashMap<>();
        spreader.tick(BEE, (cursor, origin) -> {
            assertEquals(BEE, origin);
            advanced.add(cursor.pos);
            if (cursor.pos.equals(exhausted)) cursor.charge = 0;
        }, effects::put);
        assertEquals(Arrays.asList(edge, verticalEdge, exhausted), advanced);
        NBTTagList remaining = entries(save(spreader));
        assertEquals(2, remaining.tagCount());
        assertEquals(edge.toLong(), remaining.getCompoundTagAt(0).getLong("Pos"));
        assertEquals(verticalEdge.toLong(), remaining.getCompoundTagAt(1).getLong("Pos"));
        assertEquals(3, effects.size());
        assertEquals(Integer.valueOf(65), effects.get(edge));
        assertEquals(Integer.valueOf(65), effects.get(verticalEdge));
        assertEquals(Integer.valueOf(0), effects.get(exhausted));
    }

    private static NBTTagCompound save(BeeSculkSpreader spreader) {
        NBTTagCompound tag = new NBTTagCompound();
        spreader.write(tag);
        return tag;
    }

    private static NBTTagList entries(NBTTagCompound tag) { return tag.getTagList(KEY, NBT.TAG_COMPOUND); }

    private static BeeSculkSpreader load(NBTTagList list) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag(KEY, list);
        BeeSculkSpreader result = new BeeSculkSpreader();
        result.read(tag);
        return result;
    }

    private static NBTTagCompound entry(BlockPos pos, int charge, int faces, int delay, int life) {
        NBTTagCompound tag = new Cursor(pos, charge).write();
        tag.setInteger("Faces", faces);
        tag.setInteger("Delay", delay);
        tag.setInteger("Life", life);
        return tag;
    }
}
